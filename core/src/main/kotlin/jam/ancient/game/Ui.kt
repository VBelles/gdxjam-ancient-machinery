package jam.ancient.game

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.OrthographicCamera
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.utils.Align
import com.badlogic.gdx.utils.Disposable
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** 2D drawing for the HUD and menus: baked fonts, life crystals, keycaps and soft overlays. Switches between shapes and text lazily. */
class Ui(private val shapes: ShapeRenderer, private val batch: SpriteBatch) : Disposable {
    class Font(val font: BitmapFont, val base: Float)

    val title = font("title", 112f)
    val heading = font("heading", 44f)
    val body = font("body", 30f)

    private val heartFull = heartTexture(true)
    private val heartEmpty = heartTexture(false)
    private val layout = GlyphLayout()
    private val cam = OrthographicCamera()
    private val tmpColor = Color()
    private var mode = 0

    var w = 0f
        private set
    var h = 0f
        private set

    /** Pixels per design unit; the layout is designed for a 720 px tall screen. */
    val k: Float get() = (h / 720f).coerceIn(0.55f, 2.2f)

    private fun font(name: String, base: Float): Font {
        val f = BitmapFont(Gdx.files.internal("fonts/$name.fnt"))
        f.regions.forEach { it.texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear) }
        f.setUseIntegerPositions(false)
        return Font(f, base)
    }

    fun begin() {
        w = Gdx.graphics.width.toFloat()
        h = Gdx.graphics.height.toFloat()
        cam.setToOrtho(false, w, h)
        cam.update()
        shapes.projectionMatrix = cam.combined
        batch.projectionMatrix = cam.combined
        mode = 0
    }

    fun end() {
        if (mode == 1) shapes.end()
        if (mode == 2) batch.end()
        mode = 0
    }

    fun shapes(): ShapeRenderer {
        if (mode == 2) batch.end()
        if (mode != 1) shapes.begin(ShapeRenderer.ShapeType.Filled)
        mode = 1
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        return shapes
    }

    private fun sprites(): SpriteBatch {
        if (mode == 1) shapes.end()
        if (mode != 2) batch.begin()
        mode = 2
        return batch
    }

    fun measure(f: Font, s: String, px: Float): Float {
        f.font.data.setScale(px / f.base)
        layout.setText(f.font, s)
        return layout.width
    }

    /** Draws [s] vertically centred on [y]; returns its width. */
    fun text(f: Font, s: String, x: Float, y: Float, px: Float, c: Color, align: Int = Align.left, alpha: Float = 1f, shadow: Boolean = true): Float {
        if (alpha <= 0.01f || s.isEmpty()) return 0f
        val b = sprites()
        f.font.data.setScale(px / f.base)
        layout.setText(f.font, s)
        val dx = when {
            Align.isCenterHorizontal(align) -> -layout.width * 0.5f
            Align.isRight(align) -> -layout.width
            else -> 0f
        }
        val top = y + layout.height * 0.5f
        if (shadow) {
            val o = max(1f, px * 0.035f)
            f.font.color = tmpColor.set(0.05f, 0.03f, 0.02f, 0.5f * alpha * c.a)
            f.font.draw(b, s, x + dx + o, top - o)
        }
        f.font.color = tmpColor.set(c.r, c.g, c.b, c.a * alpha)
        f.font.draw(b, s, x + dx, top)
        return layout.width
    }

    fun rect(x: Float, y: Float, rw: Float, rh: Float, c: Color, alpha: Float = 1f) {
        val s = shapes()
        s.color = tmpColor.set(c.r, c.g, c.b, c.a * alpha)
        s.rect(x, y, rw, rh)
    }

    /** Rounded rectangle with an optional 1-unit border. */
    fun panel(x: Float, y: Float, pw: Float, ph: Float, r: Float, fill: Color, border: Color? = null, alpha: Float = 1f) {
        if (border != null) roundRect(x - 1.5f, y - 1.5f, pw + 3f, ph + 3f, r + 1.5f, border, alpha)
        roundRect(x, y, pw, ph, r, fill, alpha)
    }

    private fun roundRect(x: Float, y: Float, rw: Float, rh: Float, r: Float, c: Color, alpha: Float) {
        val s = shapes()
        s.color = tmpColor.set(c.r, c.g, c.b, c.a * alpha)
        val rr = min(r, min(rw, rh) * 0.5f)
        s.rect(x + rr, y, rw - 2 * rr, rh)
        s.rect(x, y + rr, rr, rh - 2 * rr)
        s.rect(x + rw - rr, y + rr, rr, rh - 2 * rr)
        s.arc(x + rr, y + rr, rr, 180f, 90f, 6)
        s.arc(x + rw - rr, y + rr, rr, 270f, 90f, 6)
        s.arc(x + rw - rr, y + rh - rr, rr, 0f, 90f, 6)
        s.arc(x + rr, y + rh - rr, rr, 90f, 90f, 6)
    }

    fun diamond(cx: Float, cy: Float, r: Float, c: Color, alpha: Float = 1f) {
        val s = shapes()
        s.color = tmpColor.set(c.r, c.g, c.b, c.a * alpha)
        s.triangle(cx - r, cy, cx, cy + r, cx + r, cy)
        s.triangle(cx - r, cy, cx, cy - r, cx + r, cy)
    }

    /** Darkness everywhere except a soft hole of radius [r] around (cx, cy). */
    fun spotlight(cx: Float, cy: Float, r: Float, c: Color, alpha: Float) {
        val s = shapes()
        val far = (w + h) * 1.5f
        val inner = Color(c.r, c.g, c.b, 0f)
        val outer = Color(c.r, c.g, c.b, alpha)
        val n = 48
        for (i in 0 until n) {
            val a0 = i * MathUtils.PI2 / n
            val a1 = (i + 1) * MathUtils.PI2 / n
            val c0 = cos(a0); val s0 = sin(a0); val c1 = cos(a1); val s1 = sin(a1)
            val r1 = r * 2.6f
            s.triangle(cx + c0 * r, cy + s0 * r, cx + c1 * r, cy + s1 * r, cx + c1 * r1, cy + s1 * r1, inner, inner, outer)
            s.triangle(cx + c0 * r, cy + s0 * r, cx + c1 * r1, cy + s1 * r1, cx + c0 * r1, cy + s0 * r1, inner, outer, outer)
            s.triangle(cx + c0 * r1, cy + s0 * r1, cx + c1 * r1, cy + s1 * r1, cx + c1 * far, cy + s1 * far, outer, outer, outer)
            s.triangle(cx + c0 * r1, cy + s0 * r1, cx + c1 * far, cy + s1 * far, cx + c0 * far, cy + s0 * far, outer, outer, outer)
        }
    }

    /** Vertical fade from [bottom] alpha at y0 to [top] alpha at y1. */
    fun gradient(y0: Float, y1: Float, c: Color, bottom: Float, top: Float) {
        val s = shapes()
        val cb = Color(c.r, c.g, c.b, bottom)
        val ct = Color(c.r, c.g, c.b, top)
        s.rect(0f, y0, w, y1 - y0, cb, cb, ct, ct)
    }

    /** Horizontal fade from [left] alpha at x0 to [right] alpha at x1. */
    fun hgradient(x0: Float, x1: Float, c: Color, left: Float, right: Float) {
        val s = shapes()
        val cl = Color(c.r, c.g, c.b, left)
        val cr = Color(c.r, c.g, c.b, right)
        s.rect(x0, 0f, x1 - x0, h, cl, cr, cr, cl)
    }

    fun heart(cx: Float, cy: Float, size: Float, full: Boolean, alpha: Float = 1f, tint: Color = Color.WHITE) {
        val b = sprites()
        b.setColor(tint.r, tint.g, tint.b, alpha)
        b.draw(if (full) heartFull else heartEmpty, cx - size * 0.5f, cy - size * 0.5f, size, size)
        b.setColor(1f, 1f, 1f, 1f)
    }

    /** A keycap with [key] on it followed by [label]; returns the total width. */
    /** One keycap with its bottom-left corner at (x, y). */
    fun keycap(x: Float, y: Float, kw: Float, kh: Float, key: String, alpha: Float) {
        panel(x, y, kw, kh, 4f * k, KEY_FILL, KEY_EDGE, alpha)
        text(body, key, x + kw * 0.5f, y + kh * 0.5f + 1f * k, kh * 0.6f, KEY_TEXT, Align.center, alpha, shadow = false)
    }

    /** A mouse with its left button lit, bottom-left corner at (x, y), [mh] tall. */
    fun mouseIcon(x: Float, y: Float, mh: Float, alpha: Float) {
        val mw = mh * 0.68f
        panel(x, y, mw, mh, mw * 0.46f, KEY_FILL, KEY_EDGE, alpha)
        roundRect(x + mw * 0.12f, y + mh * 0.56f, mw * 0.34f, mh * 0.34f, mw * 0.16f, GOLD, alpha * 0.9f)
        rect(x + mw * 0.5f - 0.75f * k, y + mh * 0.52f, 1.5f * k, mh * 0.4f, KEY_EDGE, alpha)
    }

    /** Small caption next to a control icon, vertically centred on [y]; returns its width. */
    fun hintLabel(label: String, x: Float, y: Float, alpha: Float): Float = text(body, label, x, y, 17f * k, HINT_TEXT, alpha = alpha)

    fun keyHint(key: String, label: String, x: Float, y: Float, alpha: Float): Float {
        val px = 17f * k
        val kw = max(measure(body, key, px) + 14f * k, 26f * k)
        val kh = 26f * k
        panel(x, y - kh * 0.5f, kw, kh, 5f * k, KEY_FILL, KEY_EDGE, alpha)
        text(body, key, x + kw * 0.5f, y + 1f * k, px, KEY_TEXT, Align.center, alpha, shadow = false)
        val lw = text(body, label, x + kw + 7f * k, y, 18f * k, HINT_TEXT, alpha = alpha)
        return kw + 7f * k + lw
    }

    override fun dispose() {
        title.font.dispose(); heading.font.dispose(); body.font.dispose()
        heartFull.dispose(); heartEmpty.dispose()
    }

    companion object {
        val GOLD = Color(1f, 0.82f, 0.48f, 1f)
        val CREAM = Color(0.98f, 0.94f, 0.86f, 1f)
        val DIM = Color(0.78f, 0.72f, 0.64f, 1f)
        val INK = Color(0.06f, 0.04f, 0.03f, 1f)
        val BLOOD = Color(0.55f, 0.04f, 0.03f, 1f)
        private val KEY_FILL = Color(0.10f, 0.08f, 0.06f, 0.88f)
        private val KEY_EDGE = Color(0.95f, 0.82f, 0.6f, 0.55f)
        private val KEY_TEXT = Color(1f, 0.93f, 0.8f, 1f)
        private val HINT_TEXT = Color(1f, 0.96f, 0.9f, 0.9f)

        /** Life crystal like the altar's: a faceted cyan shard with a soft glow, or an empty stone socket. 4x supersampled. */
        private fun heartTexture(full: Boolean): Texture {
            val n = 64
            val pm = Pixmap(n, n, Pixmap.Format.RGBA8888)
            pm.blending = Pixmap.Blending.None
            fun shard(x: Float, y: Float) = abs(x) / 0.46f + abs(y) / 1.0f
            for (py in 0 until n) for (px in 0 until n) {
                var r = 0f; var g = 0f; var b = 0f; var a = 0f
                for (sy in 0 until 4) for (sx in 0 until 4) {
                    val x = ((px + (sx + 0.5f) / 4f) / n - 0.5f) * 2.4f
                    val y = (0.5f - (py + (sy + 0.5f) / 4f) / n) * 2.4f
                    fun add(cr: Float, cg: Float, cb: Float, ca: Float) { r += cr * ca; g += cg * ca; b += cb * ca; a += ca }
                    val d = shard(x, y)
                    when {
                        d <= 0.86f -> if (full) {
                            val facet = if (x < 0f) 1f else 0.62f
                            val lift = if (y > 0f) 1f else 0.78f
                            val ridge = (1f - abs(x) / 0.05f).coerceIn(0f, 1f) * 0.35f
                            val l = facet * lift
                            add(0.22f * l + ridge, 0.80f * l + ridge, 0.92f * l + ridge * 0.8f, 1f)
                        } else add(0.09f, 0.07f, 0.06f, 0.7f)
                        d <= 1f -> if (full) add(0.04f, 0.16f, 0.20f, 1f) else add(0.85f, 0.75f, 0.6f, 0.75f)
                        full -> add(0.35f, 0.9f, 1f, 0.32f * (1f - (d - 1f) / 0.55f).coerceIn(0f, 1f).let { it * it })
                    }
                }
                if (a > 0f) pm.drawPixel(px, py, Color.rgba8888((r / a).coerceAtMost(1f), (g / a).coerceAtMost(1f), (b / a).coerceAtMost(1f), a / 16f))
                else pm.drawPixel(px, py, 0)
            }
            return Texture(pm).also {
                it.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
                pm.dispose()
            }
        }
    }
}

