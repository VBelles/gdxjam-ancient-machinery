package jam.ancient.world

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One levitating ancient stone-and-bronze platform orbiting the colossus as part of its
 * own ancient energy field. Tracks the colossus' world translation smoothly while remaining
 * level and decoupled from limb swing, providing a reliable vertical platforming path up to the head.
 */
class FloatingPlatform(
    val tier: Int,
    val baseAngle: Float,
    val orbitRadius: Float,
    val heightOffset: Float,
    val radius: Float,
    val thickness: Float,
    val phase: Float,
    val bobAmp: Float,
    val spinSpeed: Float,
) {
    var x = 0f
        private set
    var y = 0f
        private set
    var z = 0f
        private set
    var prevX = 0f
        private set
    var prevY = 0f
        private set
    var prevZ = 0f
        private set
    var yaw = baseAngle
        private set
    private var initialized = false

    fun update(
        time: Float,
        colossusPos: Vector3,
        colossusHeading: Float,
        orbitAngleOffset: Float,
        stepAge: Float,
        stepStrength: Float,
    ) {
        if (initialized) {
            prevX = x; prevY = y; prevZ = z
        }
        val ang = colossusHeading + baseAngle + orbitAngleOffset
        yaw = ang

        // Slow, stately gravitational swell when the colossus plants a foot: platforms breathe outward
        // and slightly downward/upward in unison with the giant's living stone field.
        var stepRad = 0f
        var stepLift = 0f
        if (stepAge < 3.4f && stepStrength > 0.001f) {
            val waveFront = stepAge * 16.5f
            val wd = heightOffset - waveFront
            val swell = kotlin.math.exp(-wd * wd * 0.0045f) * kotlin.math.exp(-stepAge * 0.55f) * stepStrength
            stepRad = swell * 0.72f
            stepLift = -swell * 0.28f
        }

        val r = orbitRadius + stepRad
        x = colossusPos.x + sin(ang) * r
        z = colossusPos.z + cos(ang) * r
        // Keep even the lowest entry tier cleanly above local ground dunes.
        val minAboveGround = Terrain.height(x, z) + 1.9f
        val targetY = colossusPos.y + heightOffset + sin(time * 0.72f + phase) * bobAmp + stepLift
        y = if (targetY < minAboveGround) minAboveGround else targetY
        if (!initialized) {
            prevX = x; prevY = y; prevZ = z
            initialized = true
        }
    }
}

/**
 * Orbital ring/helix of levitating ancient monolith slabs woven into the ~64m colossus'
 * mystical energy field, rising from ground-jump height (~2.4m) up to shoulder/head height (~57.5m).
 */
class FloatingPlatforms {
    val active = mutableListOf<FloatingPlatform>()

    init {
        buildOrbitRing()
    }

    private fun buildOrbitRing() {
        active.clear()
        val steps = 20
        for (i in 0 until steps) {
            val t = i.toFloat() / (steps - 1) // 0 at ankle -> 1 at shoulder/head launch deck
            // Contour-hugging spiral woven cleanly inside the 64m giant's mystical aura:
            // clear of striding legs (~22.8m), arcing outside the huge forearms/shoulders (~26.8m),
            // then tucking closely beside the crown battlements (~21.2m) for the final leap!
            val baseAngle = 0.20f + i * 0.36f
            val armBulge = sin(t * MathUtils.PI)
            val topTuck = MathUtils.clamp((t - 0.78f) / 0.22f, 0f, 1f)
            val orbitR = 22.8f + armBulge * 4.2f - topTuck * topTuck * 2.2f + sin(i * 1.15f) * 0.65f
            val height = 2.4f + i * 2.90f // reaches ~57.5m (right beside the 64m giant's shoulders & horned head!)
            val isKeyDeck = i == 0 || i == steps / 2 || i == steps - 1
            val platRadius = when {
                i == 0 -> 3.9f
                i == steps - 1 -> 4.6f
                isKeyDeck -> 3.95f
                else -> 3.25f
            }
            val spin = (if (i % 2 == 0) 0.32f else -0.32f) * (0.85f + (i % 3) * 0.14f)
            active += FloatingPlatform(
                tier = i,
                baseAngle = baseAngle,
                orbitRadius = orbitR,
                heightOffset = height,
                radius = platRadius,
                thickness = if (isKeyDeck) 1.30f else 1.05f,
                phase = i * 0.62f,
                bobAmp = 0.22f,
                spinSpeed = spin,
            )
        }
    }

