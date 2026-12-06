package jam.ancient

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.utils.ScreenUtils

class AncientMachinery : ApplicationAdapter() {
    private lateinit var shapes: ShapeRenderer
    private var angle = 0f
    private var direction = 1f

    private val bronze = Color(0.72f, 0.45f, 0.20f, 1f)
    private val verdigris = Color(0.26f, 0.60f, 0.52f, 1f)

    override fun create() {
        shapes = ShapeRenderer()
    }

    override fun render() {
        if (Gdx.input.justTouched()) direction = -direction
        angle += direction * 45f * Gdx.graphics.deltaTime

        ScreenUtils.clear(0.08f, 0.07f, 0.06f, 1f)
        val cx = Gdx.graphics.width / 2f
        val cy = Gdx.graphics.height / 2f
        shapes.projectionMatrix.setToOrtho2D(0f, 0f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat())
        shapes.begin(ShapeRenderer.ShapeType.Filled)
        gear(cx - 90f, cy, 100f, 16, angle, bronze)
        gear(cx + 105f, cy, 75f, 12, -angle * 16f / 12f + 15f, verdigris)
        shapes.end()
    }

    private fun gear(x: Float, y: Float, radius: Float, teeth: Int, rotation: Float, color: Color) {
        shapes.color = color
        shapes.circle(x, y, radius * 0.85f, 48)
        val step = 360f / teeth
        for (i in 0 until teeth) {
            val a = rotation + i * step
            shapes.rect(
                x + MathUtils.cosDeg(a) * radius * 0.85f - 10f, y + MathUtils.sinDeg(a) * radius * 0.85f - 10f,
                10f, 10f, 20f, 20f, 1f, 1f, a,
            )
        }
        shapes.color = Color.BLACK
        shapes.circle(x, y, radius * 0.2f, 24)
    }

    override fun dispose() {
        shapes.dispose()
    }
}
