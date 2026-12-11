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
import jam.ancient.world.Terrain
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Infinite GPU-instanced valley floor clutter wrapping seamlessly around the camera:
 * - Wind-swaying dark highland grass tufts & dry reeds
 * - Sculpted faceted boulders, stone slabs, and rocky rubble with mossy tops
 * - Gnarled dry valley scrub / twisted dead shrubs
 */
class GroundDetailRenderer(mobile: Boolean = false, displayOutput: Boolean = false, cacti: Boolean = true) : Disposable {
    private val grassCount = if (mobile) 3600 else GRASS_COUNT
    private val rockCount = if (mobile) 650 else ROCK_COUNT
    private val shrubCount = if (mobile) 200 else SHRUB_COUNT
    private val cactusCount = if (!cacti) 0 else if (mobile) 65 else CACTUS_COUNT
    private val grassMesh = buildGrassTuftMesh()
    private val grassShader = shader(GRASS_VERTEX, ColossusRenderer.withDisplayOutput(GRASS_FRAGMENT, displayOutput))

    private val rockMesh = facetedRockMesh()
    private val rockShader = shader(ROCK_VERTEX, ColossusRenderer.withDisplayOutput(ROCK_FRAGMENT, displayOutput))

    private val shrubMesh = buildGnarledShrubMesh()
    private val shrubShader = shader(SHRUB_VERTEX, ColossusRenderer.withDisplayOutput(SHRUB_FRAGMENT, displayOutput))

    private val cactusMesh = loadObjMesh("models/cactus_saguaro.obj", smoothThresholdDeg = 55f)
    private val cactusShader = shader(CACTUS_VERTEX, ColossusRenderer.withDisplayOutput(CACTUS_FRAGMENT, displayOutput))
    private val cactusDepthShader = shader(CACTUS_DEPTH_VERTEX, ShadowMapper.DEPTH_FRAGMENT)

