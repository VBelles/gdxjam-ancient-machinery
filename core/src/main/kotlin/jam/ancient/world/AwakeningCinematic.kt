package jam.ancient.world

import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import jam.ancient.audio.AudioDirector
import jam.ancient.colossus.Colossus
import jam.ancient.combat.DebrisSystem
import jam.ancient.player.Player
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

enum class AwakeningPhase {
    DORMANT,
    PULLING_BLADE,
    CORE_FLIGHT,
    ASSEMBLING,
    HANDOFF,
    AWAKENED,
    CROWN_STRIKE,
    LEAP_OFF,
    COLLAPSING,
    DEFEATED,
}

/**
 * Directs:
 * 1. Crystal-clear Relic Blade pull (3/4 hero close-up: reach -> heave blade out of stone -> overhead salute)
 * 2. Distant Weak-Point Core flight into the storm sun & volumetric god rays
 * 3. Desert-wide Colossus + Sanctuary ruin assembly into the 64m titan
 * 4. Colossus defeat collapse scattering both the titan AND the sanctuary puzzle pieces back onto the desert floor!
 */
class AwakeningCinematic(private val audio: AudioDirector) {
    var phase = AwakeningPhase.DORMANT
        private set
    var phaseTime = 0f
        private set
    var platformReveal = 0f
        private set
    var coreVisibility = 1f
        private set
    var coreScale = 1f
        private set
    var corePulseBoost = 0f
        private set

    val isPlaying: Boolean
        get() = phase == AwakeningPhase.PULLING_BLADE ||
            phase == AwakeningPhase.CORE_FLIGHT ||
            phase == AwakeningPhase.ASSEMBLING ||
            phase == AwakeningPhase.HANDOFF ||
            phase == AwakeningPhase.CROWN_STRIKE ||
            phase == AwakeningPhase.LEAP_OFF ||
            phase == AwakeningPhase.COLLAPSING

    val isDormant: Boolean get() = phase == AwakeningPhase.DORMANT
    val isAwakened: Boolean get() = phase == AwakeningPhase.AWAKENED
    val isDefeated: Boolean get() = phase == AwakeningPhase.DEFEATED
    val isEndingCinematic: Boolean
        get() = phase == AwakeningPhase.CROWN_STRIKE ||
            phase == AwakeningPhase.LEAP_OFF ||
            phase == AwakeningPhase.COLLAPSING

    private var bladeEventFired = false
    private var coreLaunchFired = false
    private var coreArriveFired = false
    private var eyeIgniteFired = false
    private var mainThemeFired = false
    private var trailTimer = 0f
    private var rumbleTimer = 0f

    private val coreStart = Vector3()
    private val coreMid = Vector3()
    private val coreTarget = Vector3()
    private val camPos = Vector3()
    private val camLook = Vector3()
    private val handoffStartPos = Vector3()
    private val handoffStartLook = Vector3()
    private val dustPos = Vector3()
    private val leapStartPos = Vector3()
    private val leapMidPos = Vector3()
    private val leapEndPos = Vector3()
    private val collapseStartPos = Vector3()
    private val leapAwayDir = Vector3(0f, 0f, 1f)
    private var leapLandedFired = false
    private var strikeBlastFired = false

    fun resetDormant(colossus: Colossus, sanctuary: IntroSanctuary, player: Player, platforms: FloatingPlatforms) {
        phase = AwakeningPhase.DORMANT
        phaseTime = 0f
        platformReveal = 0f
        coreVisibility = 1f
        coreScale = 1f
        corePulseBoost = 0f
        bladeEventFired = false
        coreLaunchFired = false
        coreArriveFired = false
        eyeIgniteFired = false
        mainThemeFired = false
        trailTimer = 0f
        rumbleTimer = 0f
        leapEndPos.setZero()
        leapLandedFired = false
        strikeBlastFired = false

        sanctuary.reset()
        colossus.resetEncounter()
        colossus.walking = false
        colossus.assembly = 0f
        colossus.eyeGlow = 0f
        colossus.corePos.set(sanctuary.cagedCorePos)
        platforms.enabled = false

        player.hasWeapon = false
        player.pullAnim = -1f
        player.resetResonance()
        player.clearAttachments()
        player.resetTransientTimers()
        player.position.set(sanctuary.spawnPos.x, Terrain.height(sanctuary.spawnPos.x, sanctuary.spawnPos.z) + Player.HALF_HEIGHT, sanctuary.spawnPos.z)
        player.velocity.setZero()
        player.faceDirection(MathUtils.PI)
        audio.onIntroReset()
    }

