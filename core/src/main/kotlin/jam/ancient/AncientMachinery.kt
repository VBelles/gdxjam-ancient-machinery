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
import jam.ancient.render.AtmosphereParticlesRenderer
import jam.ancient.render.ColossusRenderer
import jam.ancient.render.GroundDetailRenderer
import jam.ancient.render.GroundRenderer
import jam.ancient.render.PlayerRenderer
import jam.ancient.render.PostProcessor
import jam.ancient.render.RuinsRenderer
import jam.ancient.render.SkyRenderer
import jam.ancient.world.Terrain
import jam.ancient.world.WorldProps
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

class AncientMachinery : ApplicationAdapter() {
    private lateinit var colossus: Colossus
    private lateinit var colossusRenderer: ColossusRenderer
    private lateinit var skyRenderer: SkyRenderer
    private lateinit var groundRenderer: GroundRenderer
    private lateinit var groundDetail: GroundDetailRenderer
    private lateinit var ruinsRenderer: RuinsRenderer
    private lateinit var playerRenderer: PlayerRenderer
    private lateinit var atmosphereParticles: AtmosphereParticlesRenderer
    private lateinit var postProcessor: PostProcessor
    private lateinit var camera: PerspectiveCamera

    private val worldProps = WorldProps()
    private val player = Player()
    private val playerInput = PlayerInput()

    private var seed = 1L
    private var time = 0f
    private var logTimer = 0f
    private var overviewCamera = false

    private var orbitYaw = 0f
    private var orbitPitch = 0.06f
    private var playerDistance = 13.5f
    private var overviewDistance = 88f
    private val smoothTarget = Vector3()
    private val desiredTarget = Vector3()

    private var dragging = false
    private var lastX = 0
    private var lastY = 0
    private var lastTitleState = ""

    // Optional scripted input & post-render hook used by the desktop debug inspector (TeaVM-safe).
    var onAfterRender: (() -> Unit)? = null
    private var scriptTimer = 0f
    private var scriptMx = 0f
    private var scriptMy = 0f
    private var scriptJump = false
    private var scriptJumpConsumed = false
    private var scriptSprint = false

    override fun create() {
        if (Gdx.gl30 == null) {
            Gdx.app.error("ancient", "GL30 / WebGL2 is required for instanced rendering")
            return
        }

        skyRenderer = SkyRenderer()
        groundRenderer = GroundRenderer()
        groundDetail = GroundDetailRenderer()
        ruinsRenderer = RuinsRenderer(worldProps)
        playerRenderer = PlayerRenderer()
        atmosphereParticles = AtmosphereParticlesRenderer()
        postProcessor = PostProcessor()

        camera = PerspectiveCamera(58f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat()).apply {
            near = 0.45f
            far = 255f
        }
        spawnColossus(seed)
        snapCameraToTarget()

        Gdx.input.inputProcessor = object : InputAdapter() {
            override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                dragging = true
                lastX = screenX
                lastY = screenY
                return true
            }

            override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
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
                    playerDistance = MathUtils.clamp(playerDistance * (1f + amountY * 0.1f), 4.5f, 65f)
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
                        playerRenderer.resetCloak(player)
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
        playerRenderer.resetCloak(player)
        orbitYaw = player.facingYaw + MathUtils.PI
        orbitPitch = 0.08f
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
            ScreenUtils.clear(0.15f, 0.02f, 0.02f, 1f)
            return
        }

        val dt = Gdx.graphics.deltaTime.coerceAtMost(0.05f)
        time += dt

        handleCameraKeys(dt)
        readPlayerInput(dt)

        // Update colossus skeleton first so player and cloak follow moving bones with zero lag.
        colossus.update(dt)
        player.update(dt, colossus, worldProps, camera, playerInput)
        playerRenderer.update(dt, player, time)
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