/** Title, pause, options, credits and the death screen. Keyboard, mouse and touch. */
class Menu(private val ui: Ui, private val host: Host) {
    interface Host {
        val canContinue: Boolean
        val canQuit: Boolean
        fun onContinue()
        fun onNewGame()
        fun onResume()
        fun onRetry()
        fun onExitToMenu()
        fun onQuit()
        fun onSettingsChanged()
    }

    enum class Screen { NONE, TITLE, PAUSE, OPTIONS, CREDITS, DEAD, ROLL }

    private class Item(
        val label: String,
        val action: (() -> Unit)? = null,
        val slider: ((Float?) -> Float)? = null,
        val toggle: ((Boolean?) -> Boolean)? = null,
        val choices: Array<String>? = null,
        val choice: ((Int?) -> Int)? = null,
    )

    var screen = Screen.NONE
        private set
    private var parent = Screen.TITLE
    private var items: List<Item> = emptyList()
    private var sel = 0
    private var t = 0f
    private var rollDone: (() -> Unit)? = null
    private val hitY = FloatArray(12)
    private var hitX0 = 0f
    private var hitX1 = 0f
    private var hitH = 0f
    private var sliderX0 = 0f
    private var sliderX1 = 0f

    /** Screen-space spot (pixels, y up) the death screen keeps lit. */
    val deathSpot = com.badlogic.gdx.math.Vector2()

