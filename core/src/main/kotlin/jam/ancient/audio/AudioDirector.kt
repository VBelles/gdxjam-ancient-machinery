package jam.ancient.audio

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.Music
import com.badlogic.gdx.audio.Sound
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.utils.Disposable
import kotlin.math.max
import kotlin.math.min

/**
 * TeaVM & Desktop libGDX audio controller powered by CC0 human-recorded music, living environmental
 * ambient beds (altitude-reactive desert wind + sanctuary conduit hum), and 32 layered Foley/combat SFX.
 */
class AudioDirector : Disposable {
    var currentMusicTrack = "ambient_desert_dormant"
        private set
    var muted = false
        private set
    /** Music muted by default while tuning/testing SFX & ambient soundscape (`M` toggles music). */
    var musicMuted = true
        private set

    private var loaded = false

    // Music tracks
    private var musicDormant: Music? = null
    private var musicAwakening: Music? = null
    private var musicColossus: Music? = null

    // Continuous environmental ambient beds
    private var ambDesertWind: Music? = null
    private var ambBeamHum: Music? = null
    private var ambSwordGlow: Music? = null
    private var windVol = 0.16f
    private var beamHumVol = 0f
    private var swordGlowVol = 0f

    private var activeMusic: Music? = null
    private var fadingMusic: Music? = null
    private var activeVol = 0f
    private var fadingVol = 0f
    private var targetMusicVol = 0.42f

    // Sound effects (22.05kHz mono WAV)
    private var sfxPylonTurn: Sound? = null
    private var sfxGearCrank: Sound? = null
    private var sfxGearAligned: Sound? = null
    private var sfxChainBreak: Sound? = null
    private var sfxCrankLocked: Sound? = null
    private var sfxSlabRise: Sound? = null
    private var sfxBeamSpark: Sound? = null
    private var sfxBlockDrag: Sound? = null
    private var sfxBlockDrop: Sound? = null
    private var sfxPlateClick: Sound? = null
    private var sfxPuzzleSolved: Sound? = null
    private var sfxAltarUnseal: Sound? = null
    private var sfxSwordPullStrain: Sound? = null
    private var sfxSwordUnsheathe: Sound? = null
    private var sfxCoreLaunch: Sound? = null
    private var sfxAssemblyRumble: Sound? = null
    private var sfxColossusRoar: Sound? = null
    private var sfxColossusStep: Sound? = null
    private var sfxColossusCollapse: Sound? = null
    private var sfxSwordSlash: Sound? = null
    private var sfxSwordCleave: Sound? = null
    private var sfxSwordDeflect: Sound? = null
    private var sfxWeakPointHit: Sound? = null
    private var sfxSentinelAggro: Sound? = null
    private var sfxSentinelTelegraph: Sound? = null
    private var sfxSentinelLunge: Sound? = null
    private var sfxSentinelHit: Sound? = null
    private var sfxSentinelShatter: Sound? = null
    private var sfxTargetLock: Sound? = null
    private var sfxTargetUnlock: Sound? = null
    private var sfxFootstepSand: Sound? = null
    private var sfxFootstepStone: Sound? = null
    private var sfxPlayerJump: Sound? = null
    private var sfxPlayerLand: Sound? = null
    private var sfxPlayerMantle: Sound? = null
    private var sfxPlayerHurt: Sound? = null

