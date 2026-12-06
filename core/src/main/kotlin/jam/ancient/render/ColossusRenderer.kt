package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.RandomXS128
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.ancient.colossus.Colossus
import jam.ancient.colossus.Material
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draws the colossus as organic weathered ancient stonework (overlapping chamfered stone slabs
 * with subtle per-block tilt/jitter and baked 3D voxel AO), draped wind-swaying mossy fur/vines,
 * turning bronze clockwork gears inside its joints, and fog-piercing dark-red eyes + glare halos.
 */
class ColossusRenderer(private val colossus: Colossus) : Disposable {
    private val mesh = weatheredStoneMesh()
    private val shader = shader(VERTEX, FRAGMENT)

    private val furMesh = buildColossusFurMesh()
    private val furShader = shader(FUR_VERTEX, FUR_FRAGMENT)
    private val furData = FloatArray(MAX_FUR * 8)
    private var furCount = 0

    private val gearMesh = gearMesh(12)
    private val gearShader = shader(GEAR_VERTEX, GEAR_FRAGMENT)
    private var gearCount = 0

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
        furMesh.enableInstancedRendering(
            true, MAX_FUR,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // localX, localY, localZ, bone
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // scale, yaw, seed, length
        )
        buildJointGears()
        rebuild()
    }

    /** Places exposed turning ancient bronze gears right inside the colossus' joints & torso. */
    private fun buildJointGears() {
        // Bones order in Colossus: 0=pelvis, 1=spine, 2=chest, 3=head,
        // 4=upperArmL, 5=forearmL, 6=thighL, 7=shinL, 8=footL,
        // 9=upperArmR, 10=forearmR, 11=thighR, 12=shinR, 13=footR
        val specs = arrayOf(
            // bone, lx, ly, lz, radius, speed, axisMode (0=Z face, 1=X side)
            floatArrayOf(1f, 0f, 1.5f, 2.0f, 1.85f, 0.45f, 0f),   // spine front clockwork
            floatArrayOf(1f, 0f, 1.6f, -2.0f, 2.1f, -0.35f, 0f),  // spine back clockwork
            floatArrayOf(2f, 0f, 2.2f, -2.8f, 2.4f, 0.30f, 0f),   // upper back giant gear
            floatArrayOf(4f, 0.4f, -0.1f, 0f, 1.65f, 0.55f, 1f),  // left shoulder gear
            floatArrayOf(9f, -0.4f, -0.1f, 0f, 1.65f, -0.55f, 1f), // right shoulder gear
            floatArrayOf(5f, 0.3f, 0f, 0f, 1.25f, -0.75f, 1f),    // left elbow gear
            floatArrayOf(10f, -0.3f, 0f, 0f, 1.25f, 0.75f, 1f),   // right elbow gear
            floatArrayOf(7f, 0.45f, 0f, 0f, 1.45f, 0.65f, 1f),    // left knee gear
            floatArrayOf(12f, -0.45f, 0f, 0f, 1.45f, -0.65f, 1f), // right knee gear
            floatArrayOf(8f, 0.3f, 0.1f, 0f, 1.05f, -0.85f, 1f),  // left ankle gear
            floatArrayOf(13f, -0.3f, 0.1f, 0f, 1.05f, 0.85f, 1f), // right ankle gear
        )
        gearCount = specs.size.coerceAtMost(colossus.skeleton.bones.size)
        gearMesh.enableInstancedRendering(
            true, specs.size,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // lx, ly, lz, bone
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // radius, speed, axisMode, phase
        )
        val gData = FloatArray(specs.size * 8)
        for ((i, sp) in specs.withIndex()) {
            val bone = sp[0].toInt()
            if (bone >= colossus.skeleton.bones.size) continue
            val o = i * 8
            gData[o] = sp[1]; gData[o + 1] = sp[2]; gData[o + 2] = sp[3]; gData[o + 3] = sp[0]
            gData[o + 4] = sp[4]; gData[o + 5] = sp[5]; gData[o + 6] = sp[6]; gData[o + 7] = i * 1.17f
        }
        gearMesh.setInstanceData(gData, 0, gData.size)
    }

    /** Call after changing any voxel part. */
    fun rebuild() {
        var o = 0
        var fo = 0
        val p = Vector3()
        for (part in colossus.parts) {
            for (z in 0 until part.sz) for (y in 0 until part.sy) for (x in 0 until part.sx) {
                if (!part.isSurface(x, y, z)) continue
                part.center(x, y, z, p)
                val mat = part[x, y, z]
                val seed = ((x * 73856093) xor (y * 19349663) xor (z * 83492791) xor (part.bone * 2654435)).and(0xffff) / 65535f
                instanceData[o] = p.x
                instanceData[o + 1] = p.y
                instanceData[o + 2] = p.z
                instanceData[o + 3] = part.bone.toFloat()
                instanceData[o + 4] = mat.toFloat()
                instanceData[o + 5] = seed

                // Baked 3D voxel neighborhood ambient occlusion (26 neighbors) for deep joints & recessed cavities.
                var occ = 0
                for (dz in -1..1) for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0 && dz == 0) continue
                    if (part[x + dx, y + dy, z + dz] != Material.EMPTY) occ++
                }
                val ao = (1.18f - (occ / 26f) * 0.88f).coerceIn(0.28f, 1.0f)
                instanceData[o + 6] = ao
                instanceData[o + 7] = 0f
                o += FLOATS

                // Grow wind-swaying dark mossy fur / hanging vines on exposed tops, back, shoulders & forearms.
                if (mat != Material.EYE && mat != Material.CORE && fo + 8 <= furData.size) {
                    val topExposed = part[x, y + 1, z] == Material.EMPTY
                    val backExposed = part[x, y, z - 1] == Material.EMPTY
                    val onUpper = part.bone in 1..5 || part.bone == 9 || part.bone == 10
                    val chance = when {
                        topExposed -> 0.58f
                        backExposed && onUpper -> 0.30f
                        onUpper -> 0.10f
                        else -> 0.05f
                    }
                    if (seed < chance) {
                        furData[fo++] = p.x
                        furData[fo++] = p.y + (if (topExposed) part.cell * 0.42f else 0f)
                        furData[fo++] = p.z + (if (backExposed) -part.cell * 0.45f else 0f)
                        furData[fo++] = part.bone.toFloat()
                        furData[fo++] = 0.52f + (seed / chance) * 0.48f
                        furData[fo++] = seed * MathUtils.PI2 * 7f
                        furData[fo++] = seed
                        furData[fo++] = if (topExposed) 0.72f + seed * 0.65f else 0.95f + seed * 0.85f
                    }
                }
            }
        }
        instances = o / FLOATS
        mesh.setInstanceData(instanceData, 0, o)
        furCount = fo / 8
        if (furCount > 0) furMesh.setInstanceData(furData, 0, fo)
    }

    fun render(camera: Camera, time: Float) {
        val bones = colossus.skeleton.bones
        for ((i, bone) in bones.withIndex()) System.arraycopy(bone.world.`val`, 0, boneMatrices, i * 16, 16)

        colossus.eyeWorldPos(0, eyePos0)
        colossus.eyeWorldPos(1, eyePos1)
        eyeMid.set(eyePos0).add(eyePos1).scl(0.5f)

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)

        // 1. Organic weathered stone & bronze blocks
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

        // 2. Exposed turning bronze clockwork gears inside joints & torso
        if (gearCount > 0) {
            gearShader.bind()
            gearShader.setUniformMatrix("u_projView", camera.combined)
            gearShader.setUniformMatrix4fv("u_bones[0]", boneMatrices, 0, bones.size * 16)
            gearShader.setUniformf("u_time", time)
            gearShader.setUniformf("u_camPos", camera.position)
            gearShader.setUniformf("u_lightDir", Atmosphere.lightDir)
            gearShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
            gearMesh.render(gearShader, GL20.GL_TRIANGLES)
        }

        // 3. Wind-swaying mossy fur & hanging ancient vines across shoulders/back/limbs
        if (furCount > 0) {
            Gdx.gl.glDisable(GL20.GL_CULL_FACE)
            furShader.bind()
            furShader.setUniformMatrix("u_projView", camera.combined)
            furShader.setUniformMatrix4fv("u_bones[0]", boneMatrices, 0, bones.size * 16)
            furShader.setUniformf("u_time", time)
            furShader.setUniformf("u_camPos", camera.position)
            furShader.setUniformf("u_wind", Atmosphere.windDir)
            furShader.setUniformf("u_lightDir", Atmosphere.lightDir)
            furShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
            furMesh.render(furShader, GL20.GL_TRIANGLES)
            Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        }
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
        furMesh.dispose()
        furShader.dispose()
        gearMesh.dispose()
        gearShader.dispose()
        eyeQuad.dispose()
        eyeShader.dispose()
    }

    private companion object {
        const val MAX_BONES = 32
        const val FLOATS = 8
        const val MAX_FUR = 2600

        /** 3 drooping tapered mossy fur / vine strands per tuft (pos3, normal3, tipFactor1). */
        fun buildColossusFurMesh(): Mesh {
            val strands = 3
            val segs = 3
            val vPerStrand = segs * 2 + 1
            val tPerStrand = segs * 2 - 1
            val verts = FloatArray(strands * vPerStrand * 7)
            val idx = ShortArray(strands * tPerStrand * 3)
            val rnd = RandomXS128(777L)
            var v = 0
            var ii = 0

            for (s in 0 until strands) {
                val baseV = s * vPerStrand
                val ang = s * (MathUtils.PI2 / strands) + (rnd.nextFloat() - 0.5f) * 0.5f
                val ca = cos(ang); val sa = sin(ang)
                val rx = -sa; val rz = ca
                val spread = 0.25f + rnd.nextFloat() * 0.28f
                val droop = 0.55f + rnd.nextFloat() * 0.50f
                val baseW = 0.14f + rnd.nextFloat() * 0.07f

                for (k in 0 until segs) {
                    val t = k.toFloat() / segs
                    val r = t * spread
                    val y = 0.12f * t - t * t * droop
                    val w = baseW * (1f - t * 0.72f)
                    val cx = ca * r; val cz = sa * r
                    verts[v++] = cx - rx * w; verts[v++] = y; verts[v++] = cz - rz * w
                    verts[v++] = ca * 0.55f; verts[v++] = 0.80f; verts[v++] = sa * 0.55f
                    verts[v++] = t
                    verts[v++] = cx + rx * w; verts[v++] = y; verts[v++] = cz + rz * w
                    verts[v++] = ca * 0.55f; verts[v++] = 0.80f; verts[v++] = sa * 0.55f
                    verts[v++] = t
                }
                verts[v++] = ca * spread; verts[v++] = 0.12f - droop; verts[v++] = sa * spread
                verts[v++] = ca * 0.45f; verts[v++] = 0.85f; verts[v++] = sa * 0.45f
                verts[v++] = 1f

                for (k in 0 until segs - 1) {
                    val a = (baseV + k * 2).toShort()
                    val b = (a + 1).toShort()
                    val c = (a + 2).toShort()
                    val d = (a + 3).toShort()
                    idx[ii++] = a; idx[ii++] = b; idx[ii++] = c
                    idx[ii++] = b; idx[ii++] = d; idx[ii++] = c
                }
                val topL = (baseV + (segs - 1) * 2).toShort()
                idx[ii++] = topL; idx[ii++] = (topL + 1).toShort(); idx[ii++] = (topL + 2).toShort()
            }

            return Mesh(
                true, strands * vPerStrand, idx.size,
                VertexAttribute.Position(),
                VertexAttribute.Normal(),
                VertexAttribute(Usage.Generic, 1, "a_tip"),
            ).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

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

mat3 smallRot(float rx, float ry, float rz) {
    float cx = cos(rx), sx = sin(rx);
    float cy = cos(ry), sy = sin(ry);
    float cz = cos(rz), sz = sin(rz);
    return mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy) *
           mat3(1.0, 0.0, 0.0, 0.0, cx, -sx, 0.0, sx, cx) *
           mat3(cz, -sz, 0.0, sz, cz, 0.0, 0.0, 0.0, 1.0);
}

void main() {
    mat4 bone = u_bones[int(a_inst0.w + 0.5)];
    float mat = a_inst1.x;
    float seed = a_inst1.y;

    // Keep eyes and glowing cores sharp; overlap & organically jitter stone/bronze slabs to erase grid staircases.
    bool isEmissive = mat > ${Material.CORE - 0.5f};
    float h1 = fract(seed * 13.71);
    float h2 = fract(seed * 29.13);
    float h3 = fract(seed * 47.37);

    float jitterAmt = isEmissive ? 0.0 : 1.0;
    mat3 organicRot = smallRot(
        (h1 - 0.5) * 0.28 * jitterAmt,
        (h2 - 0.5) * 0.34 * jitterAmt,
        (h3 - 0.5) * 0.28 * jitterAmt
    );
    vec3 slabScale = isEmissive
        ? vec3(u_cell * 0.96)
        : u_cell * vec3(1.14 + 0.24 * h1, 1.12 + 0.24 * h2, 1.14 + 0.24 * h3);
    vec3 offsetJitter = (vec3(h1, h2, h3) - 0.5) * (u_cell * 0.18 * jitterAmt);

    vec3 localPos = a_inst0.xyz + offsetJitter + organicRot * (a_position * slabScale);
    vec4 world = bone * vec4(localPos, 1.0);
    v_normal = normalize(mat3(bone) * (organicRot * a_normal));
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

    vec2 texUv = (abs(n.y) > 0.6 ? v_local.xz : (abs(n.x) > 0.6 ? v_local.zy : v_local.xy)) * 4.5 + vec2(seed * 19.3, seed * 11.7);
    float grain = snoise(texUv) * 0.65 + snoise(texUv * 2.7 + 4.1) * 0.35;
    float crack = smoothstep(0.04, 0.14, abs(snoise(texUv * 1.4 - 2.3) - 0.5));
    float chisel = 0.92 + 0.08 * sin(texUv.y * 8.0 + grain * 2.5);

    vec3 darkStone = mix(vec3(0.19, 0.195, 0.205), vec3(0.225, 0.205, 0.18), hash(seed + 1.7));
    vec3 stone = darkStone * (0.76 + 0.32 * hash(seed)) * (0.80 + 0.34 * grain) * chisel;
    stone *= mix(0.62, 1.0, crack);
    float moss = smoothstep(0.48, 0.88, n.y) * smoothstep(0.20, 0.76, grain * 0.6 + hash(seed + 9.2) * 0.4);
    stone = mix(stone, vec3(0.14, 0.18, 0.125), moss * 0.68);

    float patinaMask = smoothstep(0.28, 0.80, hash(seed + 3.1) * 0.65 + grain * 0.35);
    vec3 bronze = mix(vec3(0.30, 0.22, 0.145), vec3(0.165, 0.235, 0.21), patinaMask) * (0.84 + 0.26 * grain);
    bool isBronze = material >= ${Material.BRONZE - 0.5f} && material < ${Material.CORE - 0.5f};
    vec3 base = material < ${Material.BRONZE - 0.5f} ? stone : bronze;

    // Gentle organic stone crevice darkening + baked 3D voxel AO.
    vec3 a = abs(v_local) * 2.0;
    float second = a.x + a.y + a.z - max(a.x, max(a.y, a.z)) - min(a.x, min(a.y, a.z));
    float bevelAO = 1.0 - 0.32 * smoothstep(0.80, 1.0, second);
    float ao = voxelAO * bevelAO;
    base *= bevelAO;

    float diffuse = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 2.8);

    vec3 halfVec = normalize(u_lightDir + viewDir);
    float specPow = isBronze ? 22.0 : 8.0;
    float specStr = isBronze ? (0.48 * (1.0 - patinaMask * 0.6)) : (0.06 * grain);
    float spec = pow(max(dot(n, halfVec), 0.0), specPow) * specStr;

    vec3 color = base * (diffuse * vec3(1.10, 0.92, 0.74) * (0.52 + 0.48 * voxelAO) + sky * vec3(0.32, 0.38, 0.46) * voxelAO);
    color += vec3(0.95, 0.80, 0.60) * spec * voxelAO;
    color += vec3(0.26, 0.28, 0.32) * rim * (0.45 + 0.55 * sky) * (0.5 + 0.5 * ao);

    vec3 toEye = u_eyeMid - v_world;
    float eyeDist = length(toEye);
    float eyeAtten = 1.0 / (1.0 + eyeDist * eyeDist * 0.22);
    float eyeDot = max(dot(n, toEye / max(eyeDist, 0.001)), 0.0);
    color += vec3(1.10, 0.06, 0.03) * eyeAtten * (0.38 + 0.62 * eyeDot);

    float fogScale = 1.0;
    if (material > ${Material.EYE - 0.5f}) {
        float pulse = 0.88 + 0.22 * sin(u_time * 1.9 + seed * 3.14);
        color = vec3(2.6, 0.08, 0.03) * pulse;
        fogScale = 0.05;
    } else if (material > ${Material.CORE - 0.5f}) {
        float pulse = 0.88 + 0.32 * sin(u_time * 2.3 + seed * 6.28);
        color = vec3(1.65, 0.34, 0.07) * pulse;
        fogScale = 0.18;
    }

    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, fogScale);
    fragColor = vec4(color, 1.0);
}
"""

        val GEAR_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform mat4 u_bones[$MAX_BONES];
uniform float u_time;
out vec3 v_normal;
out vec3 v_world;
out float v_phase;

void main() {
    mat4 bone = u_bones[int(a_inst0.w + 0.5)];
    float rad = a_inst1.x;
    float ang = u_time * a_inst1.y + a_inst1.w;
    float ca = cos(ang), sa = sin(ang);
    // Spin gear in XY plane around Z axle, optionally flip 90 deg to X axle for shoulder/knee side gears.
    vec3 p = vec3(a_position.x * ca - a_position.y * sa, a_position.x * sa + a_position.y * ca, a_position.z);
    vec3 n = vec3(a_normal.x * ca - a_normal.y * sa, a_normal.x * sa + a_normal.y * ca, a_normal.z);
    if (a_inst1.z > 0.5) {
        p = vec3(p.z, p.y, -p.x);
        n = vec3(n.z, n.y, -n.x);
    }
    vec4 world = bone * vec4(a_inst0.xyz + p * rad, 1.0);
    v_world = world.xyz;
    v_normal = normalize(mat3(bone) * n);
    v_phase = a_inst1.w;
    gl_Position = u_projView * world;
}
"""

        val GEAR_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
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
    vec3 bronze = mix(vec3(0.30, 0.22, 0.145), vec3(0.165, 0.23, 0.205), 0.32 + 0.25 * sin(v_world.y * 1.4 + v_phase));
    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    vec3 halfVec = normalize(u_lightDir + viewDir);
    float spec = pow(max(dot(n, halfVec), 0.0), 26.0) * 0.55;

    vec3 color = bronze * (diff * vec3(1.12, 0.94, 0.74) + sky * vec3(0.32, 0.38, 0.46)) + vec3(0.95, 0.80, 0.58) * spec;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""

        val FUR_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in float a_tip;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform mat4 u_bones[$MAX_BONES];
