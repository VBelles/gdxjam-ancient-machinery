package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.OrthographicCamera
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import kotlin.math.floor

/**
 * WebGL2 & Desktop GL30 portable directional shadow mapper using RGBA8888 24-bit packed depth
 * (avoids WebGL2 depth-texture comparison quirks in TeaVM) with texel-snapped orthographic
 * frustum and 4-tap interleaved-gradient rotated Poisson PCF soft shadows.
 */
class ShadowMapper(val mapSize: Int = 1536) : Disposable {
    private val fbo = FrameBuffer(Pixmap.Format.RGBA8888, mapSize, mapSize, true).apply {
        colorBufferTexture.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
        colorBufferTexture.setWrap(Texture.TextureWrap.ClampToEdge, Texture.TextureWrap.ClampToEdge)
    }

    /** Lightweight depth-only shader for standard `u_model`-transformed meshes. */
    val modelDepthShader: ShaderProgram = shader(MODEL_DEPTH_VERTEX, DEPTH_FRAGMENT)

    private val lightCam = OrthographicCamera(110f, 110f).apply {
        near = 2f
        far = 260f
    }

    val lightProjView: Matrix4 get() = lightCam.combined
    val invMapSize: Float = 1f / mapSize
    private val right = Vector3()
    private val up = Vector3()
    private val snappedFocus = Vector3()

    /**
     * Begins the shadow depth pass centered around [focus], snapped to light-space texels
     * so shadows never shimmer or crawl when the camera moves.
     */
    fun begin(focus: Vector3, halfExtent: Float = 56f) {
        val size = halfExtent * 2f
        lightCam.viewportWidth = size
        lightCam.viewportHeight = size

        val lDir = Atmosphere.lightDir
        // Build stable orthonormal light basis
        right.set(Vector3.Y).crs(lDir).nor()
        up.set(lDir).crs(right).nor()

        // Snap focus point to light-space texel grid to eliminate shadow edge swimming
        val texelWorld = size / mapSize
        val rx = floor(focus.dot(right) / texelWorld) * texelWorld
        val ry = floor(focus.dot(up) / texelWorld) * texelWorld
        val rz = focus.dot(lDir)
        snappedFocus.set(right).scl(rx).mulAdd(up, ry).mulAdd(lDir, rz)

        lightCam.position.set(snappedFocus).mulAdd(lDir, 120f)
        lightCam.direction.set(-lDir.x, -lDir.y, -lDir.z).nor()
        lightCam.up.set(up)
        lightCam.update()

        fbo.begin()
        Gdx.gl.glViewport(0, 0, mapSize, mapSize)
        Gdx.gl.glClearColor(1f, 1f, 1f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        // Render back faces into shadow map to further suppress self-shadow acne on solid masonry.
        Gdx.gl.glCullFace(GL20.GL_FRONT)
    }

    fun end() {
        Gdx.gl.glCullFace(GL20.GL_BACK)
        fbo.end()
    }

    /** Binds the shadow map texture to [texUnit] and sets standard shadow uniforms on [shader]. */
    fun bindToShader(shader: ShaderProgram, texUnit: Int = SHADOW_TEX_UNIT) {
        fbo.colorBufferTexture.bind(texUnit)
        Gdx.gl.glActiveTexture(GL20.GL_TEXTURE0)
        shader.setUniformi("u_shadowMap", texUnit)
        shader.setUniformMatrix("u_lightProjView", lightProjView)
        shader.setUniformf("u_shadowTexel", invMapSize)
    }

    override fun dispose() {
        fbo.dispose()
        modelDepthShader.dispose()
    }

    companion object {
        const val SHADOW_TEX_UNIT = 3

        const val MODEL_DEPTH_VERTEX = """
in vec3 a_position;
uniform mat4 u_lightProjView;
uniform mat4 u_model;

void main() {
    gl_Position = u_lightProjView * (u_model * vec4(a_position, 1.0));
}
"""

        /** 24-bit RGB depth packing (exact, portable across all Desktop GL30 & WebGL2 GPUs). */
        const val DEPTH_FRAGMENT = """
out vec4 fragColor;

vec3 packDepth24(float d) {
    vec3 enc = fract(d * vec3(1.0, 255.0, 65025.0));
    enc.xy -= enc.yz * (1.0 / 255.0);
    return enc;
}

void main() {
    fragColor = vec4(packDepth24(gl_FragCoord.z), 1.0);
}
"""

        /**
         * Shared GLSL shadow receiver snippet:
         * - Normal-offset world bias eliminates shadow acne & Peter Panning
         * - 4-tap interleaved-gradient rotated Poisson PCF gives smooth soft shadows at low cost
         * - Smooth radial edge fade avoids any hard square frustum cutoff
         */
        const val GLSL_SHADOW_SAMPLE = """
uniform sampler2D u_shadowMap;
uniform mat4 u_lightProjView;
uniform float u_shadowTexel;

float unpackDepth24(vec3 rgb) {
    return dot(rgb, vec3(1.0, 1.0 / 255.0, 1.0 / 65025.0));
}

float sampleShadow(vec3 worldPos, vec3 normal, vec3 lightDir) {
    float ndl = dot(normal, lightDir);
    if (ndl <= -0.05) return 0.0;

    // Normal-offset bias scales gently at grazing angles to prevent self-shadow acne.
    vec3 biasedPos = worldPos + normal * (0.09 + 0.14 * (1.0 - max(ndl, 0.0)));
    vec4 ls = u_lightProjView * vec4(biasedPos, 1.0);
    vec3 proj = ls.xyz / ls.w * 0.5 + 0.5;

    if (proj.x <= 0.002 || proj.x >= 0.998 || proj.y <= 0.002 || proj.y >= 0.998 || proj.z >= 0.999) {
        return 1.0;
    }

    // Interleaved-gradient per-pixel rotation angle for clean soft PCF with only 4 taps.
    float angle = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) * 6.2831853;
    float ca = cos(angle);
    float sa = sin(angle);
    mat2 rot = mat2(ca, -sa, sa, ca);

    float spread = u_shadowTexel * 1.85;
    float bias = 0.00055 + 0.0012 * (1.0 - max(ndl, 0.0));
    float current = proj.z - bias;

    float lit = 0.0;
    vec2 o0 = rot * vec2(-0.68, -0.32) * spread;
    vec2 o1 = rot * vec2( 0.72, -0.26) * spread;
    vec2 o2 = rot * vec2(-0.24,  0.76) * spread;
    vec2 o3 = rot * vec2( 0.34,  0.64) * spread;

    lit += step(current, unpackDepth24(texture(u_shadowMap, proj.xy + o0).rgb));
    lit += step(current, unpackDepth24(texture(u_shadowMap, proj.xy + o1).rgb));
    lit += step(current, unpackDepth24(texture(u_shadowMap, proj.xy + o2).rgb));
    lit += step(current, unpackDepth24(texture(u_shadowMap, proj.xy + o3).rgb));
    lit *= 0.25;

    // Smooth radial fade at the outer 12% of the shadow map so edges vanish seamlessly.
    vec2 edgeD = abs(proj.xy * 2.0 - 1.0);
    float edgeFade = 1.0 - smoothstep(0.84, 0.99, max(edgeD.x, edgeD.y));
    return mix(1.0, lit, edgeFade);
}
"""
    }
}
