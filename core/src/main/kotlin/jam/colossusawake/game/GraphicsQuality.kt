package jam.colossusawake.game

enum class GraphicsQuality(val pixels: Int, val nearShadow: Int, val farShadow: Int, val bloom: Float) {
    LOW(1280 * 720, 1024, 1024, 0.6f),
    MEDIUM(1920 * 1080, 2048, 2048, 0.85f),
    HIGH(Int.MAX_VALUE, 2048, 4096, 1f);

    fun scale(width: Int, height: Int) =
        kotlin.math.sqrt(pixels.toDouble() / width / height).coerceAtMost(1.0)
}

/** Sample actual frame intervals, including GPU stalls, independently of the simulation timestep. */
class AutoQuality {
    private var width = 0
    private var height = 0
    private var ceiling = GraphicsQuality.HIGH
    private var elapsed = 0f
    private var frames = 0

    fun reset() {
        width = 0
    }

    fun sample(current: GraphicsQuality, w: Int, h: Int, dt: Float): GraphicsQuality {
        if (width != w || height != h) {
            width = w
            height = h
            ceiling = GraphicsQuality.HIGH
            restart()
        }
        // Ignore tab suspension and allow shader compilation and buffer allocation to settle.
        if (dt <= 0f || dt > 1f) {
            restart()
            return current
        }
        elapsed += dt
        if (elapsed < 0f) return current
        frames++
        if (elapsed < 3f) return current
        val fps = frames / elapsed
        val next = when {
            // Don't repeatedly retry an expensive tier at the same window size.
            fps < 43f && current > GraphicsQuality.LOW ->
                GraphicsQuality.entries[current.ordinal - 1].also { ceiling = it }
            fps >= 57f && current < ceiling -> GraphicsQuality.entries[current.ordinal + 1]
            else -> current
        }
        restart(if (current == next) 0f else 2f)
        return next
    }

    private fun restart(warmup: Float = 2f) {
        elapsed = -warmup
        frames = 0
    }
}
