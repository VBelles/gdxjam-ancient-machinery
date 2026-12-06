package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.ancient.world.FloatingPlatforms

/**
 * Instanced renderer for the levitating ancient machinery platforms:
 * - Carved octagonal/12-sided stone platform slabs with bronze rims
 * - Spinning horizontal bronze cogwheel rings beneath each slab
 * - Faint glowing ancient ember core under each slab so ascending paths read through the mist
 */
class FloatingPlatformRenderer : Disposable {
    private val slabMesh = cylinderMesh(12)
    private val gearMesh = gearMesh(12)
    private val coreMesh = organicRockMesh()

    private val slabShader = shader(SLAB_VERTEX, SLAB_FRAGMENT)
    private val gearShader = shader(GEAR_VERTEX, GEAR_FRAGMENT)
    private val coreShader = shader(CORE_VERTEX, CORE_FRAGMENT)

    private val instData = FloatArray(MAX_PLATFORMS * 8)
    private var count = 0

    init {
        for (m in arrayOf(slabMesh, gearMesh, coreMesh)) {
            m.enableInstancedRendering(
                false, MAX_PLATFORMS,
                VertexAttribute(Usage.Generic, 4, "a_inst0"), // x, y, z, radius
                VertexAttribute(Usage.Generic, 4, "a_inst1"), // thickness, yaw, spinSpeed, phase
            )
        }
    }

    fun render(camera: Camera, platforms: FloatingPlatforms, colossusPos: Vector3, time: Float) {
        val list = platforms.active
        count = list.size.coerceAtMost(MAX_PLATFORMS)
        if (count == 0) return

        var o = 0
        for (i in 0 until count) {
            val p = list[i]
            instData[o++] = p.baseX
            instData[o++] = p.currentY
            instData[o++] = p.baseZ
            instData[o++] = p.radius
            instData[o++] = p.thickness
            instData[o++] = p.yaw
            instData[o++] = p.spinSpeed
            instData[o++] = p.phase
        }
        slabMesh.setInstanceData(instData, 0, o)
        gearMesh.setInstanceData(instData, 0, o)
        coreMesh.setInstanceData(instData, 0, o)

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)

        // 1. Floating stone & bronze platform slabs
        slabShader.bind()
        slabShader.setUniformMatrix("u_projView", camera.combined)
        slabShader.setUniformf("u_camPos", camera.position)
        slabShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        slabShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        slabShader.setUniformf("u_time", time)
        slabMesh.render(slabShader, GL20.GL_TRIANGLES)

        // 2. Spinning bronze gear ring beneath every slab
        gearShader.bind()
        gearShader.setUniformMatrix("u_projView", camera.combined)
        gearShader.setUniformf("u_camPos", camera.position)
        gearShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        gearShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        gearShader.setUniformf("u_time", time)
        gearMesh.render(gearShader, GL20.GL_TRIANGLES)