    fun load() {
        if (loaded || Gdx.audio == null || Gdx.files == null) return
        loaded = true

        musicDormant = loadMusic("audio/music_dormant.mp3", looping = true)
        musicAwakening = loadMusic("audio/music_awakening.mp3", looping = false)
        musicColossus = loadMusic("audio/music_colossus.mp3", looping = true)

        ambDesertWind = loadMusic("audio/amb_desert_wind.mp3", looping = true)?.also { safePlay(it) }
        ambBeamHum = loadMusic("audio/amb_beam_hum.mp3", looping = true)?.also { safePlay(it) }
        ambSwordGlow = loadMusic("audio/amb_sword_glow.mp3", looping = true)?.also { safePlay(it) }

        sfxPylonTurn = loadSound("audio/pylon_turn.wav")
        sfxGearCrank = loadSound("audio/gear_crank.wav")
        sfxGearAligned = loadSound("audio/gear_aligned.wav")
        sfxChainBreak = loadSound("audio/chain_break.wav")
        sfxCrankLocked = loadSound("audio/crank_locked.wav")
        sfxSlabRise = loadSound("audio/slab_rise.wav")
        sfxBeamSpark = loadSound("audio/beam_spark.wav")
        sfxBlockDrag = loadSound("audio/block_drag.wav")
        sfxBlockDrop = loadSound("audio/block_drop.wav")
        sfxPlateClick = loadSound("audio/plate_click.wav")
        sfxPuzzleSolved = loadSound("audio/puzzle_solved.wav")
        sfxAltarUnseal = loadSound("audio/altar_unseal.wav")
        sfxSwordPullStrain = loadSound("audio/sword_pull_strain.wav")
        sfxSwordUnsheathe = loadSound("audio/sword_unsheathe.wav")
        sfxCoreLaunch = loadSound("audio/core_launch.wav")
        sfxAssemblyRumble = loadSound("audio/assembly_rumble.wav")
        sfxColossusRoar = loadSound("audio/colossus_roar.wav")
        sfxColossusStep = loadSound("audio/colossus_step.wav")
        sfxColossusCollapse = loadSound("audio/colossus_collapse.wav")
        sfxSwordSlash = loadSound("audio/sword_slash.wav")
        sfxSwordCleave = loadSound("audio/sword_cleave.wav")
        sfxSwordDeflect = loadSound("audio/sword_deflect.wav")
        sfxWeakPointHit = loadSound("audio/weakpoint_hit.wav")
        sfxSentinelAggro = loadSound("audio/sentinel_aggro.wav")
        sfxSentinelTelegraph = loadSound("audio/sentinel_telegraph.wav")
        sfxSentinelLunge = loadSound("audio/sentinel_lunge.wav")
        sfxSentinelHit = loadSound("audio/sentinel_hit.wav")
        sfxSentinelShatter = loadSound("audio/sentinel_shatter.wav")
        sfxTargetLock = loadSound("audio/target_lock.wav")
        sfxTargetUnlock = loadSound("audio/target_unlock.wav")
        sfxFootstepSand = loadSound("audio/footstep_sand.wav")
        sfxFootstepStone = loadSound("audio/footstep_stone.wav")
        sfxPlayerJump = loadSound("audio/player_jump.wav")
        sfxPlayerLand = loadSound("audio/player_land.wav")
        sfxPlayerMantle = loadSound("audio/player_mantle.wav")
        sfxPlayerHurt = loadSound("audio/player_hurt.wav")

        Gdx.app?.log("audio", "Loaded CC0 audio bank (3 music, 3 ambient beds, 32 sfx)")
    }

    /** Call on first user click/key so browsers unlock WebAudio playback cleanly. */
    fun ensurePlaybackUnlocked() {
        if (muted) return
        if (!musicMuted) {
            activeMusic?.let { if (!it.isPlaying) { it.volume = activeVol; safePlay(it) } }
        }
        ambDesertWind?.let { if (!it.isPlaying) { it.volume = windVol; safePlay(it) } }
        ambBeamHum?.let { if (!it.isPlaying) { it.volume = beamHumVol; safePlay(it) } }
        ambSwordGlow?.let { if (!it.isPlaying) { it.volume = swordGlowVol; safePlay(it) } }
    }

    fun toggleMusicMute(): Boolean {
        musicMuted = !musicMuted
        if (musicMuted || muted) {
            activeMusic?.volume = 0f
            fadingMusic?.volume = 0f
        } else {
            activeMusic?.volume = activeVol
            ensurePlaybackUnlocked()
        }
        return musicMuted
    }

    fun toggleMute(): Boolean {
        muted = !muted
        if (muted) {
            activeMusic?.volume = 0f
            fadingMusic?.volume = 0f
            ambDesertWind?.volume = 0f
            ambBeamHum?.volume = 0f
            ambSwordGlow?.volume = 0f
        } else {
            activeMusic?.volume = if (musicMuted) 0f else activeVol
            ambDesertWind?.volume = windVol
            ambBeamHum?.volume = beamHumVol
            ambSwordGlow?.volume = swordGlowVol
            ensurePlaybackUnlocked()
        }
        return muted
    }

