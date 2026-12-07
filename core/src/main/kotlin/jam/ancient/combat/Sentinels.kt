package jam.ancient.combat

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.RandomXS128
import com.badlogic.gdx.math.Vector3
import jam.ancient.world.ColossusArena
import jam.ancient.world.FloatingPlatforms
import jam.ancient.world.Terrain
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

enum class SentinelState {
    PATROL,
    CHASE,
    TELEGRAPH,
    LUNGE,
    HITSTUN,
}

/**
 * A hovering ancient-machinery guardian construct composed of ~22 small orbiting stone & bronze
 * shards around a glowing dark-red eye core. Cracks apart when struck and explodes violently
 * into tumbling debris when destroyed.
 */
class Sentinel(
    val id: Int,
    val home: Vector3,
    val seed: Float,
    val platformTier: Int = -1, // >= 0: tracks that orbiting colossus platform!
) {
    val pos = Vector3(home)
    val vel = Vector3()
    var state = SentinelState.PATROL
    var hp = MAX_HP
    var alive = true
    var stateTimer = 0f
    var hitFlash = 0f
    var spinPhase = seed * MathUtils.PI2
    var attackCooldown = 0.8f + seed * 1.2f
    val lungeDir = Vector3()

    /** How many outer shell shards remain intact (visibly cracks apart when damaged!). */
    val intactPieces: Int
        get() = if (!alive) 0 else if (hp >= MAX_HP) FULL_PIECES else (FULL_PIECES * 0.62f).toInt()

    companion object {
        const val MAX_HP = 2
        const val FULL_PIECES = 20
        const val HIT_RADIUS = 1.35f
    }
}

/**
 * Spawns and updates Clockwork Sentinels along the infinite valley floor and hovering
 * near ascending floating platforms, recycling distant bands cleanly.
 */
class SentinelManager(private val debris: DebrisSystem) {
    val sentinels = mutableListOf<Sentinel>()
    private val spawnedBands = HashSet<Int>()
    private var colossusGuardiansSpawned = false
    private var nextId = 1
    private val toPlayer = Vector3()

    var kills = 0
        private set

    fun reset() {
        sentinels.clear()
        spawnedBands.clear()
        colossusGuardiansSpawned = false
        kills = 0
    }