    fun update(
        time: Float,
        colossusPos: Vector3,
        colossusHeading: Float,
        stepAge: Float = 99f,
        stepStrength: Float = 0f,
    ) {
        // Slow majestic orbit around the 64m titan (~0.048 rad/s -> ~1.0 m/s tangential, steady to platform!)
        val orbitOffset = time * 0.048f
        for (p in active) {
            p.update(time, colossusPos, colossusHeading, orbitOffset, stepAge, stepStrength)
        }
    }

    /**
     * Resolves a player sphere at [pos] with [radius] against all orbiting platforms.
     * Writes the exact 3D movement delta of the supported platform into [outCarry] so the player
     * rides seamlessly along with the colossus and orbiting slabs.
     */
    fun resolveSphere(pos: Vector3, radius: Float, outNormal: Vector3, outCarry: Vector3): Boolean {
        var hitAny = false
        outNormal.setZero()
        outCarry.setZero()
        var bestUpY = -2f

        for (p in active) {
            val dx = pos.x - p.x
            val dz = pos.z - p.z
            val maxHoriz = p.radius + radius
            if (dx * dx + dz * dz > maxHoriz * maxHoriz) continue

            val halfT = p.thickness * 0.5f
            val dy = pos.y - p.y
            if (abs(dy) > halfT + radius) continue

            val horizDist = sqrt(dx * dx + dz * dz)
            val clampedH = horizDist.coerceAtMost(p.radius)
            val qx = if (horizDist > 1e-5f) dx * (clampedH / horizDist) else 0f
            val qz = if (horizDist > 1e-5f) dz * (clampedH / horizDist) else 0f
            val qy = MathUtils.clamp(dy, -halfT, halfT)

            val rx = dx - qx
            val ry = dy - qy
            val rz = dz - qz
            val d2 = rx * rx + ry * ry + rz * rz
            if (d2 >= radius * radius) continue

            val pen: Float
            val nx: Float
            val ny: Float
            val nz: Float
            if (d2 > 1e-7f) {
                val d = sqrt(d2)
                pen = radius - d
                nx = rx / d; ny = ry / d; nz = rz / d
            } else {
                val topDist = halfT - dy
                val botDist = halfT + dy
                val sideDist = p.radius - horizDist
                when {
                    topDist <= botDist && topDist <= sideDist -> {
                        pen = topDist + radius; nx = 0f; ny = 1f; nz = 0f
                    }
                    botDist <= sideDist -> {
                        pen = botDist + radius; nx = 0f; ny = -1f; nz = 0f
                    }
                    else -> {
                        pen = sideDist + radius
                        if (horizDist > 1e-5f) {
                            nx = dx / horizDist; ny = 0f; nz = dz / horizDist
                        } else {
                            nx = 1f; ny = 0f; nz = 0f
                        }
                    }
                }
            }

            pos.x += nx * pen
            pos.y += ny * pen
            pos.z += nz * pen
            hitAny = true
            if (ny > bestUpY) {
                bestUpY = ny
                outNormal.set(nx, ny, nz).nor()
                if (ny > 0.55f) {
                    outCarry.set(p.x - p.prevX, p.y - p.prevY, p.z - p.prevZ)
                }
            }
        }
        return hitAny
    }

    /** Forgiving step-up probe for jumping right onto the lip of an orbiting platform. */
    fun findStepUpTop(worldPos: Vector3, maxStepUp: Float, outTopPos: Vector3): Boolean {
        for (p in active) {
            val dx = worldPos.x - p.x
            val dz = worldPos.z - p.z
            val r = p.radius + 0.6f
            if (dx * dx + dz * dz > r * r) continue
            val topY = p.y + p.thickness * 0.5f
            val diff = topY - worldPos.y
            if (diff in -0.25f..maxStepUp) {
                val hDist = sqrt(dx * dx + dz * dz)
                val targetR = hDist.coerceAtMost(p.radius * 0.88f)
                val sx = if (hDist > 1e-4f) p.x + dx * (targetR / hDist) else p.x
                val sz = if (hDist > 1e-4f) p.z + dz * (targetR / hDist) else p.z
                outTopPos.set(sx, topY, sz)
                return true
            }
        }
        return false
    }
}
