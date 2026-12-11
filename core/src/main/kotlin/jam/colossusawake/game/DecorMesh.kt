package jam.colossusawake.game

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import kotlin.math.abs

/** Bake one static prop into a single indexed mesh. Keep its original stones for collision boxes. */
internal class DecorMesh(structures: Structures, key: String, capacity: Int) {
    private val stones = ArrayList<StoneNode>()
    private val mesh: Mesh
    private val tmp = Matrix4()
    var radius = 0f
        private set

    init {
        val root = structures.buildStructure(key) ?: error(key)
        root.updateWorldMatrices(null)
        val parts = ArrayList<Pair<SceneNode, Mesh>>()
        fun gather(n: SceneNode) {
            when (n) {
                is StoneNode -> {
                    parts.add(n to n.geo.mesh)
                    if (n.collidable) stones.add(n)
                }
                is StandardNode -> parts.add(n to n.mesh)
            }
            for (child in n.children) gather(child)
        }
        gather(root)
        val count = parts.sumOf { it.second.numVertices }
        require(count in 1..65535)
        val vertices = FloatArray(count * STRIDE)
        val indices = ShortArray(parts.sumOf { it.second.numIndices })
        val pos = Vector3()
        val normal = Vector3()
        var v = 0
        var i = 0
        for ((node, source) in parts) {
            // PolyhedronBuilder emits interleaved positions and normals.
            require(source.vertexSize == 6 * 4)
            val src = source.getVertices(FloatArray(source.numVertices * 6))
            val base = v / STRIDE
            source.getIndices(indices, i)
            repeat(source.numIndices) {
                indices[i] = (indices[i] + base).toShort()
                i++
            }
            val stone = node as? StoneNode
            val mat = (node as? StandardNode)?.mat
            val color = stone?.baseColorLinear ?: mat!!.colorLinear
            val roughness = stone?.roughness ?: mat!!.roughness
            val edges = Vector3()
            for (j in src.indices step 6) {
                if (stone != null && j % 18 == 0) edgeDistances(src, j, stone.geo, edges)
                pos.set(src[j], src[j + 1], src[j + 2]).mul(node.worldMatrix)
                normal.set(src[j + 3], src[j + 4], src[j + 5]).rot(node.worldMatrix).nor()
                radius = maxOf(radius, pos.len())
                vertices[v++] = pos.x
                vertices[v++] = pos.y
                vertices[v++] = pos.z
                vertices[v++] = normal.x
                vertices[v++] = normal.y
                vertices[v++] = normal.z
                vertices[v++] = color.x
                vertices[v++] = color.y
                vertices[v++] = color.z
                vertices[v++] = roughness
                vertices[v++] = if (stone == null) -1f else {
                    val g = stone.geo
                    ((src[j + 1] - g.minY) / maxOf(0.001f, g.maxY - g.minY)).coerceIn(0f, 1f)
                }
                // Each component interpolates from zero on an outer edge to the distance
                // at its opposite vertex. Internal diagonals stay outside the highlight.
                val corner = j / 6 % 3
                vertices[v++] = if (corner == 0 || edges.x < 0f) abs(edges.x) else 0f
                vertices[v++] = if (corner == 1 || edges.y < 0f) abs(edges.y) else 0f
                vertices[v++] = if (corner == 2 || edges.z < 0f) abs(edges.z) else 0f
            }
        }
        mesh = structures.track(Mesh(true, count, indices.size, VertexAttribute.Position(), VertexAttribute.Normal(),
            VertexAttribute(Usage.Generic, 4, "a_material"), VertexAttribute(Usage.Generic, 1, "a_height"),
            VertexAttribute(Usage.Generic, 3, "a_edges")))
        mesh.setVertices(vertices)
        mesh.setIndices(indices)
        mesh.enableInstancedRendering(false, capacity,
            VertexAttribute(Usage.Generic, 4, "a_origin"), VertexAttribute(Usage.Generic, 3, "a_basis"))
    }

