package jam.colossusawake.game

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.math.collision.BoundingBox
import com.badlogic.gdx.utils.Disposable
import jam.colossusawake.render.shader
import jam.colossusawake.world.Terrain
import kotlin.math.sqrt

/** Endless desert terrain: a camera-centred grid displaced by [Terrain.height] and lit like the rest of the scene. */
class InfiniteGround(private val stretch: Float) : Disposable {
    private val tiles = Array(TILES * TILES) { BoundingBox().inf() }
    private val full = buildGrid(stretch, tiles, CELLS)
    private var coarse: Mesh? = null
    private val program = shader(VERTEX, FRAGMENT)

    /** Shockwave ripples: (x, z, radius, amplitude) for up to [FightFx.MAX_WAVES] waves. */
    val stomp = FloatArray(4)
    val wake = FloatArray(4)
    val ripples = FloatArray(FightFx.MAX_WAVES * 4)

    var paving = 0f

    /** Scales the distance used for fog, so the far sand can match a Colossus drawn with thinner haze. */
    var fogScale = 1f

    fun render(ctx: RenderContext, camera: Camera) {
        val camPos = camera.position
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        Gdx.gl.glCullFace(GL20.GL_BACK)
        program.bind()
        ctx.bindLandscape(program, camera.combined, camPos, fogScale)
        ctx.sandTexture.bind(0)
        program.setUniformi("u_sandTex", 0)
        program.setUniformf("u_origin", camPos.x, camPos.z)
        program.setUniformf("u_court", PuzzleWorld.HUB_X, PuzzleWorld.SANCT_Z, PuzzleWorld.CELL, paving)
        program.setUniformf("u_hazeEnd", 210f * (1f + stretch))
        program.setUniform4fv("u_waves", ripples, 0, ripples.size)
        program.setUniform4fv("u_stomp", stomp, 0, 4)
        program.setUniform4fv("u_wake", wake, 0, 4)

        // The procedural height field stays between -9 and 69 metres. Include
        // overlapping waves and the charge wake, and submit adjacent tiles together.
        val potato = Settings.preset == GraphicsQuality.POTATO
        val mesh = if (potato) coarse ?: buildGrid(stretch, tiles, CELLS / 2).also { coarse = it } else full
        val indices = if (potato) INDICES / 4 else INDICES
        mesh.bind(program)
        var start = 0
        for (i in tiles.indices) {
            val b = tiles[i]
            if (camera.frustum.boundsInFrustum(camPos.x + b.centerX, 30f, camPos.z + b.centerZ,
                    b.width * 0.5f, 46f, b.depth * 0.5f)) continue
            if (i > start) mesh.render(program, GL20.GL_TRIANGLES, start * indices, (i - start) * indices, false)
            start = i + 1
        }
        if (start < tiles.size) mesh.render(program, GL20.GL_TRIANGLES, start * indices, (tiles.size - start) * indices, false)
        mesh.unbind(program)
    }

    override fun dispose() {
        full.dispose()
        coarse?.dispose()
        program.dispose()
    }

