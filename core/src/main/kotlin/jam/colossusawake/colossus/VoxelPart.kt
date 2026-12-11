package jam.colossusawake.colossus

import com.badlogic.gdx.math.Vector3

object Material {
    const val EMPTY = 0
    const val STONE = 1
    const val BRONZE = 2
    const val CORE = 3
    const val EYE = 4
    const val EMBER = 5
}

/** A grid of blocks in the space of one bone. Cell (0,0,0) has its min corner at [origin]. */
class VoxelPart(val bone: Int, val origin: Vector3, val cell: Float, val sx: Int, val sy: Int, val sz: Int) {
    val cells = ByteArray(sx * sy * sz)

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
}
