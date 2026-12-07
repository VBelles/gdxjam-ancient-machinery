package jam.ancient.colossus

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import kotlin.math.floor
import kotlin.math.sqrt

object Material {
    const val EMPTY = 0
    const val STONE = 1
    const val BRONZE = 2
    const val CORE = 3
    const val EYE = 4
    const val EMBER = 5
}

class SurfaceHit {
    var bone = -1
    var material = Material.EMPTY
    var distance = Float.MAX_VALUE
    var inside = false
    val localPoint = Vector3()
    val localNormal = Vector3()
    val worldPoint = Vector3()
    val worldNormal = Vector3()
}

/** A grid of blocks in the space of one bone. Cell (0,0,0) has its min corner at [origin]. */
class VoxelPart(val bone: Int, val origin: Vector3, val cell: Float, val sx: Int, val sy: Int, val sz: Int) {
    val cells = ByteArray(sx * sy * sz)
    val maxCorner = Vector3(origin.x + sx * cell, origin.y + sy * cell, origin.z + sz * cell)

    operator fun get(x: Int, y: Int, z: Int): Int =
        if (x !in 0 until sx || y !in 0 until sy || z !in 0 until sz) Material.EMPTY
        else cells[x + sx * (y + sy * z)].toInt()

    operator fun set(x: Int, y: Int, z: Int, material: Int) {
        cells[x + sx * (y + sy * z)] = material.toByte()
    }

    fun isSurface(x: Int, y: Int, z: Int): Boolean =
        this[x, y, z] != Material.EMPTY && (
            this[x - 1, y, z] == Material.EMPTY || this[x + 1, y, z] == Material.EMPTY ||
                this[x, y - 1, z] == Material.EMPTY || this[x, y + 1, z] == Material.EMPTY ||
                this[x, y, z - 1] == Material.EMPTY || this[x, y, z + 1] == Material.EMPTY
            )

    fun center(x: Int, y: Int, z: Int, out: Vector3): Vector3 =
        out.set(origin.x + (x + 0.5f) * cell, origin.y + (y + 0.5f) * cell, origin.z + (z + 0.5f) * cell)