    private companion object {
        const val CELLS = 220
        const val STEP = 2f

        const val TILES = 10
        const val TILE = CELLS / TILES
        const val INDICES = TILE * TILE * 6

        fun buildGrid(stretch: Float, tiles: Array<BoundingBox>, cells: Int): Mesh {
            val tileSize = cells / TILES
            val step = STEP * CELLS / cells
            val side = cells + 1
            val half = cells * step * 0.5f
            val verts = FloatArray(side * side * 3)
            var v = 0
            for (z in 0 until side) for (x in 0 until side) {
                // The camera translates the grid but never changes its radial spacing.
                val dx = x * step - half
                val dz = z * step - half
                val r = sqrt(dx * dx + dz * dz) / half
                val t = (r / 0.70f).coerceIn(0f, 1f)
                val outer = ((r - 0.70f) / 0.30f).coerceAtLeast(0f)
                val scale = 1f + stretch * (0.30f * t * t * (3f - 2f * t) + 0.70f * outer * outer)
                verts[v++] = dx * scale
                verts[v++] = 0f
                verts[v++] = dz * scale
            }
            val idx = ShortArray(cells * cells * 6)
            var i = 0
            for (tile in tiles.indices) {
                val x0 = (tile % TILES) * tileSize
                val z0 = (tile / TILES) * tileSize
                for (z in z0..z0 + tileSize) for (x in x0..x0 + tileSize) {
                    val a = z * side + x
                    tiles[tile].ext(verts[a * 3], 0f, verts[a * 3 + 2])
                    if (x == x0 + tileSize || z == z0 + tileSize) continue
                    val b = (a + 1).toShort()
                    val c = (a + side).toShort()
                    idx[i++] = a.toShort(); idx[i++] = c; idx[i++] = b
                    idx[i++] = b; idx[i++] = c; idx[i++] = (a + side + 1).toShort()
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
uniform vec4 u_waves[4];
uniform vec4 u_wake;
out vec3 v_worldPos;
out vec3 v_worldNormal;
out float v_ripple;

${Terrain.GLSL_HEIGHT}

float ripple(vec2 xz) {
    float r = 0.0;
    for (int i = 0; i < 4; i++) {
        vec4 w = u_waves[i];
        if (w.w <= 0.0) continue;
        float d = length(xz - w.xy) - w.z;
        if (d > 8.0 || d < -18.0) continue;
        r += w.w * (exp(-d * d / 6.0) - 0.5 * exp(-(d + 4.6) * (d + 4.6) / 5.0) + 0.22 * exp(-(d + 9.5) * (d + 9.5) / 7.0));
    }
    return r;
}

float wakeHeight(vec2 xz) {
    if (u_wake.w <= 0.0) return 0.0;
    vec2 p = xz - u_wake.xy;
    float d = dot(p,p) / (u_wake.z * u_wake.z);
    return -u_wake.w * (1.0 - smoothstep(0.0, 1.0, d));
}

float groundHeight(vec2 xz) { return terrainHeight(xz) + ripple(xz) + wakeHeight(xz); }

void main() {
    vec2 xz = a_position.xz + u_origin;
    // Filter the normal over a wider footprint as the stretched grid gets coarser.
    float e = mix(0.8, 14.0, smoothstep(70.0, 250.0, length(xz - u_origin)));
    float hl = groundHeight(xz - vec2(e, 0.0));
    float hr = groundHeight(xz + vec2(e, 0.0));
    float hd = groundHeight(xz - vec2(0.0, e));
    float hu = groundHeight(xz + vec2(0.0, e));
    v_worldNormal = normalize(vec3(hl - hr, 2.0 * e, hd - hu));
    v_ripple = ripple(xz);
    v_worldPos = vec3(xz.x, terrainHeight(xz) + v_ripple + wakeHeight(xz), xz.y);
    gl_Position = u_projView * vec4(v_worldPos, 1.0);
}
"""

        val FRAGMENT = """
in vec3 v_worldPos;
in vec3 v_worldNormal;
in float v_ripple;
out vec4 fragColor;

uniform sampler2D u_sandTex;
uniform vec4 u_court;
uniform vec4 u_stomp;
uniform vec4 u_waves[4];
uniform float u_hazeEnd;
#define DESERT_GROUND
${Shaders.LANDSCAPE}

void main() {
    vec3 N = normalize(v_worldNormal);
    vec3 sand = srgbToLinear(texture(u_sandTex, v_worldPos.xz / 22.0).rgb);
    float macro = 0.5 + 0.5 * sin(v_worldPos.x * 0.021 + cos(v_worldPos.z * 0.017) * 1.6);
    sand *= mix(0.88, 1.06, macro);
    float strata = 0.5 + 0.5 * sin(v_worldPos.y * 0.7 + (v_worldPos.x + v_worldPos.z) * 0.04);
    vec3 cliff = srgbToLinear(mix(vec3(0.64, 0.47, 0.34), vec3(0.76, 0.64, 0.48), strata));
    float slope = smoothstep(0.16, 0.45, 1.0 - N.y);
    vec3 albedo = mix(sand, cliff, slope) * (1.0 + clamp(v_ripple, 0.0, 1.0) * 0.14 - clamp(-v_ripple, 0.0, 1.0) * 0.45);
    // Stone paving is flush with the terrain, with the same cell centres as the
    // mechanisms. Fade subpixel joints and let sand reclaim the broken edges.
    vec2 grid = (v_worldPos.xz - u_court.xy) / u_court.z;
    vec2 cell = floor(grid + 0.5);
    vec2 local = (grid - cell) * u_court.z;
    vec2 seam = 0.5 * u_court.z - abs(local);
    float aa = max(0.002, max(fwidth(grid.x), fwidth(grid.y)) * u_court.z);
    vec2 wing = abs(cell) - vec2(${PuzzleWorld.SIDE_OFFSET}.0, 0.0);
    vec2 north = abs(cell + vec2(0.0, ${PuzzleWorld.NORTH_OFFSET}.0));
    float edgeCell = min(max(abs(wing.x), wing.y), max(north.x, north.y));
    if (u_court.w > 0.0 && edgeCell <= 6.0) {
        float seed = fract(sin(dot(cell, vec2(15.27, 73.61))) * 4375.3);
        float coverage = u_court.w * (edgeCell < 6.0 ? 1.0 : smoothstep(0.22, 0.8, seed));
        float detail = 1.0 - smoothstep(0.08, 0.32, aa);
        float d = min(min(seam.x, seam.y), (seam.x + seam.y - 0.105) * 0.707);
        float joint = 1.0 - smoothstep(-0.45 * aa, 0.018 + 0.55 * aa, d);
        float bevel = 1.0 - smoothstep(0.02, 0.075 + aa, d);
        vec2 rim = sign(local) * (1.0 - smoothstep(vec2(0.0), vec2(0.09 + aa), seam));
        vec3 tile = mix(vec3(0.49, 0.365, 0.245), vec3(0.64, 0.525, 0.375), seed);
        float vein = sin(local.y * 19.0 + local.x * 7.0 + 5.0 * sin(seed * 31.0 + local.x * 2.0));
        tile *= 0.78 + 0.59 * sand + vein * 0.016 * detail;
        tile *= 1.0 + detail * (0.19 * bevel - 0.65 * joint);
        N = normalize(N + vec3(rim.x, 0.0, rim.y) * 0.40 * detail * coverage);
        albedo = mix(albedo, tile, coverage);
    }
    vec3 lit = evalThreeStandardLighting(v_worldPos, N, albedo, 0.94, 0.0, vec3(0.0), 1.0);
    // Anchor the fissures in world space. Only the leading crest of a damaging
    // wave heats up, never the trailing ripples or a sentinel's shallow wake.
    float heat = 0.0;
    float rim = 0.0;
    if (u_stomp.w > 0.0) {
        float d = length(v_worldPos.xz - u_stomp.xy) / u_stomp.z;
        heat = (1.0 - smoothstep(0.94, 1.0, d)) * u_stomp.w;
        rim = smoothstep(0.78, 0.97, d) * heat;
    }
    if (v_ripple > 0.001) {
        for (int i = 0; i < 4; i++) {
            vec4 w = u_waves[i];
            if (w.w <= 0.0) continue;
            float d = abs(length(v_worldPos.xz - w.xy) - w.z);
            float front = 1.0 - smoothstep(0.4, ${ColossusFight.WAVE_HIT_HALF}, d);
            heat = max(heat, front);
            rim = max(rim, front * front);
        }
    }
    if (heat > 0.0) {
        vec2 p = v_worldPos.xz;
        // Distance to the two closest rock centres gives irregular, connected cracks.
        vec2 q = p * 0.62 + 0.045 * sin(p.yx * 5.3) + 0.025 * sin(p * 8.3 + p.yx);
        vec2 cellId = floor(q);
        vec2 nearest = vec2(8.0);
        for (int j = -1; j <= 1; j++) {
            for (int i = -1; i <= 1; i++) {
                vec2 offset = vec2(float(i), float(j));
                vec2 id = cellId + offset;
                vec2 h = fract(id * vec2(0.1031, 0.1137));
                h += dot(h, h.yx + 19.19);
                vec2 delta = offset + 0.15 + 0.7 * fract(h * (h + h.yx)) - fract(q);
                float dist2 = dot(delta, delta);
                nearest = vec2(min(nearest.x, dist2), min(nearest.y, max(nearest.x, dist2)));
            }
        }
        float fissure = sqrt(nearest.y) - sqrt(nearest.x);
        float glow = 1.0 - smoothstep(0.01, 0.085 + min(aa, 0.08), fissure);
        lit = mix(lit, vec3(0.085, 0.012, 0.006), min(1.0, heat * 1.65));
        lit += heat * vec3(2.9, 0.17, 0.003) * glow * glow + rim * vec3(0.85, 0.048, 0.002);
    }
    vec3 toP = v_worldPos - u_camPos;
    float edge = smoothstep(0.55 * u_hazeEnd, u_hazeEnd, length(toP.xz));
    fragColor = vec4(landscapeColor(lit, toP, edge), 1.0);
}
"""
    }
}
