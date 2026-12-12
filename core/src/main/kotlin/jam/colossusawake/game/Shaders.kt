package jam.colossusawake.game

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.OrthographicCamera
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.RandomXS128
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.colossusawake.render.Atmosphere
import jam.colossusawake.render.ColossusRenderer
import jam.colossusawake.render.ColossusShadow
import jam.colossusawake.render.shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Point light for the PBR shaders (max 4 active per pass). */
class PointLight(
    val position: Vector3 = Vector3(),
    val colorLinear: Vector3 = Vector3(1f, 1f, 1f),
    var intensity: Float = 0f,
    var distance: Float = 5f,
)

/** Shared lighting, shadow, fog and tone-mapping state. */
class RenderContext(val giantShadow: ColossusShadow) : Disposable {
    val sunPos = Vector3()
    val sunDir = Vector3()

    val skyColorLinear = Colors.hexToLinear(0xd6e4f5)
    val groundColorLinear = Colors.hexToLinear(0x76839c)
    val hemiIntensity = 0.92f

    val sunColorLinear = Colors.hexToLinear(0xfff1de)
    val sunIntensity = 2.35f

    val fogColorLinear = Colors.hexToLinear(0xe6d2b3)
    val fogDensity = 0.0065f
    val exposure = 1.04f

    var gradStrength = 1.0f
    var noiseStrength = 0.10f
    var edgeStrength = 1.0f

    val activePointLights = ArrayList<PointLight>(4)

    /** Nodes with a cull radius farther than [cullDistance] from [cullCenter] are skipped. */
    val cullCenter = Vector3()
    var cullDistance = Float.MAX_VALUE

    private fun shadowBuffer(size: Int) = FrameBuffer(Pixmap.Format.RGBA8888, size, size, true).apply {
        colorBufferTexture.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
        colorBufferTexture.setWrap(Texture.TextureWrap.ClampToEdge, Texture.TextureWrap.ClampToEdge)
    }

    private var shadowFbo = shadowBuffer(Settings.preset.nearShadow)
    private var farFbo = shadowBuffer(Settings.preset.farShadow)
    private val shadowMapSize get() = shadowFbo.width
    private val farMapSize get() = farFbo.width

    /** Returns true when the cached landscape shadows need baking again. */
    fun resizeShadows(preset: GraphicsQuality): Boolean {
        if (shadowMapSize != preset.nearShadow) {
            shadowFbo.dispose()
            shadowFbo = shadowBuffer(preset.nearShadow)
        }
        if (farMapSize == preset.farShadow) return false
        farFbo.dispose()
        farFbo = shadowBuffer(preset.farShadow)
        return true
    }

    val shadowCam = OrthographicCamera(19.0f, 19.0f).apply {
        near = 1f
        far = 150f
    }

    val farCam = OrthographicCamera(160f, 160f).apply {
        near = 1f
        far = 320f
    }
    private val lightRight = Vector3()
    private val lightUp = Vector3()
    private val snapped = Vector3()

    val depthShader: ShaderProgram = shader(Shaders.STRUCTURE_DEPTH_VERTEX, Shaders.DEPTH_FRAGMENT)
    val decorShader = shader(DecorShaders.VERTEX, DecorShaders.COLOR)
    val decorDepthShader = shader(DecorShaders.VERTEX, DecorShaders.DEPTH)
    val stoneShader: ShaderProgram = shader(Shaders.STONE_VERTEX, Shaders.STONE_FRAGMENT)
    val standardShader: ShaderProgram = shader(Shaders.STANDARD_VERTEX, Shaders.STANDARD_FRAGMENT)
    val groundShader: ShaderProgram = shader(Shaders.GROUND_VERTEX, Shaders.GROUND_FRAGMENT)
    val basicShader: ShaderProgram = shader(Shaders.BASIC_VERTEX, Shaders.BASIC_FRAGMENT)
    val wireShader: ShaderProgram = shader(Shaders.WIRE_VERTEX, Shaders.WIRE_FRAGMENT)
    val sandTexture: Texture = Shaders.createSandTexture()

    private val tmpPosArr = FloatArray(MAX_POINT_LIGHTS * 3)
    private val tmpColArr = FloatArray(MAX_POINT_LIGHTS * 3)
    private val tmpParamsArr = FloatArray(MAX_POINT_LIGHTS * 2)

    init {
        updateSunAngle(-38f)
    }

    fun updateSunAngle(deg: Float) {
        val rad = deg * MathUtils.degRad
        val radius = 13.5f
        sunPos.set(sin(rad) * radius, 9.8f, kotlin.math.cos(rad) * radius)
        sunDir.set(sunPos).nor()

        shadowCam.position.set(sunPos)
        shadowCam.lookAt(0f, 0f, 0f)
        shadowCam.up.set(Vector3.Y)
        shadowCam.update()
    }