    fun update(
        dt: Float,
        altitudeAboveGround: Float = 0f,
        beamProximity: Float = 0f,
        beamsActive: Boolean = false,
        swordGlow: Float = 0f,
    ) {
        val fadeRate = 0.75f * dt
        val musicSilent = muted || musicMuted
        val fm = fadingMusic
        if (fm != null) {
            fadingVol = max(0f, fadingVol - fadeRate * 1.15f)
            fm.volume = if (musicSilent) 0f else fadingVol
            if (fadingVol <= 0.002f) {
                fm.stop()
                fadingMusic = null
            }
        }

        val am = activeMusic
        if (am != null) {
            activeVol = if (activeVol < targetMusicVol) {
                min(targetMusicVol, activeVol + fadeRate)
            } else {
                max(targetMusicVol, activeVol - fadeRate)
            }
            am.volume = if (musicSilent) 0f else activeVol
        }

        // Dynamic altitude-reactive desert wind bed (soft on valley floor, stronger high up on the 64m Colossus!)
        val altBoost = (altitudeAboveGround / 55f).coerceIn(0f, 1f)
        val targetWind = 0.16f + altBoost * 0.24f
        windVol += (targetWind - windVol) * min(1f, dt * 2.5f)
        ambDesertWind?.volume = if (muted) 0f else windVol

        // Proximity-reactive ancient solar-beam hum while sanctuary beams are active
        val targetHum = if (beamsActive) beamProximity.coerceIn(0f, 1f) * 0.42f else 0f
        beamHumVol += (targetHum - beamHumVol) * min(1f, dt * 4.0f)
        ambBeamHum?.volume = if (muted) 0f else beamHumVol

        // Subtle resonant sword glow hum when facing or heading toward the awakened Colossus
        val targetSwordGlow = swordGlow.coerceIn(0f, 1f) * 0.30f
        swordGlowVol += (targetSwordGlow - swordGlowVol) * min(1f, dt * 3.2f)
        ambSwordGlow?.volume = if (muted) 0f else swordGlowVol
    }

    private fun switchMusic(trackName: String, next: Music?, volume: Float, restart: Boolean = false) {
        currentMusicTrack = trackName
        targetMusicVol = volume
        if (next == null) return
        if (next === activeMusic) {
            if (restart) {
                next.stop()
                activeVol = 0f
                next.volume = 0f
                safePlay(next)
            } else if (!next.isPlaying) {
                safePlay(next)
            }
            return
        }
        fadingMusic?.stop()
        fadingMusic = activeMusic
        fadingVol = activeVol

        activeMusic = next
        activeVol = 0f
        next.volume = 0f
        if (restart) next.stop()
        safePlay(next)
    }

    private fun safePlay(music: Music) {
        try {
            music.play()
        } catch (_: Throwable) {
        }
    }

    private fun playSfx(sound: Sound?, volume: Float = 0.8f, pitchJitter: Float = 0.06f, basePitch: Float = 1f) {
        if (muted || sound == null || volume <= 0.01f) return
        val pitch = (basePitch + MathUtils.random(-pitchJitter, pitchJitter)).coerceIn(0.5f, 2.0f)
        try {
            sound.play(volume.coerceIn(0f, 1f), pitch, 0f)
        } catch (_: Throwable) {
        }
    }

    // --- Intro Puzzle & Awakening Cinematic Events ---

    fun onIntroReset() {
        switchMusic("ambient_desert_dormant", musicDormant, volume = 0.42f, restart = false)
    }

    fun onMechanismTurn(name: String) {
        if (name == "west_crank_unchained") {
            playSfx(sfxChainBreak, volume = 0.86f, pitchJitter = 0.04f)
        } else {
            playSfx(sfxPylonTurn, volume = 0.78f, pitchJitter = 0.07f)
        }
    }

    fun onCrankLocked() {
        playSfx(sfxCrankLocked, volume = 0.78f, pitchJitter = 0.06f)
    }

    fun onSlabRise() {
        playSfx(sfxSlabRise, volume = 0.72f, pitchJitter = 0.05f)
    }

    fun onBeamSpark(distance: Float) {
        val prox = (1f - distance / 28f).coerceIn(0f, 1f)
        if (prox > 0.05f) {
            playSfx(sfxBeamSpark, volume = 0.34f * prox * prox, pitchJitter = 0.16f)
        }
    }

    fun onBlockDrag() {
        playSfx(sfxBlockDrag, volume = 0.56f, pitchJitter = 0.09f)
    }

    fun onBlockDrop() {
        playSfx(sfxBlockDrop, volume = 0.86f, pitchJitter = 0.06f)
    }

