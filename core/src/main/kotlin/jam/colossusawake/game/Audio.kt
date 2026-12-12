package jam.colossusawake.game

import com.badlogic.gdx.Application
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.Music
import com.badlogic.gdx.audio.Sound
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.utils.TimeUtils
import kotlin.math.max
import kotlin.math.min

/** Music, ambient loops and one-shot effects from `assets/audio`. Every call is a no-op until [load]. */
object Audio {
    /** [muffled] is a low-passed copy crossfaded in while the game is paused. */
    enum class Track(val file: String, val looping: Boolean, val volume: Float, val muffled: String? = null) {
        DESERT("music_desert.mp3", true, 0.5f, "music_desert_muffled.mp3"),
        DORMANT("music_dormant.mp3", true, 0.4f, "music_dormant_muffled.mp3"),
        COLOSSUS("music_colossus.mp3", true, 0.45f, "music_colossus_muffled.mp3"),
        HORDE("music_horde.mp3", true, 0.6f),
    }

    private val sounds = HashMap<String, Sound>()
    private val lastEffect = HashMap<String, Long>()
    private val tracks = HashMap<Track, Music>()
    private val muffledTracks = HashMap<Track, Music>()
    private var muffleMix = 0f

    /** While true the current track plays as if heard through a wall. */
    var muffled = false
    private var wind: Music? = null
    private var hum: Music? = null
    private var glow: Music? = null
    private var dreadLoop: Music? = null
    private var dreadVol = 0f

    /** A low drone that swells in while true: the hush between unsealing the sword and the Colossus' theme. */
    var dread = false
    private var windVol = 0f
    private var humVol = 0f
    private var glowVol = 0f

    private var active: Music? = null
    private var activeTrack: Track? = null
    private var activeVol = 0f
    private var fading: Music? = null
    private var fadingVol = 0f
    private var fadeRate = DEFAULT_FADE

    var muted = false
        private set

    fun load() {
        if (sounds.isNotEmpty() || Gdx.audio == null) return
        for (name in SOUNDS) {
            try { sounds[name] = Gdx.audio.newSound(Gdx.files.internal("audio/$name.wav")) } catch (_: Throwable) {}
        }
        for (t in Track.entries) loadMusic(t.file, t.looping)?.let { tracks[t] = it }
        for (t in Track.entries) t.muffled?.let { loadMusic(it, t.looping) }?.let { muffledTracks[t] = it }
        wind = loadMusic("amb_desert_wind.mp3", true)
        hum = loadMusic("amb_beam_hum.mp3", true)
        glow = loadMusic("amb_sword_glow.mp3", true)
        dreadLoop = loadMusic("amb_dread.mp3", true)
        Gdx.app.log("audio", "${sounds.size}/${SOUNDS.size} sounds, ${tracks.size + listOfNotNull(wind, hum, glow, dreadLoop).size}/${Track.entries.size + 4} loops")
    }

    private fun loadMusic(file: String, looping: Boolean): Music? = runCatching {
        Gdx.audio.newMusic(Gdx.files.internal("audio/$file")).apply { isLooping = looping; volume = 0f }
    }.getOrNull()

    private var unlocked = false

    /** Browsers only start audio after a user gesture, so the first click or key press restarts what was refused. */
    fun unlock() {
        if (unlocked) return
        unlocked = true
        for (m in audibleLoops) if (!m.isPlaying) safePlay(m)
        active?.let { if (!it.isPlaying) safePlay(it) }
    }

    fun toggleMute() {
        muted = !muted
    }

    private val sfxGain get() = if (muted) 0f else Settings.master * Settings.sfx
    private val musicGain get() = if (muted) 0f else Settings.master * Settings.music