    fun skipToAwakened(colossus: Colossus, sanctuary: IntroSanctuary, player: Player, platforms: FloatingPlatforms) {
        sanctuary.solveInstantly()
        sanctuary.markBladePulled()
        sanctuary.solidsActive = false
        phase = AwakeningPhase.AWAKENED
        phaseTime = 0f
        platformReveal = 1f
        coreVisibility = 0f
        coreScale = 1f
        corePulseBoost = 0f
        leapEndPos.setZero()
        leapLandedFired = false
        strikeBlastFired = false

        colossus.resetEncounter()
        colossus.assembly = 1f
        colossus.eyeGlow = 1f
        colossus.walking = true
        colossus.weakPointWorldPos(colossus.corePos)
        platforms.enabled = true
        player.hasWeapon = true
        player.pullAnim = -1f
        player.resetResonance()
        audio.onMainThemeStart()
    }

    fun startPullCinematic(colossus: Colossus, sanctuary: IntroSanctuary, player: Player) {
        if (phase != AwakeningPhase.DORMANT) return
        phase = AwakeningPhase.PULLING_BLADE
        phaseTime = 0f
        bladeEventFired = false
        coreLaunchFired = false
        coreArriveFired = false
        eyeIgniteFired = false
        mainThemeFired = false
        trailTimer = 0f
        rumbleTimer = 0f

        // Stand right on the top Sword Altar dais directly in front of the planted Relic Blade!
        val standX = sanctuary.altarPos.x
        val standZ = sanctuary.altarPos.z + 0.92f
        val standY = sanctuary.refY + 1.10f + Player.HALF_HEIGHT
        player.clearAttachments()
        player.position.set(standX, standY, standZ)
        player.velocity.setZero()
        player.faceDirection(MathUtils.PI)
        player.pullAnim = 0f
        sanctuary.bladePullOffset = 0f

        colossus.weakPointWorldPos(coreTarget)
        coreStart.set(sanctuary.cagedCorePos)
        colossus.corePos.set(coreStart)
        audio.onSwordPullStart()
    }

    /**
     * Triggers the climactic 3-act Victory Cinematic when the player lands the final strike on the kneeling Crown:
     * 1. CROWN_STRIKE: tight hero shot plunging the Relic Blade into the blazing crown core
     * 2. LEAP_OFF: rogue vaults far off the collapsing titan; camera waits at the desert landing point watching them land!
     * 3. COLLAPSING: from the landed foreground vantage, watch the 64m Colossus shatter and scatter back to its initial desert dunes!
     */
    fun startCrownFinisher(
        colossus: Colossus,
        sanctuary: IntroSanctuary,
        player: Player,
        platforms: FloatingPlatforms,
        debris: DebrisSystem,
    ) {
        if (phase != AwakeningPhase.AWAKENED) return
        phase = AwakeningPhase.CROWN_STRIKE
        phaseTime = 0f
        rumbleTimer = 0f
        trailTimer = 0f
        strikeBlastFired = false
        leapLandedFired = false

        colossus.hp = 0
        colossus.walking = false
        colossus.holdKneelingPose()
        platforms.enabled = false
        player.clearAttachments()
        player.velocity.setZero()
        player.resetResonance()
        player.pullAnim = 0.25f

        colossus.weakPointWorldPos(coreTarget)
        val sinH = sin(colossus.heading)
        val cosH = cos(colossus.heading)
        // Stand heroically on the front bronze rim of the crown altar facing the blazing Core!
        player.position.set(coreTarget.x + sinH * 1.9f, coreTarget.y + 0.85f, coreTarget.z + cosH * 1.9f)
        player.faceDirection(colossus.heading + MathUtils.PI)

        // Compute dramatic escape landing point in the OPEN central desert valley lane (guaranteed free of side-valley ruin pillars!)
        val dirSign = if (cosH >= 0f) 1f else -1f
        val landZ = colossus.position.z + dirSign * 64f
        val landX = Terrain.valleyCenterX(landZ)
        leapAwayDir.set(landX - colossus.position.x, 0f, landZ - colossus.position.z).nor()
        leapStartPos.set(player.position)
        leapEndPos.set(landX, Terrain.height(landX, landZ) + Player.HALF_HEIGHT, landZ)
        leapMidPos.set(leapStartPos).lerp(leapEndPos, 0.44f).add(0f, 19.0f, 0f)
        collapseStartPos.set(colossus.position)

        colossus.triggerHitRipple(coreTarget, Vector3.Y, intensity = 2.0f)
        debris.burst(coreTarget, count = 36, baseSpeed = 16f, emberRatio = 0.94f, scaleMul = 1.05f)
        audio.onWeakPointStrike()
    }