    fun updateShadowCenter(
        center: Vector3,
        sunOffset: Vector3 = Vector3(-7.8f, 9.2f, 8.6f),
        halfExtent: Float = 14.0f,
    ) {
        val c = snapToTexels(center, sunOffset, halfExtent, shadowMapSize)
        nearHalfExtent = halfExtent
        sunPos.set(c).add(sunOffset)
        sunDir.set(sunOffset).nor()

        shadowCam.viewportWidth = halfExtent * 2f
        shadowCam.viewportHeight = halfExtent * 2f
        shadowCam.position.set(sunPos)
        shadowCam.lookAt(c.x, c.y, c.z)
        shadowCam.up.set(Vector3.Y)
        shadowCam.update()
    }

    private fun snapToTexels(center: Vector3, sunOffset: Vector3, extent: Float, size: Int): Vector3 {
        val texel = extent * 2f / size
        val dir = Vector3(sunOffset).nor()
        lightRight.set(Vector3.Y).crs(dir).nor()
        lightUp.set(dir).crs(lightRight).nor()
        val r = center.dot(lightRight)
        val u = center.dot(lightUp)
        val dr = Math.round(r / texel) * texel - r
        val du = Math.round(u / texel) * texel - u
        return snapped.set(center).mulAdd(lightRight, dr).mulAdd(lightUp, du)
    }

    fun updateFarShadow(center: Vector3, sunOffset: Vector3, halfExtent: Float = 80f) {
        val c = snapToTexels(center, sunOffset, halfExtent, farMapSize)
        val dir = Vector3(sunOffset).nor()
        farCam.viewportWidth = halfExtent * 2f
        farCam.viewportHeight = halfExtent * 2f
        farCam.position.set(c).mulAdd(dir, 150f)
        farCam.lookAt(c.x, c.y, c.z)
        farCam.up.set(Vector3.Y)
        farCam.update()
        farHalfExtent = halfExtent
    }

    var farHalfExtent = 80f
        private set
    var nearHalfExtent = 14f
        private set

