package jam.colossusawake.game

import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import jam.colossusawake.world.Terrain
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** Deterministic scenery. The grid extends beyond the fade so crossing a cell never swaps visible props. */
class DecorField(
    structures: Structures,
    private val reserved: (Float, Float) -> Boolean,
    private val kinds: List<Kind> = LARGE,
    private val cell: Float,
    private val distance: Float,
    private val density: Float,
    private val salt: Int = 0,
) {
    class Kind(val key: String, val weight: Float)

    private class Instance {
        val pos = Vector3()
        var cosScale = 0f
        var sinScale = 0f
        var scale = 0f
    }

    private val radius = ceil(distance / cell).toInt()
    private val capacity = (2 * radius + 1) * (2 * radius + 1)
    private val models = kinds.map { DecorMesh(structures, it.key, capacity) }
    private val instances = kinds.map { ArrayList<Instance>() }
    private val counts = IntArray(kinds.size)
    private val data = FloatArray(capacity * 7)
    private val totalWeight = kinds.sumOf { it.weight.toDouble() }.toFloat()
    private var lastGx = Int.MIN_VALUE
    private var lastGz = Int.MIN_VALUE
    private val collision = CollisionWorld()
    private val transform = Matrix4()
    val boxes: List<SolidBox> get() = collision.boxes

    fun update(center: Vector3) {
        val gx = floor(center.x / cell).toInt()
        val gz = floor(center.z / cell).toInt()
        if (gx == lastGx && gz == lastGz) return
        lastGx = gx
        lastGz = gz
        counts.fill(0)
        collision.boxes.clear()
        for (dz in -radius..radius) for (dx in -radius..radius) {
            val cx = gx + dx
            val cz = gz + dz
            if (hash(cx, cz, salt) > density) continue
            val x = (cx + hash(cx, cz, 2 + salt)) * cell
            val z = (cz + hash(cx, cz, 3 + salt)) * cell
            if (reserved(x, z)) continue
            val kind = pickKind(hash(cx, cz, 1 + salt))
            val pool = instances[kind]
            val index = counts[kind]++
            if (index == pool.size) pool.add(Instance())
            val obj = pool[index]
            obj.pos.set(x, Terrain.height(x, z) - 0.12f, z)
            val yaw = hash(cx, cz, 4 + salt) * 6.2832f
            val scale = 0.9f + hash(cx, cz, 5 + salt) * 0.4f
            obj.scale = scale
            obj.cosScale = cos(yaw) * scale
            obj.sinScale = sin(yaw) * scale
            // Include the player cell, its neighbours and a margin for moving actors.
            if (dx in -2..2 && dz in -2..2) {
                transform.setToTranslation(obj.pos).rotateRad(Vector3.Y, yaw).scale(scale, scale, scale)
                models[kind].addCollisions(collision, transform)
            }
        }
    }

    fun render(camera: Camera, center: Vector3, shader: ShaderProgram) {
        val range = if (Settings.preset == GraphicsQuality.POTATO) minOf(distance, 32f) else distance
        for (k in models.indices) {
            val model = models[k]
            val pool = instances[k]
            var n = 0
            for (i in 0 until counts[k]) {
                val obj = pool[i]
                val p = obj.pos
                val dx = p.x - center.x
                val dz = p.z - center.z
                val d2 = dx * dx + dz * dz
                if (d2 >= range * range || !camera.frustum.sphereInFrustum(p, model.radius * obj.scale)) continue
                val t = ((range - sqrt(d2)) / (range * 0.25f)).coerceIn(0f, 1f)
                data[n++] = p.x
                data[n++] = p.y
                data[n++] = p.z
                data[n++] = t * t * (3f - 2f * t)
                data[n++] = obj.cosScale
                data[n++] = obj.sinScale
                data[n++] = obj.scale
            }
            if (n > 0) model.draw(shader, data, n)
        }
    }

    fun refresh() {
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
            Kind("desert_props", 0.46f),
            Kind("ruin", 0.14f),
            Kind("wall", 0.12f),
            Kind("small", 0.12f),
            Kind("capital", 0.09f),
            Kind("arch", 0.07f),
        )
        val SMALL = listOf(Kind("rocks", 0.74f), Kind("cactus", 0.26f))
    }
}
