package jam.ancient.input

import com.badlogic.gdx.Gdx
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * On-screen controls for touch devices: two floating joysticks (move on the left half,
 * camera on the right half) and three action buttons (jump, attack, interact).
 *
 * Everything lives in the same 720-high virtual space the HUD uses, so layout and drawing agree.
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

        /** Normalized deflection, -1..1 on each axis (y up). */
        var valueX = 0f
        var valueY = 0f

        val magnitude: Float get() = min(1f, sqrt(valueX * valueX + valueY * valueY))

        fun drawBaseX() = if (active) baseX else homeX
        fun drawBaseY() = if (active) baseY else homeY
        fun drawKnobX() = if (active) knobX else homeX
        fun drawKnobY() = if (active) knobY else homeY
    }

    class Button(val label: String) {
        var x = 0f
        var y = 0f
        var radius = 50f
        var pointer = -1
        val pressed: Boolean get() = pointer >= 0
        internal var justPressed = false

        fun hit(px: Float, py: Float): Boolean {
            val dx = px - x
            val dy = py - y
            val r = radius * 1.18f
            return dx * dx + dy * dy <= r * r
        }
    }

    var screenW = 1280f
        private set
    val screenH = 720f

    var uiUnit = 720f
        private set
    var stickRadius = 90f
        private set
    var knobRadius = 39.6f
        private set
    var borderWidth = 6.1f
        private set
    var marginX = 64f
        private set
    var marginY = 61.2f
        private set

    val move = Stick()
    val look = Stick()

    val attack = Button("ATTACK")
    val jump = Button("JUMP")
    val interact = Button("E")
    val buttons = listOf(attack, jump, interact)

    /** Set by the game each frame so the HUD can highlight relevant buttons. */
    var interactAvailable = false
    var attackAvailable = false
    var attackUrgent = false

    init {
        computeLayout(1280f, 720f)
    }

    private fun computeLayout(w: Float, h: Float) {
        screenW = w
        uiUnit = min(h, w * 0.62f)
        marginX = max(w * 0.05f, uiUnit * 0.075f)
        marginY = h * 0.085f
        stickRadius = uiUnit * 0.125f
        knobRadius = stickRadius * 0.44f
        borderWidth = uiUnit * 0.0085f

        val attackR = uiUnit * 0.092f
        val jumpR = uiUnit * 0.076f
        val interactR = uiUnit * 0.072f
        val btnGap = uiUnit * 0.032f

        move.homeX = marginX + stickRadius
        move.homeY = marginY + stickRadius * 1.15f

        attack.radius = attackR
        attack.x = w - marginX - attackR * 1.05f
        attack.y = marginY + attackR * 1.35f

        jump.radius = jumpR
        val dj = attackR + jumpR + btnGap
        jump.x = attack.x - dj * 0.985f
        jump.y = attack.y - dj * 0.174f

        interact.radius = interactR
        val di = attackR + interactR + btnGap
        interact.x = attack.x - di * 0.242f
        interact.y = attack.y + di * 0.970f

        look.homeX = (jump.x - jump.radius) - stickRadius - uiUnit * 0.045f
        look.homeY = marginY + stickRadius * 1.25f
    }

    fun updateLayout() {
        val bw = Gdx.graphics.backBufferWidth.coerceAtLeast(1)
        val bh = Gdx.graphics.backBufferHeight.coerceAtLeast(1)
        val w = screenH * (bw.toFloat() / bh.toFloat())
        computeLayout(w, screenH)
    }

    private fun toVirtualX(x: Int): Float = x.toFloat() / Gdx.graphics.width.coerceAtLeast(1) * screenW
    private fun toVirtualY(y: Int): Float = (1f - y.toFloat() / Gdx.graphics.height.coerceAtLeast(1)) * screenH

    fun hitsRect(screenX: Int, screenY: Int, x: Float, y: Float, w: Float, h: Float): Boolean {
        updateLayout()
        val vx = toVirtualX(screenX)
        val vy = toVirtualY(screenY)
        return vx in x..(x + w) && vy in y..(y + h)
    }

    fun touchDown(screenX: Int, screenY: Int, pointer: Int) {
        updateLayout()
        val vx = toVirtualX(screenX)
        val vy = toVirtualY(screenY)

        for (b in buttons) {
            if (b.pointer < 0 && b.hit(vx, vy)) {
                b.pointer = pointer
                b.justPressed = true
                return
            }
        }

        val stick = if (vx < screenW * 0.5f) move else look
        if (stick.active) return
        stick.active = true
        stick.pointer = pointer
        val pad = stickRadius + 12f
        val minX = min(pad, screenW * 0.5f)
        val maxX = max(minX, screenW - pad)
        val minY = min(pad, screenH * 0.5f)
        val maxY = max(minY, screenH - pad)
        stick.baseX = vx.coerceIn(minX, maxX)
        stick.baseY = vy.coerceIn(minY, maxY)
        updateStick(stick, vx, vy)
    }

    fun touchDragged(screenX: Int, screenY: Int, pointer: Int) {
        val vx = toVirtualX(screenX)
        val vy = toVirtualY(screenY)
        if (move.active && move.pointer == pointer) updateStick(move, vx, vy)
        if (look.active && look.pointer == pointer) updateStick(look, vx, vy)
    }

    fun touchUp(pointer: Int) {
        for (stick in arrayOf(move, look)) {
            if (stick.active && stick.pointer == pointer) releaseStick(stick)
        }
        for (b in buttons) {
            if (b.pointer == pointer) b.pointer = -1
        }
    }

    fun releaseAll() {
        releaseStick(move)
        releaseStick(look)
        for (b in buttons) {
            b.pointer = -1
            b.justPressed = false
        }
    }

    fun consumeJustPressed(button: Button): Boolean {
        val v = button.justPressed
        button.justPressed = false
        return v
    }

    /** Camera stick output in radians to add this frame, with a soft response curve. */
    fun lookYawDelta(dt: Float): Float = -curve(look.valueX) * LOOK_YAW_SPEED * dt
    fun lookPitchDelta(dt: Float): Float = -curve(look.valueY) * LOOK_PITCH_SPEED * dt

    private fun curve(v: Float): Float {
        val a = abs(v)
        if (a < DEAD_ZONE) return 0f
        val t = (a - DEAD_ZONE) / (1f - DEAD_ZONE)
        return t * t * (if (v < 0f) -1f else 1f)
    }

    private fun updateStick(stick: Stick, vx: Float, vy: Float) {
        var dx = vx - stick.baseX
        var dy = vy - stick.baseY
        val len = sqrt(dx * dx + dy * dy)
        if (len > stickRadius) {
            dx *= stickRadius / len
            dy *= stickRadius / len
        }
        stick.knobX = stick.baseX + dx
        stick.knobY = stick.baseY + dy
        val nx = dx / stickRadius
        val ny = dy / stickRadius
        val mag = sqrt(nx * nx + ny * ny)
        if (mag < DEAD_ZONE) {
            stick.valueX = 0f
            stick.valueY = 0f
        } else {
            // Rescale so the dead zone edge maps to zero and the rim to full deflection.
            val scaled = (mag - DEAD_ZONE) / (1f - DEAD_ZONE) / max(mag, 1e-4f)
            stick.valueX = nx * scaled
            stick.valueY = ny * scaled
        }
    }

    private fun releaseStick(stick: Stick) {
        stick.active = false
        stick.pointer = -1
        stick.valueX = 0f
        stick.valueY = 0f
    }

    companion object {
        const val SPRINT_THRESHOLD = 0.92f
        private const val DEAD_ZONE = 0.12f
        private const val LOOK_YAW_SPEED = 2.8f
        private const val LOOK_PITCH_SPEED = 1.7f
    }
}