    init {
        val rnd = RandomXS128(1337L)

        // 1. Grass tufts (delicate ankle-to-knee height clumps)
        grassMesh.enableInstancedRendering(
            true, grassCount,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // x, z, scaleXZ, height
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // yaw, colorVar, windPhase, densityThreshold
        )
        val grassData = FloatArray(grassCount * 8)
        for (i in 0 until grassCount) {
            val o = i * 8
            grassData[o] = rnd.nextFloat() * GRASS_SPAN
            grassData[o + 1] = rnd.nextFloat() * GRASS_SPAN
            grassData[o + 2] = 0.42f + rnd.nextFloat() * 0.56f
            grassData[o + 3] = 0.34f + rnd.nextFloat() * 0.58f
            grassData[o + 4] = rnd.nextFloat() * MathUtils.PI2
            grassData[o + 5] = rnd.nextFloat()
            grassData[o + 6] = rnd.nextFloat() * MathUtils.PI2
            grassData[o + 7] = rnd.nextFloat()
        }
        grassMesh.setInstanceData(grassData, 0, grassData.size)

        // 2. Small decorative desert pebbles & stones (boot-sized; big colliding boulders live in WorldProps)
        rockMesh.enableInstancedRendering(
            true, rockCount,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // x, z, scaleX, scaleY
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // scaleZ, yaw, tilt, seed
        )
        val rockData = FloatArray(rockCount * 8)
        for (i in 0 until rockCount) {
            val o = i * 8
            rockData[o] = rnd.nextFloat() * ROCK_SPAN
            rockData[o + 1] = rnd.nextFloat() * ROCK_SPAN
            val baseScale = 0.09f + rnd.nextFloat() * 0.22f
            rockData[o + 2] = baseScale * (0.85f + rnd.nextFloat() * 0.55f)
            rockData[o + 3] = baseScale * (0.45f + rnd.nextFloat() * 0.45f)
            rockData[o + 4] = baseScale * (0.85f + rnd.nextFloat() * 0.55f)
            rockData[o + 5] = rnd.nextFloat() * MathUtils.PI2
            rockData[o + 6] = (rnd.nextFloat() - 0.5f) * 0.6f
            rockData[o + 7] = rnd.nextFloat()
        }
        rockMesh.setInstanceData(rockData, 0, rockData.size)

        // 3. Low windswept dry scrub / knee-high desert shrubs
        shrubMesh.enableInstancedRendering(
            true, shrubCount,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // x, z, scale, yaw
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // seed, phase, tilt, unused
        )
        val shrubData = FloatArray(shrubCount * 8)
        for (i in 0 until shrubCount) {
            val o = i * 8
            shrubData[o] = rnd.nextFloat() * SHRUB_SPAN
            shrubData[o + 1] = rnd.nextFloat() * SHRUB_SPAN
            shrubData[o + 2] = 0.26f + rnd.nextFloat() * 0.36f
            shrubData[o + 3] = rnd.nextFloat() * MathUtils.PI2
            shrubData[o + 4] = rnd.nextFloat()
            shrubData[o + 5] = rnd.nextFloat() * MathUtils.PI2
            shrubData[o + 6] = (rnd.nextFloat() - 0.5f) * 0.35f
            shrubData[o + 7] = 0f
        }
        shrubMesh.setInstanceData(shrubData, 0, shrubData.size)

        // 4. Stylized ribbed saguaro cacti scattered naturally across the sunlit desert dunes
        if (cactusCount > 0) cactusMesh.enableInstancedRendering(
            true, cactusCount,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // x, z, scale, yaw
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // seed, tilt, unused, unused
        )
        val cactusData = FloatArray(cactusCount * 8)
        for (i in 0 until cactusCount) {
            val o = i * 8
            cactusData[o] = rnd.nextFloat() * CACTUS_SPAN
            cactusData[o + 1] = rnd.nextFloat() * CACTUS_SPAN
            cactusData[o + 2] = 0.68f + rnd.nextFloat() * 0.64f
            cactusData[o + 3] = rnd.nextFloat() * MathUtils.PI2
            cactusData[o + 4] = rnd.nextFloat()
            cactusData[o + 5] = (rnd.nextFloat() - 0.5f) * 0.14f
            cactusData[o + 6] = 0f
            cactusData[o + 7] = 0f
        }
        if (cactusCount > 0) cactusMesh.setInstanceData(cactusData, 0, cactusData.size)
    }

    fun renderShadow(shadow: ShadowMapper, camPos: Vector3) {
        cactusDepthShader.bind()
        cactusDepthShader.setUniformMatrix("u_lightProjView", shadow.lightProjView)
        cactusDepthShader.setUniformf("u_camPos", camPos)
        cactusMesh.render(cactusDepthShader, GL20.GL_TRIANGLES)
    }

    fun render(camera: Camera, colossusPos: Vector3, time: Float, shadow: ShadowMapper? = null) {
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)

        // 1. Sculpted boulders & rocks
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        rockShader.bind()
        rockShader.setUniformMatrix("u_projView", camera.combined)
        rockShader.setUniformf("u_camPos", camera.position)
        rockShader.setUniformf("u_colossusPos", colossusPos)
        rockShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        rockShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        rockShader.setUniformf("u_time", time)
        rockMesh.render(rockShader, GL20.GL_TRIANGLES)

        // 1b. Stylized Saguaro Cacti
        cactusShader.bind()
        cactusShader.setUniformMatrix("u_projView", camera.combined)
        cactusShader.setUniformf("u_camPos", camera.position)
        cactusShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        cactusShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        cactusShader.setUniformf("u_time", time)
        shadow?.bindToShader(cactusShader)
        if (cactusCount > 0) cactusMesh.render(cactusShader, GL20.GL_TRIANGLES)

