package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.ancient.colossus.Colossus
import jam.ancient.colossus.Material

/**
 * Draws the surface voxel blocks of the colossus as skinned instances in dark weathered basalt
 * and oxidized bronze, plus fog-piercing dark-red eyes and volumetric eye glare halos.
 */
class ColossusRenderer(private val colossus: Colossus) : Disposable {
    private val mesh = cubeMesh()
    private val shader = shader(VERTEX, FRAGMENT)
    private val eyeQuad = quadMesh()
    private val eyeShader = shader(EYE_VERTEX, EYE_FRAGMENT)

    private val boneMatrices = FloatArray(MAX_BONES * 16)
    private val instanceData = FloatArray(colossus.parts.sumOf { it.cells.size } * FLOATS)
    private val eyePos0 = Vector3()
    private val eyePos1 = Vector3()
    private val eyeMid = Vector3()
    private val headFwd = Vector3()
    private val camRight = Vector3()
    private val camUp = Vector3()
    private val toCam = Vector3()

    var instances = 0
        private set

    init {
        check(colossus.skeleton.bones.size <= MAX_BONES) { "too many bones: ${colossus.skeleton.bones.size}" }
        mesh.enableInstancedRendering(
            true, instanceData.size / FLOATS,
            VertexAttribute(Usage.Generic, 4, "a_inst0"),
            VertexAttribute(Usage.Generic, 4, "a_inst1"),
        )
        rebuild()
    }

