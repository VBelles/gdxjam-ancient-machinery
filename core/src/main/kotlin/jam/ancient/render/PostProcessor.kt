package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable

/**
 * WebGL2-safe HDR-style post-processing pipeline using standard RGBA8888 FrameBuffers:
 * 1. Crimson-aware Bloom (bright extract + dual separable 9-tap Gaussian blur at half-res)
 * 2. Screen-space Volumetric God Rays (28-sample dithered radial crepuscular shafts occluded by geometry)
 * 3. ACES Filmic tone mapping + subtle atmospheric vignette & film grain
 */
class PostProcessor(private val maxMobileWidth: Int = 0) : Disposable {
    private val quad = Mesh(true, 3, 3, VertexAttribute.Position()).apply {
        setVertices(floatArrayOf(-1f, -1f, 0f, 3f, -1f, 0f, -1f, 3f, 0f))
        setIndices(shortArrayOf(0, 1, 2))
    }

    private val extractShader = shader(FULLSCREEN_VERTEX, EXTRACT_FRAGMENT)
    private val blurShader = shader(FULLSCREEN_VERTEX, BLUR_FRAGMENT)
    private val raysShader = shader(FULLSCREEN_VERTEX, RAYS_FRAGMENT)
    private val compositeShader = shader(FULLSCREEN_VERTEX, COMPOSITE_FRAGMENT)

    private var sceneFbo: FrameBuffer? = null
    private var bloomA: FrameBuffer? = null
    private var bloomB: FrameBuffer? = null
    private var raysFbo: FrameBuffer? = null
    private var fboWidth = 0
    private var fboHeight = 0

    private val sunWorld = Vector3()
    private val sunNdc = Vector3()

    fun beginScene() {
        ensureBuffers()
        sceneFbo?.begin()
    }

