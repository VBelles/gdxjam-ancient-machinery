package jam.colossusawake.game

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import jam.colossusawake.world.Terrain
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Shared scale of the temple pieces so heights read consistently for the player:
 *  - 1 BLOCK (0.5u) is the unit of vertical measure (wall courses are ~0.48u, stair risers 0.2u).
 *  - Walking up a ledge up to STEP_UP (0.3u) is automatic (stairs, low slabs).
 *  - A jump peaks at JUMP_HEIGHT (0.68u): enough to mount ONE block (0.5u), never two (1.0u).
 */
object Units {
    const val BLOCK = 0.5f
    const val STEP_UP = 0.3f
    const val JUMP_HEIGHT = 1.3f
    const val GRAVITY = 22f
    const val PLAYER_RADIUS = 0.3f
    const val PLAYER_HEIGHT = 1.8f

    /** Initial vertical speed that yields exactly [JUMP_HEIGHT] under [GRAVITY]. */
    val JUMP_V0: Float = sqrt(2f * GRAVITY * JUMP_HEIGHT)
}

/** Yaw-oriented solid box (footprint OBB in XZ + vertical range) built from an upright carved stone piece. */
class SolidBox {
    var cx = 0f
    var cz = 0f
    var ax = 1f // local X axis in XZ
    var az = 0f
    var bx = 0f // local Z axis in XZ
    var bz = 1f
    var hx = 0f
    var hz = 0f
    var minY = 0f
    var maxY = 0f
}

/** Static collision world rebuilt every frame from the visible carved stone nodes. */
class CollisionWorld {
    /** When true the open ground follows [Terrain.height] instead of the flat y = 0 plane. */
    var useTerrain = false
    val boxes = ArrayList<SolidBox>(256)
    private val pool = ArrayList<SolidBox>(256)
    private val tmp = Vector3()

    fun rebuild(nodes: List<StoneNode>) {
        boxes.clear()
        var used = 0
        for (i in 0 until nodes.size) {
            val n = nodes[i]
            if (!n.collidable) continue
            val m = n.worldMatrix.values
            val sx = hypot3(m[com.badlogic.gdx.math.Matrix4.M00], m[com.badlogic.gdx.math.Matrix4.M10], m[com.badlogic.gdx.math.Matrix4.M20])
            val sy = hypot3(m[com.badlogic.gdx.math.Matrix4.M01], m[com.badlogic.gdx.math.Matrix4.M11], m[com.badlogic.gdx.math.Matrix4.M21])
            val sz = hypot3(m[com.badlogic.gdx.math.Matrix4.M02], m[com.badlogic.gdx.math.Matrix4.M12], m[com.badlogic.gdx.math.Matrix4.M22])
            if (sx < 1e-4f || sy < 1e-4f || sz < 1e-4f) continue
            // Skip pieces that are not (nearly) upright, e.g. rotating gear rings.
            if (m[com.badlogic.gdx.math.Matrix4.M11] / sy < 0.97f) continue

            val bb = n.geo.boundingBox
            tmp.set(
                (bb.min.x + bb.max.x) * 0.5f,
                (bb.min.y + bb.max.y) * 0.5f,
                (bb.min.z + bb.max.z) * 0.5f,
            ).mul(n.worldMatrix)

            val box = if (used < pool.size) pool[used] else SolidBox().also { pool.add(it) }
            used++

            var axx = m[com.badlogic.gdx.math.Matrix4.M00]
            var axz = m[com.badlogic.gdx.math.Matrix4.M20]
            val al = hypot(axx, axz)
            if (al < 1e-5f) continue
            axx /= al; axz /= al
            var bxx = m[com.badlogic.gdx.math.Matrix4.M02]
            var bxz = m[com.badlogic.gdx.math.Matrix4.M22]
            val bl = hypot(bxx, bxz)
            if (bl < 1e-5f) continue
            bxx /= bl; bxz /= bl

            box.cx = tmp.x; box.cz = tmp.z
            box.ax = axx; box.az = axz
            box.bx = bxx; box.bz = bxz
            box.hx = (bb.max.x - bb.min.x) * 0.5f * sx
            box.hz = (bb.max.z - bb.min.z) * 0.5f * sz
            val hy = (bb.max.y - bb.min.y) * 0.5f * sy
            box.minY = tmp.y - hy
            box.maxY = tmp.y + hy
            boxes.add(box)
        }
    }

    private fun hypot3(a: Float, b: Float, c: Float) = sqrt(a * a + b * b + c * c)

    private fun overlaps(box: SolidBox, x: Float, z: Float, r: Float): Boolean {
        val dx = x - box.cx
        val dz = z - box.cz
        val lx = dx * box.ax + dz * box.az
        val lz = dx * box.bx + dz * box.bz
        val ex = lx - MathUtils.clamp(lx, -box.hx, box.hx)
        val ez = lz - MathUtils.clamp(lz, -box.hz, box.hz)
        return ex * ex + ez * ez < r * r
    }