        // 3. Levitating ember core suspended under the spinning gear
        coreShader.bind()
        coreShader.setUniformMatrix("u_projView", camera.combined)
        coreShader.setUniformf("u_camPos", camera.position)
        coreShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        coreShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        coreShader.setUniformf("u_time", time)
        coreMesh.render(coreShader, GL20.GL_TRIANGLES)
    }

    override fun dispose() {
        slabMesh.dispose()
        gearMesh.dispose()
        coreMesh.dispose()
        slabShader.dispose()
        gearShader.dispose()
        coreShader.dispose()
    }

    private companion object {
        const val MAX_PLATFORMS = 160

        val SLAB_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
out vec3 v_normal;
out vec3 v_world;
out vec3 v_local;
out float v_phase;

void main() {
    float yaw = a_inst1.y;
    float cy = cos(yaw), sy = sin(yaw);
    mat3 rotY = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy);
    // Taper underside slightly like an ancient floating altar pedestal.
    float taper = mix(0.76, 1.0, a_position.y + 0.5);
    vec3 p = vec3(a_position.x * a_inst0.w * taper, a_position.y * a_inst1.x, a_position.z * a_inst0.w * taper);
    vec3 world = a_inst0.xyz + rotY * p;
    v_world = world;
    v_normal = normalize(rotY * a_normal);
    v_local = a_position;
    v_phase = a_inst1.w;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val SLAB_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in vec3 v_local;
in float v_phase;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    vec3 n = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    float r = length(v_local.xz);
    // Carved dark stone center with concentric antique bronze rim ring on the top deck.
    vec3 stone = vec3(0.20, 0.195, 0.185) * (0.88 + 0.18 * sin(r * 12.0 + v_phase));
    vec3 bronze = vec3(0.32, 0.235, 0.15);
    float rimRing = smoothstep(0.72, 0.80, r) * smoothstep(0.4, 0.9, n.y);
    float innerRing = smoothstep(0.06, 0.0, abs(r - 0.42)) * smoothstep(0.4, 0.9, n.y);
    vec3 base = mix(stone, bronze, clamp(rimRing + innerRing * 0.7, 0.0, 1.0));
    base = mix(base, vec3(0.145, 0.18, 0.125), smoothstep(0.55, 0.9, n.y) * (1.0 - rimRing) * 0.28);

    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    vec3 halfVec = normalize(u_lightDir + viewDir);
    float spec = pow(max(dot(n, halfVec), 0.0), 20.0) * (0.08 + 0.35 * rimRing);
    float fresnel = pow(1.0 - max(dot(n, viewDir), 0.0), 3.0) * 0.20;

    vec3 color = base * (diff * vec3(1.06, 0.90, 0.74) + sky * vec3(0.32, 0.38, 0.45));
    color += vec3(0.88, 0.74, 0.56) * spec + vec3(0.20, 0.21, 0.24) * fresnel;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""

        val GEAR_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform float u_time;
out vec3 v_normal;
out vec3 v_world;

void main() {
    // Rotate gearMesh (originally in XY) into horizontal XZ plane and spin smoothly around Y!
    float ang = u_time * a_inst1.z + a_inst1.w;
    float ca = cos(ang), sa = sin(ang);
    vec3 pFlat = vec3(a_position.x, a_position.z, -a_position.y);
    vec3 nFlat = vec3(a_normal.x, a_normal.z, -a_normal.y);
    vec3 pRot = vec3(pFlat.x * ca - pFlat.z * sa, pFlat.y, pFlat.x * sa + pFlat.z * ca);
    vec3 nRot = vec3(nFlat.x * ca - nFlat.z * sa, nFlat.y, nFlat.x * sa + nFlat.z * ca);

    float rad = a_inst0.w * 0.88;
    vec3 world = a_inst0.xyz + vec3(0.0, -a_inst1.x * 0.62, 0.0) + pRot * vec3(rad, 1.05, rad);
    v_world = world;
    v_normal = normalize(nRot);
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val GEAR_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    vec3 n = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    vec3 bronze = mix(vec3(0.32, 0.23, 0.145), vec3(0.17, 0.23, 0.21), 0.3);
    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    vec3 halfVec = normalize(u_lightDir + viewDir);
    float spec = pow(max(dot(n, halfVec), 0.0), 22.0) * 0.42;

    vec3 color = bronze * (diff * vec3(1.06, 0.90, 0.74) + sky * vec3(0.30, 0.36, 0.44)) + vec3(0.90, 0.76, 0.56) * spec;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""

        val CORE_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform float u_time;
out vec3 v_world;
out float v_phase;

void main() {
    float ang = u_time * 1.4 + a_inst1.w;
    float ca = cos(ang), sa = sin(ang);
    vec3 p = vec3(a_position.x * ca - a_position.z * sa, a_position.y, a_position.x * sa + a_position.z * ca);
    vec3 world = a_inst0.xyz + vec3(0.0, -a_inst1.x * 1.15, 0.0) + p * 0.95;
    v_world = world;
    v_phase = a_inst1.w;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val CORE_FRAGMENT = """
in vec3 v_world;
in float v_phase;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    float pulse = 0.80 + 0.26 * sin(u_time * 2.2 + v_phase);
    // Warm ancient amber-crimson levitation core visible through the valley fog.
    vec3 color = vec3(1.55, 0.48, 0.14) * pulse;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 0.32);
    fragColor = vec4(color, 1.0);
}
"""
    }
}
