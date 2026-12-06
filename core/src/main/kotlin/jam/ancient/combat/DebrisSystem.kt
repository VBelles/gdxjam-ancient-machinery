package jam.ancient.combat

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.RandomXS128
import com.badlogic.gdx.math.Vector3
import jam.ancient.world.Terrain
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pool of dynamic 3D exploding stone/bronze/ember shards with gravity, tumbling spin,
 * and terrain bounce. Shared by shattering Clockwork Sentinels and colossus destruction.
 */
class DebrisSystem(val maxParticles: Int = 1200) {
    val px = FloatArray(maxParticles)
    val py = FloatArray(maxParticles)
    val pz = FloatArray(maxParticles)
    val vx = FloatArray(maxParticles)
    val vy = FloatArray(maxParticles)
    val vz = FloatArray(maxParticles)
    val rot = FloatArray(maxParticles)
    val spin = FloatArray(maxParticles)
    val size = FloatArray(maxParticles)
    val age = FloatArray(maxParticles)
    val life = FloatArray(maxParticles)
    val mat = FloatArray(maxParticles) // 0 = stone, 1 = bronze, 2 = glowing crimson ember
    val seed = FloatArray(maxParticles)

    var activeCount = 0
        private set

    private val rnd = RandomXS128(2026L)

    fun burst(origin: Vector3, count: Int, baseSpeed: Float = 11f, emberRatio: Float = 0.28f, scaleMul: Float = 1f) {
        for (i in 0 until count) {
            val idx = if (activeCount < maxParticles) activeCount++ else rnd.nextInt(maxParticles)
            val theta = rnd.nextFloat() * MathUtils.PI2
            val elev = -0.15f + rnd.nextFloat() * 1.15f
            val spd = baseSpeed * (0.45f + rnd.nextFloat() * 0.95f)
            val cosE = cos(elev)

            px[idx] = origin.x + (rnd.nextFloat() - 0.5f) * 0.9f
            py[idx] = origin.y + (rnd.nextFloat() - 0.5f) * 0.9f
            pz[idx] = origin.z + (rnd.nextFloat() - 0.5f) * 0.9f
            vx[idx] = cos(theta) * cosE * spd
            vy[idx] = (sin(elev) * spd + 3.5f).coerceAtLeast(2.2f)
            vz[idx] = sin(theta) * cosE * spd
            rot[idx] = rnd.nextFloat() * MathUtils.PI2
            spin[idx] = (rnd.nextFloat() - 0.5f) * 14f
            val rMat = rnd.nextFloat()
            val m = when {
                rMat < emberRatio -> 2f
                rMat < emberRatio + 0.34f -> 1f
                else -> 0f
            }
            mat[idx] = m
            size[idx] = (if (m > 1.5f) 0.14f + rnd.nextFloat() * 0.14f else 0.18f + rnd.nextFloat() * 0.28f) * scaleMul
            age[idx] = 0f
            life[idx] = 1.4f + rnd.nextFloat() * 1.4f
            seed[idx] = rnd.nextFloat()
        }
    }

    fun update(dt: Float) {
        var i = 0
        while (i < activeCount) {
            age[i] += dt
            if (age[i] >= life[i]) {
                // Swap-remove dead particle in O(1)
                activeCount--
                if (i < activeCount) copy(activeCount, i)
                continue
            }
            vy[i] -= 25f * dt
            px[i] += vx[i] * dt
            py[i] += vy[i] * dt
            pz[i] += vz[i] * dt
            rot[i] += spin[i] * dt

            val floor = Terrain.height(px[i], pz[i]) + size[i] * 0.45f
            if (py[i] < floor) {
                py[i] = floor
                vy[i] = -vy[i] * 0.42f
                vx[i] *= 0.68f
                vz[i] *= 0.68f
                spin[i] *= 0.65f
            }
            i++
        }
    }

    fun clear() {
        activeCount = 0
    }

    private fun copy(src: Int, dst: Int) {
        px[dst] = px[src]; py[dst] = py[src]; pz[dst] = pz[src]
        vx[dst] = vx[src]; vy[dst] = vy[src]; vz[dst] = vz[src]
        rot[dst] = rot[src]; spin[dst] = spin[src]; size[dst] = size[src]
        age[dst] = age[src]; life[dst] = life[src]; mat[dst] = mat[src]; seed[dst] = seed[src]
    }
}