    fun beginFarShadowPass() {
        farFbo.begin()
        Gdx.gl.glViewport(0, 0, farMapSize, farMapSize)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glClearColor(1f, 1f, 1f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        Gdx.gl.glCullFace(GL20.GL_BACK)
        depthShader.bind()
        depthShader.setUniformMatrix("u_lightProjView", farCam.combined)
    }

    fun endFarShadowPass() {
        farFbo.end()
    }

    fun beginShadowPass() {
        shadowFbo.begin()
        Gdx.gl.glViewport(0, 0, shadowMapSize, shadowMapSize)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glClearColor(1f, 1f, 1f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        Gdx.gl.glCullFace(GL20.GL_BACK)
        depthShader.bind()
        depthShader.setUniformMatrix("u_lightProjView", shadowCam.combined)
    }

    fun endShadowPass() {
        shadowFbo.end()
    }

    fun bindLandscape(s: ShaderProgram, projView: Matrix4, camPos: Vector3, fogScale: Float) {
        bindCommonLighting(s, projView, camPos)
        val f = Atmosphere.fog
        s.setUniformf("u_hzFog", f.r, f.g, f.b)
        s.setUniformf("u_fogScale", fogScale)
    }

    fun bindCommonLighting(s: ShaderProgram, projView: Matrix4, camPos: Vector3) {
        giantShadow.bind(s, SHADOW_TEX_UNIT + 2)
        farFbo.colorBufferTexture.bind(SHADOW_TEX_UNIT + 1)
        shadowFbo.colorBufferTexture.bind(SHADOW_TEX_UNIT)
        Gdx.gl.glActiveTexture(GL20.GL_TEXTURE0)

        s.setUniformMatrix("u_projView", projView)
        s.setUniformf("u_camPos", camPos)
        s.setUniformf("u_sunDir", sunDir)
        s.setUniformf("u_sunColor", sunColorLinear)
        s.setUniformf("u_sunIntensity", sunIntensity)
        s.setUniformf("u_skyColor", skyColorLinear)
        s.setUniformf("u_groundColor", groundColorLinear)
        s.setUniformf("u_hemiIntensity", hemiIntensity)
        s.setUniformf("u_fogColor", fogColorLinear)
        s.setUniformf("u_fogDensity", fogDensity)
        s.setUniformf("u_exposure", exposure)

        s.setUniformi("u_shadowMap", SHADOW_TEX_UNIT)
        s.setUniformMatrix("u_lightProjView", shadowCam.combined)
        s.setUniformf("u_shadowTexel", if (shadowMapSize == 1) 0f else 1f / shadowMapSize)
        s.setUniformi("u_shadowMapFar", SHADOW_TEX_UNIT + 1)
        s.setUniformMatrix("u_lightProjViewFar", farCam.combined)
        s.setUniformf("u_shadowTexelFar", 1f / farMapSize)
        s.setUniformf("u_shadowWorldTexel", nearHalfExtent * 2f / shadowMapSize, farHalfExtent * 2f / farMapSize)

        val count = min(activePointLights.size, if (Settings.preset == GraphicsQuality.POTATO) 2 else MAX_POINT_LIGHTS)
        s.setUniformi("u_pointLightCount", count)
        for (i in 0 until count) {
            val pl = activePointLights[i]
            tmpPosArr[i * 3] = pl.position.x
            tmpPosArr[i * 3 + 1] = pl.position.y
            tmpPosArr[i * 3 + 2] = pl.position.z
            tmpColArr[i * 3] = pl.colorLinear.x
            tmpColArr[i * 3 + 1] = pl.colorLinear.y
            tmpColArr[i * 3 + 2] = pl.colorLinear.z
            tmpParamsArr[i * 2] = pl.intensity
            tmpParamsArr[i * 2 + 1] = pl.distance * pl.distance
        }
        if (count > 0) {
            s.setUniform3fv("u_pointPos", tmpPosArr, 0, count * 3)
            s.setUniform3fv("u_pointColor", tmpColArr, 0, count * 3)
            s.setUniform2fv("u_pointParams", tmpParamsArr, 0, count * 2)
        }
    }

    fun clearColorSRGB(): Color = Color(0xe6 / 255f, 0xd2 / 255f, 0xb3 / 255f, 1f)

    override fun dispose() {
        giantShadow.dispose()
        shadowFbo.dispose()
        farFbo.dispose()
        depthShader.dispose()
        decorShader.dispose()
        decorDepthShader.dispose()
        stoneShader.dispose()
        standardShader.dispose()
        groundShader.dispose()
        basicShader.dispose()
        wireShader.dispose()
        sandTexture.dispose()
    }

    companion object {
        const val SHADOW_TEX_UNIT = 2
        const val MAX_POINT_LIGHTS = 4
    }
}

/** sRGB <-> linear conversion and HSL lightness shift. */
object Colors {
    const val BASE_STONE_HEX = 0xdcc7a4
    const val DARK_STONE_HEX = 0x9a8973
    const val GOLD_HEX = 0xd4a346
    const val ROCK_HEX = 0xc49c74
    const val CACTUS_HEX = 0x6c8a4a
    const val WOOD_HEX = 0x7c644e

    fun srgbToLinear(c: Float): Float =
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)

    fun hexToLinear(hex: Int, lightnessShift: Float = 0f): Vector3 {
        var r = ((hex shr 16) and 0xFF) / 255f
        var g = ((hex shr 8) and 0xFF) / 255f
        var b = (hex and 0xFF) / 255f

        if (abs(lightnessShift) > 1e-5f) {
            // The lightness shift is applied to linear RGB.
            val lr = srgbToLinear(r)
            val lg = srgbToLinear(g)
            val lb = srgbToLinear(b)
            return offsetLinearHsl(lr, lg, lb, lightnessShift)
        }
        return Vector3(srgbToLinear(r), srgbToLinear(g), srgbToLinear(b))
    }

    private fun offsetLinearHsl(r: Float, g: Float, b: Float, dL: Float): Vector3 {
        val cMax = max(r, max(g, b))
        val cMin = min(r, min(g, b))
        var l = (cMax + cMin) * 0.5f
        var h = 0f
        var s = 0f
        if (cMax != cMin) {
            val d = cMax - cMin
            s = if (l <= 0.5f) d / (cMax + cMin) else d / (2f - cMax - cMin)
            h = when (cMax) {
                r -> (g - b) / d + (if (g < b) 6f else 0f)
                g -> (b - r) / d + 2f
                else -> (r - g) / d + 4f
            } / 6f
        }
        l = MathUtils.clamp(l + dL, 0f, 1f)
        if (s == 0f) return Vector3(l, l, l)
        val p = if (l <= 0.5f) l * (1f + s) else l + s - l * s
        val q = 2f * l - p
        fun hue2rgb(tIn: Float): Float {
            var t = tIn
            if (t < 0f) t += 1f
            if (t > 1f) t -= 1f
            return when {
                t < 1f / 6f -> q + (p - q) * 6f * t
                t < 0.5f -> p
                t < 2f / 3f -> q + (p - q) * 6f * (2f / 3f - t)
                else -> q
            }
        }
        return Vector3(hue2rgb(h + 1f / 3f), hue2rgb(h), hue2rgb(h - 1f / 3f))
    }
}

object Shaders {
    /**
     * Procedural sand texture.
     */
    fun createSandTexture(): Texture {
        val size = 512
        val pix = Pixmap(size, size, Pixmap.Format.RGBA8888)
        val baseR = 0xde / 255f
        val baseG = 0xc6 / 255f
        val baseB = 0x9f / 255f
        val waveR = 176f / 255f
        val waveG = 144f / 255f
        val waveB = 102f / 255f

        for (y in 0 until size) {
            val wave = (sin((y.toFloat() / size) * PI * 16.0) * 0.5 + 0.5).toFloat()
            val a = 0.04f + wave * 0.05f
            val r = baseR * (1f - a) + waveR * a
            val g = baseG * (1f - a) + waveG * a
            val b = baseB * (1f - a) + waveB * a
            pix.setColor(r, g, b, 1f)
            pix.drawLine(0, y, size - 1, y)
        }

        val rng = RandomXS128(1337L)
        pix.blending = Pixmap.Blending.SourceOver
        for (i in 0 until 4500) {
            val x = rng.nextInt(size)
            val y = rng.nextInt(size)
            if (rng.nextBoolean()) {
                pix.setColor(255f / 255f, 244f / 255f, 224f / 255f, 0.09f)
            } else {
                pix.setColor(128f / 255f, 98f / 255f, 64f / 255f, 0.08f)
            }
            pix.fillRectangle(x, y, 2, 2)
        }

        val tex = Texture(pix, true)
        pix.dispose()
        tex.setWrap(Texture.TextureWrap.Repeat, Texture.TextureWrap.Repeat)
        tex.setFilter(Texture.TextureFilter.MipMapLinearLinear, Texture.TextureFilter.Linear)
        return tex
    }

