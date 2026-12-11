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

    /** 0 = low, 1 = medium, 2 = high. */
    var quality = 2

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
        quality = p.getInteger("quality", quality).coerceIn(0, 2)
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
