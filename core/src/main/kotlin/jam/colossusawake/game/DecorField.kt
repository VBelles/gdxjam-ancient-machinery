package jam.colossusawake.game

import com.badlogic.gdx.math.Vector3
import jam.colossusawake.world.Terrain
import kotlin.math.floor

/**
 * Endless, sparse scenery: each world cell deterministically owns at most one prop, and a small
 * fixed pool of pre-built structures is recycled onto the cells around the player.
 */
class DecorField(
    private val structures: Structures,
    private val reserved: (Float, Float) -> Boolean,
    private val kinds: List<Kind> = LARGE,
    private val cell: Float = 38f,
    private val radius: Int = 3,
    private val density: Float = 0.55f,
    private val salt: Int = 0,
) {
    class Kind(val key: String, val pool: Int, val weight: Float)

    private class Slot(val node: SceneNode, val kind: Int)

    val root = SceneNode()

    private val totalWeight = kinds.sumOf { it.weight.toDouble() }.toFloat()
    private val free = kinds.map { ArrayList<Slot>() }
    private val active = HashMap<Long, Slot>()
    private var lastGx = Int.MIN_VALUE
    private var lastGz = Int.MIN_VALUE

    init {
        kinds.forEachIndexed { i, k ->
            repeat(k.pool) {
                val node = structures.buildStructure(k.key) ?: error(k.key)
                node.visible = false
                node.cullRadius = 10f
                root.add(node)
                free[i].add(Slot(node, i))
            }
        }
    }

    fun update(center: Vector3) {
        val gx = floor(center.x / cell).toInt()
        val gz = floor(center.z / cell).toInt()
        if (gx == lastGx && gz == lastGz) return
        lastGx = gx
        lastGz = gz

        val it = active.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            val cx = (e.key shr 32).toInt()
            val cz = e.key.toInt()
            if (kotlin.math.abs(cx - gx) > radius || kotlin.math.abs(cz - gz) > radius) {
                e.value.node.visible = false
                free[e.value.kind].add(e.value)
                it.remove()
            }
        }

        for (dz in -radius..radius) for (dx in -radius..radius) {
            val cx = gx + dx
            val cz = gz + dz
            val key = (cx.toLong() shl 32) or (cz.toLong() and 0xffffffffL)
            if (active.containsKey(key)) continue
            if (hash(cx, cz, 0 + salt) > density) continue
            val kind = pickKind(hash(cx, cz, 1 + salt))
            val x = (cx + hash(cx, cz, 2 + salt)) * cell
            val z = (cz + hash(cx, cz, 3 + salt)) * cell
            if (reserved(x, z)) continue
            val slot = free[kind].removeLastOrNull() ?: continue
            slot.node.position.set(x, Terrain.height(x, z) - 0.12f, z)
            slot.node.rotY = hash(cx, cz, 4 + salt) * 6.2832f
            val s = 0.9f + hash(cx, cz, 5 + salt) * 0.4f
            slot.node.scale.set(s, s, s)
            slot.node.visible = true
            active[key] = slot
        }
    }

    /** Re-places everything on the next [update], e.g. after the reserved areas changed. */
    fun refresh() {
        for (slot in active.values) {
            slot.node.visible = false
            free[slot.kind].add(slot)
        }
        active.clear()
        lastGx = Int.MIN_VALUE
        lastGz = Int.MIN_VALUE
    }

    private fun pickKind(r: Float): Int {
        var acc = 0f
        for (i in kinds.indices) {
            acc += kinds[i].weight / totalWeight
            if (r <= acc) return i
        }
        return kinds.size - 1
    }

    private fun hash(gx: Int, gz: Int, k: Int): Float {
        var h = gx * 374761393 + gz * 668265263 + k * 1274126177
        h = (h xor (h ushr 13)) * 1103515245
        h = h xor (h ushr 16)
        return ((h ushr 8) and 0xffffff) / 16777216f
    }

    companion object {
        val LARGE = listOf(
            Kind("desert_props", 30, 0.46f),
            Kind("ruin", 9, 0.14f),
            Kind("wall", 8, 0.12f),
            Kind("small", 8, 0.12f),
            Kind("capital", 6, 0.09f),
            Kind("arch", 5, 0.07f),
        )
        val SMALL = listOf(Kind("rocks", 84, 0.74f), Kind("cactus", 28, 0.26f))
    }
}