    val active: Boolean get() = screen != Screen.NONE

    /** True while the world should stand still underneath. */
    val freezesGame: Boolean get() = screen == Screen.PAUSE || (screen == Screen.OPTIONS && parent == Screen.PAUSE)

    fun open(s: Screen) {
        if (s == Screen.OPTIONS || s == Screen.CREDITS) parent = if (screen == Screen.OPTIONS || screen == Screen.CREDITS) parent else screen
        screen = s
        t = 0f
        sel = 0
        items = when (s) {
            Screen.TITLE -> buildList {
                if (host.canContinue) add(Item("Continue", action = { host.onContinue() }))
                add(Item("New Game", action = { host.onNewGame() }))
                add(Item("Options", action = { open(Screen.OPTIONS) }))
                add(Item("Credits", action = { open(Screen.CREDITS) }))
                if (host.canQuit) add(Item("Quit", action = { host.onQuit() }))
            }
            Screen.PAUSE -> listOf(
                Item("Resume", action = { close(); host.onResume() }),
                Item("Options", action = { open(Screen.OPTIONS) }),
                Item("Exit to Menu", action = { host.onExitToMenu() }),
            )
            Screen.DEAD -> listOf(
                Item("Try Again", action = { close(); host.onRetry() }),
                Item("Exit to Menu", action = { host.onExitToMenu() }),
            )
            Screen.OPTIONS -> listOf(
                Item("Master Volume", slider = { v -> v?.let { Settings.master = it }; Settings.master }),
                Item("Music", slider = { v -> v?.let { Settings.music = it }; Settings.music }),
                Item("Sound Effects", slider = { v -> v?.let { Settings.sfx = it }; Settings.sfx }),
                Item("Camera Speed", slider = { v -> v?.let { Settings.cameraSpeed = 0.4f + it * 1.6f }; (Settings.cameraSpeed - 0.4f) / 1.6f }),
                Item("Invert Camera", toggle = { v -> v?.let { Settings.invertY = it }; Settings.invertY }),
                Item("Graphics", choices = arrayOf("Low", "Medium", "High"), choice = { v -> v?.let { Settings.quality = it }; Settings.quality }),
                Item("Back", action = { back() }),
            )
            Screen.CREDITS, Screen.ROLL, Screen.NONE -> emptyList()
        }
    }

