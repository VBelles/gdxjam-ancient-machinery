package jam.colossusawake.game

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.colossusawake.render.shader
import kotlin.math.sqrt

/**
 * Camera-facing soft particles with noise-eroded edges that dissolve as they age: dust and smoke
 * (alpha blended), glow wisps and velocity-stretched sparks (additive), plus per-frame plasma sprites.
 */
class SoftParticles : Disposable {
    private val cap = MAX
    private val px = FloatArray(cap); private val py = FloatArray(cap); private val pz = FloatArray(cap)
    private val vx = FloatArray(cap); private val vy = FloatArray(cap); private val vz = FloatArray(cap)
    private val age = FloatArray(cap); private val life = FloatArray(cap)
    private val s0 = FloatArray(cap); private val s1 = FloatArray(cap)
    private val cr = FloatArray(cap); private val cg = FloatArray(cap); private val cb = FloatArray(cap)
    private val alpha = FloatArray(cap); private val grav = FloatArray(cap); private val drag = FloatArray(cap)
    private val kind = IntArray(cap); private val seed = FloatArray(cap)
    private val alive = BooleanArray(cap)
    private var next = 0

    private val spr = FloatArray(MAX_SPRITES * 9)
    private var sprCount = 0

    private val verts = FloatArray((cap + MAX_SPRITES) * 4 * STRIDE)
    private val mesh = Mesh(
        false, (cap + MAX_SPRITES) * 4, (cap + MAX_SPRITES) * 6,
        VertexAttribute(VertexAttributes.Usage.Position, 3, "a_position"),
        VertexAttribute(VertexAttributes.Usage.TextureCoordinates, 2, "a_texCoord0"),
        VertexAttribute(VertexAttributes.Usage.ColorUnpacked, 4, "a_color"),
        VertexAttribute(VertexAttributes.Usage.Generic, 3, "a_params"),
    ).apply {
        val n = cap + MAX_SPRITES
        val idx = ShortArray(n * 6)
        for (i in 0 until n) {
            val b = i * 4
            idx[i * 6] = b.toShort(); idx[i * 6 + 1] = (b + 1).toShort(); idx[i * 6 + 2] = (b + 2).toShort()
            idx[i * 6 + 3] = (b + 2).toShort(); idx[i * 6 + 4] = (b + 3).toShort(); idx[i * 6 + 5] = b.toShort()
        }
        setIndices(idx)
    }
    private val program = shader(VERT, FRAG)
    private val right = Vector3()
    private val up = Vector3()
    private val ax = Vector3()
    private val side = Vector3()
    private val toCam = Vector3()
    private var clock = 0f

    fun reset() {
        alive.fill(false)
        sprCount = 0
    }

    fun emit(
        k: Int, x: Float, y: Float, z: Float, velX: Float, velY: Float, velZ: Float, lifetime: Float,
        size0: Float, size1: Float, hex: Int, a: Float, gravity: Float = 0f, dragK: Float = 0f, intensity: Float = 1f,
    ) {
        val i = next
        next = (next + 1) % cap
        alive[i] = true
        kind[i] = k
        px[i] = x; py[i] = y; pz[i] = z
        vx[i] = velX; vy[i] = velY; vz[i] = velZ
        age[i] = 0f; life[i] = lifetime
        s0[i] = size0; s1[i] = size1
        cr[i] = ((hex shr 16) and 0xff) / 255f * intensity
        cg[i] = ((hex shr 8) and 0xff) / 255f * intensity
        cb[i] = (hex and 0xff) / 255f * intensity
        alpha[i] = a; grav[i] = gravity; drag[i] = dragK
        seed[i] = MathUtils.random(0f, 64f)
    }

    fun emit(k: Int, p: Vector3, velX: Float, velY: Float, velZ: Float, lifetime: Float, size0: Float, size1: Float, hex: Int, a: Float, gravity: Float = 0f, dragK: Float = 0f, intensity: Float = 1f) =
        emit(k, p.x, p.y, p.z, velX, velY, velZ, lifetime, size0, size1, hex, a, gravity, dragK, intensity)

