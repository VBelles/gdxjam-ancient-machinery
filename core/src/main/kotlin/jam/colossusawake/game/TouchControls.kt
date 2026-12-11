package jam.colossusawake.game

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.utils.Align
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * On-screen controls for touch screens: a floating move stick on the left half, a floating camera stick on the right
 * half, and action buttons in the bottom-right corner plus a pause button at the top. Works in UI pixels, y up.
 */
class TouchControls {
    class Stick {
        var homeX = 0f
        var homeY = 0f
        var active = false
        var pointer = -1
        var baseX = 0f
        var baseY = 0f
        var knobX = 0f
        var knobY = 0f

        /** Deflection, -1..1 on each axis (y up). */
        var valueX = 0f
        var valueY = 0f

        val magnitude: Float get() = min(1f, sqrt(valueX * valueX + valueY * valueY))
    }

    class Button(val label: String) {
        var x = 0f
        var y = 0f
        var radius = 50f
        var pointer = -1
        var enabled = true
        var justPressed = false

        fun hit(px: Float, py: Float): Boolean {
            val r = radius * 1.18f
            return (px - x) * (px - x) + (py - y) * (py - y) <= r * r
        }
    }

    val move = Stick()
    val look = Stick()
    val attack = Button("ATTACK")
    val jump = Button("JUMP")
    val interact = Button("E")
    val lock = Button("LOCK")
    val pause = Button("II")
    private val buttons = listOf(pause, attack, jump, interact, lock)

    private var w = 0f
    private var h = 0f
    private var stickR = 90f

    private fun layout(sw: Float, sh: Float) {
        if (sw == w && sh == h) return
        w = sw
        h = sh
        val u = min(sh, sw * 0.62f)
        val mx = max(sw * 0.05f, u * 0.075f)
        val my = sh * 0.085f
        stickR = u * 0.125f
        val gap = u * 0.032f

        move.homeX = mx + stickR
        move.homeY = my + stickR * 1.15f

        attack.radius = u * 0.092f
        attack.x = sw - mx - attack.radius * 1.05f
        attack.y = my + attack.radius * 1.35f

        jump.radius = u * 0.076f
        val dj = attack.radius + jump.radius + gap
        jump.x = attack.x - dj * 0.985f
        jump.y = attack.y - dj * 0.174f

        interact.radius = u * 0.072f
        val di = attack.radius + interact.radius + gap
        interact.x = attack.x - di * 0.242f
        interact.y = attack.y + di * 0.970f

        lock.radius = u * 0.06f
        lock.x = interact.x
        lock.y = interact.y + interact.radius + lock.radius + gap

        pause.radius = u * 0.05f
        pause.x = sw - mx - pause.radius - u * 0.17f
        pause.y = sh - my * 0.7f - pause.radius

        look.homeX = jump.x - jump.radius - stickR - u * 0.045f
        look.homeY = my + stickR * 1.25f
    }

    fun touchDown(px: Float, py: Float, pointer: Int, sw: Float, sh: Float) {
        layout(sw, sh)
        for (b in buttons) {
            if (b.enabled && b.pointer < 0 && b.hit(px, py)) {
                b.pointer = pointer
                b.justPressed = true
                return
            }
        }
        val stick = if (px < w * 0.5f) move else look
        if (stick.active) return
        stick.active = true
        stick.pointer = pointer
        val pad = stickR + 12f
        stick.baseX = px.coerceIn(min(pad, w * 0.5f), max(pad, w - pad))
        stick.baseY = py.coerceIn(min(pad, h * 0.5f), max(pad, h - pad))
        updateStick(stick, px, py)
    }

    fun touchDragged(px: Float, py: Float, pointer: Int) {
        if (move.active && move.pointer == pointer) updateStick(move, px, py)
        if (look.active && look.pointer == pointer) updateStick(look, px, py)
    }

    fun touchUp(pointer: Int) {
        for (s in arrayOf(move, look)) if (s.active && s.pointer == pointer) release(s)
        for (b in buttons) if (b.pointer == pointer) b.pointer = -1
    }