    /** Scrolls the credits over black, then calls [done]. */
    fun rollCredits(done: () -> Unit) {
        open(Screen.ROLL)
        rollDone = done
    }

    fun close() {
        screen = Screen.NONE
    }

    private fun back() {
        when (screen) {
            Screen.OPTIONS -> { Settings.save(); host.onSettingsChanged(); returnTo(parent) }
            Screen.CREDITS -> returnTo(parent)
            Screen.PAUSE -> { close(); host.onResume() }
            Screen.ROLL -> finishRoll()
            else -> Unit
        }
    }

    private fun returnTo(s: Screen) {
        val from = if (screen == Screen.OPTIONS) "Options" else "Credits"
        open(s)
        sel = items.indexOfFirst { it.label == from }.coerceAtLeast(0)
    }

    private fun finishRoll() {
        val d = rollDone
        rollDone = null
        close()
        d?.invoke()
    }

    // ------------------------------------------------------------------ input

    fun keyDown(key: Int): Boolean {
        if (!active) return false
        when (key) {
            Input.Keys.UP, Input.Keys.W -> move(-1)
            Input.Keys.DOWN, Input.Keys.S -> move(1)
            Input.Keys.LEFT, Input.Keys.A -> adjust(-1)
            Input.Keys.RIGHT, Input.Keys.D -> adjust(1)
            Input.Keys.ENTER, Input.Keys.SPACE, Input.Keys.E, Input.Keys.NUMPAD_ENTER -> activate()
            Input.Keys.ESCAPE, Input.Keys.BACKSPACE -> back()
            else -> return screen != Screen.NONE
        }
        return true
    }

