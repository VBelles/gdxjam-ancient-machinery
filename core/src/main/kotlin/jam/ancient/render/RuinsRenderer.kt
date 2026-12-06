package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.ancient.world.Terrain
import jam.ancient.world.WorldProps
import kotlin.math.floor

/**
 * Instanced renderer for all solid [WorldProps] structures and rock formations around the camera:
 * - Multi-part ancient masonry (stepped plinths, architraves, broken walls, obelisks, gear teeth)
 * - Fluted stone columns and half-buried giant stone/bronze cogwheel drums
 * - Solid sculpted boulder clusters & rocky outcrops
 *
 * Instance buffers only rebuild when the camera crosses into a new [WorldProps.CELL_SIZE] cell.
 */
class RuinsRenderer(private val worldProps: WorldProps) : Disposable {
    private val boxMesh = cubeMesh()
    private val cylMesh = cylinderMesh(12)
    private val boulderMesh = facetedRockMesh()

    private val structShader = shader(STRUCT_VERTEX, STRUCT_FRAGMENT)
    private val boulderShader = shader(BOULDER_VERTEX, BOULDER_FRAGMENT)

    private val boxData = FloatArray(MAX_BOXES * 12)
    private val cylData = FloatArray(MAX_CYLS * 12)
    private val boulderData = FloatArray(MAX_BOULDERS * 12)