    fun releaseAll() {
        release(move)
        release(look)
        for (b in buttons) {
            b.pointer = -1
            b.justPressed = false
        }
    }

    fun consume(b: Button): Boolean {
        val v = b.justPressed && b.enabled
        b.justPressed = false
        return v
    }

    /** Camera stick with a soft response curve, -1..1. */
    fun lookX(): Float = curve(look.valueX)
    fun lookY(): Float = curve(look.valueY)

    private fun curve(v: Float): Float {
        val a = abs(v)
        if (a < DEAD_ZONE) return 0f
        val t = (a - DEAD_ZONE) / (1f - DEAD_ZONE)
        return if (v < 0f) -t * t else t * t
    }

    private fun updateStick(s: Stick, px: Float, py: Float) {
        var dx = px - s.baseX
        var dy = py - s.baseY
        val len = sqrt(dx * dx + dy * dy)
        if (len > stickR) {
            dx *= stickR / len
            dy *= stickR / len
        }
        s.knobX = s.baseX + dx
        s.knobY = s.baseY + dy
        val nx = dx / stickR
        val ny = dy / stickR
        val mag = sqrt(nx * nx + ny * ny)
        if (mag < DEAD_ZONE) {
            s.valueX = 0f
            s.valueY = 0f
        } else {
            val scaled = (mag - DEAD_ZONE) / (1f - DEAD_ZONE) / max(mag, 1e-4f)
            s.valueX = nx * scaled
            s.valueY = ny * scaled
        }
    }

    private fun release(s: Stick) {
        s.active = false
        s.pointer = -1
        s.valueX = 0f
        s.valueY = 0f
    }

    /** [prompt] lights the interact button while something is in reach. */
    fun draw(ui: Ui, prompt: Boolean, time: Float) {
        layout(ui.w, ui.h)
        val sh = ui.shapes()
        for (s in arrayOf(move, look)) {
            val bx = if (s.active) s.baseX else s.homeX
            val by = if (s.active) s.baseY else s.homeY
            val kx = if (s.active) s.knobX else s.homeX
            val ky = if (s.active) s.knobY else s.homeY
            val a = if (s.active) 1f else 0.6f
            disc(sh, bx, by, stickR, RIM, 0.35f * a)
            disc(sh, bx, by, stickR * 0.94f, FILL, 0.5f * a)
            disc(sh, kx, ky, stickR * 0.44f, RIM, 0.7f * a)
            disc(sh, kx, ky, stickR * 0.38f, KNOB, 0.8f * a)
        }
        val pulse = 0.75f + 0.25f * kotlin.math.sin(time * 5.2f)
        for (b in buttons) {
            if (!b.enabled) continue
            val down = b.pointer >= 0
            val lit = b === interact && prompt
            val a = when {
                down -> 1f
                lit -> pulse
                b === interact -> 0.45f
                else -> 0.75f
            }
            disc(ui.shapes(), b.x, b.y, b.radius, if (lit || down) Ui.GOLD else RIM, 0.8f * a)
            disc(ui.shapes(), b.x, b.y, b.radius * 0.91f, if (down) PRESSED else FILL, 0.92f * a)
            val px = if (b.label.length <= 2) b.radius * 0.7f else b.radius * 0.36f
            ui.text(ui.heading, b.label, b.x, b.y, px, Ui.CREAM, Align.center, a, shadow = false)
        }
    }

    private fun disc(sh: com.badlogic.gdx.graphics.glutils.ShapeRenderer, x: Float, y: Float, r: Float, c: Color, a: Float) {
        sh.color = tmp.set(c.r, c.g, c.b, c.a * a)
        sh.circle(x, y, r, 40)
    }

    private val tmp = Color()

    companion object {
        const val SPRINT = 0.92f
        private const val DEAD_ZONE = 0.12f
        private val FILL = Color(0.1f, 0.07f, 0.05f, 1f)
        private val PRESSED = Color(0.32f, 0.2f, 0.08f, 1f)
        private val RIM = Color(0.95f, 0.86f, 0.7f, 1f)
        private val KNOB = Color(0.85f, 0.72f, 0.5f, 1f)
    }
}
