package jam.colossusawake.game

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.RandomXS128
import com.badlogic.gdx.utils.Disposable
import jam.colossusawake.render.Atmosphere
import jam.colossusawake.render.ColossusRenderer
import jam.colossusawake.render.shader
import kotlin.math.sqrt

/** Fixed valley skyline. Only the observer moves, so the nearer mesas shift against the far peaks. */
class DistantMountains : Disposable {
    private val mesh = buildMesh()
    private val program = shader(VERTEX, FRAGMENT)

    fun render(camera: PerspectiveCamera) {
        // Keep the observer inside the innermost ring even on an endless walk.
        // Near the sanctuary this is effectively world-space motion, with no origin snaps.
        val p = camera.position
        val scale = 1f / sqrt(1f + (p.x * p.x + p.z * p.z) / (600f * 600f))
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthFunc(GL20.GL_LEQUAL)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        program.bind()
        program.setUniformMatrix("u_projView", camera.combined)
        program.setUniformf("u_eye", p.x * scale, p.y, p.z * scale)
        program.setUniformf("u_lightDir", Atmosphere.lightDir)
        program.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        mesh.render(program, GL20.GL_TRIANGLES)
        Gdx.gl.glDepthFunc(GL20.GL_LESS)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    override fun dispose() {
        mesh.dispose()
        program.dispose()
    }

    private companion object {
        const val SEGMENTS = 720

        // Periodic octaves keep the seam closed and the silhouette stable across frames and GPUs.
        fun profile(layer: Int): FloatArray {
            val rng = RandomXS128(9127L + layer)
            val heights = FloatArray(SEGMENTS)
            var frequency = 24 - 6 * layer
            var weight = 0.52f
            repeat(6) {
                val samples = FloatArray(frequency) { rng.nextFloat() }
                for (i in heights.indices) {
                    val x = i * frequency.toFloat() / SEGMENTS
                    val k = x.toInt()
                    val t = x - k
                    heights[i] += weight * MathUtils.lerp(samples[k], samples[(k + 1) % frequency], t * t * (3f - 2f * t))
                }
                frequency *= 2
                weight *= 0.54f
            }
            for (i in heights.indices) {
                val h = heights[i]
                heights[i] = when (layer) {
                    0 -> 12f + 70f * ((h - 0.38f) * 4f).coerceIn(0f, 1f)
                    1 -> 40f + 310f * h * h
                    else -> 135f + 860f * h * h
                }
            }
            return heights
        }

        fun buildMesh(): Mesh {
            val radii = floatArrayOf(4400f, 2700f, 1600f)
            val verts = FloatArray(radii.size * SEGMENTS * 2 * 7)
            val idx = ShortArray(radii.size * SEGMENTS * 6)
            val step = MathUtils.PI2 / SEGMENTS
            var v = 0
            var k = 0
            // Far to near at sky depth. Terrain already in the depth buffer occludes all three.
            for ((ring, radius) in radii.withIndex()) {
                val heights = profile(radii.lastIndex - ring)
                for (i in heights.indices) {
                    val next = (i + 1) % SEGMENTS
                    val slope = (heights[next] - heights[(i + SEGMENTS - 1) % SEGMENTS]) / (2f * step * radius)
                    val x = MathUtils.cos(i * step)
                    val z = MathUtils.sin(i * step)
                    for (top in 0..1) {
                        verts[v++] = x * radius
                        verts[v++] = if (top == 1) heights[i] else -250f
                        verts[v++] = z * radius
                        verts[v++] = z * slope - x * 0.6f
                        verts[v++] = 0.8f
                        verts[v++] = -x * slope - z * 0.6f
                        verts[v++] = radius
                    }
                    val a = (ring * SEGMENTS + i) * 2
                    val b = (ring * SEGMENTS + next) * 2
                    idx[k++] = a.toShort()
                    idx[k++] = b.toShort()
                    idx[k++] = (a + 1).toShort()
                    idx[k++] = (a + 1).toShort()
                    idx[k++] = b.toShort()
                    idx[k++] = (b + 1).toShort()
                }
            }
            return Mesh(true, verts.size / 7, idx.size, VertexAttribute.Position(), VertexAttribute.Normal(),
                VertexAttribute(Usage.Generic, 1, "a_radius")).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        const val VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in float a_radius;
uniform mat4 u_projView;
uniform vec3 u_eye;
uniform vec3 u_lightDir;
out vec3 v_ray;
out float v_elevation;
out float v_shade;
void main() {
    v_ray = a_position - u_eye;
    v_elevation = a_position.y / a_radius;
    v_shade = max(dot(normalize(a_normal), u_lightDir), 0.0);
    // Project a direction, ignoring camera translation and the playable world's far clip.
    vec4 clip = u_projView * vec4(v_ray, 0.0);
    gl_Position = clip.xyww;
}
"""

        const val FRAGMENT = """
in vec3 v_ray;
in float v_elevation;
in float v_shade;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
out vec4 fragColor;
${ColossusRenderer.DISPLAY_GLSL}
${Atmosphere.LANDSCAPE_GLSL}
void main() {
    float dist = length(v_ray);
    vec3 haze = displayEncode(horizonHaze(v_ray / dist, u_lightDir, u_fog));
    vec3 stone = mix(vec3(0.39, 0.34, 0.34), vec3(0.69, 0.56, 0.45), v_shade);
    float mist = landscapeMist(dist * 0.003);
    float contrast = (1.0 - mist) * exp(-dist * 0.00016) * smoothstep(0.0, 0.034, v_elevation);
    fragColor = vec4(mix(haze, stone, contrast), 1.0);
}
"""
    }
}
