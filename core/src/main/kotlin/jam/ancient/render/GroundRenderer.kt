package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.utils.Disposable

class GroundRenderer : Disposable {
    private val mesh = Mesh(true, 4, 6, VertexAttribute.Position()).apply {
        val s = 3000f
        setVertices(floatArrayOf(-s, 0f, -s, s, 0f, -s, s, 0f, s, -s, 0f, s))
        setIndices(shortArrayOf(0, 1, 2, 2, 3, 0))
    }
    private val shader = shader(VERTEX, FRAGMENT)

    fun render(camera: Camera) {
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        shader.bind()
        shader.setUniformMatrix("u_projView", camera.combined)
        shader.setUniformf("u_camPos", camera.position)
        shader.setUniformf("u_lightDir", Atmosphere.lightDir)
        shader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        mesh.render(shader, GL20.GL_TRIANGLES)
    }

    override fun dispose() {
        mesh.dispose()
        shader.dispose()
    }

    private companion object {
        const val VERTEX = """
in vec3 a_position;
uniform mat4 u_projView;
out vec3 v_world;
void main() {
    v_world = a_position;
    gl_Position = u_projView * vec4(a_position, 1.0);
}
"""

        const val FRAGMENT = """
in vec3 v_world;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
out vec4 fragColor;

float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

void main() {
    vec2 uv = v_world.xz / 4.0;
    vec2 f = fract(uv);
    float seam = smoothstep(0.0, 0.03, min(min(f.x, f.y), min(1.0 - f.x, 1.0 - f.y)));
    vec3 sand = vec3(0.62, 0.55, 0.43) * (0.85 + 0.15 * hash(floor(uv)));
    vec3 color = sand * (0.75 + 0.25 * seam) * (u_lightDir.y * 0.9 + 0.3);
    float fog = 1.0 - exp(-length(v_world - u_camPos) * 0.004);
    fragColor = vec4(mix(color, u_fog, fog), 1.0);
}
"""
    }
}
