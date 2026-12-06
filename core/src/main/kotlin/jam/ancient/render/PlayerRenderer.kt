package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.ancient.colossus.Material
import jam.ancient.player.CloakPhysics
import jam.ancient.player.Player
import jam.ancient.player.PlayerState
import jam.ancient.world.Terrain
import kotlin.math.cos
import kotlin.math.sin

/**
 * Smooth sculpted adventurer (capsules + spheres, no cubes) paired with a real-time
 * Verlet cloth cloak that billows in the storm wind and reacts to running, jumping, and climbing.
 */
class PlayerRenderer : Disposable {
    private val sphere = sphereMesh(10, 14)
    private val capsule = capsuleMesh(12, 5)
    private val bodyShader = shader(BODY_VERTEX, BODY_FRAGMENT)

    private val cloak = CloakPhysics()
    private val cloakMesh = buildCloakMesh()
    private val cloakVerts = FloatArray(CloakPhysics.COUNT * 8)
    private val cloakShader = shader(CLOAK_VERTEX, CLOAK_FRAGMENT)

    private val bodyTransform = Matrix4()
    private val partTransform = Matrix4()
    private val basisRight = Vector3()
    private val basisUp = Vector3()
    private val basisFwd = Vector3()

    fun resetCloak(player: Player) {
        buildBodyMatrix(player)
        cloak.reset(bodyTransform)
    }

    fun update(dt: Float, player: Player, time: Float) {
        buildBodyMatrix(player)
        cloak.update(dt, bodyTransform, time)
    }

