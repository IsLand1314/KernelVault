package com.khazix.kernelvault

import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.PriorityQueue
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Minimal, self-contained HNSW (Hierarchical Navigable Small World) graph index.
 *
 * Replaces the previous "scan every asset_vectors row + cosine sort" recall path with a real
 * navigable-graph nearest-neighbour search. Vectors are L2-normalised on insert, so the inner
 * product used during traversal equals cosine similarity; distance = 1 - cosine.
 *
 * The whole graph is held in memory and serialised to a single file per embedding model, so a
 * rebuild persists once and later queries just load and traverse. Designed for the on-device
 * scale here (hundreds–low thousands of 1024-d vectors); not a distributed index.
 */
class KernelVaultHnsw private constructor(
    val dimensions: Int,
    private val m: Int,
    private val mMax0: Int,
    private val efConstruction: Int,
    private val mlFactor: Double,
) {
    private class Node(
        val id: Long,
        val vector: FloatArray,
        // neighbours[layer] -> list of node indices in `nodes`
        val neighbours: Array<MutableList<Int>>,
    )

    private val nodes = ArrayList<Node>()
    private val idToIndex = HashMap<Long, Int>()
    private var entryPoint: Int = -1
    private var maxLayer: Int = -1
    private val random = Random(0x4B56)

    val size: Int get() = nodes.size

    /** Inner product of two already-normalised vectors == cosine similarity. */
    private fun dot(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        val n = minOf(a.size, b.size)
        for (i in 0 until n) sum += a[i] * b[i]
        return sum
    }

    private fun distance(a: FloatArray, b: FloatArray): Float = 1f - dot(a, b)

    private fun normalised(vector: FloatArray): FloatArray {
        var norm = 0.0
        for (v in vector) norm += (v * v).toDouble()
        val scale = if (norm > 0.0) (1.0 / sqrt(norm)).toFloat() else 0f
        if (scale == 0f) return vector.copyOf()
        return FloatArray(vector.size) { vector[it] * scale }
    }

    private fun randomLayer(): Int = (-ln(random.nextDouble().coerceIn(1e-12, 1.0)) * mlFactor).toInt()

    /** Insert one vector. Re-inserting an existing id is ignored (rebuild starts from empty). */
    fun add(id: Long, rawVector: FloatArray) {
        if (rawVector.isEmpty() || idToIndex.containsKey(id)) return
        val vector = normalised(rawVector)
        val layer = randomLayer()
        val node = Node(id, vector, Array(layer + 1) { mutableListOf() })
        val newIndex = nodes.size
        nodes.add(node)
        idToIndex[id] = newIndex

        if (entryPoint == -1) {
            entryPoint = newIndex
            maxLayer = layer
            return
        }

        var current = entryPoint
        // 1) Greedy descent from the top down to layer+1, just to find a good entry point.
        for (lc in maxLayer downTo layer + 1) {
            current = greedyClosest(vector, current, lc)
        }
        // 2) From min(maxLayer, layer) down to 0: search ef neighbours and connect.
        for (lc in minOf(maxLayer, layer) downTo 0) {
            val candidates = searchLayer(vector, current, efConstruction, lc)
            val maxConn = if (lc == 0) mMax0 else m
            val selected = selectNeighbours(vector, candidates, maxConn)
            for (neighbour in selected) {
                node.neighbours[lc].add(neighbour)
                nodes[neighbour].neighbours[lc].add(newIndex)
                // Prune the neighbour's connections back down to the layer budget.
                val nb = nodes[neighbour].neighbours[lc]
                if (nb.size > maxConn) {
                    val pruned = selectNeighbours(nodes[neighbour].vector, nb.toList(), maxConn)
                    nb.clear()
                    nb.addAll(pruned)
                }
            }
            current = candidates.firstOrNull() ?: current
        }
        if (layer > maxLayer) {
            maxLayer = layer
            entryPoint = newIndex
        }
    }

    private fun greedyClosest(query: FloatArray, start: Int, layer: Int): Int {
        var current = start
        var currentDist = distance(query, nodes[current].vector)
        var improved = true
        while (improved) {
            improved = false
            for (neighbour in nodes[current].neighbours.getOrNull(layer).orEmpty()) {
                val d = distance(query, nodes[neighbour].vector)
                if (d < currentDist) {
                    currentDist = d
                    current = neighbour
                    improved = true
                }
            }
        }
        return current
    }

    /** Returns candidate node indices on `layer`, ordered nearest-first, capped at ef. */
    private fun searchLayer(query: FloatArray, entry: Int, ef: Int, layer: Int): List<Int> {
        val visited = HashSet<Int>()
        // Min-heap on distance for the frontier; max-heap to keep the best ef results.
        val frontier = PriorityQueue<Pair<Float, Int>>(compareBy { it.first })
        val results = PriorityQueue<Pair<Float, Int>>(compareByDescending { it.first })
        val entryDist = distance(query, nodes[entry].vector)
        frontier.add(entryDist to entry)
        results.add(entryDist to entry)
        visited.add(entry)
        while (frontier.isNotEmpty()) {
            val head = frontier.poll() ?: break
            val candDist = head.first
            val cand = head.second
            val worst = results.peek()?.first ?: Float.MAX_VALUE
            if (candDist > worst && results.size >= ef) break
            for (neighbour in nodes[cand].neighbours.getOrNull(layer).orEmpty()) {
                if (!visited.add(neighbour)) continue
                val d = distance(query, nodes[neighbour].vector)
                val currentWorst = results.peek()?.first ?: Float.MAX_VALUE
                if (d < currentWorst || results.size < ef) {
                    frontier.add(d to neighbour)
                    results.add(d to neighbour)
                    if (results.size > ef) results.poll()
                }
            }
        }
        return results.sortedBy { it.first }.map { it.second }
    }

    /** Simple nearest-first heuristic neighbour selection. */
    private fun selectNeighbours(query: FloatArray, candidates: List<Int>, count: Int): List<Int> {
        return candidates
            .distinct()
            .sortedBy { distance(query, nodes[it].vector) }
            .take(count)
    }

    /** Query for the k nearest ids with cosine score, using ef as the search beam width. */
    fun search(rawQuery: FloatArray, k: Int, ef: Int): List<Pair<Long, Float>> {
        if (entryPoint == -1 || rawQuery.isEmpty()) return emptyList()
        val query = normalised(rawQuery)
        var current = entryPoint
        for (lc in maxLayer downTo 1) {
            current = greedyClosest(query, current, lc)
        }
        val candidates = searchLayer(query, current, maxOf(ef, k), 0)
        return candidates
            .map { nodes[it].id to dot(query, nodes[it].vector) }
            .sortedByDescending { it.second }
            .take(k)
    }

    fun save(file: File): Boolean = runCatching {
        file.parentFile?.mkdirs()
        DataOutputStream(file.outputStream().buffered()).use { out ->
            out.writeInt(FORMAT_MAGIC)
            out.writeInt(FORMAT_VERSION)
            out.writeInt(dimensions)
            out.writeInt(m)
            out.writeInt(mMax0)
            out.writeInt(efConstruction)
            out.writeDouble(mlFactor)
            out.writeInt(entryPoint)
            out.writeInt(maxLayer)
            out.writeInt(nodes.size)
            for (node in nodes) {
                out.writeLong(node.id)
                out.writeInt(node.vector.size)
                for (v in node.vector) out.writeFloat(v)
                out.writeInt(node.neighbours.size)
                for (layer in node.neighbours) {
                    out.writeInt(layer.size)
                    for (idx in layer) out.writeInt(idx)
                }
            }
        }
        true
    }.getOrElse {
        Log.w(TAG, "HNSW save failed: ${file.name}", it)
        runCatching { file.delete() }
        false
    }

    companion object {
        private const val TAG = "KernelVaultHnsw"
        private const val FORMAT_MAGIC = 0x4B564831 // "KVH1"
        private const val FORMAT_VERSION = 1

        fun create(
            dimensions: Int,
            m: Int = 16,
            efConstruction: Int = 200,
        ): KernelVaultHnsw {
            return KernelVaultHnsw(
                dimensions = dimensions,
                m = m,
                mMax0 = m * 2,
                efConstruction = efConstruction,
                mlFactor = 1.0 / ln(m.toDouble().coerceAtLeast(2.0)),
            )
        }

        fun load(file: File): KernelVaultHnsw? {
            if (!file.exists()) return null
            return runCatching {
                DataInputStream(file.inputStream().buffered()).use { input ->
                    require(input.readInt() == FORMAT_MAGIC) { "bad magic" }
                    require(input.readInt() == FORMAT_VERSION) { "bad version" }
                    val dimensions = input.readInt()
                    val m = input.readInt()
                    val mMax0 = input.readInt()
                    val efConstruction = input.readInt()
                    val mlFactor = input.readDouble()
                    val entryPoint = input.readInt()
                    val maxLayer = input.readInt()
                    val nodeCount = input.readInt()
                    val index = KernelVaultHnsw(dimensions, m, mMax0, efConstruction, mlFactor)
                    repeat(nodeCount) {
                        val id = input.readLong()
                        val vectorSize = input.readInt()
                        val vector = FloatArray(vectorSize) { input.readFloat() }
                        val layerCount = input.readInt()
                        val neighbours = Array(layerCount) { mutableListOf<Int>() }
                        for (layer in 0 until layerCount) {
                            val count = input.readInt()
                            val list = neighbours[layer]
                            repeat(count) { list.add(input.readInt()) }
                        }
                        val nodeIndex = index.nodes.size
                        index.nodes.add(Node(id, vector, neighbours))
                        index.idToIndex[id] = nodeIndex
                    }
                    index.entryPoint = entryPoint
                    index.maxLayer = maxLayer
                    index
                }
            }.getOrElse {
                Log.w(TAG, "HNSW load failed: ${file.name}", it)
                null
            }
        }
    }
}

