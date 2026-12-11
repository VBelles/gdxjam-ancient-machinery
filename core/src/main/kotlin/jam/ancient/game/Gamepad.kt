package jam.ancient.game

import kotlin.math.abs

/** Fills [Gamepad.raw] from the platform: axes LX LY RX RY (-1..1), triggers LT RT (0..1), then the [Gamepad] buttons (0 / 1). */
fun interface GamepadSource {
    fun poll(raw: FloatArray): Boolean
}

/** The first connected pad in the standard (Xbox) layout, polled once a frame. */
object Gamepad {
    const val LX = 0
    const val LY = 1
    const val RX = 2
    const val RY = 3
    const val LT = 4
    const val RT = 5

    const val A = 0
    const val B = 1
    const val X = 2
    const val Y = 3
    const val LB = 4
    const val RB = 5
    const val BACK = 6
    const val START = 7
    const val LS = 8
    const val RS = 9
    const val UP = 10
    const val DOWN = 11
    const val LEFT = 12
    const val RIGHT = 13
    const val BUTTONS = 14
    const val SIZE = 6 + BUTTONS

    var source: GamepadSource? = null
    val raw = FloatArray(SIZE)
    var connected = false
        private set
    private val down = BooleanArray(BUTTONS)
    private val was = BooleanArray(BUTTONS)

    fun poll() {
        for (i in 0 until BUTTONS) was[i] = down[i]
        raw.fill(0f)
        connected = source?.poll(raw) == true
        for (i in 0 until BUTTONS) down[i] = connected && raw[6 + i] > 0.5f
    }

    fun held(button: Int): Boolean = down[button]
    fun pressed(button: Int): Boolean = down[button] && !was[button]
    fun released(button: Int): Boolean = !down[button] && was[button]

    /** Stick axis with a radial-ish dead zone, rescaled so it still reaches 1. */
    fun axis(i: Int): Float {
        val v = raw[i]
        if (abs(v) < DEAD_ZONE) return 0f
        return (v - DEAD_ZONE * Math.signum(v)) / (1f - DEAD_ZONE)
    }

    fun trigger(i: Int): Boolean = raw[i] > 0.4f

    private const val DEAD_ZONE = 0.22f
}