    private fun move(d: Int) {
        if (items.isEmpty()) return
        sel = (sel + d + items.size) % items.size
        Audio.play("target_lock", 0.4f, jitter = 0f)
    }

    private fun adjust(d: Int) {
        val it = items.getOrNull(sel) ?: return
        it.slider?.let { s -> s((s(null) + d * 0.1f).coerceIn(0f, 1f)); host.onSettingsChanged(); Audio.play("plate_click", 0.5f, jitter = 0f) }
        it.toggle?.let { tg -> tg(!tg(null)); host.onSettingsChanged(); Audio.play("plate_click", 0.6f, jitter = 0f) }
        it.choice?.let { c ->
            val n = it.choices!!.size
            c((c(null) + d + n) % n); host.onSettingsChanged(); Audio.play("plate_click", 0.6f, jitter = 0f)
        }
    }

    private fun activate() {
        if (screen == Screen.CREDITS || screen == Screen.ROLL) { back(); return }
        val it = items.getOrNull(sel) ?: return
        when {
            it.action != null -> { Audio.play("gear_aligned", 0.55f, pitch = 1.3f, jitter = 0f); it.action.invoke() }
            it.toggle != null -> adjust(1)
            it.choice != null -> adjust(1)
            it.slider != null -> adjust(1)
        }
    }

    /** Pointer in screen pixels (y down). */
    fun pointerMoved(x: Int, y: Int): Boolean {
        if (!active) return false
        val i = itemAt(x.toFloat(), ui.h - y)
        if (i >= 0 && i != sel) sel = i
        return true
    }