    /** Call after changing any voxel part. */
    fun rebuild() {
        var o = 0
        val p = Vector3()
        for (part in colossus.parts) {
            for (z in 0 until part.sz) for (y in 0 until part.sy) for (x in 0 until part.sx) {
                if (!part.isSurface(x, y, z)) continue
                part.center(x, y, z, p)
                instanceData[o] = p.x
                instanceData[o + 1] = p.y
                instanceData[o + 2] = p.z
                instanceData[o + 3] = part.bone.toFloat()
                instanceData[o + 4] = part[x, y, z].toFloat()
                instanceData[o + 5] = ((x * 73856093) xor (y * 19349663) xor (z * 83492791) xor (part.bone * 2654435)).and(0xffff) / 65535f
                // Baked 3D voxel neighborhood ambient occlusion (26 neighbors) for deep joints & recessed cavities.
                var occ = 0
                for (dz in -1..1) for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0 && dz == 0) continue
                    if (part[x + dx, y + dy, z + dz] != Material.EMPTY) occ++
                }
                // Exposed outer corners (~7-12 neighbors) stay bright; deep concavities (~18-24) darken richly.
                val ao = (1.18f - (occ / 26f) * 0.88f).coerceIn(0.28f, 1.0f)
                instanceData[o + 6] = ao
                instanceData[o + 7] = 0f
                o += FLOATS
            }
        }
        instances = o / FLOATS
        mesh.setInstanceData(instanceData, 0, o)
    }

    fun render(camera: Camera, time: Float) {
        val bones = colossus.skeleton.bones
        for ((i, bone) in bones.withIndex()) System.arraycopy(bone.world.`val`, 0, boneMatrices, i * 16, 16)

        colossus.eyeWorldPos(0, eyePos0)
        colossus.eyeWorldPos(1, eyePos1)
        eyeMid.set(eyePos0).add(eyePos1).scl(0.5f)

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        shader.bind()
        shader.setUniformMatrix("u_projView", camera.combined)
        shader.setUniformMatrix4fv("u_bones[0]", boneMatrices, 0, bones.size * 16)
        shader.setUniformf("u_cell", colossus.cell)
        shader.setUniformf("u_time", time)
        shader.setUniformf("u_camPos", camera.position)
        shader.setUniformf("u_lightDir", Atmosphere.lightDir)
        shader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        shader.setUniformf("u_eyeMid", eyeMid)
        mesh.render(shader, GL20.GL_TRIANGLES)
    }

    /** Additive dark-red eye glare halos that burn eerily through the valley fog. */
    fun renderEyeGlow(camera: Camera, time: Float) {
        colossus.eyeWorldPos(0, eyePos0)
        colossus.eyeWorldPos(1, eyePos1)
        colossus.headForward(headFwd)

        toCam.set(camera.position).sub(eyePos0).nor()
        val facing = ((headFwd.dot(toCam) + 0.15f) / 0.55f).coerceIn(0f, 1f)
        if (facing <= 0.01f) return

        camRight.set(camera.direction).crs(camera.up).nor()
        camUp.set(camRight).crs(camera.direction).nor()

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE)

        eyeShader.bind()
        eyeShader.setUniformMatrix("u_projView", camera.combined)
        eyeShader.setUniformf("u_camRight", camRight)
        eyeShader.setUniformf("u_camUp", camUp)
        eyeShader.setUniformf("u_time", time)
        eyeShader.setUniformf("u_facing", facing)

        for (i in 0..1) {
            val pos = if (i == 0) eyePos0 else eyePos1
            // Slight offset toward camera/front so the halo clears the stone socket cleanly.
            val dist = camera.position.dst(pos)
            val size = 3.2f + (dist * 0.045f).coerceIn(0f, 5.5f)
            eyeShader.setUniformf("u_center", pos.x + headFwd.x * 0.35f, pos.y + headFwd.y * 0.35f, pos.z + headFwd.z * 0.35f)
            eyeShader.setUniformf("u_size", size)
            eyeQuad.render(eyeShader, GL20.GL_TRIANGLES)
        }

        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    override fun dispose() {
        mesh.dispose()
        shader.dispose()
        eyeQuad.dispose()
        eyeShader.dispose()
    }

    private companion object {
        const val MAX_BONES = 32
        const val FLOATS = 8

        val VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform mat4 u_bones[$MAX_BONES];
uniform float u_cell;
out vec3 v_normal;
out vec3 v_world;
out vec3 v_local;
flat out vec3 v_mat;

void main() {
    mat4 bone = u_bones[int(a_inst0.w + 0.5)];
    float seed = a_inst1.y;
    float size = u_cell * (0.94 + 0.05 * fract(seed * 7.13));
    vec4 world = bone * vec4(a_inst0.xyz + a_position * size, 1.0);
    v_normal = mat3(bone) * a_normal;
    v_world = world.xyz;
    v_local = a_position;
    v_mat = a_inst1.xyz;
    gl_Position = u_projView * world;
}
"""

        val FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in vec3 v_local;
flat in vec3 v_mat;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform vec3 u_eyeMid;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

float hash(float n) { return fract(sin(n * 91.345) * 43758.5453); }
float hash21(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

float snoise(vec2 p) {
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
    vec3 viewDir = normalize(u_camPos - v_world);
    float material = v_mat.x;
    float seed = v_mat.y;
    float voxelAO = v_mat.z;

    // Local-face procedural stone pitting, hairline fractures, and hammered bronze micro-texture.
    vec2 texUv = (abs(n.y) > 0.6 ? v_local.xz : (abs(n.x) > 0.6 ? v_local.zy : v_local.xy)) * 4.5 + vec2(seed * 19.3, seed * 11.7);
    float grain = snoise(texUv) * 0.65 + snoise(texUv * 2.7 + 4.1) * 0.35;
    float crack = smoothstep(0.04, 0.14, abs(snoise(texUv * 1.4 - 2.3) - 0.5));
    float chisel = 0.92 + 0.08 * sin(texUv.y * 8.0 + grain * 2.5);

    // Weathered dark slate-umber stone, mossy top patina, and rich tarnished bronze/verdigris.
    vec3 darkStone = mix(vec3(0.21, 0.215, 0.23), vec3(0.28, 0.24, 0.19), hash(seed + 1.7));
    vec3 stone = darkStone * (0.72 + 0.36 * hash(seed)) * (0.76 + 0.40 * grain) * chisel;
    stone *= mix(0.55, 1.0, crack);
    // Subtle dark-olive moss growing across upward-facing shoulders, back, and head ledges.
    float moss = smoothstep(0.52, 0.90, n.y) * smoothstep(0.22, 0.78, grain * 0.6 + hash(seed + 9.2) * 0.4);
    stone = mix(stone, vec3(0.15, 0.24, 0.14), moss * 0.68);

    float patinaMask = smoothstep(0.28, 0.80, hash(seed + 3.1) * 0.65 + grain * 0.35);
    vec3 bronze = mix(vec3(0.45, 0.28, 0.13), vec3(0.16, 0.36, 0.30), patinaMask) * (0.82 + 0.30 * grain);
    bool isBronze = material >= ${Material.BRONZE - 0.5f} && material < ${Material.CORE - 0.5f};
    vec3 base = material < ${Material.BRONZE - 0.5f} ? stone : bronze;

    // Deep stone mortar / block bevel darkening + baked 3D voxel ambient occlusion.
    vec3 a = abs(v_local) * 2.0;
    float second = a.x + a.y + a.z - max(a.x, max(a.y, a.z)) - min(a.x, min(a.y, a.z));
    float bevelAO = 1.0 - 0.46 * smoothstep(0.75, 1.0, second);
    float ao = voxelAO * bevelAO;
    base *= bevelAO;

    float diffuse = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 2.8);

    // Metallic Blinn-Phong sheen on oxidized bronze bands vs rough damp stone highlights.
    vec3 halfVec = normalize(u_lightDir + viewDir);
    float specPow = isBronze ? 22.0 : 8.0;
    float specStr = isBronze ? (0.48 * (1.0 - patinaMask * 0.6)) : (0.07 * grain);
    float spec = pow(max(dot(n, halfVec), 0.0), specPow) * specStr;

    vec3 color = base * (diffuse * vec3(1.15, 0.96, 0.78) * (0.55 + 0.45 * voxelAO) + sky * vec3(0.38, 0.44, 0.52) * voxelAO);
    color += vec3(0.95, 0.80, 0.60) * spec * voxelAO;
    // Atmospheric rim highlight so the giant silhouette pops sharply out of the mist.
    color += vec3(0.28, 0.30, 0.34) * rim * (0.45 + 0.55 * sky) * (0.5 + 0.5 * ao);

    // Sinister crimson light spill from the eyes onto the surrounding stone brow and cheekbones.
    vec3 toEye = u_eyeMid - v_world;
    float eyeDist = length(toEye);
    float eyeAtten = 1.0 / (1.0 + eyeDist * eyeDist * 0.22);
    float eyeDot = max(dot(n, toEye / max(eyeDist, 0.001)), 0.0);
    color += vec3(1.05, 0.06, 0.03) * eyeAtten * (0.38 + 0.62 * eyeDot);

    float fogScale = 1.0;
    if (material > ${Material.EYE - 0.5f}) {
        // Dark-red menacing eyes burning right through the fog (triggers crisp red bloom!).
        float pulse = 0.88 + 0.22 * sin(u_time * 1.9 + seed * 3.14);
        color = vec3(2.5, 0.08, 0.03) * pulse;
        fogScale = 0.05;
    } else if (material > ${Material.CORE - 0.5f}) {
        // Smoldering ancient weak-point sigils.
        float pulse = 0.88 + 0.32 * sin(u_time * 2.3 + seed * 6.28);
        color = vec3(1.65, 0.34, 0.07) * pulse;
        fogScale = 0.18;
    }

    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, fogScale);
    fragColor = vec4(color, 1.0);
}
"""

        const val EYE_VERTEX = """
in vec3 a_position;
uniform mat4 u_projView;
uniform vec3 u_center;
uniform vec3 u_camRight;
uniform vec3 u_camUp;
uniform float u_size;
out vec2 v_uv;

void main() {
    v_uv = a_position.xy * 2.0;
    vec3 world = u_center + u_camRight * (a_position.x * u_size * 1.45) + u_camUp * (a_position.y * u_size);
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        const val EYE_FRAGMENT = """
in vec2 v_uv;
uniform float u_time;
uniform float u_facing;
out vec4 fragColor;

void main() {
    float r = length(v_uv);
    if (r > 1.0) discard;
    float pulse = 0.88 + 0.16 * sin(u_time * 2.1);

    // Hot blood-red inner iris + wide dark crimson mist halo + faint horizontal flare streak.
    float core = exp(-r * r * 26.0);
    float halo = exp(-r * r * 4.5) * 0.65;
    float streak = exp(-abs(v_uv.y) * 14.0) * exp(-abs(v_uv.x) * 2.6) * 0.45;

    float intensity = (core + halo + streak) * pulse * u_facing;
    vec3 col = mix(vec3(0.55, 0.02, 0.01), vec3(1.0, 0.22, 0.12), core);
    fragColor = vec4(col, clamp(intensity, 0.0, 1.0));
}
"""
    }
}
