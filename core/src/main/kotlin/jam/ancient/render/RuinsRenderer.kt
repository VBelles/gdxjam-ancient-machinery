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
import jam.ancient.world.WorldProps
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Instanced renderer for all solid [WorldProps] structures and rock formations around the camera:
 * - Multi-part ancient masonry (stepped plinths, architraves, broken walls, obelisks, gear teeth)
 * - Fluted stone columns and half-buried giant stone/bronze cogwheel drums
 * - Solid sculpted boulder clusters & rocky outcrops
 *
 * Instance buffers only rebuild when the camera crosses into a new [WorldProps.CELL_SIZE] cell.
 */
class RuinsRenderer(private val worldProps: WorldProps) : Disposable {
    private val boxMesh = weatheredStoneMesh()
    private val cylMesh = cylinderMesh(12)
    private val boulderMesh = facetedRockMesh()
    private val treeMesh = buildGnarledTreeMesh()

    private val structShader = shader(STRUCT_VERTEX, STRUCT_FRAGMENT)
    private val structDepthShader = shader(STRUCT_DEPTH_VERTEX, ShadowMapper.DEPTH_FRAGMENT)
    private val boulderShader = shader(BOULDER_VERTEX, BOULDER_FRAGMENT)
    private val boulderDepthShader = shader(BOULDER_DEPTH_VERTEX, ShadowMapper.DEPTH_FRAGMENT)
    private val treeShader = shader(TREE_VERTEX, TREE_FRAGMENT)
    private val treeDepthShader = shader(TREE_DEPTH_VERTEX, ShadowMapper.DEPTH_FRAGMENT)

    private val boxData = FloatArray(MAX_BOXES * 12)
    private val cylData = FloatArray(MAX_CYLS * 12)
    private val boulderData = FloatArray(MAX_BOULDERS * 12)
    private val treeData = FloatArray(MAX_TREES * 8)

    private var boxCount = 0
    private var cylCount = 0
    private var boulderCount = 0
    private var treeCount = 0
    private var lastCellX = Int.MIN_VALUE
    private var lastCellZ = Int.MIN_VALUE

    init {
        boxMesh.enableInstancedRendering(
            false, MAX_BOXES,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // cx, cy, cz, yaw
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // sx, sy, sz, tiltX
            VertexAttribute(Usage.Generic, 4, "a_inst2"), // tiltZ, material, seed, unused
        )
        cylMesh.enableInstancedRendering(
            false, MAX_CYLS,
            VertexAttribute(Usage.Generic, 4, "a_inst0"),
            VertexAttribute(Usage.Generic, 4, "a_inst1"),
            VertexAttribute(Usage.Generic, 4, "a_inst2"),
        )
        boulderMesh.enableInstancedRendering(
            false, MAX_BOULDERS,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // cx, cy, cz, yaw
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // rx, ry, rz, tilt
            VertexAttribute(Usage.Generic, 4, "a_inst2"), // seed, 0, 0, 0
        )
        treeMesh.enableInstancedRendering(
            false, MAX_TREES,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // x, y, z, scale
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // yaw, tilt, seed, unused
        )
    }

    fun ensureBuilt(x: Float, z: Float): Boolean {
        val cgx = floor(x / WorldProps.CELL_SIZE).toInt()
        val cgz = floor(z / WorldProps.CELL_SIZE).toInt()
        if (cgx != lastCellX || cgz != lastCellZ) {
            lastCellX = cgx
            lastCellZ = cgz
            rebuildAround(cgx, cgz)
            worldProps.pruneFarFrom(x, z, keepRadiusCells = 10)
            return true
        }
        return false
    }