    /**
     * Shared GLSL: PBR lighting, soft shadows, exp2 fog, ACES tone mapping and sRGB encoding.
     */
    val GLSL_THREE_PBR_COMMON = jam.colossusawake.world.Terrain.GLSL_HEIGHT.replace("terrainHeight", "aoHeight") + """
uniform vec3 u_camPos;
uniform vec3 u_sunDir;
uniform vec3 u_sunColor;
uniform float u_sunIntensity;
uniform vec3 u_skyColor;
uniform vec3 u_groundColor;
uniform float u_hemiIntensity;
uniform vec3 u_fogColor;
uniform float u_fogDensity;
uniform float u_exposure;

uniform sampler2D u_shadowMap;
uniform mat4 u_lightProjView;
uniform float u_shadowTexel;
uniform sampler2D u_shadowMapFar;
uniform sampler2D u_giantMask;
uniform mat4 u_giantLight;
uniform float u_giantOpacity;
uniform mat4 u_lightProjViewFar;
uniform float u_shadowTexelFar;
uniform vec2 u_shadowWorldTexel;

uniform int u_pointLightCount;
uniform vec3 u_pointPos[4];
uniform vec3 u_pointColor[4];
uniform vec2 u_pointParams[4]; // x = intensity, y = squared cutoff distance

const float PI = 3.14159265359;
const float RECIPROCAL_PI = 0.31830988618;

float unpackDepth24(vec3 rgb) {
    return dot(rgb, vec3(1.0, 1.0 / 255.0, 1.0 / 65025.0));
}

float cascadeLit(sampler2D tex, mat4 lpv, float texel, float texelW, float range, vec3 worldPos, vec3 normal, float ndl, out float edge) {
    vec3 off = normal * texelW * (1.1 + 1.6 * (1.0 - ndl));
    vec4 ls = lpv * vec4(worldPos + off, 1.0);
    vec3 proj = ls.xyz / ls.w * 0.5 + 0.5;
    vec2 m = min(proj.xy, 1.0 - proj.xy);
    edge = clamp(min(m.x, m.y) * 12.0, 0.0, 1.0);
    if (edge <= 0.0 || proj.z > 0.999) { edge = 0.0; return 1.0; }
    float bias = texelW * (0.9 + 2.2 * (1.0 - ndl)) / range;
    float cur = proj.z - bias;
    // Quadratic B-spline PCF around the closest texel centre. The weights and
    // their slopes match across texel boundaries, with the same nine depth reads.
    vec2 uv = proj.xy / texel;
    vec2 base = floor(uv);
    vec2 f = uv - base;
    vec2 left = 0.5 * (1.0 - f) * (1.0 - f);
    vec2 right = 0.5 * f * f;
    vec2 mid = 1.0 - left - right;
    vec3 wx = vec3(left.x, mid.x, right.x);
    vec3 wy = vec3(left.y, mid.y, right.y);
    float lit = 0.0;
    for (int x = -1; x <= 1; x++) {
        for (int y = -1; y <= 1; y++) {
            float d = unpackDepth24(texture(tex, (base + vec2(float(x), float(y)) + 0.5) * texel).rgb);
            lit += step(cur, d) * wx[x + 1] * wy[y + 1];
        }
    }
    return lit;
}

float sampleShadowPCF(vec3 worldPos, vec3 normal) {
    if (u_shadowTexel == 0.0) return 1.0;
    float ndl = dot(normal, u_sunDir);
    if (ndl <= 0.0) return 0.0;
    float nearEdge;
    float nearLit = cascadeLit(u_shadowMap, u_lightProjView, u_shadowTexel, u_shadowWorldTexel.x, 149.0, worldPos, normal, ndl, nearEdge);
    if (nearEdge >= 1.0) return nearLit;
    float farEdge;
    float farLit = cascadeLit(u_shadowMapFar, u_lightProjViewFar, u_shadowTexelFar, u_shadowWorldTexel.y, 320.0, worldPos, normal, ndl, farEdge);
    float farW = farEdge > 0.0 ? farLit : 1.0;
    return mix(farW, nearLit, nearEdge);
}

vec3 evalDirectGGX(vec3 N, vec3 V, vec3 L, vec3 diffuseColor, vec3 F0, float alpha2, vec3 lightColor) {
    float NdotL = max(dot(N, L), 0.0);
    if (NdotL <= 0.0) return vec3(0.0);
    float NdotV = max(dot(N, V), 0.001);
    vec3 H = normalize(L + V);
    float NdotH = max(dot(N, H), 0.0);
    float VdotH = max(dot(V, H), 0.0);

    vec3 F = F0 + (1.0 - F0) * pow(1.0 - VdotH, 5.0);
    float denom = NdotH * NdotH * (alpha2 - 1.0) + 1.0;
    float D = alpha2 / max(PI * denom * denom, 0.0001);

    // Height-correlated Smith GGX visibility
    float gv = NdotL * sqrt(NdotV * NdotV * (1.0 - alpha2) + alpha2);
    float gl = NdotV * sqrt(NdotL * NdotL * (1.0 - alpha2) + alpha2);
    float vis = 0.5 / max(gv + gl, 0.0001);

    vec3 spec = D * vis * F;
    vec3 diff = diffuseColor * RECIPROCAL_PI;
    return (diff + spec) * lightColor * NdotL;
}

vec3 evalThreeStandardLighting(
    vec3 worldPos,
    vec3 N,
    vec3 albedo,
    float roughness,
    float metalness,
    vec3 emissive,
    float receiveShadow
) {
    vec3 V = normalize(u_camPos - worldPos);
    vec3 diffuseColor = albedo * (1.0 - metalness);
    vec3 F0 = mix(vec3(0.04), albedo, metalness);
    float r = clamp(roughness, 0.0525, 1.0);
    float alpha = r * r;
    float alpha2 = alpha * alpha;

    // 1. Directional sun light with soft PCF shadows
    float shadow = receiveShadow > 0.5 ? sampleShadowPCF(worldPos, N) : 1.0;
    if (u_giantOpacity > 0.0 && shadow > 0.0) {
        vec3 uvz = (u_giantLight * vec4(worldPos, 1.0)).xyz * 0.5 + 0.5;
        if (all(greaterThan(uvz.xy, vec2(0.0))) && all(lessThan(uvz.xy, vec2(1.0)))) {
            vec2 mask = texture(u_giantMask, uvz.xy).rg;
            float behind = smoothstep(-0.003, 0.006, mask.g - (1.0 - uvz.z));
            shadow = min(shadow, 1.0 - 0.93 * u_giantOpacity * mask.r * behind);
        }
    }
    vec3 direct = evalDirectGGX(N, V, u_sunDir, diffuseColor, F0, alpha2, u_sunColor * u_sunIntensity) * shadow;

    // 2. Point lights (inverse-square decay with smooth cutoff)
    for (int i = 0; i < 4; i++) {
        if (i >= u_pointLightCount) break;
        vec3 toLight = u_pointPos[i] - worldPos;
        float dist2 = dot(toLight, toLight);
        float cutoff2 = u_pointParams[i].y;
        if (dist2 < cutoff2) {
            vec3 L = toLight * inversesqrt(max(dist2, 1e-8));
            float dRatio2 = dist2 / cutoff2;
            float smoothWin = clamp(1.0 - dRatio2 * dRatio2, 0.0, 1.0);
            float atten = (smoothWin * smoothWin) / max(dist2, 0.01);
            direct += evalDirectGGX(N, V, L, diffuseColor, F0, alpha2, u_pointColor[i] * u_pointParams[i].x * atten);
        }
    }

#ifdef DESERT_GROUND
    // Interpolated triangle heights deviate from the analytical hills on the coarse outer grid.
    // The ground is its own AO reference, so never re-sample the heightfield here.
    float aoH = 0.0;
#else
    float aoH = worldPos.y - aoHeight(worldPos.xz);
#endif
    float aoGround = mix(0.5, 1.0, smoothstep(0.0, 1.1, aoH));
    float aoSide = mix(0.78, 1.0, smoothstep(-0.2, 0.6, N.y));
    float ao = aoGround * aoSide;
    direct *= mix(1.0, ao, 0.35);

    // 3. Hemisphere light ( irradiance = mix(ground, sky, 0.5*N.y+0.5) * intensity,
    //    multiplied by BRDF_Lambert = diffuseColor * RECIPROCAL_PI)
    float hemiW = 0.5 * N.y + 0.5;
    vec3 hemiIrradiance = mix(u_groundColor, u_skyColor, hemiW) * u_hemiIntensity;
    vec3 indirectDiffuse = hemiIrradiance * diffuseColor * RECIPROCAL_PI * ao;

    return direct + indirectDiffuse + emissive;
}

vec3 applyFogExp2(vec3 color, vec3 worldPos) {
    float fogDepth = length(u_camPos - worldPos);
    float fogFactor = 1.0 - exp(-u_fogDensity * u_fogDensity * fogDepth * fogDepth);
    return mix(color, u_fogColor, clamp(fogFactor, 0.0, 1.0));
}

vec3 RRTAndODTFit(vec3 v) {
    vec3 a = v * (v + 0.0245786) - 0.000090537;
    vec3 b = v * (0.983729 * v + 0.4329510) + 0.238081;
    return a / b;
}

vec3 ACESFilmicToneMapping(vec3 color) {
    const mat3 ACESInputMat = mat3(
        vec3(0.59719, 0.07600, 0.02840),
        vec3(0.35458, 0.90834, 0.13383),
        vec3(0.04823, 0.01566, 0.83777)
    );
    const mat3 ACESOutputMat = mat3(
        vec3( 1.60475, -0.10208, -0.00327),
        vec3(-0.53108,  1.10813, -0.07276),
        vec3(-0.07367, -0.00605,  1.07602)
    );
    color *= u_exposure / 0.6;
    color = ACESInputMat * color;
    color = RRTAndODTFit(color);
    color = ACESOutputMat * color;
    return clamp(color, 0.0, 1.0);
}

vec3 linearToSRGB(vec3 c) {
    vec3 lo = c * 12.92;
    vec3 hi = pow(max(c, vec3(0.0)), vec3(1.0 / 2.4)) * 1.055 - 0.055;
    return mix(lo, hi, step(vec3(0.0031308), c));
}

vec3 srgbToLinear(vec3 c) {
    vec3 lo = c / 12.92;
    vec3 hi = pow((c + 0.055) / 1.055, vec3(2.4));
    return mix(lo, hi, step(vec3(0.04045), c));
}
"""

