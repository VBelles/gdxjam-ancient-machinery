package jam.ancient.world

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One levitating ancient astrolabe platform held aloft by a spinning bronze gear ring.
 * Vertically aligned in ascending spirals independent of the colossus' walking motion,
 * letting the player climb smoothly up to shoulder/head height (~46m) and leap onto the giant.
 */
class FloatingPlatform(
    val baseX: Float,
    val baseY: Float,
    val baseZ: Float,
    val radius: Float,
    val thickness: Float,
    val yaw: Float,
    val phase: Float,
    val bobAmp: Float,
    val spinSpeed: Float,
    val tier: Int,
) {
    var currentY = baseY
        private set
    var prevY = baseY
        private set

    fun update(time: Float) {
        prevY = currentY
        currentY = baseY + sin(time * 0.95f + phase) * bobAmp
    }
}

/**
 * Deterministic infinite generator of ascending floating ancient-machinery platform spires
 * lining both sides of the valley so the player always has a steady vertical climb path
 * nearby as the colossus strides into infinity.
 */
class FloatingPlatforms {
    private val clusters = HashMap<Int, List<FloatingPlatform>>()
    val active = mutableListOf<FloatingPlatform>()
    private var lastBand = Int.MIN_VALUE

    fun update(time: Float, focusZ: Float) {
        val band = floor(focusZ / BAND_SPACING).toInt()
        if (band != lastBand) {
            lastBand = band
            active.clear()
            for (b in (band - 3)..(band + 3)) {
                active.addAll(getBand(b))
            }
            // Free old bands left far behind in the infinite valley.
            val it = clusters.keys.iterator()
            while (it.hasNext()) {
                if (abs(it.next() - band) > 5) it.remove()
            }
        }
        for (p in active) p.update(time)
    }

    fun getBand(bandIndex: Int): List<FloatingPlatform> =
        clusters.getOrPut(bandIndex) { generateBand(bandIndex) }

    /**
     * Resolves a player sphere at [pos] with [radius] against all active floating platforms.
     * When landing on top, writes the platform's vertical hover delta into [outCarryY] so
     * the player rides the gently bobbing slab with zero jitter.
     */
    fun resolveSphere(pos: Vector3, radius: Float, outNormal: Vector3, outCarryY: FloatArray): Boolean {
        var hitAny = false
        outNormal.setZero()
        outCarryY[0] = 0f
        var bestUpY = -2f

        for (p in active) {
            val dx = pos.x - p.baseX
            val dz = pos.z - p.baseZ
            val maxHoriz = p.radius + radius
            if (dx * dx + dz * dz > maxHoriz * maxHoriz) continue

            val halfT = p.thickness * 0.5f
            val dy = pos.y - p.currentY
            if (abs(dy) > halfT + radius) continue

            // Clamp to vertical cylinder (radius = p.radius, y in [-halfT, +halfT])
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
                if (ny > 0.55f) outCarryY[0] = p.currentY - p.prevY
            }
        }
        return hitAny
    }

    /** Forgiving step-up probe for jumping right onto the lip of a floating platform. */
    fun findStepUpTop(worldPos: Vector3, maxStepUp: Float, outTopPos: Vector3): Boolean {
        for (p in active) {
            val dx = worldPos.x - p.baseX
            val dz = worldPos.z - p.baseZ
            val r = p.radius + 0.55f
            if (dx * dx + dz * dz > r * r) continue
            val topY = p.currentY + p.thickness * 0.5f
            val diff = topY - worldPos.y
            if (diff in -0.25f..maxStepUp) {
                // Pull slightly inward onto the platform surface
                val hDist = sqrt(dx * dx + dz * dz)
                val targetR = hDist.coerceAtMost(p.radius * 0.88f)
                val sx = if (hDist > 1e-4f) p.baseX + dx * (targetR / hDist) else p.baseX
                val sz = if (hDist > 1e-4f) p.baseZ + dz * (targetR / hDist) else p.baseZ
                outTopPos.set(sx, topY, sz)
                return true
            }
        }
        return false
    }

    private fun generateBand(bandIndex: Int): List<FloatingPlatform> {
        val list = mutableListOf<FloatingPlatform>()
        // Place one ascending spire on alternating sides of the valley every 64m along Z.
        val side = if ((bandIndex and 1) == 0) 1f else -1f
        val zCenter = bandIndex * BAND_SPACING + 22f
        val valleyX = Terrain.valleyCenterX(zCenter)
        // Spiral sits right alongside the colossus' flank (~24m from center) so upper tiers reach right near its shoulders!
        val spiralCenterX = valleyX + side * 23.5f
        val spiralCenterZ = zCenter
        val groundBase = Terrain.height(spiralCenterX, spiralCenterZ)

        val steps = 14
        val spiralRadius = 7.5f
        val startAngle = if (side > 0f) MathUtils.PI * 0.85f else MathUtils.PI * 0.15f
        val angleDir = -side // spiral winds toward the colossus at the top!

        for (i in 0 until steps) {
            val ang = startAngle + angleDir * i * 0.62f
            val r = if (i == steps - 1) spiralRadius * 0.45f else spiralRadius
            val px = spiralCenterX + cos(ang) * r
            val pz = spiralCenterZ + sin(ang) * r
            // Step height ~2.85m (well inside player's ~3.9m jump height), reaching ~42m at the top launch deck!
            val py = groundBase + 2.4f + i * 2.85f
            val isLaunchDeck = i == steps - 1 || i == steps / 2
            val platRadius = if (isLaunchDeck) 4.4f else 2.95f
            val phase = bandIndex * 2.3f + i * 0.65f
            val spin = (if (i % 2 == 0) 0.45f else -0.45f) * (0.8f + (i % 3) * 0.15f)
            list += FloatingPlatform(
                baseX = px,
                baseY = py,
                baseZ = pz,
                radius = platRadius,
                thickness = if (isLaunchDeck) 1.15f else 0.90f,
                yaw = ang,
                phase = phase,
                bobAmp = 0.22f,
                spinSpeed = spin,
                tier = i,
            )
        }
        return list
    }

    companion object {
        const val BAND_SPACING = 68f
    }
}
