package jam.ancient

import com.badlogic.gdx.Application
import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.utils.ScreenUtils

class InstancingSpike : ApplicationAdapter() {
    private lateinit var mesh: Mesh
    private lateinit var shader: ShaderProgram
    private lateinit var camera: PerspectiveCamera
    private lateinit var instanceData: FloatArray
    private var count = 50_000
    private var time = 0f
    private var logTimer = 0f

    override fun create() {
        val gl30 = Gdx.gl30
        Gdx.app.log("spike", "GL30: ${gl30 != null}, version: ${Gdx.gl.glGetString(GL20.GL_VERSION)}")
        if (gl30 == null) return

        mesh = cube()
        mesh.enableInstancedRendering(
            true, MAX,
            VertexAttribute(Usage.Generic, 4, "a_inst0"),
            VertexAttribute(Usage.Generic, 4, "a_inst1"),
        )
        instanceData = FloatArray(MAX * FLOATS)
        for (i in 0 until MAX) {
            val o = i * FLOATS
            val r = 4f + MathUtils.random(60f)
            val a = MathUtils.random(MathUtils.PI2)
            instanceData[o] = MathUtils.cos(a) * r
            instanceData[o + 1] = MathUtils.random(-8f, 8f)
            instanceData[o + 2] = MathUtils.sin(a) * r
            instanceData[o + 3] = MathUtils.random(1000f)
            instanceData[o + 4] = MathUtils.random(-1f, 1f)
            instanceData[o + 5] = MathUtils.random(-1f, 1f)
            instanceData[o + 6] = MathUtils.random(-1f, 1f)
            instanceData[o + 7] = MathUtils.random(0.2f, 1.5f)
        }
        mesh.setInstanceData(instanceData, 0, count * FLOATS)

        val header = if (Gdx.app.type == Application.ApplicationType.WebGL) "#version 300 es\nprecision highp float;\n" else "#version 150\n"
        shader = ShaderProgram(header + VERTEX, header + FRAGMENT)
        check(shader.isCompiled) { shader.log }

        camera = PerspectiveCamera(60f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat()).apply {
            position.set(0f, 40f, 90f)
            lookAt(0f, 0f, 0f)
            near = 0.5f
            far = 500f
            update()
        }
    }

    override fun resize(width: Int, height: Int) {
        if (!::camera.isInitialized) return
        camera.viewportWidth = width.toFloat()
        camera.viewportHeight = height.toFloat()
        camera.update()
    }

    override fun render() {
        if (!::mesh.isInitialized) {
            ScreenUtils.clear(0.5f, 0f, 0f, 1f)
            return
        }
        val dt = Gdx.graphics.deltaTime
        time += dt
        if (Gdx.input.justTouched()) {
            count = if (count >= MAX) 50_000 else count * 2
            mesh.setInstanceData(instanceData, 0, count * FLOATS)
        }
        logTimer += dt
        if (logTimer > 1f) {
            logTimer = 0f
            Gdx.app.log("spike", "instances: $count, fps: ${Gdx.graphics.framesPerSecond}")
        }

        ScreenUtils.clear(0.08f, 0.07f, 0.06f, 1f, true)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        shader.bind()
        shader.setUniformMatrix("u_projView", camera.combined)
        shader.setUniformf("u_time", time)
        mesh.render(shader, GL20.GL_TRIANGLES)
    }

    override fun dispose() {
        if (!::mesh.isInitialized) return
        mesh.dispose()
        shader.dispose()
    }

    private fun cube(): Mesh {
        val faces = arrayOf(
            floatArrayOf(1f, 0f, 0f), floatArrayOf(-1f, 0f, 0f),
            floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, -1f, 0f),
            floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, -1f),
        )
        val verts = FloatArray(24 * 6)
        val idx = ShortArray(36)
        var v = 0
        for ((f, n) in faces.withIndex()) {
            val u = if (n[1] == 0f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(1f, 0f, 0f)
            val w = floatArrayOf(n[1] * u[2] - n[2] * u[1], n[2] * u[0] - n[0] * u[2], n[0] * u[1] - n[1] * u[0])
            for ((su, sw) in listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)) {
                for (k in 0..2) verts[v++] = (n[k] + u[k] * su + w[k] * sw) * 0.5f
                for (k in 0..2) verts[v++] = n[k]
            }
            val b = (f * 4).toShort()
            listOf(0, 1, 2, 2, 3, 0).forEachIndexed { j, o -> idx[f * 6 + j] = (b + o).toShort() }
        }
        return Mesh(true, 24, 36, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
            setVertices(verts)
            setIndices(idx)
        }
    }

    private companion object {
        const val MAX = 400_000
        const val FLOATS = 8

        const val VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform float u_time;
out vec3 v_color;

mat3 rotation(vec3 axis, float angle) {
    float s = sin(angle), c = cos(angle), oc = 1.0 - c;
    return mat3(
        oc * axis.x * axis.x + c, oc * axis.x * axis.y + axis.z * s, oc * axis.z * axis.x - axis.y * s,
        oc * axis.x * axis.y - axis.z * s, oc * axis.y * axis.y + c, oc * axis.y * axis.z + axis.x * s,
        oc * axis.z * axis.x + axis.y * s, oc * axis.y * axis.z - axis.x * s, oc * axis.z * axis.z + c);
}

void main() {
    float seed = a_inst0.w;
    float speed = a_inst1.w;
    mat3 spin = rotation(normalize(a_inst1.xyz + vec3(1e-4)), u_time * speed * 3.0 + seed);
    float orbit = u_time * speed * 0.2 / max(length(a_inst0.xz), 1.0) * 8.0;
    mat3 around = rotation(vec3(0.0, 1.0, 0.0), orbit);
    vec3 center = around * a_inst0.xyz + vec3(0.0, sin(u_time * speed + seed) * 1.5, 0.0);
    vec3 world = center + spin * a_position * 0.6;
    vec3 n = spin * a_normal;
    float light = 0.35 + 0.65 * max(dot(n, normalize(vec3(0.4, 1.0, 0.3))), 0.0);
    vec3 bronze = vec3(0.72, 0.45, 0.20);
    vec3 verdigris = vec3(0.26, 0.60, 0.52);
    v_color = mix(bronze, verdigris, fract(seed * 0.618)) * light;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        const val FRAGMENT = """
in vec3 v_color;
out vec4 fragColor;
void main() { fragColor = vec4(v_color, 1.0); }
"""
    }
}