        // 2. Gnarled valley shrubs
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        shrubShader.bind()
        shrubShader.setUniformMatrix("u_projView", camera.combined)
        shrubShader.setUniformf("u_camPos", camera.position)
        shrubShader.setUniformf("u_wind", Atmosphere.windDir)
        shrubShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        shrubShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        shrubShader.setUniformf("u_time", time)
        shrubMesh.render(shrubShader, GL20.GL_TRIANGLES)

        // 3. Wind-swaying grass tufts & dry reeds (double-sided)
        grassShader.bind()
        grassShader.setUniformMatrix("u_projView", camera.combined)
        grassShader.setUniformf("u_camPos", camera.position)
        grassShader.setUniformf("u_colossusPos", colossusPos)
        grassShader.setUniformf("u_wind", Atmosphere.windDir)
        grassShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        grassShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        grassShader.setUniformf("u_time", time)
        grassMesh.render(grassShader, GL20.GL_TRIANGLES)

        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    override fun dispose() {
        grassMesh.dispose()
        grassShader.dispose()
        rockMesh.dispose()
        rockShader.dispose()
        shrubMesh.dispose()
        shrubShader.dispose()
        cactusMesh.dispose()
        cactusShader.dispose()
        cactusDepthShader.dispose()
    }

