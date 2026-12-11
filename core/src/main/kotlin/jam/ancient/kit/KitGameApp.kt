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
import jam.ancient.colossus.Colossus
import jam.ancient.render.Atmosphere
import jam.ancient.render.AtmosphereParticlesRenderer
import jam.ancient.render.ColossusRenderer
import jam.ancient.render.SkyRenderer
import jam.ancient.render.ShadowMapper
import jam.ancient.render.shader
import jam.ancient.world.Terrain
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The whole game on the kit: opening sanctuary puzzles, the sword altar and the Colossus fight, over an
 * endless lit desert. Debug keys: 1 = start of the puzzles, 2 = puzzles solved at the altar, 3 = the fight.
 */
class KitGameApp(
    private val snapPath: String? = null,
    private val debugCam: FloatArray? = null,
    private val startStage: Int = 1,
    private val startPhase: String? = null,
    private val startAt: FloatArray? = null,
    private val snapTime: Float = 0f,
) : ApplicationAdapter() {

    private enum class Stage { PUZZLES, AWAKENING, FIGHT }

    private lateinit var camera: PerspectiveCamera
    private lateinit var renderCtx: KitRenderContext
    private lateinit var kit: ArchitecturalKit
    private lateinit var rogue: RogueCharacter
    private lateinit var sceneRoot: KitNode
    private val world = KitCollisionWorld()
    private lateinit var controller: KitPlayerController

    private lateinit var colossus: Colossus
    private lateinit var colossusRenderer: ColossusRenderer
    private lateinit var colossusShadow: ShadowMapper
    private lateinit var fx: FightFx
    private lateinit var fight: ColossusFight
    private lateinit var puzzle: PuzzleWorld
    private lateinit var decor: DecorField
    private val coreNode = KitNode()
    private val corePt = Vector3()
    private var eyeBurst = false
    private var bladeFreed = false
    private var trailTimer = 0f
    private var coreScale = 0f
    private val coreFrom = Vector3()
    private val coreMid = Vector3()
    private val coreTo = Vector3()
    private val cineLook = Vector3()
    private val tmpCamPos = Vector3()
    private val blendDirA = Vector3()
    private val blendDirB = Vector3()
    private val gamePos = Vector3()
    private val gameLook = Vector3()
    private val colossusHome = Vector3(Terrain.ARENA_X, 0f, Terrain.ARENA_Z - Terrain.COLOSSUS_DIST * 0.5f)
    private var arriveBurst = false
    private lateinit var bloom: KitBloom
    private lateinit var decorSmall: DecorField
    private lateinit var ground: InfiniteGround
    private lateinit var sky: SkyRenderer
    private lateinit var mountains: DistantMountains
    private lateinit var particles: AtmosphereParticlesRenderer
    private lateinit var pad: KitNode
    private lateinit var harpoon: KitNode
    private lateinit var rigs: List<SentinelRig>
    private var stage = Stage.PUZZLES
    private var stageTime = 0f
    private var hasSword = false
    private var puzzleBanner = ""
    private var puzzleBannerTime = 0f

    private lateinit var uiCam: OrthographicCamera
    private lateinit var shapeShader: ShaderProgram
    private lateinit var batchShader: ShaderProgram
    private lateinit var shapes: ShapeRenderer
    private lateinit var batch: SpriteBatch
    private lateinit var font: BitmapFont
    private val glyphLayout = GlyphLayout()

    private val camTarget = Vector3(0f, 1.25f, 0f)
    private var yaw = 0f
    private var pitch = 0.22f
    private var dist = 9f
    private var fov = 46f
    private var introT = INTRO_TIME

    private var lockToggled = false
    private var lockHeld = false
    private var hitStop = 0f
    private var shake = 0f
    private var flash = 0f
    private var time = 0f
    private var frames = 0
    private var snapped = false
    private var lastPhase = ColossusFight.Phase.INTRO

    private val enemyHitDir = Vector3()
    private val tmpCamDir = Vector3()
    private val tmpShadowCenter = Vector3()
    private val tmpV = Vector3()
    private var lookUp = 0f
    private val farBakeCenter = Vector3(1e9f, 0f, 1e9f)
    private val farAway = Vector3(0f, -1000f, 0f)
    private val lookPoint = Vector3()
    private val sunOffset = Vector3(0f, 0.42f, -0.9f).nor().scl(70f)

    override fun create() {
        com.badlogic.gdx.graphics.glutils.ShaderProgram.pedantic = false
        Terrain.flatHeight = null
        Atmosphere.lightDir.set(sunOffset).nor()
        Atmosphere.fog.set(0xe4 / 255f, 0xd9 / 255f, 0xc8 / 255f, 1f)

        camera = PerspectiveCamera(fov, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat()).apply {
            near = 0.3f
            far = 420f
        }
        renderCtx = KitRenderContext()
        kit = ArchitecturalKit()
        rogue = RogueCharacter()
        fx = FightFx()
        ground = InfiniteGround()
        bloom = KitBloom()
        sky = SkyRenderer(displayOutput = true)
        mountains = DistantMountains()
        particles = AtmosphereParticlesRenderer().also { it.mistAlpha = 0.4f }

        puzzle = PuzzleWorld(kit)
        puzzle.onEvent = { puzzleBanner = it; puzzleBannerTime = 3.2f }
        decor = DecorField(kit, ::decorReserved, cell = 30f, density = 0.62f)
        decorSmall = DecorField(kit, ::decorReserved, DecorField.SMALL, cell = 11f, radius = 4, density = 0.72f, salt = 17)

        pad = kit.buildStructure("launch_pad") ?: error("launch_pad")
        pad.visible = false
        harpoon = kit.buildStructure("solar_harpoon") ?: error("solar_harpoon")
        harpoon.visible = false
        rigs = List(SWARM_SIZE) { kit.buildSentinelRig().also { r -> r.root.visible = false } }
        sceneRoot = KitNode().apply {
            add(fx.root)
            add(puzzle.root)
            add(decor.root)
            add(decorSmall.root)
            add(harpoon)
            for (r in rigs) add(r.root)
            add(pad)
            add(rogue.root)
            add(rogue.worldEffectsRoot)
        }

        val coreMat = KitStandardMat(
            colorLinear = KitColors.hexToLinear(0xffd29a),
            emissiveLinear = KitColors.hexToLinear(0xff8a2a),
            emissiveIntensity = 3.2f,
            roughness = 0.2f,
            metalness = 0.1f,
        )
        coreNode.add(KitStandardNode(kit.track(PolyhedronBuilder.createOctahedronMesh(0.5f)), coreMat))
        coreNode.add(KitLightNode(KitColors.hexToLinear(0xff8a2a), 4.5f, 22f))
        coreNode.visible = false
        sceneRoot.add(coreNode)
        colossus = Colossus(seed = 7L)
        colossusRenderer = ColossusRenderer(colossus, displayOutput = true)
        colossusRenderer.rebuild()
        colossusShadow = ShadowMapper(2048, 256)

        controller = KitPlayerController(rogue, world)
        world.useTerrain = true
        when (startStage) {
            4 -> { enterStage2(); beginAwakening() }
            3 -> enterStage3()
            2 -> enterStage2()
            else -> enterStage1()
        }
        startAt?.let { controller.place(it[0], Terrain.height(it[0], it[1]) + (if (it.size > 2) it[2] else 0f), it[1], 0f) }
        startPhase?.let { if (stage == Stage.FIGHT) fight.debugSkip(it) }
        decor.update(controller.body.pos)
        decorSmall.update(controller.body.pos)
        updateCulling()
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
                if (!orbiting) return false
                yaw -= (screenX - lastX) * 0.0065f
                pitch = MathUtils.clamp(pitch + (screenY - lastY) * 0.0055f, if (stage == Stage.FIGHT) -0.6f else 0.04f, (PI * 0.48).toFloat())
                lastX = screenX; lastY = screenY
                return true
            }

            override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                if (button == Input.Buttons.RIGHT) {
                    lockHeld = false
                    return true
                }
                if (!orbiting) return false
                orbiting = false
                val d = hypot((screenX - downX).toDouble(), (screenY - downY).toDouble())
                if (d <= 6.0 && button == Input.Buttons.LEFT) attack()
                return true
            }

            override fun scrolled(amountX: Float, amountY: Float): Boolean {
                dist = MathUtils.clamp(dist * (1f + amountY * 0.1f), 2.2f, 60f)
                return true
            }

            override fun keyDown(keycode: Int): Boolean {
                when (keycode) {
                    Input.Keys.SPACE -> if (!inputLocked()) controller.requestJump()
                    Input.Keys.F -> attack()
                    Input.Keys.E -> interact()
                    Input.Keys.Q, Input.Keys.TAB -> lockToggled = !lockToggled
                    Input.Keys.R -> if (stage == Stage.FIGHT) fight.restart()
                    Input.Keys.NUM_1, Input.Keys.NUMPAD_1 -> enterStage1()
                    Input.Keys.NUM_2, Input.Keys.NUMPAD_2 -> enterStage2()
                    Input.Keys.NUM_3, Input.Keys.NUMPAD_3 -> enterStage3()
                    Input.Keys.NUM_4, Input.Keys.NUMPAD_4 -> { enterStage2(); beginAwakening() }
                    else -> return false
                }
                return true
            }
        }
    }

    private fun inputLocked(): Boolean = when (stage) {
        Stage.FIGHT -> fight.inputLocked
        Stage.AWAKENING -> true
        Stage.PUZZLES -> false
    }

    private fun attack() {
        if (hasSword && !inputLocked()) controller.tryAttack()
    }

    private fun interact() {
        when (stage) {
            Stage.FIGHT -> fight.interact()
            Stage.PUZZLES -> if (puzzle.interact(controller.body.pos)) beginAwakening()
            Stage.AWAKENING -> Unit
        }
    }

    /**
     * Awakening, after the old cinematic: hero close-up of the blade heaved out of the stone and hoisted overhead,
     * the core leaving the cradle for the Colossus, then the titan assembling against the sun while the sanctuary
     * pieces fly up and become part of it. The fight starts right there.
     */
    private fun updateAwakening(dt: Float) {
        stageTime += dt
        val t = stageTime
        val al = puzzle.altarPos
        if (t < PULL_END) {
            controller.place(al.x, al.y + PuzzleWorld.ALTAR_DAIS_Y, al.z + STAND_OFFSET, PI.toFloat())
            val heave = ((t - HEAVE_START) / (BLADE_FREE - HEAVE_START)).coerceIn(0f, 1f)
            if (!bladeFreed) puzzle.bladeGrip(heave * heave * 1.05f, rogue.pullGrip)
            rogue.pullPose = (t / PULL_END).coerceIn(0f, 0.999f)
            if (t in HEAVE_START..BLADE_FREE) {
                trailTimer += dt
                if (trailTimer > 0.1f) {
                    trailTimer = 0f
                    fx.burst(tmpV.set(al.x, al.y + 2.2f, al.z), 1.4f, 0.35f, 0x7cf4ff)
                    shake = max(shake, 0.08f + heave * 0.14f)
                }
            }
            if (!bladeFreed && t >= BLADE_FREE) {
                bladeFreed = true
                puzzle.markSwordPulled()
                hasSword = true
                rogue.swordVisible = true
                fx.burst(rogue.pullGrip, 4.5f, 0.6f, 0x7cf4ff)
                shake = 0.48f
                flash = 0.3f
            }
            if (bladeFreed) {
                val k = ((t - BLADE_FREE) / (PULL_END - BLADE_FREE)).coerceIn(0f, 1f)
                val e = k * k * (3f - 2f * k)
                corePt.set(puzzle.cradleCorePos).add(0f, e * 9.5f, -e * 3f)
                coreScale = 0.9f + e * 0.7f
            } else {
                corePt.set(puzzle.cradleCorePos)
            }
            coreFrom.set(corePt)
        } else if (t < FLIGHT_END) {
            if (t - PULL_END > 0.55f) rogue.pullPose = -1f
            colossus.weakPointWorldPos(coreTo)
            coreMid.set(coreFrom).lerp(coreTo, 0.46f).add(-6f, 24f, 0f)
            val u = ((t - PULL_END) / (FLIGHT_END - PULL_END)).coerceIn(0f, 1f)
            val s = u * u * (3f - 2f * u)
            val o = 1f - s
            corePt.set(
                o * o * coreFrom.x + 2f * o * s * coreMid.x + s * s * coreTo.x,
                o * o * coreFrom.y + 2f * o * s * coreMid.y + s * s * coreTo.y,
                o * o * coreFrom.z + 2f * o * s * coreMid.z + s * s * coreTo.z,
            )
            coreScale = 1.6f + s * 1.8f
            trailTimer += dt
            if (trailTimer > 0.06f) {
                trailTimer = 0f
                fx.burst(corePt, 2.2f, 0.5f, 0xff9a3a)
            }
            if (u > 0.78f) colossus.assembly = ((u - 0.78f) / 0.22f) * 0.05f
            if (u >= 1f && !arriveBurst) {
                arriveBurst = true
                fx.burst(coreTo, 9f, 0.9f, 0xffa040)
                shake = 0.6f
            }
        } else {
            rogue.pullPose = -1f
            val u = ((t - FLIGHT_END) / ASSEMBLE).coerceIn(0f, 1f)
            val e = u * u * (3f - 2f * u)
            colossus.assembly = 0.05f + 0.95f * e
            colossus.weakPointWorldPos(corePt)
            puzzle.beginFold()
            setFightDecor(true)
            tmpV.set(colossus.position).add(0f, 34f, 0f)
            puzzle.fold(colossus.assembly, tmpV, camera.position)
            coreScale = 3.4f * (1f - ((u - 0.8f) / 0.2f).coerceIn(0f, 1f))
            shake = max(shake, 0.06f + u * 0.12f)
            if (u >= 0.88f) {
                val eye = ((t - FLIGHT_END - ASSEMBLE * 0.88f) / 0.85f).coerceIn(0f, 1f)
                colossus.eyeGlow = eye * eye * (3f - 2f * eye)
                if (!eyeBurst) {
                    eyeBurst = true
                    shake = 0.85f
                }
            }
            if (t >= FLIGHT_END + ASSEMBLE + 0.75f) {
                enterStage3()
                return
            }
        }
        colossus.corePos.set(corePt)
        coreNode.position.set(corePt)
        val pulse = 1f + 0.18f * sin(time * 9f)
        val sc = coreScale * pulse
        coreNode.scale.set(sc, sc, sc)
        coreNode.rotY = time * 1.6f
        coreNode.visible = bladeFreed && coreScale > 0.02f
        colossus.update(dt)
    }

    private fun beginAwakening() {
        arriveBurst = false
        eyeBurst = false
        bladeFreed = false
        trailTimer = 0f
        coreScale = 0f
        stage = Stage.AWAKENING
        stageTime = 0f
        dormantColossus()
        hasSword = false
        rogue.swordVisible = false
        rogue.pullPose = 0f
    }

    private fun hidePlayerFx() {
        fx.reset()
        pad.visible = false
        harpoon.visible = false
        for (r in rigs) r.root.visible = false
        rogue.root.visible = true
        rogue.worldEffectsRoot.visible = true
    }

    private fun dormantColossus() {
        coreNode.visible = false
        val x = colossusHome.x
        val z = colossusHome.z
        colossus.resetEncounter()
        colossus.walking = false
        colossus.position.set(x, Terrain.height(x, z), z)
        colossus.heading = 0f
        colossus.steerHeading = 0f
        colossus.assembly = 0f
        colossus.eyeGlow = 0f
        colossus.corePos.set(x, colossus.position.y + 46f, z)
        colossus.update(0f)
    }

    private var fightDecor = false

    /** Once the puzzles fold away the sanctuary grounds fill with scenery; only the altar and the Colossus' path stay clear. */
    private fun decorReserved(x: Float, z: Float): Boolean {
        if (!fightDecor) return PuzzleWorld.isReserved(x, z)
        val al = puzzle.altarPos
        if (hypot(x - al.x, z - al.z) < FIGHT_CLEAR_ALTAR) return true
        val t = ((z - colossusHome.z) / (al.z - colossusHome.z)).coerceIn(0f, 1f)
        val px = MathUtils.lerp(colossusHome.x, al.x, t)
        return hypot(x - px, z - MathUtils.lerp(colossusHome.z, al.z, t)) < FIGHT_CLEAR_PATH
    }

    private fun setFightDecor(on: Boolean) {
        if (fightDecor == on) return
        fightDecor = on
        decor.refresh()
        decorSmall.refresh()
    }

    private fun enterStage1() {
        stage = Stage.PUZZLES
        introT = if (debugCam == null && startAt == null && snapPath == null) 0f else INTRO_TIME
        dormantColossus()
        hidePlayerFx()
        puzzle.resetAll()
        setFightDecor(false)
        hasSword = false
        rogue.swordVisible = false
        lockToggled = false
        controller.place(puzzle.spawn.x, puzzle.spawn.y, puzzle.spawn.z, 0f)
        yaw = 0f
        camTarget.set(puzzle.spawn).add(0f, 1.25f, 0f)
        puzzleBanner = ""
        puzzleBannerTime = 0f
    }

    private fun enterStage2() {
        stage = Stage.PUZZLES
        dormantColossus()
        hidePlayerFx()
        puzzle.resetAll()
        setFightDecor(false)
        puzzle.solveAll()
        hasSword = false
        rogue.swordVisible = false
        lockToggled = false
        val c = puzzle.courtFront
        controller.place(c.x, c.y, c.z, Math.PI.toFloat())
        yaw = Math.PI.toFloat()
        camTarget.set(c).add(0f, 1.25f, 0f)
    }

    private fun enterStage3() {
        coreNode.visible = false
        rogue.pullPose = -1f
        puzzle.markSwordPulled()
        puzzle.foldAway()
        setFightDecor(true)
        hasSword = true
        rogue.swordVisible = true
        if (!::fight.isInitialized) {
            fight = ColossusFight(
                colossus, controller, rogue, fx, pad, harpoon, world, rigs,
                colossusStart = Vector3(colossusHome),
                playerStart = Vector3(puzzle.altarPos.x, puzzle.altarPos.y + PuzzleWorld.ALTAR_DAIS_Y, puzzle.altarPos.z + STAND_OFFSET),
            )
        }
        stage = Stage.FIGHT
        farBakeCenter.set(1e9f, 0f, 1e9f)
        fight.restart()
        lastPhase = fight.phase
        lockToggled = false
        val p = controller.body.pos
        yaw = atan2(p.x - colossus.position.x, p.z - colossus.position.z)
        pitch = FIGHT_PITCH
        dist = FIGHT_DIST
        camTarget.set(p).add(0f, 1.25f, 0f)
    }

    /**
     * Where the gameplay camera sits when the fight starts (behind the player, facing the Colossus and tilted up
     * to frame it); the end of the awakening glides into exactly this pose. Returns its field of view.
     */
    private fun fightStartPose(p: Vector3, outPos: Vector3, outLook: Vector3): Float {
        val c = colossus.position
        val y = atan2(p.x - c.x, p.z - c.z)
        val lu = (max(0f, -FIGHT_PITCH) / 0.6f).coerceIn(0f, 1f)
        val f = MathUtils.lerp(56f, 72f, lu)
        val camPitch = max(FIGHT_PITCH, -0.05f)
        val hd = cos(camPitch) * FIGHT_DIST
        outLook.set(p.x, p.y + 1.25f, p.z)
        outPos.set(outLook.x + sin(y) * hd, outLook.y + sin(camPitch) * FIGHT_DIST, outLook.z + cos(y) * hd)
        outPos.y = max(outPos.y, Terrain.height(outPos.x, outPos.z) + 0.8f)
        tiltLookUp(outPos, outLook, MathUtils.degreesToRadians * (f * 0.5f - 7f) * lu)
        return f
    }

    private fun updateCulling() {
        renderCtx.cullCenter.set(controller.body.pos)
        renderCtx.cullDistance = CULL_DISTANCE
    }

    override fun render() {
        val rawDt = Gdx.graphics.deltaTime.coerceIn(0.001f, 0.05f)
        var dt = rawDt
        if (hitStop > 0f) {
            hitStop -= rawDt
            dt = rawDt * 0.08f
        }
        val fighting = stage == Stage.FIGHT
        if (fighting) dt *= fight.timeScale
        time += dt
        frames++

        tmpCamDir.set(camera.direction.x, 0f, camera.direction.z)
        if (tmpCamDir.len2() < 1e-5f) tmpCamDir.set(0f, 0f, -1f)
        tmpCamDir.nor()

        val locked = inputLocked()
        val keyW = !locked && (Gdx.input.isKeyPressed(Input.Keys.W) || Gdx.input.isKeyPressed(Input.Keys.UP))
        val keyS = !locked && (Gdx.input.isKeyPressed(Input.Keys.S) || Gdx.input.isKeyPressed(Input.Keys.DOWN))
        val keyA = !locked && (Gdx.input.isKeyPressed(Input.Keys.A) || Gdx.input.isKeyPressed(Input.Keys.LEFT))
        val keyD = !locked && (Gdx.input.isKeyPressed(Input.Keys.D) || Gdx.input.isKeyPressed(Input.Keys.RIGHT))

        kit.updateAnimations(dt, time, true)
        controller.update(
            dt, time, tmpCamDir, keyW, keyA, keyS, keyD,
            lockToggled || lockHeld, null, false, enemyHitDir,
            lockTarget = if (fighting) fight.lockTarget else null, lockRange = 160f,
        )

        when (stage) {
            Stage.PUZZLES -> puzzle.update(dt, time, controller)
            Stage.AWAKENING -> {
                if (stageTime < FLIGHT_END) puzzle.update(dt, time, controller)
                updateAwakening(dt)
                fx.update(dt)
            }
            Stage.FIGHT -> {
                fight.update(dt, time)
                clampToArena()
                hitStop = max(hitStop, fight.hitStop); fight.hitStop = 0f
                shake = max(shake, fight.shake); fight.shake = 0f
                flash = max(flash, fight.flash); fight.flash = 0f
                lastPhase = fight.phase
            }
        }
        updateResonance(dt)
        puzzleBannerTime = max(0f, puzzleBannerTime - rawDt)
        decor.update(controller.body.pos)
        decorSmall.update(controller.body.pos)
        updateCulling()

        updateCamera(rawDt)
        shake = max(0f, shake - rawDt * 0.8f)
        flash = max(0f, flash - rawDt * 1.4f)
        if (shake > 0f) {
            camera.position.add(
                MathUtils.random(-1f, 1f) * shake * 0.6f,
                MathUtils.random(-1f, 1f) * shake * 0.6f,
                MathUtils.random(-1f, 1f) * shake * 0.6f,
            )
            camera.update()
        }

        tmpShadowCenter.set(rogue.root.position)
        renderCtx.updateShadowCenter(tmpShadowCenter, sunOffset, halfExtent = 28.0f)
        kit.prepareDrawLists(sceneRoot, renderCtx)
        world.rebuild(kit.stoneNodes)

        renderCtx.beginShadowPass()
        kit.renderShadowPass(renderCtx)
        renderCtx.endShadowPass()
        val folding = stage == Stage.AWAKENING && stageTime > FLIGHT_END
        if (folding || farBakeCenter.dst2(tmpShadowCenter) > 40f * 40f) {
            farBakeCenter.set(tmpShadowCenter)
            renderCtx.updateFarShadow(tmpShadowCenter, sunOffset, halfExtent = 125f)
            renderCtx.beginFarShadowPass()
            kit.renderShadowPass(renderCtx)
            renderCtx.endFarShadowPass()
        }

        if (fighting) {
            tmpShadowCenter.set(colossus.position.x, 24f, colossus.position.z)
            colossusShadow.begin(tmpShadowCenter, 56f)
            colossusRenderer.renderShadow(colossusShadow)
            colossusShadow.end()
        }

        bloom.begin()
        Gdx.gl.glViewport(0, 0, Gdx.graphics.width, Gdx.graphics.height)
        val bg = renderCtx.clearColorSRGB()
        ScreenUtils.clear(bg.r, bg.g, bg.b, 1f, true)

        sky.render(camera, time)
        mountains.render(camera)
        fx.waveRipples(ground.ripples)
        ground.render(renderCtx, camera.combined, camera.position)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        if (fighting) colossusRenderer.render(camera, time, 0f, 0f, colossusShadow)
        else colossusRenderer.render(camera, time, PuzzleWorld.HUB_X, PuzzleWorld.SANCT_Z, null)
        kit.renderColorPass(renderCtx, camera.combined, camera.position, false)
        if (fighting || colossus.eyeGlow > 0.01f) colossusRenderer.renderEyeGlow(camera, time)
        fx.particles.render(camera, renderCtx.fogColorLinear, renderCtx.fogDensity)
        particles.render(camera, time)
        bloom.rayScale = if (stage == Stage.AWAKENING && stageTime < FLIGHT_END + ASSEMBLE * 0.6f) {
            val u = ((stageTime - FLIGHT_END) / (ASSEMBLE * 0.6f)).coerceIn(0f, 1f)
            val dim = ((stageTime - BLADE_FREE) / 0.8f).coerceIn(0f, 1f)
            1f - dim * (1f - u) * 0.85f
        } else if (stage == Stage.FIGHT && fight.phase == ColossusFight.Phase.VICTORY) {
            0.3f + 0.7f * colossus.assembly
        } else 1f
        bloom.end(camera)

        renderHud()

        if (snapPath != null && !snapped && frames >= 8 && time >= snapTime) {
            snapped = true
            println("FPS ${Gdx.graphics.framesPerSecond}")
            captureScreenshot(snapPath)
            Gdx.app.exit()
        }
    }

    private fun awakeningCamera(p: Vector3) {
        val t = stageTime
        val al = puzzle.altarPos
        when {
            t < PULL_END -> {
                val u = (t / PULL_END).coerceIn(0f, 1f)
                val e = u * u * (3f - 2f * u)
                val ang = 1.18f - e * 0.55f
                val d = 3.85f + e * 0.45f
                tmpCamPos.set(al.x + sin(ang) * d, al.y + 2.35f + e * 0.45f, al.z + 0.45f + cos(ang) * d)
                val hoist = ((u - 0.65f) / 0.35f).coerceIn(0f, 1f)
                cineLook.set(al.x, al.y + 2.15f + hoist * 1.15f, al.z + 0.42f)
                fov = 50f - e * 3f
            }
            t < FLIGHT_END -> {
                val u = ((t - PULL_END) / (FLIGHT_END - PULL_END)).coerceIn(0f, 1f)
                val e = u * u * (3f - 2f * u)
                tmpCamPos.set(p.x + 3.2f + e * 2.8f, p.y + 1.9f + e * 1.4f, p.z + 7.2f + e * 3.5f)
                cineLook.set(corePt)
                val hd = hypot(cineLook.x - tmpCamPos.x, cineLook.z - tmpCamPos.z)
                cineLook.y = min(cineLook.y, tmpCamPos.y + hd * 0.32f)
                fov = 49f + e * 11f
            }
            else -> {
                val u = ((t - FLIGHT_END) / (ASSEMBLE + 0.75f)).coerceIn(0f, 1f)
                val e = u * u * (3f - 2f * u)
                val c = colossus.position
                tmpCamPos.set(p.x + 6f - e * 3.2f, p.y + 3.3f - e * 0.6f, p.z + 10.7f - e * 3.8f)
                cineLook.set(c.x, c.y + 24f + e * 16f, c.z)
                fov = 60f - e * 3f
                val w = ((u - 0.5f) / 0.5f).coerceIn(0f, 1f).let { it * it * it * (it * (it * 6f - 15f) + 10f) }
                if (w > 0f) {
                    val gf = fightStartPose(p, gamePos, gameLook)
                    blendDirA.set(cineLook).sub(tmpCamPos).nor()
                    blendDirB.set(gameLook).sub(gamePos).nor()
                    tmpCamPos.lerp(gamePos, w)
                    blendDirA.lerp(blendDirB, w).nor()
                    cineLook.set(tmpCamPos).mulAdd(blendDirA, 30f)
                    fov = MathUtils.lerp(fov, gf, w)
                }
                camera.fieldOfView = fov
                camera.position.set(tmpCamPos)
                camera.position.y = max(camera.position.y, Terrain.height(tmpCamPos.x, tmpCamPos.z) + MathUtils.lerp(1.2f, 0.8f, w))
                camera.lookAt(cineLook)
                camera.up.set(Vector3.Y)
                camera.update()
                return
            }
        }
        camera.fieldOfView = fov
        camera.position.set(tmpCamPos)
        camera.position.y = max(camera.position.y, Terrain.height(tmpCamPos.x, tmpCamPos.z) + 1.2f)
        camera.lookAt(cineLook)
        camera.up.set(Vector3.Y)
        camera.update()
    }

    private var resonance = 0f
    private val bladeA = Vector3()
    private val bladeB = Vector3()

    /** The relic blade glows while the player faces or runs toward the Colossus from afar, like a compass. */
    private fun updateResonance(dt: Float) {
        var want = 0f
        val phase = if (stage == Stage.FIGHT) fight.phase else null
        val active = phase != null && phase != ColossusFight.Phase.INTRO && phase != ColossusFight.Phase.VICTORY &&
            phase != ColossusFight.Phase.DEFEAT && !controller.isFlying && !controller.pinned
        if (active) {
            val p = controller.body.pos
            val dx = colossus.position.x - p.x
            val dz = colossus.position.z - p.z
            val d = hypot(dx, dz)
            val far = smoothstep(22f, 44f, d)
            if (far > 0f) {
                val tx = dx / d
                val tz = dz / d
                val facing = smoothstep(0.45f, 0.96f, sin(controller.facingYaw) * tx + cos(controller.facingYaw) * tz)
                val v = controller.motion.moveVel
                val speed = hypot(v.x, v.z)
                val toward = v.x * tx + v.z * tz
                val moving = (toward / 2.6f).coerceIn(0f, 1f)
                val heading = facing * (0.38f + 0.62f * moving)
                val running = if (speed > 0.5f) smoothstep(0.45f, 0.94f, toward / speed) * moving else 0f
                want = max(heading, running * 0.92f) * far
            }
        }
        resonance += (want - resonance) * min(1f, (if (want > resonance) 3.4f else 2.6f) * dt)
        rogue.resonance = resonance
        if (resonance > 0.2f && rogue.swordVisible && MathUtils.randomBoolean((dt * 45f * resonance).coerceAtMost(1f))) {
            rogue.getBladeSegment(bladeA, bladeB)
            tmpV.set(bladeA).lerp(bladeB, MathUtils.random())
            fx.particles.emit(
                SoftParticles.GLOW, tmpV, MathUtils.random(-0.2f, 0.2f), MathUtils.random(0.3f, 0.8f), MathUtils.random(-0.2f, 0.2f),
                MathUtils.random(0.3f, 0.6f), 0.07f + 0.05f * resonance, 0.01f, 0x7cf4ff, 0.8f * resonance, -0.5f, 1.5f, 1.3f,
            )
        }
    }

    private fun smoothstep(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun clampToArena() {
        val p = controller.body.pos
        val dx = p.x - Terrain.ARENA_X
        val dz = p.z - Terrain.ARENA_Z
        val d = hypot(dx, dz)
        if (d > ARENA_LIMIT && !controller.isFlying && !controller.pinned) {
            p.x = Terrain.ARENA_X + dx / d * ARENA_LIMIT
            p.z = Terrain.ARENA_Z + dz / d * ARENA_LIMIT
            rogue.root.position.set(p)
        }
    }

    private fun updateCamera(dt: Float) {
        debugCam?.let {
            yaw = it[0]; pitch = it[1]; dist = it[2]
            if (it.size > 3) camTarget.set(it[3], it[4], it[5])
            val hd = cos(pitch) * dist
            camera.position.set(camTarget.x + sin(yaw) * hd, camTarget.y + sin(pitch) * dist, camTarget.z + cos(yaw) * hd)
            camera.lookAt(camTarget)
            camera.up.set(Vector3.Y)
            camera.update()
            return
        }
        val p = controller.body.pos
        if (stage == Stage.AWAKENING) {
            awakeningCamera(p)
            return
        }
        if (stage != Stage.FIGHT) {
            val k = 1f - exp(-10f * dt)
            camTarget.x = MathUtils.lerp(camTarget.x, p.x, k)
            camTarget.y = MathUtils.lerp(camTarget.y, p.y + 1.35f, k)
            camTarget.z = MathUtils.lerp(camTarget.z, p.z, k)
            introT = (introT + dt).coerceAtMost(INTRO_TIME)
            val ie = (introT / INTRO_TIME).let { it * it * (3f - 2f * it) }
            val effDist = MathUtils.lerp(15f, dist, ie)
            val effPitch = MathUtils.lerp(-0.04f, pitch, ie)
            fov = MathUtils.lerp(fov, MathUtils.lerp(34f, 46f, ie), 1f - exp(-3f * dt))
            camera.fieldOfView = fov
            val hd = cos(effPitch) * effDist
            camera.position.set(camTarget.x + sin(yaw) * hd, camTarget.y + sin(effPitch) * effDist, camTarget.z + cos(yaw) * hd)
            val floorY = Terrain.height(camera.position.x, camera.position.z) + 0.6f
            if (camera.position.y < floorY) camera.position.y = floorY
            camera.lookAt(camTarget)
            camera.up.set(Vector3.Y)
            camera.update()
            return
        }
        if (fight.phase == ColossusFight.Phase.VICTORY) {
            victoryCamera(p)
            return
        }
        val tgt = controller.target
        val phase = fight.phase
        val scripted = controller.isFlying || controller.pinned
        var wantFov = 46f
        if (tgt != null) {
            val orbs = phase == ColossusFight.Phase.ORBS || phase == ColossusFight.Phase.INTRO
            val blend = if (orbs) 0.12f else 0.3f
            wantFov = if (orbs) 64f else 56f
            val targetYaw = atan2(p.x - tgt.pos.x, p.z - tgt.pos.z)
            var diff = targetYaw - yaw
            while (diff > PI) diff -= MathUtils.PI2
            while (diff < -PI) diff += MathUtils.PI2
            val k = 1f - exp(-6f * dt)
            yaw += diff * k
            pitch = MathUtils.lerp(pitch, if (orbs) 0.2f else 0.3f, k)
            dist = MathUtils.lerp(dist, if (orbs) 10.5f else 12f, 1f - exp(-3f * dt))
            val k2 = 1f - exp(-10f * dt)
            camTarget.x = MathUtils.lerp(camTarget.x, p.x, k2)
            camTarget.y = MathUtils.lerp(camTarget.y, p.y + 1.35f, k2)
            camTarget.z = MathUtils.lerp(camTarget.z, p.z, k2)
            lookPoint.set(
                camTarget.x + (tgt.pos.x - camTarget.x) * blend,
                camTarget.y + (tgt.pos.y - camTarget.y) * blend,
                camTarget.z + (tgt.pos.z - camTarget.z) * blend,
            )
        } else {
            val k = 1f - exp(-10f * dt)
            camTarget.x = MathUtils.lerp(camTarget.x, p.x, k)
            camTarget.y = MathUtils.lerp(camTarget.y, p.y + 1.25f, k)
            camTarget.z = MathUtils.lerp(camTarget.z, p.z, k)
            lookPoint.set(camTarget)
            lookUp = 0f
            if (!scripted && phase != ColossusFight.Phase.VICTORY) {
                lookUp = (max(0f, -pitch) / 0.6f).coerceIn(0f, 1f)
                wantFov = MathUtils.lerp(56f, 72f, lookUp)
            }
            if (scripted || phase == ColossusFight.Phase.VICTORY) {
                dist = MathUtils.lerp(dist, 13f, 1f - exp(-2f * dt))
                pitch = MathUtils.lerp(pitch, 0.16f, 1f - exp(-2f * dt))
                wantFov = 54f
            } else if (phase == ColossusFight.Phase.KNEEL || phase == ColossusFight.Phase.STAGGER) {
                dist = MathUtils.lerp(dist, 15f, 1f - exp(-2f * dt))
                pitch = MathUtils.lerp(pitch, 0.26f, 1f - exp(-2f * dt))
                wantFov = 58f
            }
        }
        fov = MathUtils.lerp(fov, wantFov, 1f - exp(-3f * dt))
        camera.fieldOfView = fov
        val camPitch = max(pitch, -0.05f)
        val hDist = cos(camPitch) * dist
        camera.position.set(
            camTarget.x + sin(yaw) * hDist,
            camTarget.y + sin(camPitch) * dist,
            camTarget.z + cos(yaw) * hDist,
        )
        camera.position.y = max(camera.position.y, Terrain.height(camera.position.x, camera.position.z) + 0.8f)
        if (lookUp > 0f) tiltLookUp(camera.position, lookPoint, MathUtils.degreesToRadians * (fov * 0.5f - 7f) * lookUp)
        camera.lookAt(lookPoint)
        camera.up.set(Vector3.Y)
        camera.update()
    }

    /** The old finale: hero shot at the crown, wait at the landing spot, then watch the collapse from behind. */
    private fun victoryCamera(p: Vector3) {
        val c = colossus.position
        val land = fight.leapLand
        when (fight.victoryStep) {
            0 -> {
                val u = (fight.phaseTime / ColossusFight.LEAP_AT).coerceIn(0f, 1f)
                val e = u * u * (3f - 2f * u)
                colossus.weakPointWorldPos(tmpV)
                val ang = colossus.heading + 0.65f - e * 0.45f
                val d = 24f + e * 4f
                tmpCamPos.set(tmpV.x + sin(ang) * d, tmpV.y + 6f + e * 2f, tmpV.z + cos(ang) * d)
                cineLook.set(tmpV.x, tmpV.y + 1.8f, tmpV.z)
                fov = 50f + e * 4f
            }
            else -> {
                val ax = land.x - c.x
                val az = land.z - c.z
                val al = max(hypot(ax, az), 1f)
                val awayX = ax / al
                val awayZ = az / al
                if (fight.victoryStep == 1) {
                    val e = fight.leapU * fight.leapU * (3f - 2f * fight.leapU)
                    tmpCamPos.set(
                        land.x + awayX * (12.5f - e * 1.5f) - awayZ * (4.4f - e * 1.2f),
                        land.y + 2.8f + (1f - e),
                        land.z + awayZ * (12.5f - e * 1.5f) + awayX * (4.4f - e * 1.2f),
                    )
                    cineLook.set(
                        MathUtils.lerp(p.x, c.x, e * 0.42f),
                        MathUtils.lerp(p.y + 0.6f, (c.y + 24f) * 0.58f, e * 0.48f),
                        MathUtils.lerp(p.z, c.z, e * 0.42f),
                    )
                    fov = 56f + e * 3f
                } else {
                    val u = fight.collapseU
                    val e = u * u * (3f - 2f * u)
                    tmpCamPos.set(
                        land.x + awayX * (13.5f + e * 7.5f) - awayZ * (3.6f - e * 0.8f),
                        land.y + 3.4f + e * 3.8f,
                        land.z + awayZ * (13.5f + e * 7.5f) + awayX * (3.6f - e * 0.8f),
                    )
                    cineLook.set(MathUtils.lerp(land.x, c.x, 0.78f), c.y + 5f + 11f * e, MathUtils.lerp(land.z, c.z, 0.78f))
                    fov = 59f + e * 4f
                }
            }
        }
        camera.fieldOfView = fov
        camera.position.set(tmpCamPos)
        camera.position.y = max(camera.position.y, Terrain.height(tmpCamPos.x, tmpCamPos.z) + 1.2f)
        camera.lookAt(cineLook)
        camera.up.set(Vector3.Y)
        camera.update()
    }

    /** Raises the view from [pos] toward [look] by [angle], keeping the player inside the bottom of the frame. */
    private fun tiltLookUp(pos: Vector3, look: Vector3, angle: Float) {
        tmpV.set(look).sub(pos)
        val len = tmpV.len()
        val hl = hypot(tmpV.x, tmpV.z)
        if (hl < 1e-3f) return
        val e = atan2(tmpV.y, hl) + angle
        look.set(
            pos.x + tmpV.x / hl * cos(e) * len,
            pos.y + sin(e) * len,
            pos.z + tmpV.z / hl * cos(e) * len,
        )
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

        shapes.projectionMatrix = uiCam.combined
        collectBadges(w, h)
        shapes.begin(ShapeRenderer.ShapeType.Filled)
        val fighting = stage == Stage.FIGHT
        val pulse = 0.85f + 0.15f * sin(time * 5.2f)
        for (i in 0 until badgeCount) {
            val bx = badges[i * BADGE_STRIDE]
            val by = badges[i * BADGE_STRIDE + 1]
            val on = badges[i * BADGE_STRIDE + 2] > 0.5f
            val sz = if (on) 34f else 24f
            val a = if (on) 0.98f else 0.6f
            shapes.color = Color(1f, 0.72f * pulse, 0.25f, a)
            shapes.rect(bx - sz * 0.5f, by, sz, sz)
            shapes.color = Color(0.16f, 0.09f, 0.05f, 0.94f * a)
            shapes.rect(bx - sz * 0.5f + 2.5f, by + 2.5f, sz - 5f, sz - 5f)
            if (badges[i * BADGE_STRIDE + 3] > 0.5f) drawPadlock(bx, by + sz * 0.5f, sz, Color(1f, 0.72f * pulse, 0.25f, a))
        }
        if (fighting) {
            for (i in 0 until ColossusFight.MAX_HEARTS) {
                drawHeart(24f + i * 38f + 12f, h - 34f, 13f, i < fight.hearts)
            }
        }

        val tgt = controller.target
        if (fighting && tgt != null && !fight.inputLocked) {
            tmpV.set(tgt.pos.x, tgt.pos.y + 1.6f + sin(time * 5f) * 0.06f, tgt.pos.z)
            camera.project(tmpV)
            if (tmpV.z in 0f..1f) {
                shapes.color = Color(1f, 0.85f, 0.25f, 1f)
                shapes.triangle(tmpV.x - 13f, tmpV.y + 16f, tmpV.x + 13f, tmpV.y + 16f, tmpV.x, tmpV.y)
            }
        }

        if (fighting) drawStatusBars(w, h)

        if (flash > 0.01f) {
            val white = !fighting || fight.phase == ColossusFight.Phase.VICTORY
            shapes.color = if (white) Color(1f, 0.96f, 0.85f, flash * 0.6f) else Color(0.9f, 0.1f, 0.05f, flash * 0.35f)
            shapes.rect(0f, 0f, w, h)
        }
        if (fighting && fight.phase == ColossusFight.Phase.DEFEAT) {
            shapes.color = Color(0.04f, 0.02f, 0.02f, (fight.phaseTime / 1.6f).coerceIn(0f, 0.85f))
            shapes.rect(0f, 0f, w, h)
        }
        shapes.end()

        batch.projectionMatrix = uiCam.combined
        batch.begin()
        font.color = Color(0.95f, 0.90f, 0.80f, 1f)
        font.data.setScale(0.92f)
        for (i in 0 until badgeCount) {
            if (badges[i * BADGE_STRIDE + 3] > 0.5f) continue
            val on = badges[i * BADGE_STRIDE + 2] > 0.5f
            font.data.setScale(if (on) 1.5f else 1.05f)
            font.color = Color(1f, 0.93f, 0.78f, if (on) 1f else 0.7f)
            glyphLayout.setText(font, "E")
            val sz = if (on) 34f else 24f
            font.draw(batch, "E", badges[i * BADGE_STRIDE] - glyphLayout.width * 0.5f, badges[i * BADGE_STRIDE + 1] + sz * 0.5f + glyphLayout.height * 0.5f)
        }
        batch.end()
    }

    private val badges = FloatArray(16 * BADGE_STRIDE)
    private var badgeCount = 0

    private fun addBadge(pos: Vector3, active: Boolean, w: Float, h: Float, locked: Boolean = false) {
        if (badgeCount >= 16) return
        tmpV.set(pos)
        camera.project(tmpV)
        if (tmpV.z !in 0f..1f || tmpV.x < 30f || tmpV.x > w - 30f || tmpV.y < 40f || tmpV.y > h - 40f) return
        badges[badgeCount * BADGE_STRIDE] = tmpV.x
        badges[badgeCount * BADGE_STRIDE + 1] = tmpV.y
        badges[badgeCount * BADGE_STRIDE + 2] = if (active) 1f else 0f
        badges[badgeCount * BADGE_STRIDE + 3] = if (locked) 1f else 0f
        badgeCount++
    }

    /** Blocky padlock (shackle + body + keyhole) centred at (cx, cy) inside a badge of side [sz]. */
    private fun drawPadlock(cx: Float, cy: Float, sz: Float, c: Color) {
        val u = sz / 34f
        shapes.color = c
        shapes.rect(cx - 8f * u, cy - 1f * u, 3f * u, 8f * u)
        shapes.rect(cx + 5f * u, cy - 1f * u, 3f * u, 8f * u)
        shapes.rect(cx - 8f * u, cy + 7f * u, 16f * u, 3f * u)
        shapes.rect(cx - 10f * u, cy - 11f * u, 20f * u, 12f * u)
        shapes.color = Color(0.16f, 0.09f, 0.05f, c.a)
        shapes.rect(cx - 1.5f * u, cy - 8f * u, 3f * u, 6f * u)
    }

    private fun collectBadges(w: Float, h: Float) {
        badgeCount = 0
        when (stage) {
            Stage.PUZZLES -> puzzle.forEachPrompt(controller.body.pos) { pos, on, locked -> addBadge(pos, on, w, h, locked) }
            Stage.FIGHT -> fight.harpoonPrompt()?.let { addBadge(it, fight.canActivate, w, h) }
            Stage.AWAKENING -> Unit
        }
    }

    private fun drawStatusBars(w: Float, h: Float) {
        val barW = 300f
        val x = (w - barW) * 0.5f
        val y = h - 62f
        when (fight.phase) {
            ColossusFight.Phase.KNEEL -> {
                shapes.color = Color(0.11f, 0.098f, 0.09f, 0.78f)
                shapes.rect(x - 3f, y - 7f, barW + 6f, 14f)
                shapes.color = Color(0.42f, 0.94f, 1f, 1f)
                shapes.rect(x, y - 4f, barW * fight.kneelFraction, 8f)
            }
            else -> Unit
        }
    }

    private fun drawHeart(cx: Float, cy: Float, r: Float, full: Boolean) {
        shapes.color = if (full) Color(0.88f, 0.16f, 0.14f, 1f) else Color(0.16f, 0.14f, 0.13f, 0.8f)
        shapes.circle(cx - r * 0.5f, cy + r * 0.25f, r * 0.58f, 16)
        shapes.circle(cx + r * 0.5f, cy + r * 0.25f, r * 0.58f, 16)
        shapes.triangle(cx - r * 1.04f, cy + r * 0.05f, cx + r * 1.04f, cy + r * 0.05f, cx, cy - r * 1.05f)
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
        fx.dispose()
        ground.dispose()
        bloom.dispose()
        sky.dispose()
        mountains.dispose()
        particles.dispose()
        colossusRenderer.dispose()
        colossusShadow.dispose()
        shapes.dispose()
        batch.dispose()
        font.dispose()
        shapeShader.dispose()
        batchShader.dispose()
    }

    companion object {
        const val SWARM_SIZE = 5
        const val FIGHT_CLEAR_ALTAR = 12f
        const val FIGHT_CLEAR_PATH = 18f
        const val BADGE_STRIDE = 4
        const val CULL_DISTANCE = 118f
        const val INTRO_TIME = 5f
        const val HEAVE_START = 0.9f
        const val BLADE_FREE = 2.02f
        const val PULL_END = 2.85f
        const val FLIGHT_END = PULL_END + 2.95f
        const val ASSEMBLE = 4.45f
        const val STAND_OFFSET = 0.62f
        const val FIGHT_PITCH = -0.35f
        const val FIGHT_DIST = 12f
        const val CORE_HEIGHT = 44f
        const val ARENA_LIMIT = 150f

        private const val UI_SHAPE_VERT = """
in vec4 a_position;
in vec4 a_color;
uniform mat4 u_projModelView;
out vec4 v_color;
void main() {
    v_color = a_color;
    gl_Position = u_projModelView * a_position;
}
"""
        private const val UI_SHAPE_FRAG = """
in vec4 v_color;
out vec4 fragColor;
void main() {
    fragColor = v_color;
}
"""
        private const val UI_BATCH_VERT = """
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
        private const val UI_BATCH_FRAG = """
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
