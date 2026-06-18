#include <jni.h>

#include <algorithm>
#include <cctype>
#include <fstream>
#include <memory>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>
#include <android/log.h>

#define KV_LOGI(...) __android_log_print(ANDROID_LOG_INFO, "KernelVaultNative", __VA_ARGS__)
#define KV_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "KernelVaultNative", __VA_ARGS__)

#ifdef KERNELVAULT_HAS_MNN
#include <MNN/Interpreter.hpp>
#include <cv/imgcodecs.hpp>
#include <llm/llm.hpp>
#endif

namespace {

std::string ToString(JNIEnv* env, jstring value) {
    if (value == nullptr) return "";
    const char* chars = env->GetStringUTFChars(value, nullptr);
    std::string result = chars == nullptr ? "" : chars;
    if (chars != nullptr) env->ReleaseStringUTFChars(value, chars);
    return result;
}

jstring ToJString(JNIEnv* env, const std::string& value) {
    return env->NewStringUTF(value.c_str());
}

std::string EscapeJson(const std::string& value) {
    std::string escaped;
    escaped.reserve(value.size() + 16);
    for (const char ch : value) {
        switch (ch) {
            case '\\': escaped += "\\\\"; break;
            case '"': escaped += "\\\""; break;
            case '\n': escaped += "\\n"; break;
            case '\r': escaped += "\\r"; break;
            case '\t': escaped += "\\t"; break;
            default: escaped += ch; break;
        }
    }
    return escaped;
}

std::string LowerAscii(std::string value) {
    std::transform(value.begin(), value.end(), value.begin(), [](unsigned char ch) {
        return static_cast<char>(std::tolower(ch));
    });
    return value;
}

bool FileExists(const std::string& path) {
    std::ifstream stream(path);
    return stream.good();
}

bool FileContains(const std::string& path, const std::string& needle) {
    std::ifstream stream(path);
    if (!stream.good()) return false;
    std::ostringstream buffer;
    buffer << stream.rdbuf();
    return buffer.str().find(needle) != std::string::npos;
}

std::string ParentDir(const std::string& path) {
    const auto slash = path.find_last_of("/\\");
    if (slash == std::string::npos) return "";
    return path.substr(0, slash);
}

std::string ResolveConfigSibling(const std::string& configPath, const std::string& fileName) {
    const auto parent = ParentDir(configPath);
    if (parent.empty()) return fileName;
    return parent + "/" + fileName;
}

bool StartsWith(const std::string& value, const std::string& prefix) {
    return value.rfind(prefix, 0) == 0;
}

bool LooksLikeTextDocument(const std::string& mime, const std::string& path) {
    const std::string lower = LowerAscii(mime + " " + path);
    return StartsWith(lower, "text/") ||
        lower.find("application/json") != std::string::npos ||
        lower.find("application/xml") != std::string::npos ||
        lower.find(".txt") != std::string::npos ||
        lower.find(".md") != std::string::npos ||
        lower.find(".json") != std::string::npos;
}

std::string ReadTextSnippet(const std::string& path, size_t maxBytes = 4096) {
    if (path.empty()) return "";
    std::ifstream stream(path, std::ios::binary);
    if (!stream.good()) return "";
    std::string result(maxBytes, '\0');
    stream.read(result.data(), static_cast<std::streamsize>(maxBytes));
    result.resize(static_cast<size_t>(stream.gcount()));
    for (char& ch : result) {
        if (static_cast<unsigned char>(ch) < 0x20 && ch != '\n' && ch != '\r' && ch != '\t') {
            ch = ' ';
        }
    }
    return result;
}

std::string BuildModelPrompt(const std::string& name, const std::string& mime, const std::string& uri, const std::string& localPath) {
    return "只输出一个合法 JSON，不要解释、不要复述任务、不要 Markdown、不要英文思考过程。"
        "请直接观察当前资源内容，生成用户能看懂的中文详细识别结果和关键词标签。"
        "格式必须是：{\"tags\":[\"关键词1\",\"关键词2\"],\"summary\":\"一句中文内容摘要\",\"privacy\":\"LOW|MEDIUM|HIGH\"}。"
        "tags 只放 2 到 6 个中文关键词，例如 游戏截图、对战记录、胜负战报、角色阵容、发票、合同、证件、聊天截图、风景照片、证书资料、财务资料、会议资料；"
        "不要输出 image/photo/document/audio/video/KernelVault/JSON/Role/Input 等工程词。"
        "summary 写 2 到 4 句中文最终结果，覆盖画面主体、关键信息和归档用途；不要写分析步骤。"
        "隐私规则：合同、发票、证件、银行卡、密码、验证码、私密聊天为 HIGH；普通截图或不确定文档为 MEDIUM；无敏感内容为 LOW。"
        "文件名=" + name + " MIME=" + mime + " URI=" + uri + " 本地缓存=" + localPath;
}

std::string ExtractFirstJsonObject(const std::string& value) {
    const auto begin = value.find('{');
    const auto end = value.rfind('}');
    if (begin == std::string::npos || end == std::string::npos || end <= begin) return "";
    return value.substr(begin, end - begin + 1);
}

bool HasJsonField(const std::string& json, const std::string& field) {
    return json.find("\"" + field + "\"") != std::string::npos;
}

bool LooksLikeCompleteAnalysisJson(const std::string& json) {
    return HasJsonField(json, "tags") && HasJsonField(json, "summary") && HasJsonField(json, "privacy");
}

std::string TruncateForJson(const std::string& value, size_t limit = 512) {
    if (value.size() <= limit) return value;
    return value.substr(0, limit) + "...";
}

std::string BuildSchemaInvalidJson(const std::string& rawPrimary, const std::string& rawSecondary) {
    std::string json = "{";
    json += "\"tags\":[\"mnn_schema_invalid\",\"image\"],";
    json += "\"privacy\":\"MEDIUM\",";
    json += "\"summary\":\"本机模型已返回内容，但格式暂时无法直接展示为摘要。\",";
    json += "\"mnn_raw\":\"" + EscapeJson(TruncateForJson(rawPrimary)) + "\",";
    json += "\"mnn_path_raw\":\"" + EscapeJson(TruncateForJson(rawSecondary)) + "\"";
    json += "}";
    return json;
}

std::string StripCodeFence(std::string value) {
    const std::string fence = "```";
    size_t pos = std::string::npos;
    while ((pos = value.find(fence)) != std::string::npos) {
        value.erase(pos, fence.size());
    }
    return value;
}

std::string SanitizeModelOutput(const std::string& value) {
    std::string cleaned = StripCodeFence(value);
    const std::string eop = "<eop>";
    size_t pos = std::string::npos;
    while ((pos = cleaned.find(eop)) != std::string::npos) {
        cleaned.erase(pos, eop.size());
    }
    return cleaned;
}

std::string RuntimeVersion() {
#ifdef KERNELVAULT_HAS_MNN
    return MNN::getVersion();
#else
    return "bridge-fallback";
#endif
}

std::string JoinTags(const std::vector<std::string>& tags) {
    std::string json = "[";
    for (size_t index = 0; index < tags.size(); ++index) {
        if (index > 0) json += ",";
        json += "\"" + EscapeJson(tags[index]) + "\"";
    }
    json += "]";
    return json;
}

std::string JoinFloatVector(const std::vector<float>& values) {
    std::string json = "[";
    for (size_t index = 0; index < values.size(); ++index) {
        if (index > 0) json += ",";
        std::ostringstream stream;
        stream.setf(std::ios::fixed);
        stream.precision(6);
        stream << values[index];
        json += stream.str();
    }
    json += "]";
    return json;
}

#ifdef KERNELVAULT_HAS_MNN
struct LlmCache {
    std::string configPath;
    MNN::Transformer::Llm* llm = nullptr;

