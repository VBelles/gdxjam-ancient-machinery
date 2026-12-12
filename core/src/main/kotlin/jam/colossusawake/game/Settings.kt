package jam.colossusawake.game

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Preferences

/** Options and the checkpoint, kept in libGDX preferences (localStorage on the web). */
object Settings {
    var master = 0.8f
    var music = 0.7f
    var sfx = 0.9f
    var cameraSpeed = 1f
    var invertY = false

    // Preserve the saved indices of Low, Medium, High and Auto.
    const val AUTO = 3
    private const val POTATO = 4
    private val benchmark = AutoQuality()
    private var measured = GraphicsQuality.MEDIUM
    val preset get() = when (quality) {
        AUTO -> measured
        POTATO -> GraphicsQuality.POTATO
        else -> GraphicsQuality.entries[quality]
    }
    var quality = 2
        set(value) {
            field = value
            benchmark.reset()
        }

    fun sampleGraphics(dt: Float) {
        if (quality != AUTO) return
        val graphics = Gdx.graphics
        val next = benchmark.sample(measured, graphics.backBufferWidth, graphics.backBufferHeight, dt)
        if (next != measured) {
            measured = next
            prefs?.putInteger("autoQuality", next.ordinal)?.flush()
        }
    }

    /** 0 = nothing to resume, 2 = sanctuary solved (at the altar), 3 = at the start of the fight. */
    var checkpoint = 0

    private var prefs: Preferences? = null

    fun load() {
        val p = Gdx.app?.getPreferences("colossus-awake") ?: return
        prefs = p
        master = p.getFloat("master", master)
        music = p.getFloat("music", music)
        sfx = p.getFloat("sfx", sfx)
        cameraSpeed = p.getFloat("cameraSpeed", cameraSpeed)
        invertY = p.getBoolean("invertY", invertY)
        val web = Gdx.app.type == com.badlogic.gdx.Application.ApplicationType.WebGL
        quality = p.getInteger("quality", if (web) AUTO else 2).coerceIn(0, POTATO)
        measured = GraphicsQuality.entries[p.getInteger("autoQuality", 1).coerceIn(0, 2)]
        checkpoint = p.getInteger("checkpoint", checkpoint)
    }

    fun save() {
        val p = prefs ?: return
        p.putFloat("master", master)
        p.putFloat("music", music)
        p.putFloat("sfx", sfx)
        p.putFloat("cameraSpeed", cameraSpeed)
        p.putBoolean("invertY", invertY)
        p.putInteger("quality", quality)
        p.putInteger("checkpoint", checkpoint)
        p.flush()
    }

    fun reachCheckpoint(c: Int) {
        if (c == checkpoint) return
        checkpoint = c
        save()
    }
}