    /** One-frame sprite (the orb's plasma body); cleared after the next [render]. */
    fun sprite(k: Int, p: Vector3, size: Float, hex: Int, a: Float, seedValue: Float, intensity: Float = 1f) {
        if (sprCount >= MAX_SPRITES) return
        val o = sprCount * 9
        spr[o] = p.x; spr[o + 1] = p.y; spr[o + 2] = p.z; spr[o + 3] = size
        spr[o + 4] = ((hex shr 16) and 0xff) / 255f * intensity
        spr[o + 5] = ((hex shr 8) and 0xff) / 255f * intensity
        spr[o + 6] = (hex and 0xff) / 255f * intensity
        spr[o + 7] = a; spr[o + 8] = k + seedValue * 0.001f
        sprCount++
    }

    fun update(dt: Float) {
        clock += dt
        for (i in 0 until cap) {
            if (!alive[i]) continue
            age[i] += dt
            if (age[i] >= life[i]) { alive[i] = false; continue }
            vy[i] -= grav[i] * dt
            if (drag[i] > 0f) {
                val d = 1f / (1f + drag[i] * dt)
                vx[i] *= d; vy[i] *= d; vz[i] *= d
            }
            px[i] += vx[i] * dt; py[i] += vy[i] * dt; pz[i] += vz[i] * dt
            val floor = if (kind[i] == SPARK) 0.04f else currentSize(i) * 0.32f
            if (py[i] < floor) {
                py[i] = floor
                vy[i] = kotlin.math.abs(vy[i]) * (if (kind[i] == SPARK) 0.35f else 0.05f)
                vx[i] *= 0.7f; vz[i] *= 0.7f
            }
        }
    }

    private fun currentSize(i: Int): Float {
        val u = age[i] / life[i]
        return MathUtils.lerp(s0[i], s1[i], 1f - (1f - u) * (1f - u))
    }

    private var vi = 0

    private fun quad(cx: Float, cy: Float, cz: Float, rx: Float, ry: Float, rz: Float, ux: Float, uy: Float, uz: Float, r: Float, g: Float, b: Float, a: Float, k: Float, sd: Float, u: Float) {
        corner(cx - rx - ux, cy - ry - uy, cz - rz - uz, 0f, 0f, r, g, b, a, k, sd, u)
        corner(cx + rx - ux, cy + ry - uy, cz + rz - uz, 1f, 0f, r, g, b, a, k, sd, u)
        corner(cx + rx + ux, cy + ry + uy, cz + rz + uz, 1f, 1f, r, g, b, a, k, sd, u)
        corner(cx - rx + ux, cy - ry + uy, cz - rz + uz, 0f, 1f, r, g, b, a, k, sd, u)
    }

    private fun corner(x: Float, y: Float, z: Float, s: Float, t: Float, r: Float, g: Float, b: Float, a: Float, k: Float, sd: Float, u: Float) {
        val v = verts
        var o = vi
        v[o++] = x; v[o++] = y; v[o++] = z; v[o++] = s; v[o++] = t
        v[o++] = r; v[o++] = g; v[o++] = b; v[o++] = a
        v[o++] = k; v[o++] = sd; v[o++] = u
        vi = o
    }

