package jam.colossusawake.game

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.colossusawake.render.shader
import jam.colossusawake.world.Terrain
import kotlin.math.floor

/** Endless desert terrain: a camera-snapped grid displaced by [Terrain.height] and lit like the rest of the scene. */
class InfiniteGround : Disposable {
    private val mesh = buildGrid()
    private val program = shader(VERTEX, FRAGMENT)

    /** Shockwave ripples: (x, z, radius, amplitude) for up to [FightFx.MAX_WAVES] waves. */
    val ripples = FloatArray(FightFx.MAX_WAVES * 4)

    /** Pushes the outer grid out quadratically (0 = flat grid) so far-off shapes have ground to stand on. */
    var stretch = 0f

    /** Scales the distance used for fog, so the far sand can match a Colossus drawn with thinner haze. */
    var fogScale = 1f

    fun render(ctx: RenderContext, projView: com.badlogic.gdx.math.Matrix4, camPos: Vector3) {
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        Gdx.gl.glCullFace(GL20.GL_BACK)
        program.bind()
        ctx.bindCommonLighting(program, projView, camPos)
        ctx.sandTexture.bind(0)
        program.setUniformi("u_sandTex", 0)
        program.setUniformf("u_origin", floor(camPos.x / STEP) * STEP, floor(camPos.z / STEP) * STEP)
        program.setUniformf("u_stretch", stretch)
        program.setUniformf("u_hazeEnd", 205f * (1f + stretch * 1.6f))
        program.setUniformf("u_fogScale", fogScale)
        program.setUniform4fv("u_waves", ripples, 0, ripples.size)
        program.setUniformf("u_hzLight", jam.colossusawake.render.Atmosphere.lightDir)
        val f = jam.colossusawake.render.Atmosphere.fog
        program.setUniformf("u_hzFog", f.r, f.g, f.b)
        mesh.render(program, GL20.GL_TRIANGLES)
    }

    override fun dispose() {
        mesh.dispose()
        program.dispose()
    }

    private companion object {
        const val CELLS = 220
        const val STEP = 2f

        fun buildGrid(): Mesh {
            val side = CELLS + 1
            val half = CELLS * STEP * 0.5f
            val verts = FloatArray(side * side * 3)
            var v = 0
            for (z in 0 until side) for (x in 0 until side) {
                verts[v++] = x * STEP - half
                verts[v++] = 0f
                verts[v++] = z * STEP - half
            }
            val idx = ShortArray(CELLS * CELLS * 6)
            var i = 0
            for (z in 0 until CELLS) for (x in 0 until CELLS) {
                val a = (z * side + x).toShort()
                val b = (a + 1).toShort()
                val c = ((z + 1) * side + x).toShort()
                val d = (c + 1).toShort()
                idx[i++] = a; idx[i++] = c; idx[i++] = b
                idx[i++] = b; idx[i++] = c; idx[i++] = d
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
uniform float u_stretch;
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

float groundHeight(vec2 xz) { return terrainHeight(xz) + ripple(xz); }

void main() {
    float r = length(a_position.xz) / ${CELLS * STEP * 0.5f};
    vec2 xz = a_position.xz * (1.0 + u_stretch * r * r) + u_origin;
    float e = 0.8;
    float hl = groundHeight(xz - vec2(e, 0.0));
    float hr = groundHeight(xz + vec2(e, 0.0));
    float hd = groundHeight(xz - vec2(0.0, e));
    float hu = groundHeight(xz + vec2(0.0, e));
    v_worldNormal = normalize(vec3(hl - hr, 2.0 * e, hd - hu));
    v_ripple = ripple(xz);
    v_worldPos = vec3(xz.x, terrainHeight(xz) + v_ripple, xz.y);
    gl_Position = u_projView * vec4(v_worldPos, 1.0);
}
"""

        val FRAGMENT = """
in vec3 v_worldPos;
in vec3 v_worldNormal;
in float v_ripple;
out vec4 fragColor;

uniform sampler2D u_sandTex;
uniform vec3 u_hzLight;
uniform vec3 u_hzFog;
uniform float u_hazeEnd;
uniform float u_fogScale;

${Shaders.GLSL_THREE_PBR_COMMON}
${jam.colossusawake.render.ColossusRenderer.DISPLAY_GLSL}
${DistantMountains.HAZE_GLSL}

void main() {
    vec3 N = normalize(v_worldNormal);
    vec3 sand = srgbToLinear(texture(u_sandTex, v_worldPos.xz / 22.0).rgb);
    float macro = 0.5 + 0.5 * sin(v_worldPos.x * 0.021 + cos(v_worldPos.z * 0.017) * 1.6);
    sand *= mix(0.88, 1.06, macro);
    float strata = 0.5 + 0.5 * sin(v_worldPos.y * 0.7 + (v_worldPos.x + v_worldPos.z) * 0.04);
    vec3 cliff = srgbToLinear(mix(vec3(0.64, 0.47, 0.34), vec3(0.76, 0.64, 0.48), strata));
    float slope = smoothstep(0.16, 0.45, 1.0 - N.y);
    vec3 albedo = mix(sand, cliff, slope) * (1.0 + clamp(v_ripple, 0.0, 1.0) * 0.14 - clamp(-v_ripple, 0.0, 1.0) * 0.45);
    vec3 lit = evalThreeStandardLighting(v_worldPos, N, albedo, 0.94, 0.0, vec3(0.0), 1.0);
    lit = applyFogExp2(lit, u_camPos + (v_worldPos - u_camPos) * u_fogScale);
    lit = ACESFilmicToneMapping(lit);
    vec3 outCol = linearToSRGB(lit);
    // The far edge of the grid melts into the sky's horizon haze, in front of the distant ranges.
    vec3 toP = v_worldPos - u_camPos;
    float edge = smoothstep(u_hazeEnd * 0.39, u_hazeEnd, length(toP.xz));
    outCol = mix(outCol, displayEncode(horizonHaze(normalize(vec3(toP.x, 0.0, toP.z)), u_hzLight, u_hzFog)), edge);
    fragColor = vec4(outCol, 1.0);
}
"""
    }
}
