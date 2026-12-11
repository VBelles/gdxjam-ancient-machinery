package jam.ancient.kit

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.OrthographicCamera
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.PixmapIO
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.BufferUtils
import com.badlogic.gdx.utils.ScreenUtils
import jam.ancient.render.shader
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * Combined Three.js-faithful scene uniting the Rogue Construct character (with Verlet cape,
 * hood tail physics, 2-bone detached-arm IK, sand dust, and sword trail) with the 22-piece
 * low-poly architectural & mechanism kit.
 */
class KitSceneApp(
    private val snapPath: String? = null,
) : ApplicationAdapter() {

    private lateinit var camera: PerspectiveCamera
    private lateinit var renderCtx: KitRenderContext
    private lateinit var kit: ArchitecturalKit
    private lateinit var rogue: RogueCharacter
    private lateinit var sceneRoot: KitNode
    private val world = KitCollisionWorld()
    private lateinit var controller: KitPlayerController
    private lateinit var enemy: PracticeEnemy
    private var lockToggled = false
    private var lockHeld = false
    private var showColliders = false
    private var hitStop = 0f
    private var shake = 0f
    private val enemyHitDir = Vector3()
    private val tmpV = Vector3()
    private lateinit var groundMesh: Mesh
    private val identityMatrix = Matrix4()

    // Minimal HUD
    private lateinit var uiCam: OrthographicCamera
    private lateinit var shapeShader: ShaderProgram
    private lateinit var batchShader: ShaderProgram
    private lateinit var shapes: ShapeRenderer
    private lateinit var batch: SpriteBatch
    private lateinit var font: BitmapFont
    private val glyphLayout = GlyphLayout()

    // Camera orbit around player
    private val camTarget = Vector3(0f, 1.25f, 2.5f)
    private var yaw = 0.35f
    private var pitch = 0.28f
    private var dist = 6.2f

    private var mechActive = true
    private var showWireframe = false
    private var time = 0f
    private var frames = 0
    private var snapped = false

    private val sunOffset = Vector3(-7.8f, 9.2f, 8.6f)
    private val tmpCamDir = Vector3()
    private val tmpShadowCenter = Vector3()

    override fun create() {
        camera = PerspectiveCamera(40f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat()).apply {
            near = 0.1f
            far = 140f
        }
        renderCtx = KitRenderContext()
        kit = ArchitecturalKit()
        rogue = RogueCharacter()
        groundMesh = PolyhedronBuilder.createCircleGroundMesh(70f, 48, 18f)

        sceneRoot = buildCombinedScene()

        val rig = kit.buildSentinelRig()
        sceneRoot.add(rig.root)
        enemy = PracticeEnemy(rig, Vector3(0f, 0f, 2.6f))

        controller = KitPlayerController(rogue, world)
        controller.place(0f, 0f, 6.5f, PI.toFloat())
        // Prime draw lists so the first physics frame already has collision boxes.
        kit.prepareDrawLists(sceneRoot, renderCtx)
        world.rebuild(kit.stoneNodes)

        uiCam = OrthographicCamera()
        shapeShader = shader(UI_SHAPE_VERT, UI_SHAPE_FRAG)
        batchShader = shader(UI_BATCH_VERT, UI_BATCH_FRAG)
        shapes = ShapeRenderer(512, shapeShader)
        batch = SpriteBatch(256, batchShader)
        font = BitmapFont().apply { data.setScale(0.92f) }

        Gdx.input.inputProcessor = object : InputAdapter() {
            private var downX = 0
            private var downY = 0
            private var lastX = 0
            private var lastY = 0
            private var orbiting = false

            override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                if (button == Input.Buttons.RIGHT) {
                    lockHeld = true
                    return true
                }
                downX = screenX; downY = screenY
                lastX = screenX; lastY = screenY
                orbiting = true
                return true
            }

            override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
                if (orbiting) {
                    val dx = screenX - lastX
                    val dy = screenY - lastY
                    yaw -= dx * 0.0065f
                    pitch = MathUtils.clamp(pitch + dy * 0.0055f, 0.04f, (PI * 0.48).toFloat())
                    lastX = screenX; lastY = screenY
                    return true
                }
                return false
            }

            override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                if (button == Input.Buttons.RIGHT) {
                    lockHeld = false
                    return true
                }
                if (orbiting) {
                    orbiting = false
                    val d = hypot((screenX - downX).toDouble(), (screenY - downY).toDouble())
                    if (d <= 6.0 && button == Input.Buttons.LEFT) {
                        controller.tryAttack()
                    }
                    return true
                }
                return false
            }

            override fun scrolled(amountX: Float, amountY: Float): Boolean {
                dist = MathUtils.clamp(dist * (1f + amountY * 0.1f), 2.2f, 24f)
                return true
            }

            override fun keyDown(keycode: Int): Boolean {
                when (keycode) {
                    Input.Keys.SPACE -> controller.requestJump()
                    Input.Keys.F -> controller.tryAttack()
                    Input.Keys.Q, Input.Keys.TAB -> lockToggled = !lockToggled
                    Input.Keys.C -> showColliders = !showColliders
                    Input.Keys.M -> mechActive = !mechActive
                    Input.Keys.E -> showWireframe = !showWireframe
                    Input.Keys.R -> kit.rotateLaserRelays()
                    Input.Keys.NUM_1 -> kit.applyGearLeverAll(0)
                    Input.Keys.NUM_2 -> kit.applyGearLeverAll(1)
                    Input.Keys.NUM_3 -> kit.applyGearLeverAll(2)
                    else -> return false
                }
                return true
            }
        }
    }

    private fun buildCombinedScene(): KitNode {
        val root = KitNode()

        fun place(key: String, x: Float, y: Float, z: Float, rotY: Float = 0f, scale: Float = 1f) {
            val node = kit.buildStructure(key) ?: return
            node.position.set(x, y, z)
            node.rotY = rotY
            node.scale.set(scale, scale, scale)
            root.add(node)
        }

        // North Sanctuary Courtyard: Sword Altar + Arch + Flanking Pillars
        place("sword_altar", 0f, 0f, -5.2f, rotY = 0f)
        place("arch", 0f, 0f, -9.8f, rotY = 0f)
        place("capital", -3.4f, 0f, -7.2f, rotY = 0.25f)
        place("capital", 3.4f, 0f, -7.2f, rotY = -0.25f)
        place("floor_stairs", 0f, 0f, -0.8f, rotY = PI.toFloat())

        // West Puzzle Wing: Sun Magnifier -> Splitter -> Seal Obelisk + Conduit + Plate/Crate
        place("sun_magnifier", -7.8f, 0f, -2.5f, rotY = (PI * 0.45).toFloat())
        place("splitter", -4.4f, 0f, 1.5f, rotY = 0f)
        place("seal_obelisk", -8.0f, 0f, 5.2f, rotY = (PI * 0.25).toFloat())
        place("conduit", -5.5f, 0f, 4.8f, rotY = 0.4f)
        place("plate", -4.0f, 0f, 7.2f, rotY = 0f)
        place("crate", -6.2f, 0f, 7.6f, rotY = 0.35f)

        // East Mechanism Wing: Gears + Shutter Gate + Launch Pad + Lift Platform
        place("gears", 8.2f, 0f, -3.5f, rotY = -(PI * 0.35).toFloat())
        place("shutter_gate", 7.8f, 0f, 3.2f, rotY = -(PI * 0.45).toFloat())
        place("launch_pad", 4.6f, 0f, 4.2f, rotY = 0f)
        place("platform", 4.8f, 0f, -1.2f, rotY = -0.2f)
        place("laser", 7.2f, 0f, 7.4f, rotY = -(PI * 0.65).toFloat())

        // South Convergence & Horizon
        place("core_cradle", 0f, 0f, 10.5f, rotY = PI.toFloat())
        place("solar_harpoon", 0f, 0f, -15.0f, rotY = 0f)

        // Perimeter Ruin Corners, Walls & Desert Props
        place("wall_corner", -11.5f, 0f, -10.5f, rotY = 0f)
        place("wall_corner", 11.5f, 0f, -10.5f, rotY = -(PI * 0.5).toFloat())
        place("wall", -11.8f, 0f, 1.0f, rotY = (PI * 0.5).toFloat())
        place("wall", 11.8f, 0f, -0.5f, rotY = (PI * 0.5).toFloat())
        place("small", -5.2f, 0f, -10.2f, rotY = 0.4f)
        place("small", 5.2f, 0f, -10.2f, rotY = -0.3f)

        place("desert_props", -11.0f, 0f, 8.2f, rotY = 0.6f)
        place("desert_props", 10.8f, 0f, 8.8f, rotY = -1.1f)
        place("desert_props", -9.5f, 0f, -6.8f, rotY = 2.1f)
        place("desert_props", 11.2f, 0f, -6.5f, rotY = -2.4f)

        root.add(rogue.root)
        root.add(rogue.worldEffectsRoot)
        return root
    }

    override fun render() {
        val rawDt = Gdx.graphics.deltaTime.coerceIn(0.001f, 0.05f)
        var dt = rawDt
        if (hitStop > 0f) {
            hitStop -= rawDt
            dt = rawDt * 0.08f
        }
        time += dt
        frames++

        // Camera forward on XZ for WASD (free mode)
        tmpCamDir.set(camera.direction.x, 0f, camera.direction.z)
        if (tmpCamDir.len2() < 1e-5f) tmpCamDir.set(0f, 0f, -1f)
        tmpCamDir.nor()

        val keyW = Gdx.input.isKeyPressed(Input.Keys.W) || Gdx.input.isKeyPressed(Input.Keys.UP)
        val keyS = Gdx.input.isKeyPressed(Input.Keys.S) || Gdx.input.isKeyPressed(Input.Keys.DOWN)
        val keyA = Gdx.input.isKeyPressed(Input.Keys.A) || Gdx.input.isKeyPressed(Input.Keys.LEFT)
        val keyD = Gdx.input.isKeyPressed(Input.Keys.D) || Gdx.input.isKeyPressed(Input.Keys.RIGHT)

        kit.updateAnimations(dt, time, mechActive)

        val enemyHit = enemy.update(
            dt, time, world, controller.body.pos, KitUnits.PLAYER_RADIUS,
            controller.isVulnerable, enemyHitDir,
        )
        controller.update(
            dt, time, tmpCamDir, keyW, keyA, keyS, keyD,
            lockToggled || lockHeld, enemy, enemyHit, enemyHitDir,
        )
        if (controller.justHitEnemy) { hitStop = 0.07f; shake = 0.10f }
        if (controller.justGotHurt) shake = 0.22f
        if (!enemy.alive) lockToggled = false

        updateCamera(dt)
        shake = max(0f, shake - rawDt * 0.8f)
        if (shake > 0f) {
            camera.position.add(
                MathUtils.random(-1f, 1f) * shake * 0.6f,
                MathUtils.random(-1f, 1f) * shake * 0.6f,
                MathUtils.random(-1f, 1f) * shake * 0.6f,
            )
            camera.update()
        }

        // Keep shadow map centered around the player
        tmpShadowCenter.set(rogue.root.position.x, 0f, rogue.root.position.z)
        renderCtx.updateShadowCenter(tmpShadowCenter, sunOffset, halfExtent = 16.0f)

        kit.prepareDrawLists(sceneRoot, renderCtx)
        world.rebuild(kit.stoneNodes)

        // 1. Shadow pass
        renderCtx.beginShadowPass()
        kit.renderShadowPass(renderCtx)
        renderCtx.endShadowPass()

        // 2. Main color pass
        Gdx.gl.glViewport(0, 0, Gdx.graphics.width, Gdx.graphics.height)
        val bg = renderCtx.clearColorSRGB()
        ScreenUtils.clear(bg.r, bg.g, bg.b, 1f, true)

        renderGround()
        kit.renderColorPass(renderCtx, camera.combined, camera.position, showWireframe)
        if (showColliders) renderColliders()
        renderHud()

        if (snapPath != null && !snapped && frames >= 6) {
            snapped = true
            captureScreenshot(snapPath)
        }
    }

    private fun updateCamera(dt: Float) {
        val tgt = controller.target
        val p = controller.body.pos
        if (tgt != null) {
            // Behind the player, looking over the shoulder at the target.
            val targetYaw = atan2(p.x - tgt.pos.x, p.z - tgt.pos.z)
            var diff = targetYaw - yaw
            while (diff > PI) diff -= MathUtils.PI2
            while (diff < -PI) diff += MathUtils.PI2
            val k = 1f - exp(-6f * dt)
            yaw += diff * k
            pitch = MathUtils.lerp(pitch, 0.30f, k)
            dist = MathUtils.lerp(dist, 6.4f, 1f - exp(-3f * dt))
            camTarget.set(
                MathUtils.lerp(p.x, tgt.pos.x, 0.32f),
                MathUtils.lerp(p.y, tgt.pos.y, 0.32f) + 1.35f,
                MathUtils.lerp(p.z, tgt.pos.z, 0.32f),
            )
        } else {
            val k = 1f - exp(-10f * dt)
            camTarget.x = MathUtils.lerp(camTarget.x, p.x, k)
            camTarget.y = MathUtils.lerp(camTarget.y, p.y + 1.25f, k)
            camTarget.z = MathUtils.lerp(camTarget.z, p.z, k)
        }
        val hDist = cos(pitch) * dist
        camera.position.set(
            camTarget.x + sin(yaw) * hDist,
            camTarget.y + sin(pitch) * dist,
            camTarget.z + cos(yaw) * hDist,
        )
        camera.lookAt(camTarget)
        camera.up.set(Vector3.Y)
        camera.update()
    }

    private fun renderColliders() {
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        shapes.projectionMatrix = camera.combined
        shapes.begin(ShapeRenderer.ShapeType.Line)
        shapes.color = Color(0.2f, 0.9f, 1f, 1f)
        for (b in world.boxes) {
            val c = floatArrayOf(
                b.cx + b.ax * b.hx + b.bx * b.hz, b.cz + b.az * b.hx + b.bz * b.hz,
                b.cx - b.ax * b.hx + b.bx * b.hz, b.cz - b.az * b.hx + b.bz * b.hz,
                b.cx - b.ax * b.hx - b.bx * b.hz, b.cz - b.az * b.hx - b.bz * b.hz,
                b.cx + b.ax * b.hx - b.bx * b.hz, b.cz + b.az * b.hx - b.bz * b.hz,
            )
            for (i in 0 until 4) {
                val j = (i + 1) % 4
                shapes.line(c[i * 2], b.maxY, c[i * 2 + 1], c[j * 2], b.maxY, c[j * 2 + 1])
                shapes.line(c[i * 2], b.minY, c[i * 2 + 1], c[j * 2], b.minY, c[j * 2 + 1])
                shapes.line(c[i * 2], b.minY, c[i * 2 + 1], c[i * 2], b.maxY, c[i * 2 + 1])
            }
        }
        // Player and enemy capsules
        shapes.color = Color(1f, 0.85f, 0.2f, 1f)
        val pp = controller.body.pos
        for (i in 0 until 16) {
            val a0 = i / 16f * MathUtils.PI2
            val a1 = (i + 1) / 16f * MathUtils.PI2
            val r = KitUnits.PLAYER_RADIUS
            shapes.line(
                pp.x + cos(a0) * r, pp.y + 0.02f, pp.z + sin(a0) * r,
                pp.x + cos(a1) * r, pp.y + 0.02f, pp.z + sin(a1) * r,
            )
        }
        shapes.end()
    }

    private fun renderGround() {
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        Gdx.gl.glCullFace(GL20.GL_BACK)

        val gs = renderCtx.groundShader
        gs.bind()
        renderCtx.bindCommonLighting(gs, camera.combined, camera.position)
        renderCtx.sandTexture.bind(0)
        gs.setUniformi("u_sandTex", 0)
        gs.setUniformMatrix("u_model", identityMatrix)
        groundMesh.render(gs, GL20.GL_TRIANGLES)
    }

    private fun renderHud() {
        val w = Gdx.graphics.width.toFloat()
        val h = Gdx.graphics.height.toFloat()
        uiCam.setToOrtho(false, w, h)
        uiCam.update()

        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)

        val text1 = "WASD mover | Espacio saltar (max 1 bloque = 0.5u) | F / clic atacar | Q / clic dcho: FOCO | En foco: Espacio+A/D/S = esquiva"
        val text2 = "Arrastrar: camara | M mecanismos (${if (mechActive) "ON" else "OFF"}) | R torretas | E wireframe | C colisiones | Golpes dados ${controller.hitsLanded} / recibidos ${controller.hitsTaken}"
        glyphLayout.setText(font, text1)
        val w1 = glyphLayout.width
        glyphLayout.setText(font, text2)
        val bx = 14f
        val by = 14f
        val bw = max(w1, glyphLayout.width) + 24f
        val bh = 48f

        shapes.projectionMatrix = uiCam.combined
        shapes.begin(ShapeRenderer.ShapeType.Filled)
        shapes.color = Color(0.11f, 0.098f, 0.09f, 0.78f)
        shapes.rect(bx, by, bw, bh)

        // Enemy health bar (top centre)
        val barW = 360f
        val barX = (w - barW) * 0.5f
        val barY = h - 46f
        shapes.color = Color(0.11f, 0.098f, 0.09f, 0.78f)
        shapes.rect(barX - 4f, barY - 4f, barW + 8f, 16f)
        val frac = if (enemy.alive) enemy.hp.toFloat() / enemy.maxHp else 0f
        shapes.color = Color(0.85f, 0.32f, 0.14f, 1f)
        shapes.rect(barX, barY, barW * frac, 8f)

        // Lock-on reticle above the target
        val tgt = controller.target
        if (tgt != null) {
            tmpV.set(tgt.pos.x, tgt.pos.y + 2.9f + sin(time * 5f) * 0.06f, tgt.pos.z)
            camera.project(tmpV)
            if (tmpV.z in 0f..1f) {
                shapes.color = Color(1f, 0.85f, 0.25f, 1f)
                shapes.triangle(tmpV.x - 13f, tmpV.y + 16f, tmpV.x + 13f, tmpV.y + 16f, tmpV.x, tmpV.y)
            }
        }
        shapes.end()

        batch.projectionMatrix = uiCam.combined
        batch.begin()
        font.color = Color(0.95f, 0.90f, 0.80f, 1f)
        font.draw(batch, text1, bx + 12f, by + 38f)
        font.draw(batch, text2, bx + 12f, by + 19f)
        val enemyLabel = if (enemy.alive) "Centinela de practica  ${enemy.hp}/${enemy.maxHp}" else "Centinela destruido (reaparece...)"
        glyphLayout.setText(font, enemyLabel)
        font.draw(batch, enemyLabel, (w - glyphLayout.width) * 0.5f, barY + 30f)
        batch.end()
    }

    private fun captureScreenshot(path: String) {
        val w = Gdx.graphics.width
        val h = Gdx.graphics.height
        val pixels = ScreenUtils.getFrameBufferPixels(0, 0, w, h, true)
        val pixmap = Pixmap(w, h, Pixmap.Format.RGBA8888)
        BufferUtils.copy(pixels, 0, pixmap.pixels, pixels.size)
        PixmapIO.writePNG(Gdx.files.absolute(path), pixmap)
        pixmap.dispose()
    }

    override fun resize(width: Int, height: Int) {
        camera.viewportWidth = width.toFloat()
        camera.viewportHeight = height.toFloat()
        camera.update()
    }

    override fun dispose() {
        renderCtx.dispose()
        kit.dispose()
        rogue.dispose()
        groundMesh.dispose()
        shapes.dispose()
        batch.dispose()
        font.dispose()
        shapeShader.dispose()
        batchShader.dispose()
    }

    companion object {
        internal const val UI_SHAPE_VERT = """
in vec4 a_position;
in vec4 a_color;
uniform mat4 u_projModelView;
out vec4 v_color;
void main() {
    v_color = a_color;
    gl_Position = u_projModelView * a_position;
}
"""
        internal const val UI_SHAPE_FRAG = """
in vec4 v_color;
out vec4 fragColor;
void main() {
    fragColor = v_color;
}
"""
        internal const val UI_BATCH_VERT = """
in vec4 a_position;
in vec4 a_color;
in vec2 a_texCoord0;
uniform mat4 u_projTrans;
out vec4 v_color;
out vec2 v_texCoords;
void main() {
    v_color = a_color;
    v_texCoords = a_texCoord0;
    gl_Position = u_projTrans * a_position;
}
"""
        internal const val UI_BATCH_FRAG = """
in vec4 v_color;
in vec2 v_texCoords;
uniform sampler2D u_texture;
out vec4 fragColor;
void main() {
    fragColor = v_color * texture(u_texture, v_texCoords);
}
"""
    }
}