    /** Highest solid top under the footprint that is not more than [tol] above [feetY] (0 = terrain). */
    fun groundHeight(x: Float, z: Float, r: Float, feetY: Float, tol: Float): Float {
        var best = if (useTerrain) Terrain.height(x, z) else 0f
        for (i in 0 until boxes.size) {
            val b = boxes[i]
            if (b.maxY > feetY + tol || b.maxY <= best) continue
            if (overlaps(b, x, z, r)) best = b.maxY
        }
        return best
    }

    /** Lowest ceiling underside within [rise] above [headY], or Float.MAX_VALUE. */
    fun ceilingY(x: Float, z: Float, r: Float, headY: Float, rise: Float): Float {
        var best = Float.MAX_VALUE
        for (i in 0 until boxes.size) {
            val b = boxes[i]
            if (b.minY < headY - 0.01f || b.minY > headY + rise + 0.01f || b.minY >= best) continue
            if (overlaps(b, x, z, r)) best = b.minY
        }
        return best
    }

    /** Pushes a vertical capsule's circle out of every box acting as a wall at its current height. */
    fun pushOut(pos: Vector3, r: Float, height: Float, stepTol: Float) {
        for (i in 0 until boxes.size) {
            val b = boxes[i]
            if (b.maxY <= pos.y + stepTol) continue // low enough to step onto / stand on
            if (b.minY >= pos.y + height - 0.05f) continue // entirely above the head
            val dx = pos.x - b.cx
            val dz = pos.z - b.cz
            val lx = dx * b.ax + dz * b.az
            val lz = dx * b.bx + dz * b.bz
            val qx = MathUtils.clamp(lx, -b.hx, b.hx)
            val qz = MathUtils.clamp(lz, -b.hz, b.hz)
            val ex = lx - qx
            val ez = lz - qz
            val d2 = ex * ex + ez * ez
            if (d2 >= r * r) continue

            val px: Float
            val pz: Float
            if (d2 > 1e-8f) {
                val d = sqrt(d2)
                val pen = r - d
                px = ex / d * pen
                pz = ez / d * pen
            } else {
                val penX = b.hx - abs(lx)
                val penZ = b.hz - abs(lz)
                if (penX < penZ) {
                    px = (if (lx >= 0f) 1f else -1f) * (penX + r)
                    pz = 0f
                } else {
                    px = 0f
                    pz = (if (lz >= 0f) 1f else -1f) * (penZ + r)
                }
            }
            pos.x += b.ax * px + b.bx * pz
            pos.z += b.az * px + b.bz * pz
        }
    }
}

/** Vertical capsule body: gravity, ledge stepping, jumping, ceilings and wall sliding. */
class Body(val radius: Float, val height: Float) {
    val pos = Vector3()
    var vy = 0f
    var grounded = true
    var groundY = 0f
    var justLanded = false
    var justLeftGround = false
    var landSpeed = 0f

    fun jump(v0: Float) {
        vy = v0
        grounded = false
        justLeftGround = true
    }

    fun step(world: CollisionWorld, dt: Float, hVel: Vector3) {
        justLanded = false
        justLeftGround = false

        val travel = hypot(hVel.x, hVel.z) * dt
        val n = max(1, ceil(travel / 0.12f).toInt())
        val sx = hVel.x * dt / n
        val sz = hVel.z * dt / n
        val wallTol = if (grounded) Units.STEP_UP else 0.02f
        for (i in 0 until n) {
            pos.x += sx
            pos.z += sz
            world.pushOut(pos, radius, height, wallTol)
        }

        val footR = radius * 0.8f
        val tol = if (grounded) Units.STEP_UP else 0.02f + max(0f, -vy * dt)
        val gy = world.groundHeight(pos.x, pos.z, footR, pos.y, tol)
        groundY = gy

        if (grounded && vy <= 0f) {
            if (pos.y - gy <= Units.STEP_UP + 0.001f) {
                pos.y = gy
                vy = 0f
                return
            }
            grounded = false // walked off a ledge
        }

        vy -= Units.GRAVITY * dt
        var ny = pos.y + vy * dt
        if (vy > 0f) {
            val ceil = world.ceilingY(pos.x, pos.z, footR, pos.y + height, vy * dt)
            if (ny + height > ceil) {
                ny = ceil - height
                vy = 0f
            }
        }
        if (vy <= 0f && ny <= gy) {
            landSpeed = -vy
            ny = gy
            vy = 0f
            grounded = true
            justLanded = true
        }
        pos.y = ny
    }
}