    fun play(name: String, volume: Float = 0.8f, pitch: Float = 1f, jitter: Float = 0.06f) {
        val v = volume.coerceIn(0f, 1f) * sfxGain
        if (v <= 0.01f) return
        val s = sounds[name] ?: return
        // Several enemies can land or shatter together, especially after a slow frame.
        // Avoid summing near-identical waveforms and creating a burst of Web Audio nodes.
        if (Gdx.app.type == Application.ApplicationType.WebGL) {
            val now = TimeUtils.millis()
            val previous = lastEffect[name]
            if (previous != null && now - previous in 0L..34L) return
            lastEffect[name] = now
        }
        try { s.play(v, (pitch + MathUtils.random(-jitter, jitter)).coerceIn(0.5f, 2f), 0f) } catch (_: Throwable) {}
    }

    private val loops = HashMap<String, Long>()

    /** Keeps the effect [name] looping at [volume]; at 0 it stops. */
    fun loop(name: String, volume: Float, pitch: Float = 1f) {
        val s = sounds[name] ?: return
        val v = volume.coerceIn(0f, 1f) * sfxGain
        val id = loops[name]
        try {
            when {
                v <= 0.005f -> if (id != null) { s.stop(id); loops.remove(name) }
                // TeaVM's three-argument loop uses volume as pan and ignores pitch.
                id == null -> s.loop(v).let {
                    if (it != -1L) {
                        loops[name] = it
                        s.setPitch(it, pitch)
                    }
                }
                else -> { s.setVolume(id, v); s.setPitch(id, pitch) }
            }
        } catch (_: Throwable) {}
    }

    fun stopLoops() {
        for (name in loops.keys.toList()) loop(name, 0f)
    }

    /** Plays [name] at [volume] scaled down linearly to silence at [range] metres. */
    fun playAt(name: String, distance: Float, range: Float, volume: Float = 0.8f, pitch: Float = 1f, jitter: Float = 0.06f) {
        val k = (1f - distance / range).coerceIn(0f, 1f)
        play(name, volume * k * k, pitch, jitter)
    }

    /** Switches tracks; the old one fades out over 1 / [fadeOut] seconds. */
    fun music(track: Track?, restart: Boolean = false, fadeOut: Float = DEFAULT_FADE) {
        val next = track?.let { tracks[it] }
        if (track == activeTrack && !restart) return
        if (next != null && next === active) {
            next.stop(); activeVol = 0f; next.volume = 0f; safePlay(next)
            return
        }
        fading?.stop()
        muffledTracks.values.forEach { it.stop() }
        fading = active
        fadingVol = activeVol
        fadeRate = fadeOut
        active = next
        activeTrack = track
        activeVol = 0f
        next?.let { it.volume = 0f; it.stop(); safePlay(it) }
    }

    /** [altitude] metres above the ground, [beam] and [sword] are 0..1 loudness of the laser and blade hums. */
    /** Random far-off desert sounds (gusts, sliding sand, old machinery groaning) while true. */
    var ambience = true
    private var ambTimer = 3f

    private fun ambienceTick(dt: Float) {
        if (!ambience) return
        ambTimer -= dt
        if (ambTimer > 0f) return
        ambTimer = MathUtils.random(4f, 11f)
        val (name, vol) = AMBIENCE[MathUtils.random(AMBIENCE.size - 1)]
        val s = sounds[name] ?: return
        val v = vol * MathUtils.random(0.7f, 1f) * sfxGain
        if (v <= 0.01f) return
        try { s.play(v, MathUtils.random(0.9f, 1.08f), MathUtils.random(-0.7f, 0.7f)) } catch (_: Throwable) {}
    }

    // Track requests ourselves so asynchronous browser startup cannot queue play() every frame.
    private val audibleLoops = mutableSetOf<Music>()

    private fun ambientLoop(track: Music?, volume: Float) {
        if (track == null) return
        if (volume <= 0.001f) {
            if (audibleLoops.remove(track)) track.pause()
            return
        }
        track.volume = volume
        if (audibleLoops.add(track)) safePlay(track)
    }