    val LANDSCAPE = GLSL_THREE_PBR_COMMON + ColossusRenderer.DISPLAY_GLSL + Atmosphere.LANDSCAPE_GLSL + """
uniform vec3 u_hzFog;
uniform float u_fogScale;

vec3 landscapeColor(vec3 lit, vec3 ray, float edge) {
    float mist = landscapeMist(length(ray) * u_fogDensity * u_fogScale);
    vec3 surface = linearToSRGB(ACESFilmicToneMapping(lit));
    vec3 haze = displayEncode(horizonHaze(normalize(ray), u_sunDir, u_hzFog));
    return mix(surface, haze, mix(mist, 1.0, edge));
}
"""

    // A single draw can reuse a carved mesh at several world transforms.
    const val MODEL_BATCH_SIZE = 32

    /** 24-bit RGB depth packing, works on both desktop GL30 and WebGL2. */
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

    const val STRUCTURE_DEPTH_VERTEX = """
// Ordinary vec3 positions default to w=1. Combined meshes store a one-based model slot.
in vec4 a_position;
uniform mat4 u_lightProjView;
uniform mat4 u_models[$MODEL_BATCH_SIZE];
void main() {
    gl_Position = u_lightProjView * (u_models[gl_InstanceID + int(a_position.w) - 1] * vec4(a_position.xyz, 1.0));
}
"""

