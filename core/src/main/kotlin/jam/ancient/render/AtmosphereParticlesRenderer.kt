package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.math.RandomXS128
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.ancient.world.Terrain

/**
 * Stateless GPU-instanced volumetric mist wisps drifting along the valley floor
 * plus wind-blown ash and faint smoldering embers wrapping infinitely around the camera.
 */
class AtmosphereParticlesRenderer : Disposable {
    private val mistMesh = quadMesh()
    private val mistShader = shader(MIST_VERTEX, MIST_FRAGMENT)
    private val ashMesh = quadMesh()
    private val ashShader = shader(ASH_VERTEX, ASH_FRAGMENT)
    private val birdMesh = buildDesertBirdMesh()
    private val birdShader = shader(BIRD_VERTEX, BIRD_FRAGMENT)

    private val camRight = Vector3()
    private val camUp = Vector3()

    init {
        val rnd = RandomXS128(9001L)

        mistMesh.enableInstancedRendering(
            true, MIST_COUNT,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // x, heightOffset, z, size
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // speed, seed, opacity, rotSpeed
        )
        val mistData = FloatArray(MIST_COUNT * 8)
        for (i in 0 until MIST_COUNT) {
            val o = i * 8
            mistData[o] = rnd.nextFloat() * MIST_SPAN
            mistData[o + 1] = 1.5f + rnd.nextFloat() * 14f
            mistData[o + 2] = rnd.nextFloat() * MIST_SPAN
            mistData[o + 3] = 18f + rnd.nextFloat() * 20f
            mistData[o + 4] = 1.8f + rnd.nextFloat() * 3.0f
            mistData[o + 5] = rnd.nextFloat() * 100f
            mistData[o + 6] = 0.11f + rnd.nextFloat() * 0.10f
            mistData[o + 7] = (rnd.nextFloat() - 0.5f) * 0.14f
        }
        mistMesh.setInstanceData(mistData, 0, mistData.size)

        ashMesh.enableInstancedRendering(
            true, ASH_COUNT,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // x, y, z, size
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // speed, seed, emberFlag, phase
        )
        val ashData = FloatArray(ASH_COUNT * 8)
        for (i in 0 until ASH_COUNT) {
            val o = i * 8
            ashData[o] = rnd.nextFloat() * ASH_SPAN
            ashData[o + 1] = rnd.nextFloat() * ASH_HEIGHT
            ashData[o + 2] = rnd.nextFloat() * ASH_SPAN
            ashData[o + 3] = 0.06f + rnd.nextFloat() * 0.11f
            ashData[o + 4] = 3.5f + rnd.nextFloat() * 5.0f
            ashData[o + 5] = rnd.nextFloat() * 100f
            ashData[o + 6] = if (rnd.nextFloat() < 0.09f) 1f else 0f
            ashData[o + 7] = rnd.nextFloat() * 6.28318f
        }
        ashMesh.setInstanceData(ashData, 0, ashData.size)

        // 3. Distant circling desert birds gliding high in the warm golden sky!
        birdMesh.enableInstancedRendering(
            true, BIRD_COUNT,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // orbitRadius, altitude, speed, phase
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // centerOffX, centerOffZ, scale, flapSpeed
        )
        val birdData = FloatArray(BIRD_COUNT * 8)
        for (i in 0 until BIRD_COUNT) {
            val o = i * 8
            birdData[o] = 28f + rnd.nextFloat() * 56f
            birdData[o + 1] = 24f + rnd.nextFloat() * 28f
            birdData[o + 2] = (if (i % 2 == 0) 1f else -1f) * (0.14f + rnd.nextFloat() * 0.14f)
            birdData[o + 3] = rnd.nextFloat() * 6.28318f
            birdData[o + 4] = (rnd.nextFloat() - 0.5f) * 65f
            birdData[o + 5] = (rnd.nextFloat() - 0.5f) * 65f
            birdData[o + 6] = 0.65f + rnd.nextFloat() * 0.55f
            birdData[o + 7] = 4.2f + rnd.nextFloat() * 2.4f
        }
        birdMesh.setInstanceData(birdData, 0, birdData.size)
    }

    var mistAlpha = 1f

    fun render(camera: Camera, time: Float) {
        camRight.set(camera.direction).crs(camera.up).nor()
        camUp.set(camRight).crs(camera.direction).nor()

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)

        // 1. Swirling low-altitude mist banks
        mistShader.bind()
        mistShader.setUniformMatrix("u_projView", camera.combined)
        mistShader.setUniformf("u_camPos", camera.position)
        mistShader.setUniformf("u_camRight", camRight)
        mistShader.setUniformf("u_camUp", camUp)
        mistShader.setUniformf("u_wind", Atmosphere.windDir)
        mistShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        mistShader.setUniformf("u_mistAlpha", mistAlpha)
        mistShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        mistShader.setUniformf("u_time", time)
        mistMesh.render(mistShader, GL20.GL_TRIANGLES)