    fun pointerDown(x: Int, y: Int): Boolean {
        if (!active) return false
        if (screen == Screen.CREDITS || screen == Screen.ROLL) { back(); return true }
        val fx = x.toFloat()
        val i = itemAt(fx, ui.h - y)
        if (i < 0) return true
        sel = i
        val it = items[i]
        val s = it.slider
        if (s != null && fx >= sliderX0 - 10f && fx <= sliderX1 + 10f) {
            s(((fx - sliderX0) / (sliderX1 - sliderX0)).coerceIn(0f, 1f))
            host.onSettingsChanged()
            Audio.play("plate_click", 0.5f, jitter = 0f)
        } else activate()
        return true
    }

    private fun itemAt(x: Float, y: Float): Int {
        if (x < hitX0 || x > hitX1) return -1
        for (i in items.indices) if (kotlin.math.abs(y - hitY[i]) < hitH * 0.5f) return i
        return -1
    }

    // ------------------------------------------------------------------ drawing

    fun render(dt: Float) {
        if (!active) return
        t += dt
        ui.begin()
        when (screen) {
            Screen.TITLE -> drawTitle()
            Screen.PAUSE -> { veil(0.55f); header("PAUSED"); list(ui.w * 0.5f, ui.h * 0.5f, Align.center) }
            Screen.OPTIONS -> drawOptions()
            Screen.CREDITS -> { veil(0.88f); drawCredits(false) }
            Screen.ROLL -> { ui.rect(0f, 0f, ui.w, ui.h, Ui.INK); drawCredits(true) }
            Screen.DEAD -> drawDead()
            Screen.NONE -> Unit
        }
        ui.end()
    }

    private fun fade(delay: Float = 0f, dur: Float = 0.6f) = ((t - delay) / dur).coerceIn(0f, 1f)

    private fun veil(a: Float) = ui.rect(0f, 0f, ui.w, ui.h, Ui.INK, a * fade(0f, 0.25f))

    private fun header(s: String) {
        val k = ui.k
        ui.text(ui.heading, s, ui.w * 0.5f, ui.h * 0.5f + 150f * k, 44f * k, Ui.GOLD, Align.center, fade(0f, 0.3f))
        ui.diamond(ui.w * 0.5f, ui.h * 0.5f + 118f * k, 5f * k, Ui.GOLD, fade(0f, 0.3f))
    }

    private fun drawTitle() {
        val k = ui.k
        val a = fade(0.2f, 1.6f)
        ui.gradient(0f, ui.h * 0.5f, Ui.INK, 0.7f * a, 0f)
        ui.gradient(ui.h * 0.6f, ui.h, Ui.INK, 0f, 0.5f * a)
        ui.hgradient(0f, ui.w * 0.42f, Ui.INK, 0.45f * a, 0f)
        val ty = ui.h - 120f * k
        ui.text(ui.title, "COLOSSUS AWAKE", ui.w * 0.5f, ty, 78f * k, Ui.CREAM, Align.center, a)
        val lw = ui.measure(ui.title, "COLOSSUS AWAKE", 78f * k) * 0.36f
        ui.rect(ui.w * 0.5f - lw, ty - 52f * k, lw * 2f, 1.5f * k, Ui.GOLD, 0.8f * a)
        ui.diamond(ui.w * 0.5f, ty - 51f * k, 4.5f * k, Ui.GOLD, a)
        list(86f * k, 250f * k, Align.left, fade(1.0f, 0.8f))
        ui.text(ui.body, "W/S or Arrows  ·  Enter to choose", ui.w - 36f * k, 34f * k, 17f * k, Ui.DIM, Align.right, 0.75f * fade(1.6f))
        ui.text(ui.body, "libGDX Jam #39 · December 2026", 36f * k, 34f * k, 17f * k, Ui.DIM, Align.left, 0.75f * fade(1.6f))
    }

