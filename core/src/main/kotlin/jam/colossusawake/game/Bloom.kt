package jam.colossusawake.game

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.GL30
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.graphics.glutils.GLFrameBuffer.FrameBufferBuilder
import com.badlogic.gdx.utils.Disposable
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.math.Vector3
import jam.colossusawake.render.Atmosphere
import jam.colossusawake.render.shader

/** Glow for emissive surfaces: the display-encoded scene is rendered offscreen, its saturated highlights are blurred and added back. */
class Bloom : Disposable {
    var rayScale = 1f
    private val quad = Mesh(true, 3, 3, VertexAttribute.Position()).apply {
        setVertices(floatArrayOf(-1f, -1f, 0f, 3f, -1f, 0f, -1f, 3f, 0f))
        setIndices(shortArrayOf(0, 1, 2))
    }
    private val extract = shader(VERT, EXTRACT)
    private val blur = shader(VERT, BLUR)
    private val composite = shader(VERT, COMPOSITE)
    private val rayShader = shader(VERT, RAYS)
    private val sun = Vector3()
    private var rays: FrameBuffer? = null

    private var scene: FrameBuffer? = null
    private var glowA: FrameBuffer? = null
    private var glowB: FrameBuffer? = null
    private var w = 0
    private var h = 0

    val sceneWidth: Int get() = w
    val sceneHeight: Int get() = h

    private fun fbo(width: Int, height: Int, depth: Boolean): FrameBuffer {
        val builder = FrameBufferBuilder(width, height)
        builder.addBasicColorTextureAttachment(Pixmap.Format.RGBA8888)
        // The default 16-bit depth buffer loses the gap between stone and inlays at a distance.
        if (depth) builder.addDepthRenderBuffer(GL30.GL_DEPTH_COMPONENT24)
        val f = builder.build()
        f.colorBufferTexture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
        f.colorBufferTexture.setWrap(Texture.TextureWrap.ClampToEdge, Texture.TextureWrap.ClampToEdge)
        return f
    }

    private fun ensure() {
        val width = Gdx.graphics.backBufferWidth.coerceAtLeast(1)
        val height = Gdx.graphics.backBufferHeight.coerceAtLeast(1)
        val scale = Settings.preset.scale(width, height)
        val bw = (width * scale).toInt().coerceAtLeast(1)
        val bh = (height * scale).toInt().coerceAtLeast(1)
        if (scene != null && bw == w && bh == h) return
        disposeBuffers()
        w = bw
        h = bh
        scene = fbo(bw, bh, true)
        glowA = fbo((bw / 4).coerceAtLeast(1), (bh / 4).coerceAtLeast(1), false)
        glowB = fbo((bw / 4).coerceAtLeast(1), (bh / 4).coerceAtLeast(1), false)
        rays = fbo((bw / 4).coerceAtLeast(1), (bh / 4).coerceAtLeast(1), false)
    }

    fun begin() {
        ensure()
        scene!!.begin()
    }