    fun update(
        dt: Float,
        time: Float,
        playerPos: Vector3,
        playerRadius: Float,
        platforms: FloatingPlatforms,
        arena: ColossusArena,
        onPlayerHit: (knockDir: Vector3) -> Unit,
        onAggro: ((dist: Float) -> Unit)? = null,
        onTelegraph: ((dist: Float) -> Unit)? = null,
        onLunge: ((dist: Float) -> Unit)? = null,
    ) {
        if (!colossusGuardiansSpawned && arena.platforms.size >= 9) {
            colossusGuardiansSpawned = true
            // Spawn 2 Clockwork Sentinel guardians patrolling the Stage 2 & Stage 3 high stepping platforms!
            for (platIdx in intArrayOf(5, 8)) {
                val p = arena.platforms.getOrNull(platIdx) ?: continue
                sentinels += Sentinel(nextId++, Vector3(p.x, p.y + 3.0f, p.z), platIdx * 0.27f, platformTier = platIdx)
            }
        }
        val curBand = floor(playerPos.z / BAND_SPACING).toInt()
        for (b in (curBand - 1)..(curBand + 2)) {
            if (spawnedBands.add(b)) spawnBand(b)
        }
        // Update orbiting guardian home anchors so they travel infinitely WITH the marching Colossus' platforms!
        for (s in sentinels) {
            if (s.platformTier >= 0) {
                val p = arena.platforms.getOrNull(s.platformTier)
                if (p != null) s.home.set(p.x, p.y + 3.0f, p.z)
            }
        }
        // Prune far-away ground sentinels & band records so infinite travel stays constant memory.
        sentinels.removeAll { !it.alive || (it.platformTier == -1 && abs(it.home.z - playerPos.z) > BAND_SPACING * 3.5f) }
        spawnedBands.removeAll { abs(it - curBand) > 4 }

        for (s in sentinels) {
            if (!s.alive) continue
            s.hitFlash = max(0f, s.hitFlash - dt * 4.5f)
            s.attackCooldown = max(0f, s.attackCooldown - dt)

            val spinSpeed = when (s.state) {
                SentinelState.TELEGRAPH -> 9.5f
                SentinelState.LUNGE -> 12.0f
                SentinelState.HITSTUN -> 6.0f
                else -> 1.8f
            }
            s.spinPhase += dt * spinSpeed

            toPlayer.set(playerPos).sub(s.pos)
            val dist = toPlayer.len()

            when (s.state) {
                SentinelState.PATROL -> {
                    val tx = s.home.x + cos(time * 0.7f + s.seed * 6.28f) * 4.5f
                    val tz = s.home.z + sin(time * 0.55f + s.seed * 6.28f) * 4.5f
                    val ty = max(s.home.y, Terrain.height(tx, tz) + 2.4f) + sin(time * 1.8f + s.seed * 5f) * 0.55f
                    s.vel.x += (tx - s.pos.x) * 2.2f * dt
                    s.vel.y += (ty - s.pos.y) * 3.0f * dt
                    s.vel.z += (tz - s.pos.z) * 2.2f * dt
                    s.vel.scl(1f - (2.8f * dt).coerceAtMost(0.5f))
                    if (dist < AGGRO_RANGE) {
                        s.state = SentinelState.CHASE
                        onAggro?.invoke(dist)
                    }
                }

                SentinelState.CHASE -> {
                    if (dist > AGGRO_RANGE * 1.45f) {
                        s.state = SentinelState.PATROL
                    } else {
                        val inv = 1f / dist.coerceAtLeast(0.01f)
                        val desiredDist = 5.2f
                        val radial = if (dist > desiredDist) 1f else -0.4f
                        val strafeSign = if (s.id % 2 == 0) 1f else -1f
                        val desiredY = max(playerPos.y + 1.1f, Terrain.height(s.pos.x, s.pos.z) + 2.0f)
                        val ax = (toPlayer.x * inv * radial - toPlayer.z * inv * 0.65f * strafeSign) * 14f
                        val az = (toPlayer.z * inv * radial + toPlayer.x * inv * 0.65f * strafeSign) * 14f
                        val ay = (desiredY - s.pos.y) * 5.0f
                        s.vel.add(ax * dt, ay * dt, az * dt)
                        s.vel.scl(1f - (2.2f * dt).coerceAtMost(0.5f))

                        if (dist < 10.5f && s.attackCooldown <= 0f) {
                            s.state = SentinelState.TELEGRAPH
                            s.stateTimer = 0.62f
                            s.lungeDir.set(toPlayer).nor()
                            onTelegraph?.invoke(dist)
                        }
                    }
                }

                SentinelState.TELEGRAPH -> {
                    s.stateTimer -= dt
                    s.vel.scl(1f - (6.0f * dt).coerceAtMost(0.8f))
                    if (dist > 0.1f) s.lungeDir.set(toPlayer).nor()
                    if (s.stateTimer <= 0f) {
                        s.state = SentinelState.LUNGE
                        s.stateTimer = 0.34f
                        s.vel.set(s.lungeDir).scl(21f)
                        onLunge?.invoke(dist)
                    }
                }

                SentinelState.LUNGE -> {
                    s.stateTimer -= dt
                    if (dist < Sentinel.HIT_RADIUS + playerRadius + 0.35f) {
                        onPlayerHit(s.lungeDir)
                        s.vel.scl(-0.35f)
                        s.state = SentinelState.CHASE
                        s.attackCooldown = 2.0f
                    } else if (s.stateTimer <= 0f) {
                        s.state = SentinelState.CHASE
                        s.attackCooldown = 1.8f + s.seed * 0.9f
                    }
                }

                SentinelState.HITSTUN -> {
                    s.stateTimer -= dt
                    s.vel.scl(1f - (5.5f * dt).coerceAtMost(0.8f))
                    if (s.stateTimer <= 0f) {
                        s.state = SentinelState.CHASE
                        s.attackCooldown = 1.1f
                    }
                }
            }

            s.pos.mulAdd(s.vel, dt)
            val minY = Terrain.height(s.pos.x, s.pos.z) + 1.25f
            if (s.pos.y < minY) {
                s.pos.y = minY
                if (s.vel.y < 0f) s.vel.y = 0f
            }
        }
    }

