package jam.ancient.player

import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import jam.ancient.render.Atmosphere
import jam.ancient.world.Terrain
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real-time Verlet cloth simulation for the adventurer's tattered cloak.
 * Top row is pinned around the shoulders/collar; lower rows billow in the valley storm wind,
 * trail behind motion, collide against the torso, and stay above the desert floor.
 */
class CloakPhysics {
    val pos = Array(COUNT) { Vector3() }
    private val prev = Array(COUNT) { Vector3() }
    val normals = Array(COUNT) { Vector3(0f, 0f, -1f) }

    private val pinLocal = Array(COLS) { c ->
        val u = c.toFloat() / (COLS - 1) - 0.5f // -0.5..0.5
        val angle = u * 2.2f // wraps gently around shoulders
        Vector3(sin(angle) * 0.25f, 0.36f - u * u * 0.08f, -cos(angle) * 0.15f - 0.02f)
    }

    private val restHoriz = FloatArray(ROWS) { r ->
        val t = r.toFloat() / (ROWS - 1)
        (0.46f + 0.52f * t) / (COLS - 1)
    }
    private val restVert = CLOAK_LENGTH / (ROWS - 1)

    private var initialized = false
    private val sphere0 = Vector3()
    private val sphere1 = Vector3()
    private val tmpPin = Vector3()
    private val tmpPrevPin = Vector3()
    private val e1 = Vector3()
    private val e2 = Vector3()
    private val faceN = Vector3()

    fun reset(bodyTransform: Matrix4) {
        val back = Vector3(0f, 0f, -1f).rot(bodyTransform).nor()
        val down = Vector3(0f, -1f, 0f).rot(bodyTransform).nor()
        for (r in 0 until ROWS) {
            val t = r.toFloat() / (ROWS - 1)
            for (c in 0 until COLS) {
                val idx = r * COLS + c
                val u = c.toFloat() / (COLS - 1) - 0.5f
                tmpPin.set(pinLocal[c])
                tmpPin.x *= (1f + t * 0.9f)
                tmpPin.mul(bodyTransform)
                pos[idx].set(tmpPin)
                    .mulAdd(down, r * restVert)
                    .mulAdd(back, t * 0.22f)
                prev[idx].set(pos[idx])
            }
        }
        initialized = true
        computeNormals()
    }

    fun update(dt: Float, bodyTransform: Matrix4, time: Float) {
        if (!initialized) {
            reset(bodyTransform)
            return
        }

        // Guard against teleports (e.g. pressing R or T) by resetting if collar jumped far.
        tmpPin.set(pinLocal[COLS / 2]).mul(bodyTransform)
        if (tmpPin.dst2(pos[COLS / 2]) > 9f) {
            reset(bodyTransform)
            return
        }

        val stepDt = dt.coerceAtMost(0.025f)
        val dt2 = stepDt * stepDt

        // Pin top collar row to the player's animated shoulders.
        for (c in 0 until COLS) {
            tmpPrevPin.set(pos[c])
            pos[c].set(pinLocal[c]).mul(bodyTransform)
            prev[c].set(pos[c])
        }

        val windBase = 7.5f + 4.0f * sin(time * 1.45f) + 2.2f * cos(time * 3.1f)

        // Verlet integration with gravity + gusting storm wind + hem flutter.
        for (r in 1 until ROWS) {
            val vFrac = r.toFloat() / (ROWS - 1)
            for (c in 0 until COLS) {
                val i = r * COLS + c
                val p = pos[i]
                val old = prev[i]
                val vx = (p.x - old.x) * DAMPING
                val vy = (p.y - old.y) * DAMPING
                val vz = (p.z - old.z) * DAMPING
                old.set(p)

                val flutter = sin(time * 6.2f + r * 0.85f + c * 1.3f) * (1.8f + 3.2f * vFrac)
                val gust = windBase * (0.45f + 0.75f * vFrac)
                val ax = Atmosphere.windDir.x * gust + flutter * 0.6f
                val ay = -16.5f + Atmosphere.windDir.y * gust + cos(time * 4.7f + c * 1.1f) * 1.4f * vFrac
                val az = Atmosphere.windDir.z * gust + flutter * 0.8f

                p.x += vx + ax * dt2
                p.y += vy + ay * dt2
                p.z += vz + az * dt2
            }
        }

        // Body collision spheres (torso + pelvis) in world space.
        sphere0.set(0f, 0.08f, 0.06f).mul(bodyTransform)
        sphere1.set(0f, -0.32f, 0.05f).mul(bodyTransform)

        // Relax structural + diagonal distance constraints and body/ground collisions.
        for (iter in 0 until ITERATIONS) {
            for (r in 0 until ROWS) {
                val horizDist = restHoriz[r]
                for (c in 0 until COLS) {
                    val i = r * COLS + c
                    if (c + 1 < COLS) satisfy(i, i + 1, horizDist, r == 0, r == 0)
                    if (r + 1 < ROWS) {
                        val downIdx = (r + 1) * COLS + c
                        satisfy(i, downIdx, restVert, r == 0, false)
                        val diagDist = sqrt(horizDist * horizDist + restVert * restVert)
                        if (c + 1 < COLS) satisfy(i, downIdx + 1, diagDist, r == 0, false)
                        if (c - 1 >= 0) satisfy(i, downIdx - 1, diagDist, r == 0, false)
                    }
                }
            }

            // Keep cloak outside torso spheres and above terrain surface.
            for (r in 1 until ROWS) {
                for (c in 0 until COLS) {
                    val p = pos[r * COLS + c]
                    pushOutSphere(p, sphere0, 0.27f)
                    pushOutSphere(p, sphere1, 0.25f)
                    val floor = Terrain.height(p.x, p.z) + 0.06f
                    if (p.y < floor) p.y = floor
                }
            }
        }

        computeNormals()
    }

