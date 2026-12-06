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
 * Draws the towering fortress-colossus using two distinct instanced surface layers:
 * 1. Sculpted organic rocks (`organicRockMesh`) for all craggy stone anatomy (zero Minecraft cubes!)
 * 2. Flat beveled stone-bronze slabs (`weatheredStoneMesh`) for walkable platform terraces, eyes & head sigil
 * Plus wind-swaying mossy fur/vines, turning bronze joint gears, and fog-piercing dark-red eyes.
 */
class ColossusRenderer(private val colossus: Colossus) : Disposable {
    private val rockMesh = organicRockMesh()
    private val ledgeMesh = weatheredStoneMesh()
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
    private val hitPosUniform = FloatArray(Colossus.MAX_HITS * 4)
    private val hitDirUniform = FloatArray(Colossus.MAX_HITS * 4)
    private val maxCells = colossus.parts.sumOf { it.cells.size }
    private val rockData = FloatArray(maxCells * FLOATS)
    private val ledgeData = FloatArray(maxCells * FLOATS)
    private var rockCount = 0
    private var ledgeCount = 0

    private val eyePos0 = Vector3()
    private val eyePos1 = Vector3()
    private val eyeMid = Vector3()
    private val headFwd = Vector3()
    private val camRight = Vector3()
    private val camUp = Vector3()
    private val toCam = Vector3()

    val instances: Int get() = rockCount + ledgeCount

