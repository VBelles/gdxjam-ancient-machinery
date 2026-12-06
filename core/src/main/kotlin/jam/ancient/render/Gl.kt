package jam.ancient.render

import com.badlogic.gdx.Application
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.Vector3

object Atmosphere {
    val fog = Color(0.66f, 0.60f, 0.52f, 1f)
    val lightDir: Vector3 = Vector3(0.5f, 0.8f, 0.35f).nor()
}

fun shader(vertex: String, fragment: String): ShaderProgram {
    val header = if (Gdx.app.type == Application.ApplicationType.WebGL) "#version 300 es\nprecision highp float;\n" else "#version 150\n"
    return ShaderProgram(header + vertex, header + fragment).also { check(it.isCompiled) { it.log } }
}

/** Unit cube centered on the origin, positions in [-0.5, 0.5], flat normals. */
fun cubeMesh(): Mesh {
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
