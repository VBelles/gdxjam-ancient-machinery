package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.ancient.world.Terrain
import kotlin.math.floor

/**
 * Infinite scrolling desert-valley terrain displaced in the vertex shader using the exact
 * same heightfield as [Terrain.height], shaded as dark ash sand and weathered canyon basalt.
 */
class GroundRenderer : Disposable {
    private val mesh = buildGrid(GRID_CELLS, GRID_STEP)
    private val shader = shader(VERTEX, FRAGMENT)

    fun render(camera: Camera, colossusPos: Vector3, time: Float, shadow: ShadowMapper? = null) {
        val snapX = floor(camera.position.x / GRID_STEP) * GRID_STEP
        val snapZ = floor(camera.position.z / GRID_STEP) * GRID_STEP

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        shader.bind()
        shader.setUniformMatrix("u_projView", camera.combined)
        shader.setUniformf("u_origin", snapX, snapZ)
        shader.setUniformf("u_camPos", camera.position)
        shader.setUniformf("u_colossusPos", colossusPos)
        shader.setUniformf("u_lightDir", Atmosphere.lightDir)
        shader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        shader.setUniformf("u_time", time)
        shadow?.bindToShader(shader)
        mesh.render(shader, GL20.GL_TRIANGLES)
    }

    override fun dispose() {
        mesh.dispose()
        shader.dispose()
    }

    private companion object {
        // 144 * 3.5m = 504m span (252m radius > 232m full fog dissolve -> zero horizon edge pop).
        const val GRID_CELLS = 144
        const val GRID_STEP = 3.5f

        fun buildGrid(cells: Int, step: Float): Mesh {
            val side = cells + 1
            val half = cells * step * 0.5f
            val verts = FloatArray(side * side * 3)
            var v = 0
            for (z in 0 until side) {
                val wz = z * step - half
                for (x in 0 until side) {
                    verts[v++] = x * step - half
                    verts[v++] = 0f
                    verts[v++] = wz
                }
            }
            val idx = ShortArray(cells * cells * 6)
            var i = 0
            for (z in 0 until cells) {
                for (x in 0 until cells) {
                    val a = (z * side + x).toShort()
                    val b = (a + 1).toShort()
                    val c = ((z + 1) * side + x).toShort()
                    val d = (c + 1).toShort()
                    // CCW winding facing +Y
                    idx[i++] = a; idx[i++] = c; idx[i++] = b
                    idx[i++] = b; idx[i++] = c; idx[i++] = d
                }
            }
            return Mesh(true, side * side, idx.size, VertexAttribute.Position()).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        val VERTEX = """
in vec3 a_position;
uniform mat4 u_projView;
uniform vec2 u_origin;
out vec3 v_world;
out vec3 v_normal;

${Terrain.GLSL_HEIGHT}

void main() {
    vec2 xz = a_position.xz + u_origin;
    float y = terrainHeight(xz);
    float e = 0.65;
    float hl = terrainHeight(xz - vec2(e, 0.0));
    float hr = terrainHeight(xz + vec2(e, 0.0));
    float hd = terrainHeight(xz - vec2(0.0, e));
    float hu = terrainHeight(xz + vec2(0.0, e));
    v_normal = normalize(vec3(hl - hr, 2.0 * e, hd - hu));

    vec3 world = vec3(xz.x, y, xz.y);
    v_world = world;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val FRAGMENT = """
in vec3 v_world;
in vec3 v_normal;
uniform vec3 u_camPos;
uniform vec3 u_colossusPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}
${ShadowMapper.GLSL_SHADOW_SAMPLE}

float hash21(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash21(i), hash21(i + vec2(1.0, 0.0)), f.x),
        mix(hash21(i + vec2(0.0, 1.0)), hash21(i + vec2(1.0, 1.0)), f.x),
        f.y
    );
}

void main() {
    vec3 n = normalize(v_normal);

    // Clean natural valley floor (no grid): dusty umber earth, weathered ash sand, muted highland moss & slate rock.
    float ripple = sin(v_world.x * 1.6 + v_world.z * 0.7 + sin(v_world.z * 0.18) * 2.2) * 0.5 + 0.5;
    float grain = vnoise(v_world.xz * 0.55);
    float biome = 0.5 + 0.5 * sin(v_world.x * 0.025 + cos(v_world.z * 0.021) * 1.6);
    float mossPatch = smoothstep(0.32, 0.76, 0.5 + 0.5 * cos(v_world.x * 0.041 - v_world.z * 0.036 + sin(v_world.x * 0.017) * 1.4));
    float strata = 0.5 + 0.5 * sin(v_world.y * 0.85 + (v_world.x + v_world.z) * 0.07);

    vec3 ashSand = vec3(0.22, 0.195, 0.165) * (0.86 + 0.22 * grain + 0.05 * ripple);
    vec3 darkEarth = vec3(0.165, 0.155, 0.14) * (0.88 + 0.20 * grain);
    vec3 dustyMoss = vec3(0.145, 0.17, 0.13) * (0.84 + 0.24 * grain);
    vec3 valleyFloor = mix(darkEarth, ashSand, smoothstep(0.25, 0.75, biome));
    valleyFloor = mix(valleyFloor, dustyMoss, mossPatch * 0.65);

    vec3 slateCliff = vec3(0.16, 0.168, 0.18) * (0.80 + 0.30 * strata);
    vec3 weatheredRock = vec3(0.20, 0.175, 0.15) * (0.82 + 0.28 * strata);
    vec3 cliff = mix(slateCliff, weatheredRock, smoothstep(0.35, 0.75, strata));

    float slope = smoothstep(0.13, 0.40, 1.0 - n.y);
    vec3 base = mix(valleyFloor, cliff, slope);

    // Soft looming shadow pool cast on the ground beneath the giant colossus.
    float dCol = length(v_world.xz - u_colossusPos.xz);
    float colShadow = mix(0.40, 1.0, smoothstep(5.0, 20.0, dCol));

    float diff = max(dot(n, u_lightDir), 0.0);
    float shadow = sampleShadow(v_world, n, u_lightDir);
    float sky = 0.5 + 0.5 * n.y;
    vec3 viewDir = normalize(u_camPos - v_world);
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 3.0) * 0.10;

    vec3 color = base * (diff * shadow * vec3(1.08, 0.92, 0.76) + sky * vec3(0.28, 0.34, 0.42)) * mix(1.0, colShadow, 0.45);
    color += vec3(0.12, 0.13, 0.15) * rim * (0.4 + 0.6 * shadow);

    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""
    }
}
