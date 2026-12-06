package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.ancient.colossus.Material
import jam.ancient.player.Player
import jam.ancient.player.PlayerState
import kotlin.math.sin

/**
 * Draws the tiny articulated adventurer using the shared unit cube mesh so they stay
 * crisp and readable against the giant colossus in every state (running, standing, climbing).
 */
class PlayerRenderer : Disposable {
    private val mesh = cubeMesh()
    private val shader = shader(VERTEX, FRAGMENT)

    private val bodyTransform = Matrix4()
    private val partTransform = Matrix4()
    private val basisRight = Vector3()
    private val basisUp = Vector3()
    private val basisFwd = Vector3()

    fun render(camera: Camera, player: Player) {
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        shader.bind()
        shader.setUniformMatrix("u_projView", camera.combined)
        shader.setUniformf("u_camPos", camera.position)
        shader.setUniformf("u_lightDir", Atmosphere.lightDir)
        shader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)

        buildBodyMatrix(player)

        val swing = sin(player.animPhase) * 0.55f * player.moveRatio
        val climbing = player.state == PlayerState.CLIMBING
        val airborne = player.state == PlayerState.FREE && !player.onGround

        // Colors: crimson cloak + dark tunic + ivory head, plus glowing grip hands when climbing.
        val cloakR = 0.78f
        val cloakG = 0.20f
        val cloakB = 0.16f
        val gripBoost = if (climbing && player.surfaceMaterial == Material.BRONZE) 1.35f else 1.0f

        // Torso / cloak
        drawPart(0f, 0.08f, 0f, 0.44f, 0.62f, 0.28f, 0f, cloakR, cloakG, cloakB)
        // Scarf / shoulder mantle
        drawPart(0f, 0.36f, -0.02f, 0.50f, 0.16f, 0.34f, 0f, 0.90f, 0.84f, 0.72f)
        // Head
        drawPart(0f, 0.58f, 0f, 0.32f, 0.32f, 0.32f, 0f, 0.88f, 0.80f, 0.68f)

        // Arms
        val leftArmPitch = when {
            climbing -> -2.2f + sin(player.animPhase) * 0.45f * player.moveRatio
            airborne -> -2.4f
            else -> -swing
        }
        val rightArmPitch = when {
            climbing -> -2.2f - sin(player.animPhase) * 0.45f * player.moveRatio
            airborne -> -2.4f
            else -> swing
        }
        val armR = if (climbing) 0.95f * gripBoost else 0.25f
        val armG = if (climbing) 0.70f * gripBoost else 0.22f
        val armB = if (climbing) 0.28f * gripBoost else 0.20f
        drawLimb(-0.30f, 0.32f, 0f, 0.14f, 0.52f, 0.14f, leftArmPitch, armR, armG, armB)
        drawLimb(0.30f, 0.32f, 0f, 0.14f, 0.52f, 0.14f, rightArmPitch, armR, armG, armB)

        // Legs
        val leftLegPitch = when {
            climbing -> -0.35f - sin(player.animPhase) * 0.4f * player.moveRatio
            airborne -> -0.4f
            else -> swing
        }
        val rightLegPitch = when {
            climbing -> -0.35f + sin(player.animPhase) * 0.4f * player.moveRatio
            airborne -> 0.25f
            else -> -swing
        }
        drawLimb(-0.13f, -0.22f, 0f, 0.16f, 0.58f, 0.16f, leftLegPitch, 0.22f, 0.20f, 0.19f)
        drawLimb(0.13f, -0.22f, 0f, 0.16f, 0.58f, 0.16f, rightLegPitch, 0.22f, 0.20f, 0.19f)

        // Subtle ground shadow disc/box when above ground so jumps are easy to judge.
        if (player.position.y > Player.HALF_HEIGHT + 0.05f && player.state == PlayerState.FREE) {
            val shadowScale = (1.0f - (player.position.y - Player.HALF_HEIGHT) * 0.04f).coerceIn(0.35f, 1.0f)
            partTransform.setToTranslation(player.position.x, 0.02f, player.position.z)
                .scale(0.85f * shadowScale, 0.02f, 0.85f * shadowScale)
            shader.setUniformMatrix("u_model", partTransform)
            shader.setUniformf("u_color", 0.12f, 0.10f, 0.08f)
            mesh.render(shader, GL20.GL_TRIANGLES)
        }
    }

    private fun buildBodyMatrix(player: Player) {
        if (player.state == PlayerState.CLIMBING) {
            // Facing into the surface (-renderNormal), head along climbUp.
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

    private fun drawPart(
        ox: Float, oy: Float, oz: Float,
        sx: Float, sy: Float, sz: Float,
        pitchRad: Float,
        r: Float, g: Float, b: Float,
    ) {
        partTransform.set(bodyTransform).translate(ox, oy, oz).rotateRad(Vector3.X, pitchRad).scale(sx, sy, sz)
        shader.setUniformMatrix("u_model", partTransform)
        shader.setUniformf("u_color", r, g, b)
        mesh.render(shader, GL20.GL_TRIANGLES)
    }

    private fun drawLimb(
        pivotX: Float, pivotY: Float, pivotZ: Float,
        sx: Float, sy: Float, sz: Float,
        pitchRad: Float,
        r: Float, g: Float, b: Float,
    ) {
        partTransform.set(bodyTransform)
            .translate(pivotX, pivotY, pivotZ)
            .rotateRad(Vector3.X, pitchRad)
            .translate(0f, -sy * 0.5f, 0f)
            .scale(sx, sy, sz)
        shader.setUniformMatrix("u_model", partTransform)
        shader.setUniformf("u_color", r, g, b)
        mesh.render(shader, GL20.GL_TRIANGLES)
    }

    override fun dispose() {
        mesh.dispose()
        shader.dispose()
    }

    private companion object {
        const val VERTEX = """
in vec3 a_position;
in vec3 a_normal;
uniform mat4 u_projView;
uniform mat4 u_model;
out vec3 v_normal;
out vec3 v_world;
void main() {
    vec4 world = u_model * vec4(a_position, 1.0);
    v_normal = mat3(u_model) * a_normal;
    v_world = world.xyz;
    gl_Position = u_projView * world;
}
"""

        const val FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform vec3 u_color;
out vec4 fragColor;
void main() {
    vec3 n = normalize(v_normal);
    float diffuse = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    vec3 color = u_color * (diffuse * vec3(1.05, 0.95, 0.8) + sky * vec3(0.35, 0.38, 0.45));
    float fog = 1.0 - exp(-length(v_world - u_camPos) * 0.004);
    fragColor = vec4(mix(color, u_fog, fog), 1.0);
}
"""
    }
}
