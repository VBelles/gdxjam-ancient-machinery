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
${Atmosphere.GLSL_PBR}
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

    // Clean Journey-inspired golden-ochre & warm terracotta desert dunes (broad painterly sweep, zero muddy noise).
    float ripple = sin(v_world.x * 1.45 + v_world.z * 0.62 + sin(v_world.z * 0.16) * 2.0) * 0.5 + 0.5;
    float macroWave = 0.5 + 0.5 * sin(v_world.x * 0.022 + cos(v_world.z * 0.019) * 1.5);
    float strata = 0.5 + 0.5 * sin(v_world.y * 0.75 + (v_world.x + v_world.z) * 0.05);

    vec3 goldenSand = vec3(0.76, 0.58, 0.38) * (0.95 + 0.08 * ripple);
    vec3 warmOchre = vec3(0.68, 0.47, 0.30);
    vec3 valleyFloor = mix(warmOchre, goldenSand, smoothstep(0.20, 0.80, macroWave));

    // Sun-baked red-terracotta & cream sandstone canyon walls.
    vec3 terracottaCliff = vec3(0.56, 0.36, 0.25) * (0.88 + 0.20 * strata);
    vec3 buffSandstone = vec3(0.68, 0.54, 0.39) * (0.90 + 0.16 * strata);
    vec3 cliff = mix(terracottaCliff, buffSandstone, smoothstep(0.32, 0.72, strata));

    float slope = smoothstep(0.14, 0.42, 1.0 - n.y);
    vec3 base = mix(valleyFloor, cliff, slope);

    // Soft looming shadow pool cast on the ground beneath the giant colossus.
    float dCol = length(v_world.xz - u_colossusPos.xz);
    float colShadow = mix(0.45, 1.0, smoothstep(5.0, 20.0, dCol));

    vec3 toCam = u_camPos - v_world;
    float camDist = length(toCam);
    vec3 viewDir = toCam / max(camDist, 0.0001);
    float detailFade = 1.0 - smoothstep(16.0, 75.0, camDist);

    // Silky wind-carved sand ripple normals (clean & smooth, never noisy).
    float groundH = mix(ripple * 0.85, strata * 0.75, slope);
    vec3 surfN = perturbNormal(v_world, n, groundH, mix(0.18, 0.28, slope) * detailFade);

    float shadow = sampleShadow(v_world, n, u_lightDir);
    float roughness = mix(mix(0.82, 0.64, ripple), 0.74, slope);
    vec3 color = evalPBR(base, surfN, viewDir, u_lightDir, roughness, 0.0, mix(1.0, colShadow, 0.40), shadow);

    // Delicate Journey-style pinprick silica sparkle on sunlit sand crests!
    float glintSeed = hash21(floor(v_world.xz * 28.0));
    vec3 halfVec = normalize(u_lightDir + viewDir);
    float glint = smoothstep(0.968, 0.996, glintSeed) * pow(max(dot(surfN, halfVec), 0.0), 28.0) * shadow * (1.0 - slope) * detailFade;
    color += vec3(1.25, 1.08, 0.78) * glint * 0.65;

    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""
    }
}