    fun update(dt: Float, altitude: Float, beam: Float, sword: Float) {
        ambienceTick(dt)
        val gain = musicGain
        fading?.let {
            fadingVol = max(0f, fadingVol - dt * fadeRate)
            it.volume = fadingVol * gain
            if (fadingVol <= 0f) { it.stop(); fading = null }
        }
        muffleMix = approach(muffleMix, if (muffled) 1f else 0f, dt * 5f)
        val twin = activeTrack?.let { muffledTracks[it] }
        val mix = if (twin != null) muffleMix else 0f
        active?.let {
            val target = activeTrack?.volume ?: 0f
            activeVol = min(target, activeVol + dt * 0.6f)
            it.volume = activeVol * gain * (1f - mix)
            if (twin != null) {
                if (mix > 0.01f && !twin.isPlaying && it.isPlaying) {
                    safePlay(twin)
                    try { twin.position = it.position } catch (_: Throwable) {}
                } else if (mix <= 0.01f && twin.isPlaying) twin.pause()
                twin.volume = activeVol * gain * mix * MUFFLED_GAIN
            }
        }
        windVol = approach(windVol, 0.16f + 0.24f * (altitude / 55f).coerceIn(0f, 1f), dt * 2.5f)
        humVol = approach(humVol, beam.coerceIn(0f, 1f) * 0.4f, dt * 4f)
        glowVol = approach(glowVol, sword.coerceIn(0f, 1f) * 0.3f, dt * 3.2f)
        ambientLoop(wind, windVol * sfxGain)
        ambientLoop(hum, humVol * sfxGain)
        ambientLoop(glow, glowVol * sfxGain)
        dreadVol = approach(dreadVol, if (dread) DREAD_VOL else 0f, dt * (if (dread) 0.45f else 1.4f))
        ambientLoop(dreadLoop, dreadVol * sfxGain)
    }

    private fun approach(v: Float, target: Float, k: Float) = v + (target - v) * min(1f, k)

    private fun safePlay(m: Music) {
        try { m.play() } catch (_: Throwable) {}
    }

    fun dispose() {
        stopLoops()
        sounds.values.forEach { it.dispose() }
        tracks.values.forEach { it.dispose() }
        muffledTracks.values.forEach { it.dispose() }
        muffledTracks.clear()
        listOfNotNull(wind, hum, glow, dreadLoop).forEach { it.dispose() }
        lastEffect.clear()
        audibleLoops.clear()
        unlocked = false
        sounds.clear()
        tracks.clear()
        wind = null; hum = null; glow = null; dreadLoop = null; active = null; fading = null; activeTrack = null
    }

    private const val MUFFLED_GAIN = 0.75f
    private const val DEFAULT_FADE = 0.8f
    private const val DREAD_VOL = 0.5f

    private val SOUNDS = listOf(
        "altar_unseal", "assembly_rumble", "beam_spark", "block_drag", "block_drop", "chain_break",
        "colossus_collapse", "colossus_roar", "colossus_step", "core_launch", "crank_locked", "footstep_sand",
        "footstep_stone", "gear_aligned", "gear_crank", "plate_click", "player_hurt", "player_jump", "player_land",
        "puzzle_solved", "pylon_turn", "sentinel_aggro", "sentinel_hit", "sentinel_lunge",
        "sentinel_shatter", "sentinel_telegraph", "slab_rise", "sword_cleave", "sword_deflect", "sword_pull_strain",
        "sword_slash", "sword_unsheathe", "target_lock", "target_unlock", "weakpoint_hit",
        "orb_charge", "orb_loop", "orb_fire", "orb_struck", "orb_burst", "orb_hit", "stomp_boom", "wave_roll",
        "wave_pass", "chain_tighten", "titan_step",
        "amb_gust", "amb_gust2", "amb_sand", "amb_creak", "amb_creak2", "amb_rumble",
    )

    private val AMBIENCE = listOf(
        "amb_gust" to 0.5f, "amb_gust" to 0.5f, "amb_gust2" to 0.5f, "amb_gust2" to 0.5f, "amb_sand" to 0.3f,
        "amb_sand" to 0.3f, "amb_creak" to 0.3f, "amb_creak2" to 0.28f, "amb_rumble" to 0.45f,
    )
}