    /** The menu entries; [x] is the left edge (or centre), [y] the vertical centre of the block. */
    private fun list(x: Float, y: Float, align: Int, alpha: Float = fade(0.05f, 0.35f)) {
        val k = ui.k
        val step = 46f * k
        val top = y + (items.size - 1) * step * 0.5f
        hitH = step
        var widest = 0f
        for (it in items) widest = max(widest, ui.measure(ui.heading, it.label.uppercase(), 30f * k))
        hitX0 = if (align == Align.center) x - widest * 0.5f - 40f * k else x - 40f * k
        hitX1 = hitX0 + widest + 80f * k
        for ((i, it) in items.withIndex()) {
            val iy = top - i * step
            hitY[i] = iy
            val on = i == sel
            val px = if (on) 32f * k else 29f * k
            val c = if (on) Ui.GOLD else Ui.CREAM
            val lw = ui.text(ui.heading, it.label.uppercase(), x, iy, px, c, align, alpha * (if (on) 1f else 0.78f))
            if (on) {
                val bob = sin(t * 5f) * 2.5f * k
                val lx = if (align == Align.center) x - lw * 0.5f else x
                ui.diamond(lx - 20f * k + bob, iy, 6f * k, Ui.GOLD, alpha)
                if (align == Align.center) ui.diamond(lx + lw + 20f * k - bob, iy, 6f * k, Ui.GOLD, alpha)
            }
        }
    }

    private fun drawOptions() {
        val k = ui.k
        veil(if (parent == Screen.TITLE) 0.72f else 0.78f)
        header("OPTIONS")
        val step = 50f * k
        val cx = ui.w * 0.5f
        val labelX = cx - 250f * k
        sliderX0 = cx + 30f * k
        sliderX1 = cx + 250f * k
        hitX0 = labelX - 40f * k
        hitX1 = sliderX1 + 40f * k
        hitH = step
        val top = ui.h * 0.5f + 70f * k
        val a = fade(0.05f, 0.3f)
        for ((i, it) in items.withIndex()) {
            val y = top - i * step - (if (it.action != null) 20f * k else 0f)
            hitY[i] = y
            val on = i == sel
            val c = if (on) Ui.GOLD else Ui.CREAM
            if (on) ui.diamond(labelX - 20f * k + sin(t * 5f) * 2.5f * k, y, 6f * k, Ui.GOLD, a)
            ui.text(ui.heading, it.label.uppercase(), labelX, y, 24f * k, c, Align.left, a * (if (on) 1f else 0.8f))
            it.slider?.let { s ->
                val v = s(null)
                ui.panel(sliderX0, y - 4f * k, sliderX1 - sliderX0, 8f * k, 4f * k, Color(0.12f, 0.1f, 0.08f, 0.85f), Color(0.9f, 0.78f, 0.55f, 0.45f), a)
                ui.panel(sliderX0, y - 4f * k, (sliderX1 - sliderX0) * v, 8f * k, 4f * k, if (on) Ui.GOLD else Ui.DIM, null, a)
                ui.diamond(sliderX0 + (sliderX1 - sliderX0) * v, y, 9f * k, if (on) Ui.CREAM else Ui.DIM, a)
                ui.text(ui.body, "${(v * 100).toInt()}%", sliderX1 + 18f * k, y, 18f * k, Ui.DIM, Align.left, a)
            }
            it.toggle?.let { tg ->
                ui.text(ui.heading, if (tg(null)) "ON" else "OFF", sliderX0, y, 24f * k, if (tg(null)) Ui.GOLD else Ui.DIM, Align.left, a)
            }
            it.choice?.let { c ->
                ui.text(ui.heading, it.choices!![c(null)].uppercase(), sliderX0, y, 24f * k, if (on) Ui.GOLD else Ui.CREAM, Align.left, a)
            }
        }
        ui.text(ui.body, "A/D or click to adjust  ·  Esc to go back", ui.w * 0.5f, 40f * k, 17f * k, Ui.DIM, Align.center, 0.75f * a)
    }