    fun renderShadow(shadow: ShadowMapper) {
        if (boxCount > 0 || cylCount > 0) {
            structDepthShader.bind()
            structDepthShader.setUniformMatrix("u_lightProjView", shadow.lightProjView)
            if (boxCount > 0) boxMesh.render(structDepthShader, GL20.GL_TRIANGLES)
            if (cylCount > 0) cylMesh.render(structDepthShader, GL20.GL_TRIANGLES)
        }
        if (boulderCount > 0) {
            boulderDepthShader.bind()
            boulderDepthShader.setUniformMatrix("u_lightProjView", shadow.lightProjView)
            boulderMesh.render(boulderDepthShader, GL20.GL_TRIANGLES)
        }
        if (treeCount > 0) {
            treeDepthShader.bind()
            treeDepthShader.setUniformMatrix("u_lightProjView", shadow.lightProjView)
            treeMesh.render(treeDepthShader, GL20.GL_TRIANGLES)
        }
    }

    fun render(camera: Camera, colossusPos: Vector3, time: Float, shadow: ShadowMapper? = null) {
        ensureBuilt(camera.position.x, camera.position.z)

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)

        if (boxCount > 0 || cylCount > 0) {
            structShader.bind()
            structShader.setUniformMatrix("u_projView", camera.combined)
            structShader.setUniformf("u_camPos", camera.position)
            structShader.setUniformf("u_colossusPos", colossusPos)
            structShader.setUniformf("u_lightDir", Atmosphere.lightDir)
            structShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
            structShader.setUniformf("u_time", time)
            shadow?.bindToShader(structShader)
            if (boxCount > 0) boxMesh.render(structShader, GL20.GL_TRIANGLES)
            if (cylCount > 0) cylMesh.render(structShader, GL20.GL_TRIANGLES)
        }

        if (boulderCount > 0) {
            boulderShader.bind()
            boulderShader.setUniformMatrix("u_projView", camera.combined)
            boulderShader.setUniformf("u_camPos", camera.position)
            boulderShader.setUniformf("u_colossusPos", colossusPos)
            boulderShader.setUniformf("u_lightDir", Atmosphere.lightDir)
            boulderShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
            boulderShader.setUniformf("u_time", time)
            shadow?.bindToShader(boulderShader)
            boulderMesh.render(boulderShader, GL20.GL_TRIANGLES)
        }