    const val STONE_STRIDE = 4 + PolyhedronBuilder.MAX_SHADER_PLANES
    // WebGL2 devices vary widely in fragment uniform capacity. Reserve 64 vec4s
    // for lights, shadow maps and surface controls. Keep the original desktop budget.
    val STONE_BATCH_SIZE = if (Gdx.app.type == com.badlogic.gdx.Application.ApplicationType.WebGL) {
        val limit = com.badlogic.gdx.utils.BufferUtils.newIntBuffer(1)
        Gdx.gl.glGetIntegerv(GL20.GL_MAX_FRAGMENT_UNIFORM_VECTORS, limit)
        ((limit.get(0) - 64) / STONE_STRIDE).coerceIn(5, 12)
    } else 5
    const val STONE_VERTEX = """
in vec4 a_position;
flat out int v_stone;
in vec3 a_normal;

uniform mat4 u_projView;
uniform mat4 u_models[$MODEL_BATCH_SIZE];

out vec3 v_worldPos;
out vec3 v_localPos;
out vec3 v_worldNormal;

void main() {
    // Instanced copies share one material. Combined meshes encode the slot in w.
    v_stone = int(a_position.w) - 1;
    mat4 model = u_models[gl_InstanceID + v_stone];
    vec4 wp = model * vec4(a_position.xyz, 1.0);
    v_worldPos = wp.xyz;
    v_localPos = a_position.xyz;
    v_worldNormal = normalize(mat3(model) * a_normal);
    gl_Position = u_projView * wp;
}
"""