    void reset() {
        if (llm != nullptr) {
            MNN::Transformer::Llm::destroy(llm);
        }
        llm = nullptr;
        configPath.clear();
    }

    ~LlmCache() {
        reset();
    }
};

LlmCache gLlmCache;
std::mutex gLlmMutex;

struct EmbeddingCache {
    std::string configPath;
    MNN::Transformer::Embedding* embedding = nullptr;

    void reset() {
        if (embedding != nullptr) {
            MNN::Transformer::Llm::destroy(embedding);
        }
        embedding = nullptr;
        configPath.clear();
    }

    ~EmbeddingCache() {
        reset();
    }
};

EmbeddingCache gEmbeddingCache;
std::mutex gEmbeddingMutex;

void RestoreAndroidTerminalStatusIfNeeded(MNN::Transformer::Llm* llm) {
    if (llm == nullptr) return;
    const auto* context = llm->getContext();
    if (context == nullptr) return;
    if (context->status == MNN::Transformer::LlmStatus::MAX_TOKENS_FINISHED ||
        context->status == MNN::Transformer::LlmStatus::NORMAL_FINISHED) {
        auto* mutableContext = const_cast<MNN::Transformer::LlmContext*>(context);
        mutableContext->status = MNN::Transformer::LlmStatus::RUNNING;
    }
}

std::string StripEop(std::string value) {
    const std::string eop = "<eop>";
    size_t pos = std::string::npos;
    while ((pos = value.find(eop)) != std::string::npos) {
        value.erase(pos, eop.size());
    }
    return value;
}

template <typename Prefill>
std::string GenerateStepping(MNN::Transformer::Llm* llm, Prefill prefill, int maxNewTokens) {
    std::ostringstream output;
    prefill(&output);
    for (int index = 0; index < maxNewTokens; ++index) {
        if (output.str().find("<eop>") != std::string::npos) break;
        RestoreAndroidTerminalStatusIfNeeded(llm);
        llm->generate(1);
    }
    return StripEop(output.str());
}

template <typename Respond>
std::string GenerateDirect(Respond respond) {
    std::ostringstream output;
    respond(&output);
    return SanitizeModelOutput(output.str());
}

template <typename Respond>
std::string GenerateDirectLogged(const char* stage, Respond respond) {
    KV_LOGI("analyze stage begin: %s", stage);
    std::ostringstream output;
    respond(&output);
    std::string result = SanitizeModelOutput(output.str());
    KV_LOGI("analyze stage end: %s bytes=%zu", stage, result.size());
    return result;
}

std::string BuildRuntimeConfig(const std::string& configPath) {
    const std::string cacheDir = ParentDir(configPath) + "/mmap_cache";
    return "{\"backend_type\":\"cpu\","
        "\"thread_num\":4,"
        "\"precision\":\"low\","
        "\"memory\":\"low\","
        "\"use_mmap\":true,"
        "\"tmp_path\":\"" + cacheDir + "\","
        "\"async\":false,"
        "\"use_template\":true,"
        "\"sampler_type\":\"greedy\","
        "\"max_new_tokens\":96,"
        "\"mllm\":{\"backend_type\":\"cpu\",\"thread_num\":4,\"precision\":\"low\",\"memory\":\"low\"}}";
}

std::string TryAnalyzeWithMnnLlm(const std::string& configPath, const std::string& name, const std::string& mime, const std::string& uri, const std::string& localPath) {
    KV_LOGI("TryAnalyzeWithMnnLlm begin mime=%s path=%s", mime.c_str(), localPath.c_str());
    if (!FileExists(configPath) || !FileContains(configPath, "llm_model") || !FileContains(configPath, "llm_weight")) {
        KV_LOGE("TryAnalyzeWithMnnLlm missing llm config: %s", configPath.c_str());
        return "";
    }

    std::lock_guard<std::mutex> lock(gLlmMutex);
    if (gLlmCache.llm == nullptr || gLlmCache.configPath != configPath) {
        gLlmCache.reset();
        KV_LOGI("createLLM begin");
        gLlmCache.llm = MNN::Transformer::Llm::createLLM(configPath);
        if (gLlmCache.llm == nullptr) {
            KV_LOGE("createLLM failed: returned null");
            return "";
        }
        gLlmCache.configPath = configPath;
        const std::string runtime = BuildRuntimeConfig(configPath);
        KV_LOGI("set_config begin");
        if (!gLlmCache.llm->set_config(runtime)) {
            KV_LOGE("set_config failed");
            gLlmCache.reset();
            return "";
        }
        KV_LOGI("set_config end");
        KV_LOGI("load begin");
        if (!gLlmCache.llm->load()) {
            KV_LOGE("load failed");
            gLlmCache.reset();
            return "";
        }
        KV_LOGI("load end");
    }

    const std::string prompt = BuildModelPrompt(name, mime, uri, localPath);
    std::ostringstream output;
    std::string invalidPrimary;
    std::string invalidSecondary;
    const std::string lowerMime = LowerAscii(mime);
    if (!localPath.empty() && StartsWith(lowerMime, "image/") && FileExists(localPath)) {
        gLlmCache.llm->reset();
        MNN::Transformer::MultimodalPrompt multimodal;
        multimodal.prompt_template = prompt + " image=<img>image_0</img>";
        KV_LOGI("imread begin");
        auto image = MNN::CV::imread(localPath, MNN::CV::IMREAD_COLOR);
        KV_LOGI("imread end ok=%d", image.get() != nullptr ? 1 : 0);
        if (image.get() != nullptr) {
            MNN::Transformer::PromptImagePart imagePart;
            imagePart.image_data = image;
            imagePart.width = 0;
            imagePart.height = 0;
            const auto* info = image->getInfo();
            if (info != nullptr && info->dim.size() >= 2) {
                if (info->dim.size() >= 3) {
                    imagePart.height = info->dim[info->dim.size() - 3];
                    imagePart.width = info->dim[info->dim.size() - 2];
                } else {
                    imagePart.height = info->dim[0];
                    imagePart.width = info->dim[1];
                }
            }
            multimodal.images["image_0"] = imagePart;
            invalidPrimary = GenerateDirectLogged(
                "response_multimodal",
                [&multimodal](std::ostream* stream) {
                    gLlmCache.llm->response(multimodal, stream, nullptr, 48);
                }
            );
        } else {
            invalidPrimary = GenerateDirectLogged(
                "response_image_fallback_text",
                [&prompt](std::ostream* stream) {
                    gLlmCache.llm->response(prompt, stream, nullptr, 96);
                }
            );
        }
        std::string json = ExtractFirstJsonObject(invalidPrimary);
        if (LooksLikeCompleteAnalysisJson(json)) {
            KV_LOGI("TryAnalyzeWithMnnLlm success multimodal json");
            return json;
        }
    } else if (LooksLikeTextDocument(mime, localPath)) {
        const std::string snippet = ReadTextSnippet(localPath);
        const std::string textPrompt = prompt + " document_snippet=" + snippet;
        invalidPrimary = GenerateDirectLogged(
            "response_text_document",
            [&textPrompt](std::ostream* stream) {
                gLlmCache.llm->response(textPrompt, stream, nullptr, 96);
            }
        );
    } else {
        invalidPrimary = GenerateDirectLogged(
            "response_metadata_only",
            [&prompt](std::ostream* stream) {
                gLlmCache.llm->response(prompt, stream, nullptr, 96);
            }
        );
    }
    const std::string json = ExtractFirstJsonObject(invalidPrimary);
    if (LooksLikeCompleteAnalysisJson(json)) return json;
    if (!invalidPrimary.empty() || !invalidSecondary.empty()) {
        return BuildSchemaInvalidJson(invalidPrimary, invalidSecondary);
    }
    return "";
}

std::string BuildEmbeddingStatusJson(const std::string& status, const std::string& detail, const std::string& configPath, int dim = 0) {
    std::string json = "{";
    json += "\"status\":\"" + status + "\",";
    json += "\"detail\":\"" + EscapeJson(detail) + "\",";
    json += "\"runtimeSummary\":\"" + EscapeJson(RuntimeVersion()) + "\",";
    json += "\"modelId\":\"mnn_embedding_v1\",";
    json += "\"vectorDimensions\":" + std::to_string(dim) + ",";
    json += "\"configPath\":\"" + EscapeJson(configPath) + "\"";
    json += "}";
    return json;
}

bool EnsureMnnEmbeddingLoaded(const std::string& configPath, std::string* detail, int* dim) {
    if (!FileExists(configPath)) {
        if (detail != nullptr) *detail = "Embedding config not found.";
        if (dim != nullptr) *dim = 0;
        return false;
    }

    std::lock_guard<std::mutex> lock(gEmbeddingMutex);
    if (gEmbeddingCache.embedding == nullptr || gEmbeddingCache.configPath != configPath) {
        gEmbeddingCache.reset();
        gEmbeddingCache.embedding = MNN::Transformer::Embedding::createEmbedding(configPath, false);
        if (gEmbeddingCache.embedding == nullptr) {
            if (detail != nullptr) *detail = "Failed to create MNN embedding runtime.";
            if (dim != nullptr) *dim = 0;
            return false;
        }
        gEmbeddingCache.configPath = configPath;
        if (!gEmbeddingCache.embedding->load()) {
            gEmbeddingCache.reset();
            if (detail != nullptr) *detail = "Failed to load MNN embedding runtime.";
            if (dim != nullptr) *dim = 0;
            return false;
        }
    }

    if (detail != nullptr) *detail = "MNN embedding runtime linked successfully.";
    if (dim != nullptr) *dim = gEmbeddingCache.embedding->dim();
    return true;
}

std::string TryEmbedWithMnnEmbedding(const std::string& configPath, const std::string& text) {
    int dim = 0;
    std::string detail;
    if (!EnsureMnnEmbeddingLoaded(configPath, &detail, &dim)) {
        return "";
    }

    std::lock_guard<std::mutex> lock(gEmbeddingMutex);
    if (gEmbeddingCache.embedding == nullptr) return "";
    auto embedding = gEmbeddingCache.embedding->txt_embedding(text);
    if (embedding.get() == nullptr || embedding->getInfo() == nullptr) {
        return "";
    }
    const auto* info = embedding->getInfo();
    if (info->size == 0) return "";
    const float* data = embedding->readMap<float>();
    if (data == nullptr) return "";
    std::vector<float> values(data, data + info->size);
    std::string json = "{";
    json += "\"status\":\"ready\",";
    json += "\"detail\":\"" + EscapeJson(detail) + "\",";
    json += "\"runtimeSummary\":\"" + EscapeJson(RuntimeVersion()) + "\",";
    json += "\"modelId\":\"mnn_embedding_v1\",";
    json += "\"vectorDimensions\":" + std::to_string(static_cast<int>(values.size())) + ",";
    json += "\"vector\":" + JoinFloatVector(values) + ",";
    json += "\"configPath\":\"" + EscapeJson(configPath) + "\"";
    json += "}";
    return json;
}
#endif

} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_khazix_kernelvault_KernelVaultNativeBridge_nativeGetBridgeVersion(
    JNIEnv* env,
    jobject /* this */) {
    return ToJString(env, RuntimeVersion());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_khazix_kernelvault_KernelVaultNativeBridge_nativeDescribeRuntime(
    JNIEnv* env,
    jobject /* this */) {
#ifdef KERNELVAULT_HAS_MNN
    return ToJString(env, std::string("MNN runtime linked: ") + MNN::getVersion());
#else
    return ToJString(env, "MNN runtime not linked; KernelVault is using the offline heuristic fallback.");
#endif
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_khazix_kernelvault_KernelVaultNativeBridge_nativeInspectEmbeddingModel(
    JNIEnv* env,
    jobject /* this */,
    jstring configPath) {
    const std::string config = ToString(env, configPath);
#ifdef KERNELVAULT_HAS_MNN
    int dim = 0;
    std::string detail;
    if (EnsureMnnEmbeddingLoaded(config, &detail, &dim)) {
        return ToJString(env, BuildEmbeddingStatusJson("ready", detail, config, dim));
    }
    return ToJString(env, BuildEmbeddingStatusJson(FileExists(config) ? "version_mismatch" : "missing", detail, config));
#else
    return ToJString(env, BuildEmbeddingStatusJson("native_unavailable", "MNN runtime not linked.", config));
#endif
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_khazix_kernelvault_KernelVaultNativeBridge_nativeEmbedText(
    JNIEnv* env,
    jobject /* this */,
    jstring configPath,
    jstring text) {
    const std::string config = ToString(env, configPath);
    const std::string inputText = ToString(env, text);
#ifdef KERNELVAULT_HAS_MNN
    const std::string json = TryEmbedWithMnnEmbedding(config, inputText);
    if (!json.empty()) {
        return ToJString(env, json);
    }
    return ToJString(env, BuildEmbeddingStatusJson(FileExists(config) ? "version_mismatch" : "missing", "Embedding runtime unavailable.", config));
#else
    return ToJString(env, BuildEmbeddingStatusJson("native_unavailable", "MNN runtime not linked.", config));
#endif
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_khazix_kernelvault_KernelVaultNativeBridge_nativeInspectModel(
    JNIEnv* env,
    jobject /* this */,
    jstring configPath,
    jstring modelRootPath) {
    const std::string config = ToString(env, configPath);
    const std::string root = ToString(env, modelRootPath);
    const bool configExists = FileExists(config);
    const bool looksLikeMnnLlm = configExists &&
        FileContains(config, "llm_model") &&
        FileContains(config, "llm_weight");
    const bool hasVisualEntries = configExists &&
        FileContains(config, "visual_model") &&
        FileContains(config, "visual_weight");
    const bool hasVisualFiles =
        FileExists(ResolveConfigSibling(config, "visual.mnn")) &&
        FileExists(ResolveConfigSibling(config, "visual.mnn.weight"));
    const bool hasLlmFiles =
        FileExists(ResolveConfigSibling(config, "llm.mnn")) &&
        FileExists(ResolveConfigSibling(config, "llm.mnn.weight"));
    const bool readyForVision = looksLikeMnnLlm && hasVisualEntries && hasVisualFiles && hasLlmFiles;
    const std::string status = configExists ? (readyForVision ? "ready" : "version_mismatch") : "missing";
    const std::string detail = configExists
        ? (readyForVision
            ? "Detected a complete Qwen-VL MNN runtime with llm + visual weights."
            : "config.json 已存在，但当前视觉模型文件不完整；需要同时提供 llm.mnn / llm.mnn.weight / visual.mnn / visual.mnn.weight。")
        : "Place Qwen-VL MNN files under the private mnn_models directory, then refresh.";

    std::string json = "{";
    json += "\"status\":\"" + status + "\",";
    json += "\"detail\":\"" + EscapeJson(detail) + "\",";
    json += "\"runtimeSummary\":\"" + EscapeJson(RuntimeVersion()) + "\",";
    json += "\"modelRootPath\":\"" + EscapeJson(root) + "\",";
    json += "\"configPath\":\"" + EscapeJson(config) + "\"";
    json += "}";
    return ToJString(env, json);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_khazix_kernelvault_KernelVaultNativeBridge_nativeAnalyzeAsset(
    JNIEnv* env,
    jobject /* this */,
    jstring displayName,
    jstring mimeType,
    jlong sizeBytes,
    jstring assetUri,
    jstring localAssetPath,
    jstring modelConfigPath) {
    const std::string name = ToString(env, displayName);
    const std::string mime = ToString(env, mimeType);
    const std::string uri = ToString(env, assetUri);
    const std::string localPath = ToString(env, localAssetPath);
    const std::string configPath = ToString(env, modelConfigPath);

#ifdef KERNELVAULT_HAS_MNN
    const std::string modelJson = TryAnalyzeWithMnnLlm(configPath, name, mime, uri, localPath);
    if (!modelJson.empty()) {
        return ToJString(env, modelJson);
    }
#endif

    const std::string textSnippet = LooksLikeTextDocument(mime, localPath) ? LowerAscii(ReadTextSnippet(localPath, 2048)) : "";
    const std::string haystack = LowerAscii(name + " " + mime + " " + textSnippet);
    std::vector<std::string> tags;
    std::string privacy = "LOW";
    std::string summary = localPath.empty()
        ? "已完成首轮自动整理；当前仅根据已授权元数据建立本机索引。"
        : "已完成首轮自动整理；当前文件已准备好进入后续本机 AI 深度识别。";

    auto addTag = [&tags](const std::string& tag) {
        if (std::find(tags.begin(), tags.end(), tag) == tags.end()) tags.push_back(tag);
    };

    if (haystack.find("invoice") != std::string::npos || haystack.find("receipt") != std::string::npos || haystack.find("bill") != std::string::npos) {
        addTag("invoice");
        addTag("finance");
        privacy = "HIGH";
        summary = "已完成首轮自动整理，当前判断这份内容更像票据或发票。";
    }
    if (haystack.find("contract") != std::string::npos || haystack.find("agreement") != std::string::npos || haystack.find("pdf") != std::string::npos) {
        addTag("document");
        addTag("contract");
        privacy = "HIGH";
        summary = "已完成首轮自动整理，当前判断这份内容更像敏感文档或合同。";
    }
    if (haystack.find("screenshot") != std::string::npos || haystack.find("screen") != std::string::npos) {
        addTag("screenshot");
        privacy = privacy == "LOW" ? "MEDIUM" : privacy;
    }
    if (haystack.find("audio") != std::string::npos || haystack.find("record") != std::string::npos || haystack.find(".mp3") != std::string::npos) {
        addTag("audio");
        addTag("recording");
        privacy = privacy == "LOW" ? "MEDIUM" : privacy;
    }
    if (haystack.find("image") != std::string::npos || haystack.find(".jpg") != std::string::npos || haystack.find(".png") != std::string::npos) {
        addTag("image");
    }
    if (haystack.find("password") != std::string::npos || haystack.find("credential") != std::string::npos || haystack.find("verification code") != std::string::npos) {
        addTag("credential");
        addTag("sensitive_text");
        privacy = "HIGH";
        summary = "已完成首轮自动整理，当前疑似包含凭据或验证码内容。";
    }
    if (sizeBytes > 20L * 1024L * 1024L) {
        addTag("large_file");
    }
    if (tags.empty()) {
        addTag("local_asset");
    }

    std::string json = "{";
    json += "\"tags\":" + JoinTags(tags) + ",";
    json += "\"privacy\":\"" + privacy + "\",";
    json += "\"summary\":\"" + EscapeJson(summary) + "\",";
    json += "\"source\":\"native_fallback\"";
    json += "}";
    return ToJString(env, json);
}
