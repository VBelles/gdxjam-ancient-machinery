package jam.ancient.render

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
class SkyRenderer : Disposable {
    private val mesh = Mesh(true, 3, 3, VertexAttribute.Position()).apply {
        setVertices(floatArrayOf(-1f, -1f, 0f, 3f, -1f, 0f, -1f, 3f, 0f))
        setIndices(shortArrayOf(0, 1, 2))
    }
    private val shader = shader(VERTEX, FRAGMENT)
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
        const val VERTEX = """
in vec3 a_position;
out vec2 v_ndc;
void main() {
    v_ndc = a_position.xy;
    gl_Position = vec4(a_position.xy, 1.0, 1.0);
}
"""

        const val FRAGMENT = """
in vec2 v_ndc;
uniform mat4 u_invProjView;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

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

float fbm(vec2 p) {
    float v = 0.0;
    float a = 0.5;
    mat2 rot = mat2(0.8, 0.6, -0.6, 0.8);
    for (int i = 0; i < 4; i++) {
        v += a * vnoise(p);
        p = rot * p * 2.05;
        a *= 0.5;
    }
    return v;
}

void main() {
    vec4 farWorld = u_invProjView * vec4(v_ndc, 1.0, 1.0);
    vec3 dir = normalize(farWorld.xyz / farWorld.w - u_camPos);

    float elev = clamp(dir.y, 0.0, 1.0);
    vec3 zenith = vec3(0.085, 0.115, 0.165);
    vec3 midSky = vec3(0.165, 0.195, 0.235);
    vec3 sky = mix(u_fog, midSky, smoothstep(0.0, 0.28, elev));
    sky = mix(sky, zenith, smoothstep(0.24, 0.88, elev));

    // Drifting stormy overcast cloud deck with warm bruised-amber underlighting near the sun.
    if (dir.y > 0.01) {
        vec2 cloudUv = dir.xz / (dir.y + 0.18) * 1.45 + vec2(u_time * 0.018, u_time * 0.011);
        float c1 = fbm(cloudUv);
        float c2 = fbm(cloudUv * 2.1 - vec2(u_time * 0.012, -u_time * 0.008));
        float clouds = smoothstep(0.30, 0.78, c1 * 0.68 + c2 * 0.32);
        float horizonFade = smoothstep(0.01, 0.20, dir.y);
        vec3 darkCloud = vec3(0.095, 0.110, 0.135);
        vec3 coolRim = vec3(0.27, 0.31, 0.36);
        vec3 warmRim = vec3(0.46, 0.35, 0.25);
        float sunAlign = max(dot(dir, u_lightDir), 0.0);
        vec3 litEdge = mix(coolRim, warmRim, pow(sunAlign, 2.2));
        vec3 cloudCol = mix(darkCloud, litEdge, pow(sunAlign, 2.6) * 0.65 + (1.0 - clouds) * 0.32);
        sky = mix(sky, cloudCol, clouds * 0.78 * horizonFade);
    }

    // Radiant overcast sun break feeding volumetric crepuscular god rays around the colossus & arches.
    float sunDot = max(dot(dir, u_lightDir), 0.0);
    sky += vec3(0.45, 0.31, 0.18) * pow(sunDot, 5.0) * 0.78;
    sky += vec3(0.95, 0.80, 0.60) * pow(sunDot, 28.0) * 0.85;
    sky += vec3(1.0, 0.95, 0.85) * pow(sunDot, 140.0) * 0.95;

    // Horizon mist band matching the 100% fog dissolve color at the far horizon.
    float horizonMist = exp(-abs(dir.y) * 8.5);
    vec3 horizonCol = u_fog + vec3(0.32, 0.22, 0.14) * pow(sunDot, 4.0) + vec3(0.04, 0.055, 0.06);
    sky = mix(sky, horizonCol, horizonMist * 0.92);

    fragColor = vec4(sky, 1.0);
}
"""
    }
}