    /**
     * Finds the closest point on any solid surface voxel to [localPos] within [maxDist].
     * If [localPos] lies inside a solid voxel, pushes it out to the nearest exposed surface face
     * and sets [out.inside] = true with a negative [out.distance] (penetration depth).
     */
    fun closestSurface(localPos: Vector3, maxDist: Float, out: SurfaceHit): Boolean {
        if (localPos.x < origin.x - maxDist || localPos.x > maxCorner.x + maxDist ||
            localPos.y < origin.y - maxDist || localPos.y > maxCorner.y + maxDist ||
            localPos.z < origin.z - maxDist || localPos.z > maxCorner.z + maxDist
        ) return false

        val minX = floor((localPos.x - maxDist - origin.x) / cell).toInt().coerceIn(0, sx - 1)
        val maxX = floor((localPos.x + maxDist - origin.x) / cell).toInt().coerceIn(0, sx - 1)
        val minY = floor((localPos.y - maxDist - origin.y) / cell).toInt().coerceIn(0, sy - 1)
        val maxY = floor((localPos.y + maxDist - origin.y) / cell).toInt().coerceIn(0, sy - 1)
        val minZ = floor((localPos.z - maxDist - origin.z) / cell).toInt().coerceIn(0, sz - 1)
        val maxZ = floor((localPos.z + maxDist - origin.z) / cell).toInt().coerceIn(0, sz - 1)

        // Check if localPos is directly inside a solid cell.
        val pcx = floor((localPos.x - origin.x) / cell).toInt()
        val pcy = floor((localPos.y - origin.y) / cell).toInt()
        val pcz = floor((localPos.z - origin.z) / cell).toInt()
        val insideSolid = this[pcx, pcy, pcz] != Material.EMPTY

        var bestDist2 = maxDist * maxDist
        var found = false
        var bestPx = 0f
        var bestPy = 0f
        var bestPz = 0f
        var bestNx = 0f
        var bestNy = 1f
        var bestNz = 0f
        var bestMat = Material.EMPTY

        if (insideSolid) {
            // Find the nearest exposed face of any surface voxel within search window to push cleanly outside.
            val searchMinX = (pcx - 6).coerceIn(0, sx - 1)
            val searchMaxX = (pcx + 6).coerceIn(0, sx - 1)
            val searchMinY = (pcy - 6).coerceIn(0, sy - 1)
            val searchMaxY = (pcy + 6).coerceIn(0, sy - 1)
            val searchMinZ = (pcz - 6).coerceIn(0, sz - 1)
            val searchMaxZ = (pcz + 6).coerceIn(0, sz - 1)
            var bestPush2 = Float.MAX_VALUE

            for (z in searchMinZ..searchMaxZ) for (y in searchMinY..searchMaxY) for (x in searchMinX..searchMaxX) {
                val mat = this[x, y, z]
                if (mat == Material.EMPTY) continue
                val bx0 = origin.x + x * cell
                val bx1 = bx0 + cell
                val by0 = origin.y + y * cell
                val by1 = by0 + cell
                val bz0 = origin.z + z * cell
                val bz1 = bz0 + cell

                fun testFace(fx: Float, fy: Float, fz: Float, nx: Float, ny: Float, nz: Float) {
                    val dx = localPos.x - fx
                    val dy = localPos.y - fy
                    val dz = localPos.z - fz
                    val d2 = dx * dx + dy * dy + dz * dz
                    if (d2 < bestPush2) {
                        bestPush2 = d2
                        bestPx = fx
                        bestPy = fy
                        bestPz = fz
                        bestNx = nx
                        bestNy = ny
                        bestNz = nz
                        bestMat = mat
                        found = true
                    }
                }

                val cx = MathUtils.clamp(localPos.x, bx0, bx1)
                val cy = MathUtils.clamp(localPos.y, by0, by1)
                val cz = MathUtils.clamp(localPos.z, bz0, bz1)
                if (this[x - 1, y, z] == Material.EMPTY) testFace(bx0, cy, cz, -1f, 0f, 0f)
                if (this[x + 1, y, z] == Material.EMPTY) testFace(bx1, cy, cz, 1f, 0f, 0f)
                if (this[x, y - 1, z] == Material.EMPTY) testFace(cx, by0, cz, 0f, -1f, 0f)
                if (this[x, y + 1, z] == Material.EMPTY) testFace(cx, by1, cz, 0f, 1f, 0f)
                if (this[x, y, z - 1] == Material.EMPTY) testFace(cx, cy, bz0, 0f, 0f, -1f)
                if (this[x, y, z + 1] == Material.EMPTY) testFace(cx, cy, bz1, 0f, 0f, 1f)
            }

            if (found) {
                out.bone = bone
                out.material = bestMat
                out.inside = true
                out.distance = -sqrt(bestPush2)
                out.localPoint.set(bestPx, bestPy, bestPz)
                out.localNormal.set(bestNx, bestNy, bestNz)
                return true
            }
            return false
        }

        for (z in minZ..maxZ) for (y in minY..maxY) for (x in minX..maxX) {
            val mat = this[x, y, z]
            if (mat == Material.EMPTY || !isSurface(x, y, z)) continue
            val bx0 = origin.x + x * cell
            val bx1 = bx0 + cell
            val by0 = origin.y + y * cell
            val by1 = by0 + cell
            val bz0 = origin.z + z * cell
            val bz1 = bz0 + cell

            val qx = MathUtils.clamp(localPos.x, bx0, bx1)
            val qy = MathUtils.clamp(localPos.y, by0, by1)
            val qz = MathUtils.clamp(localPos.z, bz0, bz1)

            val dx = localPos.x - qx
            val dy = localPos.y - qy
            val dz = localPos.z - qz
            val d2 = dx * dx + dy * dy + dz * dz
            if (d2 < bestDist2 && d2 > 1e-10f) {
                bestDist2 = d2
                val invLen = 1f / sqrt(d2)
                bestPx = qx
                bestPy = qy
                bestPz = qz
                bestNx = dx * invLen
                bestNy = dy * invLen
                bestNz = dz * invLen
                bestMat = mat
                found = true
            }
        }

        if (!found) return false
        out.bone = bone
        out.material = bestMat
        out.inside = false
        out.distance = sqrt(bestDist2)
        out.localPoint.set(bestPx, bestPy, bestPz)
        out.localNormal.set(bestNx, bestNy, bestNz)
        return true
    }