    fun onPlateClick(pressed: Boolean) {
        playSfx(sfxPlateClick, volume = if (pressed) 0.82f else 0.52f, basePitch = if (pressed) 1.0f else 0.78f, pitchJitter = 0.04f)
    }

    fun onGearCrank(aligned: Boolean) {
        playSfx(sfxGearCrank, volume = 0.85f, pitchJitter = 0.05f)
        if (aligned) {
            playSfx(sfxGearAligned, volume = 0.90f, pitchJitter = 0.02f)
        }
    }

    fun onPuzzleSolved() {
        // Play at exact pitch (no jitter) so the melodic chime stays in tune.
        playSfx(sfxPuzzleSolved, volume = 0.90f, pitchJitter = 0f)
    }

    fun onAltarUnsealed() {
        playSfx(sfxAltarUnseal, volume = 0.92f, pitchJitter = 0.02f)
    }

    fun onSwordPullStart() {
        switchMusic("cinematic_blade_pull", musicAwakening, volume = 0.56f, restart = true)
        playSfx(sfxSwordPullStrain, volume = 0.88f, pitchJitter = 0.02f)
    }

    fun onSwordPulled() {
        playSfx(sfxSwordUnsheathe, volume = 0.95f, pitchJitter = 0.02f)
    }

    fun onCoreLaunch() {
        playSfx(sfxCoreLaunch, volume = 0.90f, pitchJitter = 0.03f)
    }

    fun onCoreArrived() {
        playSfx(sfxAltarUnseal, volume = 0.80f, basePitch = 0.72f, pitchJitter = 0.03f)
        playSfx(sfxColossusStep, volume = 0.85f, basePitch = 0.85f, pitchJitter = 0.04f)
    }

    fun onAssemblyStart() {
        playSfx(sfxAssemblyRumble, volume = 0.88f, pitchJitter = 0.02f)
    }

    fun onColossusAwakened() {
        playSfx(sfxColossusRoar, volume = 0.96f, pitchJitter = 0.03f)
    }

    fun onColossusCollapse() {
        playSfx(sfxColossusCollapse, volume = 0.96f, pitchJitter = 0.03f)
        switchMusic("ambient_desert_dormant", musicDormant, volume = 0.40f, restart = false)
    }

    fun onMainThemeStart() {
        switchMusic("theme_colossus_awakened", musicColossus, volume = 0.48f, restart = false)
    }

    // --- Colossus, Player Movement & Combat Events ---

    fun onColossusStep(distance: Float) {
        val prox = (1f - distance / 165f).coerceIn(0f, 1f)
        val vol = 0.22f + 0.78f * prox * prox
        playSfx(sfxColossusStep, volume = vol, basePitch = 0.92f, pitchJitter = 0.06f)
    }

    fun onFootstep(onStone: Boolean, sprinting: Boolean) {
        val vol = if (sprinting) 0.34f else 0.22f
        val pitch = if (sprinting) 1.08f else 0.96f
        playSfx(if (onStone) sfxFootstepStone else sfxFootstepSand, volume = vol, basePitch = pitch, pitchJitter = 0.10f)
    }

    fun onPlayerJump() {
        playSfx(sfxPlayerJump, volume = 0.40f, pitchJitter = 0.10f)
    }

    fun onPlayerLand(airTime: Float, onStone: Boolean) {
        val strength = ((airTime - 0.18f) / 0.95f).coerceIn(0.25f, 1f)
        playSfx(sfxPlayerLand, volume = 0.28f + 0.44f * strength, basePitch = if (onStone) 1.08f else 0.88f, pitchJitter = 0.08f)
    }

    fun onPlayerMantle() {
        playSfx(sfxPlayerMantle, volume = 0.48f, pitchJitter = 0.08f)
    }

    fun onPlayerHurt() {
        playSfx(sfxPlayerHurt, volume = 0.82f, pitchJitter = 0.06f)
    }

    fun onSwordSlash(step: Int) {
        when (step) {
            2 -> playSfx(sfxSwordCleave, volume = 0.84f, basePitch = 0.96f, pitchJitter = 0.06f)
            1 -> playSfx(sfxSwordSlash, volume = 0.72f, basePitch = 1.08f, pitchJitter = 0.07f)
            else -> playSfx(sfxSwordSlash, volume = 0.68f, basePitch = 0.96f, pitchJitter = 0.07f)
        }
    }

