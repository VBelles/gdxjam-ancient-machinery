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
            phase == AwakeningPhase.HANDOFF

    val isDormant: Boolean get() = phase == AwakeningPhase.DORMANT
    val isAwakened: Boolean get() = phase == AwakeningPhase.AWAKENED
    val isDefeated: Boolean get() = phase == AwakeningPhase.DEFEATED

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

        sanctuary.reset()
        colossus.hp = Colossus.MAX_HP
        colossus.walking = false
        colossus.assembly = 0f
        colossus.eyeGlow = 0f
        colossus.corePos.set(sanctuary.cagedCorePos)
        platforms.enabled = false

        player.hasWeapon = false
        player.pullAnim = -1f
        player.resetResonance()
        player.clearAttachments()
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

        colossus.hp = Colossus.MAX_HP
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

    /** Triggers the Colossus defeat collapse, scattering both the giant & sanctuary puzzle pieces back onto the floor! */
    fun triggerCollapse(colossus: Colossus, sanctuary: IntroSanctuary, player: Player, platforms: FloatingPlatforms, debris: DebrisSystem) {
        if (phase != AwakeningPhase.AWAKENED) return
        phase = AwakeningPhase.COLLAPSING
        phaseTime = 0f
        rumbleTimer = 0f
        colossus.hp = 0
        colossus.walking = false
        platforms.enabled = false
        player.clearAttachments()
        player.resetResonance()
        colossus.weakPointWorldPos(coreTarget)
        debris.burst(coreTarget, count = 42, baseSpeed = 20f, emberRatio = 0.85f, scaleMul = 1.4f)
        audio.onColossusCollapse()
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

            AwakeningPhase.COLLAPSING -> {
                phaseTime += dt
                val dur = 3.4f
                val u = (phaseTime / dur).coerceIn(0f, 1f)
                val ease = u * u * (3f - 2f * u)
                // Colossus shatters back across the desert AND all Sanctuary puzzle pieces crash back to the floor!
                colossus.assembly = 1f - ease
                colossus.eyeGlow = (1f - u * 2.2f).coerceIn(0f, 1f)
                platformReveal = (1f - u * 2.5f).coerceIn(0f, 1f)
                coreVisibility = 0f
                colossus.walking = false
                platforms.enabled = false

                rumbleTimer += dt
                if (rumbleTimer > 0.28f && u < 0.92f) {
                    rumbleTimer = 0f
                    val ang = time * 3.1f
                    val rad = 8f + ease * 42f
                    val dx = colossus.position.x + cos(ang) * rad
                    val dz = colossus.position.z + sin(ang) * rad
                    dustPos.set(dx, Terrain.height(dx, dz) + 1.2f, dz)
                    debris.burst(dustPos, count = 12, baseSpeed = 13f, emberRatio = 0.25f, scaleMul = 1.1f)
                    onShake(0.45f * (1f - u * 0.6f))
                }

                if (u >= 1f) {
                    colossus.assembly = 0f
                    colossus.eyeGlow = 0f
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