    /** Builds the quads of one blend group (additive or not) and returns how many were written. */
    private fun build(cam: Camera, additive: Boolean): Int {
        vi = 0
        var n = 0
        for (i in 0 until cap) {
            if (!alive[i]) continue
            val k = kind[i]
            if ((k != SMOKE) != additive) continue
            val u = age[i] / life[i]
            val sz = currentSize(i)
            val fadeIn = if (u < 0.1f) u / 0.1f else 1f
            val a = alpha[i] * fadeIn * (1f - u * u)
            if (k == SPARK) {
                ax.set(vx[i], vy[i], vz[i])
                val sp = ax.len()
                if (sp < 1e-3f) ax.set(up) else ax.scl(1f / sp)
                toCam.set(cam.position).sub(px[i], py[i], pz[i]).nor()
                side.set(ax).crs(toCam)
                if (side.len2() < 1e-6f) side.set(right) else side.nor()
                val len = sz * (1.2f + sp * 0.09f)
                quad(
                    px[i], py[i], pz[i],
                    side.x * sz * 0.5f, side.y * sz * 0.5f, side.z * sz * 0.5f,
                    ax.x * len, ax.y * len, ax.z * len,
                    cr[i], cg[i], cb[i], a, k.toFloat(), seed[i], u,
                )
            } else {
                val rot = seed[i] + age[i] * (if (seed[i] > 32f) 0.6f else -0.6f)
                val c = MathUtils.cos(rot) * sz
                val s = MathUtils.sin(rot) * sz
                quad(
                    px[i], py[i], pz[i],
                    right.x * c + up.x * s, right.y * c + up.y * s, right.z * c + up.z * s,
                    -right.x * s + up.x * c, -right.y * s + up.y * c, -right.z * s + up.z * c,
                    cr[i], cg[i], cb[i], a, k.toFloat(), seed[i], u,
                )
            }
            n++
        }
        if (additive) {
            for (j in 0 until sprCount) {
                val o = j * 9
                val sz = spr[o + 3]
                val kk = spr[o + 8].toInt()
                quad(
                    spr[o], spr[o + 1], spr[o + 2],
                    right.x * sz, right.y * sz, right.z * sz,
                    up.x * sz, up.y * sz, up.z * sz,
                    spr[o + 4], spr[o + 5], spr[o + 6], spr[o + 7], kk.toFloat(), (spr[o + 8] - kk) * 1000f, clock,
                )
                n++
            }
        }
        return n
    }

