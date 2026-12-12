package jam.colossusawake.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.utils.Disposable

/**
 * Fullscreen procedural dark overcast sky dome with drifting storm clouds,
 * pale atmospheric scatter, and a deep misty horizon matching the volumetric fog.
 */
class SkyRenderer(displayOutput: Boolean = false) : Disposable {
    private val mesh = Mesh(true, 3, 3, VertexAttribute.Position()).apply {
        setVertices(floatArrayOf(-1f, -1f, 0f, 3f, -1f, 0f, -1f, 3f, 0f))
        setIndices(shortArrayOf(0, 1, 2))
    }
    private val shader = shader(VERTEX, if (displayOutput) displayFragment() else FRAGMENT)
    private val invProjView = Matrix4()

    fun render(camera: Camera, time: Float) {
        invProjView.set(camera.combined).inv()

        // Rendered AFTER opaque geometry at exact far depth (1.0) with GL_LEQUAL so Early-Z skips occluded sky pixels.
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthFunc(GL20.GL_LEQUAL)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)

        shader.bind()
        shader.setUniformMatrix("u_invProjView", invProjView)
        shader.setUniformf("u_camPos", camera.position)
        shader.setUniformf("u_lightDir", Atmosphere.lightDir)
        shader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        shader.setUniformf("u_time", time)
        mesh.render(shader, GL20.GL_TRIANGLES)

        Gdx.gl.glDepthFunc(GL20.GL_LESS)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    override fun dispose() {
        mesh.dispose()
        shader.dispose()
    }

    private companion object {
        fun displayFragment(): String = FRAGMENT
            .replace("void main()", ColossusRenderer.DISPLAY_GLSL + "\nvoid main()")
            .replace("fragColor = vec4(sky, 1.0);", "fragColor = vec4(displayEncode(sky), 0.5);")

        const val VERTEX = """
in vec3 a_position;
uniform mat4 u_invProjView;
uniform vec3 u_camPos;
out vec3 v_ray;
void main() {
    // All three clip-space vertices have w=1. Interpolate the unnormalised
    // direction, leaving only the normalization for the fragment shader.
    vec4 farWorld = u_invProjView * vec4(a_position.xy, 1.0, 1.0);
    v_ray = farWorld.xyz - u_camPos * farWorld.w;
    gl_Position = vec4(a_position.xy, 1.0, 1.0);
}
"""

        const val FRAGMENT = """
in vec3 v_ray;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.HORIZON_GLSL}

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float fbm3(vec2 p) {
    float v = 0.0;
    float a = 0.5;
    mat2 rot = mat2(0.8, 0.6, -0.6, 0.8);
    for (int i = 0; i < 3; i++) {
        v += a * vnoise(p);
        p = rot * p * 2.05;
        a *= 0.5;
    }
    return v;
}

float fbm2(vec2 p) {
    mat2 rot = mat2(0.8, 0.6, -0.6, 0.8);
    return 0.65 * vnoise(p) + 0.35 * vnoise(rot * p * 2.08);
}

void main() {
    vec3 dir = normalize(v_ray);

    float elev = clamp(dir.y, 0.0, 1.0);
    // Sun-drenched Journey / BotW desert sky: deep cerulean zenith -> airy turquoise -> warm sunlit peach horizon.
    vec3 zenith = vec3(0.14, 0.34, 0.64);
    vec3 midSky = vec3(0.36, 0.60, 0.80);
    vec3 horizonBase = vec3(0.84, 0.75, 0.62);
    vec3 sky = mix(horizonBase, midSky, smoothstep(0.0, 0.30, elev));
    sky = mix(sky, zenith, smoothstep(0.24, 0.88, elev));

    float sunDot = max(dot(dir, u_lightDir), 0.0);

    // Soft sunlit ivory-gold cirrus & cumulus ribbons drifting across the desert sky.
    if (dir.y > 0.02) {
        vec2 cloudUv = dir.xz / (dir.y + 0.22) * 1.15 + vec2(u_time * 0.012, u_time * 0.008);
        float c1 = fbm3(cloudUv);
        float c2 = fbm2(cloudUv * 2.0 - vec2(u_time * 0.009, -u_time * 0.006));
        float clouds = smoothstep(0.44, 0.82, c1 * 0.68 + c2 * 0.32);
        float horizonFade = smoothstep(0.02, 0.22, dir.y);
        vec3 cloudShade = vec3(0.56, 0.64, 0.76);
        vec3 cloudLit = mix(vec3(0.96, 0.92, 0.84), vec3(1.00, 0.88, 0.68), pow(sunDot, 2.0));
        vec3 cloudCol = mix(cloudShade, cloudLit, 0.55 + 0.45 * pow(sunDot, 1.8));
        sky = mix(sky, cloudCol, clouds * 0.62 * horizonFade);
    }

    // Crisp radiant desert sun disc + warm golden atmospheric halo.
    sky += vec3(0.48, 0.34, 0.18) * pow(sunDot, 5.0) * 0.55;
    sky += vec3(0.95, 0.80, 0.52) * pow(sunDot, 36.0) * 0.65;
    sky += vec3(1.35, 1.22, 0.96) * smoothstep(0.9965, 0.9992, sunDot);

    // Seamless sunlit horizon mist band matching applyVolumetricFog at far distance.
    float horizonMist = exp(-abs(dir.y) * 7.5);
    vec3 horizonCol = horizonHaze(dir, u_lightDir, u_fog);
    sky = mix(sky, horizonCol, horizonMist * 0.92);

    fragColor = vec4(sky, 1.0);
}
"""
    }
}
