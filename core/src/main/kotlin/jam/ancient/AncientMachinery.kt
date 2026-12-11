package jam.ancient

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.ScreenUtils
import jam.ancient.audio.AudioDirector
import jam.ancient.colossus.Colossus
import jam.ancient.colossus.Material
import jam.ancient.combat.DebrisSystem
import jam.ancient.combat.Sentinel
import jam.ancient.combat.SentinelManager
import jam.ancient.input.TouchControls
import jam.ancient.player.Player
import jam.ancient.player.PlayerInput
import jam.ancient.player.PlayerState
import jam.ancient.render.ArenaRenderer
import jam.ancient.render.Atmosphere
import jam.ancient.render.AtmosphereParticlesRenderer
import jam.ancient.render.ColossusRenderer
import jam.ancient.render.CombatRenderer
import jam.ancient.render.FloatingPlatformRenderer
import jam.ancient.render.GroundDetailRenderer
import jam.ancient.render.GroundRenderer
import jam.ancient.render.HudRenderer
import jam.ancient.render.PlayerRenderer
import jam.ancient.render.PostProcessor
import jam.ancient.render.RuinsRenderer
import jam.ancient.render.SanctuaryRenderer
import jam.ancient.render.ShadowMapper
import jam.ancient.render.SkyRenderer
import jam.ancient.world.ArenaInteractKind
import jam.ancient.world.AwakeningCinematic
import jam.ancient.world.ColossusArena
import jam.ancient.world.FloatingPlatforms
import jam.ancient.world.InteractKind
import jam.ancient.world.IntroSanctuary
import jam.ancient.world.Terrain
import jam.ancient.world.WorldProps
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * @param touchControlsEnabled shows on-screen joysticks and buttons (mobile web).
 */
class AncientMachinery(touchControlsEnabled: Boolean = false) : ApplicationAdapter() {
    private val touch: TouchControls? = if (touchControlsEnabled) TouchControls() else null
    private lateinit var colossus: Colossus
    private lateinit var colossusRenderer: ColossusRenderer
    private lateinit var skyRenderer: SkyRenderer
    private lateinit var groundRenderer: GroundRenderer
    private lateinit var groundDetail: GroundDetailRenderer
    private lateinit var ruinsRenderer: RuinsRenderer
    private lateinit var sanctuaryRenderer: SanctuaryRenderer
    private lateinit var arenaRenderer: ArenaRenderer
    private lateinit var hudRenderer: HudRenderer
    private lateinit var floatingRenderer: FloatingPlatformRenderer
    private lateinit var combatRenderer: CombatRenderer
    private lateinit var playerRenderer: PlayerRenderer
    private lateinit var atmosphereParticles: AtmosphereParticlesRenderer
    private lateinit var shadowMapper: ShadowMapper
    private lateinit var postProcessor: PostProcessor
    private lateinit var camera: PerspectiveCamera

    private val audioDirector = AudioDirector()
    private val worldProps = WorldProps()
    private val sanctuary = IntroSanctuary()
    private val colossusArena = ColossusArena()
    private val cinematic = AwakeningCinematic(audioDirector)
    private val floatingPlatforms = FloatingPlatforms()
    private val debris = DebrisSystem()
    private val sentinels = SentinelManager(debris)
    private val player = Player()
    private val playerInput = PlayerInput()
    private var gearSparkTimer = 0f
    private var blockDragSoundTimer = 0f
    private var prevAltarUnsealed = false
    private var prevSanctuaryStanding = true
    private val gameplayCamPos = Vector3()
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

    private var orbitYaw = 0.36f
    private var orbitPitch = 0.25f
    private var playerDistance = 24.5f
    private var openingFramingActive = true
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

        val isMobile = touch != null
        skyRenderer = SkyRenderer()
        groundRenderer = GroundRenderer()
        groundDetail = GroundDetailRenderer(mobile = isMobile)
        ruinsRenderer = RuinsRenderer(worldProps)
        sanctuaryRenderer = SanctuaryRenderer()
        arenaRenderer = ArenaRenderer()
        hudRenderer = HudRenderer()
        floatingRenderer = FloatingPlatformRenderer()
        combatRenderer = CombatRenderer()
        playerRenderer = PlayerRenderer()
        atmosphereParticles = AtmosphereParticlesRenderer()
        shadowMapper = ShadowMapper(
            mapSize = if (isMobile) 768 else 1280,
            staticMapSize = if (isMobile) 768 else 1024,
        )
        postProcessor = PostProcessor(maxMobileWidth = if (isMobile) 1600 else 0)
        audioDirector.load()

        camera = PerspectiveCamera(58f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat()).apply {
            near = 0.45f
            far = 340f
        }
        touch?.updateLayout()
        spawnColossus(seed)
        snapCameraToTarget()

        Gdx.input.inputProcessor = object : InputAdapter() {
            override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                audioDirector.ensurePlaybackUnlocked()
                if (touch != null) {
                    handleTouchDown(touch, screenX, screenY, pointer)
                    return true
                }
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
                if (touch != null) {
                    touch.touchUp(pointer)
                    return true
                }
                if (button == Input.Buttons.RIGHT) {
                    rightButtonHeld = false
                    if (!lockToggled && lockedTarget != null) {
                        lockedTarget = null
                        audioDirector.onTargetLock(false)
                    }
                    return true
                }
                if (dragging && totalDrag < 10f) {
                    pendingClickAttack = true
                }
                dragging = false
                return true
            }

