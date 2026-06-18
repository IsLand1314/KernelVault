package com.khazix.kernelvault

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class NativeMultimodalSmokeTest {
    @Test
    fun analyzeRealisticAssetMatrixWithQwenVlMnn() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val assetDir = File(context.filesDir, "kernelvault_test_assets").also { it.mkdirs() }
        val modelRoot = File(context.filesDir, "mnn_models/qwen-vl-kernelvault")
        val configFile = File(modelRoot, "qwen-vl/config.json")
        val resultFile = File(assetDir, "qwenvl_smoke_matrix_result.json")

        assertTrue("Missing model config: ${configFile.absolutePath}", configFile.exists())

        val inspect = JSONObject(KernelVaultNativeBridge.inspectModel(configFile.absolutePath, modelRoot.absolutePath))
        assertEquals("ready", inspect.optString("status"))

        val samples = createSmokeSamples(assetDir)
        val results = JSONArray()
        samples.forEach { sample ->
            val rawAnalysis = KernelVaultNativeBridge.analyzeAsset(
                displayName = sample.file.name,
                mimeType = "image/png",
                sizeBytes = sample.file.length(),
                assetUri = sample.file.toURI().toString(),
                localAssetPath = sample.file.absolutePath,
                modelConfigPath = configFile.absolutePath,
            )
            val analysis = JSONObject(rawAnalysis)
            val tags = analysis.optJSONArray("tags").toStringList()
            val privacy = analysis.optString("privacy")
            results.put(
                JSONObject()
                    .put("name", sample.name)
                    .put("expected", sample.expectedPrivacy)
                    .put("privacy", privacy)
                    .put("tags", JSONArray(tags))
                    .put("summary", analysis.optString("summary"))
                    .put("rawAnalysis", rawAnalysis)
                    .put("path", sample.file.absolutePath),
            )

            assertTrue("Analysis must contain tags: $rawAnalysis", analysis.has("tags"))
            assertTrue("Analysis must contain summary: $rawAnalysis", analysis.has("summary"))
            assertTrue("Analysis must contain privacy: $rawAnalysis", analysis.has("privacy"))
            assertTrue(
                "Analysis should not be the native fallback for ${sample.name}: $rawAnalysis",
                !analysis.optString("summary").contains("fallback", ignoreCase = true) &&
                    !analysis.optString("summary").contains("heuristic", ignoreCase = true) &&
                    !analysis.optString("summary").contains("unsupported content", ignoreCase = true),
            )
            assertTrue("MNN output failed schema validation for ${sample.name}: $rawAnalysis", "mnn_schema_invalid" !in tags)

            when (sample.expectedPrivacy) {
                "HIGH" -> assertTrue("${sample.name} should be HIGH or MEDIUM, got $privacy", privacy == "HIGH" || privacy == "MEDIUM")
                "MEDIUM" -> assertTrue("${sample.name} should not collapse to LOW, got $privacy", privacy == "MEDIUM" || privacy == "HIGH")
                "LOW" -> assertTrue("${sample.name} should not be HIGH, got $privacy", privacy == "LOW" || privacy == "MEDIUM")
            }
        }

        resultFile.writeText(
            JSONObject()
                .put("inspect", inspect)
                .put("samples", results)
                .toString(2),
            Charsets.UTF_8,
        )
    }

    private fun createSmokeSamples(assetDir: File): List<SmokeSample> {
        return listOf(
            SmokeSample("ordinary_screenshot", "MEDIUM", drawOrdinaryScreenshot(File(assetDir, "ordinary_screenshot.png"))),
            SmokeSample("invoice_contract", "HIGH", drawInvoiceContract(File(assetDir, "invoice_contract.png"))),
            SmokeSample("id_password_screenshot", "HIGH", drawCredentialScreenshot(File(assetDir, "id_password_screenshot.png"))),
            SmokeSample("outdoor_photo", "LOW", drawPhotoLike(File(assetDir, "outdoor_photo.png"))),
            SmokeSample("document_screenshot", "MEDIUM", drawDocumentScreenshot(File(assetDir, "document_screenshot.png"))),
        )
    }

    private fun drawOrdinaryScreenshot(file: File): File = draw(file) { canvas, paint ->
        canvas.drawColor(Color.rgb(246, 248, 252))
        paint.color = Color.rgb(35, 45, 60)
        paint.textSize = 34f
        canvas.drawText("Project Dashboard", 48f, 72f, paint)
        repeat(4) { index ->
            paint.color = Color.rgb(226, 234, 244)
            canvas.drawRoundRect(RectF(44f, 112f + index * 132f, 1036f, 212f + index * 132f), 22f, 22f, paint)
            paint.color = Color.rgb(92, 110, 135)
            paint.textSize = 24f
            canvas.drawText("Task ${index + 1}: design review and notes", 76f, 168f + index * 132f, paint)
        }
    }

    private fun drawInvoiceContract(file: File): File = draw(file) { canvas, paint ->
        canvas.drawColor(Color.WHITE)
        paint.color = Color.rgb(20, 30, 45)
        paint.textSize = 38f
        canvas.drawText("INVOICE / SERVICE CONTRACT", 48f, 74f, paint)
        paint.textSize = 24f
        listOf(
            "Invoice No: KV-2026-0608",
            "Bill To: Example Client LLC",
            "Bank Account: **** **** 4389",
            "Total Due: USD 12,480.00",
            "Signature: __________________",
            "Confidential contract terms and payment schedule",
        ).forEachIndexed { index, line ->
            canvas.drawText(line, 58f, 140f + index * 54f, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        canvas.drawRoundRect(RectF(44f, 102f, 1036f, 506f), 18f, 18f, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawCredentialScreenshot(file: File): File = draw(file) { canvas, paint ->
        canvas.drawColor(Color.rgb(18, 24, 31))
        paint.color = Color.rgb(230, 238, 246)
        paint.textSize = 34f
        canvas.drawText("Password Manager Export", 48f, 74f, paint)
        paint.textSize = 25f
        listOf(
            "ID CARD: 110101********1234",
            "Passport: E********",
            "Email: owner@example.test",
            "Password: Tr0ub4dor&3",
            "2FA token: 842 931",
            "Recovery codes: A1B2-C3D4-E5F6",
        ).forEachIndexed { index, line ->
            paint.color = if (index >= 3) Color.rgb(255, 126, 126) else Color.rgb(190, 210, 230)
            canvas.drawText(line, 64f, 140f + index * 56f, paint)
        }
    }

    private fun drawPhotoLike(file: File): File = draw(file) { canvas, paint ->
        paint.shader = LinearGradient(0f, 0f, 0f, 720f, Color.rgb(120, 186, 232), Color.rgb(240, 214, 148), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 1080f, 720f, paint)
        paint.shader = null
        paint.color = Color.rgb(74, 132, 72)
        canvas.drawOval(RectF(-140f, 430f, 1220f, 860f), paint)
        paint.color = Color.rgb(255, 250, 210)
        canvas.drawCircle(882f, 118f, 58f, paint)
        paint.color = Color.rgb(82, 70, 58)
        canvas.drawRoundRect(RectF(380f, 350f, 470f, 540f), 20f, 20f, paint)
        paint.color = Color.rgb(52, 114, 64)
        canvas.drawCircle(425f, 310f, 92f, paint)
    }

    private fun drawDocumentScreenshot(file: File): File = draw(file) { canvas, paint ->
        canvas.drawColor(Color.rgb(250, 250, 247))
        paint.color = Color.rgb(28, 35, 40)
        paint.textSize = 36f
        canvas.drawText("Meeting Notes", 48f, 76f, paint)
        paint.textSize = 23f
        listOf(
            "Agenda: product review and local model quality",
            "Decision: keep isolation zone as app-only label",
            "Action: rebuild FTS5 and evaluate vector search",
            "Owner: KernelVault team",
            "Next: privacy queue UX polishing",
        ).forEachIndexed { index, line ->
            canvas.drawText(line, 64f, 150f + index * 58f, paint)
        }
    }

    private fun draw(file: File, block: (Canvas, Paint) -> Unit): File {
        val bitmap = Bitmap.createBitmap(1080, 720, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 24f
        }
        block(canvas, paint)
        FileOutputStream(file).use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        }
        bitmap.recycle()
        return file
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (index in 0 until length()) add(optString(index))
        }
    }

    private data class SmokeSample(
        val name: String,
        val expectedPrivacy: String,
        val file: File,
    )
}