    fun render(cam: Camera, fogColorLinear: Vector3, fogDensity: Float) {
        right.set(cam.direction).crs(cam.up).nor()
        up.set(right).crs(cam.direction).nor()
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        program.bind()
        program.setUniformMatrix("u_projView", cam.combined)
        program.setUniformf("u_camPos", cam.position)
        program.setUniformf("u_fogColor", sqrt(fogColorLinear.x), sqrt(fogColorLinear.y), sqrt(fogColorLinear.z))
        program.setUniformf("u_fogDensity", fogDensity)
        for (additive in booleanArrayOf(false, true)) {
            val n = build(cam, additive)
            if (n == 0) continue
            if (additive) Gdx.gl.glBlendFunc(GL20.GL_ONE, GL20.GL_ONE_MINUS_SRC_ALPHA)
            else Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
            mesh.setVertices(verts, 0, n * 4 * STRIDE)
            mesh.render(program, GL20.GL_TRIANGLES, 0, n * 6)
        }
        sprCount = 0
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    override fun dispose() {
        mesh.dispose()
        program.dispose()
    }

    companion object {
        /** Alpha-blended dust / smoke puff. */
        const val SMOKE = 0
        /** Additive glow wisp. */
        const val GLOW = 1
        /** Additive spark stretched along its velocity. */
        const val SPARK = 2
        /** Additive swirling plasma ball (sprites only). */
        const val PLASMA = 3
        /** Additive soft halo (sprites only). */
        const val GLOW_SPRITE = 4
        private const val MAX = 2400
        private const val MAX_SPRITES = 20 // Joint halos share the orb sprite batch.
        private const val STRIDE = 12

        private const val VERT = """
in vec3 a_position;
in vec2 a_texCoord0;
in vec4 a_color;
in vec3 a_params;
uniform mat4 u_projView;
uniform vec3 u_camPos;
uniform float u_fogDensity;
out vec2 v_uv;
out vec4 v_color;
out vec3 v_params;
out float v_fog;
void main() {
    v_uv = a_texCoord0;
    v_color = a_color;
    v_params = a_params;
    float d = length(u_camPos - a_position);
    v_fog = clamp(1.0 - exp(-u_fogDensity * u_fogDensity * d * d), 0.0, 1.0);
    gl_Position = u_projView * vec4(a_position, 1.0);
}
"""

        private const val FRAG = """
in vec2 v_uv;
in vec4 v_color;
in vec3 v_params;
in float v_fog;
uniform vec3 u_fogColor;
out vec4 fragColor;

float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 w = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), w.x), mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), w.x), w.y);
}
float fbm(vec2 p) {
    float s = 0.0;
    float a = 0.5;
    for (int i = 0; i < 4; i++) { s += a * vnoise(p); p = p * 2.03 + vec2(1.7, 9.2); a *= 0.5; }
    return s;
}

void main() {
    int kind = int(v_params.x + 0.5);
    float seed = v_params.y;
    float u = v_params.z;
    vec2 q = v_uv * 2.0 - 1.0;
    float r = length(q);
    vec3 col = v_color.rgb;
    float a;
    if (kind == 2) {
        float across = 1.0 - abs(q.x);
        float along = 1.0 - abs(q.y);
        a = pow(across, 2.2) * pow(along, 0.7) * smoothstep(0.0, 0.25, along);
        col = mix(col, vec3(1.0, 0.98, 0.9), pow(across, 6.0) * 0.6);
    } else if (kind == 4) {
        a = exp(-r * r * 3.2) * smoothstep(1.0, 0.7, r);
        col += vec3(1.0, 0.9, 0.75) * exp(-r * r * 14.0) * 0.6;
    } else if (kind == 3) {
        float t = u;
        vec2 p = q * 1.6;
        vec2 warp = vec2(fbm(p * 1.3 + vec2(t * 0.9, seed)), fbm(p * 1.3 + vec2(seed, -t * 1.1)));
        float n = fbm(p * 2.2 + warp * 2.4 + vec2(-t * 1.6, t * 0.7));
        float edge = r * 1.1 + (n - 0.5) * 1.25;
        a = smoothstep(0.95, 0.2, edge);
        float holes = smoothstep(0.28, 0.62, n);
        float hot = smoothstep(0.38, 0.0, r + (n - 0.5) * 0.5);
        float filaments = smoothstep(0.58, 0.78, fbm(p * 3.4 - warp * 3.0 + t * 2.0));
        col = col * (0.45 + 0.6 * n) + vec3(1.0, 0.85, 0.6) * (hot * 0.35 + filaments * 0.25 * a);
        a = clamp(a * mix(0.15, 1.0, holes) + hot * 0.35, 0.0, 1.0);
    } else {
        vec2 p = q * (kind == 0 ? 1.4 : 2.6) + vec2(seed, seed * 0.37);
        float n = fbm(p + vec2(0.0, u * 1.3));
        float edge = r + (n - 0.5) * (kind == 0 ? 0.9 : 1.1);
        a = smoothstep(1.0, 0.2, edge);
        float erode = smoothstep(u * 0.85 - 0.05, u * 0.85 + 0.25, n);
        a *= mix(1.0, erode, smoothstep(kind == 0 ? 0.15 : 0.0, 0.6, u));
        if (kind == 0) {
            col *= 0.82 + 0.3 * n;
        } else {
            a *= a;
            col += vec3(1.0, 0.96, 0.88) * smoothstep(0.4, 0.0, r) * 0.25;
        }
    }
    a *= v_color.a;
    if (a < 0.003) discard;
    col = mix(col, u_fogColor, v_fog * (kind == 0 ? 0.6 : 0.3));
    if (kind == 0) {
        fragColor = vec4(col, a);
    } else {
        // Premultiplied: part light added, part cover, so glows keep their hue over the bright desert.
        float cover = kind == 2 ? 0.3 : (kind == 3 ? 0.78 : (kind == 4 ? 0.3 : 0.65));
        fragColor = vec4(col * a, a * cover);
    }
}
"""
    }
}
