package jam.colossusawake.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.GL30
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.colossusawake.colossus.Colossus
import jam.colossusawake.colossus.Material

/** Soft light-space silhouette. Only the bone matrices change as the giant walks. */
class ColossusShadow(private val giant: Colossus) : Disposable {
    private val mask = FrameBuffer(Pixmap.Format.RGBA8888, 192, 192, false).apply {
        colorBufferTexture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
        colorBufferTexture.setWrap(Texture.TextureWrap.ClampToEdge, Texture.TextureWrap.ClampToEdge)
    }
    private val program = shader(VERTEX, FRAGMENT)
    private val discs: Mesh
    private val bones = FloatArray(giant.skeleton.bones.size * 16)
    private val view = Matrix4()
    private val projection = Matrix4()
    private val focus = Vector3()
    private val eye = Vector3()
    private var opacity = 0f

    init {
        // One disc per surface 2x2x2 region. Its centroid follows thin details
        // like the fingers and horns without drawing the individual basalt facets.
        val capacity = giant.parts.sumOf { ((it.sx + 1) / 2) * ((it.sy + 1) / 2) * ((it.sz + 1) / 2) }
        val data = FloatArray(capacity * 4)
        val center = Vector3()
        val p = Vector3()
        var n = 0
        for (part in giant.parts) {
            for (z in 0 until part.sz step 2) for (y in 0 until part.sy step 2) for (x in 0 until part.sx step 2) {
                center.setZero()
                var count = 0
                var surface = false
                for (dz in 0..1) for (dy in 0..1) for (dx in 0..1) {
                    if (part[x + dx, y + dy, z + dz] == Material.EMPTY) continue
                    center.add(part.center(x + dx, y + dy, z + dz, p))
                    count++
                    if (!surface) surface = part.isSurface(x + dx, y + dy, z + dz)
                }
                if (!surface) continue
                center.scl(1f / count)
                data[n++] = center.x
                data[n++] = center.y
                data[n++] = center.z
                data[n++] = part.bone.toFloat()
            }
        }
        // A single static vertex buffer avoids thousands of tiny instances.
        val vertices = FloatArray(n * 4)
        val indices = ShortArray(n / 4 * 6)
        val corners = intArrayOf(0, 1, 2, 2, 3, 0)
        check(n <= 65535)
        for (i in 0 until n step 4) {
            for (j in 0..3) data.copyInto(vertices, i * 4 + j * 4, i, i + 4)
            for (j in corners.indices) indices[i / 4 * 6 + j] = (i + corners[j]).toShort()
        }
        discs = Mesh(true, n, indices.size, VertexAttribute(Usage.Position, 4, "a_center"))
        discs.setVertices(vertices)
        discs.setIndices(indices)
    }

    fun render(sun: Vector3, strength: Float) {
        opacity = strength
        if (strength <= 0f) return
        focus.set(giant.position).add(0f, 32f, 0f)
        eye.set(focus).mulAdd(sun, 128f)
        projection.setToOrtho(-56f, 56f, -56f, 56f, 0f, 256f)
        projection.mul(view.setToLookAt(eye, focus, Vector3.Y))
        for ((i, bone) in giant.skeleton.bones.withIndex()) bone.world.values.copyInto(bones, i * 16)

        mask.begin()
        val gl = Gdx.gl
        gl.glClearColor(0f, 0f, 0f, 0f)
        gl.glClear(GL20.GL_COLOR_BUFFER_BIT)
        gl.glDisable(GL20.GL_DEPTH_TEST)
        gl.glDisable(GL20.GL_CULL_FACE)
        gl.glEnable(GL20.GL_BLEND)
        // Keep the strongest coverage and closest blocker independently. Overlap
        // must not darken the seams between neighbouring discs.
        gl.glBlendEquation(GL30.GL_MAX)
        program.bind()
        program.setUniformMatrix("u_light", projection)
        program.setUniformMatrix4fv("u_bones[0]", bones, 0, bones.size)
        program.setUniformf("u_baseY", giant.position.y)
        program.setUniformf("u_cell", giant.cell)
        discs.render(program, GL20.GL_TRIANGLES)
        gl.glBlendEquation(GL20.GL_FUNC_ADD)
        gl.glDisable(GL20.GL_BLEND)
        gl.glEnable(GL20.GL_CULL_FACE)
        gl.glEnable(GL20.GL_DEPTH_TEST)
        mask.end()
    }

    fun bind(s: ShaderProgram, unit: Int) {
        s.setUniformf("u_giantOpacity", opacity)
        if (opacity <= 0f) return
        mask.colorBufferTexture.bind(unit)
        s.setUniformi("u_giantMask", unit)
        s.setUniformMatrix("u_giantLight", projection)
    }

    override fun dispose() {
        mask.dispose()
        discs.dispose()
        program.dispose()
    }

    private companion object {
        const val VERTEX = """
in vec4 a_center;
uniform mat4 u_bones[${ColossusRenderer.MAX_BONES}];
uniform mat4 u_light;
uniform float u_baseY;
uniform float u_cell;
out vec2 v_offset;
flat out float v_feather;
void main() {
    vec4 world = u_bones[int(a_center.w)] * vec4(a_center.xyz, 1.0);
    v_feather = 0.68 + 0.028 * max(world.y - u_baseY, 0.0);
    const vec2 corners[4] = vec2[4](vec2(-1,-1), vec2(1,-1), vec2(1,1), vec2(-1,1));
    v_offset = corners[gl_VertexID % 4] * (1.65 * u_cell + v_feather);
    gl_Position = u_light * world;
    gl_Position.xy += v_offset / 56.0;
}
"""
        const val FRAGMENT = """
in vec2 v_offset;
flat in float v_feather;
uniform float u_cell;
out vec4 fragColor;
void main() {
    float d = length(v_offset) - 1.65 * u_cell;
    float coverage = 1.0 - smoothstep(-0.15, v_feather, d);
    fragColor = vec4(coverage, coverage > 0.001 ? 1.0 - gl_FragCoord.z : 0.0, 0.0, 1.0);
}
"""
    }
}