    private companion object {
        const val GRASS_COUNT = 7500
        const val GRASS_SPAN = 92f
        const val ROCK_COUNT = 1200
        const val ROCK_SPAN = 115f
        const val SHRUB_COUNT = 360
        const val SHRUB_SPAN = 125f
        const val CACTUS_COUNT = 125
        const val CACTUS_SPAN = 148f

        /**
         * 5 curved, tapered grass blades radiating from a natural tuft base.
         * Vertex layout: pos(3), normal(3), tipFactor(1).
         */
        fun buildGrassTuftMesh(): Mesh {
            val blades = 5
            val segs = 3
            val vertsPerBlade = segs * 2 + 1
            val trisPerBlade = segs * 2 - 1
            val verts = FloatArray(blades * vertsPerBlade * 7)
            val idx = ShortArray(blades * trisPerBlade * 3)
            var v = 0
            var ii = 0
            val rnd = RandomXS128(55L)

            for (b in 0 until blades) {
                val baseVert = b * vertsPerBlade
                val ang = b * (MathUtils.PI2 / blades) + (rnd.nextFloat() - 0.5f) * 0.45f
                val ca = cos(ang)
                val sa = sin(ang)
                val rx = -sa
                val rz = ca
                val offsetR = 0.06f + rnd.nextFloat() * 0.16f
                val ox = ca * offsetR
                val oz = sa * offsetR
                val h = 0.72f + rnd.nextFloat() * 0.45f
                val lean = 0.18f + rnd.nextFloat() * 0.28f
                val baseW = 0.055f + rnd.nextFloat() * 0.03f

                for (s in 0 until segs) {
                    val t = s.toFloat() / segs
                    val y = t * h
                    val bend = t * t * lean
                    val w = baseW * (1f - t * 0.72f)
                    val cx = ox + ca * bend
                    val cz = oz + sa * bend
                    // Left & right edge of blade
                    verts[v++] = cx - rx * w; verts[v++] = y; verts[v++] = cz - rz * w
                    verts[v++] = ca * 0.35f; verts[v++] = 0.92f; verts[v++] = sa * 0.35f
                    verts[v++] = t

                    verts[v++] = cx + rx * w; verts[v++] = y; verts[v++] = cz + rz * w
                    verts[v++] = ca * 0.35f; verts[v++] = 0.92f; verts[v++] = sa * 0.35f
                    verts[v++] = t
                }
                // Pointed blade tip
                verts[v++] = ox + ca * lean; verts[v++] = h; verts[v++] = oz + sa * lean
                verts[v++] = ca * 0.25f; verts[v++] = 0.96f; verts[v++] = sa * 0.25f
                verts[v++] = 1f

                for (s in 0 until segs - 1) {
                    val a = (baseVert + s * 2).toShort()
                    val b0 = (a + 1).toShort()
                    val c = (a + 2).toShort()
                    val d = (a + 3).toShort()
                    idx[ii++] = a; idx[ii++] = b0; idx[ii++] = c
                    idx[ii++] = b0; idx[ii++] = d; idx[ii++] = c
                }
                val topL = (baseVert + (segs - 1) * 2).toShort()
                val topR = (topL + 1).toShort()
                val tip = (topL + 2).toShort()
                idx[ii++] = topL; idx[ii++] = topR; idx[ii++] = tip
            }

            return Mesh(
                true, blades * vertsPerBlade, idx.size,
                VertexAttribute.Position(),
                VertexAttribute.Normal(),
                VertexAttribute(Usage.Generic, 1, "a_tip"),
            ).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        /**
         * Sculpted angular boulder built from an organically displaced icosahedron with
         * flat-faceted rock normals (crisp chiseled stone, zero blocky cubes).
         */
        fun buildFacetedRockMesh(): Mesh {
            val t = (1f + sqrt(5f)) * 0.5f
            val basePts = arrayOf(
                Vector3(-1f, t, 0f), Vector3(1f, t, 0f), Vector3(-1f, -t, 0f), Vector3(1f, -t, 0f),
                Vector3(0f, -1f, t), Vector3(0f, 1f, t), Vector3(0f, -1f, -t), Vector3(0f, 1f, -t),
                Vector3(t, 0f, -1f), Vector3(t, 0f, 1f), Vector3(-t, 0f, -1f), Vector3(-t, 0f, 1f),
            )
            // Organically displace each vertex so the boulder has chiseled, irregular geology.
            for (p in basePts) {
                p.nor()
                val lump = 0.78f + 0.26f * sin(p.x * 3.7f + p.y * 2.3f) + 0.16f * cos(p.z * 4.1f - p.x * 2.9f)
                p.scl(lump)
                if (p.y < -0.4f) p.y *= 0.65f // flatter underside so rocks sit solidly in dirt
            }

            val faces = intArrayOf(
                0, 11, 5, 0, 5, 1, 0, 1, 7, 0, 7, 10, 0, 10, 11,
                1, 5, 9, 5, 11, 4, 11, 10, 2, 10, 7, 6, 7, 1, 8,
                3, 9, 4, 3, 4, 2, 3, 2, 6, 3, 6, 8, 3, 8, 9,
                4, 9, 5, 2, 4, 11, 6, 2, 10, 8, 6, 7, 9, 8, 1,
            )
            val triCount = faces.size / 3
            val verts = FloatArray(triCount * 3 * 6)
            val idx = ShortArray(triCount * 3)
            val e1 = Vector3()
            val e2 = Vector3()
            val n = Vector3()
            var v = 0
            for (f in 0 until triCount) {
                val p0 = basePts[faces[f * 3]]
                val p1 = basePts[faces[f * 3 + 1]]
                val p2 = basePts[faces[f * 3 + 2]]
                e1.set(p1).sub(p0)
                e2.set(p2).sub(p0)
                n.set(e1).crs(e2).nor()
                for (p in arrayOf(p0, p1, p2)) {
                    verts[v++] = p.x; verts[v++] = p.y; verts[v++] = p.z
                    verts[v++] = n.x; verts[v++] = n.y; verts[v++] = n.z
                }
                idx[f * 3] = (f * 3).toShort()
                idx[f * 3 + 1] = (f * 3 + 1).toShort()
                idx[f * 3 + 2] = (f * 3 + 2).toShort()
            }
            return Mesh(true, triCount * 3, idx.size, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        /**
         * Gnarled dead valley shrub / wind-twisted scrub built from branching tapered twigs.
         * Vertex layout: pos(3), normal(3), heightFactor(1).
         */
        fun buildGnarledShrubMesh(): Mesh {
            val branches = 7
            val segs = 3
            val vertsPerBranch = segs * 2 + 1
            val trisPerBranch = segs * 2 - 1
            val verts = FloatArray(branches * vertsPerBranch * 7)
            val idx = ShortArray(branches * trisPerBranch * 3)
            val rnd = RandomXS128(314L)
            var v = 0
            var ii = 0

            for (b in 0 until branches) {
                val baseVert = b * vertsPerBranch
                val ang = b * (MathUtils.PI2 / branches) + (rnd.nextFloat() - 0.5f) * 0.4f
                val ca = cos(ang)
                val sa = sin(ang)
                val rx = -sa
                val rz = ca
                val h = 0.8f + rnd.nextFloat() * 0.9f
                val spread = 0.45f + rnd.nextFloat() * 0.65f
                val twist = (rnd.nextFloat() - 0.5f) * 0.45f
                val baseW = 0.065f + rnd.nextFloat() * 0.03f

                for (s in 0 until segs) {
                    val t = s.toFloat() / segs
                    val y = t * h
                    val r = t * spread
                    val cx = ca * r + rx * (sin(t * 3.14f) * twist)
                    val cz = sa * r + rz * (sin(t * 3.14f) * twist)
                    val w = baseW * (1f - t * 0.78f)

                    verts[v++] = cx - rx * w; verts[v++] = y; verts[v++] = cz - rz * w
                    verts[v++] = ca * 0.5f; verts[v++] = 0.85f; verts[v++] = sa * 0.5f
                    verts[v++] = t

                    verts[v++] = cx + rx * w; verts[v++] = y; verts[v++] = cz + rz * w
                    verts[v++] = ca * 0.5f; verts[v++] = 0.85f; verts[v++] = sa * 0.5f
                    verts[v++] = t
                }
                verts[v++] = ca * spread; verts[v++] = h; verts[v++] = sa * spread
                verts[v++] = ca * 0.4f; verts[v++] = 0.9f; verts[v++] = sa * 0.4f
                verts[v++] = 1f

                for (s in 0 until segs - 1) {
                    val a = (baseVert + s * 2).toShort()
                    val b0 = (a + 1).toShort()
                    val c = (a + 2).toShort()
                    val d = (a + 3).toShort()
                    idx[ii++] = a; idx[ii++] = b0; idx[ii++] = c
                    idx[ii++] = b0; idx[ii++] = d; idx[ii++] = c
                }
                val topL = (baseVert + (segs - 1) * 2).toShort()
                val topR = (topL + 1).toShort()
                val tip = (topL + 2).toShort()
                idx[ii++] = topL; idx[ii++] = topR; idx[ii++] = tip
            }

            return Mesh(
                true, branches * vertsPerBranch, idx.size,
                VertexAttribute.Position(),
                VertexAttribute.Normal(),
                VertexAttribute(Usage.Generic, 1, "a_tip"),
            ).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        val GRASS_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in float a_tip;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform vec3 u_camPos;
uniform vec3 u_wind;
uniform float u_time;
out vec3 v_normal;
out vec3 v_world;
out float v_tip;
out float v_var;

${Terrain.GLSL_HEIGHT}

void main() {
    float span = $GRASS_SPAN;
    vec2 cell = mod(a_inst0.xy - u_camPos.xz + span * 0.5, span) - span * 0.5 + u_camPos.xz;
    float baseY = terrainHeight(cell);

    // Estimate terrain slope so grass favors the valley floor & gentle dunes, not sheer cliffs.
    float hx = terrainHeight(cell + vec2(0.8, 0.0)) - baseY;
    float hz = terrainHeight(cell + vec2(0.0, 0.8)) - baseY;
    float slope = length(vec2(hx, hz));
    float slopeMask = 1.0 - smoothstep(0.28, 0.58, slope);

    // Natural clumping patches across the valley.
    float patchVal = 0.5 + 0.5 * sin(cell.x * 0.075 + sin(cell.y * 0.055) * 2.1) * cos(cell.y * 0.068 - cell.x * 0.032);
    float clumpMask = smoothstep(a_inst1.w * 0.62, a_inst1.w * 0.62 + 0.25, patchVal);

    // Smoothly shrink to zero well before the wrap edge so there is never any pop-in.
    float dist = length(cell - u_camPos.xz);
    float distMask = 1.0 - smoothstep(span * 0.28, span * 0.48, dist);

    float growth = slopeMask * clumpMask * distMask;
    if (growth < 0.01) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    float yaw = a_inst1.x;
    float cy = cos(yaw), sy = sin(yaw);
    mat3 rotY = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy);

    vec3 local = a_position * vec3(a_inst0.z, a_inst0.w, a_inst0.z) * growth;
    vec3 world = vec3(cell.x, baseY - 0.04, cell.y) + rotY * local;

    // Rolling valley wind waves bending the upper blades.
    float wave = sin(u_time * 2.3 + cell.x * 0.14 + cell.y * 0.11 + a_inst1.z)
        + 0.45 * cos(u_time * 4.6 + cell.x * 0.35 - cell.y * 0.27);
    float sway = a_tip * a_tip * growth * (0.28 + 0.16 * wave);
    world.xz += u_wind.xz * sway;
    world.y -= abs(sway) * 0.22;

    v_world = world;
    v_normal = normalize(rotY * a_normal);
    v_tip = a_tip;
    v_var = a_inst1.y;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val GRASS_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in float v_tip;
in float v_var;
uniform vec3 u_camPos;
uniform vec3 u_colossusPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    // Warm golden-wheat & olive-sage desert grass harmonized with sun-drenched dunes.
    vec3 sage = vec3(0.46, 0.52, 0.27);
    vec3 goldenWheat = vec3(0.76, 0.62, 0.34);
    vec3 dryOat = vec3(0.68, 0.54, 0.32);
    vec3 base = v_var < 0.45
        ? mix(sage, goldenWheat, v_var / 0.45)
        : mix(goldenWheat, dryOat, (v_var - 0.45) / 0.55);

    // Deeper warm root AO + sunlit golden tips so grass clumps read clearly against bright dunes.
    base *= mix(0.42, 1.18, v_tip);

    vec3 n = normalize(gl_FrontFacing ? v_normal : -v_normal);
    float diff = max(dot(n, u_lightDir) * 0.65 + 0.35, 0.0);
    vec3 viewDir = normalize(v_world - u_camPos);
    float backLit = pow(max(dot(viewDir, u_lightDir), 0.0), 3.0) * v_tip * 0.45;

    float dCol = length(v_world.xz - u_colossusPos.xz);
    float colShadow = mix(0.50, 1.0, smoothstep(5.0, 20.0, dCol));

    vec3 color = base * (diff * vec3(1.16, 0.98, 0.76) + vec3(0.32, 0.28, 0.25)) * colShadow;
    color += vec3(0.36, 0.28, 0.16) * backLit;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""

        val ROCK_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform vec3 u_camPos;
out vec3 v_normal;
out vec3 v_world;
out float v_seed;

${Terrain.GLSL_HEIGHT}

void main() {
    float span = $ROCK_SPAN;
    vec2 cell = mod(a_inst0.xy - u_camPos.xz + span * 0.5, span) - span * 0.5 + u_camPos.xz;
    float baseY = terrainHeight(cell);

    float dist = length(cell - u_camPos.xz);
    float distMask = 1.0 - smoothstep(span * 0.28, span * 0.48, dist);
    if (distMask < 0.01) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    float yaw = a_inst1.y;
    float tilt = a_inst1.z;
    float cy = cos(yaw), sy = sin(yaw);
    float ct = cos(tilt), st = sin(tilt);
    mat3 rot = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy) *
               mat3(1.0, 0.0, 0.0, 0.0, ct, -st, 0.0, st, ct);

    vec3 scale = vec3(a_inst0.z, a_inst0.w, a_inst1.x) * distMask;
    vec3 world = vec3(cell.x, baseY + scale.y * 0.22, cell.y) + rot * (a_position * scale);

    v_world = world;
    v_normal = normalize(rot * (a_normal / max(scale, vec3(0.001))));
    v_seed = a_inst1.w;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val ROCK_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in float v_seed;
uniform vec3 u_camPos;
uniform vec3 u_colossusPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    vec3 n = normalize(v_normal);
    vec3 slate = vec3(0.56, 0.42, 0.30);
    vec3 sandstone = vec3(0.68, 0.55, 0.40);
    vec3 ironstone = vec3(0.60, 0.40, 0.28);
    vec3 rock = v_seed < 0.5
        ? mix(slate, sandstone, v_seed * 2.0)
        : mix(sandstone, ironstone, (v_seed - 0.5) * 2.0);
    // Dark mossy lichen on upward-facing boulder faces.
    rock = mix(rock, vec3(0.14, 0.175, 0.125), smoothstep(0.50, 0.86, n.y) * (0.4 + 0.5 * fract(v_seed * 9.7)));

    float dCol = length(v_world.xz - u_colossusPos.xz);
    float colShadow = mix(0.42, 1.0, smoothstep(5.0, 20.0, dCol));

    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    vec3 viewDir = normalize(u_camPos - v_world);
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 3.0) * 0.18;

    vec3 color = rock * (diff * vec3(1.12, 0.96, 0.78) + sky * vec3(0.46, 0.42, 0.39)) * colShadow;
    color += vec3(0.20, 0.21, 0.24) * rim;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""

        val SHRUB_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in float a_tip;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform vec3 u_camPos;
uniform vec3 u_wind;
uniform float u_time;
out vec3 v_normal;
out vec3 v_world;
out float v_tip;
out float v_seed;

${Terrain.GLSL_HEIGHT}

void main() {
    float span = $SHRUB_SPAN;
    vec2 cell = mod(a_inst0.xy - u_camPos.xz + span * 0.5, span) - span * 0.5 + u_camPos.xz;
    float baseY = terrainHeight(cell);

    float dist = length(cell - u_camPos.xz);
    float distMask = 1.0 - smoothstep(span * 0.28, span * 0.48, dist);
    if (distMask < 0.01) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    float yaw = a_inst0.w;
    float cy = cos(yaw), sy = sin(yaw);
    mat3 rotY = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy);

    float sc = a_inst0.z * distMask;
    vec3 world = vec3(cell.x, baseY - 0.05, cell.y) + rotY * (a_position * sc);

    float sway = a_tip * a_tip * sc * 0.14 * (1.0 + 0.6 * sin(u_time * 2.1 + a_inst1.y + cell.x * 0.1));
    world.xz += u_wind.xz * sway;

    v_world = world;
    v_normal = normalize(rotY * a_normal);
    v_tip = a_tip;
    v_seed = a_inst1.x;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val SHRUB_FRAGMENT = """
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
    // Lush olive-sage desert bush with warm sunlit tips and occasional soft desert-blossom hints!
    vec3 sage = mix(vec3(0.34, 0.42, 0.22), vec3(0.44, 0.50, 0.26), v_seed);
    vec3 tipCol = v_seed > 0.78
        ? vec3(0.84, 0.52, 0.56) // tiny pink cactus/desert blossom tips on ~22% of bushes!
        : mix(vec3(0.58, 0.62, 0.32), vec3(0.66, 0.56, 0.30), fract(v_seed * 5.3));
    vec3 base = mix(sage, tipCol, v_tip * 0.65);

    vec3 n = normalize(gl_FrontFacing ? v_normal : -v_normal);
    float diff = max(dot(n, u_lightDir) * 0.65 + 0.35, 0.0);
    vec3 color = base * (diff * vec3(1.12, 0.96, 0.78) + vec3(0.44, 0.41, 0.38));
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""

        val CACTUS_DEPTH_VERTEX = """
in vec3 a_position;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_lightProjView;
uniform vec3 u_camPos;

${Terrain.GLSL_HEIGHT}

void main() {
    float span = $CACTUS_SPAN;
    vec2 cell = mod(a_inst0.xy - u_camPos.xz + span * 0.5, span) - span * 0.5 + u_camPos.xz;
    // Keep clear of the central Sanctuary stone footprints so cacti never clip into temple floors.
    float sanctDist = length(cell - vec2(0.0, -52.0));
    float dist = length(cell - u_camPos.xz);
    float distMask = 1.0 - smoothstep(span * 0.32, span * 0.48, dist);
    if (distMask < 0.01 || sanctDist < 42.0) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    float baseY = terrainHeight(cell);
    float yaw = a_inst0.w;
    float cy = cos(yaw), sy = sin(yaw);
    mat3 rotY = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy);
    float sc = a_inst0.z * distMask;
    vec3 world = vec3(cell.x, baseY - 0.08, cell.y) + rotY * (a_position * sc);
    gl_Position = u_lightProjView * vec4(world, 1.0);
}
"""

        val CACTUS_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform vec3 u_camPos;
out vec3 v_normal;
out vec3 v_world;
out vec3 v_local;
out float v_seed;

${Terrain.GLSL_HEIGHT}

void main() {
    float span = $CACTUS_SPAN;
    vec2 cell = mod(a_inst0.xy - u_camPos.xz + span * 0.5, span) - span * 0.5 + u_camPos.xz;
    float sanctDist = length(cell - vec2(0.0, -52.0));
    float dist = length(cell - u_camPos.xz);
    float distMask = 1.0 - smoothstep(span * 0.32, span * 0.48, dist);
    if (distMask < 0.01 || sanctDist < 42.0) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    float baseY = terrainHeight(cell);
    float yaw = a_inst0.w;
    float tilt = a_inst1.y;
    float cy = cos(yaw), sy = sin(yaw);
    float ct = cos(tilt), st = sin(tilt);
    mat3 rot = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy) *
               mat3(1.0, 0.0, 0.0, 0.0, ct, -st, 0.0, st, ct);
    float sc = a_inst0.z * distMask;
    vec3 world = vec3(cell.x, baseY - 0.08, cell.y) + rot * (a_position * sc);
    v_world = world;
    v_local = a_position;
    v_normal = normalize(rot * a_normal);
    v_seed = a_inst1.x;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val CACTUS_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in vec3 v_local;
in float v_seed;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}
${Atmosphere.GLSL_PBR}
${ShadowMapper.GLSL_SHADOW_SAMPLE}

void main() {
    vec3 n = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    // Subtle vertical saguaro ribs + warm sunlit olive-green palette!
    float ang = atan(v_local.x, v_local.z);
    float rib = 0.5 + 0.5 * cos(ang * 10.0);
    vec3 deepGreen = vec3(0.24, 0.38, 0.19);
    vec3 sunlitGreen = vec3(0.42, 0.56, 0.28);
    vec3 albedo = mix(deepGreen, sunlitGreen, mix(0.30, 0.85, rib) * (0.85 + 0.25 * v_seed));
    // Soft pink cactus bloom right on the tip of ~35% of cacti!
    if (v_seed > 0.65 && v_local.y > 2.34 && length(v_local.xz) < 0.14) {
        albedo = vec3(0.88, 0.34, 0.52);
    }
    float shadow = sampleShadow(v_world, n, u_lightDir);
    float ao = mix(0.65, 1.0, smoothstep(0.0, 0.55, v_local.y));
    vec3 color = evalPBR(albedo, n, viewDir, u_lightDir, 0.72, 0.0, ao, shadow);
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""
    }
}