    /** Triggers the Colossus defeat collapse directly (e.g. K hotkey or skipping Leap-Off). */
    fun triggerCollapse(colossus: Colossus, sanctuary: IntroSanctuary, player: Player, platforms: FloatingPlatforms, debris: DebrisSystem) {
        if (phase != AwakeningPhase.AWAKENED && phase != AwakeningPhase.CROWN_STRIKE && phase != AwakeningPhase.LEAP_OFF) return
        phase = AwakeningPhase.COLLAPSING
        phaseTime = 0f
        rumbleTimer = 0f
        colossus.hp = 0
        colossus.walking = false
        platforms.enabled = false
        player.clearAttachments()
        player.pullAnim = -1f
        player.resetResonance()
        collapseStartPos.set(colossus.position)
        if (leapEndPos.len2() < 1f) {
            val sinH = sin(colossus.heading)
            val cosH = cos(colossus.heading)
            leapAwayDir.set(sinH, 0f, cosH).nor()
            leapEndPos.set(player.position)
        }
        colossus.weakPointWorldPos(coreTarget)
        debris.burst(coreTarget, count = 42, baseSpeed = 20f, emberRatio = 0.85f, scaleMul = 1.4f)
        audio.onColossusCollapse()
    }

    fun skipActiveCinematic(
        colossus: Colossus,
        sanctuary: IntroSanctuary,
        player: Player,
        platforms: FloatingPlatforms,
    ) {
        if (isEndingCinematic) {
            colossus.hp = 0
            colossus.assembly = 0f
            colossus.eyeGlow = 0f
            colossus.walking = false
            colossus.position.set(colossus.initialPos)
            platformReveal = 0f
            coreVisibility = 0f
            platforms.enabled = false
            sanctuary.solidsActive = true
            player.clearAttachments()
            player.pullAnim = -1f
            if (leapEndPos.len2() > 1f) {
                player.position.set(leapEndPos)
                player.faceDirection(kotlin.math.atan2(colossus.initialPos.x - leapEndPos.x, colossus.initialPos.z - leapEndPos.z))
            }
            phase = AwakeningPhase.DEFEATED
            phaseTime = 0f
            audio.onIntroReset()
        } else {
            skipToAwakened(colossus, sanctuary, player, platforms)
        }
    }