        if (treeCount > 0) {
            treeShader.bind()
            treeShader.setUniformMatrix("u_projView", camera.combined)
            treeShader.setUniformf("u_camPos", camera.position)
            treeShader.setUniformf("u_wind", Atmosphere.windDir)
            treeShader.setUniformf("u_lightDir", Atmosphere.lightDir)
            treeShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
            treeShader.setUniformf("u_time", time)
            treeMesh.render(treeShader, GL20.GL_TRIANGLES)
        }
    }

    private fun rebuildAround(cgx: Int, cgz: Int) {
        var bo = 0
        var co = 0
        var ro = 0
        var to = 0

        for (dz in -VIEW_RADIUS..VIEW_RADIUS) for (dx in -VIEW_RADIUS..VIEW_RADIUS) {
            if (dx * dx + dz * dz > VIEW_RADIUS_SQ) continue
            val cell = worldProps.getCell(cgx + dx, cgz + dz)
            for (b in cell.boxes) {
                if (bo + 12 > boxData.size) break
                boxData[bo++] = b.cx; boxData[bo++] = b.cy; boxData[bo++] = b.cz; boxData[bo++] = b.yaw
                boxData[bo++] = b.sx; boxData[bo++] = b.sy; boxData[bo++] = b.sz; boxData[bo++] = b.tiltX
                boxData[bo++] = b.tiltZ; boxData[bo++] = b.material.toFloat(); boxData[bo++] = b.seed; boxData[bo++] = 0f
            }
            for (c in cell.cylinders) {
                if (co + 12 > cylData.size) break
                cylData[co++] = c.cx; cylData[co++] = c.cy; cylData[co++] = c.cz; cylData[co++] = c.yaw
                cylData[co++] = c.radius; cylData[co++] = c.height; cylData[co++] = c.radius; cylData[co++] = c.tiltX
                cylData[co++] = c.tiltZ; cylData[co++] = c.material.toFloat(); cylData[co++] = c.seed; cylData[co++] = 0f
            }
            for (r in cell.boulders) {
                if (ro + 12 > boulderData.size) break
                boulderData[ro++] = r.cx; boulderData[ro++] = r.cy; boulderData[ro++] = r.cz; boulderData[ro++] = r.yaw
                boulderData[ro++] = r.rx; boulderData[ro++] = r.ry; boulderData[ro++] = r.rz; boulderData[ro++] = r.tilt
                boulderData[ro++] = r.seed; boulderData[ro++] = 0f; boulderData[ro++] = 0f; boulderData[ro++] = 0f
            }
            for (t in cell.trees) {
                if (to + 8 > treeData.size) break
                treeData[to++] = t.x; treeData[to++] = t.y; treeData[to++] = t.z; treeData[to++] = t.scale
                treeData[to++] = t.yaw; treeData[to++] = t.tilt; treeData[to++] = t.seed; treeData[to++] = 0f
            }
        }

        boxCount = bo / 12
        cylCount = co / 12
        boulderCount = ro / 12
        treeCount = to / 8
        if (boxCount > 0) boxMesh.setInstanceData(boxData, 0, bo)
        if (cylCount > 0) cylMesh.setInstanceData(cylData, 0, co)
        if (boulderCount > 0) boulderMesh.setInstanceData(boulderData, 0, ro)
        if (treeCount > 0) treeMesh.setInstanceData(treeData, 0, to)
    }

    override fun dispose() {
        boxMesh.dispose()
        cylMesh.dispose()
        boulderMesh.dispose()
        treeMesh.dispose()
        structShader.dispose()
        structDepthShader.dispose()
        boulderShader.dispose()
        boulderDepthShader.dispose()
        treeShader.dispose()
        treeDepthShader.dispose()
    }

    private companion object {
        // Circular ~240m radius (> 232m full fog dissolve) so structures emerge seamlessly from the mist.
        const val VIEW_RADIUS = 8
        const val VIEW_RADIUS_SQ = 74
        const val MAX_BOXES = 4800
        const val MAX_CYLS = 1400
        const val MAX_BOULDERS = 1800
        const val MAX_TREES = 450

        /**
         * Procedural twisted gnarled dead tree with curving trunk + 5 crooked spreading boughs.
         * Vertex layout: pos(3), normal(3), swayHeight(1).
         */
        fun buildGnarledTreeMesh(): Mesh {
            val vertsList = ArrayList<Float>(2048)
            val idxList = ArrayList<Short>(1024)
            val sides = 6

            fun addTaperedBranch(
                pts: List<Vector3>,
                rStart: Float,
                rEnd: Float,
                swayBase: Float,
            ) {
                val baseVert = vertsList.size / 7
                val segs = pts.size - 1
                val tangent = Vector3()
                val side = Vector3()
                val binorm = Vector3()
                for (i in 0..segs) {
                    val t = i.toFloat() / segs
                    val p = pts[i]
                    when (i) {
                        0 -> tangent.set(pts[1]).sub(pts[0])
                        segs -> tangent.set(pts[segs]).sub(pts[segs - 1])
                        else -> tangent.set(pts[i + 1]).sub(pts[i - 1])
                    }.nor()
                    if (kotlin.math.abs(tangent.y) < 0.9f) side.set(tangent).crs(Vector3.Y).nor()
                    else side.set(tangent).crs(Vector3.X).nor()
                    binorm.set(tangent).crs(side).nor()

                    val rad = MathUtils.lerp(rStart, rEnd, t)
                    val sway = (swayBase + t * (1f - swayBase)).coerceIn(0f, 1f)
                    for (s in 0 until sides) {
                        val a = s * (MathUtils.PI2 / sides)
                        val ca = cos(a); val sa = sin(a)
                        val nx = side.x * ca + binorm.x * sa
                        val ny = side.y * ca + binorm.y * sa
                        val nz = side.z * ca + binorm.z * sa
                        vertsList.add(p.x + nx * rad)
                        vertsList.add(p.y + ny * rad)
                        vertsList.add(p.z + nz * rad)
                        vertsList.add(nx)
                        vertsList.add(ny)
                        vertsList.add(nz)
                        vertsList.add(sway)
                    }
                }
                for (i in 0 until segs) {
                    val rowA = baseVert + i * sides
                    val rowB = baseVert + (i + 1) * sides
                    for (s in 0 until sides) {
                        val sn = (s + 1) % sides
                        val a = (rowA + s).toShort()
                        val b = (rowA + sn).toShort()
                        val c = (rowB + s).toShort()
                        val d = (rowB + sn).toShort()
                        idxList.add(a); idxList.add(b); idxList.add(c)
                        idxList.add(b); idxList.add(d); idxList.add(c)
                    }
                }
            }

            // Curved twisted main trunk
            val trunk = listOf(
                Vector3(0f, 0f, 0f),
                Vector3(0.18f, 1.35f, 0.12f),
                Vector3(-0.08f, 2.75f, 0.25f),
                Vector3(-0.35f, 4.10f, 0.05f),
                Vector3(-0.15f, 5.20f, -0.25f),
            )
            addTaperedBranch(trunk, 0.42f, 0.10f, 0f)

            // 5 crooked spreading dead limbs + secondary forks
            val rnd = RandomXS128(404L)
            for (b in 0 until 5) {
                val anchor = trunk[2 + (b % 3)]
                val ang = b * (MathUtils.PI2 / 5f) + 0.35f
                val dx = cos(ang); val dz = sin(ang)
                val reach = 1.6f + rnd.nextFloat() * 1.4f
                val rise = 1.1f + rnd.nextFloat() * 1.3f
                val limb = listOf(
                    Vector3(anchor),
                    Vector3(anchor.x + dx * reach * 0.42f, anchor.y + rise * 0.55f, anchor.z + dz * reach * 0.42f),
                    Vector3(anchor.x + dx * reach * 0.78f - dz * 0.3f, anchor.y + rise * 0.92f, anchor.z + dz * reach * 0.78f + dx * 0.3f),
                    Vector3(anchor.x + dx * reach, anchor.y + rise * 0.78f, anchor.z + dz * reach),
                )
                addTaperedBranch(limb, 0.16f, 0.03f, 0.45f)

                // Sub-twig fork
                val forkStart = limb[1]
                val ang2 = ang + (if (b % 2 == 0) 0.65f else -0.65f)
                val sub = listOf(
                    Vector3(forkStart),
                    Vector3(forkStart.x + cos(ang2) * 0.7f, forkStart.y + 0.65f, forkStart.z + sin(ang2) * 0.7f),
                    Vector3(forkStart.x + cos(ang2) * 1.25f, forkStart.y + 0.95f, forkStart.z + sin(ang2) * 1.25f),
                )
                addTaperedBranch(sub, 0.09f, 0.02f, 0.65f)
            }

            val verts = FloatArray(vertsList.size) { vertsList[it] }
            val idx = ShortArray(idxList.size) { idxList[it] }
            return Mesh(
                true, verts.size / 7, idx.size,
                VertexAttribute.Position(),
                VertexAttribute.Normal(),
                VertexAttribute(Usage.Generic, 1, "a_sway"),
            ).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        const val STRUCT_DEPTH_VERTEX = """
in vec3 a_position;
in vec4 a_inst0;
in vec4 a_inst1;
in vec4 a_inst2;
uniform mat4 u_lightProjView;

void main() {
    float yaw = a_inst0.w;
    float tx = a_inst1.w;
    float tz = a_inst2.x;
    float cy = cos(yaw), sy = sin(yaw);
    float cx = cos(tx), sx = sin(tx);
    float cz = cos(tz), sz = sin(tz);
    mat3 rotY = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy);
    mat3 rotX = mat3(1.0, 0.0, 0.0, 0.0, cx, -sx, 0.0, sx, cx);
    mat3 rotZ = mat3(cz, -sz, 0.0, sz, cz, 0.0, 0.0, 0.0, 1.0);
    vec3 world = a_inst0.xyz + (rotY * rotX * rotZ) * (a_position * a_inst1.xyz);
    gl_Position = u_lightProjView * vec4(world, 1.0);
}
"""

        val STRUCT_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
in vec4 a_inst2;
uniform mat4 u_projView;
out vec3 v_normal;
out vec3 v_world;
out vec3 v_local;
out vec3 v_size;
flat out vec2 v_mat;

void main() {
    float yaw = a_inst0.w;
    float tx = a_inst1.w;
    float tz = a_inst2.x;
    float cy = cos(yaw), sy = sin(yaw);
    float cx = cos(tx), sx = sin(tx);
    float cz = cos(tz), sz = sin(tz);

    mat3 rotY = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy);
    mat3 rotX = mat3(1.0, 0.0, 0.0, 0.0, cx, -sx, 0.0, sx, cx);
    mat3 rotZ = mat3(cz, -sz, 0.0, sz, cz, 0.0, 0.0, 0.0, 1.0);
    mat3 rot = rotY * rotX * rotZ;

    vec3 scaled = a_position * a_inst1.xyz;
    vec3 world = a_inst0.xyz + rot * scaled;
    vec3 wn = normalize(rot * (a_normal / max(a_inst1.xyz, vec3(0.0001))));

    v_world = world;
    v_normal = wn;
    v_local = a_position;
    v_size = a_inst1.xyz;
    v_mat = a_inst2.yz;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val STRUCT_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in vec3 v_local;
in vec3 v_size;
flat in vec2 v_mat;
uniform vec3 u_camPos;
uniform vec3 u_colossusPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Terrain.GLSL_HEIGHT}
${Atmosphere.GLSL_FOG}
${Atmosphere.GLSL_PBR}
${ShadowMapper.GLSL_SHADOW_SAMPLE}

float hash21(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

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
    float detailFade = 1.0 - smoothstep(22.0, 92.0, camDist);
    float matId = v_mat.x;
    float seed = v_mat.y;

    // Ground contact ambient occlusion where masonry meets the desert floor.
    float aboveGround = v_world.y - terrainHeight(v_world.xz);
    float contactAO = mix(0.44, 1.0, smoothstep(-0.1, 1.35, aboveGround));

    // Sun-bleached cream/buff sandstone & warm travertine (cohesive with sanctuary architecture).
    vec3 stoneA = vec3(0.74, 0.63, 0.48);
    vec3 stoneB = vec3(0.64, 0.54, 0.42);
    vec3 stone = mix(stoneB, stoneA, seed);

    vec2 courseUv = vec2((v_world.x + v_world.z) * 0.42, v_world.y * 0.64);
    float row = floor(courseUv.y);
    courseUv.x += mod(row, 2.0) * 0.5;
    vec2 f = fract(courseUv);
    float mortar = smoothstep(0.025, 0.08, min(min(f.x, 1.0 - f.x), min(f.y, 1.0 - f.y)));
    float blockVar = 0.93 + 0.12 * hash21(floor(courseUv) + vec2(seed * 17.0));
    float stoneGrain = snoise(courseUv * 2.2) * 0.65 + snoise(courseUv * 5.0 + 3.2) * 0.35;
    float crack = smoothstep(0.03, 0.12, abs(snoise(courseUv * 1.8 + 7.4) - 0.5));
    float fineFactor = blockVar * (0.86 + 0.14 * mortar) * (0.92 + 0.14 * stoneGrain) * mix(0.84, 1.0, crack);
    stone *= mix(1.0, fineFactor, detailFade);

    // Burnished antique gold-bronze with oxidized turquoise-verdigris patina.
    float patina = smoothstep(0.42, 0.84, fract(seed * 6.3 + v_world.y * 0.15) * 0.6 + stoneGrain * 0.4);
    vec3 bronze = mix(vec3(0.70, 0.52, 0.25), vec3(0.24, 0.58, 0.52), patina) * mix(1.0, 0.92 + 0.14 * stoneGrain, detailFade);
    bool isBronze = matId >= 0.5 && matId < 1.5;
    vec3 base = matId < 0.5 ? stone : bronze;

    // Subtle edge bevel darkening on architectural blocks.
    vec3 a = abs(v_local) * 2.0;
    float second = a.x + a.y + a.z - max(a.x, max(a.y, a.z)) - min(a.x, min(a.y, a.z));
    float edgeAO = 1.0 - 0.26 * smoothstep(0.84, 1.0, second) * detailFade;
    base *= edgeAO;

    float dCol = length(v_world.xz - u_colossusPos.xz);
    float colShadow = mix(0.45, 1.0, smoothstep(5.0, 20.0, dCol));

    float bumpH = isBronze ? stoneGrain : (stoneGrain * 0.55 + mortar * 0.25 + crack * 0.20);
    vec3 surfN = perturbNormal(v_world, n, bumpH, (isBronze ? 0.14 : 0.28) * detailFade);
    float shadow = sampleShadow(v_world, n, u_lightDir);
    float roughness = isBronze ? mix(0.30, 0.72, patina) : mix(0.92, 0.72, stoneGrain);
    float metallic = isBronze ? (0.82 * (1.0 - patina * 0.65)) : 0.0;
    float ao = contactAO * mix(1.0, colShadow, 0.45);

    vec3 color = evalPBR(base, surfN, viewDir, u_lightDir, roughness, metallic, ao, shadow);

    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""

        val BOULDER_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
in vec4 a_inst2;
uniform mat4 u_projView;
out vec3 v_normal;
out vec3 v_world;
out float v_seed;

void main() {
    float yaw = a_inst0.w;
    float tilt = a_inst1.w;
    float cy = cos(yaw), sy = sin(yaw);
    float ct = cos(tilt), st = sin(tilt);
    mat3 rot = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy) *
               mat3(1.0, 0.0, 0.0, 0.0, ct, -st, 0.0, st, ct);

    vec3 scale = a_inst1.xyz;
    vec3 world = a_inst0.xyz + rot * (a_position * scale);
    v_world = world;
    v_normal = normalize(rot * (a_normal / max(scale, vec3(0.01))));
    v_seed = a_inst2.x;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val BOULDER_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in float v_seed;
uniform vec3 u_camPos;
uniform vec3 u_colossusPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Terrain.GLSL_HEIGHT}
${Atmosphere.GLSL_FOG}
${Atmosphere.GLSL_PBR}
${ShadowMapper.GLSL_SHADOW_SAMPLE}

float hash21(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

float rnoise(vec2 p) {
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
    float aboveGround = v_world.y - terrainHeight(v_world.xz);
    float contactAO = mix(0.38, 1.0, smoothstep(-0.15, 0.95, aboveGround));

    // Layered mineral veins & speckled rock micro-texture.
    vec2 ruv = v_world.xz * 0.85 + vec2(v_world.y * 1.2, v_seed * 13.0);
    float grain = rnoise(ruv * 2.2) * 0.6 + rnoise(ruv * 6.5) * 0.4;
    float vein = smoothstep(0.05, 0.18, abs(sin(v_world.y * 3.8 + grain * 2.6)));

    vec3 slate = vec3(0.54, 0.38, 0.28);
    vec3 sandstone = vec3(0.68, 0.54, 0.39);
    vec3 ironstone = vec3(0.60, 0.40, 0.27);
    vec3 rock = v_seed < 0.5
        ? mix(slate, sandstone, v_seed * 2.0)
        : mix(sandstone, ironstone, (v_seed - 0.5) * 2.0);
    rock *= (0.90 + 0.18 * grain) * mix(0.88, 1.0, vein);

    float dCol = length(v_world.xz - u_colossusPos.xz);
    float colShadow = mix(0.42, 1.0, smoothstep(5.0, 20.0, dCol));

    vec3 toCam = u_camPos - v_world;
    float camDist = length(toCam);
    vec3 viewDir = toCam / max(camDist, 0.0001);
    float detailFade = 1.0 - smoothstep(18.0, 78.0, camDist);

    vec3 surfN = perturbNormal(v_world, n, grain * 0.65 + vein * 0.35, 0.34 * detailFade);
    float shadow = sampleShadow(v_world, n, u_lightDir);
    float roughness = mix(0.88, 0.68, grain);
    float ao = contactAO * mix(1.0, colShadow, 0.45);

    vec3 color = evalPBR(rock, surfN, viewDir, u_lightDir, roughness, 0.0, ao, shadow);
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""

        const val BOULDER_DEPTH_VERTEX = """
in vec3 a_position;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_lightProjView;

void main() {
    float yaw = a_inst0.w;
    float tilt = a_inst1.w;
    float cy = cos(yaw), sy = sin(yaw);
    float ct = cos(tilt), st = sin(tilt);
    mat3 rot = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy) *
               mat3(1.0, 0.0, 0.0, 0.0, ct, -st, 0.0, st, ct);
    vec3 world = a_inst0.xyz + rot * (a_position * a_inst1.xyz);
    gl_Position = u_lightProjView * vec4(world, 1.0);
}
"""

        const val TREE_DEPTH_VERTEX = """
in vec3 a_position;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_lightProjView;

void main() {
    float yaw = a_inst1.x;
    float tilt = a_inst1.y;
    float cy = cos(yaw), sy = sin(yaw);
    float ct = cos(tilt), st = sin(tilt);
    mat3 rot = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy) *
               mat3(1.0, 0.0, 0.0, 0.0, ct, -st, 0.0, st, ct);
    vec3 world = a_inst0.xyz + rot * (a_position * a_inst0.w);
    gl_Position = u_lightProjView * vec4(world, 1.0);
}
"""

        val TREE_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in float a_sway;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform vec3 u_wind;
uniform float u_time;
out vec3 v_normal;
out vec3 v_world;
out float v_sway;
out float v_seed;

void main() {
    float yaw = a_inst1.x;
    float tilt = a_inst1.y;
    float cy = cos(yaw), sy = sin(yaw);
    float ct = cos(tilt), st = sin(tilt);
    mat3 rot = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy) *
               mat3(1.0, 0.0, 0.0, 0.0, ct, -st, 0.0, st, ct);

    vec3 world = a_inst0.xyz + rot * (a_position * a_inst0.w);
    float windWave = sin(u_time * 1.7 + a_inst0.x * 0.12 + a_inst0.z * 0.09 + a_inst1.z * 6.28);
    world.xz += u_wind.xz * (a_sway * a_sway * a_inst0.w * (0.14 + 0.08 * windWave));

    v_world = world;
    v_normal = normalize(rot * a_normal);
    v_sway = a_sway;
    v_seed = a_inst1.z;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val TREE_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in float v_sway;
in float v_seed;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    vec3 n = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    // Dark weathered petrified bark with subtle pale grey-olive lichen on upper branches.
    float barkRidge = 0.82 + 0.28 * sin(v_world.x * 9.0 + v_world.z * 9.0 + v_world.y * 2.5);
    vec3 bark = mix(vec3(0.14, 0.115, 0.095), vec3(0.20, 0.165, 0.13), v_seed) * barkRidge;
    bark = mix(bark, vec3(0.17, 0.21, 0.14), smoothstep(0.45, 0.85, n.y) * 0.45);

    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 2.8) * 0.22;

    vec3 color = bark * (diff * vec3(1.08, 0.90, 0.72) + sky * vec3(0.32, 0.38, 0.45)) + vec3(0.20, 0.21, 0.24) * rim;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""
    }
}