    val STONE_FRAGMENT = """
in vec3 v_worldPos;
in vec3 v_localPos;
in vec3 v_worldNormal;

out vec4 fragColor;

flat in int v_stone;
uniform vec4 u_stones[${STONE_BATCH_SIZE * STONE_STRIDE}];
uniform float u_gradStrength;
uniform float u_noiseStrength;
uniform float u_edgeStrength;

$GLSL_THREE_PBR_COMMON

float hash31(vec3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

float noise3D(vec3 p) {
    vec3 i = floor(p);
    vec3 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float n000 = hash31(i + vec3(0.0, 0.0, 0.0));
    float n100 = hash31(i + vec3(1.0, 0.0, 0.0));
    float n010 = hash31(i + vec3(0.0, 1.0, 0.0));
    float n110 = hash31(i + vec3(1.0, 1.0, 0.0));
    float n001 = hash31(i + vec3(0.0, 0.0, 1.0));
    float n101 = hash31(i + vec3(1.0, 0.0, 1.0));
    float n011 = hash31(i + vec3(0.0, 1.0, 1.0));
    float n111 = hash31(i + vec3(1.0, 1.0, 1.0));
    float nx00 = mix(n000, n100, f.x);
    float nx10 = mix(n010, n110, f.x);
    float nx01 = mix(n001, n101, f.x);
    float nx11 = mix(n011, n111, f.x);
    float nxy0 = mix(nx00, nx10, f.y);
    float nxy1 = mix(nx01, nx11, f.y);
    return mix(nxy0, nxy1, f.z);
}

float fbm3D(vec3 p) {
    float v = 0.0;
    float a = 0.5;
    for (int i = 0; i < 3; i++) {
        v += a * noise3D(p);
        p = p * 2.05 + vec3(13.1, 7.7, 5.3);
        a *= 0.5;
    }
    return v;
}

void main() {
    vec3 N = normalize(v_worldNormal);
    int slot = v_stone * $STONE_STRIDE;
    vec4 surface = u_stones[slot];
    vec4 bounds = u_stones[slot + 1];
    vec4 joint = u_stones[slot + 2];
    vec3 diffuseCol = surface.rgb;

    float hNorm = clamp((v_localPos.y - bounds.x) / max(bounds.y - bounds.x, 0.001), 0.0, 1.0);

    // 1. Vertical gradient, joint AO, and top sand dust
    vec3 baseCol = diffuseCol;
    vec3 darkTint = baseCol * vec3(0.68, 0.65, 0.62);
    vec3 lightTint = baseCol * vec3(1.12, 1.10, 1.05);
    vec3 gradCol = mix(darkTint, lightTint, smoothstep(0.0, 1.0, hNorm));

    float upFactor = smoothstep(0.45, 0.92, N.y);
    vec3 dustCol = vec3(0.92, 0.84, 0.68);
    gradCol = mix(gradCol, dustCol, upFactor * 0.28);

    if (u_stones[slot + 3].x > 0.5) {
        float jDist = abs(dot(joint.xyz, v_localPos) - joint.w);
        float jAO = 1.0 - (1.0 - smoothstep(0.0, 0.14, jDist)) * 0.34;
        gradCol *= jAO;
    }
    diffuseCol = mix(baseCol, gradCol, u_gradStrength);

    // 2. 3D sandstone strata & mineral grain
    float strata = sin(v_localPos.y * 14.0 + fbm3D(v_localPos * 2.5) * 3.5) * 0.5 + 0.5;
    float grain = fbm3D(v_localPos * 9.5);
    float pat = mix(0.86, 1.12, strata * 0.55 + grain * 0.45);
    diffuseCol *= mix(1.0, pat, u_noiseStrength);

    // 3. SDF edge wear and highlight from the polyhedron planes
    float d1 = 999.0;
    float d2 = 999.0;
    for (int i = 0; i < 28; i++) {
        if (i >= int(bounds.w)) break;
        float dist = abs(u_stones[slot + 4 + i].w - dot(u_stones[slot + 4 + i].xyz, v_localPos));
        if (dist < d1) {
            d2 = d1;
            d1 = dist;
        } else if (dist < d2) {
            d2 = dist;
        }
    }
    float edgeMask = 1.0 - smoothstep(0.008, 0.055, d2);
    vec3 edgeHighlight = diffuseCol * 1.24 + vec3(0.05, 0.04, 0.02);
    diffuseCol = mix(diffuseCol, edgeHighlight, edgeMask * 0.52 * u_edgeStrength);

    // The two faces of a shutter share a centred crystal. Keep its spill local
    // to the slab so distant doors do not compete for the four point lights.
    float glow = u_stones[slot + 3].y;
    vec3 spill = vec3(0.0);
    if (glow > 0.0) {
        float r2 = dot(v_localPos.xy, v_localPos.xy);
        spill = vec3(0.012, 0.74, 1.0) * (glow * exp(-6.5 * r2));
    }
    vec3 lit = evalThreeStandardLighting(v_worldPos, N, diffuseCol, surface.w, bounds.z, spill, 1.0);
    lit = applyFogExp2(lit, v_worldPos);
    lit = ACESFilmicToneMapping(lit);
    fragColor = vec4(linearToSRGB(lit), 1.0);
}
"""

    const val STANDARD_VERTEX = """
// Ordinary vec3 positions default to w=1. Combined meshes store a one-based model slot.
in vec4 a_position;
in vec3 a_normal;

uniform mat4 u_projView;
uniform mat4 u_models[$MODEL_BATCH_SIZE];

out vec3 v_worldPos;
out vec3 v_worldNormal;

void main() {
    mat4 model = u_models[gl_InstanceID + int(a_position.w) - 1];
    vec4 wp = model * vec4(a_position.xyz, 1.0);
    v_worldPos = wp.xyz;
    v_worldNormal = normalize(mat3(model) * a_normal);
    gl_Position = u_projView * wp;
}
"""

    val STANDARD_FRAGMENT = """
in vec3 v_worldPos;
in vec3 v_worldNormal;

out vec4 fragColor;

uniform vec3 u_baseColor;
uniform vec3 u_emissiveColor;
uniform float u_emissiveIntensity;
uniform float u_roughness;
uniform float u_metalness;
uniform float u_opacity;

$GLSL_THREE_PBR_COMMON

void main() {
    vec3 N = normalize(v_worldNormal);
    if (!gl_FrontFacing) N = -N;
    vec3 lit = evalThreeStandardLighting(
        v_worldPos, N, u_baseColor, u_roughness, u_metalness,
        u_emissiveColor * u_emissiveIntensity, 1.0
    );
    lit = applyFogExp2(lit, v_worldPos);
    lit = ACESFilmicToneMapping(lit);
    fragColor = vec4(linearToSRGB(lit), u_opacity);
}
"""