    /** PolyhedronBuilder emits triangle fans with three unique vertices per triangle.
     * An edge is on the face perimeter only if a second cutting plane contains both ends. */
    private fun edgeDistances(src: FloatArray, start: Int, geo: CarvedGeometry, out: Vector3) {
        out.set(-1f, -1f, -1f)
        for (plane in geo.planes) {
            fun distance(i: Int) = abs(plane.d - plane.n.dot(src[i], src[i + 1], src[i + 2]))
            val a = distance(start)
            val b = distance(start + 6)
            val c = distance(start + 12)
            if (a > EPS && b <= EPS && c <= EPS) out.x = a
            if (b > EPS && a <= EPS && c <= EPS) out.y = b
            if (c > EPS && a <= EPS && b <= EPS) out.z = c
        }
    }

    fun addCollisions(world: CollisionWorld, transform: Matrix4) {
        for (stone in stones) world.addStone(stone.geo, tmp.set(transform).mul(stone.worldMatrix))
    }

    fun draw(shader: ShaderProgram, data: FloatArray, size: Int) {
        mesh.setInstanceData(data, 0, size)
        mesh.bind(shader)
        // The depth and colour programs may assign different slots to instance attributes.
        for (name in VERTEX_ATTRIBUTES) {
            val loc = shader.getAttributeLocation(name)
            if (loc >= 0) Gdx.gl30.glVertexAttribDivisor(loc, 0)
        }
        mesh.render(shader, GL20.GL_TRIANGLES, 0, mesh.numIndices, false)
        mesh.unbind(shader)
    }

    companion object {
        private const val EPS = 0.0001f
        private const val STRIDE = 14
        private val VERTEX_ATTRIBUTES = arrayOf("a_position", "a_normal", "a_material", "a_height", "a_edges")
    }
}

internal object DecorShaders {
    const val VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_material;
in float a_height;
in vec3 a_edges;
out vec3 v_edges;
in vec4 a_origin;
in vec3 a_basis;
uniform mat4 u_projView;
out vec3 v_worldPos;
out vec3 v_normal;
out vec4 v_material;
out float v_height;
flat out float v_fade;
void main() {
    mat3 basis = mat3(a_basis.x, 0.0, -a_basis.y, 0.0, a_basis.z, 0.0, a_basis.y, 0.0, a_basis.x);
    v_worldPos = a_origin.xyz + basis * a_position;
    v_normal = basis * a_normal;
    v_material = a_material;
    v_height = a_height;
    v_edges = a_edges;
    v_fade = a_origin.w;
    gl_Position = u_projView * vec4(v_worldPos, 1.0);
}
"""
    private const val FADE = """
flat in float v_fade;
void fadeProp() {
    // Screen-door transparency keeps depth writes and doesn't require sorting instances.
    if (v_fade < 1.0 && fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) >= v_fade) discard;
}
"""
    val DEPTH = FADE + """
out vec4 fragColor;
void main() {
    fadeProp();
    vec3 enc = fract(gl_FragCoord.z * vec3(1.0, 255.0, 65025.0));
    fragColor = vec4(enc - enc.yzz * vec3(1.0 / 255.0, 1.0 / 255.0, 0.0), 1.0);
}
"""
    val COLOR = FADE + Shaders.GLSL_THREE_PBR_COMMON + """
in vec3 v_worldPos;
in vec3 v_normal;
in vec4 v_material;
in float v_height;
in vec3 v_edges;
out vec4 fragColor;
void main() {
    fadeProp();
    vec3 N = normalize(v_normal);
    vec3 color = v_material.rgb;
    bool stone = v_height >= 0.0;
    if (stone) {
        color *= mix(vec3(0.68, 0.65, 0.62), vec3(1.12, 1.10, 1.05), smoothstep(0.0, 1.0, v_height));
        color = mix(color, vec3(0.92, 0.84, 0.68), smoothstep(0.45, 0.92, N.y) * 0.28);
        float d = min(v_edges.x, min(v_edges.y, v_edges.z));
        float highlight = 1.0 - smoothstep(0.008, 0.055, d);
        color = mix(color, color * 1.24 + vec3(0.05, 0.04, 0.02), highlight * 0.52);
    }
    vec3 lit = evalThreeStandardLighting(v_worldPos, N, color, v_material.w, stone ? 0.02 : 0.0, vec3(0.0), 1.0);
    fragColor = vec4(linearToSRGB(ACESFilmicToneMapping(applyFogExp2(lit, v_worldPos))), 1.0);
}
"""
}