    fun end(camera: Camera, strength: Float = 1f) {
        val s = scene!!
        val a = glowA!!
        val b = glowB!!
        s.end()
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glDisable(GL20.GL_BLEND)

        if (strength == 0f) {
            Gdx.gl.glViewport(0, 0, Gdx.graphics.backBufferWidth, Gdx.graphics.backBufferHeight)
            s.colorBufferTexture.bind(0)
            composite.bind()
            composite.setUniformi("u_scene", 0)
            composite.setUniformf("u_strength", 0f)
            quad.render(composite, GL20.GL_TRIANGLES)
            Gdx.gl.glDepthMask(true)
            return
        }

        a.begin()
        s.colorBufferTexture.bind(0)
        extract.bind()
        extract.setUniformi("u_tex", 0)
        quad.render(extract, GL20.GL_TRIANGLES)
        a.end()

        val tx = 1f / a.width
        val ty = 1f / a.height
        // A compact halo keeps the energy of small runes close to their edges.
        b.begin()
        a.colorBufferTexture.bind(0)
        blur.bind()
        blur.setUniformi("u_tex", 0)
        blur.setUniformf("u_dir", tx, 0f)
        quad.render(blur, GL20.GL_TRIANGLES)
        b.end()
        a.begin()
        b.colorBufferTexture.bind(0)
        blur.bind()
        blur.setUniformi("u_tex", 0)
        blur.setUniformf("u_dir", 0f, ty)
        quad.render(blur, GL20.GL_TRIANGLES)
        a.end()

        val r = rays!!
        sun.set(camera.position).mulAdd(Atmosphere.lightDir, 220f).prj(camera.combined)
        val sunDot = camera.direction.dot(Atmosphere.lightDir)
        val rayStrength = if (sunDot <= 0.02f) 0f else ((sunDot - 0.02f) / 0.5f).coerceIn(0f, 0.8f) * rayScale
        r.begin()
        if (rayStrength <= 0.005f) {
            Gdx.gl.glClearColor(0f, 0f, 0f, 1f)
            Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
        } else {
            s.colorBufferTexture.bind(0)
            rayShader.bind()
            rayShader.setUniformi("u_scene", 0)
            rayShader.setUniformf("u_sunUv", sun.x * 0.5f + 0.5f, sun.y * 0.5f + 0.5f)
            rayShader.setUniformf("u_strength", rayStrength)
            quad.render(rayShader, GL20.GL_TRIANGLES)
        }
        r.end()
        if (rayStrength > 0.005f) {
            b.begin()
            r.colorBufferTexture.bind(0)
            blur.bind()
            blur.setUniformi("u_tex", 0)
            blur.setUniformf("u_dir", tx * 1.05f, 0f)
            quad.render(blur, GL20.GL_TRIANGLES)
            b.end()
            r.begin()
            b.colorBufferTexture.bind(0)
            blur.bind()
            blur.setUniformi("u_tex", 0)
            blur.setUniformf("u_dir", 0f, ty * 1.05f)
            quad.render(blur, GL20.GL_TRIANGLES)
            r.end()
        }

        Gdx.gl.glViewport(0, 0, Gdx.graphics.backBufferWidth, Gdx.graphics.backBufferHeight)
        s.colorBufferTexture.bind(0)
        a.colorBufferTexture.bind(1)
        r.colorBufferTexture.bind(2)
        composite.bind()
        composite.setUniformi("u_rays", 2)
        composite.setUniformi("u_scene", 0)
        composite.setUniformi("u_glow", 1)
        composite.setUniformf("u_strength", strength)
        quad.render(composite, GL20.GL_TRIANGLES)
        Gdx.gl.glActiveTexture(GL20.GL_TEXTURE0)
        Gdx.gl.glDepthMask(true)
    }

    private fun disposeBuffers() {
        scene?.dispose(); glowA?.dispose(); glowB?.dispose(); rays?.dispose()
        scene = null; glowA = null; glowB = null; rays = null
    }

    override fun dispose() {
        disposeBuffers()
        quad.dispose()
        extract.dispose()
        blur.dispose()
        composite.dispose()
        rayShader.dispose()
    }

