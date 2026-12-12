package jam.colossusawake.game

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Scene-graph handles of the hovering training sentinel (see [Structures.buildSentinelRig]). */
class SentinelRig(
    val root: SceneNode,
    val bodyGrp: SceneNode,
    val crystal: SceneNode,
    val ring: SceneNode,
    val fragments: Array<StoneNode>,
    val glowMat: StandardMaterial,
    val light: LightNode,
    val shell: StandardNode,
    val shellMat: StandardMaterial,
)

/**
 * Training enemy: keeps its distance, telegraphs and lunges at the player so attacks, lock-on
 * and dodges can be exercised. Dies after [maxHp] hits and respawns.
 *
 * A [warded] sentinel shrugs off blows behind a crystal ward and only opens it to charge: striking it
 * mid-charge (or mid-lunge) breaks the attack and leaves it stunned and open to a combo.
 */
class PracticeEnemy(
    private val rig: SentinelRig,
    private val spawn: Vector3,
    private val particles: SoftParticles,
    val maxHp: Int = 6,
    private val respawns: Boolean = true,
    private val fierce: Boolean = false,
) : LockTarget {
    enum class State { WANDER, TELEGRAPH, LUNGE, RECOVER, STUNNED, DEAD }
    enum class HitResult { NONE, BLOCKED, INTERRUPTED, DAMAGED, KILLED }

    val root = rig.root
    val body = Body(RADIUS, 2.2f)
    override val pos: Vector3 get() = body.pos
    var hp = maxHp
        private set
    var state = State.WANDER
        private set
    override val alive: Boolean get() = state != State.DEAD
    var hitsTaken = 0
        private set
    // The carried relic sits flush against the back, with its tip above the shoulder.
    fun alignRelic(relic: SceneNode) {
        root.updateWorldMatrix(null)
        rig.bodyGrp.updateWorldMatrix(root.worldMatrix)
        relic.position.set(0.08f, 1.38f, -0.36f).mul(rig.bodyGrp.worldMatrix)
        rig.bodyGrp.getWorldQuaternion(relic.quaternion).mul(backMount)
        relic.useQuaternion = true
    }

    private val backMount = Quaternion().setFromAxisRad(Vector3.Z, -0.56f).mul(Quaternion().setFromAxisRad(Vector3.X, -MathUtils.PI * 0.5f))

    val bob: Float get() = rig.bodyGrp.position.y

    private val warded = fierce
    val vulnerable: Boolean
        get() = !warded || state == State.TELEGRAPH || state == State.LUNGE || state == State.STUNNED || winded

    /** Just after a lunge the sentinel is winded: the ward stays open for [WINDED_TIME] seconds. */
    val winded: Boolean get() = warded && state == State.RECOVER && afterLunge && stateTime < WINDED_TIME
    private var afterLunge = false

    /** Cleared by the owner to hold the next charge back (only one sentinel attacks at a time). */
    var mayAttack = true
    var justStartedCharge = false
        private set

    private val engageRange = if (fierce) 15f else 9f
    private val keepDistance = if (fierce) 5.5f else 3.4f
    private val telegraphTime = if (fierce) 1.05f else 0.75f
    private val lungeSpeed = if (fierce) 19f else 10f
    private val lungeTime = if (fierce) 0.55f else 0.45f

    /** Distance the lunge covers (its speed eases off by 15 % on average). */
    val lungeReach: Float get() = lungeSpeed * lungeTime * 0.85f
    val lungeDir = Vector3(0f, 0f, 1f)
    val charge: Float get() = when (state) {
        State.TELEGRAPH -> (stateTime / telegraphTime).coerceIn(0f, 1f)
        State.LUNGE -> 1f
        else -> 0f
    }
    val lungeU: Float get() = if (state == State.LUNGE) (stateTime / lungeTime).coerceIn(0f, 1f) else 0f
    val hVelocity: Vector3 get() = hVel

    private var stateTime = 0f
    private var attackCooldown = 2.5f
    private var yaw = 0f
    private var hitFlash = 0f
    private var wardFlash = 0f
    private var wardK = 1f
    private var deathTime = 0f
    private val knock = Vector3()
    private var lungeHitDone = false
    private val hVel = Vector3()
    private val tmp = Vector3()
    private val tmpB = Vector3()

    private val baseColor = Colors.hexToLinear(0xff4816)
    private val stunColor = Colors.hexToLinear(0x7a2a12)

    init {
        respawn()
    }

    fun spawnAt(p: Vector3, firstAttackIn: Float) {
        spawn.set(p)
        respawn()
        attackCooldown = firstAttackIn
    }

    private fun respawn() {
        body.pos.set(spawn)
        body.vy = 0f
        body.grounded = true
        hp = maxHp
        state = State.WANDER
        stateTime = 0f
        attackCooldown = 2.5f
        root.visible = true
        rig.bodyGrp.scale.set(1f, 1f, 1f)
        knock.set(0f, 0f, 0f)
        afterLunge = false
        wardK = 1f
        wardFlash = 0f
    }

    /** Cuts the wait before the next charge, e.g. when the player stands baiting it behind a sunbeam. */
    fun provoke() {
        if (state == State.WANDER) attackCooldown = min(attackCooldown, PROVOKED_WAIT)
    }

    fun kill() {
        state = State.DEAD
        deathTime = 0f
    }

    /** Heights the player's blade must be within to connect. */
    fun testBladeHit(base: Vector3, tip: Vector3): Boolean {
        if (!alive) return false
        val reach = RADIUS + (if (warded && !vulnerable) 0.45f else 0.15f)
        for (i in 0..8) {
            val f = i / 8f
            tmp.set(base).lerp(tip, f)
            if (tmp.y < pos.y - 0.1f || tmp.y > pos.y + 2.3f) continue
            if (hypot(tmp.x - pos.x, tmp.z - pos.z) <= reach) return true
        }
        return false
    }

    fun applyHit(fromDirXZ: Vector3, power: Float = 6.5f): HitResult {
        if (!alive) return HitResult.NONE
        tmp.set(fromDirXZ.x, 0f, fromDirXZ.z).nor()
        if (!vulnerable) {
            knock.set(tmp).scl(2.2f)
            wardFlash = 1f
            return HitResult.BLOCKED
        }
        val interrupted = state == State.TELEGRAPH || state == State.LUNGE || winded
        hp--
        hitsTaken++
        hitFlash = 0.22f
        knock.set(tmp).scl(if (interrupted) power * 1.6f else power)
        if (hp <= 0) {
            state = State.DEAD
            deathTime = 0f
            return HitResult.KILLED
        }
        if (warded) {
            if (interrupted) {
                state = State.STUNNED
                stateTime = 0f
                return HitResult.INTERRUPTED
            }
            return HitResult.DAMAGED
        }
        if (state == State.TELEGRAPH) {
            state = State.RECOVER
            stateTime = 0f
        }
        return HitResult.DAMAGED
    }

    /** Returns true when the enemy lunge connects this frame. */
    fun update(
        dt: Float,
        t: Float,
        world: CollisionWorld,
        playerPos: Vector3,
        playerRadius: Float,
        playerVulnerable: Boolean,
        outHitDir: Vector3,
    ): Boolean {
        var hitPlayer = false
        justStartedCharge = false
        stateTime += dt

        tmp.set(playerPos.x - pos.x, 0f, playerPos.z - pos.z)
        val dist = tmp.len()
        val toPlayer = if (dist > 1e-4f) tmpB.set(tmp).scl(1f / dist) else tmpB.set(0f, 0f, 1f)

        hVel.set(0f, 0f, 0f)

        when (state) {
            State.WANDER -> {
                faceToward(toPlayer, dt, 5f)
                // Keep a comfortable fighting distance while drifting sideways.
                val want = keepDistance
                val radial = MathUtils.clamp((dist - want) * 1.2f, -1.6f, 1.6f)
                hVel.set(toPlayer).scl(radial)
                hVel.x += -toPlayer.z * sin(t * 0.7f) * 1.3f
                hVel.z += toPlayer.x * sin(t * 0.7f) * 1.3f
                attackCooldown -= dt
                if (attackCooldown <= 0f && dist < engageRange && mayAttack) {
                    state = State.TELEGRAPH
                    stateTime = 0f
                    justStartedCharge = true
                    lungeDir.set(toPlayer)
                    Audio.playAt("sentinel_telegraph", dist, 30f, 0.8f)
                }
            }
            State.TELEGRAPH -> {
                // Tracks the player for most of the charge, then commits to a line the player can step out of.
                if (stateTime < telegraphTime * AIM_PART) {
                    faceToward(toPlayer, dt, 9f)
                    lungeDir.set(sin(yaw), 0f, cos(yaw))
                }
                if (stateTime >= telegraphTime) {
                    Audio.playAt("sentinel_lunge", dist, 30f, 0.85f, jitter = 0.07f)
                    state = State.LUNGE
                    stateTime = 0f
                    lungeHitDone = false
                }
            }
            State.LUNGE -> {
                hVel.set(lungeDir).scl(lungeSpeed * (1f - stateTime / lungeTime * 0.3f))
                if (!lungeHitDone && playerVulnerable && dist < RADIUS + playerRadius + 0.35f) {
                    lungeHitDone = true
                    hitPlayer = true
                    outHitDir.set(lungeDir)
                }
                if (stateTime >= lungeTime) {
                    state = State.RECOVER
                    stateTime = 0f
                    afterLunge = true
                }
            }
            State.RECOVER -> {
                if (!winded) faceToward(toPlayer, dt, 3f)
                if (stateTime >= (if (afterLunge && warded) WINDED_TIME + 0.4f else 0.9f)) {
                    afterLunge = false
                    state = State.WANDER
                    stateTime = 0f
                    attackCooldown = if (fierce) 1.6f + MathUtils.random(1.4f) else 2.2f + MathUtils.random(1.8f)
                }
            }
            State.STUNNED -> {
                if (stateTime >= STUN_TIME) {
                    state = State.RECOVER
                    stateTime = 0f
                    afterLunge = false
                }
            }
            State.DEAD -> {
                deathTime += dt
                if (respawns && deathTime >= 3.0f) respawn()
            }
        }

        if (alive) {
            hVel.add(knock)
            knock.scl(exp(-7f * dt))
            body.step(world, dt, hVel)
        }

        // --- visuals ---
        root.position.set(pos)
        root.rotY = yaw
        rig.bodyGrp.position.z = 0f
        hitFlash = max(0f, hitFlash - dt)
        wardFlash = max(0f, wardFlash - dt * 3.5f)

        val glow = rig.glowMat
        val flash = hitFlash / 0.22f
        val c = charge
        val tele = if (state == State.TELEGRAPH) (0.5f + 0.5f * sin(stateTime * (14f + 26f * c))) else 0f
        val stunned = state == State.STUNNED
        val pant = if (winded) 0.5f + 0.5f * sin(stateTime * 9f) else 0f
        when {
            state == State.DEAD -> {
                glow.emissiveIntensity = 0.15f
                val k = min(1f, deathTime / 0.7f)
                rig.bodyGrp.scale.set(1f, 1f - k * 0.55f, 1f)
                rig.bodyGrp.position.y = 0.15f - k * 0.12f
                rig.light.intensity = 0f
            }
            stunned -> {
                val sputter = if (sin(t * 37f) > 0.3f) 1f else 0.25f
                glow.emissiveIntensity = 0.5f + 0.9f * sputter + flash * 5f
                glow.emissiveLinear.set(stunColor).lerp(baseColor, sputter * 0.5f + flash * 0.5f)
                rig.light.intensity = 0.5f * sputter + flash * 3f
                rig.bodyGrp.position.y = 0.05f + 0.03f * sin(t * 9f)
                rig.bodyGrp.rotZ = sin(t * 11f) * 0.22f + sin(t * 55f) * 0.10f * flash
                rig.bodyGrp.rotX = -0.32f
            }
            winded -> {
                // Spent: the crystal throbs dim and the body sags, ward still open.
                glow.emissiveIntensity = 0.8f + 1.4f * pant + flash * 5f
                glow.emissiveLinear.set(baseColor).lerp(stunColor, 0.4f * (1f - flash))
                rig.light.intensity = 0.6f + 0.8f * pant + flash * 3f
                rig.bodyGrp.position.y = 0.06f + 0.04f * pant
                rig.bodyGrp.rotX = 0.22f * (1f - stateTime / WINDED_TIME) + sin(t * 55f) * 0.08f * flash
                rig.bodyGrp.rotZ = sin(t * 55f) * 0.10f * flash
            }
            else -> {
                val lift = if (state == State.TELEGRAPH) 0.25f * c else 0f
                rig.bodyGrp.position.y = 0.15f + 0.07f * sin(t * 2.2f) + lift
                val intensity = 2.0f + 0.4f * sin(t * 3f) + flash * 5f + tele * (2f + 6f * c) + (if (state == State.LUNGE) 6f else 0f)
                glow.emissiveIntensity = intensity
                rig.light.intensity = 1.6f + flash * 3f + tele * 2.5f + c * 3f
                // The charge heats the glow to white-gold so the lunge is readable.
                val w = when (state) {
                    State.TELEGRAPH -> max(c * 0.7f, tele * c)
                    State.LUNGE -> 1f
                    else -> flash
                }
                glow.emissiveLinear.set(
                    MathUtils.lerp(baseColor.x, 1f, w),
                    MathUtils.lerp(baseColor.y, 0.95f, w),
                    MathUtils.lerp(baseColor.z, 0.55f, w),
                )
                // Wind back around the chest, then pitch forward as the lunge releases.
                // Keep the shake local to the model so the aim and collision body stay steady.
                val tension = if (state == State.TELEGRAPH) c * c else 0f
                val shiver = sin(stateTime * 52f) * tension
                rig.bodyGrp.rotZ = sin(t * 55f) * 0.10f * flash + 0.105f * shiver
                val pitch = when (state) {
                    State.TELEGRAPH -> -0.31f * c + 0.055f * tension * sin(stateTime * 68f)
                    State.LUNGE -> 0.47f
                    else -> 0f
                }
                rig.bodyGrp.rotX = pitch - 0.18f * min(1f, knock.len() / 6f)
                rig.bodyGrp.position.z = -0.85f * sin(pitch)
                rig.bodyGrp.position.y += 0.045f * shiver
            }
        }
        val ringSpin = when (state) {
            State.TELEGRAPH -> 4f + 14f * c
            State.STUNNED -> 0.4f
            else -> 1.4f
        }
        rig.ring.rotZ += dt * ringSpin * 0.45f
        val ringK = if (state == State.TELEGRAPH) 1f - 0.35f * c else 1f
        rig.ring.scale.set(ringK, ringK, ringK)
        rig.crystal.rotY = t * (if (state == State.TELEGRAPH) 1.8f + 10f * c else 1.8f)
        updateWard(dt, t)
        if (alive && root.visible) shedEmbers(dt, t)
        return hitPlayer
    }

    /** Crumbling embers peel off the hovering keel and fade before reaching the sand. */
    private fun shedEmbers(dt: Float, t: Float) {
        for ((i, shard) in rig.fragments.withIndex()) {
            val u = (t * 1.15f + i.toFloat() / rig.fragments.size) % 1f
            val a = i * 2.4f + t * 1.8f
            val r = 0.12f + u * 0.32f
            shard.position.set(cos(a) * r, 0.66f - 0.65f * u, sin(a) * r)
            shard.rotY = a * 2f
            val size = max(0.001f, 0.085f * sin(u * MathUtils.PI))
            shard.scale.set(size, size * 1.4f, size)
        }
        if (dt <= 0f || !MathUtils.randomBoolean(dt * (19f + charge * 12f))) return
        val angle = t * 5f + MathUtils.random(MathUtils.PI2)
        val x = cos(angle)
        val z = sin(angle)
        val radius = MathUtils.random(0.05f, 0.28f)
        val y = pos.y + bob + MathUtils.random(0.34f, 0.63f)
        particles.emit(SoftParticles.SPARK, pos.x + x * radius, y, pos.z + z * radius,
            x * 0.32f - z * 0.46f, -0.52f, z * 0.32f + x * 0.46f,
            0.52f, 0.11f, 0.005f, 0xff6420, 0.95f, -0.6f, 0.3f, 1.6f)
        particles.emit(SoftParticles.SMOKE, pos.x + x * radius, y, pos.z + z * radius,
            x * 0.38f, -0.45f, z * 0.38f, 0.65f, 0.17f, 0.36f, 0x362133, 0.44f)
    }

    /** The ward is a faint crystal shell that flares when struck and blows open while the sentinel charges. */
    private fun updateWard(dt: Float, t: Float) {
        val shell = rig.shell
        if (!warded) {
            shell.visible = false
            return
        }
        val closed = alive && !vulnerable
        wardK += ((if (closed) 1f else 0f) - wardK) * (1f - exp(-(if (closed) 5f else 14f) * dt))
        shell.visible = wardK > 0.02f
        val open = 1f - wardK
        val pulse = 1f + 0.03f * sin(t * 4f)
        val sx = (1.25f + open * 0.9f + wardFlash * 0.12f) * pulse
        shell.scale.set(sx, sx * 1.12f, sx)
        shell.rotY = t * 0.5f
        shell.rotX = 0.3f
        val m = rig.shellMat
        m.opacity = (0.15f * wardK + wardFlash * 0.45f).coerceIn(0f, 0.9f)
        m.emissiveIntensity = 0.9f + wardFlash * 4f
    }

    private fun faceToward(dir: Vector3, dt: Float, speed: Float) {
        val target = atan2(dir.x, dir.z)
        var diff = target - yaw
        while (diff > PI) diff -= MathUtils.PI2
        while (diff < -PI) diff += MathUtils.PI2
        yaw += diff * (1f - exp(-speed * dt))
    }

    companion object {
        const val RADIUS = 0.7f
        const val STUN_TIME = 1.7f
        const val WINDED_TIME = 1.3f
        private const val PROVOKED_WAIT = 0.35f
        private const val AIM_PART = 0.7f
    }
}