        // 2. Wind-blown ash & glowing embers
        ashShader.bind()
        ashShader.setUniformMatrix("u_projView", camera.combined)
        ashShader.setUniformf("u_camPos", camera.position)
        ashShader.setUniformf("u_camRight", camRight)
        ashShader.setUniformf("u_camUp", camUp)
        ashShader.setUniformf("u_wind", Atmosphere.windDir)
        ashShader.setUniformf("u_time", time)
        ashMesh.render(ashShader, GL20.GL_TRIANGLES)

        // 3. Distant gliding desert birds circling high in the sunlit haze
        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(true)
        birdShader.bind()
        birdShader.setUniformMatrix("u_projView", camera.combined)
        birdShader.setUniformf("u_camPos", camera.position)
        birdShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        birdShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        birdShader.setUniformf("u_time", time)
        birdMesh.render(birdShader, GL20.GL_TRIANGLES)

        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    override fun dispose() {
        mistMesh.dispose()
        mistShader.dispose()
        ashMesh.dispose()
        ashShader.dispose()
        birdMesh.dispose()
        birdShader.dispose()
    }

    private companion object {
        const val MIST_COUNT = 105
        const val MIST_SPAN = 200f
        const val ASH_COUNT = 1100
        const val ASH_SPAN = 95f
        const val ASH_HEIGHT = 42f
        const val BIRD_COUNT = 22

        fun buildDesertBirdMesh(): com.badlogic.gdx.graphics.Mesh {
            // Sleek 6-triangle V-winged gliding silhouette (center spine + left/right swept wings)
            val verts = floatArrayOf(
                0f, 0f, 0.55f,
                0f, 0f, -0.45f,
                -0.18f, 0.02f, 0.05f,
                0.18f, 0.02f, 0.05f,
                -1.05f, 0.10f, -0.22f,
                1.05f, 0.10f, -0.22f,
            )
            val idx = shortArrayOf(
                0, 2, 1,
                0, 1, 3,
                0, 4, 2,
                2, 4, 1,
                0, 3, 5,
                3, 1, 5,
            )
            return com.badlogic.gdx.graphics.Mesh(true, 6, idx.size, VertexAttribute.Position()).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        val MIST_VERTEX = """
in vec3 a_position;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform vec3 u_camPos;
uniform vec3 u_camRight;
uniform vec3 u_camUp;
uniform vec3 u_wind;
uniform float u_time;
out vec2 v_uv;
out float v_seed;
out float v_alpha;
out vec3 v_world;

${Terrain.GLSL_HEIGHT}

void main() {
    float span = $MIST_SPAN;
    vec2 drift = u_wind.xz * (u_time * a_inst1.x);
    vec2 xz = mod(a_inst0.xz + drift - u_camPos.xz + span * 0.5, span) - span * 0.5 + u_camPos.xz;
    float y = terrainHeight(xz) + a_inst0.y + sin(u_time * 0.4 + a_inst1.y) * 1.4;
    vec3 center = vec3(xz.x, y, xz.y);

    float dist = length(center - u_camPos);
    float nearFade = smoothstep(8.0, 24.0, dist);
    float farFade = 1.0 - smoothstep(span * 0.32, span * 0.48, dist);
    float alpha = a_inst1.z * nearFade * farFade;
    if (alpha < 0.004) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    float ang = a_inst1.y + u_time * a_inst1.w;
    float ca = cos(ang), sa = sin(ang);
    vec2 rotPos = vec2(a_position.x * ca - a_position.y * sa, a_position.x * sa + a_position.y * ca);

    float size = a_inst0.w;
    vec3 world = center + u_camRight * (rotPos.x * size * 1.35) + u_camUp * (rotPos.y * size * 0.72);
    v_uv = a_position.xy * 2.0;
    v_seed = a_inst1.y;
    v_alpha = alpha;
    v_world = world;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val MIST_FRAGMENT = """
in vec2 v_uv;
in float v_seed;
in float v_alpha;
in vec3 v_world;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform float u_mistAlpha;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Terrain.GLSL_HEIGHT}

float hash21(vec2 p) {
    p = fract(p * vec2(127.1, 311.7));
    p += dot(p, p + 34.5);
    return fract(p.x * p.y);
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
    float r = length(v_uv);
    if (r > 1.0 || v_alpha < 0.002) discard;

    // Soft-particle feathering against the desert floor so mist never hard-clips into the sand!
    float groundClear = v_world.y - terrainHeight(v_world.xz);
    float groundSoft = smoothstep(-0.25, 4.2, groundClear);
    if (groundSoft < 0.004) discard;

    vec2 p = v_uv * 1.7 + vec2(v_seed * 0.37, -v_seed * 0.21) + vec2(u_time * 0.06, 0.0);
    float wisp = vnoise(p);
    float radial = 1.0 - smoothstep(0.08, 1.0, r);
    float alpha = radial * radial * smoothstep(0.18, 0.85, wisp) * v_alpha * groundSoft * u_mistAlpha;
    if (alpha < 0.003) discard;

    vec3 viewDir = normalize(v_world - u_camPos);
    float scatter = pow(max(dot(viewDir, u_lightDir), 0.0), 4.0);
    vec3 col = u_fog * 1.08 + vec3(0.08, 0.10, 0.12) * wisp * 0.45 + vec3(0.28, 0.21, 0.14) * scatter * 0.85;
    fragColor = vec4(col, alpha);
}
"""

        val ASH_VERTEX = """
in vec3 a_position;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform vec3 u_camPos;
uniform vec3 u_camRight;
uniform vec3 u_camUp;
uniform vec3 u_wind;
uniform float u_time;
out vec2 v_uv;
out float v_ember;
out float v_alpha;

void main() {
    float span = $ASH_SPAN;
    float hSpan = $ASH_HEIGHT;
    float t = u_time;
    vec3 drift = vec3(
        u_wind.x * t * a_inst1.x + sin(t * 0.9 + a_inst1.w) * 1.6,
        -t * (0.45 + 0.3 * fract(a_inst1.y)) + sin(t * 1.3 + a_inst1.w) * 0.9,
        u_wind.z * t * a_inst1.x + cos(t * 0.8 + a_inst1.w) * 1.6
    );
    vec3 p = a_inst0.xyz + drift;
    vec3 rel = vec3(
        mod(p.x - u_camPos.x + span * 0.5, span) - span * 0.5,
        mod(p.y - u_camPos.y + hSpan * 0.5, hSpan) - hSpan * 0.5,
        mod(p.z - u_camPos.z + span * 0.5, span) - span * 0.5
    );
    vec3 center = u_camPos + rel;
    float dist = length(rel);
    float fade = smoothstep(2.0, 6.0, dist) * (1.0 - smoothstep(span * 0.34, span * 0.49, dist));

    float size = a_inst0.w * (1.0 + 0.35 * a_inst1.z);
    vec3 world = center + u_camRight * (a_position.x * size) + u_camUp * (a_position.y * size);
    v_uv = a_position.xy * 2.0;
    v_ember = a_inst1.z;
    v_alpha = fade * (0.32 + 0.48 * a_inst1.z);
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val ASH_FRAGMENT = """
in vec2 v_uv;
in float v_ember;
in float v_alpha;
out vec4 fragColor;

void main() {
    float r = length(v_uv);
    if (r > 1.0) discard;
    float soft = 1.0 - smoothstep(0.15, 1.0, r);
    vec3 ash = vec3(0.74, 0.64, 0.50);
    vec3 ember = vec3(1.8, 0.52, 0.12);
    vec3 col = mix(ash, ember, v_ember);
    fragColor = vec4(col, soft * v_alpha);
}
"""

        val BIRD_VERTEX = """
in vec3 a_position;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform vec3 u_camPos;
uniform float u_time;
out vec3 v_world;

void main() {
    float orbitR = a_inst0.x;
    float alt = a_inst0.y;
    float speed = a_inst0.z;
    float phase = a_inst0.w;
    float ang = phase + u_time * speed;
    vec3 center = vec3(
        u_camPos.x + a_inst1.x + sin(ang) * orbitR,
        alt + sin(u_time * 0.7 + phase) * 2.2,
        u_camPos.z + a_inst1.y + cos(ang) * orbitR
    );
    float fwdAng = ang + (speed >= 0.0 ? 1.5707963 : -1.5707963);
    float ca = cos(fwdAng), sa = sin(fwdAng);
    vec3 p = a_position * a_inst1.z;
    float wingT = clamp(abs(a_position.x), 0.0, 1.0);
    float flap = sin(u_time * a_inst1.w + phase * 3.0) * 0.36 * wingT;
    p.y += flap;
    vec3 rotP = vec3(p.x * ca + p.z * sa, p.y, -p.x * sa + p.z * ca);
    vec3 world = center + rotP;
    v_world = world;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val BIRD_FRAGMENT = """
in vec3 v_world;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    vec3 col = vec3(0.24, 0.19, 0.16);
    col = applyVolumetricFog(col, v_world, u_camPos, u_lightDir, u_fog, u_time, 0.85);
    fragColor = vec4(col, 1.0);
}
"""
    }
}
