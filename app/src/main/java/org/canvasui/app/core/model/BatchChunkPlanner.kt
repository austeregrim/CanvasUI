package org.canvasui.app.core.model

data class BatchChunk(
    val index: Int,
    val totalChunks: Int,
    val count: Int,
    val seed: Long
)

data class BatchPlan(
    val totalImages: Int,
    val maxPerRun: Int,
    val chunks: List<BatchChunk>
) {
    fun summaryLabel(): String {
        val unit = if (totalImages == 1) "image" else "images"
        if (chunks.size <= 1) return "$totalImages $unit"
        val uniformSize = chunks.all { it.count == chunks.first().count }
        return if (uniformSize) {
            "$totalImages $unit (${chunks.size}×${chunks.first().count} GPU)"
        } else {
            "$totalImages $unit (${chunks.size} GPU runs)"
        }
    }
}

/**
 * Splits a requested total image count into VRAM-safe GPU batch chunks for ComfyUI.
 */
object BatchChunkPlanner {
    const val MAX_TOTAL_IMAGES = 64
    const val MAX_SINGLE_RUN_GPU_BATCH = 16
    const val MAX_SEED = 2_147_483_646L
    val PRESET_COUNTS: List<Int> = listOf(1, 2, 4, 8, 12, 16, 24, 32)

    fun maxGpuBatchSize(width: Int, height: Int, mode: WorkMode): Int {
        if (mode == WorkMode.UPSCALE) return 1
        val pixels = width.coerceAtLeast(1).toLong() * height.coerceAtLeast(1).toLong()
        return when {
            pixels <= 512L * 512L -> 8
            pixels <= 768L * 768L -> 6
            pixels <= 1152L * 1152L -> 4
            pixels <= 1536L * 1536L -> 2
            else -> 1
        }
    }

    fun plan(
        totalImages: Int,
        width: Int,
        height: Int,
        mode: WorkMode,
        baseSeed: Long
    ): BatchPlan {
        val total = totalImages.coerceIn(1, MAX_TOTAL_IMAGES)
        val maxPerRun = maxGpuBatchSize(width, height, mode)
        val chunkCounts = mutableListOf<Int>()
        var remaining = total
        while (remaining > 0) {
            val count = remaining.coerceAtMost(maxPerRun)
            chunkCounts.add(count)
            remaining -= count
        }

        val normalizedBase = ((baseSeed - 1L).mod(MAX_SEED)) + 1L
        var offset = 0L
        val chunks = chunkCounts.mapIndexed { idx, count ->
            val chunkSeed = ((normalizedBase + offset - 1L).mod(MAX_SEED)) + 1L
            offset += count
            BatchChunk(
                index = idx,
                totalChunks = chunkCounts.size,
                count = count,
                seed = chunkSeed
            )
        }
        return BatchPlan(
            totalImages = total,
            maxPerRun = maxPerRun,
            chunks = chunks
        )
    }
}
