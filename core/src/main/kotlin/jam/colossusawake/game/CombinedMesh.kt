package jam.colossusawake.game

import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.utils.Disposable

/** Cache geometry only. Each piece still gets its own animated model matrix. */
internal class CombinedMesh : Disposable {
    private val sources = ArrayList<Mesh>()
    private var combined: Mesh? = null

    inline fun <T> get(nodes: List<T>, meshOf: (T) -> Mesh): Mesh? {
        // Wait for a stable sequence so a moving camera doesn't rebuild buffers every frame.
        if (sources.size != nodes.size || nodes.indices.any { sources[it] !== meshOf(nodes[it]) }) {
            sources.clear()
            for (node in nodes) sources.add(meshOf(node))
            dispose()
            return null
        }
        combined?.let { return it }
        val count = sources.sumOf { it.numVertices }
        if (count > 32767) return null
        val vertices = FloatArray(count * 7)
        val indices = ShortArray(sources.sumOf { it.numIndices })
        var base = 0
        var offset = 0
        for ((slot, mesh) in sources.withIndex()) {
            val src = mesh.getVertices(FloatArray(mesh.numVertices * 6))
            for (i in 0 until mesh.numVertices) {
                val dst = (base + i) * 7
                src.copyInto(vertices, dst, i * 6, i * 6 + 3)
                vertices[dst + 3] = (slot + 1).toFloat()
                src.copyInto(vertices, dst + 4, i * 6 + 3, i * 6 + 6)
            }
            mesh.getIndices(indices, offset)
            for (i in offset until offset + mesh.numIndices) indices[i] = (indices[i] + base).toShort()
            base += mesh.numVertices
            offset += mesh.numIndices
        }
        return Mesh(true, count, indices.size,
            VertexAttribute(Usage.Position, 4, "a_position"), VertexAttribute.Normal()).apply {
            setVertices(vertices)
            setIndices(indices)
            combined = this
        }
    }

    override fun dispose() {
        combined?.dispose()
        combined = null
    }
}
