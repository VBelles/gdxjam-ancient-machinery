package jam.ancient

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.ScreenUtils
import jam.ancient.colossus.Colossus
import jam.ancient.colossus.Material
import jam.ancient.player.Player
import jam.ancient.player.PlayerInput
import jam.ancient.player.PlayerState
import jam.ancient.render.Atmosphere
import jam.ancient.render.ColossusRenderer
import jam.ancient.render.GroundRenderer
import jam.ancient.render.PlayerRenderer
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

class AncientMachinery : ApplicationAdapter() {
    private lateinit var colossus: Colossus
    private lateinit var colossusRenderer: ColossusRenderer
    private lateinit var groundRenderer: GroundRenderer
    private lateinit var playerRenderer: PlayerRenderer
    private lateinit var camera: PerspectiveCamera

    private val player = Player()
    private val playerInput = PlayerInput()

    private var seed = 1L
    private var time = 0f
    private var logTimer = 0f
    private var overviewCamera = false

    private var orbitYaw = 0f
    private var orbitPitch = 0.22f
    private var playerDistance = 13f
    private var overviewDistance = 46f
    private val smoothTarget = Vector3()
    private val desiredTarget = Vector3()

    private var dragging = false
    private var rightButtonHeld = false
    private var lastX = 0
    private var lastY = 0
    private var lastTitleState = ""

    override fun create() {
        if (Gdx.gl30 == null) {
            Gdx.app.error("ancient", "GL30 / WebGL2 is required for instanced rendering")
            return
        }

        groundRenderer = GroundRenderer()
        playerRenderer = PlayerRenderer()
        camera = PerspectiveCamera(58f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat()).apply {
            near = 0.25f
            far = 1500f
        }
        spawnColossus(seed)
        snapCameraToTarget()

        Gdx.input.inputProcessor = object : InputAdapter() {
            override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                if (button == Input.Buttons.RIGHT) {
                    rightButtonHeld = true
                    return true
                }
                dragging = true
                lastX = screenX
                lastY = screenY
                return true
            }

            override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                if (button == Input.Buttons.RIGHT) {
                    rightButtonHeld = false
                    return true
                }
                dragging = false
                return true
            }