    private companion object {
        const val VERT = """
in vec3 a_position;
out vec2 v_uv;
void main() {
    v_uv = a_position.xy * 0.5 + 0.5;
    gl_Position = vec4(a_position.xy, 0.0, 1.0);
}
"""
        const val EXTRACT = """
in vec2 v_uv;
uniform sampler2D u_tex;
out vec4 fragColor;
vec3 highlight(vec2 uv) {
    vec3 c = texture(u_tex, uv).rgb;
    float peak = max(c.r, max(c.g, c.b));
    float chroma = peak - min(c.r, min(c.g, c.b));
    // Keep the warm sky out of the bloom while catching cyan inlays through haze.
    float vivid = smoothstep(0.27, 0.55, chroma);
    float cyan = smoothstep(0.10, 0.32, min(c.g, c.b) - c.r);
    float weight = smoothstep(0.64, 0.94, peak) * max(vivid, cyan);
    return c * weight;
}
void main() {
    // Threshold each 2x2 neighbourhood before reducing to quarter resolution.
    vec2 d = 1.0 / vec2(textureSize(u_tex, 0));
    vec3 a = highlight(v_uv - d) + highlight(v_uv + d);
    vec3 b = highlight(v_uv + vec2(d.x, -d.y)) + highlight(v_uv + vec2(-d.x, d.y));
    fragColor = vec4((a + b) * 0.25, 1.0);
}
"""
        const val BLUR = """
in vec2 v_uv;
uniform sampler2D u_tex;
uniform vec2 u_dir;
out vec4 fragColor;
void main() {
    vec3 acc = texture(u_tex, v_uv).rgb * 0.227;
    acc += (texture(u_tex, v_uv + u_dir * 1.38).rgb + texture(u_tex, v_uv - u_dir * 1.38).rgb) * 0.316;
    acc += (texture(u_tex, v_uv + u_dir * 3.23).rgb + texture(u_tex, v_uv - u_dir * 3.23).rgb) * 0.070;
    fragColor = vec4(acc, 1.0);
}
"""
        const val COMPOSITE = """
in vec2 v_uv;
uniform sampler2D u_scene;
uniform sampler2D u_glow;
uniform sampler2D u_rays;
uniform float u_strength;
out vec4 fragColor;
const vec3 LUMA = vec3(0.299, 0.587, 0.114);

// Sample both sides of each edge, including steps between GPU derivative quads.
vec3 antialias(vec3 center) {
    vec2 px = 1.0 / vec2(textureSize(u_scene, 0));
    vec3 n = texture(u_scene, v_uv + vec2(0.0, px.y)).rgb;
    vec3 s = texture(u_scene, v_uv - vec2(0.0, px.y)).rgb;
    vec3 e = texture(u_scene, v_uv + vec2(px.x, 0.0)).rgb;
    vec3 w = texture(u_scene, v_uv - vec2(px.x, 0.0)).rgb;
    float c = dot(center, LUMA);
    vec4 l = vec4(dot(n, LUMA), dot(s, LUMA), dot(e, LUMA), dot(w, LUMA));
    float hi = max(c, max(max(l.x, l.y), max(l.z, l.w)));
    float lo = min(c, min(min(l.x, l.y), min(l.z, l.w)));
    float contrast = hi - lo;
    if (contrast < max(0.035, hi * 0.085)) return center;

    // Estimate the local slope and average along it. A small cross-edge blend
    // also smooths single-pixel steps where the local slope is axis-aligned.
    vec2 tangent = vec2(l.y - l.x, l.z - l.w);
    vec2 offset = px * tangent * (1.25 / max(max(abs(tangent.x), abs(tangent.y)), 0.001));
    vec3 along = (textureLod(u_scene, v_uv - offset, 0.0).rgb +
                  textureLod(u_scene, v_uv + offset, 0.0).rgb) * 0.5;
    vec3 average = (n + s + e + w) * 0.25;
    float stepSize = abs(dot(average, LUMA) - c) / contrast;
    float blend = smoothstep(0.05, 0.50, stepSize);
    return mix(mix(center, along, 0.7 * blend), average, 0.35 * blend);
}

void main() {
    if (u_strength == 0.0) { fragColor = texture(u_scene, v_uv); return; }
    vec3 s = antialias(texture(u_scene, v_uv).rgb);
    vec3 g = texture(u_glow, v_uv).rgb;
    vec3 r = texture(u_rays, v_uv).rgb;
    fragColor = vec4(s + (1.0 - s) * min(g * 2.8 * u_strength, vec3(0.85)) + r * vec3(1.0, 0.82, 0.55) * 0.5, 1.0);
}
"""
        const val RAYS = """
in vec2 v_uv;
uniform sampler2D u_scene;
uniform vec2 u_sunUv;
uniform float u_strength;
out vec4 fragColor;

float igNoise(vec2 p) {
    return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715))));
}

void main() {
    const int SAMPLES = 32;
    vec2 delta = (v_uv - u_sunUv) * (0.94 / float(SAMPLES));
    vec2 coord = v_uv - delta * igNoise(gl_FragCoord.xy);
    float decay = 0.948;
    float weight = 0.24;
    vec3 accum = vec3(0.0);
    for (int i = 0; i < SAMPLES; i++) {
        coord -= delta;
        if (coord.x >= 0.0 && coord.x <= 1.0 && coord.y >= 0.0 && coord.y <= 1.0) {
            float edge = smoothstep(0.0, 0.08, coord.x) * (1.0 - smoothstep(0.92, 1.0, coord.x)) *
                         smoothstep(0.0, 0.08, coord.y) * (1.0 - smoothstep(0.92, 1.0, coord.y));
            vec4 s = texture(u_scene, coord);
            float mask = clamp((1.0 - s.a) * 2.0, 0.0, 1.0);
            float luma = dot(s.rgb, vec3(0.2126, 0.7152, 0.0722));
            accum += s.rgb * smoothstep(0.62, 0.95, luma) * mask * edge * weight;
        }
        weight *= decay;
    }
    float distSun = length(v_uv - u_sunUv);
    float radial = 1.0 - smoothstep(0.16, 1.08, distSun);
    fragColor = vec4(accum * u_strength * (0.24 + 0.76 * radial), 1.0);
}
"""
    }
}