    init {
        check(colossus.skeleton.bones.size <= MAX_BONES) { "too many bones: ${colossus.skeleton.bones.size}" }
        rockMesh.enableInstancedRendering(
            true, maxCells,
            VertexAttribute(Usage.Generic, 4, "a_inst0"),
            VertexAttribute(Usage.Generic, 4, "a_inst1"),
        )
        ledgeMesh.enableInstancedRendering(
            true, maxCells,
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

    /** Places huge exposed turning bronze clockwork gears inside the ~64m colossus' joints & torso. */
    private fun buildJointGears() {
        val specs = arrayOf(
            // bone, lx, ly, lz, radius, speed, axisMode (0=Z face, 1=X side)
            floatArrayOf(1f, 0f, 4.0f, 5.0f, 4.5f, 0.28f, 0f),     // spine front clockwork
            floatArrayOf(1f, 0f, 4.2f, -5.0f, 5.0f, -0.24f, 0f),   // spine back clockwork
            floatArrayOf(2f, 0f, 5.8f, -6.8f, 5.8f, 0.19f, 0f),    // upper back giant gear
            floatArrayOf(4f, 1.3f, -0.3f, 0f, 4.1f, 0.32f, 1f),    // left shoulder gear
            floatArrayOf(9f, -1.3f, -0.3f, 0f, 4.1f, -0.32f, 1f),  // right shoulder gear
            floatArrayOf(5f, 1.1f, 0f, 0f, 3.0f, -0.44f, 1f),      // left elbow gear
            floatArrayOf(10f, -1.1f, 0f, 0f, 3.0f, 0.44f, 1f),     // right elbow gear
            floatArrayOf(7f, 1.4f, 0f, 0f, 3.6f, 0.38f, 1f),       // left knee gear
            floatArrayOf(12f, -1.4f, 0f, 0f, 3.6f, -0.38f, 1f),    // right knee gear
            floatArrayOf(8f, 1.1f, 0.3f, 0f, 2.7f, -0.50f, 1f),    // left ankle gear
            floatArrayOf(13f, -1.1f, 0.3f, 0f, 2.7f, 0.50f, 1f),   // right ankle gear
        )
        gearCount = specs.size
        gearMesh.enableInstancedRendering(
            true, specs.size,
            VertexAttribute(Usage.Generic, 4, "a_inst0"),
            VertexAttribute(Usage.Generic, 4, "a_inst1"),
        )
        val gData = FloatArray(specs.size * 8)
        for ((i, sp) in specs.withIndex()) {
            val o = i * 8
            gData[o] = sp[1]; gData[o + 1] = sp[2]; gData[o + 2] = sp[3]; gData[o + 3] = sp[0]
            gData[o + 4] = sp[4]; gData[o + 5] = sp[5]; gData[o + 6] = sp[6]; gData[o + 7] = i * 1.17f
        }
        gearMesh.setInstanceData(gData, 0, gData.size)
    }

    /** Call after changing any voxel part. */
    fun rebuild() {
        var ro = 0
        var lo = 0
        var fo = 0
        val p = Vector3()
        for (part in colossus.parts) {
            for (z in 0 until part.sz) for (y in 0 until part.sy) for (x in 0 until part.sx) {
                if (!part.isSurface(x, y, z)) continue
                part.center(x, y, z, p)
                val mat = part[x, y, z]
                val seed = ((x * 73856093) xor (y * 19349663) xor (z * 83492791) xor (part.bone * 2654435)).and(0xffff) / 65535f

                // Baked 3D voxel neighborhood ambient occlusion (26 neighbors) for deep joints & cavities.
                var occ = 0
                for (dz in -1..1) for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0 && dz == 0) continue
                    if (part[x + dx, y + dy, z + dz] != Material.EMPTY) occ++
                }
                val ao = (1.18f - (occ / 26f) * 0.88f).coerceIn(0.26f, 1.0f)

                if (mat == Material.STONE) {
                    rockData[ro++] = p.x
                    rockData[ro++] = p.y
                    rockData[ro++] = p.z
                    rockData[ro++] = part.bone.toFloat()
                    rockData[ro++] = mat.toFloat()
                    rockData[ro++] = seed
                    rockData[ro++] = ao
                    rockData[ro++] = 1f // rockMode = organic rock crag
                } else {
                    ledgeData[lo++] = p.x
                    ledgeData[lo++] = p.y
                    ledgeData[lo++] = p.z
                    ledgeData[lo++] = part.bone.toFloat()
                    ledgeData[lo++] = mat.toFloat()
                    ledgeData[lo++] = seed
                    ledgeData[lo++] = ao
                    ledgeData[lo++] = 0f // ledgeMode = crisp flat platform / eye / core
                }

                // Grow wind-swaying dark mossy fur & hanging vines only on upper body (shoulders, back, chest, arms).
                val onUpperBody = part.bone in 1..5 || part.bone == 9 || part.bone == 10
                if (mat == Material.STONE && onUpperBody && fo + 8 <= furData.size) {
                    val topExposed = part[x, y + 1, z] == Material.EMPTY
                    val backExposed = part[x, y, z - 1] == Material.EMPTY
                    val chance = when {
                        topExposed -> 0.45f
                        backExposed -> 0.24f
                        else -> 0.06f
                    }
                    if (seed < chance) {
                        furData[fo++] = p.x
                        furData[fo++] = p.y + (if (topExposed) part.cell * 0.45f else 0f)
                        furData[fo++] = p.z + (if (backExposed) -part.cell * 0.45f else 0f)
                        furData[fo++] = part.bone.toFloat()
                        furData[fo++] = 0.72f + (seed / chance) * 0.60f
                        furData[fo++] = seed * MathUtils.PI2 * 7f
                        furData[fo++] = seed
                        furData[fo++] = if (topExposed) 1.05f + seed * 0.90f else 1.30f + seed * 1.10f
                    }
                }
            }
        }
        rockCount = ro / FLOATS
        ledgeCount = lo / FLOATS
        furCount = fo / 8
        if (rockCount > 0) rockMesh.setInstanceData(rockData, 0, ro)
        if (ledgeCount > 0) ledgeMesh.setInstanceData(ledgeData, 0, lo)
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

        for (i in 0 until Colossus.MAX_HITS) {
            val o = i * 4
            hitPosUniform[o] = colossus.hitPos[i].x
            hitPosUniform[o + 1] = colossus.hitPos[i].y
            hitPosUniform[o + 2] = colossus.hitPos[i].z
            hitPosUniform[o + 3] = colossus.hitAge[i]
            hitDirUniform[o] = colossus.hitDir[i].x
            hitDirUniform[o + 1] = colossus.hitDir[i].y
            hitDirUniform[o + 2] = colossus.hitDir[i].z
            hitDirUniform[o + 3] = colossus.hitStrength[i]
        }

        // 1. Sculpted organic rock anatomy + flat bronze platform terraces & glowing weak point
        shader.bind()
        shader.setUniformMatrix("u_projView", camera.combined)
        shader.setUniformMatrix4fv("u_bones[0]", boneMatrices, 0, bones.size * 16)
        shader.setUniformf("u_cell", colossus.cell)
        shader.setUniformf("u_time", time)
        shader.setUniformf("u_gaitPhase", colossus.gaitPhase)
        shader.setUniformf("u_stepInfo", colossus.stepOrigin.x, colossus.stepOrigin.y, colossus.stepOrigin.z, colossus.stepAge)
        shader.setUniformf("u_stepStrength", colossus.stepStrength)
        shader.setUniform4fv("u_hitPos[0]", hitPosUniform, 0, hitPosUniform.size)
        shader.setUniform4fv("u_hitDir[0]", hitDirUniform, 0, hitDirUniform.size)
        shader.setUniformf("u_camPos", camera.position)
        shader.setUniformf("u_lightDir", Atmosphere.lightDir)
        shader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        shader.setUniformf("u_eyeMid", eyeMid)
        if (rockCount > 0) rockMesh.render(shader, GL20.GL_TRIANGLES)
        if (ledgeCount > 0) ledgeMesh.render(shader, GL20.GL_TRIANGLES)

        // 2. Exposed turning bronze clockwork gears inside joints & torso
        if (gearCount > 0) {
            gearShader.bind()
            gearShader.setUniformMatrix("u_projView", camera.combined)
            gearShader.setUniformMatrix4fv("u_bones[0]", boneMatrices, 0, bones.size * 16)
            gearShader.setUniformf("u_time", time)
            gearShader.setUniformf("u_stepInfo", colossus.stepOrigin.x, colossus.stepOrigin.y, colossus.stepOrigin.z, colossus.stepAge)
            gearShader.setUniformf("u_stepStrength", colossus.stepStrength)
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
            furShader.setUniformf("u_stepInfo", colossus.stepOrigin.x, colossus.stepOrigin.y, colossus.stepOrigin.z, colossus.stepAge)
            furShader.setUniformf("u_stepStrength", colossus.stepStrength)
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
            // Keep each eye halo tight enough that both dark-red eyes stay sharply distinct even from far away.
            val size = 2.6f + (dist * 0.024f).coerceIn(0f, 3.8f)
            eyeShader.setUniformf("u_center", pos.x + headFwd.x * 0.55f, pos.y + headFwd.y * 0.55f, pos.z + headFwd.z * 0.55f)
            eyeShader.setUniformf("u_size", size)
            eyeQuad.render(eyeShader, GL20.GL_TRIANGLES)
        }

        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    override fun dispose() {
        rockMesh.dispose()
        ledgeMesh.dispose()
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
        const val MAX_FUR = 3200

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
uniform float u_time;
uniform float u_gaitPhase;
uniform vec4 u_stepInfo;
uniform float u_stepStrength;
uniform vec4 u_hitPos[${Colossus.MAX_HITS}];
uniform vec4 u_hitDir[${Colossus.MAX_HITS}];
out vec3 v_normal;
out vec3 v_world;
out vec3 v_local;
out float v_energy;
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
    mat3 boneRot = mat3(bone);
    float seed = a_inst1.y;
    bool isRock = a_inst1.w > 0.5;

    float h1 = fract(seed * 13.71);
    float h2 = fract(seed * 29.13);
    float h3 = fract(seed * 47.37);

    // Snug overlapping organic rocks so close-up anatomy reads as solid living craggy cliff, not loose pebbles.
    mat3 rot = isRock
        ? smallRot(h1 * 6.28, h2 * 6.28, h3 * 6.28)
        : smallRot((h1 - 0.5) * 0.04, (h2 - 0.5) * 0.05, (h3 - 0.5) * 0.04);
    vec3 scale = isRock
        ? u_cell * vec3(1.14 + 0.18 * h1, 1.14 + 0.18 * h2, 1.14 + 0.18 * h3)
        : vec3(u_cell * 1.03, u_cell * 0.98, u_cell * 1.03);
    vec3 jitter = isRock
        ? (vec3(h1, h2, h3) - 0.5) * (u_cell * 0.12)
        : vec3(0.0);

    vec3 worldCenter = (bone * vec4(a_inst0.xyz, 1.0)).xyz;
    vec3 boneRadial = normalize(boneRot * vec3(a_inst0.x, a_inst0.y * 0.12, a_inst0.z) + vec3(0.0001, 0.02, 0.0));
    vec3 randDir = normalize(vec3(h1 - 0.5, h2 - 0.42, h3 - 0.5) + vec3(0.001));
    // Ledges/rings shift coherently with the bone's tectonic swell; loose rocks add gentle organic variance.
    vec3 spreadDir = normalize(mix(boneRadial, randDir, isRock ? 0.34 : 0.08));

    // 1. Slow monumental gait-synced breathing: the giant's stone plates slowly expand & settle with each stride.
    float strideBreath = 0.5 + 0.5 * sin(u_gaitPhase * 2.0 - worldCenter.y * 0.065);
    float slowDrift = sin(u_time * 0.85 + worldCenter.y * 0.11 + worldCenter.x * 0.07 + seed * 1.4);
    float baseSwell = (0.09 * strideBreath + 0.045 * slowDrift) * (isRock ? 1.0 : 0.72);
    vec3 disp = spreadDir * baseSwell;
    float energy = 0.0;
    float tumble = 0.0;

    // 2. Slow, heavy tectonic footstep swell: no fast buzzing — stones & ledges smoothly part like
    // breathing rock plates as weight ripples up from the planted foot, then drift slowly back together.
    float stepAge = u_stepInfo.w;
    if (stepAge < 3.4 && u_stepStrength > 0.001) {
        float dStep = length(worldCenter - u_stepInfo.xyz);
        float waveFront = stepAge * 16.5;
        float waveDelta = dStep - waveFront;
        // Wide, stately traveling swell + smooth lingering gravitational compression
        float waveBell = exp(-waveDelta * waveDelta * 0.0045) * exp(-stepAge * 0.55);
        float weightHeave = sin(min(stepAge * 2.2, 3.14159)) * exp(-stepAge * 0.95) / (1.0 + dStep * 0.032);
        // Smooth organic modulation across space so adjacent blocks & bronze ledges heave together naturally.
        float organicMod = 0.78 + 0.22 * sin(worldCenter.x * 0.22 + worldCenter.y * 0.18 + u_time * 1.6 + seed * 1.2);
        float structScale = isRock ? 1.0 : 0.82;
        float stepAmp = (waveBell * 0.72 + weightHeave * 0.44) * u_stepStrength * organicMod * structScale;
        disp += spreadDir * stepAmp;
        disp.y -= stepAmp * 0.16 * exp(-stepAge * 1.4); // slight heavy downward sag before rising back
        energy += clamp(stepAmp * 0.30, 0.0, 0.24);
        tumble += stepAmp * (isRock ? 0.36 : 0.08);
    }

    // 3. Invulnerable body deflection ripples: slashing the colossus parts nearby stones heavily outward
    // in a slow magnetic swell before pulling them inexorably back into place!
    for (int k = 0; k < ${Colossus.MAX_HITS}; k++) {
        float hAge = u_hitPos[k].w;
        float hStr = u_hitDir[k].w;
        if (hAge < 1.85 && hStr > 0.001) {
            vec3 fromHit = worldCenter - u_hitPos[k].xyz;
            float hDist = length(fromHit);
            float falloff = exp(-hDist * hDist / 56.0);
            float localT = max(0.0, hAge - hDist * 0.022);
            float burst = 1.0 - exp(-localT * 14.0);
            float reform = exp(-localT * 1.95) * (0.92 + 0.08 * cos(localT * 7.5));
            float hitAmp = burst * reform * falloff * hStr * (isRock ? 2.45 : 1.35);
            vec3 radialOut = normalize(fromHit + randDir * (isRock ? 0.75 : 0.25) + u_hitDir[k].xyz * 0.65);
            vec3 hitDir = normalize(mix(radialOut, u_hitDir[k].xyz, 0.40));
            disp += hitDir * hitAmp;
            energy += clamp(hitAmp * 0.30, 0.0, 0.60);
            tumble += hitAmp * (isRock ? 0.75 : 0.16);
        }
    }

    if (tumble > 0.002) {
        float tc = min(tumble, 1.45);
        rot = smallRot(tc * (h1 - 0.5) * 1.5, tc * (h2 - 0.5) * 1.5, tc * (h3 - 0.5) * 1.5) * rot;
    }

    vec3 localPos = a_inst0.xyz + jitter + rot * (a_position * scale);
    vec4 world = bone * vec4(localPos, 1.0);
    world.xyz += disp;

    v_normal = normalize(boneRot * (rot * a_normal));
    v_world = world.xyz;
    v_local = a_position;
    v_energy = energy;
    v_mat = a_inst1.xyz;
    gl_Position = u_projView * world;
}
"""

        val FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in vec3 v_local;
in float v_energy;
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
    vec3 toCam = u_camPos - v_world;
    float camDist = length(toCam);
    vec3 viewDir = toCam / max(camDist, 0.0001);
    float detailFade = 1.0 - smoothstep(22.0, 95.0, camDist);
    float material = v_mat.x;
    float seed = v_mat.y;
    float voxelAO = v_mat.z;

    vec2 uvA = v_local.xy * 3.2 + vec2(seed * 17.3, seed * 11.1);
    vec2 uvB = v_local.zy * 3.2 + vec2(seed * 23.7, seed * 7.9);
    float grain = 0.5 * (snoise(uvA) + snoise(uvB));
    float fineMod = mix(1.0, 0.84 + 0.30 * grain, detailFade);

    vec3 darkStone = mix(vec3(0.185, 0.19, 0.20), vec3(0.22, 0.20, 0.175), hash(seed + 1.7));
    vec3 stone = darkStone * (0.80 + 0.26 * hash(seed)) * fineMod;
    float moss = smoothstep(0.48, 0.88, n.y) * smoothstep(0.22, 0.78, grain * 0.55 + hash(seed + 9.2) * 0.45);
    stone = mix(stone, vec3(0.14, 0.18, 0.125), moss * 0.68);

    // Ancient tarnished bronze terraces stand out subtly as clear walkable platforming ledges.
    float patinaMask = smoothstep(0.28, 0.82, hash(seed + 3.1) * 0.65 + grain * 0.35);
    vec3 bronze = mix(vec3(0.32, 0.235, 0.155), vec3(0.17, 0.24, 0.215), patinaMask) * fineMod;
    bool isBronze = material >= ${Material.BRONZE - 0.5f} && material < ${Material.CORE - 0.5f};
    vec3 base = material < ${Material.BRONZE - 0.5f} ? stone : bronze;

    float diffuse = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 2.8);

    vec3 halfVec = normalize(u_lightDir + viewDir);
    float specPow = isBronze ? 22.0 : 8.0;
    float specStr = isBronze ? (0.42 * (1.0 - patinaMask * 0.6)) : (0.05 * grain);
    float spec = pow(max(dot(n, halfVec), 0.0), specPow) * specStr;

    vec3 color = base * (diffuse * vec3(1.06, 0.90, 0.74) * (0.48 + 0.52 * voxelAO) + sky * vec3(0.32, 0.37, 0.44) * voxelAO);
    color += vec3(0.90, 0.76, 0.58) * spec * voxelAO;
    color += vec3(0.24, 0.26, 0.30) * rim * (0.45 + 0.55 * sky) * (0.5 + 0.5 * voxelAO);

    vec3 toEye = u_eyeMid - v_world;
    float eyeDist = length(toEye);
    float eyeAtten = 1.0 / (1.0 + eyeDist * eyeDist * 0.12);
    float eyeDot = max(dot(n, toEye / max(eyeDist, 0.001)), 0.0);
    color += vec3(1.15, 0.06, 0.03) * eyeAtten * (0.38 + 0.62 * eyeDot);

    // Subtle dark-ember rim glint in the crevices as stones momentarily spread apart and magnetically rejoin.
    if (v_energy > 0.01) {
        float seamMask = 0.14 + 0.72 * rim * rim + 0.35 * (1.0 - voxelAO);
        color += vec3(0.82, 0.24, 0.08) * v_energy * seamMask * 0.55;
    }

    float fogScale = 1.0;
    if (material > ${Material.EYE - 0.5f}) {
        float pulse = 0.88 + 0.22 * sin(u_time * 1.9 + seed * 3.14);
        color = vec3(2.8, 0.08, 0.03) * pulse;
        fogScale = 0.05;
    } else if (material > ${Material.CORE - 0.5f}) {
        // Glowing head sanctum weak-point sigil!
        float pulse = 0.85 + 0.35 * sin(u_time * 2.4 + seed * 6.28);
        color = vec3(2.2, 0.24, 0.07) * pulse;
        fogScale = 0.14;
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
uniform vec4 u_stepInfo;
uniform float u_stepStrength;
out vec3 v_normal;
out vec3 v_world;
out float v_phase;

void main() {
    mat4 bone = u_bones[int(a_inst0.w + 0.5)];
    float rad = a_inst1.x;
    float ang = u_time * a_inst1.y + a_inst1.w;
    float ca = cos(ang), sa = sin(ang);
    vec3 p = vec3(a_position.x * ca - a_position.y * sa, a_position.x * sa + a_position.y * ca, a_position.z);
    vec3 n = vec3(a_normal.x * ca - a_normal.y * sa, a_normal.x * sa + a_normal.y * ca, a_normal.z);
    if (a_inst1.z > 0.5) {
        p = vec3(p.z, p.y, -p.x);
        n = vec3(n.z, n.y, -n.x);
    }
    vec4 world = bone * vec4(a_inst0.xyz + p * rad, 1.0);
    float stepAge = u_stepInfo.w;
    if (stepAge < 3.4 && u_stepStrength > 0.001) {
        float dStep = length(world.xyz - u_stepInfo.xyz);
        float wd = dStep - stepAge * 16.5;
        float swell = exp(-wd * wd * 0.0045) * exp(-stepAge * 0.55) * u_stepStrength;
        vec3 outDir = normalize(mat3(bone) * vec3(a_inst0.x, 0.05, a_inst0.z) + vec3(0.001, 0.01, 0.0));
        world.xyz += outDir * (swell * 0.45);
    }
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
    float spec = pow(max(dot(n, halfVec), 0.0), 26.0) * 0.45;

    vec3 color = bronze * (diff * vec3(1.08, 0.90, 0.72) + sky * vec3(0.32, 0.38, 0.45)) + vec3(0.90, 0.76, 0.56) * spec;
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
uniform vec4 u_stepInfo;
uniform float u_stepStrength;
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

    float flutter = sin(u_time * 3.4 + world.x * 0.5 + world.y * 0.4 + a_inst1.z * 6.28)
        + 0.45 * cos(u_time * 6.8 + world.z * 0.7);
    world.xyz += u_wind * (a_tip * a_tip * (0.34 + 0.22 * flutter));

    float stepAge = u_stepInfo.w;
    if (stepAge < 3.4 && u_stepStrength > 0.001) {
        float dStep = length(world.xyz - u_stepInfo.xyz);
        float wd = dStep - stepAge * 16.5;
        float swell = exp(-wd * wd * 0.0045) * exp(-stepAge * 0.55) * u_stepStrength;
        vec3 outDir = normalize(mat3(bone) * vec3(a_inst0.x, 0.1, a_inst0.z) + vec3(0.001, 0.02, 0.0));
        world.xyz += outDir * (swell * 0.65) + vec3(0.0, -swell * 0.18 * a_tip, 0.0);
    }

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
    vec3 rootCol = vec3(0.065, 0.075, 0.062);
    vec3 mossTip = mix(vec3(0.12, 0.155, 0.105), vec3(0.16, 0.15, 0.11), fract(v_seed * 9.3));
    vec3 base = mix(rootCol, mossTip, v_tip);

    vec3 n = normalize(gl_FrontFacing ? v_normal : -v_normal);
    float diff = max(dot(n, u_lightDir) * 0.65 + 0.35, 0.0);
    vec3 viewDir = normalize(v_world - u_camPos);
    float rim = pow(max(dot(viewDir, u_lightDir), 0.0), 3.5) * v_tip * 0.25;

    vec3 color = base * (diff * vec3(1.02, 0.86, 0.70) + vec3(0.26, 0.31, 0.37)) + vec3(0.24, 0.20, 0.14) * rim;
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

    float core = exp(-r * r * 38.0);
    float halo = exp(-r * r * 7.5) * 0.52;
    float streak = exp(-abs(v_uv.y) * 18.0) * exp(-abs(v_uv.x) * 3.6) * 0.35;

    float intensity = (core + halo + streak) * pulse * u_facing;
    vec3 col = mix(vec3(0.48, 0.01, 0.006), vec3(1.0, 0.10, 0.04), core);
    fragColor = vec4(col, clamp(intensity, 0.0, 1.0));
}
"""
    }
}
