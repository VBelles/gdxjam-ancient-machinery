package jam.colossusawake.game

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.GL30
import com.badlogic.gdx.utils.TimeUtils
import java.nio.Buffer
import kotlin.math.roundToInt

/** Count submitted geometry without glGetError or GPU readbacks. Installed only while profiling. */
internal class FrameProfiler(private val gl: GL30 = Gdx.gl30) : GL30 by gl {
    private val original = Gdx.gl
    private val original20 = Gdx.gl20
    private var draws = 0
    private var triangles = 0
    private var binds = 0
    private var start = 0L
    private var submitMs = 0f
    private var elapsed = 0f
    private val intervals = FloatArray(512)
    private var count = 0
    private var summary = "Measuring..."
    private var workload = ""
    private var display = ""
    private var breakdown = ""
    private var shadows = 0
    private var ground = 0
    private var giant = 0

    fun enable() {
        Gdx.gl = this
        Gdx.gl20 = this
        Gdx.gl30 = this
    }

    fun disable() {
        Gdx.gl = original
        Gdx.gl20 = original20
        Gdx.gl30 = gl
    }

    private fun draw(mode: Int, vertices: Int, instances: Int = 1) {
        draws++
        if (mode == GL20.GL_TRIANGLES) triangles += (vertices / 3) * instances
    }

    override fun glDrawArrays(mode: Int, first: Int, count: Int) {
        draw(mode, count)
        gl.glDrawArrays(mode, first, count)
    }

    override fun glDrawElements(mode: Int, count: Int, type: Int, indices: Int) {
        draw(mode, count)
        gl.glDrawElements(mode, count, type, indices)
    }

    override fun glDrawElements(mode: Int, count: Int, type: Int, indices: Buffer) {
        draw(mode, count)
        gl.glDrawElements(mode, count, type, indices)
    }

    override fun glDrawArraysInstanced(mode: Int, first: Int, count: Int, instanceCount: Int) {
        draw(mode, count, instanceCount)
        gl.glDrawArraysInstanced(mode, first, count, instanceCount)
    }

    override fun glDrawElementsInstanced(mode: Int, count: Int, type: Int, offset: Int, instanceCount: Int) {
        draw(mode, count, instanceCount)
        gl.glDrawElementsInstanced(mode, count, type, offset, instanceCount)
    }

    override fun glBindTexture(target: Int, texture: Int) {
        binds++
        gl.glBindTexture(target, texture)
    }

    fun begin() {
        draws = 0
        triangles = 0
        binds = 0
        shadows = 0
        ground = 0
        giant = 0
        start = TimeUtils.nanoTime()
    }

    fun afterShadows() { shadows = triangles }
    fun afterGround() { ground = triangles - shadows }
    fun beforeColossus() { giant = triangles }
    fun afterColossus() { giant = triangles - giant }

    fun end(ui: Ui, bloom: Bloom) {
        val dt = Gdx.graphics.deltaTime
        if (dt in 0.0001f..1f) {
            submitMs += (TimeUtils.nanoTime() - start) / 1e6f
            elapsed += dt
            intervals[count++] = dt * 1000f
            if (elapsed >= 1f || count == intervals.size) {
                intervals.sort(0, count)
                val p95 = intervals[(count * 95 - 1) / 100].roundToInt()
                summary = "${(count / elapsed).roundToInt()} FPS   ${(elapsed * 1000 / count).roundToInt()} ms   P95 ${p95} ms   Game ${(submitMs / count).roundToInt()} ms"
                workload = "${draws} draws   ${triangles / 1000}k tris   ${binds} texture binds"
                breakdown = "Tris   Shadows ${shadows / 1000}k   Ground ${ground / 1000}k   Giant ${giant / 1000}k"
                display = "${Settings.preset}   ${bloom.sceneWidth}x${bloom.sceneHeight}   Output ${Gdx.graphics.backBufferWidth}x${Gdx.graphics.backBufferHeight}"
                elapsed = 0f
                count = 0
                submitMs = 0f
            }
        }
        // Draw the overlay after sampling, outside the game's own counters.
        ui.begin()
        val k = ui.k
        val x = ui.w - 354f * k
        ui.rect(x, ui.h - 100f * k, 354f * k, 100f * k, Ui.INK, 0.85f)
        ui.text(ui.body, summary, x + 10f * k, ui.h - 17f * k, 16f * k, Ui.GOLD)
        ui.text(ui.body, workload, x + 10f * k, ui.h - 39f * k, 16f * k, Ui.CREAM)
        ui.text(ui.body, display, x + 10f * k, ui.h - 61f * k, 16f * k, Ui.CREAM)
        ui.text(ui.body, breakdown, x + 10f * k, ui.h - 83f * k, 16f * k, Ui.CREAM)
        ui.end()
    }
}