    private var boxCount = 0
    private var cylCount = 0
    private var boulderCount = 0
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
    }

    fun render(camera: Camera, colossusPos: Vector3, time: Float) {
        val cgx = floor(camera.position.x / WorldProps.CELL_SIZE).toInt()
        val cgz = floor(camera.position.z / WorldProps.CELL_SIZE).toInt()
        if (cgx != lastCellX || cgz != lastCellZ) {
            lastCellX = cgx
            lastCellZ = cgz
            rebuildAround(cgx, cgz)
            worldProps.pruneFarFrom(camera.position.x, camera.position.z, keepRadiusCells = 10)
        }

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
            boulderMesh.render(boulderShader, GL20.GL_TRIANGLES)
        }
    }

    private fun rebuildAround(cgx: Int, cgz: Int) {
        var bo = 0
        var co = 0
        var ro = 0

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
        }

        boxCount = bo / 12
        cylCount = co / 12
        boulderCount = ro / 12
        if (boxCount > 0) boxMesh.setInstanceData(boxData, 0, bo)
        if (cylCount > 0) cylMesh.setInstanceData(cylData, 0, co)
        if (boulderCount > 0) boulderMesh.setInstanceData(boulderData, 0, ro)
    }

    override fun dispose() {
        boxMesh.dispose()
        cylMesh.dispose()
        boulderMesh.dispose()
        structShader.dispose()
        boulderShader.dispose()
    }

    private companion object {
        // Circular ~240m radius (> 232m full fog dissolve) so structures emerge seamlessly from the mist.
        const val VIEW_RADIUS = 8
        const val VIEW_RADIUS_SQ = 74
        const val MAX_BOXES = 4800
        const val MAX_CYLS = 1400
        const val MAX_BOULDERS = 1800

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

    v_world = world;
    v_normal = normalize(rot * a_normal);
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
    vec3 viewDir = normalize(u_camPos - v_world);
    float matId = v_mat.x;
    float seed = v_mat.y;

    // Ground contact ambient occlusion where masonry meets the desert floor.
    float aboveGround = v_world.y - terrainHeight(v_world.xz);
    float contactAO = mix(0.42, 1.0, smoothstep(-0.1, 1.35, aboveGround));

    // Carved ashlar stone blocks with mortar courses, micro-grain, weathering cracks & moss.
    vec3 stoneA = vec3(0.24, 0.215, 0.175);
    vec3 stoneB = vec3(0.18, 0.195, 0.22);
    vec3 stone = mix(stoneB, stoneA, seed);

    vec2 courseUv = vec2((v_world.x + v_world.z) * 0.55, v_world.y * 0.95);
    float row = floor(courseUv.y);
    courseUv.x += mod(row, 2.0) * 0.5;
    vec2 f = fract(courseUv);
    float mortar = smoothstep(0.03, 0.08, min(min(f.x, 1.0 - f.x), min(f.y, 1.0 - f.y)));
    float blockVar = 0.82 + 0.30 * hash21(floor(courseUv) + vec2(seed * 17.0));
    float stoneGrain = snoise(courseUv * 3.8) * 0.65 + snoise(courseUv * 9.5 + 3.2) * 0.35;
    float crack = smoothstep(0.03, 0.12, abs(snoise(courseUv * 2.1 + 7.4) - 0.5));
    stone *= blockVar * (0.64 + 0.36 * mortar) * (0.76 + 0.42 * stoneGrain) * mix(0.62, 1.0, crack);
    // Moss & damp weathering near top ledges and dark streaks near ground.
    float moss = smoothstep(0.46, 0.86, n.y) * (0.45 + 0.55 * stoneGrain);
    stone = mix(stone, vec3(0.14, 0.23, 0.13), moss * 0.72);

    // Oxidized ancient bronze & verdigris metal trim / buried giant gears with metallic sheen.
    float patina = smoothstep(0.25, 0.78, fract(seed * 6.3 + v_world.y * 0.15) * 0.6 + stoneGrain * 0.4);
    vec3 bronze = mix(vec3(0.44, 0.27, 0.13), vec3(0.16, 0.36, 0.30), patina) * (0.82 + 0.30 * stoneGrain);
    bool isBronze = matId >= 0.5 && matId < 1.5;
    vec3 base = matId < 0.5 ? stone : bronze;

    // Subtle edge bevel darkening on architectural blocks.
    vec3 a = abs(v_local) * 2.0;
    float second = a.x + a.y + a.z - max(a.x, max(a.y, a.z)) - min(a.x, min(a.y, a.z));
    float edgeAO = 1.0 - 0.30 * smoothstep(0.84, 1.0, second);
    base *= edgeAO;

    float dCol = length(v_world.xz - u_colossusPos.xz);
    float colShadow = mix(0.45, 1.0, smoothstep(5.0, 20.0, dCol));

    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 3.0) * 0.22;
    vec3 halfVec = normalize(u_lightDir + viewDir);
    float spec = pow(max(dot(n, halfVec), 0.0), isBronze ? 24.0 : 10.0) * (isBronze ? 0.45 * (1.0 - patina * 0.55) : 0.05 * stoneGrain);

    vec3 color = base * (diff * vec3(1.12, 0.95, 0.76) * (0.6 + 0.4 * contactAO) + sky * vec3(0.36, 0.42, 0.50) * contactAO) * colShadow;
    color += vec3(0.95, 0.80, 0.62) * spec * contactAO + vec3(0.22, 0.22, 0.25) * rim * contactAO;

    float fogScale = 1.0;
    if (matId > 1.5) {
        // Faint ancient smoldering rune slit embedded in ruined sanctuary walls.
        float pulse = 0.80 + 0.25 * sin(u_time * 1.8 + seed * 6.28);
        color = vec3(1.65, 0.28, 0.06) * pulse;
        fogScale = 0.25;
    }

    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, fogScale);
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

    vec3 slate = vec3(0.18, 0.195, 0.225);
    vec3 sandstone = vec3(0.28, 0.23, 0.175);
    vec3 ironstone = vec3(0.26, 0.17, 0.13);
    vec3 rock = v_seed < 0.5
        ? mix(slate, sandstone, v_seed * 2.0)
        : mix(sandstone, ironstone, (v_seed - 0.5) * 2.0);
    rock *= (0.76 + 0.42 * grain) * mix(0.70, 1.0, vein);
    rock = mix(rock, vec3(0.145, 0.23, 0.125), smoothstep(0.46, 0.84, n.y) * (0.45 + 0.55 * grain));

    float dCol = length(v_world.xz - u_colossusPos.xz);
    float colShadow = mix(0.42, 1.0, smoothstep(5.0, 20.0, dCol));

    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    vec3 viewDir = normalize(u_camPos - v_world);
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 3.0) * 0.18;

    vec3 color = rock * (diff * vec3(1.12, 0.94, 0.76) * (0.6 + 0.4 * contactAO) + sky * vec3(0.36, 0.42, 0.50) * contactAO) * colShadow;
    color += vec3(0.20, 0.21, 0.24) * rim * contactAO;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""
    }
}
