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
import jam.ancient.combat.DebrisSystem
import jam.ancient.combat.Sentinel
import jam.ancient.combat.SentinelManager
import jam.ancient.player.Player
import jam.ancient.player.PlayerInput
import jam.ancient.player.PlayerState
import jam.ancient.render.Atmosphere
import jam.ancient.render.AtmosphereParticlesRenderer
import jam.ancient.render.ColossusRenderer
import jam.ancient.render.CombatRenderer
import jam.ancient.render.FloatingPlatformRenderer
import jam.ancient.render.GroundDetailRenderer
import jam.ancient.render.GroundRenderer
import jam.ancient.render.PlayerRenderer
import jam.ancient.render.PostProcessor
import jam.ancient.render.RuinsRenderer
import jam.ancient.render.SkyRenderer
import jam.ancient.world.FloatingPlatforms
import jam.ancient.world.Terrain
import jam.ancient.world.WorldProps
import kotlin.math.atan2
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
    private lateinit var floatingRenderer: FloatingPlatformRenderer
    private lateinit var combatRenderer: CombatRenderer
    private lateinit var playerRenderer: PlayerRenderer
    private lateinit var atmosphereParticles: AtmosphereParticlesRenderer
    private lateinit var postProcessor: PostProcessor
    private lateinit var camera: PerspectiveCamera

    private val worldProps = WorldProps()
    private val floatingPlatforms = FloatingPlatforms()
    private val debris = DebrisSystem()
    private val sentinels = SentinelManager(debris)
    private val player = Player()
    private val playerInput = PlayerInput()
    private var lockedTarget: Sentinel? = null
    private var lockToggled = false
    private var rightButtonHeld = false
    private var pendingClickAttack = false
    private var pressX = 0
    private var pressY = 0
    private var totalDrag = 0f

    private var seed = 1L
    private var time = 0f
    private var logTimer = 0f
    private var overviewCamera = false

    private var orbitYaw = 0f
    private var orbitPitch = 0.06f
    private var playerDistance = 14.5f
    private var overviewDistance = 108f
    private val smoothTarget = Vector3()
    private val desiredTarget = Vector3()
    private var cameraShake = 0f
    private val stepBurstPos = Vector3()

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
    private var scriptAttack = false
    private var scriptAttackConsumed = false

    override fun create() {
        if (Gdx.gl30 == null) {
            Gdx.app.error("ancient", "GL30 / WebGL2 is required for instanced rendering")
            return
        }

        skyRenderer = SkyRenderer()
        groundRenderer = GroundRenderer()
        groundDetail = GroundDetailRenderer()
        ruinsRenderer = RuinsRenderer(worldProps)
        floatingRenderer = FloatingPlatformRenderer()
        combatRenderer = CombatRenderer()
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
                if (button == Input.Buttons.RIGHT) {
                    rightButtonHeld = true
                    acquireLockTarget()
                    return true
                }
                dragging = true
                pressX = screenX
                pressY = screenY
                lastX = screenX
                lastY = screenY
                totalDrag = 0f
                return true
            }

            override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                if (button == Input.Buttons.RIGHT) {
                    rightButtonHeld = false
                    if (!lockToggled) lockedTarget = null
                    return true
                }
                if (dragging && totalDrag < 10f) {
                    pendingClickAttack = true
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
                totalDrag += kotlin.math.abs(dx) + kotlin.math.abs(dy)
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
                    Input.Keys.TAB -> {
                        if (lockToggled && lockedTarget != null) {
                            lockToggled = false
                            lockedTarget = null
                        } else {
                            lockToggled = true
                            acquireLockTarget()
                        }
                    }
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
        debris.clear()
        sentinels.reset()
        lockedTarget = null
        lockToggled = false
        player.resetInFrontOf(colossus)
        floatingPlatforms.update(time, colossus.position, colossus.heading)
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

        // Update world systems before player so floating platforms & colossus bones have zero lag.
        colossus.update(dt)
        if (colossus.justStepped) {
            stepBurstPos.set(colossus.stepOrigin).add(0f, 0.55f, 0f)
            debris.burst(stepBurstPos, count = 16, baseSpeed = 9.0f, emberRatio = 0.06f, scaleMul = 0.85f)
            val dist = camera.position.dst(colossus.stepOrigin)
            val prox = (1f - dist / 115f).coerceIn(0f, 1f)
            cameraShake = max(cameraShake, 0.36f * prox * prox)
        }
        floatingPlatforms.update(time, colossus.position, colossus.heading, colossus.stepAge, colossus.stepStrength)
        if (lockedTarget != null && (!lockedTarget!!.alive || lockedTarget!!.pos.dst(player.position) > 34f)) {
            lockedTarget = if (rightButtonHeld || lockToggled) sentinels.findLockTarget(player.position, camera.direction) else null
            if (lockedTarget == null) lockToggled = false
        }
        player.update(dt, colossus, worldProps, floatingPlatforms, sentinels, lockedTarget, camera, playerInput) { hitPt, _ ->
            debris.burst(hitPt, count = 10, baseSpeed = 9.5f, emberRatio = 0.72f, scaleMul = 0.48f)
            cameraShake = max(cameraShake, 0.28f)
        }
        sentinels.update(dt, time, player.position, Player.RADIUS, floatingPlatforms) { knockDir ->
            player.applyKnockback(knockDir)
            debris.burst(player.position, count = 6, baseSpeed = 7f, emberRatio = 0.6f, scaleMul = 0.6f)
        }
        debris.update(dt)
        playerRenderer.update(dt, player, time)
        updateCamera(dt)
        updateWindowTitle()

        logTimer += dt
        if (logTimer > 3f) {
            logTimer = 0f
            Gdx.app.log(
                "ancient",
                "fps=${Gdx.graphics.framesPerSecond}, state=${player.state}, bone=${player.attachedBone}, kills=${sentinels.kills}, debris=${debris.activeCount}",
            )
        }

        postProcessor.beginScene()
        ScreenUtils.clear(Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b, 1f, true)
        groundRenderer.render(camera, colossus.position, time)
        groundDetail.render(camera, colossus.position, time)
        ruinsRenderer.render(camera, colossus.position, time)
        floatingRenderer.render(camera, floatingPlatforms, colossus, time)
        colossusRenderer.render(camera, time)
        combatRenderer.render(camera, sentinels, debris, lockedTarget, time)
        playerRenderer.render(camera, player, time)
        // Draw sky AFTER opaque geometry so hardware Early-Z skips cloud FBM behind terrain/ruins/colossus.
        skyRenderer.render(camera, time)
        atmosphereParticles.render(camera, time)
        // Render eye glare after mist so the dark-red eyes burn menacingly through the fog.
        colossusRenderer.renderEyeGlow(camera, time)
        postProcessor.endAndComposite(camera, time)
        onAfterRender?.invoke()
    }

    private fun acquireLockTarget() {
        lockedTarget = sentinels.findLockTarget(player.position, camera.direction)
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
            playerInput.attackJustPressed = scriptAttack && !scriptAttackConsumed
            scriptAttackConsumed = true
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
        playerInput.attackJustPressed = pendingClickAttack ||
            Gdx.input.isKeyJustPressed(Input.Keys.F) ||
            Gdx.input.isKeyJustPressed(Input.Keys.J)
        pendingClickAttack = false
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
                val px = colossus.position.x + sinH * 19f + cosH * 13f
                val pz = colossus.position.z + cosH * 19f - sinH * 13f
                setPlayerPos(px, null, pz)
                orbitYaw = colossus.heading + 0.65f
                orbitPitch = 0.14f
                playerDistance = 13f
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
                overviewDistance = 98f
            }
            "back" -> {
                overviewCamera = true
                orbitYaw = colossus.heading + MathUtils.PI + 0.35f
                orbitPitch = 0.22f
                overviewDistance = 88f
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
            "platforms" -> {
                val p = floatingPlatforms.active.firstOrNull { it.tier == 2 }
                if (p != null) {
                    overviewCamera = false
                    setPlayerPos(p.x, p.y + p.thickness * 0.5f + Player.HALF_HEIGHT, p.z)
                    orbitYaw = kotlin.math.atan2(p.x - colossus.position.x, p.z - colossus.position.z) + 0.42f
                    orbitPitch = 0.16f
                    playerDistance = 20f
                }
            }
            "sentinel" -> {
                val s = sentinels.sentinels.firstOrNull { it.alive }
                if (s != null) {
                    overviewCamera = false
                    setPlayerPos(s.pos.x, null, s.pos.z + 2.4f)
                    lockedTarget = s
                    lockToggled = true
                    orbitYaw = 0.25f
                    orbitPitch = 0.16f
                    playerDistance = 8.5f
                }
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

    fun setColossusControl(
        walking: Boolean? = null,
        newSeed: Long? = null,
        triggerStep: Boolean? = null,
        triggerHit: Boolean? = null,
    ) {
        if (newSeed != null && newSeed != seed) {
            seed = newSeed
            spawnColossus(seed)
            snapCameraToTarget()
        }
        if (walking != null) colossus.walking = walking
        if (triggerStep == true) {
            colossus.triggerStepPulse(0, strength = 1.0f)
        }
        if (triggerHit == true) {
            val hitPt = Vector3()
            val hitN = Vector3(MathUtils.sin(colossus.heading), 0.15f, MathUtils.cos(colossus.heading)).nor()
            colossus.pelvisWorld.getTranslation(hitPt)
            hitPt.y -= 10f
            hitPt.mulAdd(hitN, 5.5f)
            colossus.triggerHitRipple(hitPt, hitN, intensity = 1.15f)
            debris.burst(hitPt, count = 10, baseSpeed = 9.5f, emberRatio = 0.72f, scaleMul = 0.48f)
        }
    }

    fun setScriptedInput(
        mx: Float, my: Float, jump: Boolean, sprint: Boolean, duration: Float,
        attack: Boolean = false, lock: Boolean? = null,
    ) {
        scriptMx = mx
        scriptMy = my
        scriptJump = jump
        scriptJumpConsumed = false
        scriptSprint = sprint
        scriptAttack = attack
        scriptAttackConsumed = false
        scriptTimer = duration.coerceIn(0f, 10f)
        if (lock == true) {
            lockToggled = true
            acquireLockTarget()
        } else if (lock == false) {
            lockToggled = false
            lockedTarget = null
        }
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
            append("\"stepAge\":${f(colossus.stepAge)},")
            append("\"activeHits\":${colossus.hitAge.count { it < 1.35f }},")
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
            append("\"nearWeakPoint\":${player.nearWeakPoint},")
            append("\"attacking\":${player.isAttacking}")
            append("},")
            append("\"combat\":{")
            append("\"sentinels\":${sentinels.sentinels.count { it.alive }},")
            append("\"kills\":${sentinels.kills},")
            append("\"debris\":${debris.activeCount},")
            append("\"lockedId\":${lockedTarget?.id ?: -1},")
            append("\"platforms\":${floatingPlatforms.active.size}")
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
        // Gentle Ocarina-style camera framing toward locked Z-target when not manually dragging!
        val lt = lockedTarget
        if (!overviewCamera && !dragging && lt != null && lt.alive) {
            val desiredYaw = atan2(player.position.x - lt.pos.x, player.position.z - lt.pos.z) + 0.18f
            var diff = (desiredYaw - orbitYaw) % MathUtils.PI2
            if (diff > MathUtils.PI) diff -= MathUtils.PI2
            if (diff < -MathUtils.PI) diff += MathUtils.PI2
            orbitYaw += diff * (1f - exp(-5f * dt))
        }
        computeDesiredTarget(desiredTarget)
        val alpha = 1f - exp(-14f * dt)
        smoothTarget.lerp(desiredTarget, alpha)
        cameraShake = max(0f, cameraShake * exp(-3.4f * dt) - 0.002f * dt)
        applyCameraTransform()
    }

    private fun applyCameraTransform() {
        val dist = if (overviewCamera) overviewDistance else playerDistance
        val horiz = dist * cos(orbitPitch)
        // Slow, deep low-frequency ground tremor (no fast comical jitter).
        val shakeX = if (cameraShake > 0.002f) sin(time * 10.5f) * cameraShake * 0.38f else 0f
        val shakeY = if (cameraShake > 0.002f) (cos(time * 12.5f) - 0.35f) * cameraShake * 0.45f else 0f
        val shakeZ = if (cameraShake > 0.002f) sin(time * 9.2f + 1.1f) * cameraShake * 0.38f else 0f
        val camX = smoothTarget.x + horiz * sin(orbitYaw) + shakeX
        val camZ = smoothTarget.z + horiz * cos(orbitYaw) + shakeZ
        val minY = Terrain.height(camX, camZ) + 1.15f
        val camY = max(minY, smoothTarget.y + dist * sin(orbitPitch) + shakeY)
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
        val lockLabel = if (lockedTarget != null) " | LOCKED" else ""
        val key = "$stateLabel|$walkLabel|$seed|${sentinels.kills}|$lockLabel"
        if (key != lastTitleState) {
            lastTitleState = key
            Gdx.graphics.setTitle("Ancient Machinery | $stateLabel$lockLabel | Sentinels: ${sentinels.kills} | Colossus: $walkLabel")
        }
    }

    override fun dispose() {
        if (::colossusRenderer.isInitialized) colossusRenderer.dispose()
        if (::skyRenderer.isInitialized) skyRenderer.dispose()
        if (::groundRenderer.isInitialized) groundRenderer.dispose()
        if (::groundDetail.isInitialized) groundDetail.dispose()
        if (::ruinsRenderer.isInitialized) ruinsRenderer.dispose()
        if (::floatingRenderer.isInitialized) floatingRenderer.dispose()
        if (::combatRenderer.isInitialized) combatRenderer.dispose()
        if (::playerRenderer.isInitialized) playerRenderer.dispose()
        if (::atmosphereParticles.isInitialized) atmosphereParticles.dispose()
        if (::postProcessor.isInitialized) postProcessor.dispose()
    }
}
