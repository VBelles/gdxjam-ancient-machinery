package jam.colossusawake.game

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.cos

interface LockTarget {
    val pos: Vector3
    val alive: Boolean
}

/**
 * Third-person controller for the Rogue: capsule physics against the solid temple pieces,
 * a contained jump (see [Units]), Zelda-style lock-on (movement relative to the target,
 * strafing orbits it) and evasive hops (back / side) while locked.
 */
class PlayerController(
    private val rogue: RogueCharacter,
    private val world: CollisionWorld,
) {
    val body = Body(Units.PLAYER_RADIUS, Units.PLAYER_HEIGHT)
    val motion = RogueCharacter.Motion()

    var target: LockTarget? = null
        private set
    val lockedOn: Boolean get() = target != null

    var hitsLanded = 0
        private set
    var hitsTaken = 0
        private set
    var justHitEnemy = false
        private set
    var justGotHurt = false
        private set
    var justArrived = false
        private set
    var pinned = false
        private set
    val isFlying: Boolean get() = flightT >= 0f
    val facingYaw: Float get() = rogue.root.rotY
    var scriptYaw: Float? = null

    private val hVel = Vector3()
    private val fwd = Vector3()
    private val right = Vector3()
    private val inp = Vector3()
    private val tmp = Vector3()
    private val tmp2 = Vector3()
    private val bladeBase = Vector3()
    private val bladeTip = Vector3()

    // Dodge
    private var dodgeTime = -1f
    private val dodgeDir = Vector3()
    private var dodgeCooldown = 0f
    val isDodging: Boolean get() = dodgeTime >= 0f

    // Jump buffer & hurt
    private var jumpBuffer = 0f
    private var hurtTime = 0f
    private var hurtDur = 0.3f
    private var invulnTime = 0f
    private val knockVel = Vector3()

    private var lastHitSwing = -1

    private var flightT = -1f
    private var flightDur = 1f
    private var flightRise = false
    private var flightVy0 = 0f
    private val flightFrom = Vector3()
    private val flightTo = Vector3()
    private val pinPoint = Vector3()
    private var hanging = false

    /** Facing direction on XZ. */
    private fun facing(out: Vector3): Vector3 = out.set(sin(rogue.root.rotY), 0f, cos(rogue.root.rotY))

    fun requestJump() {
        jumpBuffer = 0.14f
    }

    /**
     * Queues a swing. It fires as soon as possible (also mid-air), but never during a dodge or
     * hurt stagger: the press is held for the whole dodge (plus [ATTACK_BUFFER] seconds otherwise)
     * and runs when the dodge ends.
     */
    fun tryAttack() {
        attackBuffer = ATTACK_BUFFER
    }

    private var attackBuffer = 0f

    /** Teleports the player; [settle] re-drapes the cape, off for scripted step-by-step moves. */
    fun place(x: Float, y: Float, z: Float, yaw: Float, settle: Boolean = true) {
        flightT = -1f
        pinned = false
        hanging = false
        scriptYaw = null
        body.pos.set(x, y, z)
        body.vy = 0f
        body.grounded = true
        body.groundY = y
        hVel.setZero()
        knockVel.setZero()
        dodgeTime = -1f
        rogue.root.position.set(body.pos)
        rogue.root.rotY = yaw
        if (settle) rogue.settleCloth()
    }

    /** Ballistic flight to [to] in [duration] s; [rise] holds the forward motion back early so the arc first climbs. */
    fun launchToward(to: Vector3, duration: Float, rise: Boolean = false) {
        flightRise = rise
        flightFrom.set(body.pos)
        flightTo.set(to)
        flightDur = duration
        flightVy0 = ((to.y - body.pos.y) + 0.5f * Units.GRAVITY * duration * duration) / duration
        flightT = 0f
        pinned = false
        hanging = false
        body.grounded = false
        dodgeTime = -1f
        rogue.cancelAttack()
    }

    fun pinTo(p: Vector3) {
        pinPoint.set(p)
    }

    /** Hangs from something moving (the harpoon chain): the owner drives [pinTo] every frame, the body stays airborne. */
    fun hang(at: Vector3) {
        flightT = -1f
        pinned = true
        hanging = true
        pinPoint.set(at)
        body.grounded = false
        dodgeTime = -1f
        rogue.cancelAttack()
    }

    /** Takes a hit unless invulnerable: shoved [power] m/s along [dir] and popped up at [lift] m/s. */
    fun receiveHit(dir: Vector3, power: Float = 7.5f, lift: Float = 0f): Boolean {
        if (invulnTime > 0f || isFlying || pinned) return false
        hurt(dir, power, lift)
        return true
    }

    /** Thrown back by a hazard (a sunbeam) every time it is touched, unlike [receiveHit] which grants invulnerability. */
    fun repel(dir: Vector3, power: Float, lift: Float): Boolean {
        if (hurtTime > 0f || isFlying || pinned) return false
        hurt(dir, power, lift)
        invulnTime = 0f
        return true
    }

    /** Sword bounced off something solid: a short shove back and the swing is cut, no damage. */

    fun recoil(dir: Vector3, power: Float) {
        if (isFlying || pinned) return
        knockVel.set(dir.x, 0f, dir.z).nor().scl(power)
        hurtTime = 0.16f
        hurtDur = 0.16f
        rogue.cancelAttack()
    }

    private fun updateScripted(dt: Float, t: Float) {
        body.justLanded = false
        body.justLeftGround = false
        body.landSpeed = 0f
        hVel.set(0f, 0f, 0f)
        if (isFlying) {
            body.justLeftGround = flightT == 0f
            flightT += dt
            val u = (flightT / flightDur).coerceIn(0f, 1f)
            val tt = u * flightDur
            val h = if (flightRise) u * u * (1.5f - 0.5f * u) else u
            val dh = if (flightRise) u * (3f - 1.5f * u) else 1f
            body.pos.set(
                MathUtils.lerp(flightFrom.x, flightTo.x, h),
                flightFrom.y + flightVy0 * tt - 0.5f * Units.GRAVITY * tt * tt,
                MathUtils.lerp(flightFrom.z, flightTo.z, h),
            )
            body.vy = flightVy0 - Units.GRAVITY * tt
            body.grounded = false
            body.groundY = 0f
            hVel.set((flightTo.x - flightFrom.x) / flightDur, 0f, (flightTo.z - flightFrom.z) / flightDur).scl(dh)
            if (u >= 1f) {
                flightT = -1f
                pinned = true
                pinPoint.set(flightTo)
                justArrived = true
                body.grounded = true
                body.vy = 0f
                body.justLanded = true
                body.landSpeed = 6f
            }
        } else {
            body.pos.set(pinPoint)
            body.vy = if (hanging) HANG_VY else 0f
            body.grounded = !hanging
            body.groundY = if (hanging) 0f else pinPoint.y
        }
        if (pinned && attackBuffer > 0f && hurtTime <= 0f) {
            if (rogue.triggerAttack()) attackBuffer = 0f
        }
        val yaw = scriptYaw ?: if (isFlying) atan2(hVel.x, hVel.z) else null
        if (yaw != null) {
            var diff = yaw - rogue.root.rotY
            while (diff > PI) diff -= MathUtils.PI2
            while (diff < -PI) diff += MathUtils.PI2
            rogue.root.rotY += diff * (1f - exp(-12f * dt))
        }
        rogue.root.position.set(body.pos)
        driveRogue(dt, t, false)
    }

    /** Held Shift: a modest run boost, ignored while locked on or swinging. */
    var sprinting = false
    private var sprintBlend = 0f

    fun update(
        dt: Float,
        t: Float,
        camDirXZ: Vector3,
        keyW: Boolean,
        keyA: Boolean,
        keyS: Boolean,
        keyD: Boolean,
        lockRequested: Boolean,
        enemy: PracticeEnemy?,
        enemyHit: Boolean,
        enemyHitDir: Vector3,
        lockTarget: LockTarget? = enemy,
        lockRange: Float = 18f,
    ) {
        justHitEnemy = false
        justGotHurt = false
        justArrived = false
        jumpBuffer = (jumpBuffer - dt).coerceAtLeast(0f)
        if (!isDodging) attackBuffer = (attackBuffer - dt).coerceAtLeast(0f)
        dodgeCooldown = (dodgeCooldown - dt).coerceAtLeast(0f)
        hurtTime = (hurtTime - dt).coerceAtLeast(0f)
        invulnTime = (invulnTime - dt).coerceAtLeast(0f)

        // --- Lock-on target acquisition ---
        if (!lockRequested || lockTarget == null || !lockTarget.alive) {
            target = null
        } else if (target !== lockTarget) {
            val d = hypot(lockTarget.pos.x - body.pos.x, lockTarget.pos.z - body.pos.z)
            if (target != null || d < lockRange) target = lockTarget
        }
        if (isFlying || pinned) {
            updateScripted(dt, t)
            return
        }
        val tgt = target

        // --- Movement basis (relative to the target when locked) ---
        if (tgt != null) {
            fwd.set(tgt.pos.x - body.pos.x, 0f, tgt.pos.z - body.pos.z)
            if (fwd.len2() < 1e-4f) fwd.set(0f, 0f, 1f)
            fwd.nor()
        } else {
            fwd.set(camDirXZ.x, 0f, camDirXZ.z)
            if (fwd.len2() < 1e-4f) fwd.set(0f, 0f, -1f)
            fwd.nor()
        }
        right.set(fwd).crs(Vector3.Y).nor()

        inp.set(0f, 0f, 0f)
        if (keyW) inp.add(fwd)
        if (keyS) inp.sub(fwd)
        if (keyD) inp.add(right)
        if (keyA) inp.sub(right)
        val hasInput = inp.len2() > 0.01f
        if (hasInput) inp.nor()

        val attacking = rogue.isAttacking
        val cycle = rogue.attackCycle

        // --- Jump / dodge ---
        if (jumpBuffer > 0f && body.grounded && !isDodging && hurtTime <= 0f) {
            val sideOrBack = keyA || keyD || keyS
            if (tgt != null && (sideOrBack || !keyW)) {
                startDodge(tgt, keyA, keyD, keyS)
            } else {
                body.jump(Units.JUMP_V0)
                jumpBuffer = 0f
            }
        }

        // --- Horizontal velocity ---
        val attackScale = if (attacking) 0.4f else 1f
        sprintBlend = MathUtils.clamp(sprintBlend + (if (sprinting && tgt == null && !attacking && body.grounded) dt else -dt) * 4f, 0f, 1f)
        val speed = if (tgt != null) 3.8f else 4.7f * (1f + (SPRINT_BOOST - 1f) * sprintBlend)
        if (isDodging) {
            dodgeTime += dt
            val airPart = if (body.grounded && dodgeTime > 0.1f) 0.35f else 1f
            hVel.set(dodgeDir).scl(DODGE_SPEED * airPart)
            if (dodgeTime >= DODGE_DURATION) {
                dodgeTime = -1f
                dodgeCooldown = 0.12f
            }
        } else if (hurtTime > 0f) {
            hVel.set(knockVel).scl(hurtTime / hurtDur)
        } else {
            tmp.set(inp).scl(if (hasInput) speed * attackScale else 0f)
            val k = 1f - exp(-(if (body.grounded) 12f else 4f) * dt)
            hVel.lerp(tmp, k)
        }

        // Buffered attack: starts once the dodge / stagger is over (also allowed while airborne).
        if (attackBuffer > 0f && !isDodging && hurtTime <= 0f) {
            if (rogue.triggerAttack()) attackBuffer = 0f
        }

        // Attack lunge toward the facing direction
        val attackingNow = rogue.isAttacking
        val cycleNow = rogue.attackCycle
        if (attackingNow && cycleNow in 0.22f..0.54f && !isDodging) {
            facing(tmp2)
            hVel.set(tmp2).scl(if (body.grounded) 4.5f else 3.5f)
        }

        // Don't walk through the enemy
        val orbitR0 = if (tgt != null) hypot(body.pos.x - tgt.pos.x, body.pos.z - tgt.pos.z) else -1f
        body.step(world, dt, hVel)
        if (enemy != null && enemy.alive) separateFromEnemy(enemy)

        // Pure strafing around the locked target orbits at constant radius instead of spiralling outwards.
        if (tgt != null && orbitR0 > 0.5f && !isDodging && hurtTime <= 0f && (keyA xor keyD) && !keyW && !keyS && body.grounded) {
            val r1 = hypot(body.pos.x - tgt.pos.x, body.pos.z - tgt.pos.z)
            if (r1 > 1e-3f) {
                body.pos.x = tgt.pos.x + (body.pos.x - tgt.pos.x) / r1 * orbitR0
                body.pos.z = tgt.pos.z + (body.pos.z - tgt.pos.z) / r1 * orbitR0
            }
        }
        // --- Facing ---
        val targetYaw: Float? = when {
            tgt != null -> atan2(fwd.x, fwd.z)
            hasInput && hurtTime <= 0f -> atan2(inp.x, inp.z)
            else -> null
        }
        if (targetYaw != null) {
            var diff = targetYaw - rogue.root.rotY
            while (diff > PI) diff -= MathUtils.PI2
            while (diff < -PI) diff += MathUtils.PI2
            rogue.root.rotY += diff * (1f - exp(-(if (tgt != null) 16f else 12f) * dt))
        }
        rogue.root.position.set(body.pos)

        // --- Enemy lunge hit on the player ---
        if (enemyHit && invulnTime <= 0f) {
            hurt(enemyHitDir, 7.5f, 0f)
        }

        driveRogue(dt, t, tgt != null)

        // --- Sword hit detection (real blade segment against the target) ---
        if (enemy != null && enemy.alive && rogue.attackCycle in 0.26f..0.54f && lastHitSwing != rogue.swingId) {
            rogue.getBladeSegment(bladeBase, bladeTip)
            if (enemy.testBladeHit(bladeBase, bladeTip)) {
                lastHitSwing = rogue.swingId
                tmp.set(enemy.pos.x - body.pos.x, 0f, enemy.pos.z - body.pos.z)
                enemy.applyHit(tmp)
                hitsLanded++
                justHitEnemy = true
            }
        }
    }

    private fun driveRogue(dt: Float, t: Float, locked: Boolean) {
        val m = motion
        m.moveVel.set(hVel)
        val hSpeed = hypot(hVel.x, hVel.z)
        m.moving = body.grounded && hSpeed > 0.5f && !isDodging
        m.airborne = !body.grounded && !isDodging
        m.vy = body.vy
        m.jumpV0 = Units.JUMP_V0
        m.airT = if (isDodging) MathUtils.clamp(dodgeTime / (DODGE_DURATION - 0.06f), 0f, 1f)
        else MathUtils.clamp(0.5f * (1f - body.vy / Units.JUMP_V0), 0f, 1f)
        m.lockedOn = locked
        m.dodging = isDodging
        m.groundY = body.groundY
        m.justTookOff = body.justLeftGround
        m.justLanded = body.justLanded
        m.landImpact = body.landSpeed
        facing(tmp2)
        m.runSpeedFactor = if (hSpeed > 0.1f) {
            val along = (hVel.x * tmp2.x + hVel.z * tmp2.z) / hSpeed
            MathUtils.clamp(hSpeed / 4.7f, 0.5f, 1.4f) * (if (along < -0.3f) -1f else 1f)
        } else 1f

        rogue.update(dt, t, m)
    }

    private fun startDodge(tgt: LockTarget, a: Boolean, d: Boolean, s: Boolean) {
        // Direction relative to the target: sideways (strafe hop) or straight back.
        dodgeDir.set(0f, 0f, 0f)
        if (a) dodgeDir.sub(right)
        if (d) dodgeDir.add(right)
        if (s) dodgeDir.sub(fwd)
        if (dodgeDir.len2() < 1e-4f) dodgeDir.set(fwd).scl(-1f)
        dodgeDir.nor()

        // Character-local pose direction: +X is the character's left (= screen left), +Z forward.
        motion.dodgeLocal.set(-dodgeDir.dot(right), 0f, dodgeDir.dot(fwd))

        rogue.cancelAttack()
        body.jump(sqrt(2f * Units.GRAVITY * DODGE_HOP))
        dodgeTime = 0f
        jumpBuffer = 0f
        invulnTime = DODGE_IFRAMES
    }

    private fun hurt(dir: Vector3, power: Float, lift: Float) {
        knockVel.set(dir.x, 0f, dir.z).nor().scl(power)
        hurtDur = if (lift > 0f) 0.5f else 0.3f
        hurtTime = hurtDur
        invulnTime = 1.0f
        if (lift > 0f) body.jump(lift)
        hitsTaken++
        justGotHurt = true
        rogue.cancelAttack()
        dodgeTime = -1f
    }

    val isVulnerable: Boolean get() = invulnTime <= 0f

    private fun separateFromEnemy(enemy: PracticeEnemy) {
        if (abs(enemy.pos.y - body.pos.y) > 1.8f) return
        val dx = body.pos.x - enemy.pos.x
        val dz = body.pos.z - enemy.pos.z
        val d = hypot(dx, dz)
        val minD = Units.PLAYER_RADIUS + PracticeEnemy.RADIUS
        if (d < minD) {
            if (d < 1e-4f) {
                body.pos.x += minD
            } else {
                body.pos.x = enemy.pos.x + dx / d * minD
                body.pos.z = enemy.pos.z + dz / d * minD
            }
        }
    }

    companion object {
        const val ATTACK_BUFFER = 0.22f
        const val HANG_VY = 3f
        const val DODGE_HOP = 0.2f
        const val DODGE_SPEED = 8.5f
        const val SPRINT_BOOST = 1.32f
        const val DODGE_DURATION = 0.36f
        const val DODGE_IFRAMES = 0.30f
    }
}