            override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
                if (!dragging) return false
                val dx = screenX - lastX
                val dy = screenY - lastY
                lastX = screenX
                lastY = screenY
                orbitYaw -= dx * 0.006f
                orbitPitch = MathUtils.clamp(orbitPitch + dy * 0.006f, -0.35f, 1.35f)
                return true
            }

            override fun scrolled(amountX: Float, amountY: Float): Boolean {
                if (overviewCamera) {
                    overviewDistance = MathUtils.clamp(overviewDistance * (1f + amountY * 0.1f), 14f, 140f)
                } else {
                    playerDistance = MathUtils.clamp(playerDistance * (1f + amountY * 0.1f), 5f, 65f)
                }
                return true
            }

            override fun keyDown(keycode: Int): Boolean {
                when (keycode) {
                    Input.Keys.P -> colossus.walking = !colossus.walking
                    Input.Keys.C -> {
                        overviewCamera = !overviewCamera
                        snapCameraToTarget()
                    }
                    Input.Keys.R -> {
                        seed += 1L
                        spawnColossus(seed)
                        snapCameraToTarget()
                    }
                    Input.Keys.T -> {
                        player.resetInFrontOf(colossus)
                        snapCameraToTarget()
                    }
                    else -> return false
                }
                return true
            }
        }
    }

    private fun spawnColossus(newSeed: Long) {
        if (::colossusRenderer.isInitialized) colossusRenderer.dispose()
        colossus = Colossus(newSeed)
        colossusRenderer = ColossusRenderer(colossus)
        player.resetInFrontOf(colossus)
        orbitYaw = player.facingYaw + MathUtils.PI
        orbitPitch = 0.18f
        Gdx.app.log("ancient", "Colossus seed=$newSeed, bones=${colossus.skeleton.bones.size}, instances=${colossusRenderer.instances}")
    }

    override fun resize(width: Int, height: Int) {
        if (!::camera.isInitialized || width == 0 || height == 0) return
        camera.viewportWidth = width.toFloat()
        camera.viewportHeight = height.toFloat()
        camera.update()
    }

    override fun render() {
        if (!::colossusRenderer.isInitialized) {
            ScreenUtils.clear(0.4f, 0.05f, 0.05f, 1f)
            return
        }

        val dt = Gdx.graphics.deltaTime.coerceAtMost(0.05f)
        time += dt

        handleCameraKeys(dt)
        readPlayerInput()

        // Update colossus skeleton first so player rides bone transforms with zero 1-frame lag.
        colossus.update(dt)
        player.update(dt, colossus, camera, playerInput)
        updateCamera(dt)
        updateWindowTitle()

        logTimer += dt
        if (logTimer > 3f) {
            logTimer = 0f
            Gdx.app.log(
                "ancient",
                "fps=${Gdx.graphics.framesPerSecond}, state=${player.state}, bone=${player.attachedBone}, instances=${colossusRenderer.instances}",
            )
        }

        ScreenUtils.clear(Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b, 1f, true)
        groundRenderer.render(camera)
        colossusRenderer.render(camera, time)
        playerRenderer.render(camera, player)
    }

    private fun readPlayerInput() {
        var mx = 0f
        var my = 0f
        if (Gdx.input.isKeyPressed(Input.Keys.A)) mx -= 1f
        if (Gdx.input.isKeyPressed(Input.Keys.D)) mx += 1f
        if (Gdx.input.isKeyPressed(Input.Keys.W)) my += 1f
        if (Gdx.input.isKeyPressed(Input.Keys.S)) my -= 1f
        playerInput.moveX = mx
        playerInput.moveY = my
        playerInput.jumpJustPressed = Gdx.input.isKeyJustPressed(Input.Keys.SPACE)
        playerInput.grabHeld = rightButtonHeld ||
            Gdx.input.isKeyPressed(Input.Keys.SHIFT_LEFT) ||
            Gdx.input.isKeyPressed(Input.Keys.SHIFT_RIGHT)
    }

    private fun handleCameraKeys(dt: Float) {
        val rotSpeed = 1.6f * dt
        if (Gdx.input.isKeyPressed(Input.Keys.LEFT)) orbitYaw -= rotSpeed
        if (Gdx.input.isKeyPressed(Input.Keys.RIGHT)) orbitYaw += rotSpeed
        if (Gdx.input.isKeyPressed(Input.Keys.UP)) {
            orbitPitch = MathUtils.clamp(orbitPitch + rotSpeed * 0.7f, -0.35f, 1.35f)
        }
        if (Gdx.input.isKeyPressed(Input.Keys.DOWN)) {
            orbitPitch = MathUtils.clamp(orbitPitch - rotSpeed * 0.7f, -0.35f, 1.35f)
        }
        if (Gdx.input.isKeyPressed(Input.Keys.Q) || Gdx.input.isKeyPressed(Input.Keys.MINUS)) {
            if (overviewCamera) overviewDistance = MathUtils.clamp(overviewDistance * (1f + 0.9f * dt), 14f, 140f)
            else playerDistance = MathUtils.clamp(playerDistance * (1f + 0.9f * dt), 5f, 65f)
        }
        if (Gdx.input.isKeyPressed(Input.Keys.E) || Gdx.input.isKeyPressed(Input.Keys.EQUALS)) {
            if (overviewCamera) overviewDistance = MathUtils.clamp(overviewDistance * (1f - 0.9f * dt), 14f, 140f)
            else playerDistance = MathUtils.clamp(playerDistance * (1f - 0.9f * dt), 5f, 65f)
        }
    }

    private fun computeDesiredTarget(out: Vector3): Vector3 {
        if (overviewCamera) {
            colossus.pelvisWorld.getTranslation(out)
            out.y += 2.5f
        } else {
            out.set(player.position)
            out.y += 0.9f
        }
        return out
    }

    private fun snapCameraToTarget() {
        computeDesiredTarget(smoothTarget)
        applyCameraTransform()
    }

    private fun updateCamera(dt: Float) {
        computeDesiredTarget(desiredTarget)
        val alpha = 1f - exp(-14f * dt)
        smoothTarget.lerp(desiredTarget, alpha)
        applyCameraTransform()
    }

    private fun applyCameraTransform() {
        val dist = if (overviewCamera) overviewDistance else playerDistance
        val horiz = dist * cos(orbitPitch)
        val camX = smoothTarget.x + horiz * sin(orbitYaw)
        val camY = max(1.1f, smoothTarget.y + dist * sin(orbitPitch))
        val camZ = smoothTarget.z + horiz * cos(orbitYaw)
        camera.position.set(camX, camY, camZ)
        camera.up.set(Vector3.Y)
        camera.lookAt(smoothTarget)
        camera.update()
    }

    private fun updateWindowTitle() {
        val mat = when (player.surfaceMaterial) {
            Material.BRONZE -> "BRONZE"
            Material.STONE -> "STONE"
            Material.CORE -> "CORE"
            else -> ""
        }
        val stateLabel = when (player.state) {
            PlayerState.FREE -> if (player.onGround) "GROUND" else "AIR"
            PlayerState.STANDING -> "STANDING ($mat)"
            PlayerState.CLIMBING -> "CLIMBING ($mat)"
        }
        val walkLabel = if (colossus.walking) "WALK" else "PAUSED"
        val key = "$stateLabel|$walkLabel|$seed"
        if (key != lastTitleState) {
            lastTitleState = key
            Gdx.graphics.setTitle("Ancient Machinery | $stateLabel | Colossus: $walkLabel (seed $seed)")
        }
    }

    override fun dispose() {
        if (::colossusRenderer.isInitialized) colossusRenderer.dispose()
        if (::groundRenderer.isInitialized) groundRenderer.dispose()
        if (::playerRenderer.isInitialized) playerRenderer.dispose()
    }
}
