package jam.colossusawake.game

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import jam.colossusawake.colossus.Colossus
import jam.colossusawake.colossus.ColossusFightState
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

class ColossusFight(
    private val colossus: Colossus,
    private val controller: PlayerController,
    private val rogue: RogueCharacter,
    private val fx: FightFx,
    private val harpoon: SceneNode,
    private val world: CollisionWorld,
    rigs: List<SentinelRig>,
    private val colossusStart: Vector3,
    private val playerStart: Vector3,
) {
    enum class Phase { INTRO, ORBS, SWARM, HARPOON, STAGGER, KNEEL, RECOVER, LAUNCH, STRIKE, VICTORY, DEFEAT }

    private enum class OrbState { IDLE, CHARGE, TO_PLAYER, TO_COLOSSUS, PARRY }

    private class PointTarget : LockTarget {
        override val pos = Vector3()
        override var alive = true
    }

    var phase = Phase.INTRO
        private set
    var phaseTime = 0f
        private set
    var hearts = MAX_HEARTS
        private set

    fun debugHeal() {
        hearts = MAX_HEARTS
    }
    var rally = 0
        private set
    var banner = ""
        private set
    var bannerTime = 0f
        private set
    var hitStop = 0f
    var shake = 0f
    var flash = 0f
    var lockTarget: LockTarget? = null
        private set

    val timeScale: Float
        get() = when (phase) {
            Phase.STRIKE -> 0.55f
            Phase.VICTORY -> if (phaseTime < 1.4f) 0.45f else 1f
            else -> 1f
        }
    val inputLocked: Boolean get() = phase == Phase.DEFEAT || phase == Phase.INTRO
    val kneelFraction: Float get() = colossus.kneelTimeFraction

    private val chest = Vector3()
    private val playerCenter = Vector3()
    private val tmpA = Vector3()
    private val tmpB = Vector3()
    private val bladeA = Vector3()
    private val bladeB = Vector3()
    private val sole = Vector3()
    private val crown = Vector3()
    private val headFwd = Vector3()
    private val strikePoint = Vector3()
    private val harpoonBase = Vector3()
    private val harpoonTip = Vector3()
    private val harpoonDropFrom = Vector3()
    private val hitDir = Vector3()

    private enum class SwarmState { OFF, FLYING, ACTIVE, DEAD }

    private val swarm = rigs.mapIndexed { i, rig ->
        PracticeEnemy(rig, Vector3(), if (i == CARRIER) CARRIER_HP else SWARM_HP, respawns = false, fierce = true)
    }
    private val swarmState = Array(swarm.size) { SwarmState.OFF }
    private val swarmFrom = Array(swarm.size) { Vector3() }
    private val swarmTo = Array(swarm.size) { Vector3() }
    private val swarmDelay = FloatArray(swarm.size)
    private val swarmT = FloatArray(swarm.size)
    private val swarmSwing = IntArray(swarm.size) { -1 }
    private var swarmLock: PracticeEnemy? = null
    private val laneOrigin = Array(swarm.size) { Vector3() }
    private var attackGap = 0f
    private var harpoonDropT = 0f
    private var harpoonLanded = false
    private var interactQueued = false
    var canActivate = false
        private set

    private val chestTarget = PointTarget()

    private var orbState = OrbState.IDLE
    private var orbTimer = 0f
    private val orbPos = Vector3()
    private val orbDir = Vector3()
    private var orbSpeed = 0f
    private var orbTravel = 0f
    private var lastOrbSwing = -1

    private var stompSide = 1
    private var stompClock = 0f
    private var stompImpactDone = false
    private var waveTwo = false
    private var swarmClock = 0f
    private var advancing = true
    private val reelFrom = Vector3()
    private val reelAt = Vector3()
    private var reelU = -1f
    private var reelSpark = 0f
    private var debugReel = false
    private var chainCut = 0f
    private var hopTime = 1f

    private var clock = 0f
    private var chainProgress = 0f
    private var victoryLeapDone = false
    private var leapStartAt = 0f
    private var landedAt = -1f
    val leapLand = Vector3()
    var leapU = 0f
        private set
    var collapseU = 0f
        private set

    /** 0 = striking the crown, 1 = leaping off, 2 = landed watching the collapse. */
    val victoryStep: Int get() = when {
        landedAt >= 0f -> 2
        victoryLeapDone -> 1
        else -> 0
    }
    private var victoryBurstTimer = 0f

    init {
        restart()
    }

    fun restart() {
        colossus.resetEncounter()
        colossus.walking = true
        colossus.position.set(colossusStart)
        colossus.heading = 0f
        colossus.steerHeading = 0f
        colossus.assembly = 1f
        colossus.eyeGlow = 1f
        colossus.stompSide = -1
        colossus.stompLift = 0f
        colossus.update(0f)
        controller.place(playerStart.x, playerStart.y, playerStart.z, Math.PI.toFloat())
        fx.reset()
        harpoon.visible = false
        harpoon.scale.set(1f, 1f, 1f)
        harpoon.setCollidableSubtree(true)
        harpoonLanded = false
        canActivate = false
        interactQueued = false
        swarmLock = null
        for (i in swarm.indices) {
            swarmState[i] = SwarmState.OFF
            swarm[i].root.visible = false
        }
        rogue.root.visible = true
        rogue.worldEffectsRoot.visible = true
        rogue.deathTime = -1f
        hearts = MAX_HEARTS
        rally = 0
        orbState = OrbState.IDLE
        orbTimer = 1.0f
        advancing = true
        chainProgress = 0f
        reelU = -1f
        victoryLeapDone = false
        landedAt = -1f
        shake = 0f
        flash = 0f
        hitStop = 0f
        lockTarget = chestTarget
        enter(Phase.INTRO)
    }

    fun debugSkip(target: String) {
        fx.hideOrb()
        orbState = OrbState.IDLE
        when (target) {
            "swarm" -> beginSwarm()
            "harpoon" -> {
                landHarpoon(controller.body.pos.x, controller.body.pos.z - 6f)
                enter(Phase.HARPOON)
            }
            "defeat" -> {
                hearts = 1
                hurtPlayer(tmpA.set(controller.body.pos).add(0f, 0f, -3f), 12f, 4.5f)
            }
            "victory" -> {
                colossus.walking = false
                colossus.holdKneelingPose()
                colossus.update(0f)
                colossus.weakPointWorldPos(strikePoint)
                strikePoint.y -= 0.35f
                controller.place(strikePoint.x, strikePoint.y, strikePoint.z, 0f)
                controller.launchToward(strikePoint, 0.01f)
                enter(Phase.VICTORY)
                victoryLeapDone = false
                landedAt = -1f
            }
            "kneel", "reel" -> {
                landHarpoon(controller.body.pos.x, controller.body.pos.z - 6f)
                beginStagger()
                debugReel = target == "reel"
            }
        }
    }


    fun interact() {
        interactQueued = true
    }

    private fun enter(next: Phase) {
        phase = next
        phaseTime = 0f
    }

    private fun setBanner(text: String, seconds: Float) {
        banner = text
        bannerTime = seconds
    }

    private val promptPos = Vector3()

    fun harpoonPrompt(): Vector3? =
        if ((phase == Phase.HARPOON && harpoonLanded) || phase == Phase.KNEEL) promptPos.set(harpoon.position.x, harpoon.position.y + 2.6f, harpoon.position.z) else null

    private fun planted(side: Int): Boolean = !(colossus.stompSide == side && colossus.stompLift > 0.15f)

    fun update(dt: Float, time: Float) {
        clock = time
        phaseTime += dt
        bannerTime = max(0f, bannerTime - dt)
        colossus.chestCoreWorldPos(chest)
        playerCenter.set(controller.body.pos).add(0f, 1.0f, 0f)

        when (phase) {
            Phase.INTRO -> {
                lockTarget = chestTarget.also { it.pos.set(chest) }
                if (phaseTime > 2.6f) {
                    enter(Phase.ORBS)
                    orbState = OrbState.IDLE
                    orbTimer = 0.6f
                }
            }
            Phase.ORBS -> updateOrbs(dt)
            Phase.SWARM -> updateSwarm(dt)
            Phase.HARPOON -> updateHarpoon(dt)
            Phase.STAGGER -> updateStagger(dt, time)
            Phase.KNEEL -> updateKneel(dt, time)
            Phase.RECOVER -> updateRecover(dt, time)
            Phase.LAUNCH -> updateLaunch(dt)
            Phase.STRIKE -> updateStrike(dt)
            Phase.VICTORY -> updateVictory(dt)
            Phase.DEFEAT -> fx.hideOrb()
        }

        orbLoopSound()
        steerColossus()
        updateWaves()
        if (phase == Phase.ORBS || phase == Phase.INTRO) {
            fx.setShield(chest, 7.5f, 0.09f + 0.02f * sin(time * 3f))
        } else {
            fx.setShield(null, 0f, 0f)
        }
        if (phase == Phase.ORBS || phase == Phase.SWARM || phase == Phase.HARPOON || phase == Phase.STAGGER) pushOutOfFeet()
        fx.focus.set(controller.body.pos)
        fx.update(dt)
        colossus.update(dt)
    }

    private fun updateOrbs(dt: Float) {
        lockTarget = chestTarget.also { it.pos.set(chest) }
        when (orbState) {
            OrbState.IDLE -> {
                fx.hideOrb()
                orbTimer -= dt
                if (orbTimer <= 0f) {
                    orbState = OrbState.CHARGE
                    orbTimer = 0f
                    Audio.play("orb_charge", 0.85f, jitter = 0f)
                }
            }
            OrbState.CHARGE -> {
                orbTimer += dt
                val u = (orbTimer / CHARGE_TIME).coerceIn(0f, 1f)
                orbPos.set(chest)
                fx.showOrb(orbPos, 0.4f + 1.5f * u, false, dt)
                fx.chargeIn(orbPos, 9f - 5f * u, FightFx.ORB_ENEMY, u, dt)
                shake = max(shake, 0.04f + 0.12f * u * u)
                if (u >= 1f) fireAtPlayer()
            }
            OrbState.TO_PLAYER -> updateOrbToPlayer(dt)
            OrbState.TO_COLOSSUS -> {
                tmpA.set(chest).sub(orbPos)
                val d = tmpA.len()
                orbDir.set(tmpA).nor()
                orbPos.mulAdd(orbDir, orbSpeed * dt)
                fx.showOrb(orbPos, 0.7f + d * 0.018f, true, dt)
                if (d < 3.5f) {
                    if (rally >= RALLY_TARGET) breakGuard() else parry()
                }
            }
            OrbState.PARRY -> {
                orbTimer += dt
                fx.showOrb(chest, 1.5f, false, dt)
                if (orbTimer >= PARRY_TIME) fireAtPlayer()
            }
        }
    }

    private fun orbLoopSound() {
        val flying = phase == Phase.ORBS && (orbState == OrbState.TO_PLAYER || orbState == OrbState.TO_COLOSSUS)
        val near = if (flying) (1f - orbPos.dst(playerCenter) / 70f).coerceIn(0f, 1f) else 0f
        Audio.loop("orb_loop", if (flying) 0.12f + 0.7f * near * near else 0f, pitch = min(1.4f, 0.9f + 0.05f * rally))
    }

    private fun orbRadius(distToPlayer: Float): Float = 0.45f + distToPlayer * 0.024f

    private fun fireAtPlayer() {
        orbPos.set(chest)
        orbDir.set(playerCenter).sub(orbPos).nor()
        orbSpeed = ORB_SPEED * (1f + 0.12f * rally)
        orbTravel = 0f
        orbState = OrbState.TO_PLAYER
        Audio.play("orb_fire", 0.85f, jitter = 0.04f)
        fx.burst(chest, 3f, 0.4f, FightFx.ORB_ENEMY)
        shake = max(shake, 0.12f)
    }

    private fun updateOrbToPlayer(dt: Float) {
        tmpA.set(playerCenter).sub(orbPos)
        val dist = tmpA.len()
        if (dist > 9f) {
            tmpB.set(tmpA).nor()
            orbDir.lerp(tmpB, 1f - exp(-1.1f * dt)).nor()
        }
        val slow = if (dist < 9f) MathUtils.lerp(0.55f, 1f, ((dist - 2.5f) / 6.5f).coerceIn(0f, 1f)) else 1f
        val step = orbSpeed * slow * dt
        orbPos.mulAdd(orbDir, step)
        orbTravel += step
        val r = orbRadius(dist)
        fx.showOrb(orbPos, r, false, dt, strike = ((STRIKE_CUE - dist) / (STRIKE_CUE - 3f)).coerceIn(0f, 1f))

        if (rogue.attackCycle in SWING_FROM..SWING_TO && lastOrbSwing != rogue.swingId) {
            rogue.getBladeSegment(bladeA, bladeB)
            if (distToSegment(orbPos, bladeA, bladeB) < DEFLECT_RADIUS + r * 0.5f) {
                lastOrbSwing = rogue.swingId
                Audio.play("orb_struck", 0.95f, pitch = 1f + 0.06f * rally, jitter = 0.02f)
                rally++
                orbState = OrbState.TO_COLOSSUS
                orbSpeed = min(ORB_SPEED * (1f + 0.12f * rally) * 1.3f, 46f)
                fx.burst(orbPos, 3.2f, 0.45f, FightFx.ORB_FRIENDLY)
                hitStop = max(hitStop, 0.09f)
                shake = max(shake, 0.2f)
                return
            }
        }

        if (dist < 0.85f + r * 0.6f) {
            if (hurtPlayer(orbPos, 11f, 5.5f)) {
                Audio.play("orb_hit", 0.9f, jitter = 0.04f)
                fx.burst(orbPos, 4f, 0.5f, FightFx.ORB_ENEMY)
                rally = 0
                orbState = OrbState.IDLE
                orbTimer = 2.2f
                fx.hideOrb()
            }
            return
        }
        if (orbPos.y < 0.2f || orbTravel > 200f) {
            Audio.play("orb_burst", 0.25f + 0.65f * (1f - orbPos.dst(controller.body.pos) / 90f).coerceIn(0f, 1f), jitter = 0.05f)
            fx.burst(orbPos, 3f, 0.5f, FightFx.ORB_ENEMY)
            rally = 0
            orbState = OrbState.IDLE
            orbTimer = 1.6f
            fx.hideOrb()
        }
    }

    private fun parry() {
        orbState = OrbState.PARRY
        orbTimer = 0f
        Audio.play("orb_struck", 0.8f, pitch = 0.75f, jitter = 0.02f)
        fx.flashShield()
        fx.burst(chest, 4.5f, 0.5f, FightFx.ORB_FRIENDLY)
        colossus.triggerHitRipple(chest, tmpA.set(0f, 0.1f, 1f), 1.2f)
        shake = max(shake, 0.25f)
    }

    private fun breakGuard() {
        Audio.play("weakpoint_hit", 0.9f, pitch = 0.85f, jitter = 0.03f)
        Audio.play("orb_burst", 0.9f, pitch = 0.8f, jitter = 0.02f)
        fx.hideOrb()
        fx.burst(chest, 12f, 1.4f, 0xffd890)
        fx.burst(chest, 6.5f, 0.8f, FightFx.ORB_ENEMY)
        colossus.triggerHitRipple(chest, tmpA.set(0f, 0.15f, 1f), 2.4f)
        hitStop = max(hitStop, 0.22f)
        shake = max(shake, 0.85f)
        flash = max(flash, 0.55f)
        orbState = OrbState.IDLE
        beginSwarm()
    }

    /** The Colossus keeps stamping while the swarm fights: a telegraphed crush under the foot and a wave to jump. */
    private fun updateStomps(dt: Float) {
        val holdEnd = STOMP_LIFT + STOMP_HOLD
        val slamEnd = holdEnd + STOMP_SLAM
        stompClock += dt
        var lift = 0f
        when {
            stompClock < 0f -> lift = 0f
            stompClock < STOMP_LIFT -> {
                val u = stompClock / STOMP_LIFT
                lift = u * u * (3f - 2f * u)
            }
            stompClock < holdEnd -> lift = 1f
            stompClock < slamEnd -> {
                val u = (stompClock - holdEnd) / STOMP_SLAM
                lift = 1f - u * u
            }
            else -> {
                if (!stompImpactDone) {
                    stompImpactDone = true
                    stompImpact(stompSide)
                }
            }
        }
        colossus.stompSide = stompSide
        colossus.stompLift = lift
        colossus.footSoleWorldPos(stompSide, sole)
        if (stompClock in 0f..holdEnd + 0.01f) {
            val pulse = 0.45f + 0.35f * sin(stompClock * 9f) + 0.2f * (stompClock / holdEnd)
            fx.setTelegraph(stompSide, tmpA.set(sole.x, 0f, sole.z), STOMP_CRUSH_R, pulse.coerceIn(0f, 0.9f))
        } else {
            fx.setTelegraph(stompSide, null, 0f, 0f)
        }
        if (stompClock >= slamEnd + STOMP_REST) {
            stompClock = 0f
            stompImpactDone = false
            stompSide = 1 - stompSide
        }
    }

    private val stomping: Boolean
        get() = (phase == Phase.SWARM || phase == Phase.HARPOON) && stompClock in 0f..(STOMP_LIFT + STOMP_HOLD + STOMP_SLAM + 0.4f)

    private fun stompImpact(side: Int) {
        colossus.stompLift = 0f
        colossus.triggerStepPulse(side, 1.5f)
        colossus.footSoleWorldPos(side, sole)
        fx.setTelegraph(side, null, 0f, 0f)
        fx.spawnWave(sole)
        fx.burst(tmpA.set(sole.x, 0.4f, sole.z), 7f, 0.8f, 0xd9b078)
        val d = hypot(controller.body.pos.x - sole.x, controller.body.pos.z - sole.z)
        val near = (1f - d / 120f).coerceIn(0f, 1f)
        Audio.play("stomp_boom", 0.8f + 0.2f * near, jitter = 0.04f)
        Audio.play("titan_step", 0.5f + 0.5f * near, pitch = 0.8f, jitter = 0.04f)
        Audio.play("wave_roll", 0.35f + 0.35f * near, jitter = 0.05f)
        shake = max(shake, 0.5f * (1f - (d / 90f).coerceIn(0f, 1f)))
        if (d < STOMP_CRUSH_R && !controller.isFlying && !controller.pinned) hurtPlayer(sole, 15f, 8f)
    }

    private fun updateWaves() {
        val p = controller.body.pos
        for (w in fx.waves) {
            if (!w.alive) continue
            val d = hypot(p.x - w.center.x, p.z - w.center.z)
            if (!w.passCue && d > w.radius && d - w.radius < WAVE_CUE_LEAD) {
                w.passCue = true
                Audio.play("wave_pass", 0.9f, jitter = 0.05f)
            }
            if (w.hitDone || controller.isFlying || controller.pinned) continue
            if (kotlin.math.abs(d - w.radius) < WAVE_HIT_HALF && p.y - controller.body.groundY < WAVE_HIT_Y) {
                hurtPlayer(tmpA.set(w.center.x, 0f, w.center.z), 13f, 9f)
                w.hitDone = true
            }
        }
    }

    private fun pushOutOfFeet() {
        if (controller.isFlying || controller.pinned) return
        val p = controller.body.pos
        for (side in 0..1) {
            if (!planted(side)) continue
            colossus.footSoleWorldPos(side, sole)
            val dx = p.x - sole.x
            val dz = p.z - sole.z
            val d = hypot(dx, dz)
            val minD = FOOT_R + Units.PLAYER_RADIUS
            if (d < minD) {
                if (d < 1e-3f) {
                    p.z += minD
                } else {
                    p.x = sole.x + dx / d * minD
                    p.z = sole.z + dz / d * minD
                }
                rogue.root.position.set(p)
            }
        }
    }

    private fun beginStagger() {
        colossus.stompSide = -1
        colossus.stompLift = 0f
        for (i in 0..1) fx.setTelegraph(i, null, 0f, 0f)
        harpoonBase.set(harpoon.position)
        harpoonTip.set(harpoonBase).add(sin(harpoon.rotY) * HARPOON_TIP_FWD, HARPOON_TIP_Y, cos(harpoon.rotY) * HARPOON_TIP_FWD)
        colossus.triggerTetherStagger(0, harpoonBase)
        chainProgress = 0f
        enter(Phase.STAGGER)
        lockTarget = null
    }

    private fun updateStagger(dt: Float, time: Float) {
        chainProgress = min(1f, chainProgress + dt / 0.7f)
        fx.setChain(harpoonTip, chest, chainProgress, time)
        lockTarget = null
        if (colossus.justKnelt) {
            enter(Phase.KNEEL)
            colossus.weakPointWorldPos(crown)
            colossus.headForward(headFwd)
            headFwd.y = 0f
            headFwd.nor()
            interactQueued = false
            fx.burst(tmpA.set(harpoonBase.x, 0.5f, harpoonBase.z), 5f, 0.9f, 0x6cf0ff)
            hitStop = max(hitStop, 0.1f)
            shake = max(shake, 0.6f)
            setBanner("GRAB THE HARPOON CHAIN", 3.2f)
        }
    }

    private fun updateKneel(dt: Float, time: Float) {
        colossus.chestCoreWorldPos(chest)
        fx.setChain(harpoonTip, chest, 1f, time)
        fx.setBeam(harpoonBase, 34f, 0.12f + 0.05f * sin(time * 5f))
        lockTarget = null

        if (colossus.justBrokeFree) {
            enter(Phase.RECOVER)
            return
        }
        val p = controller.body.pos
        canActivate = hypot(p.x - harpoonBase.x, p.z - harpoonBase.z) < ACTIVATE_R && controller.body.grounded && !controller.isFlying
        if (debugReel) {
            debugReel = false
            controller.place(harpoonBase.x + 1.5f, 0f, harpoonBase.z + 1.5f, controller.facingYaw)
            beginReel()
        }
        if (interactQueued && canActivate) beginReel()
        interactQueued = false
    }

    private fun updateRecover(dt: Float, time: Float) {
        colossus.chestCoreWorldPos(chest)
        val fade = (1f - phaseTime / 1.2f).coerceIn(0f, 1f)
        fx.setChain(harpoonTip, chest, fade, time)
        fx.setBeam(harpoonBase, 34f, 0.12f * fade)
        if (fade <= 0f) {
            fx.setChain(null, null, 0f, time)
            fx.setBeam(null, 0f, 0f)
        }
        if (colossus.fightState == ColossusFightState.PATROL) beginSwarm()
    }

    /** The harpoon winds its chain back in and the hero, hanging from it, is hauled up to the kneeling Colossus. */
    private fun beginReel() {
        enter(Phase.LAUNCH)
        canActivate = false
        reelU = 0f
        reelSpark = 0f
        chainCut = 0f
        reelFrom.set(controller.body.pos)
        controller.hang(reelFrom)
        fx.burst(tmpA.set(harpoonBase).add(0f, 1.2f, 0f), 5f, 0.7f, 0xffd24a)
        Audio.play("gear_crank", 0.9f, pitch = 0.8f, jitter = 0.03f)
        shake = max(shake, 0.35f)
        setBanner("", 0f)
    }

    /** Point [u] (0 harpoon tip .. 1 chest) along the chain's sagging curve, matching [FightFx.setChain]. */
    private fun chainPoint(u: Float, out: Vector3): Vector3 = out.set(harpoonTip).lerp(chest, u).also { it.y -= CHAIN_SAG * 4f * u * (1f - u) }

    private fun updateLaunch(dt: Float) {
        colossus.holdKneelingPose()
        colossus.chestCoreWorldPos(chest)
        fx.setChain(harpoonTip, chest, 1f, phaseTime, chainCut)
        fx.setBeam(null, 0f, 0f)
        if (reelU < 0f) chainCut = min(1f, chainCut + dt * (1f - REEL_END) / hopTime)
        if (reelU >= 0f) {
            reelU = min(1f, reelU + dt / REEL_TIME)
            val along = reelU * reelU * REEL_END
            chainCut = along
            chainPoint(along, reelAt).y -= HANG_DROP
            val grab = min(1f, reelU / REEL_GRAB)
            tmpA.set(reelFrom).lerp(reelAt, grab * grab * (3f - 2f * grab))
            controller.pinTo(tmpA)
            controller.scriptYaw = atan2(chest.x - harpoonTip.x, chest.z - harpoonTip.z)
            reelSpark -= dt
            if (reelSpark <= 0f && reelU > REEL_GRAB) {
                reelSpark = 0.09f
                chainPoint(along, tmpB)
                fx.burst(tmpB, 0.9f + reelU, 0.25f, 0xffc060)
            }
            shake = max(shake, 0.12f + 0.25f * reelU)
            if (reelU >= 1f) {
                reelU = -1f
                colossus.weakPointWorldPos(strikePoint)
                strikePoint.y -= 0.35f
                val dy = strikePoint.y - controller.body.pos.y
                val vy = sqrt(2f * Units.GRAVITY * (max(dy, 0f) + HOP_APEX))
                hopTime = (vy + sqrt(vy * vy - 2f * Units.GRAVITY * dy)) / Units.GRAVITY
                controller.launchToward(strikePoint, hopTime, rise = true)
                fx.burst(tmpA.set(controller.body.pos).add(0f, 1f, 0f), 4f, 0.6f, 0x6cf0ff)
                Audio.play("core_launch", 0.8f, pitch = 1.15f, jitter = 0.03f)
            }
            return
        }
        if (controller.justArrived) {
            enter(Phase.STRIKE)
            controller.scriptYaw = atan2(headFwdXZ().x, headFwdXZ().z)
            fx.burst(tmpA.set(controller.body.pos).add(0f, 0.3f, 0f), 3.5f, 0.6f, 0xffd24a)
            setBanner("STRIKE THE CORE!", 6f)
        }
    }

    private fun headFwdXZ(): Vector3 {
        colossus.headForward(headFwd)
        headFwd.y = 0f
        return headFwd.nor()
    }

    private fun updateStrike(dt: Float) {
        colossus.holdKneelingPose()
        colossus.weakPointWorldPos(strikePoint)
        strikePoint.y -= 0.35f
        controller.pinTo(strikePoint)
        fx.setChain(null, null, 0f, phaseTime)
        if (rogue.attackCycle in 0.12f..0.62f && colossus.consumeCrownStrike()) {
            colossus.weakPointWorldPos(crown)
            enter(Phase.VICTORY)
            victoryLeapDone = false
            landedAt = -1f
            leapU = 0f
            collapseU = 0f
            victoryBurstTimer = 0f
            fx.burst(crown, 18f, 1.8f, 0xfff0c0)
            fx.burst(crown, 9f, 1.0f, 0xffa040)
            hitStop = 0.35f
            shake = 1.3f
            flash = 1f
        }
    }

    /** Leaps off the crown, lands hero-style facing the Colossus and watches it burst apart. */
    private fun updateVictory(dt: Float) {
        if (landedAt < 0f) colossus.holdKneelingPose()
        if (!victoryLeapDone) {
            colossus.weakPointWorldPos(strikePoint)
            strikePoint.y -= 0.35f
            controller.pinTo(strikePoint)
        }
        if (!victoryLeapDone && phaseTime > LEAP_AT) {
            victoryLeapDone = true
            leapStartAt = phaseTime
            controller.scriptYaw = null
            val f = headFwdXZ()
            leapLand.set(colossus.position.x + f.x * LEAP_DIST, 0f, colossus.position.z + f.z * LEAP_DIST)
            controller.launchToward(leapLand, LEAP_TIME, rise = true)
        }
        if (victoryLeapDone && landedAt < 0f) {
            leapU = ((phaseTime - leapStartAt) / LEAP_TIME).coerceIn(0f, 1f)
            if (leapU > 0.65f) colossus.assembly = 1f - (leapU - 0.65f) / 0.35f * 0.08f
        }
        if (victoryLeapDone && landedAt < 0f && controller.justArrived) {
            landedAt = phaseTime
            Audio.play("player_land", 0.75f, pitch = 0.85f)
            Audio.play("colossus_collapse", 0.96f, jitter = 0.03f)
            Audio.play("assembly_rumble", 0.95f, pitch = 0.82f, jitter = 0f)
            Audio.play("colossus_roar", 0.7f, pitch = 0.62f, jitter = 0f)
            Audio.music(Audio.Track.DORMANT)
            controller.place(leapLand.x, 0f, leapLand.z, atan2(colossus.position.x - leapLand.x, colossus.position.z - leapLand.z))
            rogue.heroLanding()
            fx.burst(tmpA.set(leapLand.x, 0.3f, leapLand.z), 4.5f, 0.7f, 0xd9b078)
            fx.shatter(tmpA, 14, ENEMY_SHARDS, 5f, 0.18f)
            shake = max(shake, 0.45f)
        }
        if (landedAt >= 0f) {
            collapseU = ((phaseTime - landedAt) / COLLAPSE_TIME).coerceIn(0f, 1f)
            val e = collapseU * collapseU * (3f - 2f * collapseU)
            colossus.assembly = 0.92f * (1f - e)
            colossus.eyeGlow = (1f - collapseU * 2f).coerceIn(0f, 1f)
            victoryBurstTimer -= dt
            if (victoryBurstTimer <= 0f && collapseU < 0.92f) {
                victoryBurstTimer = 0.26f
                colossus.weakPointWorldPos(crown)
                tmpA.set(
                    colossus.position.x + MathUtils.random(-9f, 9f),
                    MathUtils.random(4f, crown.y),
                    colossus.position.z + MathUtils.random(-9f, 9f),
                )
                fx.burst(tmpA, MathUtils.random(5f, 10f), 0.9f, 0xffa040)
                fx.shatter(tmpA, 10, ENEMY_SHARDS, 9f, 0.5f)
                Audio.play("sentinel_shatter", 0.35f, pitch = 0.6f, jitter = 0.1f)
                shake = max(shake, 0.4f)
            }
        }
        if (phaseTime > 5.5f) {
            fx.setBeam(null, 0f, 0f)
            fx.setChain(null, null, 0f, 0f)
        }
    }

    private fun standoff(): Float = when (phase) {
        Phase.INTRO, Phase.ORBS -> STANDOFF_FAR
        Phase.SWARM, Phase.HARPOON -> STANDOFF_MID
        else -> STANDOFF_NEAR
    }

    /** Marches straight at the player until it stands at the phase's distance; it only turns while walking. */
    private fun steerColossus() {
        val dx = controller.body.pos.x - colossus.position.x
        val dz = controller.body.pos.z - colossus.position.z
        val d = hypot(dx, dz)
        val s = standoff()
        if (d > s + 6f) advancing = true else if (d < s) advancing = false
        colossus.steerHeading = atan2(dx, dz)
        colossus.walking = advancing && !stomping
    }

    private fun beginSwarm() {
        colossus.stompSide = -1
        colossus.stompLift = 0f
        for (i in 0..1) fx.setTelegraph(i, null, 0f, 0f)
        for (i in swarm.indices) {
            swarmState[i] = SwarmState.OFF
            swarm[i].root.visible = false
        }
        harpoon.visible = false
        harpoon.setCollidableSubtree(false)
        harpoon.scale.set(CARRIED_SCALE, CARRIED_SCALE, CARRIED_SCALE)
        harpoonLanded = false
        swarmLock = null
        attackGap = 0f
        waveTwo = false
        swarmClock = 0f
        stompClock = -STOMP_FIRST
        stompImpactDone = false
        launchWave(false)
        enter(Phase.SWARM)
    }

    /** Wave one is every sentinel but the harpoon carrier and the last one; wave two brings those two. */
    private fun launchWave(second: Boolean) {
        colossus.chestCoreWorldPos(chest)
        val p = controller.body.pos
        val base = MathUtils.random(MathUtils.PI2)
        var n = 0
        for (i in swarm.indices) {
            if ((i == CARRIER || i == swarm.size - 1) != second) continue
            val ang = base + n * MathUtils.PI2 / 3f
            val r = MathUtils.random(7f, 11f)
            swarmFrom[i].set(chest).add(MathUtils.random(-3f, 3f), MathUtils.random(-2f, 2f), MathUtils.random(-3f, 3f))
            swarmTo[i].set(p.x + sin(ang) * r, 0f, p.z + cos(ang) * r)
            swarmDelay[i] = n * 0.35f
            swarmT[i] = 0f
            swarmSwing[i] = -1
            swarmState[i] = SwarmState.FLYING
            swarm[i].spawnAt(swarmFrom[i], 1.6f + n * 0.5f + MathUtils.random(0.8f))
            swarm[i].root.position.set(swarmFrom[i])
            swarm[i].root.visible = false
            n++
        }
        fx.burst(chest, 9f, 1.0f, FightFx.ORB_ENEMY)
        Audio.play("sentinel_aggro", 0.85f, pitch = 0.85f, jitter = 0.03f)
        hitStop = max(hitStop, 0.15f)
        shake = max(shake, 0.6f)
    }

    private fun updateSwarm(dt: Float) {
        swarmClock += dt
        updateStomps(dt)
        updateSwarmEnemies(dt)
        val firstAlive = swarm.indices.count { (it != CARRIER && it != swarm.size - 1) && swarmState[it] != SwarmState.DEAD }
        if (!waveTwo && (firstAlive == 0 || swarmClock > WAVE_TWO_TIME)) {
            waveTwo = true
            launchWave(true)
        }
        carryHarpoon()
        if (swarmState[CARRIER] == SwarmState.DEAD) {
            harpoon.visible = true
            harpoonDropFrom.set(harpoon.position)
            harpoonDropT = 0f
            harpoonLanded = false
            enter(Phase.HARPOON)
        }
    }

    private fun carryHarpoon() {
        val e = swarm[CARRIER]
        if (swarmState[CARRIER] == SwarmState.OFF) return
        harpoon.visible = e.root.visible
        val yaw = e.root.rotY
        harpoon.position.set(
            e.root.position.x - sin(yaw) * CARRY_BACK,
            e.root.position.y + CARRY_HEIGHT + e.bob,
            e.root.position.z - cos(yaw) * CARRY_BACK,
        )
        harpoon.rotY = yaw + Math.PI.toFloat()
    }

    private fun swarmBusy(): Boolean = swarm.indices.any {
        swarmState[it] == SwarmState.ACTIVE && (swarm[it].state == PracticeEnemy.State.TELEGRAPH || swarm[it].state == PracticeEnemy.State.LUNGE || swarm[it].winded)
    }

    /** Sentinels hold their charge while the Colossus' foot is about to come down. */
    private fun crushComing(): Boolean =
        stomping && stompClock > STOMP_LIFT - 0.7f && stompClock < STOMP_LIFT + STOMP_HOLD + STOMP_SLAM + 0.3f

    /** Ground lane while a sentinel charges and lunges, embers sucked into its crystal and sand kicked up as it moves. */
    private fun sentinelFx(i: Int, dt: Float) {
        val e = swarm[i]
        val crystalY = e.pos.y + e.bob + 2.08f
        when (e.state) {
            PracticeEnemy.State.TELEGRAPH -> {
                laneOrigin[i].set(e.pos)
                val c = e.charge
                fx.setLane(i, laneOrigin[i], e.lungeDir.x, e.lungeDir.z, e.lungeReach, c, (c * 5f).coerceAtMost(1f))
                fx.chargeIn(tmpA.set(e.pos.x, crystalY, e.pos.z), 1.5f + 0.6f * (1f - c), 0xff7a30, c, dt)
                if (MathUtils.randomBoolean(dt * 14f)) fx.kickDust(e.pos, MathUtils.random(-3f, 3f), MathUtils.random(-3f, 3f), 0.8f + c)
            }
            PracticeEnemy.State.LUNGE -> {
                fx.setLane(i, laneOrigin[i], e.lungeDir.x, e.lungeDir.z, e.lungeReach, 1f, 1f - e.lungeU)
                val v = e.hVelocity
                fx.kickDust(e.pos, v.x, v.z, 1.3f)
                fx.kickDust(e.pos, v.x, v.z, 1.0f)
                if (MathUtils.randomBoolean(0.6f)) fx.chargeIn(tmpA.set(e.pos.x, crystalY - 0.6f, e.pos.z), 0.5f, 0xffd080, 1f, dt)
            }
            else -> {
                fx.setLane(i, null, 0f, 0f, 0f, 0f, 0f)
                val v = e.hVelocity
                val sp = hypot(v.x, v.z)
                if (sp > 1.2f && MathUtils.randomBoolean(dt * sp * 2.5f)) fx.kickDust(e.pos, v.x, v.z, 0.7f)
                if (e.winded && MathUtils.randomBoolean(dt * 12f)) fx.vent(tmpA.set(e.pos.x, crystalY - 0.3f, e.pos.z))
                if (e.state == PracticeEnemy.State.STUNNED && MathUtils.randomBoolean(dt * 7f)) {
                    tmpB.set(MathUtils.random(-1f, 1f), 1f, MathUtils.random(-1f, 1f)).nor()
                    fx.impact(tmpA.set(e.pos.x, crystalY, e.pos.z), tmpB, 0xff7a30, 0.15f)
                }
            }
        }
    }

    private fun updateSwarmEnemies(dt: Float) {
        colossus.chestCoreWorldPos(chest)
        attackGap -= dt
        val p = controller.body.pos
        for (i in swarm.indices) {
            val e = swarm[i]
            when (swarmState[i]) {
                SwarmState.FLYING -> {
                    swarmDelay[i] -= dt
                    if (swarmDelay[i] > 0f) continue
                    if (!e.root.visible) {
                        e.root.visible = true
                        fx.burst(swarmFrom[i], 3f, 0.5f, FightFx.ORB_ENEMY)
                    }
                    swarmT[i] += dt / SWARM_FLIGHT
                    val u = swarmT[i].coerceIn(0f, 1f)
                    tmpA.set(swarmFrom[i]).lerp(swarmTo[i], u)
                    tmpA.y += 8f * 4f * u * (1f - u)
                    e.body.pos.set(tmpA)
                    e.root.position.set(tmpA)
                    if (u >= 1f) {
                        swarmState[i] = SwarmState.ACTIVE
                        e.body.vy = 0f
                        e.body.grounded = true
                        fx.burst(tmpA.set(swarmTo[i]).add(0f, 0.3f, 0f), 3.5f, 0.6f, 0xd9b078)
                        Audio.playAt("block_drop", tmpA.dst(p), 40f, 0.8f, pitch = 0.8f)
                        shake = max(shake, 0.15f)
                    }
                }
                SwarmState.ACTIVE -> {
                    e.mayAttack = attackGap <= 0f && !swarmBusy() && !crushComing()
                    val hit = e.update(dt, clock, world, p, Units.PLAYER_RADIUS, controller.isVulnerable, hitDir)
                    if (e.justStartedCharge) attackGap = ATTACK_GAP
                    if (hit && phase != Phase.DEFEAT) hurtPlayer(tmpA.set(p).sub(hitDir), 12f, 4.5f)
                    sentinelFx(i, dt)
                }
                else -> Unit
            }
        }
        separateSwarm()
        if (phase != Phase.DEFEAT) checkSwarmHits()
        lockTarget = pickSwarmTarget()
    }

    private fun separateSwarm() {
        val p = controller.body.pos
        for (i in swarm.indices) {
            if (swarmState[i] != SwarmState.ACTIVE) continue
            val a = swarm[i].body.pos
            for (j in i + 1 until swarm.size) {
                if (swarmState[j] != SwarmState.ACTIVE) continue
                val b = swarm[j].body.pos
                val dx = b.x - a.x
                val dz = b.z - a.z
                val d = hypot(dx, dz)
                val minD = PracticeEnemy.RADIUS * 2f
                if (d < minD && d > 1e-4f) {
                    val push = (minD - d) * 0.5f / d
                    a.x -= dx * push; a.z -= dz * push
                    b.x += dx * push; b.z += dz * push
                }
            }
            if (controller.isFlying || controller.pinned) continue
            val dx = p.x - a.x
            val dz = p.z - a.z
            val d = hypot(dx, dz)
            val minD = Units.PLAYER_RADIUS + PracticeEnemy.RADIUS
            if (d < minD && d > 1e-4f) {
                p.x = a.x + dx / d * minD
                p.z = a.z + dz / d * minD
                rogue.root.position.set(p)
            }
        }
    }

    private fun checkSwarmHits() {
        if (rogue.attackCycle !in HIT_FROM..HIT_TO) return
        rogue.getBladeSegment(bladeA, bladeB)
        val p = controller.body.pos
        for (i in swarm.indices) {
            val e = swarm[i]
            if (swarmState[i] != SwarmState.ACTIVE || swarmSwing[i] == rogue.swingId) continue
            if (!e.testBladeHit(bladeA, bladeB)) continue
            swarmSwing[i] = rogue.swingId
            hitDir.set(e.pos.x - p.x, 0f, e.pos.z - p.z)
            if (hitDir.len2() < 1e-4f) hitDir.set(0f, 0f, 1f)
            hitDir.nor()
            val res = e.applyHit(hitDir)
            tmpA.set(e.pos).add(-hitDir.x * PracticeEnemy.RADIUS, 1.2f, -hitDir.z * PracticeEnemy.RADIUS)
            when (res) {
                PracticeEnemy.HitResult.BLOCKED -> {
                    tmpB.set(hitDir).scl(-1f)
                    fx.clang(tmpA.add(-hitDir.x * 0.45f, 0f, -hitDir.z * 0.45f), tmpB)
                    Audio.play("sword_deflect", 0.76f, jitter = 0.08f)
                    controller.recoil(tmpB, 5f)
                    hitStop = max(hitStop, 0.05f)
                    shake = max(shake, 0.1f)
                }
                PracticeEnemy.HitResult.INTERRUPTED -> {
                    fx.setLane(i, null, 0f, 0f, 0f, 0f, 0f)
                    fx.impact(tmpA, hitDir, 0xffc060, 1.8f)
                    Audio.play("sentinel_hit", 0.9f, pitch = 0.85f, jitter = 0.05f)
                    fx.burst(tmpA, 2.4f, 0.45f, 0xffd890)
                    hitStop = max(hitStop, 0.17f)
                    shake = max(shake, 0.35f)
                }
                PracticeEnemy.HitResult.DAMAGED -> {
                    fx.impact(tmpA, hitDir, 0xffa040, 1f)
                    Audio.play("sentinel_hit", 0.8f, jitter = 0.08f)
                    hitStop = max(hitStop, 0.09f)
                    shake = max(shake, 0.2f)
                }
                PracticeEnemy.HitResult.KILLED -> {
                    fx.impact(tmpA, hitDir, 0xffa040, 1.6f)
                    killEnemy(i)
                }
                PracticeEnemy.HitResult.NONE -> Unit
            }
        }
    }

    /** Debug console: shatters every sentinel in flight or fighting within [r] metres of [p]. */
    fun debugKillNear(p: Vector3, r: Float): Int {
        var n = 0
        for (i in swarm.indices) {
            val st = swarmState[i]
            if ((st == SwarmState.ACTIVE || st == SwarmState.FLYING) && swarm[i].pos.dst(p) < r) {
                swarm[i].kill()
                killEnemy(i)
                n++
            }
        }
        return n
    }

    private fun killEnemy(i: Int) {
        val e = swarm[i]
        swarmState[i] = SwarmState.DEAD
        e.root.visible = false
        fx.setLane(i, null, 0f, 0f, 0f, 0f, 0f)
        tmpA.set(e.pos).add(0f, 1.1f, 0f)
        fx.shatter(tmpA, 24, ENEMY_SHARDS, 7f, 0.3f)
        Audio.play("sentinel_shatter", 0.88f, jitter = 0.08f)
        fx.burst(tmpA, 4f, 0.6f, 0xff7a30)
        hitStop = max(hitStop, 0.12f)
        shake = max(shake, 0.3f)
    }

    private fun pickSwarmTarget(): LockTarget? {
        val cur = swarmLock
        if (cur != null && cur.alive) {
            val i = swarm.indexOf(cur)
            if (swarmState[i] == SwarmState.ACTIVE) return cur
        }
        var best: PracticeEnemy? = null
        var bestD = Float.MAX_VALUE
        for (i in swarm.indices) {
            if (swarmState[i] != SwarmState.ACTIVE) continue
            val d = controller.body.pos.dst2(swarm[i].pos)
            if (d < bestD) {
                bestD = d
                best = swarm[i]
            }
        }
        swarmLock = best
        return best
    }

    private fun landHarpoon(x: Float, z: Float) {
        harpoon.position.set(x, 0f, z)
        harpoon.scale.set(1f, 1f, 1f)
        harpoon.visible = true
        harpoon.setCollidableSubtree(true)
        harpoon.rotY = atan2(colossus.position.x - x, colossus.position.z - z)
        harpoonDropT = 1f
        harpoonLanded = true
    }

    private fun updateHarpoon(dt: Float) {
        colossus.chestCoreWorldPos(chest)
        if (!harpoonLanded) {
            harpoonDropT = min(1f, harpoonDropT + dt / HARPOON_DROP_TIME)
            val u = harpoonDropT * harpoonDropT
            val k = MathUtils.lerp(CARRIED_SCALE, 1f, harpoonDropT)
            harpoon.scale.set(k, k, k)
            harpoon.position.y = MathUtils.lerp(harpoonDropFrom.y, 0f, u)
            if (harpoonDropT >= 1f) {
                harpoonLanded = true
                harpoon.setCollidableSubtree(true)
                Audio.play("block_drop", 0.9f, pitch = 0.7f, jitter = 0.03f)
                fx.burst(tmpA.set(harpoon.position).add(0f, 0.4f, 0f), 5f, 0.8f, 0xffd24a)
                shake = max(shake, 0.35f)
            }
        }
        val want = atan2(chest.x - harpoon.position.x, chest.z - harpoon.position.z)
        var diff = want - harpoon.rotY
        while (diff > Math.PI) diff -= MathUtils.PI2
        while (diff < -Math.PI) diff += MathUtils.PI2
        harpoon.rotY += diff * (1f - exp(-3f * dt))

        updateStomps(dt)
        updateSwarmEnemies(dt)

        val p = controller.body.pos
        val near = harpoonLanded && hypot(p.x - harpoon.position.x, p.z - harpoon.position.z) < ACTIVATE_R
        canActivate = near && !controller.isFlying && !controller.pinned
        fx.setBeam(harpoon.position, 34f, if (harpoonLanded) 0.12f + 0.04f * sin(phaseTime * 4f) else 0f)
        if (interactQueued && canActivate && phase == Phase.HARPOON) activateHarpoon()
        interactQueued = false
    }

    private fun activateHarpoon() {
        canActivate = false
        Audio.play("gear_crank", 0.9f, jitter = 0.03f)
        for (i in swarm.indices) {
            if (swarmState[i] == SwarmState.ACTIVE || swarmState[i] == SwarmState.FLYING) killEnemy(i)
        }
        fx.burst(tmpA.set(harpoon.position).add(0f, 1.2f, 0f), 7f, 0.9f, 0xffd24a)
        fx.setBeam(null, 0f, 0f)
        beginStagger()
    }

    private val hurtDir = Vector3()

    /** Hurts the player away from [from], shoving them [power] m/s and popping them up at [lift] m/s. */
    private fun hurtPlayer(from: Vector3, power: Float, lift: Float): Boolean {
        hurtDir.set(controller.body.pos.x - from.x, 0f, controller.body.pos.z - from.z)
        if (hurtDir.len2() < 1e-4f) hurtDir.set(0f, 0f, 1f)
        hurtDir.nor()
        if (!controller.receiveHit(hurtDir, power, lift)) return false
        hearts--
        Audio.play("player_hurt", 0.82f)
        fx.hurt(playerCenter.set(controller.body.pos).add(0f, 1.0f, 0f), hurtDir)
        hitStop = max(hitStop, 0.13f)
        shake = max(shake, 0.6f)
        flash = max(flash, 0.75f)
        if (hearts <= 0) {
            enter(Phase.DEFEAT)
            setBanner("", 2.8f)
            fx.hideOrb()
            rogue.deathTime = 0f
        }
        return true
    }

    private fun distToSegment(p: Vector3, a: Vector3, b: Vector3): Float {
        val abx = b.x - a.x
        val aby = b.y - a.y
        val abz = b.z - a.z
        val len2 = abx * abx + aby * aby + abz * abz
        val t = if (len2 < 1e-6f) 0f else (((p.x - a.x) * abx + (p.y - a.y) * aby + (p.z - a.z) * abz) / len2).coerceIn(0f, 1f)
        val dx = p.x - (a.x + abx * t)
        val dy = p.y - (a.y + aby * t)
        val dz = p.z - (a.z + abz * t)
        return kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
    }

    companion object {
        const val MAX_HEARTS = 3
        const val RALLY_TARGET = 3
        const val ORB_SPEED = 30f
        const val CHARGE_TIME = 1.3f
        const val WAVE_CUE_LEAD = 4f
        const val STRIKE_CUE = 11f
        const val PARRY_TIME = 0.5f
        const val DEFLECT_RADIUS = 1.9f
        const val SWING_FROM = 0.16f
        const val SWING_TO = 0.6f
        const val STOMP_LIFT = 1.5f
        const val STOMP_HOLD = 0.35f
        const val STOMP_SLAM = 0.14f
        const val STOMP_REST = 3.6f
        const val STOMP_FIRST = 3.0f
        const val WAVE_TWO_TIME = 16f
        const val STOMP_CRUSH_R = 5.2f
        const val FOOT_R = 6.0f
        const val WAVE_HIT_HALF = 1.3f
        const val WAVE_HIT_Y = 0.35f
        const val CHAIN_SAG = 2.6f
        const val REEL_TIME = 2.4f
        const val REEL_GRAB = 0.12f
        const val REEL_END = 0.7f
        const val HANG_DROP = 1.75f
        const val HOP_APEX = 3f
        const val LEAP_AT = 1.3f
        const val LEAP_TIME = 2.6f
        const val LEAP_DIST = 52f
        const val COLLAPSE_TIME = 4.2f
        const val HIT_FROM = 0.26f
        const val HIT_TO = 0.54f
        const val CARRIER = 0
        const val CARRIER_HP = 4
        const val SWARM_HP = 3
        const val ATTACK_GAP = 2.4f
        const val SWARM_FLIGHT = 1.9f
        const val CARRIED_SCALE = 0.42f
        const val CARRY_HEIGHT = 0.55f
        const val CARRY_BACK = 0.5f
        const val HARPOON_DROP_TIME = 0.6f
        const val HARPOON_TIP_FWD = 1.6f
        const val HARPOON_TIP_Y = 1.5f
        const val ACTIVATE_R = 3.6f
        const val STANDOFF_FAR = 70f
        const val STANDOFF_MID = 26f
        const val STANDOFF_NEAR = 15f
        private val ENEMY_SHARDS = intArrayOf(FightFx.SHARD_STONE, FightFx.SHARD_DARK, FightFx.SHARD_GOLD, FightFx.SHARD_EMBER)
    }
}