    private fun satisfy(aIdx: Int, bIdx: Int, rest: Float, pinA: Boolean, pinB: Boolean) {
        if (pinA && pinB) return
        val a = pos[aIdx]
        val b = pos[bIdx]
        val dx = b.x - a.x
        val dy = b.y - a.y
        val dz = b.z - a.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        if (dist < 1e-5f) return
        val diff = (dist - rest) / dist
        when {
            pinA -> {
                b.x -= dx * diff
                b.y -= dy * diff
                b.z -= dz * diff
            }
            pinB -> {
                a.x += dx * diff
                a.y += dy * diff
                a.z += dz * diff
            }
            else -> {
                val half = diff * 0.5f
                a.x += dx * half; a.y += dy * half; a.z += dz * half
                b.x -= dx * half; b.y -= dy * half; b.z -= dz * half
            }
        }
    }

    private fun pushOutSphere(p: Vector3, center: Vector3, radius: Float) {
        val dx = p.x - center.x
        val dy = p.y - center.y
        val dz = p.z - center.z
        val d2 = dx * dx + dy * dy + dz * dz
        if (d2 < radius * radius && d2 > 1e-7f) {
            val d = sqrt(d2)
            val push = (radius - d) / d
            p.x += dx * push
            p.y += dy * push
            p.z += dz * push
        }
    }

    private fun computeNormals() {
        for (n in normals) n.setZero()
        for (r in 0 until ROWS - 1) {
            for (c in 0 until COLS - 1) {
                val i00 = r * COLS + c
                val i10 = i00 + 1
                val i01 = i00 + COLS
                val i11 = i01 + 1

                e1.set(pos[i01]).sub(pos[i00])
                e2.set(pos[i10]).sub(pos[i00])
                faceN.set(e1).crs(e2)
                normals[i00].add(faceN)
                normals[i10].add(faceN)
                normals[i01].add(faceN)

                e1.set(pos[i01]).sub(pos[i10])
                e2.set(pos[i11]).sub(pos[i10])
                faceN.set(e1).crs(e2)
                normals[i10].add(faceN)
                normals[i11].add(faceN)
                normals[i01].add(faceN)
            }
        }
        for (n in normals) {
            if (n.len2() > 1e-6f) n.nor() else n.set(0f, 1f, 0f)
        }
    }

    companion object {
        const val COLS = 7
        const val ROWS = 10
        const val COUNT = COLS * ROWS
        const val CLOAK_LENGTH = 1.28f
        private const val DAMPING = 0.965f
        private const val ITERATIONS = 4
    }
}