    /**
     * Casts a short segment from [localStart] to [localEnd] (typically world-vertical down)
     * and returns the first empty->solid surface hit with exact face normal and <0.01m precision.
     */
    fun raycastSegment(localStart: Vector3, localEnd: Vector3, out: SurfaceHit): Boolean {
        val minX = kotlin.math.min(localStart.x, localEnd.x)
        val maxX = kotlin.math.max(localStart.x, localEnd.x)
        val minY = kotlin.math.min(localStart.y, localEnd.y)
        val maxY = kotlin.math.max(localStart.y, localEnd.y)
        val minZ = kotlin.math.min(localStart.z, localEnd.z)
        val maxZ = kotlin.math.max(localStart.z, localEnd.z)
        if (maxX < origin.x || minX > maxCorner.x ||
            maxY < origin.y || minY > maxCorner.y ||
            maxZ < origin.z || minZ > maxCorner.z
        ) return false

        val dx = localEnd.x - localStart.x
        val dy = localEnd.y - localStart.y
        val dz = localEnd.z - localStart.z
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        if (len < 1e-5f) return false

        val steps = kotlin.math.ceil(len / (cell * 0.22f)).toInt().coerceIn(8, 32)
        var prevEmpty = false
        var prevT = 0f

        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val px = localStart.x + dx * t
            val py = localStart.y + dy * t
            val pz = localStart.z + dz * t
            val cx = floor((px - origin.x) / cell).toInt()
            val cy = floor((py - origin.y) / cell).toInt()
            val cz = floor((pz - origin.z) / cell).toInt()
            val mat = this[cx, cy, cz]
            if (mat == Material.EMPTY) {
                prevEmpty = true
                prevT = t
                continue
            }
            if (!prevEmpty) continue // started inside solid — keep scanning down for an exposed cavity/ledge

            // Binary-search exact boundary between prevT (empty) and t (solid)
            var lo = prevT
            var hi = t
            var hitCx = cx; var hitCy = cy; var hitCz = cz; var hitMat = mat
            for (iter in 0 until 5) {
                val mid = 0.5f * (lo + hi)
                val mx = localStart.x + dx * mid
                val my = localStart.y + dy * mid
                val mz = localStart.z + dz * mid
                val mcx = floor((mx - origin.x) / cell).toInt()
                val mcy = floor((my - origin.y) / cell).toInt()
                val mcz = floor((mz - origin.z) / cell).toInt()
                val mMat = this[mcx, mcy, mcz]
                if (mMat == Material.EMPTY) {
                    lo = mid
                } else {
                    hi = mid
                    hitCx = mcx; hitCy = mcy; hitCz = mcz; hitMat = mMat
                }
            }
            val hx = localStart.x + dx * hi
            val hy = localStart.y + dy * hi
            val hz = localStart.z + dz * hi

            // Determine face normal from which side of the hit voxel we entered (comparing lo cell vs hi cell)
            val ex = localStart.x + dx * lo
            val ey = localStart.y + dy * lo
            val ez = localStart.z + dz * lo
            val ecx = floor((ex - origin.x) / cell).toInt()
            val ecy = floor((ey - origin.y) / cell).toInt()
            val ecz = floor((ez - origin.z) / cell).toInt()
            var nx = (ecx - hitCx).toFloat()
            var ny = (ecy - hitCy).toFloat()
            var nz = (ecz - hitCz).toFloat()
            val nLen = sqrt(nx * nx + ny * ny + nz * nz)
            if (nLen > 1e-4f) {
                nx /= nLen; ny /= nLen; nz /= nLen
            } else {
                nx = 0f; ny = 1f; nz = 0f
            }

            out.bone = bone
            out.material = hitMat
            out.inside = false
            out.distance = hi * len
            out.localPoint.set(hx, hy, hz)
            out.localNormal.set(nx, ny, nz)
            return true
        }
        return false
    }
}