    fun update(
        dt: Float,
        time: Float,
        colossus: Colossus,
        sanctuary: IntroSanctuary,
        player: Player,
        platforms: FloatingPlatforms,
        debris: DebrisSystem,
        onShake: (Float) -> Unit,
    ) {
        when (phase) {
            AwakeningPhase.DORMANT -> {
                colossus.walking = false
                colossus.assembly = 0f
                colossus.eyeGlow = 0f
                colossus.corePos.set(sanctuary.cagedCorePos)
                sanctuary.solidsActive = true
                coreVisibility = 1f
                coreScale = if (sanctuary.altarUnsealed) 1.18f else 0.92f
                corePulseBoost = if (sanctuary.altarUnsealed) 1.0f else 0.25f
                platformReveal = 0f
                platforms.enabled = false
                player.pullAnim = -1f
            }

            AwakeningPhase.PULLING_BLADE -> {
                phaseTime += dt
                val totalPullDur = 2.85f
                val t = phaseTime
                player.pullAnim = (t / totalPullDur).coerceIn(0f, 1f)

                // 0.00..0.90s: rogue reaches onto the hilt; 0.90..2.02s: blade slides physically out of the stone!
                if (t in 0.90f..2.02f) {
                    val heave = ((t - 0.90f) / 1.12f).coerceIn(0f, 1f)
                    sanctuary.bladePullOffset = heave * heave * 1.05f
                    trailTimer += dt
                    if (trailTimer > 0.10f) {
                        trailTimer = 0f
                        debris.burst(sanctuary.bladePos, count = 5, baseSpeed = 5.5f, emberRatio = 0.9f, scaleMul = 0.35f)
                        onShake(0.08f + heave * 0.14f)
                    }
                }

                // At t = 2.02s (pullAnim ≈ 0.71): BLADE PULLED FREE -> rogue hoists it high overhead!
                if (!bladeEventFired && t >= 2.02f) {
                    bladeEventFired = true
                    player.hasWeapon = true
                    sanctuary.markBladePulled()
                    debris.burst(sanctuary.bladePos, count = 30, baseSpeed = 12f, emberRatio = 0.90f, scaleMul = 0.65f)
                    onShake(0.48f)
                    audio.onSwordPulled()
                }

                if (t < 2.02f) {
                    val build = (t / 2.02f).coerceIn(0f, 1f)
                    colossus.corePos.set(sanctuary.cagedCorePos).add(0f, sin(time * 24f) * 0.08f * build, 0f)
                    coreScale = 1.15f + build * 0.35f
                    corePulseBoost = 1.0f + build * 1.5f
                } else {
                    // Weak-Point Core snaps free as the rogue raises the blade overhead!
                    val liftT = ((t - 2.02f) / (totalPullDur - 2.02f)).coerceIn(0f, 1f)
                    val ease = liftT * liftT * (3f - 2f * liftT)
                    colossus.corePos.set(sanctuary.cagedCorePos).add(0f, ease * 9.5f, -ease * 3.0f)
                    coreScale = 1.50f + ease * 0.75f
                    corePulseBoost = 2.4f
                    trailTimer += dt
                    if (trailTimer > 0.08f) {
                        trailTimer = 0f
                        debris.burst(colossus.corePos, count = 5, baseSpeed = 6.5f, emberRatio = 0.9f, scaleMul = 0.45f)
                    }
                }
                coreVisibility = 1f

                if (t >= totalPullDur) {
                    phase = AwakeningPhase.CORE_FLIGHT
                    phaseTime = 0f
                    coreStart.set(colossus.corePos)
                    colossus.weakPointWorldPos(coreTarget)
                    coreMid.set(coreStart).lerp(coreTarget, 0.46f).add(-6f, 24f, 0f)
                    if (!coreLaunchFired) {
                        coreLaunchFired = true
                        audio.onCoreLaunch()
                    }
                }
            }

            AwakeningPhase.CORE_FLIGHT -> {
                phaseTime += dt
                // Lower blade cleanly from heroic raise into combat-ready stance after 0.5s
                if (phaseTime > 0.55f) player.pullAnim = -1f
                val dur = 2.95f
                val u = (phaseTime / dur).coerceIn(0f, 1f)
                val s = u * u * (3f - 2f * u)
                val omt = 1f - s
                colossus.corePos.set(
                    omt * omt * coreStart.x + 2f * omt * s * coreMid.x + s * s * coreTarget.x,
                    omt * omt * coreStart.y + 2f * omt * s * coreMid.y + s * s * coreTarget.y,
                    omt * omt * coreStart.z + 2f * omt * s * coreMid.z + s * s * coreTarget.z,
                )
                coreVisibility = 1f
                coreScale = 2.25f + s * 1.85f
                corePulseBoost = 2.6f

                trailTimer += dt
                if (trailTimer > 0.055f) {
                    trailTimer = 0f
                    debris.burst(colossus.corePos, count = 4, baseSpeed = 5.5f, emberRatio = 0.92f, scaleMul = 0.65f)
                }

                if (u > 0.78f) {
                    colossus.assembly = ((u - 0.78f) / 0.22f) * 0.05f
                }

                if (u >= 1f) {
                    if (!coreArriveFired) {
                        coreArriveFired = true
                        debris.burst(coreTarget, count = 34, baseSpeed = 19f, emberRatio = 0.95f, scaleMul = 1.35f)
                        onShake(0.60f)
                        audio.onCoreArrived()
                        audio.onAssemblyStart()
                    }
                    phase = AwakeningPhase.ASSEMBLING
                    phaseTime = 0f
                }
            }

            AwakeningPhase.ASSEMBLING -> {
                phaseTime += dt
                player.pullAnim = -1f
                val asmDur = 4.45f
                val u = (phaseTime / asmDur).coerceIn(0f, 1f)
                val ease = u * u * (3f - 2f * u)
                colossus.assembly = 0.05f + 0.95f * ease
                colossus.corePos.set(coreTarget)

                // Sanctuary stone & gear pieces rip up off the desert floor to join the Colossus!
                if (colossus.assembly > 0.12f) {
                    sanctuary.solidsActive = false
                    // Gently settle player down onto the natural desert floor beneath the lifting altar
                    val groundY = Terrain.height(player.position.x, player.position.z) + Player.HALF_HEIGHT
                    if (player.position.y > groundY) {
                        player.position.y = max(groundY, player.position.y - dt * 3.8f)
                    }
                }

                coreVisibility = (1f - ((u - 0.80f) / 0.20f).coerceIn(0f, 1f))
                coreScale = 4.1f * (0.45f + 0.55f * coreVisibility)
                corePulseBoost = 2.8f

                rumbleTimer += dt
                if (u < 0.90f && rumbleTimer > 0.40f) {
                    rumbleTimer = 0f
                    val ang = time * 2.7f
                    val rad = 18f + (1f - u) * 34f
                    val dx = colossus.position.x + cos(ang) * rad
                    val dz = colossus.position.z + sin(ang) * rad
                    dustPos.set(dx, Terrain.height(dx, dz) + 0.8f, dz)
                    debris.burst(dustPos, count = 10, baseSpeed = 12f, emberRatio = 0.28f, scaleMul = 1.05f)
                    onShake(0.18f + u * 0.22f)
                }

                if (u >= 0.88f) {
                    val eyeT = ((phaseTime - asmDur * 0.88f) / 0.85f).coerceIn(0f, 1f)
                    colossus.eyeGlow = eyeT * eyeT * (3f - 2f * eyeT)
                    if (!eyeIgniteFired) {
                        eyeIgniteFired = true
                        colossus.triggerStepPulse(0, strength = 1.35f)
                        debris.burst(colossus.position, count = 24, baseSpeed = 14f, emberRatio = 0.35f, scaleMul = 1.2f)
                        onShake(0.85f)
                        audio.onColossusAwakened()
                    }
                }

                if (phaseTime >= asmDur + 0.75f) {
                    colossus.assembly = 1f
                    colossus.eyeGlow = 1f
                    colossus.walking = true
                    platforms.enabled = true
                    handoffStartPos.set(camPos)
                    handoffStartLook.set(camLook)
                    phase = AwakeningPhase.HANDOFF
                    phaseTime = 0f
                    if (!mainThemeFired) {
                        mainThemeFired = true
                        audio.onMainThemeStart()
                    }
                }
            }

            AwakeningPhase.HANDOFF -> {
                phaseTime += dt
                val dur = 1.65f
                val u = (phaseTime / dur).coerceIn(0f, 1f)
                platformReveal = u * u * (3f - 2f * u)
                coreVisibility = 0f
                if (u >= 1f) {
                    platformReveal = 1f
                    phase = AwakeningPhase.AWAKENED
                    phaseTime = 0f
                }
            }

            AwakeningPhase.AWAKENED -> {
                platformReveal = 1f
                coreVisibility = 0f
                colossus.assembly = 1f
                colossus.eyeGlow = 1f
                sanctuary.solidsActive = false
                platforms.enabled = true
            }

            AwakeningPhase.CROWN_STRIKE -> {
                phaseTime += dt
                val dur = 1.55f
                val u = (phaseTime / dur).coerceIn(0f, 1f)
                colossus.holdKneelingPose()
                colossus.weakPointWorldPos(coreTarget)
                val sinH = sin(colossus.heading)
                val cosH = cos(colossus.heading)
                player.position.set(coreTarget.x + sinH * 1.9f, coreTarget.y + 0.85f, coreTarget.z + cosH * 1.9f)
                player.faceDirection(colossus.heading + MathUtils.PI)
                // Heroic blade strike -> overhead surge pose cleanly beside the rising shattered Core!
                player.pullAnim = (0.45f + u * 0.50f).coerceIn(0f, 1f)
                colossus.corePos.set(coreTarget).add(0f, 1.95f + u * 2.4f, 0f)
                coreVisibility = (u * 1.35f).coerceIn(0f, 1f)
                coreScale = 0.85f + u * 0.75f
                corePulseBoost = 2.6f
                platformReveal = (1f - u * 1.2f).coerceIn(0f, 1f)

                trailTimer += dt
                if (trailTimer > 0.12f) {
                    trailTimer = 0f
                    debris.burst(coreTarget, count = 10, baseSpeed = 12f, emberRatio = 0.92f, scaleMul = 0.72f)
                    onShake(0.32f + u * 0.45f)
                }

                if (u >= 1f) {
                    if (!strikeBlastFired) {
                        strikeBlastFired = true
                        debris.burst(coreTarget, count = 44, baseSpeed = 22f, emberRatio = 0.95f, scaleMul = 1.25f)
                        onShake(0.85f)
                        audio.onCoreLaunch()
                        audio.onColossusAwakened()
                    }
                    player.pullAnim = -1f
                    leapStartPos.set(player.position)
                    leapMidPos.set(leapStartPos).lerp(leapEndPos, 0.44f).add(0f, 18.5f, 0f)
                    phase = AwakeningPhase.LEAP_OFF
                    phaseTime = 0f
                }
            }

            AwakeningPhase.LEAP_OFF -> {
                phaseTime += dt
                val dur = 2.05f
                val u = (phaseTime / dur).coerceIn(0f, 1f)
                val omt = 1f - u
                // Smooth soaring parabolic escape leap from the collapsing skull down to the desert landing vantage!
                player.position.set(
                    omt * omt * leapStartPos.x + 2f * omt * u * leapMidPos.x + u * u * leapEndPos.x,
                    omt * omt * leapStartPos.y + 2f * omt * u * leapMidPos.y + u * u * leapEndPos.y,
                    omt * omt * leapStartPos.z + 2f * omt * u * leapMidPos.z + u * u * leapEndPos.z,
                )
                val lookBackYaw = kotlin.math.atan2(colossus.position.x - player.position.x, colossus.position.z - player.position.z)
                val jumpFwdYaw = kotlin.math.atan2(leapEndPos.x - leapStartPos.x, leapEndPos.z - leapStartPos.z)
                // Face forward during the jump, then spin gracefully on landing to face the dying Colossus!
                player.faceDirection(if (u < 0.80f) jumpFwdYaw else lookBackYaw)
                colossus.holdKneelingPose()
                platformReveal = 0f
                coreVisibility = (1f - u * 1.4f).coerceIn(0f, 1f)

                // Colossus begins cracking apart right as the rogue clears its horns!
                if (u > 0.65f) {
                    val crackT = (u - 0.65f) / 0.35f
                    colossus.assembly = 1f - crackT * 0.08f
                }

                if (u >= 1f) {
                    player.position.set(leapEndPos)
                    player.velocity.setZero()
                    player.faceDirection(lookBackYaw)
                    if (!leapLandedFired) {
                        leapLandedFired = true
                        debris.burst(leapEndPos, count = 18, baseSpeed = 8.5f, emberRatio = 0.14f, scaleMul = 0.70f)
                        onShake(0.42f)
                        audio.onPlayerLand(1.25f, onStone = false)
                        audio.onColossusCollapse()
                    }
                    collapseStartPos.set(colossus.position)
                    phase = AwakeningPhase.COLLAPSING
                    phaseTime = 0f
                    rumbleTimer = 0f
                }
            }

            AwakeningPhase.COLLAPSING -> {
                phaseTime += dt
                val dur = 4.2f
                val u = (phaseTime / dur).coerceIn(0f, 1f)
                val ease = u * u * (3f - 2f * u)
                // Colossus shatters back across the desert AND its scattered pieces smoothly return to their initial valley positions!
                colossus.assembly = (0.92f * (1f - ease)).coerceIn(0f, 1f)
                colossus.position.set(collapseStartPos).lerp(colossus.initialPos, ease * ease)
                colossus.position.y = Terrain.height(colossus.position.x, colossus.position.z)
                colossus.eyeGlow = (1f - u * 2.0f).coerceIn(0f, 1f)
                platformReveal = 0f
                coreVisibility = 0f
                colossus.walking = false
                platforms.enabled = false

                rumbleTimer += dt
                if (rumbleTimer > 0.28f && u < 0.92f) {
                    rumbleTimer = 0f
                    val ang = time * 3.1f
                    val rad = 8f + ease * 48f
                    val dx = colossus.position.x + cos(ang) * rad
                    val dz = colossus.position.z + sin(ang) * rad
                    dustPos.set(dx, Terrain.height(dx, dz) + 1.2f, dz)
                    debris.burst(dustPos, count = 14, baseSpeed = 14f, emberRatio = 0.28f, scaleMul = 1.15f)
                    onShake(0.50f * (1f - u * 0.65f))
                }

                if (u >= 1f) {
                    colossus.assembly = 0f
                    colossus.eyeGlow = 0f
                    colossus.position.set(colossus.initialPos)
                    platformReveal = 0f
                    sanctuary.solidsActive = true
                    phase = AwakeningPhase.DEFEATED
                    phaseTime = 0f
                    audio.onIntroReset()
                }
            }

            AwakeningPhase.DEFEATED -> {
                colossus.assembly = 0f
                colossus.eyeGlow = 0f
                colossus.walking = false
                platformReveal = 0f
                coreVisibility = 0f
                platforms.enabled = false
                sanctuary.solidsActive = true
            }
        }
    }