            override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
                if (touch != null) {
                    touch.touchDragged(screenX, screenY, pointer)
                    return true
                }
                if (!dragging) return false
                openingFramingActive = false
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
                openingFramingActive = false
                if (overviewCamera) {
                    overviewDistance = MathUtils.clamp(overviewDistance * (1f + amountY * 0.1f), 14f, 140f)
                } else {
                    playerDistance = MathUtils.clamp(playerDistance * (1f + amountY * 0.1f), 4.5f, 65f)
                }
                return true
            }

            override fun keyDown(keycode: Int): Boolean {
                audioDirector.ensurePlaybackUnlocked()
                when (keycode) {
                    Input.Keys.M -> audioDirector.toggleMusicMute()
                    Input.Keys.E -> handleInteract()
                    Input.Keys.NUM_1 -> resetToDormant()
                    Input.Keys.NUM_2 -> {
                        if (cinematic.isDormant) {
                            sanctuary.solveInstantly()
                            debris.burst(sanctuary.cagedCorePos, count = 20, baseSpeed = 9f, emberRatio = 0.85f, scaleMul = 0.65f)
                            audioDirector.onAltarUnsealed()
                        }
                    }
                    Input.Keys.NUM_3 -> {
                        cinematic.skipToAwakened(colossus, sanctuary, player, floatingPlatforms)
                        colossusArena.reset()
                        sentinels.reset()
                        clearCombatAndInputState()
                        player.resetInFrontOf(colossus)
                        playerRenderer.resetCloak(player)
                        orbitYaw = player.facingYaw + MathUtils.PI
                        orbitPitch = 0.14f
                        playerDistance = 18f
                        overviewCamera = false
                        snapCameraToTarget()
                    }
                    Input.Keys.K -> {
                        if (cinematic.isAwakened) {
                            sentinels.reset()
                            clearCombatAndInputState()
                            cinematic.triggerCollapse(colossus, sanctuary, player, floatingPlatforms, debris)
                            cameraShake = max(cameraShake, 0.90f)
                        }
                    }
                    Input.Keys.SPACE, Input.Keys.ENTER -> {
                        if (cinematic.isPlaying) {
                            skipCinematic()
                            return true
                        }
                        return false
                    }
                    Input.Keys.P -> if (cinematic.isAwakened) colossus.walking = !colossus.walking
                    Input.Keys.TAB -> {
                        if (lockToggled && lockedTarget != null) {
                            lockToggled = false
                            lockedTarget = null
                            audioDirector.onTargetLock(false)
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
                        if (cinematic.isAwakened) {
                            clearCombatAndInputState()
                            player.resetInFrontOf(colossus)
                            playerRenderer.resetCloak(player)
                            snapCameraToTarget()
                        } else {
                            resetToDormant()
                        }
                    }
                    else -> return false
                }
                return true
            }
        }
    }

    private fun clearCombatAndInputState() {
        lockedTarget = null
        lockToggled = false
        rightButtonHeld = false
        pendingClickAttack = false
        cameraShake = 0f
        touch?.releaseAll()
    }

    private fun resetToDormant() {
        cinematic.resetDormant(colossus, sanctuary, player, floatingPlatforms)
        colossusArena.reset()
        prevAltarUnsealed = false
        sentinels.reset()
        debris.clear()
        clearCombatAndInputState()
        playerRenderer.resetCloak(player)
        orbitYaw = 0.36f
        orbitPitch = 0.25f
        playerDistance = 24.5f
        openingFramingActive = true
        overviewCamera = false
        snapCameraToTarget()
    }

    private fun skipCinematic() {
        cinematic.skipActiveCinematic(colossus, sanctuary, player, floatingPlatforms)
        orbitYaw = player.facingYaw + MathUtils.PI
        orbitPitch = 0.12f
        snapCameraToTarget()
    }

    private fun handleTouchDown(touch: TouchControls, screenX: Int, screenY: Int, pointer: Int) {
        if (cinematic.isPlaying) {
            touch.releaseAll()
            skipCinematic()
            return
        }
        touch.updateLayout()
        if (cinematic.isDefeated) {
            val r = hudRenderer.restartButtonRect(touch.screenW)
            if (touch.hitsRect(screenX, screenY, r[0], r[1], r[2], r[3])) {
                touch.releaseAll()
                resetToDormant()
                return
            }
        }
        touch.touchDown(screenX, screenY, pointer)
        if (touch.look.active) openingFramingActive = false
    }

    private fun spawnColossus(newSeed: Long) {
        if (::colossusRenderer.isInitialized) colossusRenderer.dispose()
        colossus = Colossus(newSeed)
        colossusRenderer = ColossusRenderer(colossus)
        debris.clear()
        sentinels.reset()
        lockedTarget = null
        lockToggled = false
        cinematic.resetDormant(colossus, sanctuary, player, floatingPlatforms)
        colossusArena.reset()
        prevAltarUnsealed = false
        floatingPlatforms.update(time, colossus.position, colossus.heading)
        playerRenderer.resetCloak(player)
        // Sweeping wide 3/4 establishing shot framing the rogue, sanctuary courtyard, giant gears, and sunlit desert valley!
        orbitYaw = 0.36f
        orbitPitch = 0.25f
        playerDistance = 24.5f
        openingFramingActive = true
        Gdx.app.log("ancient", "Colossus seed=$newSeed, bones=${colossus.skeleton.bones.size}, instances=${colossusRenderer.instances}")
    }

    fun handleInteract(): Boolean {
        if (cinematic.isPlaying) return false
        if (cinematic.isAwakened && !colossus.isDead) {
            return handleArenaInteract()
        }
        if (!cinematic.isDormant) return false
        val target = sanctuary.triggerInteract()
        if (target == null) {
            if (sanctuary.nearLockedTarget) {
                audioDirector.onCrankLocked()
                cameraShake = max(cameraShake, 0.08f)
            }
            return false
        }
        when (target.kind) {
            InteractKind.DRAG_BLOCK -> {
                audioDirector.onBlockDrag()
            }
            InteractKind.PYLON -> {
                val py = sanctuary.pylons[target.index]
                debris.burst(py.pos, count = 8, baseSpeed = 6.5f, emberRatio = 0.7f, scaleMul = 0.45f)
                cameraShake = max(cameraShake, 0.12f)
                audioDirector.onMechanismTurn(py.id)
            }
            InteractKind.GEAR_CRANK -> {
                val cr = sanctuary.cranks[target.index]
                val g = sanctuary.gears[cr.gearIndex]
                debris.burst(g.center, count = 14, baseSpeed = 8.5f, emberRatio = 0.50f, scaleMul = 0.60f)
                cameraShake = max(cameraShake, 0.22f)
                audioDirector.onGearCrank(g.aligned)
            }
            InteractKind.SWORD_ALTAR -> {
                clearCombatAndInputState()
                cinematic.startPullCinematic(colossus, sanctuary, player)
                playerRenderer.resetCloak(player)
            }
        }
        if (sanctuary.justPoweredAnySlab) {
            audioDirector.onSlabRise()
        }
        if (sanctuary.justUnchainedAnyLock) {
            debris.burst(target.pos, count = 20, baseSpeed = 9.5f, emberRatio = 0.85f, scaleMul = 0.55f)
            cameraShake = max(cameraShake, 0.28f)
            audioDirector.onMechanismTurn("west_crank_unchained")
            audioDirector.onSlabRise()
        }
        if (sanctuary.justSolvedAnyWing) {
            debris.burst(sanctuary.cagedCorePos, count = 22, baseSpeed = 10f, emberRatio = 0.90f, scaleMul = 0.65f)
            cameraShake = max(cameraShake, 0.34f)
            audioDirector.onPuzzleSolved()
        }
        return true
    }

    private fun handleArenaInteract(): Boolean {
        val kind = colossusArena.triggerInteract(colossus)
        if (kind == null) {
            if (colossusArena.nearLockedInteract || colossusArena.nearLockedHarpoon) {
                audioDirector.onCrankLocked()
                cameraShake = max(cameraShake, 0.09f)
            }
            return false
        }
        when (kind) {
            ArenaInteractKind.ISLAND0_CUBE -> {
                audioDirector.onBlockDrag()
            }
            ArenaInteractKind.ISLAND0_PYLON -> {
                debris.burst(colossusArena.i0PylonPos, count = 10, baseSpeed = 7f, emberRatio = 0.72f, scaleMul = 0.48f)
                cameraShake = max(cameraShake, 0.14f)
                audioDirector.onMechanismTurn("island0_pylon")
            }
            ArenaInteractKind.ISLAND1_PYLON_A -> {
                debris.burst(colossusArena.i1PylonAPos, count = 10, baseSpeed = 7f, emberRatio = 0.72f, scaleMul = 0.48f)
                cameraShake = max(cameraShake, 0.14f)
                audioDirector.onMechanismTurn("island1_pylon_a")
            }
            ArenaInteractKind.ISLAND1_PYLON_B -> {
                debris.burst(colossusArena.i1PylonBPos, count = 10, baseSpeed = 7f, emberRatio = 0.75f, scaleMul = 0.48f)
                cameraShake = max(cameraShake, 0.16f)
                audioDirector.onMechanismTurn("island1_pylon_b")
            }
            ArenaInteractKind.ISLAND1_PYLON_C -> {
                debris.burst(colossusArena.i1PylonCPos, count = 10, baseSpeed = 7f, emberRatio = 0.78f, scaleMul = 0.48f)
                cameraShake = max(cameraShake, 0.16f)
                audioDirector.onMechanismTurn("island1_pylon_c")
            }
            ArenaInteractKind.ISLAND2_CRANK_WEST, ArenaInteractKind.ISLAND2_CRANK_EAST, ArenaInteractKind.ISLAND2_CRANK_OUTER -> {
                debris.burst(colossusArena.i2GearCenter, count = 14, baseSpeed = 8.5f, emberRatio = 0.52f, scaleMul = 0.60f)
                cameraShake = max(cameraShake, 0.24f)
                audioDirector.onGearCrank(colossusArena.i2GearsAligned)
            }
            ArenaInteractKind.ISLAND2_HARPOON -> {
                val chestPt = colossus.chestCoreWorldPos(Vector3())
                debris.burst(colossusArena.i2HarpoonPos, count = 26, baseSpeed = 12f, emberRatio = 0.92f, scaleMul = 0.65f)
                debris.burst(chestPt, count = 34, baseSpeed = 15f, emberRatio = 0.95f, scaleMul = 0.95f)
                cameraShake = max(cameraShake, 0.68f)
                audioDirector.onCoreLaunch()
                audioDirector.onColossusAwakened()
            }
        }
        return true
    }

    override fun resize(width: Int, height: Int) {
        if (!::camera.isInitialized || width == 0 || height == 0) return
        camera.viewportWidth = width.toFloat()
        camera.viewportHeight = height.toFloat()
        camera.update()
        touch?.updateLayout()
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
        val altAboveGround = max(0f, player.position.y - Terrain.height(player.position.x, player.position.z))
        val closestBeamDist = sanctuary.distanceToClosestBeam(player.position)
        val beamProx = (1f - closestBeamDist / 18f).coerceIn(0f, 1f)
        val swordGlow = if (cinematic.isAwakened && !colossus.isDead) player.colossusResonance else 0f
        audioDirector.update(
            dt,
            altAboveGround,
            beamProx,
            beamsActive = cinematic.isDormant && !sanctuary.bladePulled,
            swordGlow = swordGlow,
        )

        // Update world systems before player so floating platforms & colossus bones have zero lag.
        sanctuary.update(dt, time, player.position, player.facingYaw)
        for (pl in sanctuary.plates) {
            if (pl.justPressed) {
                audioDirector.onPlateClick(true)
                cameraShake = max(cameraShake, 0.14f)
            } else if (pl.justReleased) {
                audioDirector.onPlateClick(false)
            }
        }
        for (b in sanctuary.blocks) {
            if (b.justLanded) {
                audioDirector.onBlockDrop()
                debris.burst(b.pos, count = 12, baseSpeed = 7.5f, emberRatio = 0.22f, scaleMul = 0.55f)
                cameraShake = max(cameraShake, 0.22f)
            }
        }
        if ((sanctuary.grabbedBlock != null || colossusArena.grabbedBlock != null) && player.moveRatio > 0.15f) {
            blockDragSoundTimer += dt
            if (blockDragSoundTimer > 0.36f) {
                blockDragSoundTimer = 0f
                audioDirector.onBlockDrag()
            }
        } else {
            blockDragSoundTimer = 0.25f
        }
        if (sanctuary.justPoweredAnySlab && cinematic.isDormant) {
            audioDirector.onSlabRise()
        }
        if (sanctuary.justUnchainedAnyLock && cinematic.isDormant) {
            cameraShake = max(cameraShake, 0.24f)
            audioDirector.onMechanismTurn("west_crank_unchained")
        }
        if (sanctuary.justSolvedAnyWing && cinematic.isDormant) {
            debris.burst(sanctuary.cagedCorePos, count = 22, baseSpeed = 10f, emberRatio = 0.90f, scaleMul = 0.65f)
            cameraShake = max(cameraShake, 0.34f)
            audioDirector.onPuzzleSolved()
        }
        if (!prevAltarUnsealed && sanctuary.altarUnsealed && cinematic.isDormant) {
            debris.burst(sanctuary.cagedCorePos, count = 24, baseSpeed = 10.5f, emberRatio = 0.90f, scaleMul = 0.70f)
            cameraShake = max(cameraShake, 0.36f)
            audioDirector.onPuzzleSolved()
            audioDirector.onAltarUnsealed()
        }
        prevAltarUnsealed = sanctuary.altarUnsealed

        cinematic.update(dt, time, colossus, sanctuary, player, floatingPlatforms, debris) { shake ->
            cameraShake = max(cameraShake, shake)
        }
        if (sanctuary.activeSparkPoints.isNotEmpty() && !cinematic.isPlaying) {
            gearSparkTimer += dt
            if (gearSparkTimer > 0.26f) {
                gearSparkTimer = 0f
                var nearestSparkDist = Float.MAX_VALUE
                for (sp in sanctuary.activeSparkPoints) {
                    val d = player.position.dst(sp)
                    if (d < 46f) {
                        debris.burst(sp, count = 3, baseSpeed = 6.0f, emberRatio = 0.92f, scaleMul = 0.30f)
                    }
                    if (d < nearestSparkDist) nearestSparkDist = d
                }
                if (nearestSparkDist < 32f) {
                    audioDirector.onBeamSpark(nearestSparkDist)
                }
            }
        }
        colossus.update(dt)
        if (colossus.justStepped) {
            stepBurstPos.set(colossus.stepOrigin).add(0f, 0.55f, 0f)
            debris.burst(stepBurstPos, count = 16, baseSpeed = 9.0f, emberRatio = 0.06f, scaleMul = 0.85f)
            val dist = camera.position.dst(colossus.stepOrigin)
            val prox = (1f - dist / 115f).coerceIn(0f, 1f)
            cameraShake = max(cameraShake, 0.36f * prox * prox)
            audioDirector.onColossusStep(dist)
        }
        if (colossus.justKnelt) {
            stepBurstPos.set(colossus.position).add(0f, 1.4f, 0f)
            debris.burst(stepBurstPos, count = 34, baseSpeed = 14.5f, emberRatio = 0.24f, scaleMul = 1.15f)
            cameraShake = max(cameraShake, 0.72f)
            audioDirector.onColossusStep(12f)
            audioDirector.onSlabRise()
        }
        if (colossus.justBrokeFree) {
            cameraShake = max(cameraShake, 0.55f)
            audioDirector.onMechanismTurn("west_crank_unchained")
            audioDirector.onColossusAwakened()
        }

        // Update Orbiting 3-Stage Fold-Out Puzzle Islands, Stepping Platforms, Launch Pads & Final Sky-Bridge!
        colossusArena.active = (cinematic.isAwakened || cinematic.phase == jam.ancient.world.AwakeningPhase.HANDOFF) && !colossus.isDead
        colossusArena.update(dt, time, colossus, player.position, player.facingYaw)
        if (colossusArena.justExpandedAnyIsland) {
            audioDirector.onSlabRise()
            cameraShake = max(cameraShake, 0.14f)
        }
        if (colossusArena.i0Plate.justPressed) {
            audioDirector.onPlateClick(true)
            cameraShake = max(cameraShake, 0.18f)
        } else if (colossusArena.i0Plate.justReleased) {
            audioDirector.onPlateClick(false)
        }
        if (colossusArena.justOpenedShutter) {
            audioDirector.onSlabRise()
            cameraShake = max(cameraShake, 0.20f)
        }
        colossusArena.justUnchainedLockPos?.let { lockPos ->
            debris.burst(lockPos, count = 22, baseSpeed = 9.5f, emberRatio = 0.90f, scaleMul = 0.58f)
            cameraShake = max(cameraShake, 0.28f)
            audioDirector.onMechanismTurn("west_crank_unchained")
        }
        if (colossusArena.justSolvedIsland >= 0) {
            val isl = colossusArena.islands[colossusArena.justSolvedIsland]
            debris.burst(isl.center, count = 24, baseSpeed = 10.5f, emberRatio = 0.92f, scaleMul = 0.70f)
            cameraShake = max(cameraShake, 0.34f)
            audioDirector.onPuzzleSolved()
            audioDirector.onSlabRise()
        }

        floatingPlatforms.update(time, colossus.position, colossus.heading, colossus.stepAge, colossus.stepStrength)
        if (lockedTarget != null && (!lockedTarget!!.alive || lockedTarget!!.pos.dst(player.position) > 34f)) {
            lockedTarget = if (rightButtonHeld || lockToggled) sentinels.findLockTarget(player.position, camera.direction) else null
            if (lockedTarget == null) lockToggled = false
        }
        if (!cinematic.isPlaying) {
            player.update(
                dt, colossus, worldProps, sanctuary, colossusArena, floatingPlatforms, sentinels, lockedTarget, camera, playerInput,
                onColossusDeflect = { hitPt, _ ->
                    debris.burst(hitPt, count = 10, baseSpeed = 9.5f, emberRatio = 0.72f, scaleMul = 0.48f)
                    cameraShake = max(cameraShake, 0.28f)
                    audioDirector.onSwordDeflect()
                },
                onWeakPointStrike = { _ ->
                    if (cinematic.isAwakened && !colossus.isDead && colossus.consumeCrownStrike()) {
                        // Single lethal Crown Strike -> clear sentinels & launch dramatic Crown Plunge, Leap-Off & Collapse!
                        sentinels.reset()
                        clearCombatAndInputState()
                        cinematic.startCrownFinisher(colossus, sanctuary, player, floatingPlatforms, debris)
                        cameraShake = max(cameraShake, 0.85f)
                    }
                },
                onSentinelHit = { killed ->
                    audioDirector.onSentinelHit(killed)
                },
            )
            colossusArena.justTriggeredLaunchPad?.let { pad ->
                debris.burst(pad.pos, count = 18, baseSpeed = 10.5f, emberRatio = 0.92f, scaleMul = 0.55f)
                cameraShake = max(cameraShake, 0.22f)
                audioDirector.onCoreLaunch()
            }
            if (player.justJumpedThisFrame) audioDirector.onPlayerJump()
            if (player.justSlashedThisFrame) {
                audioDirector.onSwordSlash(player.attackStep)
                if (colossusArena.trySlashArenaCrystal(player.position)) {
                    debris.burst(colossusArena.i2LockCrystalPos, count = 26, baseSpeed = 10.5f, emberRatio = 0.94f, scaleMul = 0.62f)
                    debris.burst(colossusArena.i2OuterCrankPos, count = 18, baseSpeed = 8.5f, emberRatio = 0.88f, scaleMul = 0.55f)
                    cameraShake = max(cameraShake, 0.34f)
                    audioDirector.onMechanismTurn("west_crank_unchained")
                    audioDirector.onSentinelHit(true)
                }
            }
            if (player.justLandedAirTime > 0f) audioDirector.onPlayerLand(player.justLandedAirTime, player.onStoneSurface)
            if (player.justMantledThisFrame) audioDirector.onPlayerMantle()
            if (player.justSteppedFoot) audioDirector.onFootstep(player.onStoneSurface, player.sprinting)
        }
        if (cinematic.isAwakened) {
            sentinels.update(
                dt, time, player.position, Player.RADIUS, floatingPlatforms, colossusArena,
                onPlayerHit = { knockDir ->
                    player.applyKnockback(knockDir)
                    debris.burst(player.position, count = 6, baseSpeed = 7f, emberRatio = 0.6f, scaleMul = 0.6f)
                    audioDirector.onPlayerHurt()
                },
                onAggro = { dist -> audioDirector.onSentinelAggro(dist) },
                onTelegraph = { dist -> audioDirector.onSentinelTelegraph(dist) },
                onLunge = { dist -> audioDirector.onSentinelLunge(dist) },
            )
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
                "fps=${Gdx.graphics.framesPerSecond}, phase=${cinematic.phase}, state=${player.state}, bone=${player.attachedBone}, kills=${sentinels.kills}, debris=${debris.activeCount}",
            )
        }

        // 1. Wide 250m x 250m baked static shadow map (only re-bakes every ~42m, on new ruin cells, or sanctuary collapse)
        if (ruinsRenderer.ensureBuilt(camera.position.x, camera.position.z)) {
            shadowMapper.invalidateStatic()
        }
        val sanctuaryStanding = colossus.assembly <= 0.02f
        if (sanctuaryStanding != prevSanctuaryStanding) {
            prevSanctuaryStanding = sanctuaryStanding
            shadowMapper.invalidateStatic()
        }
        if (shadowMapper.needsStaticBake(smoothTarget)) {
            shadowMapper.beginStaticBake(smoothTarget)
            ruinsRenderer.renderShadow(shadowMapper)
            sanctuaryRenderer.renderShadow(shadowMapper, sanctuary, colossus, time)
            shadowMapper.endStaticBake()
        }

        // 2. Crisp per-frame near dynamic shadow pass (blends seamlessly into the wide baked static map)
        val shadowHalfExtent = if (overviewCamera || cinematic.isAwakened) 68f else 48f
        shadowMapper.begin(smoothTarget, shadowHalfExtent)
        ruinsRenderer.renderShadow(shadowMapper)
        sanctuaryRenderer.renderShadow(shadowMapper, sanctuary, colossus, time)
        groundDetail.renderShadow(shadowMapper, camera.position)
        arenaRenderer.renderShadow(shadowMapper, colossusArena, colossus, time, reveal = cinematic.platformReveal)
        colossusRenderer.renderShadow(shadowMapper)
        combatRenderer.renderShadow(shadowMapper, sentinels, debris)
        playerRenderer.renderShadow(shadowMapper, player)
        shadowMapper.end()

        postProcessor.beginScene()
        ScreenUtils.clear(Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b, 1f, true)
        // Draw opaque foreground occluders before terrain & grass so hardware Early-Z skips occluded floor pixels.
        colossusRenderer.render(camera, time, sanctuary.centerX, sanctuary.centerZ, shadowMapper)
        ruinsRenderer.render(camera, colossus.position, time, shadowMapper)
        groundRenderer.render(camera, colossus.position, time, shadowMapper)
        groundDetail.render(camera, colossus.position, time, shadowMapper)
        sanctuaryRenderer.render(camera, sanctuary, cinematic, colossus, time, shadowMapper)
        arenaRenderer.render(camera, colossusArena, colossus, time, reveal = cinematic.platformReveal, shadow = shadowMapper)
        floatingRenderer.render(camera, floatingPlatforms, colossus, time, reveal = cinematic.platformReveal)
        combatRenderer.render(camera, sentinels, debris, time)
        playerRenderer.render(camera, player, time, shadowMapper)
        // Draw sky AFTER opaque geometry so hardware Early-Z skips cloud FBM behind terrain/ruins/colossus.
        skyRenderer.render(camera, time)
        // Draw additive/transparent passes AFTER sky so beams, flares, slash arcs & reticles never get erased by sky!
        sanctuaryRenderer.renderTransparent(camera, sanctuary, colossus, time)
        arenaRenderer.renderTransparent(camera, colossusArena, colossus, time, reveal = cinematic.platformReveal)
        playerRenderer.renderTransparent(camera, player, time)
        combatRenderer.renderReticlePass(camera, lockedTarget, time)
        atmosphereParticles.render(camera, time)
        // Render eye glare & distant levitating Weak-Point Core beacon after mist so they pierce fog & god rays!
        sanctuaryRenderer.renderCoreBeacon(camera, colossus, cinematic, time)
        colossusRenderer.renderEyeGlow(camera, time)
        postProcessor.endAndComposite(camera, time)
        hudRenderer.render(camera, sanctuary, colossusArena, cinematic, colossus, player, time, touch)
        onAfterRender?.invoke()
    }

    private fun acquireLockTarget() {
        val prev = lockedTarget
        lockedTarget = sentinels.findLockTarget(player.position, camera.direction)
        if (lockedTarget != null && lockedTarget !== prev) {
            audioDirector.onTargetLock(true)
        }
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
        if (touch != null) readTouchInput(touch)
    }

    private fun readTouchInput(touch: TouchControls) {
        val stick = touch.move
        if (stick.active) {
            playerInput.moveX = (playerInput.moveX + stick.valueX).coerceIn(-1f, 1f)
            playerInput.moveY = (playerInput.moveY + stick.valueY).coerceIn(-1f, 1f)
            if (stick.magnitude >= TouchControls.SPRINT_THRESHOLD) playerInput.sprintHeld = true
        }
        if (touch.consumeJustPressed(touch.jump)) playerInput.jumpJustPressed = true
        if (touch.jump.pressed) playerInput.jumpHeld = true
        if (touch.consumeJustPressed(touch.attack)) playerInput.attackJustPressed = true
        if (touch.consumeJustPressed(touch.interact)) handleInteract()

        val nearArenaCrystal = cinematic.isAwakened && colossusArena.active &&
            !colossusArena.i2OuterCrankUnlocked &&
            colossusArena.islands[2].expand > 0.70f &&
            player.position.dst2(colossusArena.i2LockCrystalPos) <= 4.5f * 4.5f
        touch.attackAvailable = player.hasWeapon
        touch.attackUrgent = player.nearWeakPoint || nearArenaCrystal
        touch.interactAvailable = when {
            cinematic.isDormant -> sanctuary.nearestInteract != null
            cinematic.isAwakened -> colossusArena.nearestInteract != null
            else -> false
        }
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
            "sanctuary" -> {
                cinematic.resetDormant(colossus, sanctuary, player, floatingPlatforms)
        prevAltarUnsealed = false
                playerRenderer.resetCloak(player)
                overviewCamera = false
                orbitYaw = 0.22f
                orbitPitch = 0.24f
                playerDistance = 24f
            }
            "east" -> {
                cinematic.resetDormant(colossus, sanctuary, player, floatingPlatforms)
                prevAltarUnsealed = false
                val a = sanctuary.areas[IntroSanctuary.AREA_EAST]
                setPlayerPos(a.centerX - 18f, a.refY + Player.HALF_HEIGHT, a.centerZ)
                overviewCamera = false
                orbitYaw = -1.25f
                orbitPitch = 0.26f
                playerDistance = 26f
            }
            "west" -> {
                cinematic.resetDormant(colossus, sanctuary, player, floatingPlatforms)
                prevAltarUnsealed = false
                val a = sanctuary.areas[IntroSanctuary.AREA_WEST]
                setPlayerPos(a.centerX + 18f, a.refY + Player.HALF_HEIGHT, a.centerZ)
                overviewCamera = false
                orbitYaw = 1.25f
                orbitPitch = 0.26f
                playerDistance = 26f
            }
            "north" -> {
                cinematic.resetDormant(colossus, sanctuary, player, floatingPlatforms)
                prevAltarUnsealed = false
                val a = sanctuary.areas[IntroSanctuary.AREA_NORTH]
                setPlayerPos(a.centerX, a.refY + Player.HALF_HEIGHT, a.centerZ + 18f)
                overviewCamera = false
                orbitYaw = 0.25f
                orbitPitch = 0.28f
                playerDistance = 28f
            }
            "gear" -> {
                cinematic.resetDormant(colossus, sanctuary, player, floatingPlatforms)
                prevAltarUnsealed = false
                sanctuary.alignToGearBlocked()
                setPlayerPos(sanctuary.westCrankPos.x - 1.2f, sanctuary.refY + 2.8f + Player.HALF_HEIGHT, sanctuary.westCrankPos.z + 1.2f)
                overviewCamera = false
                orbitYaw = -0.78f
                orbitPitch = 0.20f
                playerDistance = 17.5f
            }
            "pylon1" -> {
                cinematic.resetDormant(colossus, sanctuary, player, floatingPlatforms)
                prevAltarUnsealed = false
                val a = sanctuary.areas[IntroSanctuary.AREA_EAST]
                setPlayerPos(a.centerX + 4.5f, a.refY + Player.HALF_HEIGHT, a.centerZ + 14.0f)
                overviewCamera = false
                orbitYaw = -0.25f
                orbitPitch = 0.18f
                playerDistance = 11f
            }
            "collapse" -> {
                cinematic.skipToAwakened(colossus, sanctuary, player, floatingPlatforms)
                setPlayerPos(sanctuary.spawnPos.x, null, sanctuary.spawnPos.z)
                cinematic.triggerCollapse(colossus, sanctuary, player, floatingPlatforms, debris)
                overviewCamera = false
                orbitYaw = 0f
                orbitPitch = 0.14f
                playerDistance = 16f
            }
            "solved" -> {
                cinematic.resetDormant(colossus, sanctuary, player, floatingPlatforms)
                sanctuary.solveInstantly()
                prevAltarUnsealed = true
                setPlayerPos(sanctuary.altarPos.x, sanctuary.altarPos.y + 1.15f + Player.HALF_HEIGHT, sanctuary.altarPos.z + 3.2f)
                playerRenderer.resetCloak(player)
                overviewCamera = false
                orbitYaw = 0.25f
                orbitPitch = 0.22f
                playerDistance = 16f
            }
            "pull" -> {
                cinematic.resetDormant(colossus, sanctuary, player, floatingPlatforms)
        prevAltarUnsealed = false
                sanctuary.solveInstantly()
                cinematic.startPullCinematic(colossus, sanctuary, player)
                playerRenderer.resetCloak(player)
                overviewCamera = false
            }
            "awakened" -> {
                cinematic.skipToAwakened(colossus, sanctuary, player, floatingPlatforms)
                colossusArena.reset()
                colossusArena.active = true
                sentinels.reset()
                player.resetInFrontOf(colossus)
                playerRenderer.resetCloak(player)
                overviewCamera = false
                orbitYaw = player.facingYaw + MathUtils.PI
                orbitPitch = 0.14f
                playerDistance = 18.0f
            }
            "arena" -> {
                cinematic.skipToAwakened(colossus, sanctuary, player, floatingPlatforms)
                colossusArena.reset()
                colossusArena.active = true
                colossusArena.solveUpToIsland(1)
                for (step in 0 until 24) colossusArena.update(0.05f, time + step * 0.05f, colossus, colossus.position, 0f)
                overviewCamera = true
                orbitYaw = 0.55f
                orbitPitch = 0.24f
                overviewDistance = 98f
            }
            "island0", "island1", "island2" -> {
                cinematic.skipToAwakened(colossus, sanctuary, player, floatingPlatforms)
                colossusArena.reset()
                colossusArena.active = true
                val idx = name.last() - '0'
                if (idx > 0) colossusArena.solveUpToIsland(idx - 1)
                // Prime island coordinates & smoothly unfold the target island around the player!
                colossusArena.update(0.016f, time, colossus, colossus.position, 0f)
                val isl = colossusArena.islands[idx]
                for (step in 0 until 32) {
                    colossusArena.update(0.05f, time + step * 0.05f, colossus, isl.center, isl.yaw)
                }
                val stand = isl.toWorld(0f, Player.HALF_HEIGHT, 0f)
                setPlayerPos(stand.x, stand.y, stand.z)
                player.faceDirection(isl.yaw)
                overviewCamera = false
                orbitYaw = isl.yaw + 0.35f
                orbitPitch = 0.28f
                playerDistance = 19f
            }
            "kneel" -> {
                cinematic.skipToAwakened(colossus, sanctuary, player, floatingPlatforms)
                colossusArena.reset()
                colossusArena.active = true
                colossusArena.solveUpToIsland(2)
                colossusArena.update(0.016f, time, colossus, colossus.position, 0f)
                val isl2 = colossusArena.islands[2]
                for (step in 0 until 24) {
                    colossusArena.update(0.05f, time + step * 0.05f, colossus, isl2.center, isl2.yaw)
                }
                colossus.triggerTetherStagger(2, colossusArena.i2HarpoonPos)
                for (step in 0 until 45) {
                    colossus.update(0.05f)
                    colossusArena.update(0.05f, time + step * 0.05f, colossus, isl2.center, isl2.yaw)
                }
                val stand = isl2.toWorld(-1.2f, Player.HALF_HEIGHT, -1.5f)
                setPlayerPos(stand.x, stand.y, stand.z)
                player.faceDirection(isl2.yaw + MathUtils.PI)
                overviewCamera = false
                orbitYaw = isl2.yaw + 0.28f
                orbitPitch = 0.16f
                playerDistance = 15.5f
            }
            "finisher" -> {
                applyPreset("kneel")
                cinematic.startCrownFinisher(colossus, sanctuary, player, floatingPlatforms, debris)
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
        player.clearAttachments()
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
            Material.EMBER -> "EMBER"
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
            append("\"assembly\":${f(colossus.assembly)},")
            append("\"eyeGlow\":${f(colossus.eyeGlow)},")
            append("\"instances\":${colossusRenderer.instances},")
            append("\"stepAge\":${f(colossus.stepAge)},")
            append("\"activeHits\":${colossus.hitAge.count { it < 1.35f }},")
            append("\"fightState\":\"${colossus.fightState}\",")
            append("\"kneelAmount\":${f(colossus.kneelAmount)},")
            append("\"kneelTimeLeft\":${f(colossus.kneelTimeLeft)},")
            append("\"tetherBastion\":${colossus.tetherBastionIndex},")
            append("\"crownVulnerable\":${colossus.isCrownVulnerable},")
            append("\"weakPoint\":[${f(wp.x)},${f(wp.y)},${f(wp.z)}]")
            append("},")
            append("\"arena\":{")
            append("\"active\":${colossusArena.active},")
            append("\"islandsUnlocked\":[${colossusArena.islands[0].unlocked},${colossusArena.islands[1].unlocked},${colossusArena.islands[2].unlocked}],")
            append("\"islandsSolved\":[${colossusArena.islands[0].solved},${colossusArena.islands[1].solved},${colossusArena.islands[2].solved}],")
            append("\"islandsExpand\":[${f(colossusArena.islands[0].expand)},${f(colossusArena.islands[1].expand)},${f(colossusArena.islands[2].expand)}],")
            append("\"nearestInteract\":\"${colossusArena.nearestInteract?.kind ?: "NONE"}\"")
            append("},")
            append("\"intro\":{")
            append("\"phase\":\"${cinematic.phase}\",")
            append("\"phaseTime\":${f(cinematic.phaseTime)},")
            append("\"eastWingSolved\":${sanctuary.eastWingSolved},")
            append("\"westWingSolved\":${sanctuary.westWingSolved},")
            append("\"northWingSolved\":${sanctuary.northWingSolved},")
            append("\"wingsSolved\":${sanctuary.wingsSolvedCount},")
            append("\"hubGearAligned\":${sanctuary.hubGearAligned},")
            append("\"westGearAligned\":${sanctuary.westGearAligned},")
            append("\"westCrankUnlocked\":${sanctuary.westCrankUnlocked},")
            append("\"altarUnsealed\":${sanctuary.altarUnsealed},")
            append("\"bladePulled\":${sanctuary.bladePulled},")
            append("\"colossusHp\":${colossus.hp},")
            append("\"music\":\"${audioDirector.currentMusicTrack}\"")
            append("},")
            append("\"player\":{")
            append("\"pos\":[${f(player.position.x)},${f(player.position.y)},${f(player.position.z)}],")
            append("\"vel\":[${f(player.velocity.x)},${f(player.velocity.y)},${f(player.velocity.z)}],")
            append("\"state\":\"${player.state}\",")
            append("\"onGround\":${player.onGround},")
            append("\"airTime\":${f(player.airTime)},")
            append("\"sprinting\":${player.sprinting},")
            append("\"attachedBone\":${player.attachedBone},")
            append("\"attachedPlatform\":${player.attachedPlatform?.tier ?: -1},")
            append("\"surface\":\"$mat\",")
            append("\"nearWeakPoint\":${player.nearWeakPoint},")
            append("\"colossusResonance\":${f(player.colossusResonance)},")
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
        if (touch != null && touch.look.active) {
            orbitYaw += touch.lookYawDelta(dt)
            orbitPitch = MathUtils.clamp(orbitPitch + touch.lookPitchDelta(dt), -0.35f, 1.35f)
        }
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
        if (Gdx.input.isKeyPressed(Input.Keys.EQUALS)) {
            if (overviewCamera) overviewDistance = MathUtils.clamp(overviewDistance * (1f - 0.9f * dt), 14f, 140f)
            else playerDistance = MathUtils.clamp(playerDistance * (1f - 0.9f * dt), 4.5f, 65f)
        }
    }

    private fun computeDesiredTarget(out: Vector3): Vector3 {
        if (overviewCamera) {
            colossus.pelvisWorld.getTranslation(out)
            out.y += 3.0f
        } else if (openingFramingActive && cinematic.isDormant) {
            // Frame both the rogue in the foreground and the full sanctuary courtyard + sun horizon beyond
            out.set(player.position).lerp(sanctuary.altarPos, 0.34f)
            out.y += 2.2f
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
        // Ease smoothly from the wide opening establishing vista into normal chase camera once the player begins moving!
        if (openingFramingActive && (kotlin.math.abs(playerInput.moveX) > 0.05f || kotlin.math.abs(playerInput.moveY) > 0.05f || playerInput.jumpJustPressed)) {
            openingFramingActive = false
        }
        if (!openingFramingActive && !overviewCamera && cinematic.isDormant && playerDistance > 15.6f) {
            val ease = 1f - exp(-2.2f * dt)
            playerDistance += (15.0f - playerDistance) * ease
            orbitPitch += (0.15f - orbitPitch) * ease
        }
        // Gentle Ocarina-style camera framing toward locked Z-target when not manually dragging!
        val lt = lockedTarget
        if (!overviewCamera && !dragging && touch?.look?.active != true && lt != null && lt.alive) {
            val desiredYaw = atan2(player.position.x - lt.pos.x, player.position.z - lt.pos.z) + 0.18f
            var diff = (desiredYaw - orbitYaw) % MathUtils.PI2
            if (diff > MathUtils.PI) diff -= MathUtils.PI2
            if (diff < -MathUtils.PI) diff += MathUtils.PI2
            orbitYaw += diff * (1f - exp(-5f * dt))
        }
        computeDesiredTarget(desiredTarget)
        val alpha = 1f - exp(-14f * dt)
        smoothTarget.lerp(desiredTarget, alpha)
        cameraShake = max(0f, cameraShake * exp(-2.6f * dt) - 0.002f * dt)
        applyCameraTransform()
    }

    private fun applyCameraTransform() {
        val dist = if (overviewCamera) overviewDistance else playerDistance
        val horiz = dist * cos(orbitPitch)
        // Slow, deep monumental seismic rumble (zero fast jitter).
        val shakeX = if (cameraShake > 0.002f) sin(time * 7.2f) * cameraShake * 0.32f else 0f
        val shakeY = if (cameraShake > 0.002f) (cos(time * 8.4f) - 0.30f) * cameraShake * 0.42f else 0f
        val shakeZ = if (cameraShake > 0.002f) sin(time * 6.6f + 1.1f) * cameraShake * 0.32f else 0f
        val camX = smoothTarget.x + horiz * sin(orbitYaw) + shakeX
        val camZ = smoothTarget.z + horiz * cos(orbitYaw) + shakeZ
        val minY = Terrain.height(camX, camZ) + 1.15f
        val camY = max(minY, smoothTarget.y + dist * sin(orbitPitch) + shakeY)
        gameplayCamPos.set(camX, camY, camZ)
        if (cinematic.applyCamera(camera, time, colossus, sanctuary, player, gameplayCamPos, smoothTarget, cameraShake)) {
            return
        }
        camera.position.set(gameplayCamPos)
        camera.up.set(Vector3.Y)
        camera.lookAt(smoothTarget)
        camera.update()
    }

    private fun updateWindowTitle() {
        val musicTag = if (!audioDirector.musicMuted) " | MUSIC ON" else ""
        val title = "Ancient Machinery$musicTag"
        if (title != lastTitleState) {
            lastTitleState = title
            Gdx.graphics.setTitle(title)
        }
    }

    override fun dispose() {
        if (::colossusRenderer.isInitialized) colossusRenderer.dispose()
        if (::skyRenderer.isInitialized) skyRenderer.dispose()
        if (::groundRenderer.isInitialized) groundRenderer.dispose()
        if (::groundDetail.isInitialized) groundDetail.dispose()
        if (::ruinsRenderer.isInitialized) ruinsRenderer.dispose()
        if (::sanctuaryRenderer.isInitialized) sanctuaryRenderer.dispose()
        if (::arenaRenderer.isInitialized) arenaRenderer.dispose()
        if (::hudRenderer.isInitialized) hudRenderer.dispose()
        if (::floatingRenderer.isInitialized) floatingRenderer.dispose()
        if (::combatRenderer.isInitialized) combatRenderer.dispose()
        if (::playerRenderer.isInitialized) playerRenderer.dispose()
        if (::atmosphereParticles.isInitialized) atmosphereParticles.dispose()
        if (::shadowMapper.isInitialized) shadowMapper.dispose()
        if (::postProcessor.isInitialized) postProcessor.dispose()
        audioDirector.dispose()
    }
}
