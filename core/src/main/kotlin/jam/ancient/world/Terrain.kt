package jam.ancient.world

import com.badlogic.gdx.math.Vector3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Infinite procedural desert-valley heightfield shared identically between CPU physics
 * and GPU terrain/fog shaders (pure trigonometric layers so JVM and GLSL match exactly).
 * Gently levels 4 natural desert basins for the ancient sanctuary precincts so temple
 * structures rise organically directly out of the sand without giant artificial floor boxes.
 */
object Terrain {
    fun valleyCenterX(z: Float): Float =
        sin(z * 0.0045f) * 38f + cos(z * 0.0019f) * 24f

    private fun rawHeight(x: Float, z: Float): Float {
        val center = valleyCenterX(z)
        val d = abs(x - center)
        val wallT = smoothstep(34f, 195f, d)
        val ridgeNoise = 1.0f + 0.42f * sin(z * 0.013f + x * 0.009f) + 0.25f * cos(z * 0.029f - x * 0.021f)
        val walls = wallT * wallT * 36f * ridgeNoise

        val swell = sin(x * 0.0065f - z * 0.0075f) * 3.4f + cos(x * 0.004f + z * 0.005f) * 2.2f
        val dunes =
            sin(x * 0.023f + z * 0.017f) * 1.45f +
                cos(x * 0.041f - z * 0.033f) * 0.72f +
                sin(x * 0.087f + z * 0.064f) * 0.24f

        return walls + swell + dunes
    }

    // Natural leveled desert basins for the 4 sanctuary precincts (matching IntroSanctuary coordinates).
    private val hubX = valleyCenterX(92f) + 6f
    private val hubZ = 92f
    private val eastX = hubX + 60f
    private val eastZ = 92f
    private val westX = hubX - 60f
    private val westZ = 92f
    private val northX = hubX
    private val northZ = 34f

    private val hubY = rawHeight(hubX, hubZ)
    private val eastY = rawHeight(eastX, eastZ)
    private val westY = rawHeight(westX, westZ)
    private val northY = rawHeight(northX, northZ)

    fun height(x: Float, z: Float): Float {
        var h = rawHeight(x, z)
        h = flattenBasin(h, x, z, hubX, hubZ, hubY, 21f, 33f)
        h = flattenBasin(h, x, z, eastX, eastZ, eastY, 23f, 35f)
        h = flattenBasin(h, x, z, westX, westZ, westY, 23f, 35f)
        h = flattenBasin(h, x, z, northX, northZ, northY, 23f, 35f)
        return h
    }

    private fun flattenBasin(
        h: Float,
        x: Float,
        z: Float,
        cx: Float,
        cz: Float,
        targetY: Float,
        innerR: Float,
        outerR: Float,
    ): Float {
        val dist = hypot((x - cx).toDouble(), (z - cz).toDouble()).toFloat()
        if (dist >= outerR) return h
        val t = smoothstep(innerR, outerR, dist)
        return targetY + (h - targetY) * t
    }

    fun normal(x: Float, z: Float, out: Vector3): Vector3 {
        val e = 0.35f
        val hl = height(x - e, z)
        val hr = height(x + e, z)
        val hd = height(x, z - e)
        val hu = height(x, z + e)
        return out.set(hl - hr, 2f * e, hd - hu).nor()
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Exact GLSL twin of [height] for vertex/fragment shaders. */
    val GLSL_HEIGHT = """
float terrainFlatten(float h, vec2 p, vec2 c, float ty, float rIn, float rOut) {
    float dist = length(p - c);
    return mix(ty, h, smoothstep(rIn, rOut, dist));
}

float terrainHeight(vec2 p) {
    float center = sin(p.y * 0.0045) * 38.0 + cos(p.y * 0.0019) * 24.0;
    float d = abs(p.x - center);
    float wallT = smoothstep(34.0, 195.0, d);
    float ridgeNoise = 1.0 + 0.42 * sin(p.y * 0.013 + p.x * 0.009) + 0.25 * cos(p.y * 0.029 - p.x * 0.021);
    float walls = wallT * wallT * 36.0 * ridgeNoise;
    float swell = sin(p.x * 0.0065 - p.y * 0.0075) * 3.4 + cos(p.x * 0.004 + p.y * 0.005) * 2.2;
    float dunes =
        sin(p.x * 0.023 + p.y * 0.017) * 1.45 +
        cos(p.x * 0.041 - p.y * 0.033) * 0.72 +
        sin(p.x * 0.087 + p.y * 0.064) * 0.24;
    float h = walls + swell + dunes;
    h = terrainFlatten(h, p, vec2($hubX, $hubZ), $hubY, 21.0, 33.0);
    h = terrainFlatten(h, p, vec2($eastX, $eastZ), $eastY, 23.0, 35.0);
    h = terrainFlatten(h, p, vec2($westX, $westZ), $westY, 23.0, 35.0);
    h = terrainFlatten(h, p, vec2($northX, $northZ), $northY, 23.0, 35.0);
    return h;
}
"""
}