    fun applyCamera(
        camera: PerspectiveCamera,
        time: Float,
        colossus: Colossus,
        sanctuary: IntroSanctuary,
        player: Player,
        gameplayCamPos: Vector3,
        gameplayCamLook: Vector3,
        cameraShake: Float,
    ): Boolean {
        if (!isPlaying) {
            if (camera.fieldOfView != 58f) {
                camera.fieldOfView = 58f
                camera.update()
            }
            return false
        }

        val shakeX = if (cameraShake > 0.002f) sin(time * 10.5f) * cameraShake * 0.42f else 0f
        val shakeY = if (cameraShake > 0.002f) (cos(time * 12.5f) - 0.35f) * cameraShake * 0.48f else 0f
        val shakeZ = if (cameraShake > 0.002f) sin(time * 9.2f + 1.1f) * cameraShake * 0.42f else 0f

        when (phase) {
            AwakeningPhase.PULLING_BLADE -> {
                val u = (phaseTime / 2.85f).coerceIn(0f, 1f)
                val ease = u * u * (3f - 2f * u)
                // Crisp 3/4 side-front hero close-up: full hooded rogue + gleaming blade sliding out of the stone!
                val ang = 1.18f - ease * 0.55f
                val dist = 3.85f + ease * 0.45f
                camPos.set(
                    sanctuary.altarPos.x + sin(ang) * dist,
                    sanctuary.refY + 2.35f + ease * 0.45f,
                    sanctuary.altarPos.z + 0.45f + cos(ang) * dist,
                )
                // Look straight at the rogue + blade hilt, gently rising as the rogue hoists the sword overhead!
                val hoistLook = ((u - 0.65f) / 0.35f).coerceIn(0f, 1f)
                camLook.set(
                    sanctuary.altarPos.x,
                    sanctuary.refY + 2.15f + hoistLook * 1.15f,
                    sanctuary.altarPos.z + 0.42f,
                )
                camera.fieldOfView = 50f - ease * 3f
            }

            AwakeningPhase.CORE_FLIGHT -> {
                val u = (phaseTime / 2.95f).coerceIn(0f, 1f)
                val ease = u * u * (3f - 2f * u)
                camPos.set(
                    player.position.x + 3.2f + ease * 2.8f,
                    player.position.y + 1.9f + ease * 1.4f,
                    player.position.z + 7.2f + ease * 3.5f,
                )
                camLook.set(colossus.corePos)
                camera.fieldOfView = 49f + ease * 11f
            }

            AwakeningPhase.ASSEMBLING -> {
                val u = (phaseTime / 5.20f).coerceIn(0f, 1f)
                val ease = u * u * (3f - 2f * u)
                camPos.set(
                    player.position.x + 6.0f - ease * 3.2f,
                    player.position.y + 3.3f - ease * 0.6f,
                    player.position.z + 10.7f - ease * 3.8f,
                )
                camLook.set(
                    colossus.position.x,
                    colossus.position.y + 24f + ease * 16f,
                    colossus.position.z,
                )
                camera.fieldOfView = 60f - ease * 3f
            }

            AwakeningPhase.HANDOFF -> {
                val u = (phaseTime / 1.65f).coerceIn(0f, 1f)
                val ease = u * u * (3f - 2f * u)
                camPos.set(handoffStartPos).lerp(gameplayCamPos, ease)
                camLook.set(handoffStartLook).lerp(gameplayCamLook, ease)
                camera.fieldOfView = 57f + ease * 1f
            }

            AwakeningPhase.CROWN_STRIKE -> {
                val u = (phaseTime / 1.55f).coerceIn(0f, 1f)
                val ease = u * u * (3f - 2f * u)
                colossus.weakPointWorldPos(coreTarget)
                val ang = colossus.heading + 0.65f - ease * 0.45f
                val dist = 7.4f + ease * 2.8f
                camPos.set(
                    coreTarget.x + sin(ang) * dist,
                    coreTarget.y + 2.6f + ease * 1.4f,
                    coreTarget.z + cos(ang) * dist,
                )
                camLook.set(coreTarget.x, coreTarget.y + 1.8f, coreTarget.z)
                camera.fieldOfView = 50f + ease * 4f
            }

            AwakeningPhase.LEAP_OFF -> {
                val u = (phaseTime / 2.05f).coerceIn(0f, 1f)
                val ease = u * u * (3f - 2f * u)
                // Camera waits right at the open desert landing vantage watching the rogue soar in & touch down!
                val rightX = -leapAwayDir.z
                val rightZ = leapAwayDir.x
                camPos.set(
                    leapEndPos.x + leapAwayDir.x * (12.5f - ease * 1.5f) + rightX * (4.4f - ease * 1.2f),
                    leapEndPos.y + 2.8f + (1f - ease) * 1.0f,
                    leapEndPos.z + leapAwayDir.z * (12.5f - ease * 1.5f) + rightZ * (4.4f - ease * 1.2f),
                )
                val colMidY = colossus.position.y + 24f
                camLook.set(
                    MathUtils.lerp(player.position.x, colossus.position.x, ease * 0.42f),
                    MathUtils.lerp(player.position.y + 0.6f, colMidY * 0.58f + leapEndPos.y * 0.42f, ease * 0.48f),
                    MathUtils.lerp(player.position.z, colossus.position.z, ease * 0.42f),
                )
                camera.fieldOfView = 56f + ease * 3f
            }

            AwakeningPhase.COLLAPSING -> {
                val u = (phaseTime / 4.2f).coerceIn(0f, 1f)
                val ease = u * u * (3f - 2f * u)
                // Wide heroic shot behind the landed rogue watching the 64m Colossus shatter & return to the desert dunes!
                val rightX = -leapAwayDir.z
                val rightZ = leapAwayDir.x
                camPos.set(
                    leapEndPos.x + leapAwayDir.x * (13.5f + ease * 7.5f) + rightX * (3.6f - ease * 0.8f),
                    leapEndPos.y + 3.4f + ease * 3.8f,
                    leapEndPos.z + leapAwayDir.z * (13.5f + ease * 7.5f) + rightZ * (3.6f - ease * 0.8f),
                )
                camLook.set(
                    MathUtils.lerp(leapEndPos.x, colossus.position.x, 0.78f),
                    colossus.position.y + 22f * (1f - ease * 0.55f),
                    MathUtils.lerp(leapEndPos.z, colossus.position.z, 0.78f),
                )
                camera.fieldOfView = 59f + ease * 4f
            }

            else -> return false
        }

        val minY = Terrain.height(camPos.x, camPos.z) + 1.2f
        camera.position.set(camPos.x + shakeX, max(minY, camPos.y) + shakeY, camPos.z + shakeZ)
        camera.up.set(Vector3.Y)
        camera.lookAt(camLook)
        camera.update()
        return true
    }
}