    fun render(camera: Camera, player: Player, time: Float) {
        buildBodyMatrix(player)

        // 1. Sculpted character body
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        bodyShader.bind()
        bodyShader.setUniformMatrix("u_projView", camera.combined)
        bodyShader.setUniformf("u_camPos", camera.position)
        bodyShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        bodyShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        bodyShader.setUniformf("u_time", time)

        val swing = sin(player.animPhase) * 0.62f * player.moveRatio
        val climbing = player.state == PlayerState.CLIMBING
        val airborne = player.state == PlayerState.FREE && !player.onGround
        val gripBoost = if (climbing && player.surfaceMaterial == Material.BRONZE) 1.35f else 1.0f

        // Sleek dark tunic torso & waist
        drawMesh(capsule, 0f, 0.08f, 0f, 0.17f, 0.34f, 0.13f, 0f, 0.13f, 0.12f, 0.13f)
        // Shoulder cowl / collar under the cloak
        drawMesh(sphere, 0f, 0.35f, -0.02f, 0.25f, 0.11f, 0.19f, 0f, 0.26f, 0.08f, 0.07f)
        // Head + subtle hood silhouette
        drawMesh(sphere, 0f, 0.57f, 0.01f, 0.155f, 0.175f, 0.165f, 0f, 0.34f, 0.30f, 0.27f)
        drawMesh(sphere, 0f, 0.60f, -0.04f, 0.17f, 0.17f, 0.18f, 0f, 0.24f, 0.07f, 0.065f)

        // Arms (glowing amber-gold grip highlights when clinging)
        val leftArmPitch = when {
            climbing -> -2.25f + sin(player.animPhase) * 0.45f * player.moveRatio
            airborne -> -2.35f
            else -> -swing
        }
        val rightArmPitch = when {
            climbing -> -2.25f - sin(player.animPhase) * 0.45f * player.moveRatio
            airborne -> -2.35f
            else -> swing
        }
        val armR = if (climbing) 0.72f * gripBoost else 0.16f
        val armG = if (climbing) 0.44f * gripBoost else 0.15f
        val armB = if (climbing) 0.18f * gripBoost else 0.15f
        drawLimb(-0.22f, 0.32f, 0f, 0.068f, 0.27f, leftArmPitch, armR, armG, armB)
        drawLimb(0.22f, 0.32f, 0f, 0.068f, 0.27f, rightArmPitch, armR, armG, armB)

        // Legs
        val leftLegPitch = when {
            climbing -> -0.35f - sin(player.animPhase) * 0.4f * player.moveRatio
            airborne -> -0.38f
            else -> swing
        }
        val rightLegPitch = when {
            climbing -> -0.35f + sin(player.animPhase) * 0.4f * player.moveRatio
            airborne -> 0.22f
            else -> -swing
        }
        drawLimb(-0.105f, -0.20f, 0f, 0.078f, 0.31f, leftLegPitch, 0.10f, 0.10f, 0.11f)
        drawLimb(0.105f, -0.20f, 0f, 0.078f, 0.31f, rightLegPitch, 0.10f, 0.10f, 0.11f)

        // Subtle dark ground shadow directly below player when airborne.
        val groundY = Terrain.height(player.position.x, player.position.z)
        if (player.state == PlayerState.FREE && player.position.y > groundY + Player.HALF_HEIGHT + 0.08f) {
            val h = player.position.y - (groundY + Player.HALF_HEIGHT)
            val s = (1f - h * 0.04f).coerceIn(0.3f, 1f)
            partTransform.setToTranslation(player.position.x, groundY + 0.05f, player.position.z)
                .scale(0.45f * s, 0.02f, 0.45f * s)
            bodyShader.setUniformMatrix("u_model", partTransform)
            bodyShader.setUniformf("u_color", 0.03f, 0.03f, 0.035f)
            sphere.render(bodyShader, GL20.GL_TRIANGLES)
        }

        // 2. Dynamic Verlet physics cloak (double-sided woven cloth with tattered hem)
        uploadCloakVertices()
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        cloakShader.bind()
        cloakShader.setUniformMatrix("u_projView", camera.combined)
        cloakShader.setUniformf("u_camPos", camera.position)
        cloakShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        cloakShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        cloakShader.setUniformf("u_time", time)
        cloakMesh.render(cloakShader, GL20.GL_TRIANGLES)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    private fun uploadCloakVertices() {
        var o = 0
        for (r in 0 until CloakPhysics.ROWS) {
            val v = r.toFloat() / (CloakPhysics.ROWS - 1)
            for (c in 0 until CloakPhysics.COLS) {
                val idx = r * CloakPhysics.COLS + c
                val u = c.toFloat() / (CloakPhysics.COLS - 1)
                val p = cloak.pos[idx]
                val n = cloak.normals[idx]
                cloakVerts[o++] = p.x
                cloakVerts[o++] = p.y
                cloakVerts[o++] = p.z
                cloakVerts[o++] = n.x
                cloakVerts[o++] = n.y
                cloakVerts[o++] = n.z
                cloakVerts[o++] = u
                cloakVerts[o++] = v
            }
        }
        cloakMesh.setVertices(cloakVerts)
    }

    private fun buildBodyMatrix(player: Player) {
        if (player.state == PlayerState.CLIMBING) {
            basisFwd.set(player.renderNormal).scl(-1f).nor()
            basisUp.set(player.climbUp).nor()
            basisRight.set(basisUp).crs(basisFwd)
            if (basisRight.len2() < 1e-5f) basisRight.set(1f, 0f, 0f) else basisRight.nor()
            basisUp.set(basisFwd).crs(basisRight).nor()

            val m = bodyTransform.`val`
            m[Matrix4.M00] = basisRight.x; m[Matrix4.M10] = basisRight.y; m[Matrix4.M20] = basisRight.z; m[Matrix4.M30] = 0f
            m[Matrix4.M01] = basisUp.x; m[Matrix4.M11] = basisUp.y; m[Matrix4.M21] = basisUp.z; m[Matrix4.M31] = 0f
            m[Matrix4.M02] = basisFwd.x; m[Matrix4.M12] = basisFwd.y; m[Matrix4.M22] = basisFwd.z; m[Matrix4.M32] = 0f
            m[Matrix4.M03] = player.position.x; m[Matrix4.M13] = player.position.y; m[Matrix4.M23] = player.position.z; m[Matrix4.M33] = 1f
        } else {
            bodyTransform.setToTranslation(player.position).rotateRad(Vector3.Y, player.facingYaw)
        }
    }

    private fun drawMesh(
        mesh: Mesh,
        ox: Float, oy: Float, oz: Float,
        sx: Float, sy: Float, sz: Float,
        pitchRad: Float,
        r: Float, g: Float, b: Float,
    ) {
        partTransform.set(bodyTransform).translate(ox, oy, oz).rotateRad(Vector3.X, pitchRad).scale(sx, sy, sz)
        bodyShader.setUniformMatrix("u_model", partTransform)
        bodyShader.setUniformf("u_color", r, g, b)
        mesh.render(bodyShader, GL20.GL_TRIANGLES)
    }

    private fun drawLimb(
        pivotX: Float, pivotY: Float, pivotZ: Float,
        radius: Float, halfLen: Float,
        pitchRad: Float,
        r: Float, g: Float, b: Float,
    ) {
        partTransform.set(bodyTransform)
            .translate(pivotX, pivotY, pivotZ)
            .rotateRad(Vector3.X, pitchRad)
            .translate(0f, -halfLen, 0f)
            .scale(radius, halfLen, radius)
        bodyShader.setUniformMatrix("u_model", partTransform)
        bodyShader.setUniformf("u_color", r, g, b)
        capsule.render(bodyShader, GL20.GL_TRIANGLES)
    }

    override fun dispose() {
        sphere.dispose()
        capsule.dispose()
        bodyShader.dispose()
        cloakMesh.dispose()
        cloakShader.dispose()
    }

    private companion object {
        fun buildCloakMesh(): Mesh {
            val cols = CloakPhysics.COLS
            val rows = CloakPhysics.ROWS
            val idx = ShortArray((cols - 1) * (rows - 1) * 6)
            var i = 0
            for (r in 0 until rows - 1) {
                for (c in 0 until cols - 1) {
                    val a = (r * cols + c).toShort()
                    val b = (a + 1).toShort()
                    val d = ((r + 1) * cols + c).toShort()
                    val e = (d + 1).toShort()
                    idx[i++] = a; idx[i++] = d; idx[i++] = b
                    idx[i++] = b; idx[i++] = d; idx[i++] = e
                }
            }
            return Mesh(
                false, CloakPhysics.COUNT, idx.size,
                VertexAttribute.Position(),
                VertexAttribute.Normal(),
                VertexAttribute(Usage.TextureCoordinates, 2, "a_uv"),
            ).apply {
                setIndices(idx)
            }
        }

        /** Smooth unit sphere centered at origin (radius 1). */
        fun sphereMesh(rings: Int, slices: Int): Mesh {
            val vCount = (rings + 1) * (slices + 1)
            val verts = FloatArray(vCount * 6)
            var v = 0
            for (r in 0..rings) {
                val phi = MathUtils.PI * r / rings
                val sinPhi = sin(phi)
                val cosPhi = cos(phi)
                for (s in 0..slices) {
                    val theta = MathUtils.PI2 * s / slices
                    val x = sinPhi * cos(theta)
                    val y = cosPhi
                    val z = sinPhi * sin(theta)
                    verts[v++] = x; verts[v++] = y; verts[v++] = z
                    verts[v++] = x; verts[v++] = y; verts[v++] = z
                }
            }
            val idx = ShortArray(rings * slices * 6)
            var i = 0
            val stride = slices + 1
            for (r in 0 until rings) {
                for (s in 0 until slices) {
                    val a = (r * stride + s).toShort()
                    val b = (a + 1).toShort()
                    val c = ((r + 1) * stride + s).toShort()
                    val d = (c + 1).toShort()
                    idx[i++] = a; idx[i++] = b; idx[i++] = c
                    idx[i++] = b; idx[i++] = d; idx[i++] = c
                }
            }
            return Mesh(true, vCount, idx.size, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        /** Smooth unit capsule spanning Y in [-1, 1] with radius 1 (scaled cleanly per limb). */
        fun capsuleMesh(slices: Int, capRings: Int): Mesh {
            val totalRings = capRings * 2 + 1
            val vCount = (totalRings + 1) * (slices + 1)
            val verts = FloatArray(vCount * 6)
            var v = 0
            for (r in 0..totalRings) {
                val (y, rad, ny) = when {
                    r <= capRings -> {
                        val phi = (MathUtils.PI * 0.5f) * r / capRings
                        Triple(0.55f + 0.45f * cos(phi), sin(phi), cos(phi))
                    }
                    else -> {
                        val rr = r - capRings - 1
                        val phi = (MathUtils.PI * 0.5f) * (1f + rr.toFloat() / capRings)
                        Triple(-0.55f + 0.45f * cos(phi), sin(phi), cos(phi))
                    }
                }
                for (s in 0..slices) {
                    val theta = MathUtils.PI2 * s / slices
                    val cx = cos(theta)
                    val cz = sin(theta)
                    verts[v++] = rad * cx
                    verts[v++] = y
                    verts[v++] = rad * cz
                    val nLen = kotlin.math.sqrt(rad * rad + ny * ny).coerceAtLeast(1e-4f)
                    verts[v++] = (rad * cx) / nLen
                    verts[v++] = ny / nLen
                    verts[v++] = (rad * cz) / nLen
                }
            }
            val idx = ShortArray(totalRings * slices * 6)
            var i = 0
            val stride = slices + 1
            for (r in 0 until totalRings) {
                for (s in 0 until slices) {
                    val a = (r * stride + s).toShort()
                    val b = (a + 1).toShort()
                    val c = ((r + 1) * stride + s).toShort()
                    val d = (c + 1).toShort()
                    idx[i++] = a; idx[i++] = b; idx[i++] = c
                    idx[i++] = b; idx[i++] = d; idx[i++] = c
                }
            }
            return Mesh(true, vCount, idx.size, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        val BODY_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
uniform mat4 u_projView;
uniform mat4 u_model;
out vec3 v_normal;
out vec3 v_world;
void main() {
    vec4 world = u_model * vec4(a_position, 1.0);
    v_normal = normalize(mat3(u_model) * a_normal);
    v_world = world.xyz;
    gl_Position = u_projView * world;
}
"""

        val BODY_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform vec3 u_color;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    vec3 n = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 2.5);
    vec3 color = u_color * (diff * vec3(1.12, 0.96, 0.78) + sky * vec3(0.42, 0.48, 0.56));
    color += vec3(0.28, 0.28, 0.30) * rim;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 0.9);
    fragColor = vec4(color, 1.0);
}
"""

        val CLOAK_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec2 a_uv;
uniform mat4 u_projView;
out vec3 v_normal;
out vec3 v_world;
out vec2 v_uv;
void main() {
    v_world = a_position;
    v_normal = a_normal;
    v_uv = a_uv;
    gl_Position = u_projView * vec4(a_position, 1.0);
}
"""

        val CLOAK_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in vec2 v_uv;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    // Tattered wind-worn hem cutout along the bottom edge of the cloak.
    float tear = 0.89 + 0.08 * sin(v_uv.x * 23.0 + 0.7) * cos(v_uv.x * 11.0 - 0.4) + 0.04 * sin(v_uv.x * 47.0);
    if (v_uv.y > tear) discard;

    vec3 n = normalize(gl_FrontFacing ? v_normal : -v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);

    // Deep weathered burgundy-crimson cloth with warm gold-ochre ancient trim band near hem.
    vec3 upperCloth = vec3(0.50, 0.125, 0.11);
    vec3 hemDust = vec3(0.20, 0.16, 0.14);
    vec3 base = mix(upperCloth, hemDust, smoothstep(0.55, 0.95, v_uv.y));

    float trimBand = smoothstep(0.028, 0.0, abs(v_uv.y - 0.77)) * (0.55 + 0.45 * sin(v_uv.x * 48.0));
    base = mix(base, vec3(0.68, 0.56, 0.38), trimBand * 0.75);

    // Subtle fabric weave grain.
    float weave = 0.92 + 0.08 * sin(v_uv.x * 90.0) * sin(v_uv.y * 120.0);
    base *= weave;

    // Wrap diffuse + cloth sheen rim lighting.
    float diff = max(dot(n, u_lightDir) * 0.7 + 0.3, 0.0);
    float sky = 0.5 + 0.5 * n.y;
    float sheen = pow(1.0 - max(dot(n, viewDir), 0.0), 2.2);

    vec3 color = base * (diff * vec3(1.12, 0.96, 0.78) + sky * vec3(0.40, 0.46, 0.54));
    color += vec3(0.32, 0.22, 0.18) * sheen;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 0.9);
    fragColor = vec4(color, 1.0);
}
"""
    }
}