    const val GROUND_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec2 a_texCoord0;

uniform mat4 u_projView;
uniform mat4 u_model;

out vec3 v_worldPos;
out vec3 v_worldNormal;
out vec2 v_uv;

void main() {
    vec4 wp = u_model * vec4(a_position, 1.0);
    v_worldPos = wp.xyz;
    v_worldNormal = normalize(mat3(u_model) * a_normal);
    v_uv = a_texCoord0;
    gl_Position = u_projView * wp;
}
"""

    val GROUND_FRAGMENT = """
in vec3 v_worldPos;
in vec3 v_worldNormal;
in vec2 v_uv;

out vec4 fragColor;

uniform sampler2D u_sandTex;

$GLSL_THREE_PBR_COMMON

void main() {
    vec3 N = normalize(v_worldNormal);
    vec3 albedo = srgbToLinear(texture(u_sandTex, v_uv).rgb);
    vec3 lit = evalThreeStandardLighting(v_worldPos, N, albedo, 0.94, 0.0, vec3(0.0), 1.0);
    lit = applyFogExp2(lit, v_worldPos);
    lit = ACESFilmicToneMapping(lit);
    fragColor = vec4(linearToSRGB(lit), 1.0);
}
"""

    const val BASIC_VERTEX = """
in vec3 a_position;
in vec2 a_texCoord0;

uniform mat4 u_projView;
uniform mat4 u_models[$MODEL_BATCH_SIZE];

out vec3 v_worldPos;
out vec2 v_uv;

void main() {
    mat4 model = u_models[gl_InstanceID];
    vec4 wp = model * vec4(a_position, 1.0);
    v_worldPos = wp.xyz;
    v_uv = a_texCoord0;
    gl_Position = u_projView * wp;
}
"""

    const val BASIC_FRAGMENT = """
in vec3 v_worldPos;
in vec2 v_uv;

out vec4 fragColor;

uniform vec3 u_baseColor;
uniform float u_opacity;
uniform int u_useTex;
uniform sampler2D u_tex;
uniform vec3 u_camPos;
uniform vec3 u_fogColor;
uniform float u_fogDensity;
uniform float u_exposure;

vec3 srgbToLinear(vec3 c) {
    vec3 lo = c / 12.92;
    vec3 hi = pow((c + 0.055) / 1.055, vec3(2.4));
    return mix(lo, hi, step(vec3(0.04045), c));
}

vec3 RRTAndODTFit(vec3 v) {
    vec3 a = v * (v + 0.0245786) - 0.000090537;
    vec3 b = v * (0.983729 * v + 0.4329510) + 0.238081;
    return a / b;
}

vec3 ACESFilmicToneMapping(vec3 color) {
    const mat3 ACESInputMat = mat3(
        vec3(0.59719, 0.07600, 0.02840),
        vec3(0.35458, 0.90834, 0.13383),
        vec3(0.04823, 0.01566, 0.83777)
    );
    const mat3 ACESOutputMat = mat3(
        vec3( 1.60475, -0.10208, -0.00327),
        vec3(-0.53108,  1.10813, -0.07276),
        vec3(-0.07367, -0.00605,  1.07602)
    );
    color *= u_exposure / 0.6;
    color = ACESInputMat * color;
    color = RRTAndODTFit(color);
    color = ACESOutputMat * color;
    return clamp(color, 0.0, 1.0);
}

vec3 linearToSRGB(vec3 c) {
    vec3 lo = c * 12.92;
    vec3 hi = pow(max(c, vec3(0.0)), vec3(1.0 / 2.4)) * 1.055 - 0.055;
    return mix(lo, hi, step(vec3(0.0031308), c));
}

void main() {
    vec3 baseCol = u_baseColor;
    float alpha = u_opacity;
    if (u_useTex == 1) {
        vec4 texel = texture(u_tex, v_uv);
        baseCol *= srgbToLinear(texel.rgb);
        alpha *= texel.a;
    }
    float fogDepth = length(u_camPos - v_worldPos);
    float fogFactor = 1.0 - exp(-u_fogDensity * u_fogDensity * fogDepth * fogDepth);
    vec3 col = mix(baseCol, u_fogColor, clamp(fogFactor * 0.3, 0.0, 1.0));
    col = ACESFilmicToneMapping(col);
    fragColor = vec4(linearToSRGB(col), alpha);
}
"""

    const val WIRE_VERTEX = """
in vec3 a_position;

uniform mat4 u_projView;
uniform mat4 u_model;

void main() {
    gl_Position = u_projView * (u_model * vec4(a_position * 1.002, 1.0));
}
"""

    const val WIRE_FRAGMENT = """
out vec4 fragColor;

void main() {
    // 0x261a10 with opacity 0.38
    fragColor = vec4(0.149, 0.102, 0.063, 0.38);
}
"""
}