uniform vec3 u_wind;
uniform float u_time;
out vec3 v_normal;
out vec3 v_world;
out float v_tip;
out float v_seed;

void main() {
    mat4 bone = u_bones[int(a_inst0.w + 0.5)];
    float yaw = a_inst1.y;
    float cy = cos(yaw), sy = sin(yaw);
    mat3 rotY = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy);

    vec3 local = rotY * (a_position * vec3(a_inst1.x, a_inst1.w, a_inst1.x));
    vec4 world = bone * vec4(a_inst0.xyz + local, 1.0);

    // Wind flutter rippling through the colossus' shaggy mossy fur and hanging vines.
    float flutter = sin(u_time * 3.4 + world.x * 0.5 + world.y * 0.4 + a_inst1.z * 6.28)
        + 0.45 * cos(u_time * 6.8 + world.z * 0.7);
    world.xyz += u_wind * (a_tip * a_tip * (0.28 + 0.18 * flutter));

    v_world = world.xyz;
    v_normal = normalize(mat3(bone) * (rotY * a_normal));
    v_tip = a_tip;
    v_seed = a_inst1.z;
    gl_Position = u_projView * world;
}
"""

        val FUR_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in float v_tip;
in float v_seed;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    // Dark shaggy ancient fur & hanging moss (darker roots, olive-ochre windswept tips).
    vec3 rootCol = vec3(0.08, 0.088, 0.075);
    vec3 mossTip = mix(vec3(0.145, 0.18, 0.125), vec3(0.20, 0.185, 0.135), fract(v_seed * 9.3));
    vec3 base = mix(rootCol, mossTip, v_tip);

    vec3 n = normalize(gl_FrontFacing ? v_normal : -v_normal);
    float diff = max(dot(n, u_lightDir) * 0.65 + 0.35, 0.0);
    vec3 viewDir = normalize(v_world - u_camPos);
    float rim = pow(max(dot(viewDir, u_lightDir), 0.0), 3.0) * v_tip * 0.45;

    vec3 color = base * (diff * vec3(1.08, 0.90, 0.72) + vec3(0.28, 0.34, 0.40)) + vec3(0.35, 0.28, 0.18) * rim;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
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