    fun onSwordDeflect() {
        playSfx(sfxSwordDeflect, volume = 0.76f, pitchJitter = 0.08f)
    }

    fun onWeakPointStrike() {
        playSfx(sfxWeakPointHit, volume = 0.96f, pitchJitter = 0.04f)
    }

    fun onTargetLock(locked: Boolean) {
        if (locked) playSfx(sfxTargetLock, volume = 0.56f, pitchJitter = 0.03f)
        else playSfx(sfxTargetUnlock, volume = 0.46f, pitchJitter = 0.03f)
    }

    // --- Clockwork Sentinel AI Audio ---

    fun onSentinelAggro(distance: Float) {
        val prox = (1f - distance / 34f).coerceIn(0f, 1f)
        playSfx(sfxSentinelAggro, volume = 0.68f * prox, pitchJitter = 0.08f)
    }

    fun onSentinelTelegraph(distance: Float) {
        val prox = (1f - distance / 26f).coerceIn(0f, 1f)
        playSfx(sfxSentinelTelegraph, volume = 0.78f * prox, pitchJitter = 0.06f)
    }

    fun onSentinelLunge(distance: Float) {
        val prox = (1f - distance / 26f).coerceIn(0f, 1f)
        playSfx(sfxSentinelLunge, volume = 0.82f * prox, pitchJitter = 0.07f)
    }

    fun onSentinelHit(killed: Boolean) {
        if (killed) {
            playSfx(sfxSentinelShatter, volume = 0.88f, pitchJitter = 0.08f)
        } else {
            playSfx(sfxSentinelHit, volume = 0.80f, pitchJitter = 0.08f)
        }
    }

    private fun loadMusic(path: String, looping: Boolean): Music? {
        return try {
            val fh = Gdx.files.internal(path)
            if (!fh.exists()) {
                Gdx.app?.error("audio", "Missing music asset: $path")
                null
            } else {
                Gdx.audio.newMusic(fh).apply {
                    isLooping = looping
                    volume = 0f
                }
            }
        } catch (t: Throwable) {
            Gdx.app?.error("audio", "Failed to load music $path: ${t.message}")
            null
        }
    }

    private fun loadSound(path: String): Sound? {
        return try {
            val fh = Gdx.files.internal(path)
            if (!fh.exists()) {
                Gdx.app?.error("audio", "Missing sound asset: $path")
                null
            } else {
                Gdx.audio.newSound(fh)
            }
        } catch (t: Throwable) {
            Gdx.app?.error("audio", "Failed to load sound $path: ${t.message}")
            null
        }
    }

    override fun dispose() {
        musicDormant?.dispose()
        musicAwakening?.dispose()
        musicColossus?.dispose()
        ambDesertWind?.dispose()
        ambBeamHum?.dispose()
        ambSwordGlow?.dispose()
        sfxPylonTurn?.dispose()
        sfxGearCrank?.dispose()
        sfxGearAligned?.dispose()
        sfxChainBreak?.dispose()
        sfxCrankLocked?.dispose()
        sfxSlabRise?.dispose()
        sfxBeamSpark?.dispose()
        sfxBlockDrag?.dispose()
        sfxBlockDrop?.dispose()
        sfxPlateClick?.dispose()
        sfxPuzzleSolved?.dispose()
        sfxAltarUnseal?.dispose()
        sfxSwordPullStrain?.dispose()
        sfxSwordUnsheathe?.dispose()
        sfxCoreLaunch?.dispose()
        sfxAssemblyRumble?.dispose()
        sfxColossusRoar?.dispose()
        sfxColossusStep?.dispose()
        sfxColossusCollapse?.dispose()
        sfxSwordSlash?.dispose()
        sfxSwordCleave?.dispose()
        sfxSwordDeflect?.dispose()
        sfxWeakPointHit?.dispose()
        sfxSentinelAggro?.dispose()
        sfxSentinelTelegraph?.dispose()
        sfxSentinelLunge?.dispose()
        sfxSentinelHit?.dispose()
        sfxSentinelShatter?.dispose()
        sfxTargetLock?.dispose()
        sfxTargetUnlock?.dispose()
        sfxFootstepSand?.dispose()
        sfxFootstepStone?.dispose()
        sfxPlayerJump?.dispose()
        sfxPlayerLand?.dispose()
        sfxPlayerMantle?.dispose()
        sfxPlayerHurt?.dispose()
    }
}