        postProcessor.beginScene()
        ScreenUtils.clear(Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b, 1f, true)
        groundRenderer.render(camera, colossus.position, time)
        groundDetail.render(camera, colossus.position, time)
        ruinsRenderer.render(camera, colossus.position, time)
        colossusRenderer.render(camera, time)
        playerRenderer.render(camera, player, time)
        // Draw sky AFTER opaque geometry so hardware Early-Z skips cloud FBM behind terrain/ruins/colossus.
        skyRenderer.render(camera, time)
        atmosphereParticles.render(camera, time)
        // Render eye glare after mist so the dark-red eyes burn menacingly through the fog.
        colossusRenderer.renderEyeGlow(camera, time)
        postProcessor.endAndComposite(camera, time)
        onAfterRender?.invoke()
    }

    private fun readPlayerInput(dt: Float) {
        if (scriptTimer > 0f) {
            scriptTimer = max(0f, scriptTimer - dt)
            playerInput.moveX = scriptMx
            playerInput.moveY = scriptMy
            playerInput.jumpJustPressed = scriptJump && !scriptJumpConsumed
            scriptJumpConsumed = true
            playerInput.jumpHeld = scriptJump
            playerInput.sprintHeld = scriptSprint
            return
        }
        var mx = 0f
        var my = 0f
        if (Gdx.input.isKeyPressed(Input.Keys.A)) mx -= 1f
        if (Gdx.input.isKeyPressed(Input.Keys.D)) mx += 1f
        if (Gdx.input.isKeyPressed(Input.Keys.W)) my += 1f
        if (Gdx.input.isKeyPressed(Input.Keys.S)) my -= 1f
        playerInput.moveX = mx
        playerInput.moveY = my
        playerInput.jumpJustPressed = Gdx.input.isKeyJustPressed(Input.Keys.SPACE)
        playerInput.jumpHeld = Gdx.input.isKeyPressed(Input.Keys.SPACE)
        playerInput.sprintHeld =
            Gdx.input.isKeyPressed(Input.Keys.SHIFT_LEFT) ||
            Gdx.input.isKeyPressed(Input.Keys.SHIFT_RIGHT)
    }

    fun setCameraControl(yaw: Float? = null, pitch: Float? = null, dist: Float? = null, overview: Boolean? = null) {
        if (overview != null) overviewCamera = overview
        if (yaw != null) orbitYaw = yaw
        if (pitch != null) orbitPitch = MathUtils.clamp(pitch, -0.35f, 1.35f)
        if (dist != null) {
            if (overviewCamera) overviewDistance = MathUtils.clamp(dist, 14f, 140f)
            else playerDistance = MathUtils.clamp(dist, 2.5f, 70f)
        }
        snapCameraToTarget()
    }

    fun applyPreset(name: String) {
        val sinH = MathUtils.sin(colossus.heading)
        val cosH = MathUtils.cos(colossus.heading)
        when (name) {
            "front" -> {
                overviewCamera = false
                player.resetInFrontOf(colossus)
                playerRenderer.resetCloak(player)
                orbitYaw = player.facingYaw + MathUtils.PI
                orbitPitch = 0.06f
                playerDistance = 13.5f
            }
            "close_leg" -> {
                overviewCamera = false
                val px = colossus.position.x + sinH * 14f + cosH * 10f
                val pz = colossus.position.z + cosH * 14f - sinH * 10f
                setPlayerPos(px, null, pz)
                orbitYaw = colossus.heading + 0.65f
                orbitPitch = 0.14f
                playerDistance = 11f
            }
            "rogue" -> {
                overviewCamera = false
                orbitYaw = player.facingYaw + 0.35f
                orbitPitch = 0.08f
                playerDistance = 3.2f
            }
            "overview" -> {
                overviewCamera = true
                orbitYaw = colossus.heading + 0.55f
                orbitPitch = 0.18f
                overviewDistance = 78f
            }
            "back" -> {
                overviewCamera = true
                orbitYaw = colossus.heading + MathUtils.PI + 0.35f
                orbitPitch = 0.22f
                overviewDistance = 68f
            }
            "head" -> {
                val wp = Vector3()
                colossus.weakPointWorldPos(wp)
                overviewCamera = false
                setPlayerPos(wp.x, wp.y + 1.5f, wp.z)
                orbitYaw = colossus.heading + 0.6f
                orbitPitch = 0.25f
                playerDistance = 12f
            }
        }
        snapCameraToTarget()
    }

    fun setPlayerPos(x: Float, y: Float?, z: Float) {
        val py = y ?: (Terrain.height(x, z) + Player.HALF_HEIGHT)
        player.position.set(x, py, z)
        player.velocity.setZero()
        playerRenderer.resetCloak(player)
        snapCameraToTarget()
    }

    fun resetPlayer() {
        player.resetInFrontOf(colossus)
        playerRenderer.resetCloak(player)
        snapCameraToTarget()
    }

    fun setColossusControl(walking: Boolean? = null, newSeed: Long? = null) {
        if (newSeed != null && newSeed != seed) {
            seed = newSeed
            spawnColossus(seed)
            snapCameraToTarget()
        }
        if (walking != null) colossus.walking = walking
    }

    fun setScriptedInput(mx: Float, my: Float, jump: Boolean, sprint: Boolean, duration: Float) {
        scriptMx = mx
        scriptMy = my
        scriptJump = jump
        scriptJumpConsumed = false
        scriptSprint = sprint
        scriptTimer = duration.coerceIn(0f, 10f)
    }

    fun stateJson(): String {
        val wp = Vector3()
        colossus.weakPointWorldPos(wp)
        fun f(v: Float) = ((v * 100f).toInt() / 100f).toString()
        val mat = when (player.surfaceMaterial) {
            Material.BRONZE -> "BRONZE"
            Material.STONE -> "STONE"
            Material.CORE -> "CORE"
            Material.EYE -> "EYE"
            else -> "NONE"
        }
        return buildString {
            append("{")
            append("\"fps\":${Gdx.graphics.framesPerSecond},")
            append("\"time\":${f(time)},")
            append("\"seed\":$seed,")
            append("\"colossus\":{")
            append("\"pos\":[${f(colossus.position.x)},${f(colossus.position.y)},${f(colossus.position.z)}],")
            append("\"heading\":${f(colossus.heading)},")
            append("\"walking\":${colossus.walking},")
            append("\"instances\":${colossusRenderer.instances},")
            append("\"weakPoint\":[${f(wp.x)},${f(wp.y)},${f(wp.z)}]")
            append("},")
            append("\"player\":{")
            append("\"pos\":[${f(player.position.x)},${f(player.position.y)},${f(player.position.z)}],")
            append("\"vel\":[${f(player.velocity.x)},${f(player.velocity.y)},${f(player.velocity.z)}],")
            append("\"state\":\"${player.state}\",")
            append("\"onGround\":${player.onGround},")
            append("\"airTime\":${f(player.airTime)},")
            append("\"sprinting\":${player.sprinting},")
            append("\"attachedBone\":${player.attachedBone},")
            append("\"surface\":\"$mat\",")
            append("\"nearWeakPoint\":${player.nearWeakPoint}")
            append("},")
            append("\"camera\":{")
            append("\"pos\":[${f(camera.position.x)},${f(camera.position.y)},${f(camera.position.z)}],")
            append("\"yaw\":${f(orbitYaw)},")
            append("\"pitch\":${f(orbitPitch)},")
            append("\"dist\":${f(if (overviewCamera) overviewDistance else playerDistance)},")
            append("\"overview\":$overviewCamera")
            append("}}")
        }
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
            else playerDistance = MathUtils.clamp(playerDistance * (1f + 0.9f * dt), 4.5f, 65f)
        }
        if (Gdx.input.isKeyPressed(Input.Keys.E) || Gdx.input.isKeyPressed(Input.Keys.EQUALS)) {
            if (overviewCamera) overviewDistance = MathUtils.clamp(overviewDistance * (1f - 0.9f * dt), 14f, 140f)
            else playerDistance = MathUtils.clamp(playerDistance * (1f - 0.9f * dt), 4.5f, 65f)
        }
    }

    private fun computeDesiredTarget(out: Vector3): Vector3 {
        if (overviewCamera) {
            colossus.pelvisWorld.getTranslation(out)
            out.y += 3.0f
        } else {
            out.set(player.position)
            out.y += 1.0f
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
        val camZ = smoothTarget.z + horiz * cos(orbitYaw)
        val minY = Terrain.height(camX, camZ) + 1.15f
        val camY = max(minY, smoothTarget.y + dist * sin(orbitPitch))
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
            Material.EYE -> "EYE"
            else -> ""
        }
        val stateLabel = when {
            player.nearWeakPoint -> "HEAD WEAK POINT!"
            player.state == PlayerState.STANDING -> "ON COLOSSUS ($mat)"
            player.onGround || player.airTime < 0.12f -> if (player.sprinting) "SPRINT" else "GROUND"
            else -> "AIR"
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
        if (::skyRenderer.isInitialized) skyRenderer.dispose()
        if (::groundRenderer.isInitialized) groundRenderer.dispose()
        if (::groundDetail.isInitialized) groundDetail.dispose()
        if (::ruinsRenderer.isInitialized) ruinsRenderer.dispose()
        if (::playerRenderer.isInitialized) playerRenderer.dispose()
        if (::atmosphereParticles.isInitialized) atmosphereParticles.dispose()
        if (::postProcessor.isInitialized) postProcessor.dispose()
    }
}