    /** Applies a sword slash arc to all sentinels within reach; returns number of hits landed. */
    fun applyPlayerSlash(
        origin: Vector3,
        forward: Vector3,
        reach: Float,
        damage: Int,
        alreadyHit: HashSet<Int>,
        onSentinelHit: ((killed: Boolean) -> Unit)? = null,
    ): Int {
        var hits = 0
        for (s in sentinels) {
            if (!s.alive || s.id in alreadyHit) continue
            toPlayer.set(s.pos).sub(origin)
            val dist = toPlayer.len()
            if (dist > reach + Sentinel.HIT_RADIUS) continue
            if (dist > 0.4f) {
                val dot = (toPlayer.x * forward.x + toPlayer.z * forward.z) /
                    sqrt(toPlayer.x * toPlayer.x + toPlayer.z * toPlayer.z).coerceAtLeast(1e-4f)
                if (dot < 0.05f && dist > 1.8f) continue
            }

            alreadyHit.add(s.id)
            hits++
            s.hp -= damage
            s.hitFlash = 1f

            if (s.hp <= 0) {
                s.alive = false
                kills++
                debris.burst(s.pos, count = 28, baseSpeed = 13.5f, emberRatio = 0.34f, scaleMul = 1.1f)
                onSentinelHit?.invoke(true)
            } else {
                val dir = toPlayer.nor()
                s.vel.set(dir.x * 14f, 4.5f, dir.z * 14f)
                s.state = SentinelState.HITSTUN
                s.stateTimer = 0.42f
                debris.burst(s.pos, count = 9, baseSpeed = 9.5f, emberRatio = 0.25f, scaleMul = 0.85f)
                onSentinelHit?.invoke(false)
            }
        }
        return hits
    }

    /** Finds best Z-target candidate within [maxDist] in front of or near the player. */
    fun findLockTarget(origin: Vector3, camDir: Vector3, maxDist: Float = 28f): Sentinel? {
        var best: Sentinel? = null
        var bestScore = Float.MAX_VALUE
        for (s in sentinels) {
            if (!s.alive) continue
            toPlayer.set(s.pos).sub(origin)
            val dist = toPlayer.len()
            if (dist > maxDist) continue
            val align = toPlayer.dot(camDir) / dist.coerceAtLeast(0.01f)
            if (align < -0.15f && dist > 9f) continue
            val score = dist * (1.35f - 0.55f * align)
            if (score < bestScore) {
                bestScore = score
                best = s
            }
        }
        return best
    }

    private fun spawnBand(band: Int) {
        val rnd = RandomXS128((band * 918723L) xor 0x31a5f2L)
        val zCenter = band * BAND_SPACING + 28f
        val valleyX = Terrain.valleyCenterX(zCenter)

        // 2–3 sentinels patrolling the valley floor (including right near the player's approach!)
        val groundCount = if (band == 0) 3 else 2
        for (i in 0 until groundCount) {
            val sx = valleyX + (rnd.nextFloat() - 0.5f) * 32f
            val sz = zCenter + (rnd.nextFloat() - 0.5f) * 28f
            val sy = Terrain.height(sx, sz) + 2.5f
            sentinels += Sentinel(nextId++, Vector3(sx, sy, sz), rnd.nextFloat())
        }
    }

    companion object {
        const val BAND_SPACING = 68f
        const val AGGRO_RANGE = 24f
    }
}
