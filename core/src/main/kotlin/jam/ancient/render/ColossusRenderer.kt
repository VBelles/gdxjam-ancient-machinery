package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.utils.Disposable
import jam.ancient.colossus.Colossus
import jam.ancient.colossus.Material

/**
 * Draws only the surface blocks of every voxel part as instances. Each instance stores its center in
 * bone space plus the bone index, and the vertex shader places it with that bone's matrix.
 */
class ColossusRenderer(private val colossus: Colossus) : Disposable {
    private val mesh = cubeMesh()
    private val shader = shader(VERTEX, FRAGMENT)
    private val boneMatrices = FloatArray(MAX_BONES * 16)
    private val instanceData = FloatArray(colossus.parts.sumOf { it.cells.size } * FLOATS)
    var instances = 0
        private set

    init {
        check(colossus.skeleton.bones.size <= MAX_BONES) { "too many bones: ${colossus.skeleton.bones.size}" }
        mesh.enableInstancedRendering(
            true, instanceData.size / FLOATS,
            VertexAttribute(Usage.Generic, 4, "a_inst0"),
            VertexAttribute(Usage.Generic, 4, "a_inst1"),
        )
        rebuild()
    }

    /** Call after changing any voxel part. */
    fun rebuild() {
        var o = 0
        val p = com.badlogic.gdx.math.Vector3()
        for (part in colossus.parts) {
            for (z in 0 until part.sz) for (y in 0 until part.sy) for (x in 0 until part.sx) {
                if (!part.isSurface(x, y, z)) continue
                part.center(x, y, z, p)
                instanceData[o] = p.x
                instanceData[o + 1] = p.y
                instanceData[o + 2] = p.z
                instanceData[o + 3] = part.bone.toFloat()
                instanceData[o + 4] = part[x, y, z].toFloat()
                instanceData[o + 5] = ((x * 73856093) xor (y * 19349663) xor (z * 83492791) xor (part.bone * 2654435)).and(0xffff) / 65535f
                o += FLOATS
            }
        }
        instances = o / FLOATS
        mesh.setInstanceData(instanceData, 0, o)
    }

    fun render(camera: Camera, time: Float) {
        val bones = colossus.skeleton.bones
        for ((i, bone) in bones.withIndex()) System.arraycopy(bone.world.`val`, 0, boneMatrices, i * 16, 16)

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        shader.bind()
        shader.setUniformMatrix("u_projView", camera.combined)
        shader.setUniformMatrix4fv("u_bones[0]", boneMatrices, 0, bones.size * 16)
        shader.setUniformf("u_cell", colossus.cell)
        shader.setUniformf("u_time", time)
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
        const val MAX_BONES = 32
        const val FLOATS = 8

        val VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform mat4 u_bones[$MAX_BONES];
uniform float u_cell;
out vec3 v_normal;
out vec3 v_world;
out vec3 v_local;
flat out vec2 v_mat;

void main() {
    mat4 bone = u_bones[int(a_inst0.w + 0.5)];
    float seed = a_inst1.y;
    float size = u_cell * (0.94 + 0.05 * fract(seed * 7.13));
    vec4 world = bone * vec4(a_inst0.xyz + a_position * size, 1.0);
    v_normal = mat3(bone) * a_normal;
    v_world = world.xyz;
    v_local = a_position;
    v_mat = a_inst1.xy;
    gl_Position = u_projView * world;
}
"""

        val FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in vec3 v_local;
flat in vec2 v_mat;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

float hash(float n) { return fract(sin(n * 91.345) * 43758.5453); }

void main() {
    vec3 n = normalize(v_normal);
    float material = v_mat.x;
    float seed = v_mat.y;

    vec3 stone = vec3(0.56, 0.52, 0.46) * (0.78 + 0.3 * hash(seed));
    vec3 bronze = mix(vec3(0.62, 0.40, 0.18), vec3(0.27, 0.55, 0.47), smoothstep(0.3, 0.8, hash(seed + 3.1)));
    vec3 base = material < ${Material.BRONZE - 0.5f} ? stone : bronze;

    vec3 a = abs(v_local) * 2.0;
    float second = a.x + a.y + a.z - max(a.x, max(a.y, a.z)) - min(a.x, min(a.y, a.z));
    base *= 1.0 - 0.4 * smoothstep(0.8, 1.0, second);

    float diffuse = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    vec3 color = base * (diffuse * vec3(1.05, 0.95, 0.8) + sky * vec3(0.30, 0.33, 0.40));
    if (material > ${Material.CORE - 0.5f}) {
        color = vec3(1.0, 0.55, 0.2) * (1.4 + 0.6 * sin(u_time * 2.0 + seed * 6.28));
    }

    float fog = 1.0 - exp(-length(v_world - u_camPos) * 0.004);
    fragColor = vec4(mix(color, u_fog, fog), 1.0);
}
"""
    }
}
