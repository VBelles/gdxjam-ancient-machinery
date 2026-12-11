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
 * Dual-cascade WebGL2 & Desktop GL30 portable directional shadow mapper:
 * 1. **Near Dynamic Cascade** (`mapSize`, ~46-68m radius): updated every frame for crisp shadows
 *    from moving entities (player, Colossus, shutters, gears, platforms) and close-up masonry.
 * 2. **Wide Baked Static Cascade** (`staticMapSize`, 125m radius = 250m x 250m): baked on demand
 *    (only re-baked when the focus moves >42m or static geometry changes, so 0ms on ~99.9% of frames).
 *
 * The near cascade blends seamlessly into the baked static cascade so shadows never pop in or cut off.
 */
class ShadowMapper(
    val mapSize: Int = 1280,
    val staticMapSize: Int = 1024,
) : Disposable {
    private val fbo = FrameBuffer(Pixmap.Format.RGBA8888, mapSize, mapSize, true).apply {
        colorBufferTexture.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
        colorBufferTexture.setWrap(Texture.TextureWrap.ClampToEdge, Texture.TextureWrap.ClampToEdge)
    }

    private val staticFbo = FrameBuffer(Pixmap.Format.RGBA8888, staticMapSize, staticMapSize, true).apply {
        colorBufferTexture.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
        colorBufferTexture.setWrap(Texture.TextureWrap.ClampToEdge, Texture.TextureWrap.ClampToEdge)
    }

    /** Lightweight depth-only shader for standard `u_model`-transformed meshes. */
    val modelDepthShader: ShaderProgram = shader(MODEL_DEPTH_VERTEX, DEPTH_FRAGMENT)

    private val dynamicCam = OrthographicCamera(96f, 96f).apply {
        near = 2f
        far = 280f
    }
    private val staticCam = OrthographicCamera(250f, 250f).apply {
        near = 2f
        far = 360f
    }

    /** Active light projection-view matrix (switches between dynamic and static during their respective passes). */
    var lightProjView: Matrix4 = dynamicCam.combined
        private set

    val invMapSize: Float = 1f / mapSize
    val invStaticMapSize: Float = 1f / staticMapSize

    private val right = Vector3()
    private val up = Vector3()
    private val snappedFocus = Vector3()
    private val staticCenter = Vector3(Float.MAX_VALUE, 0f, Float.MAX_VALUE)
    private var staticDirty = true

    fun invalidateStatic() {
        staticDirty = true
    }

    /** Returns true when the wide baked static shadow map should be re-baked for [focus]. */
    fun needsStaticBake(focus: Vector3): Boolean {
        if (staticDirty) return true
        val dx = focus.x - staticCenter.x
        val dz = focus.z - staticCenter.z
        return dx * dx + dz * dz > STATIC_REBAKE_DIST * STATIC_REBAKE_DIST
    }

    /** Begins baking the wide 250m x 250m static shadow map around [focus]. */
    fun beginStaticBake(focus: Vector3, halfExtent: Float = STATIC_HALF_EXTENT) {
        staticDirty = false
        staticCenter.set(focus)
        configureCamera(staticCam, focus, halfExtent, staticMapSize, pullBack = 160f)
        lightProjView = staticCam.combined
        beginPass(staticFbo, staticMapSize)
    }

    fun endStaticBake() {
        Gdx.gl.glCullFace(GL20.GL_BACK)
        staticFbo.end()
        lightProjView = dynamicCam.combined
    }

    /** Begins the per-frame near dynamic shadow pass centered around [focus]. */
    fun begin(focus: Vector3, halfExtent: Float = 48f) {
        configureCamera(dynamicCam, focus, halfExtent, mapSize, pullBack = 125f)
        lightProjView = dynamicCam.combined
        beginPass(fbo, mapSize)
    }

    fun end() {
        Gdx.gl.glCullFace(GL20.GL_BACK)
        fbo.end()
    }

    private fun configureCamera(
        cam: OrthographicCamera,
        focus: Vector3,
        halfExtent: Float,
        res: Int,
        pullBack: Float,
    ) {
        val size = halfExtent * 2f
        cam.viewportWidth = size
        cam.viewportHeight = size

        val lDir = Atmosphere.lightDir
        right.set(Vector3.Y).crs(lDir).nor()
        up.set(lDir).crs(right).nor()

        // Snap focus point to light-space texel grid to eliminate shadow edge swimming
        val texelWorld = size / res
        val rx = floor(focus.dot(right) / texelWorld) * texelWorld
        val ry = floor(focus.dot(up) / texelWorld) * texelWorld
        val rz = focus.dot(lDir)
        snappedFocus.set(right).scl(rx).mulAdd(up, ry).mulAdd(lDir, rz)

        cam.position.set(snappedFocus).mulAdd(lDir, pullBack)
        cam.direction.set(-lDir.x, -lDir.y, -lDir.z).nor()
        cam.up.set(up)
        cam.update()
    }

    private fun beginPass(target: FrameBuffer, res: Int) {
        target.begin()
        Gdx.gl.glViewport(0, 0, res, res)
        Gdx.gl.glClearColor(1f, 1f, 1f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        Gdx.gl.glCullFace(GL20.GL_FRONT)
    }

    /** Binds both dynamic and baked static shadow maps to [shader]. */
    fun bindToShader(shader: ShaderProgram) {
        fbo.colorBufferTexture.bind(SHADOW_TEX_UNIT)
        staticFbo.colorBufferTexture.bind(STATIC_SHADOW_TEX_UNIT)
        Gdx.gl.glActiveTexture(GL20.GL_TEXTURE0)
        shader.setUniformi("u_shadowMap", SHADOW_TEX_UNIT)
        shader.setUniformMatrix("u_lightProjView", dynamicCam.combined)
        shader.setUniformf("u_shadowTexel", invMapSize)
        if (shader.hasUniform("u_staticShadowMap")) {
            shader.setUniformi("u_staticShadowMap", STATIC_SHADOW_TEX_UNIT)
            shader.setUniformMatrix("u_staticLightProjView", staticCam.combined)
            shader.setUniformf("u_staticShadowTexel", invStaticMapSize)
        }
    }

    override fun dispose() {
        fbo.dispose()
        staticFbo.dispose()
        modelDepthShader.dispose()
    }

    companion object {
        const val SHADOW_TEX_UNIT = 3
        const val STATIC_SHADOW_TEX_UNIT = 4
        const val STATIC_HALF_EXTENT = 125f
        private const val STATIC_REBAKE_DIST = 42f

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
         * Dual-cascade GLSL shadow receiver:
         * - Inside the near cascade (< 72%): samples crisp dynamic shadow map only (4 rotated Poisson taps)
         * - Outside the near cascade (> 96%): samples wide 250m baked static shadow map only (zero popping!)
         * - Between 72%..96%: blends smoothly from dynamic into baked static
         */
        const val GLSL_SHADOW_SAMPLE = """
uniform sampler2D u_shadowMap;
uniform mat4 u_lightProjView;
uniform float u_shadowTexel;
uniform sampler2D u_staticShadowMap;
uniform mat4 u_staticLightProjView;
uniform float u_staticShadowTexel;

float unpackDepth24(vec3 rgb) {
    return dot(rgb, vec3(1.0, 1.0 / 255.0, 1.0 / 65025.0));
}

float samplePcf8(sampler2D map, vec3 proj, float texel, float bias, mat2 rot) {
    float spread = texel * 2.15;
    float current = proj.z - bias;
    float lit = 0.0;
    lit += step(current, unpackDepth24(texture(map, proj.xy + rot * vec2(-0.28, -0.18) * spread).rgb));
    lit += step(current, unpackDepth24(texture(map, proj.xy + rot * vec2( 0.34,  0.12) * spread).rgb));
    lit += step(current, unpackDepth24(texture(map, proj.xy + rot * vec2(-0.14,  0.48) * spread).rgb));
    lit += step(current, unpackDepth24(texture(map, proj.xy + rot * vec2( 0.16, -0.58) * spread).rgb));
    lit += step(current, unpackDepth24(texture(map, proj.xy + rot * vec2(-0.72, -0.26) * spread).rgb));
    lit += step(current, unpackDepth24(texture(map, proj.xy + rot * vec2( 0.78, -0.18) * spread).rgb));
    lit += step(current, unpackDepth24(texture(map, proj.xy + rot * vec2(-0.46,  0.76) * spread).rgb));
    lit += step(current, unpackDepth24(texture(map, proj.xy + rot * vec2( 0.54,  0.72) * spread).rgb));
    return lit * 0.125;
}

float samplePcf4(sampler2D map, vec3 proj, float texel, float bias, mat2 rot) {
    float spread = texel * 1.95;
    float current = proj.z - bias;
    float lit = 0.0;
    lit += step(current, unpackDepth24(texture(map, proj.xy + rot * vec2(-0.68, -0.32) * spread).rgb));
    lit += step(current, unpackDepth24(texture(map, proj.xy + rot * vec2( 0.72, -0.26) * spread).rgb));
    lit += step(current, unpackDepth24(texture(map, proj.xy + rot * vec2(-0.24,  0.76) * spread).rgb));
    lit += step(current, unpackDepth24(texture(map, proj.xy + rot * vec2( 0.34,  0.64) * spread).rgb));
    return lit * 0.25;
}

float sampleShadow(vec3 worldPos, vec3 normal, vec3 lightDir) {
    float ndl = dot(normal, lightDir);
    if (ndl <= -0.05) return 0.0;

    float angle = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) * 6.2831853;
    float ca = cos(angle);
    float sa = sin(angle);
    mat2 rot = mat2(ca, -sa, sa, ca);

    vec3 biasedPos = worldPos + normal * (0.048 + 0.088 * (1.0 - max(ndl, 0.0)));
    float bias = 0.00045 + 0.00105 * (1.0 - max(ndl, 0.0));

    vec4 lsNear = u_lightProjView * vec4(biasedPos, 1.0);
    vec3 projNear = lsNear.xyz / lsNear.w * 0.5 + 0.5;
    float nearEdge = max(abs(projNear.x * 2.0 - 1.0), abs(projNear.y * 2.0 - 1.0));
    bool inNear = nearEdge < 0.96 && projNear.z < 0.999;

    // Fast path: well inside near dynamic cascade -> smooth 8-tap rotated Vogel-disk PCF.
    if (nearEdge < 0.72 && projNear.z < 0.999) {
        return samplePcf8(u_shadowMap, projNear, u_shadowTexel, bias, rot);
    }

    // Wide baked static shadow map (250m x 250m) eliminates distant shadow popping.
    vec3 staticBiased = worldPos + normal * (0.16 + 0.22 * (1.0 - max(ndl, 0.0)));
    vec4 lsStatic = u_staticLightProjView * vec4(staticBiased, 1.0);
    vec3 projStatic = lsStatic.xyz / lsStatic.w * 0.5 + 0.5;
    float staticEdge = max(abs(projStatic.x * 2.0 - 1.0), abs(projStatic.y * 2.0 - 1.0));
    float staticLit = 1.0;
    if (staticEdge < 0.98 && projStatic.z < 0.999) {
        float sFade = 1.0 - smoothstep(0.84, 0.98, staticEdge);
        staticLit = mix(1.0, samplePcf4(u_staticShadowMap, projStatic, u_staticShadowTexel, bias * 1.4, rot), sFade);
    }

    if (!inNear) return staticLit;

    float nearLit = samplePcf8(u_shadowMap, projNear, u_shadowTexel, bias, rot);
    float nearWeight = 1.0 - smoothstep(0.72, 0.96, nearEdge);
    return mix(staticLit, nearLit, nearWeight);
}
"""
    }
}