    private fun drawCredits(roll: Boolean) {
        val k = ui.k
        val lineH = 30f * k
        val block = CREDITS.size * lineH
        val speed = 40f * k
        val startY = if (roll) -lineH else ui.h * 0.8f
        val scroll = if (roll) t * speed else (max(0f, t - 2.5f) * speed) % (block + ui.h * 0.85f)
        if (roll && scroll > ui.h + block + lineH) { finishRoll(); return }
        var y = startY + scroll
        for (line in CREDITS) {
            if (y > -lineH && y < ui.h + lineH) {
                val edge = min(y, ui.h - y) / (ui.h * 0.14f)
                val a = edge.coerceIn(0f, 1f) * fade(0f, 0.5f)
                when {
                    line.startsWith("# ") -> ui.text(ui.title, line.substring(2), ui.w * 0.5f, y, 50f * k, Ui.CREAM, Align.center, a)
                    line.startsWith("## ") -> ui.text(ui.heading, line.substring(3), ui.w * 0.5f, y, 25f * k, Ui.GOLD, Align.center, a)
                    else -> ui.text(ui.body, line, ui.w * 0.5f, y, 21f * k, Ui.CREAM, Align.center, a * 0.92f)
                }
            }
            y -= lineH
        }
        ui.text(ui.body, if (roll) "Click or Esc to skip" else "Click or Esc to go back", ui.w - 30f * k, 30f * k, 16f * k, Ui.DIM, Align.right, 0.6f)
    }

    private fun drawDead() {
        val k = ui.k
        val dark = fade(0f, 1.4f)
        ui.rect(0f, 0f, ui.w, ui.h, Ui.BLOOD, 0.35f * (1f - fade(0.15f, 0.8f)) * fade(0f, 0.15f))
        ui.rect(0f, 0f, ui.w, ui.h, Color(0.45f, 0.02f, 0.01f, 1f), 0.28f * dark)
        ui.spotlight(deathSpot.x, deathSpot.y, 48f * k, Color(0.03f, 0.0f, 0.0f, 1f), 0.95f * dark)
        val a = fade(1.0f, 0.9f)
        val red = Color(0.86f, 0.2f, 0.14f, 1f)
        ui.text(ui.title, "YOU HAVE FALLEN", ui.w * 0.5f, ui.h * 0.78f, 56f * k, red, Align.center, a)
        ui.diamond(ui.w * 0.5f, ui.h * 0.78f - 44f * k, 5f * k, red, a)
        list(ui.w * 0.5f, ui.h * 0.16f, Align.center, fade(1.8f, 0.6f))
    }

    companion object {
        val CREDITS = listOf(
            "# COLOSSUS AWAKE", "", "Made for libGDX Jam #39, December 2026", "Theme: Ancient Machinery", "", "",
            "## DESIGN, CODE AND ART", "Vicent Bellés", "", "",
            "## BUILT WITH", "libGDX  ·  LWJGL 3  ·  gdx-teavm  ·  Kotlin", "", "",
            "## MUSIC  (CC0, OpenGameArt)", "Desert Theme  by  yd", "Dungeon Ambience  by  yd", "Epic Boss Battle  by  Juhani Junkala (SubspaceAudio)", "Evil Temple Ambiance Loop  by  HaelDB", "", "",
            "## SOUND EFFECTS  (CC0, OpenGameArt)",
            "100 CC0 SFX, 100 CC0 SFX #2, 80 CC0 RPG SFX,", "50 CC0 Sci-Fi SFX, 25 CC0 Bang SFX  by  rubberduck",
            "RPG Sound Pack, Swishes Sound Pack  by  artisticdude",
            "Footsteps (Leather, Cloth, Armor)  by  HaelDB",
            "Stone Door  by  bonebrah", "Wind 1  by  Luke.RUSTLTD", "Overloading Sound  by  jwiese",
            "Seamless Energy Emission Loop  by  zeroisnotnull", "rumble fx  by  cinameng", "Rumbling Sound Effects  by  bretbernhoft",
            "", "Edited and layered with ffmpeg", "", "",
            "## FONTS  (SIL Open Font License)", "Cinzel  by  Natanael Gama", "Alegreya Sans  by  Juan Pablo del Peral, Huerta Tipográfica", "", "",
            "", "Thank you for playing", "",
        )
    }
}