    fun endAndComposite(camera: Camera, time: Float) {
        val scene = sceneFbo ?: return
        val bA = bloomA ?: return
        val bB = bloomB ?: return
        val rays = raysFbo ?: return
        scene.end()

        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glDisable(GL20.GL_BLEND)

        // 1. Bright + crimson emissive extraction -> half-res bloomA
        bA.begin()
        scene.colorBufferTexture.bind(0)
        extractShader.bind()
        extractShader.setUniformi("u_scene", 0)
        quad.render(extractShader, GL20.GL_TRIANGLES)
        bA.end()

        // 2. Two separable Gaussian blur passes (H/V x2) for smooth cinema bloom
        val texelX = 1f / bA.width
        val texelY = 1f / bA.height
        for (pass in 0..1) {
            val spread = if (pass == 0) 1.35f else 2.6f
            bB.begin()
            bA.colorBufferTexture.bind(0)
            blurShader.bind()
            blurShader.setUniformi("u_tex", 0)
            blurShader.setUniformf("u_dir", texelX * spread, 0f)
            quad.render(blurShader, GL20.GL_TRIANGLES)
            bB.end()

            bA.begin()
            bB.colorBufferTexture.bind(0)
            blurShader.bind()
            blurShader.setUniformi("u_tex", 0)
            blurShader.setUniformf("u_dir", 0f, texelY * spread)
            quad.render(blurShader, GL20.GL_TRIANGLES)
            bA.end()
        }

        // 3. Volumetric screen-space crepuscular god rays from the sun break
        sunWorld.set(camera.position).mulAdd(Atmosphere.lightDir, 220f)
        sunNdc.set(sunWorld).prj(camera.combined)
        val sunU = sunNdc.x * 0.5f + 0.5f
        val sunV = sunNdc.y * 0.5f + 0.5f
        val sunDot = camera.direction.dot(Atmosphere.lightDir)
        val rayStrength = ((sunDot + 0.08f) / 0.62f).coerceIn(0f, 1f)

        rays.begin()
        if (rayStrength <= 0.005f) {
            Gdx.gl.glClearColor(0f, 0f, 0f, 1f)
            Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
            rays.end()
        } else {
            scene.colorBufferTexture.bind(0)
            raysShader.bind()
            raysShader.setUniformi("u_scene", 0)
            raysShader.setUniformf("u_sunUv", sunU, sunV)
            raysShader.setUniformf("u_strength", rayStrength)
            quad.render(raysShader, GL20.GL_TRIANGLES)
            rays.end()

            // Single ultra-cheap quarter-res separable soften pass (reusing idle bloomB) erases dither grain cleanly!
            bB.begin()
            rays.colorBufferTexture.bind(0)
            blurShader.bind()
            blurShader.setUniformi("u_tex", 0)
            blurShader.setUniformf("u_dir", texelX * 1.05f, 0f)
            quad.render(blurShader, GL20.GL_TRIANGLES)
            bB.end()

            rays.begin()
            bB.colorBufferTexture.bind(0)
            blurShader.bind()
            blurShader.setUniformi("u_tex", 0)
            blurShader.setUniformf("u_dir", 0f, texelY * 1.05f)
            quad.render(blurShader, GL20.GL_TRIANGLES)
            rays.end()
        }

        // 4. Final composite to default backbuffer: Scene + Bloom + God Rays + ACES + Vignette/Grain
        Gdx.gl.glViewport(0, 0, Gdx.graphics.backBufferWidth, Gdx.graphics.backBufferHeight)
        scene.colorBufferTexture.bind(0)
        bA.colorBufferTexture.bind(1)
        rays.colorBufferTexture.bind(2)
        compositeShader.bind()
        compositeShader.setUniformi("u_scene", 0)
        compositeShader.setUniformi("u_bloom", 1)
        compositeShader.setUniformi("u_rays", 2)
        quad.render(compositeShader, GL20.GL_TRIANGLES)

        Gdx.gl.glActiveTexture(GL20.GL_TEXTURE0)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    private fun ensureBuffers() {
        val bw = Gdx.graphics.backBufferWidth.coerceAtLeast(1)
        val bh = Gdx.graphics.backBufferHeight.coerceAtLeast(1)
        val scale = if (maxMobileWidth > 0 && bw > maxMobileWidth) maxMobileWidth.toFloat() / bw else 1f
        val w = (bw * scale).toInt().coerceAtLeast(1)
        val h = (bh * scale).toInt().coerceAtLeast(1)
        if (sceneFbo != null && w == fboWidth && h == fboHeight) return

        disposeBuffers()
        fboWidth = w
        fboHeight = h
        // Quarter-res bloom & god rays: 4x fewer pixels with smoother wide glow & radial scatter.
        val qw = (w / 4).coerceAtLeast(1)
        val qh = (h / 4).coerceAtLeast(1)

        sceneFbo = makeFbo(w, h, hasDepth = true)
        bloomA = makeFbo(qw, qh, hasDepth = false)
        bloomB = makeFbo(qw, qh, hasDepth = false)
        raysFbo = makeFbo(qw, qh, hasDepth = false)
    }

    private fun makeFbo(w: Int, h: Int, hasDepth: Boolean): FrameBuffer =
        FrameBuffer(Pixmap.Format.RGBA8888, w, h, hasDepth).apply {
            colorBufferTexture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
            colorBufferTexture.setWrap(Texture.TextureWrap.ClampToEdge, Texture.TextureWrap.ClampToEdge)
        }

    private fun disposeBuffers() {
        sceneFbo?.dispose(); sceneFbo = null
        bloomA?.dispose(); bloomA = null
        bloomB?.dispose(); bloomB = null
        raysFbo?.dispose(); raysFbo = null
    }

    override fun dispose() {
        disposeBuffers()
        quad.dispose()
        extractShader.dispose()
        blurShader.dispose()
        raysShader.dispose()
        compositeShader.dispose()
    }

    private companion object {
        const val FULLSCREEN_VERTEX = """
in vec3 a_position;
out vec2 v_uv;
void main() {
    v_uv = a_position.xy * 0.5 + 0.5;
    gl_Position = vec4(a_position.xy, 0.0, 1.0);
}
"""

        const val EXTRACT_FRAGMENT = """
in vec2 v_uv;
uniform sampler2D u_scene;
out vec4 fragColor;

void main() {
    vec3 c = texture(u_scene, v_uv).rgb;
    float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
    // Only bloom genuinely emissive energy beams, runes, and bright sun glints (never wash out sunlit sand!).
    float bright = smoothstep(0.92, 1.35, luma);
    float crimson = max(0.0, c.r - max(c.g, c.b) * 1.45 - 0.32) * 1.5;
    vec3 outCol = c * bright + vec3(c.r, c.g * 0.5, c.b * 0.25) * crimson;
    fragColor = vec4(outCol, 1.0);
}
"""

        const val BLUR_FRAGMENT = """
in vec2 v_uv;
uniform sampler2D u_tex;
uniform vec2 u_dir;
out vec4 fragColor;

void main() {
    vec3 sum = texture(u_tex, v_uv).rgb * 0.227027;
    sum += (texture(u_tex, v_uv + u_dir * 1.384615).rgb + texture(u_tex, v_uv - u_dir * 1.384615).rgb) * 0.316216;
    sum += (texture(u_tex, v_uv + u_dir * 3.230769).rgb + texture(u_tex, v_uv - u_dir * 3.230769).rgb) * 0.070270;
    fragColor = vec4(sum, 1.0);
}
"""

        const val RAYS_FRAGMENT = """
in vec2 v_uv;
uniform sampler2D u_scene;
uniform vec2 u_sunUv;
uniform float u_strength;
out vec4 fragColor;

float igNoise(vec2 p) {
    return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715))));
}

void main() {
    if (u_strength <= 0.005) {
        fragColor = vec4(0.0, 0.0, 0.0, 1.0);
        return;
    }

    const int SAMPLES = 32;
    vec2 delta = (v_uv - u_sunUv) * (0.94 / float(SAMPLES));
    // Interleaved-gradient dither removes radial banding completely.
    vec2 coord = v_uv - delta * igNoise(gl_FragCoord.xy);

    float decay = 0.948;
    float weight = 0.24;
    vec3 accum = vec3(0.0);

    for (int i = 0; i < SAMPLES; i++) {
        coord -= delta;
        if (coord.x >= 0.0 && coord.x <= 1.0 && coord.y >= 0.0 && coord.y <= 1.0) {
            // Smooth viewport edge taper prevents any horizontal cutoff band when the sun sits near/above top edge.
            float edge = smoothstep(0.0, 0.08, coord.x) * smoothstep(1.0, 0.92, coord.x) *
                         smoothstep(0.0, 0.08, coord.y) * smoothstep(1.0, 0.92, coord.y);
            vec3 s = texture(u_scene, coord).rgb;
            float luma = dot(s, vec3(0.2126, 0.7152, 0.0722));
            // Only bright sunlit sky pixels cast god rays (ignore dark silhouettes & red eyes).
            float notRedEye = 1.0 - smoothstep(0.25, 0.55, s.r - max(s.g, s.b) * 1.4);
            float skyLight = smoothstep(0.48, 0.88, luma) * notRedEye * edge;
            accum += s * skyLight * weight;
        }
        weight *= decay;
    }

    // Soft radial falloff around the sun so shafts stream crisply past silhouettes without washing out the frame.
    float distSun = length(v_uv - u_sunUv);
    float radial = 1.0 - smoothstep(0.16, 1.08, distSun);
    fragColor = vec4(accum * u_strength * (0.24 + 0.76 * radial), 1.0);
}
"""

        const val COMPOSITE_FRAGMENT = """
in vec2 v_uv;
uniform sampler2D u_scene;
uniform sampler2D u_bloom;
uniform sampler2D u_rays;
out vec4 fragColor;

vec3 acesToneMap(vec3 x) {
    const float a = 2.51;
    const float b = 0.03;
    const float c = 2.43;
    const float d = 0.59;
    const float e = 0.14;
    return clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0, 1.0);
}

void main() {
    vec3 scene = texture(u_scene, v_uv).rgb;
    vec3 bloom = texture(u_bloom, v_uv).rgb;
    vec3 rays = texture(u_rays, v_uv).rgb;

    // Clean sunlit composite: crisp scene + focused emissive bloom + silky golden volumetric sun shafts.
    vec3 color = scene + bloom * 0.42 + rays * vec3(1.12, 0.92, 0.62) * 0.40;

    // ACES filmic roll-off with clean, vibrant Journey/BotW color grade (no muddy desaturation!).
    color = acesToneMap(color);
    float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));
    // Gentle vibrance boost + crisp cool-blue shadows / warm-gold highlights split.
    color = mix(vec3(luma), color, 1.08);
    color *= mix(vec3(0.95, 0.98, 1.04), vec3(1.03, 1.00, 0.95), smoothstep(0.18, 0.78, luma));

    // Very subtle framing vignette (clean open sky, never murky).
    vec2 centered = v_uv * 2.0 - 1.0;
    float vig = 1.0 - dot(centered, centered) * 0.08;
    color *= clamp(vig, 0.78, 1.0);

    fragColor = vec4(clamp(color, 0.0, 1.0), 1.0);
}
"""
    }
}
