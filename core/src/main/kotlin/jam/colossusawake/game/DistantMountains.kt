package jam.colossusawake.game

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.utils.Disposable
import jam.colossusawake.render.Atmosphere
import jam.colossusawake.render.ColossusRenderer
import jam.colossusawake.render.shader

/**
 * Three rings of procedural ridges far beyond the playable ground (mesas, then ranges, then pale peaks), drawn
 * right after the sky and dissolving into the sky's own horizon haze so the desert has a skyline. Like the sky they
 * are centred on the camera: the world stays endless and they can never be reached.
 */
class DistantMountains : Disposable {
    private val mesh = buildMesh()
    private val program = shader(VERTEX, FRAGMENT)
    private val proj = Matrix4()
    private val projView = Matrix4()

    fun render(camera: PerspectiveCamera) {
        proj.setToProjection(2f, 6000f, camera.fieldOfView, camera.viewportWidth / camera.viewportHeight)
        projView.set(proj).mul(camera.view)
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        program.bind()
        program.setUniformMatrix("u_projView", projView)
        program.setUniformf("u_camPos", camera.position)
        program.setUniformf("u_lightDir", Atmosphere.lightDir)
        program.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        mesh.render(program, GL20.GL_TRIANGLES)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    override fun dispose() {
        mesh.dispose()
        program.dispose()
    }

    companion object {
        private const val SEGMENTS = 720
        private const val LAYERS = 3

        /** Sky horizon colour, identical to the mist band of the sky shader. */
        const val HAZE_GLSL = """
vec3 horizonHaze(vec3 dir, vec3 lightDir, vec3 fog) {
    float sunDot = max(dot(dir, lightDir), 0.0);
    vec3 coolHaze = vec3(0.56, 0.66, 0.78);
    vec3 warmHaze = vec3(0.95, 0.78, 0.56);
    vec3 horizonCol = mix(coolHaze, fog, 0.72);
    return mix(horizonCol, warmHaze, pow(sunDot, 3.0) * 0.68);
}
"""

        private fun buildMesh(): Mesh {
            // Far layers first so nearer ridges paint over them.
            val verts = FloatArray(LAYERS * (SEGMENTS + 1) * 2 * 3)
            var v = 0
            for (l in LAYERS - 1 downTo 0) for (i in 0..SEGMENTS) {
                val a = i * MathUtils.PI2 / SEGMENTS
                for (top in 0..1) {
                    verts[v++] = a
                    verts[v++] = top.toFloat()
                    verts[v++] = l.toFloat()
                }
            }
            val idx = ShortArray(LAYERS * SEGMENTS * 6)
            var k = 0
            for (l in 0 until LAYERS) for (i in 0 until SEGMENTS) {
                val b = (l * (SEGMENTS + 1) + i) * 2
                idx[k++] = b.toShort(); idx[k++] = (b + 2).toShort(); idx[k++] = (b + 1).toShort()
                idx[k++] = (b + 1).toShort(); idx[k++] = (b + 2).toShort(); idx[k++] = (b + 3).toShort()
            }
            return Mesh(true, verts.size / 3, idx.size, VertexAttribute(VertexAttributes.Usage.Position, 3, "a_position")).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        private const val NOISE = """
float mhash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float mnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 w = f * f * (3.0 - 2.0 * f);
    return mix(mix(mhash(i), mhash(i + vec2(1.0, 0.0)), w.x), mix(mhash(i + vec2(0.0, 1.0)), mhash(i + vec2(1.0, 1.0)), w.x), w.y);
}
float ridged(vec2 p) {
    float s = 0.0;
    float a = 0.55;
    float prev = 1.0;
    for (int i = 0; i < 5; i++) {
        float n = 1.0 - abs(mnoise(p) * 2.0 - 1.0);
        n *= n;
        s += n * a * prev;
        prev = n;
        p = p * 2.1 + vec2(3.1, 1.7);
        a *= 0.5;
    }
    return s;
}
// Layer 0: low mesas, 1: rocky ranges, 2: tall pale peaks.
float layerRadius(int l) { return l == 0 ? 900.0 : (l == 1 ? 1400.0 : 2100.0); }
float ridgeHeight(vec2 dir, int l) {
    float fl = float(l);
    vec2 p = dir * (l == 0 ? 7.0 : (l == 1 ? 5.0 : 3.6)) + vec2(fl * 17.3, fl * 9.1);
    float mass = smoothstep(0.25, 0.75, mnoise(dir * 1.7 + vec2(fl * 5.0, 2.0)));
    float r = ridged(p);
    float h;
    if (l == 0) {
        // Mesas: flattened tops and steep flanks.
        float m = smoothstep(0.35, 0.55, r);
        h = 62.0 * (0.15 + m * 0.85) * (0.3 + 0.7 * mass);
    } else if (l == 1) {
        h = 195.0 * (0.12 + r * 0.95) * (0.35 + 0.65 * mass);
    } else {
        h = 370.0 * (0.18 + r) * (0.45 + 0.55 * mass);
    }
    return h;
}
"""

        private val VERTEX = """
in vec3 a_position;
uniform mat4 u_projView;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
out vec3 v_world;
out float v_frac;
out float v_shade;
flat out int v_layer;
$NOISE
void main() {
    int l = int(a_position.z + 0.5);
    float a = a_position.x;
    vec2 dir = vec2(cos(a), sin(a));
    float h = ridgeHeight(dir, l);
    float e = 0.004;
    float hl = ridgeHeight(vec2(cos(a - e), sin(a - e)), l);
    float hr = ridgeHeight(vec2(cos(a + e), sin(a + e)), l);
    float R = layerRadius(l);
    // Flank normal from the ridge slope along the ring, tilted outward/up, lit by the sun.
    vec3 tangent = vec3(-dir.y, 0.0, dir.x);
    float slope = (hr - hl) / (2.0 * e * R);
    vec3 n = normalize(-tangent * slope + vec3(-dir.x, 0.0, -dir.y) * 0.6 + vec3(0.0, 0.8, 0.0));
    v_shade = 0.55 + 0.6 * max(dot(n, u_lightDir), 0.0);
    float y = a_position.y > 0.5 ? h : -220.0;
    v_frac = a_position.y > 0.5 ? 1.0 : 0.0;
    v_layer = l;
    v_world = vec3(u_camPos.x + dir.x * R, y, u_camPos.z + dir.y * R);
    gl_Position = u_projView * vec4(v_world, 1.0);
}
"""

        private val FRAGMENT = """
in vec3 v_world;
in float v_frac;
in float v_shade;
flat in int v_layer;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
out vec4 fragColor;
$NOISE
${ColossusRenderer.DISPLAY_GLSL}
$HAZE_GLSL
void main() {
    vec3 toP = v_world - u_camPos;
    vec3 dir = normalize(toP);
    float ang = atan(toP.z, toP.x);
    float gullies = mnoise(vec2(ang * 260.0, v_world.y * 0.045)) * 0.6 + mnoise(vec2(ang * 900.0, v_world.y * 0.12)) * 0.4;
    float hf = clamp(v_world.y / (v_layer == 0 ? 62.0 : (v_layer == 1 ? 195.0 : 370.0)), 0.0, 1.0);
    vec3 low = vec3(0.56, 0.38, 0.26);
    vec3 high = vec3(0.78, 0.60, 0.44);
    vec3 rock = mix(low, high, hf) * v_shade * (0.85 + 0.3 * gullies);
    float base = v_layer == 0 ? 0.42 : (v_layer == 1 ? 0.6 : 0.74);
    float haze = base + (1.0 - hf) * (1.0 - hf) * 0.35;
    // Valley floor mist: below the ground line everything melts into the horizon band.
    haze = mix(haze, 1.0, smoothstep(v_layer == 0 ? 34.0 : 48.0, -20.0, v_world.y));
    vec3 col = mix(rock, horizonHaze(dir, u_lightDir, u_fog), clamp(haze, 0.0, 1.0));
    fragColor = vec4(displayEncode(col), 1.0);
}
"""
    }
}
