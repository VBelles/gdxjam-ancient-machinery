package jam.colossusawake.game

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.OrthographicCamera
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.PixmapIO
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.graphics.glutils.ShapeRenderer
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Align
import com.badlogic.gdx.utils.BufferUtils
import com.badlogic.gdx.utils.ScreenUtils
import jam.colossusawake.colossus.Colossus
import jam.colossusawake.render.Atmosphere
import jam.colossusawake.render.AtmosphereParticlesRenderer
import jam.colossusawake.render.ColossusRenderer
import jam.colossusawake.render.SkyRenderer
import jam.colossusawake.render.ColossusShadow
import jam.colossusawake.render.shader
import jam.colossusawake.world.Terrain
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The game: opening sanctuary puzzles, the sword altar and the Colossus fight, over an
 * endless lit desert. Debug keys: 1 = start of the puzzles, 2 = puzzles solved at the altar, 3 = the fight.
 */
class ColossusAwake(
    private val snapPath: String? = null,
    private val debugCam: FloatArray? = null,
    private val startStage: Int = 0,
    private val startPhase: String? = null,
    private val startCommands: String? = null,
    private val startAt: FloatArray? = null,
    private val snapTime: Float = 0f,
    touchScreen: Boolean = false,
    private val softwareRenderer: () -> Boolean = { false },
) : ApplicationAdapter() {

    private val touch = if (touchScreen) TouchControls() else null

    private enum class Stage { TITLE, PUZZLES, AWAKENING, FIGHT, ENDING }

    private lateinit var camera: PerspectiveCamera
    private lateinit var renderCtx: RenderContext
    private lateinit var structures: Structures
    private lateinit var rogue: RogueCharacter
    private lateinit var sceneRoot: SceneNode
    private val world = CollisionWorld()
    private lateinit var controller: PlayerController

    private lateinit var colossus: Colossus
    private lateinit var colossusRenderer: ColossusRenderer
    private lateinit var fx: FightFx
    private lateinit var fight: ColossusFight
    private lateinit var puzzle: PuzzleWorld
    private lateinit var decor: DecorField
    private lateinit var coreNode: AltarSpirit
    private var seal = 1f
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
    private lateinit var bloom: Bloom
    private lateinit var decorSmall: DecorField
    private lateinit var ground: InfiniteGround
    private lateinit var sky: SkyRenderer
    private lateinit var mountains: DistantMountains
    private lateinit var particles: AtmosphereParticlesRenderer
    private lateinit var harpoon: SceneNode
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
    private lateinit var ui: Ui
    private lateinit var menu: Menu
    private lateinit var console: DebugConsole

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
    private var realTime = 0f
    private var frames = 0
    private var snapped = false
    private var lastPhase = ColossusFight.Phase.INTRO

    private val enemyHitDir = Vector3()
    private val tmpCamDir = Vector3()
    private val tmpShadowCenter = Vector3()
    private val tmpV = Vector3()
    private var lookUp = 0f
    private val farBakeCenter = Vector3()
    private var farShadowDirty = true
    private val lookPoint = Vector3()
    private val sunOffset = Vector3(0f, 0.42f, -0.9f).nor().scl(70f)

    override fun create() {
        com.badlogic.gdx.graphics.glutils.ShaderProgram.pedantic = false
        Terrain.flatHeight = null
        Atmosphere.lightDir.set(sunOffset).nor()
        Atmosphere.fog.set(0xe4 / 255f, 0xd9 / 255f, 0xc8 / 255f, 1f)

        camera = PerspectiveCamera(fov, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat()).apply {
            near = 0.3f
            far = HORIZON_FAR
        }
        colossus = Colossus(seed = 7L)
        Settings.load()
        if (softwareRenderer()) softwareNotice = 12f
        renderCtx = RenderContext(ColossusShadow(colossus))
        structures = Structures()
        rogue = RogueCharacter()
        fx = FightFx()
        ground = InfiniteGround(HORIZON_STRETCH)
        bloom = Bloom()
        sky = SkyRenderer(displayOutput = true)
        mountains = DistantMountains()
        particles = AtmosphereParticlesRenderer().also { it.mistAlpha = 0.4f }

        puzzle = PuzzleWorld(structures, fx)
        puzzle.onLayoutChanged = { farShadowDirty = true }
        puzzle.onEvent = { puzzleBanner = it; puzzleBannerTime = 3.2f }
        puzzle.onShatter = { p ->
            fx.shatter(p, 24, WARDEN_SHARDS, 7f, 0.3f)
            fx.burst(p, 4f, 0.6f, 0xff7a30)
            shake = max(shake, 0.3f)
        }
        decor = DecorField(structures, ::decorReserved, cell = 30f, distance = 210f, density = 0.62f)
        decorSmall = DecorField(structures, ::decorReserved, DecorField.SMALL, cell = 11f, distance = 110f, density = 0.72f, salt = 17)

        harpoon = structures.buildStructure("solar_harpoon") ?: error("solar_harpoon")
        harpoon.visible = false
        rigs = List(SWARM_SIZE) { structures.buildSentinelRig().also { r -> r.root.visible = false } }
        sceneRoot = SceneNode().apply {
            add(fx.root)
            add(puzzle.root)
            add(harpoon)
            for (r in rigs) add(r.root)
            add(rogue.root)
            add(rogue.worldEffectsRoot)
        }

        coreNode = AltarSpirit(structures)
        sceneRoot.add(coreNode)
        colossusRenderer = ColossusRenderer(colossus, displayOutput = true)

        if (snapPath == null) Audio.load()
        controller = PlayerController(rogue, world)
        world.useTerrain = true
        when (startStage) {
            4 -> { enterStage2(); beginAwakening() }
            3 -> enterStage3()
            2 -> enterStage2()
            1 -> enterStage1()
            else -> titleScene()
        }
        startAt?.let { controller.place(it[0], Terrain.height(it[0], it[1]) + (if (it.size > 2) it[2] else 0f), it[1], 0f) }
        startPhase?.let { if (stage == Stage.FIGHT) fight.debugSkip(it) }
        decor.update(controller.body.pos)
        decorSmall.update(controller.body.pos)
        updateCulling()
        structures.prepareDrawLists(sceneRoot, renderCtx)
        rebuildCollisions()

        uiCam = OrthographicCamera()
        shapeShader = shader(UI_SHAPE_VERT, UI_SHAPE_FRAG)
        batchShader = shader(UI_BATCH_VERT, UI_BATCH_FRAG)
        shapes = ShapeRenderer(512, shapeShader)
        batch = SpriteBatch(256, batchShader)
        ui = Ui(shapes, batch)
        menu = Menu(ui, menuHost, touch != null)
        if (stage == Stage.TITLE) menu.open(Menu.Screen.TITLE)
        console = DebugConsole(ui).also(::registerCommands)
        startCommands?.split(';')?.forEach { console.run(it) }

        Gdx.input.inputProcessor = object : InputAdapter() {
            private fun look(): Boolean {
                if (!Gdx.input.isCursorCatched || menu.active) return false
                val speed = Settings.cameraSpeed
                val flip = if (Settings.invertY) -1f else 1f
                yaw -= Gdx.input.deltaX * MOUSE_YAW * speed
                pitch = MathUtils.clamp(pitch + Gdx.input.deltaY * MOUSE_PITCH * speed * flip, if (stage == Stage.FIGHT) -0.6f else 0.04f, (PI * 0.48).toFloat())
                return true
            }

            override fun mouseMoved(screenX: Int, screenY: Int): Boolean = menu.pointerMoved(screenX, screenY) || look()

            override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
                val t = touch ?: return look()
                t.touchDragged(screenX.toFloat(), (Gdx.graphics.height - screenY).toFloat(), pointer)
                return true
            }

            override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                Audio.unlock()
                if (menu.pointerDown(screenX, screenY)) return true
                if (touch != null) {
                    val sw = Gdx.graphics.width.toFloat()
                    val sh = Gdx.graphics.height.toFloat()
                    touch.touchDown(screenX.toFloat(), sh - screenY, pointer, sw, sh)
                    return true
                }
                if (wantsCursorCaught() && !Gdx.input.isCursorCatched) {
                    catchCursor(true)
                    return true
                }
                when (button) {
                    Input.Buttons.RIGHT -> lockHeld = true
                    Input.Buttons.LEFT -> attack()
                }
                return true
            }

            override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                touch?.touchUp(pointer)
                if (button == Input.Buttons.RIGHT) lockHeld = false
                return true
            }

            override fun scrolled(amountX: Float, amountY: Float): Boolean {
                dist = MathUtils.clamp(dist * (1f + amountY * 0.1f), 2.2f, 60f)
                return true
            }

            override fun keyTyped(character: Char): Boolean = console.keyTyped(character)

            override fun keyDown(keycode: Int): Boolean {
                Audio.unlock()
                if (console.keyDown(keycode)) return true
                if (keycode == Input.Keys.F2) { toggleProfiler(); return true }
                if (keycode == Input.Keys.M) { Audio.toggleMute(); return true }
                if (menu.keyDown(keycode)) return true
                when (keycode) {
                    Input.Keys.ESCAPE, Input.Keys.P -> if (canPause()) menu.open(Menu.Screen.PAUSE)
                    Input.Keys.SPACE -> jump()
                    Input.Keys.E -> interact()
                    Input.Keys.Q, Input.Keys.TAB -> lockToggled = !lockToggled
                    Input.Keys.R -> if (stage == Stage.FIGHT) fight.restart()
                    else -> return false
                }
                return true
            }
        }
    }

    private var cursorWasCaught = false

    private fun wantsCursorCaught(): Boolean = snapPath == null && touch == null && !menu.active && (stage == Stage.PUZZLES || stage == Stage.FIGHT)

    private fun catchCursor(on: Boolean) {
        try { Gdx.input.setCursorCatched(on) } catch (_: Throwable) {}
    }

    /** Keeps the cursor captured during play and free in menus. A browser can drop the capture (Esc) on its own and
     *  only grants it again on a click, so losing it there pauses the game. */
    private fun updateCursor() {
        val want = wantsCursorCaught()
        val caught = Gdx.input.isCursorCatched
        if (want && cursorWasCaught && !caught && Gdx.app.type == com.badlogic.gdx.Application.ApplicationType.WebGL) {
            if (canPause()) menu.open(Menu.Screen.PAUSE)
        } else if (want && !caught && Gdx.app.type != com.badlogic.gdx.Application.ApplicationType.WebGL) catchCursor(true)
        else if (!want && caught) catchCursor(false)
        cursorWasCaught = Gdx.input.isCursorCatched
    }

    /** The desert theme falls silent once the sword is unsealed, so the Colossus rises in a hush. */
    private var altarOpen = false
    private var padLock = false

    private var profiler: FrameProfiler? = null

    private fun toggleProfiler(): String {
        val active = profiler
        if (active == null) {
            profiler = FrameProfiler().also { it.enable() }
            return "Profiler on"
        }
        active.disable()
        profiler = null
        return "Profiler off"
    }

    private fun registerCommands(c: DebugConsole) {
        c.command("perf", "") { toggleProfiler() }
        fun toFight() { if (stage != Stage.FIGHT) enterStage3() }
        c.command("title", "") { menu.close(); enterTitle(); "title screen" }
        c.command("puzzles", "") { menu.close(); enterStage1(); "puzzles reset" }
        c.command("sword", "") { menu.close(); enterStage2(); "puzzles solved, at the sword" }
        c.command("awaken", "") { menu.close(); enterStage2(); beginAwakening(); "awakening" }
        c.command("fight", "") { menu.close(); enterStage3(); "fight from the start" }
        for (p in listOf("swarm", "harpoon", "kneel", "reel", "victory", "defeat")) {
            c.command(p, "") { menu.close(); toFight(); fight.debugSkip(p); "fight: $p" }
        }
        c.command("ending", "") {
            menu.close(); toFight()
            colossusRenderer.captureCollapsePose()
            beginEnding()
            "ending"
        }
        c.command("solve", "") {
            if (stage != Stage.PUZZLES) return@command "only in the puzzles"
            puzzle.solveAll(); "all wings solved"
        }
        c.command("reset", "") {
            if (stage != Stage.PUZZLES) return@command "only in the puzzles"
            puzzle.resetAll(); "puzzles reset"
        }
        c.command("kill", "") {
            when (stage) {
                Stage.FIGHT -> "${fight.debugKillNear(controller.body.pos, KILL_RANGE)} sentinels shattered"
                Stage.PUZZLES -> if (puzzle.debugKillWarden()) "warden shattered" else "no warden left"
                else -> "nothing to kill here"
            }
        }
        c.command("heal", "") { fight.debugHeal(); "crystals restored" }
        c.command("tp", "<east|west|north|hub|altar>") { args ->
            if (stage != Stage.PUZZLES) return@command "only in the puzzles"
            val x = PuzzleWorld.HUB_X
            val z = PuzzleWorld.SANCT_Z
            val (tx, tz) = when (args.firstOrNull()) {
                "east" -> x + 46f to z
                "west" -> x - 46f to z
                "north" -> x to z - 44f
                "hub" -> x to z + 8f
                "altar" -> puzzle.courtFront.x to puzzle.courtFront.z
                else -> return@command "tp east | west | north | hub | altar"
            }
            controller.place(tx, Terrain.height(tx, tz), tz, controller.facingYaw)
            "teleported"
        }
        c.command("nomenu", "") { menu.close(); "menu hidden" }
        c.command("cover", "") { menu.close(); coverShot = true; "store cover" }
        c.command("mute", "") { Audio.toggleMute(); if (Audio.muted) "muted" else "sound on" }
    }
    private var stickX = 0
    private var stickY = 0

    /** Xbox layout: left stick moves, right stick looks, A jump / confirm, X attack, Y or B interact / grab (B backs out of
     *  menus), LT holds lock-on, RB toggles it, RT or a stick click sprints, Start / View open the menu. */
    private fun padInput(dt: Float) {
        Gamepad.poll()
        padLock = false
        if (!Gamepad.connected) return
        val keys = Gdx.input.inputProcessor ?: return
        val inMenu = menu.active
        fun tap(button: Int, key: Int) { if (Gamepad.pressed(button)) keys.keyDown(key) }
        tap(Gamepad.A, if (inMenu) Input.Keys.ENTER else Input.Keys.SPACE)
        tap(Gamepad.B, if (inMenu) Input.Keys.ESCAPE else Input.Keys.E)
        tap(Gamepad.START, if (inMenu) Input.Keys.ESCAPE else Input.Keys.P)
        tap(Gamepad.BACK, if (inMenu) Input.Keys.ESCAPE else Input.Keys.P)
        if (inMenu) {
            tap(Gamepad.UP, Input.Keys.UP)
            tap(Gamepad.DOWN, Input.Keys.DOWN)
            tap(Gamepad.LEFT, Input.Keys.LEFT)
            tap(Gamepad.RIGHT, Input.Keys.RIGHT)
            val sx = stickStep(Gamepad.raw[Gamepad.LX], stickX)
            val sy = stickStep(Gamepad.raw[Gamepad.LY], stickY)
            if (sx != stickX && sx != 0) keys.keyDown(if (sx < 0) Input.Keys.LEFT else Input.Keys.RIGHT)
            if (sy != stickY && sy != 0) keys.keyDown(if (sy < 0) Input.Keys.UP else Input.Keys.DOWN)
            stickX = sx
            stickY = sy
            return
        }
        tap(Gamepad.Y, Input.Keys.E)
        tap(Gamepad.RB, Input.Keys.Q)
        if (Gamepad.pressed(Gamepad.X)) attack()
        padLock = Gamepad.trigger(Gamepad.LT)
        if (debugCam == null && !inputLocked()) {
            val speed = Settings.cameraSpeed
            val flip = if (Settings.invertY) -1f else 1f
            yaw -= Gamepad.axis(Gamepad.RX) * PAD_YAW * speed * dt
            pitch = MathUtils.clamp(pitch + Gamepad.axis(Gamepad.RY) * PAD_PITCH * speed * flip * dt, if (stage == Stage.FIGHT) -0.6f else 0.04f, (PI * 0.48).toFloat())
        }
    }

    /** -1 / 0 / 1 with hysteresis, so one flick of the stick moves the menu selection once. */
    private fun stickStep(v: Float, last: Int): Int = when {
        v < -0.6f -> -1
        v > 0.6f -> 1
        abs(v) < 0.35f -> 0
        else -> last
    }

    private fun inputLocked(): Boolean = menu.active || console.open || when (stage) {
        Stage.FIGHT -> fight.inputLocked
        Stage.AWAKENING, Stage.TITLE, Stage.ENDING -> true
        Stage.PUZZLES -> false
    }

    private fun canPause(): Boolean = stage == Stage.PUZZLES || stage == Stage.AWAKENING ||
        (stage == Stage.FIGHT && fight.phase != ColossusFight.Phase.DEFEAT && fight.phase != ColossusFight.Phase.VICTORY)

    private val menuHost = object : Menu.Host {
        override val canContinue: Boolean get() = Settings.checkpoint >= 2
        override val canQuit: Boolean get() = Gdx.app.type == com.badlogic.gdx.Application.ApplicationType.Desktop
        override fun onContinue() {
            menu.close()
            if (Settings.checkpoint >= 3) enterStage3() else enterStage2()
        }
        override fun onNewGame() {
            menu.close()
            Settings.reachCheckpoint(0)
            enterStage1()
        }
        override fun onResume() = Unit
        override fun onRetry() {
            fight.restart()
            lastPhase = fight.phase
            Audio.music(Audio.Track.COLOSSUS)
        }
        override fun onExitToMenu() = enterTitle()
        override fun onQuit() = Gdx.app.exit()
        override fun onSettingsChanged() = Unit
    }

    private fun attack() {
        if (hasSword && !inputLocked()) controller.tryAttack()
    }

    private fun jump() {
        if (puzzle.holding) puzzle.release() else if (!inputLocked()) controller.requestJump()
    }

    private fun touchInput(dt: Float) {
        val t = touch ?: return
        if ((stage != Stage.PUZZLES && stage != Stage.FIGHT) || menu.active || console.open) {
            t.releaseAll()
            return
        }
        t.attack.enabled = hasSword
        t.lock.enabled = stage == Stage.FIGHT
        if (t.consume(t.pause)) {
            t.releaseAll()
            if (canPause()) menu.open(Menu.Screen.PAUSE)
            return
        }
        if (t.consume(t.jump)) jump()
        if (t.consume(t.interact)) interact()
        if (t.consume(t.attack)) attack()
        if (t.consume(t.lock)) lockToggled = !lockToggled
        if (debugCam == null && !inputLocked()) {
            val speed = Settings.cameraSpeed
            val flip = if (Settings.invertY) -1f else 1f
            yaw -= t.lookX() * TOUCH_YAW * speed * dt
            pitch = MathUtils.clamp(pitch - t.lookY() * TOUCH_PITCH * speed * flip * dt, if (stage == Stage.FIGHT) -0.6f else 0.04f, (PI * 0.48).toFloat())
        }
    }

    private fun interact() {
        when (stage) {
            Stage.FIGHT -> fight.interact()
            Stage.PUZZLES -> if (puzzle.interact(controller.body.pos)) beginAwakening()
            else -> Unit
        }
    }

    /**
     * Awakening, after the old cinematic: hero close-up of the blade heaved out of the stone and hoisted overhead,
     * the seal rising from the hilt toward the Colossus, then the titan assembling against the sun while the sanctuary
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
                Audio.play("sword_unsheathe", 0.95f, jitter = 0.02f)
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
                corePt.set(al).add(0f, 4.65f + e * 8f, -e * 6f)
                coreScale = 0.9f + e * 0.7f
            } else {
                corePt.set(al).add(0f, 3.6f + heave * heave * 1.05f, 0f)
                coreScale = 0.38f + heave * heave * 0.52f
            }
            coreFrom.set(corePt)
        } else if (t < FLIGHT_END) {
            if (t - dt < PULL_END) Audio.play("core_launch", 0.9f, jitter = 0.03f)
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
                Audio.play("altar_unseal", 0.8f, pitch = 0.72f, jitter = 0.03f)
                Audio.play("colossus_step", 0.85f, pitch = 0.85f)
                fx.burst(coreTo, 9f, 0.9f, 0xffa040)
                shake = 0.6f
            }
        } else {
            if (t - dt < FLIGHT_END) Audio.play("assembly_rumble", 0.88f, jitter = 0.02f)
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
                    Audio.play("colossus_roar", 0.96f, jitter = 0.03f)
                    shake = 0.85f
                }
            }
            if (t >= FLIGHT_END + ASSEMBLE + 0.75f) {
                enterStage3()
                return
            }
        }
        colossus.corePos.set(corePt)
        coreNode.animate(corePt, time, coreScale, 0f)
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
        Audio.music(null)
        Audio.stopLoops()
        Audio.play("sword_pull_strain", 0.88f, jitter = 0.02f)
    }

    private fun hidePlayerFx() {
        fx.reset()
        harpoon.visible = false
        for (r in rigs) r.root.visible = false
        rogue.root.visible = true
        rogue.worldEffectsRoot.visible = true
        rogue.deathTime = -1f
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
        // The title and puzzles share the same area but have different shadow casters.
        farShadowDirty = true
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
        seal = 1f
        setFightDecor(false)
        hasSword = false
        rogue.swordVisible = false
        lockToggled = false
        controller.place(puzzle.spawn.x, puzzle.spawn.y, puzzle.spawn.z, Math.PI.toFloat())
        yaw = 0f
        camTarget.set(puzzle.spawn).add(0f, 1.25f, 0f)
        puzzleBanner = ""
        puzzleBannerTime = 0f
        Audio.music(Audio.Track.DESERT)
        Audio.stopLoops()
    }

    private fun enterStage2() {
        stage = Stage.PUZZLES
        dormantColossus()
        hidePlayerFx()
        puzzle.resetAll()
        setFightDecor(false)
        puzzle.solveAll()
        seal = 0f
        hasSword = false
        rogue.swordVisible = false
        lockToggled = false
        val c = puzzle.courtFront
        controller.place(c.x, c.y, c.z, Math.PI.toFloat())
        yaw = Math.PI.toFloat()
        camTarget.set(c).add(0f, 1.25f, 0f)
        altarOpen = true
        Audio.music(null)
        Audio.stopLoops()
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
                colossus, controller, rogue, fx, harpoon, world, rigs,
                colossusStart = Vector3(colossusHome),
                playerStart = Vector3(puzzle.altarPos.x, puzzle.altarPos.y + PuzzleWorld.ALTAR_DAIS_Y, puzzle.altarPos.z + STAND_OFFSET),
            )
        }
        stage = Stage.FIGHT
        Settings.reachCheckpoint(3)
        fight.restart()
        lastPhase = fight.phase
        lockToggled = false
        Audio.music(Audio.Track.COLOSSUS)
        val p = controller.body.pos
        yaw = atan2(p.x - colossus.position.x, p.z - colossus.position.z)
        pitch = FIGHT_PITCH
        dist = FIGHT_DIST
        camTarget.set(p).add(0f, 1.25f, 0f)
    }

    private val horizonDir = Vector3()
    private val horizonEye = Vector3()
    private val endingCamPos = Vector3()

    /** The menu backdrop: the hero on the altar dais, back to the camera, the Colossus far out on the horizon. */
    private fun titleScene() {
        stage = Stage.TITLE
        stageTime = 0f
        hidePlayerFx()
        puzzle.resetAll()
        puzzle.markSwordPulled()
        puzzle.foldAway()
        setFightDecor(true)
        hasSword = true
        rogue.swordVisible = true
        rogue.pullPose = -1f
        lockToggled = false
        val al = puzzle.altarPos
        val px = al.x
        val pz = al.z + STAND_OFFSET
        horizonDir.set(colossusHome.x - px, 0f, colossusHome.z - pz).nor().rotateRad(Vector3.Y, HORIZON_TURN)
        placeOnHorizon(px, al.y + PuzzleWorld.ALTAR_DAIS_Y, pz, TITLE_DIST)
        colossus.assembly = 1f
        colossus.eyeGlow = 1f
        colossus.update(0f)
        Audio.music(Audio.Track.DESERT)
        Audio.stopLoops()
    }

    /** How a Colossus [dist] m out along (dx, dz) would sit in view from (x, eye, z): the elevation slope of its feet,
     *  plus a heavy penalty for every bit of sand in front that rises above them. Lower is better. */
    private fun horizonScore(x: Float, eye: Float, z: Float, dx: Float, dz: Float, dist: Float): Float {
        val cx = x + dx * dist
        val cz = z + dz * dist
        val h = Terrain.height(cx, cz)
        var relief = 0f
        var around = 0f
        for (k in 0 until 8) {
            val a = k * MathUtils.PI2 / 8f
            val n = Terrain.height(cx + cos(a) * 16f, cz + sin(a) * 16f)
            relief = max(relief, kotlin.math.abs(n - h))
            around += n / 8f
        }
        val crest = max(0f, h - around)
        val feet = (h - eye) / dist
        var block = -1f
        var r = 30f
        while (r < dist - 25f) {
            block = max(block, (Terrain.height(x + dx * r, z + dz * r) - eye) / r)
            r += 4f
        }
        return feet + max(0f, block - feet + 0.004f) * 20f + (relief + crest * 3f) * 0.004f
    }

    /** Stands the Colossus on the sand [dist] metres out along [horizonDir] turned by [turn]. */
    private fun standOnHorizon(dist: Float, turn: Float = 0f) {
        val c = cos(turn)
        val s = sin(turn)
        val cx = horizonEye.x + (horizonDir.x * c + horizonDir.z * s) * dist
        val cz = horizonEye.z + (-horizonDir.x * s + horizonDir.z * c) * dist
        var y = Terrain.height(cx, cz)
        for (k in 0 until 8) {
            val a = k * MathUtils.PI2 / 8f
            y = min(y, Terrain.height(cx + cos(a) * FOOT_SPREAD, cz + sin(a) * FOOT_SPREAD))
        }
        colossus.groundOffset = 0f
        colossus.position.set(cx, y - FOOT_SINK, cz)
    }

    /** Puts the player at (x, y, z) looking out along [horizonDir], turned up to ~45 degrees toward where a Colossus
     *  [dist] metres away stands low and unhidden, and stands it there facing back. */
    private fun placeOnHorizon(x: Float, y: Float, z: Float, dist: Float) {
        val eye = y + 2f
        var best = 0f
        var bestScore = Float.MAX_VALUE
        for (i in -6..6) {
            val a = i * 0.1f
            val score = horizonScore(x, eye, z, horizonDir.x * cos(a) + horizonDir.z * sin(a), -horizonDir.x * sin(a) + horizonDir.z * cos(a), dist) +
                kotlin.math.abs(a) * 0.01f
            if (score < bestScore) { bestScore = score; best = a }
        }
        horizonDir.rotateRad(Vector3.Y, best)
        controller.place(x, y, z, atan2(horizonDir.x, horizonDir.z))
        standColossusFrom(x, eye, z, dist)
    }

    /** Stands the Colossus [dist] metres out along [horizonDir] from an eye at (x, eye, z). */
    private fun standColossusFrom(x: Float, eye: Float, z: Float, dist: Float) {
        horizonEye.set(x, eye, z)
        colossus.resetEncounter()
        colossus.walking = false
        standOnHorizon(dist)
        val cx = colossus.position.x
        val cz = colossus.position.z
        colossus.heading = atan2(x - cx, z - cz)
        colossus.steerHeading = colossus.heading
        colossus.corePos.set(cx, colossus.position.y + 46f, cz)
        coreNode.visible = false
    }

    private fun enterTitle() {
        titleScene()
        menu.open(Menu.Screen.TITLE)
    }

    /** After the collapse the camera stays put: a whole horde of Colossi walks in from the haze it is already
     *  looking at. Then the credits. */
    private fun beginEnding() {
        val eye = endingCamPos.set(camera.position)
        horizonDir.set(camera.direction.x, 0f, camera.direction.z).nor()
        stage = Stage.ENDING
        stageTime = 0f
        lockToggled = false
        standColossusFrom(eye.x, eye.y, eye.z, ENDING_FAR)
        colossus.assembly = 1f
        colossus.eyeGlow = 0f
        colossus.walking = true
        colossus.gaitScale = ENDING_GAIT
        colossus.steerHeading = colossus.heading
        colossus.update(0f)
        Audio.music(Audio.Track.HORDE, restart = true)
    }

    private fun updateEnding(dt: Float) {
        stageTime += dt
        val t = stageTime
        fun crossed(at: Float) = t - dt < at && t >= at
        val e = ((t - ENDING_EYES) / 1.2f).coerceIn(0f, 1f)
        colossus.eyeGlow = e * e * (3f - 2f * e)
        standOnHorizon(endingDistance())
        if (colossus.justStepped) Audio.play("titan_step", 0.25f + 0.25f * endingEmerge(), pitch = 0.8f, jitter = 0.04f)
        if (crossed(ENDING_EYES)) Audio.play("colossus_roar", 0.45f, pitch = 0.7f, jitter = 0f)
        if (crossed(ENDING_EYES + 0.8f)) Audio.play("colossus_roar", 0.35f, pitch = 0.58f, jitter = 0f)
        if (crossed(ENDING_ROLL)) menu.rollCredits {
            Settings.reachCheckpoint(0)
            enterTitle()
        }
        colossus.update(dt)
    }

    private fun endingDistance() =
        MathUtils.lerp(ENDING_FAR, ENDING_DIST, ((stageTime - ENDING_EMERGE) / (ENDING_ROLL - ENDING_EMERGE)).coerceIn(0f, 1f))

    /** The rubble of the Colossus just slain, still lying where it fell while the horde rises behind it. */
    private fun renderFallen() {
        val haze = colossusRenderer.hazeMix
        val fog = colossusRenderer.fogAmount
        colossusRenderer.hazeMix = 0f
        colossusRenderer.fogAmount = 1f
        colossusRenderer.lowDetail = true
        colossusRenderer.render(camera, time, 0f, 0f, ColossusFight.COLLAPSE_TIME, assembly = 0f)
        colossusRenderer.hazeMix = haze
        colossusRenderer.fogAmount = fog
    }

    /** 0 at the moment the Colossus falls, easing to 1 as the view settles into the far horizon haze. */
    private fun horizonBlend(): Float = when (stage) {
        Stage.TITLE -> 1f
        Stage.ENDING -> smoothstep(0f, ENDING_BLEND, stageTime)
        else -> 0f
    }

    /** The rest of the horde, posed like the lead (same stride) but spread along the skyline behind it. */
    private fun renderHorde() {
        val heading = colossus.heading
        val lead = endingDistance()
        val count = if (Settings.preset == GraphicsQuality.POTATO) 3 else HORDE.size / 2
        for (i in 1 until count) {
            val behind = HORDE[i * 2 + 1]
            val fade = endingFade(behind / 220f)
            if (fade <= 0.005f) continue
            colossusRenderer.alpha = fade
            standOnHorizon(lead + behind, HORDE[i * 2])
            colossus.heading = atan2(horizonEye.x - colossus.position.x, horizonEye.z - colossus.position.z)
            colossus.phaseOffset = i * 2.39f
            colossus.update(0f)
            colossusRenderer.render(camera, time, 0f, 0f)
            colossusRenderer.renderEyeGlow(camera, time)
        }
        colossusRenderer.alpha = 1f
        colossus.heading = heading
        colossus.phaseOffset = 0f
        standOnHorizon(lead)
        colossus.update(0f)
    }

    /** Smooth opacity fade-in for the ending Colossi so their silhouettes emerge gradually instead of popping in. */
    private fun endingFade(delay: Float): Float = smoothstep(ENDING_EMERGE + delay, ENDING_EMERGE + delay + 3.5f, stageTime)

    /** 0 while the Colossus is still lost in the haze, 1 once it has walked out of it. */
    private fun endingEmerge(): Float {
        val u = ((stageTime - ENDING_EMERGE) / 6f).coerceIn(0f, 1f)
        return u * u * (3f - 2f * u)
    }

    /** Low behind the hero, looking out to the Colossus on the horizon; drifts slowly so the backdrop is alive. */
    private fun horizonCamera(p: Vector3) {
        val t = stageTime
        val d = horizonDir
        val back = 9.5f
        val side = 1.8f + 0.4f * sin(t * 0.13f)
        tmpCamPos.set(p.x - d.x * back - d.z * side, p.y + 2.0f + 0.1f * sin(t * 0.21f), p.z - d.z * back + d.x * side)
        cineLook.set(p.x + d.x * TITLE_DIST, p.y + TITLE_DIST * 0.06f, p.z + d.z * TITLE_DIST)
        camera.fieldOfView = 36f
        camera.position.set(tmpCamPos)
        camera.lookAt(cineLook)
        camera.up.set(Vector3.Y)
        camera.update()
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

    private var softwareNotice = 0f
    private var lowNotice = 0f
    private var warnedLow = false

    private fun graphicsNotices(dt: Float) {
        // Auto can also start on Low when the previous session saved its benchmark.
        if (Settings.quality == Settings.AUTO && Settings.preset == GraphicsQuality.LOW) {
            if (!warnedLow) {
                warnedLow = true
                lowNotice = 8f
            }
        } else lowNotice = 0f
        if (lowNotice <= 0f && softwareNotice <= 0f) return
        if (menu.active && menu.screen != Menu.Screen.TITLE) return

        ui.begin()
        val k = min(ui.k, ui.w / 640f)
        val width = 450f * k
        val x = ui.w - width - 20f * k
        var y = if (menu.active) 62f * k else ui.h - 150f * k
        fun notice(title: String, hint: String, remaining: Float) {
            val a = min(1f, remaining * 2f)
            ui.rect(x, y, width, 66f * k, Ui.INK, 0.88f * a)
            ui.rect(x, y, 3f * k, 66f * k, Ui.GOLD, a)
            ui.text(ui.body, title, x + 17f * k, y + 45f * k, 20f * k, Ui.GOLD, alpha = a)
            ui.text(ui.body, hint, x + 17f * k, y + 21f * k, 17f * k, Ui.CREAM, alpha = a)
        }
        if (softwareNotice > 0f) {
            notice("Software rendering detected", "Enable hardware acceleration in your browser.", softwareNotice)
            softwareNotice -= dt
            y += (if (menu.active) 74f else -74f) * k
        }
        if (lowNotice > 0f) {
            notice("Auto selected Low to improve performance", "Still slow? Try Potato in Options > Graphics.", lowNotice)
            lowNotice -= dt
        }
        ui.end()
    }

    override fun render() {
        profiler?.begin()
        Settings.sampleGraphics(Gdx.graphics.deltaTime)
        val rawDt = Gdx.graphics.deltaTime.coerceIn(0.001f, 0.05f)
        var dt = rawDt
        if (hitStop > 0f) {
            hitStop -= rawDt
            dt = rawDt * 0.08f
        }
        val fighting = stage == Stage.FIGHT
        val bigColossus = fighting || stage == Stage.TITLE || stage == Stage.ENDING
        if (fighting) dt *= fight.timeScale
        val frozen = menu.freezesGame
        if (frozen) dt = 0f
        time += dt
        realTime += rawDt
        updateCursor()
        frames++

        tmpCamDir.set(camera.direction.x, 0f, camera.direction.z)
        if (tmpCamDir.len2() < 1e-5f) tmpCamDir.set(0f, 0f, -1f)
        tmpCamDir.nor()

        padInput(rawDt)
        touchInput(rawDt)
        val locked = inputLocked()
        val lx = Gamepad.axis(Gamepad.LX) + (touch?.move?.valueX ?: 0f)
        val ly = Gamepad.axis(Gamepad.LY) - (touch?.move?.valueY ?: 0f)
        val keyW = !locked && (Gdx.input.isKeyPressed(Input.Keys.W) || Gdx.input.isKeyPressed(Input.Keys.UP) || ly < -PAD_MOVE)
        val keyS = !locked && (Gdx.input.isKeyPressed(Input.Keys.S) || Gdx.input.isKeyPressed(Input.Keys.DOWN) || ly > PAD_MOVE)
        val keyA = !locked && (Gdx.input.isKeyPressed(Input.Keys.A) || Gdx.input.isKeyPressed(Input.Keys.LEFT) || lx < -PAD_MOVE)
        val keyD = !locked && (Gdx.input.isKeyPressed(Input.Keys.D) || Gdx.input.isKeyPressed(Input.Keys.RIGHT) || lx > PAD_MOVE)

        Audio.muffled = menu.active && stage != Stage.TITLE
        controller.sprinting = !locked && (Gdx.input.isKeyPressed(Input.Keys.SHIFT_LEFT) || Gdx.input.isKeyPressed(Input.Keys.SHIFT_RIGHT) ||
            Gamepad.trigger(Gamepad.RT) || Gamepad.held(Gamepad.LS) || (touch?.move?.magnitude ?: 0f) > TouchControls.SPRINT)
        if (!frozen) simulate(dt, rawDt, fighting, keyW, keyA, keyS, keyD)
        else {
            Audio.ambience = false
            Audio.update(rawDt, 0f, 0f, 0f)
        }
        updateCamera(rawDt)
        if (shake > 0f && !frozen) {
            camera.position.add(
                MathUtils.random(-1f, 1f) * shake * 0.6f,
                MathUtils.random(-1f, 1f) * shake * 0.6f,
                MathUtils.random(-1f, 1f) * shake * 0.6f,
            )
            camera.update()
        }
        if (stage == Stage.ENDING && stageTime > ENDING_BLACK) ScreenUtils.clear(0f, 0f, 0f, 1f, true)
        else renderScene(bigColossus)
        renderHud()
        menu.render(rawDt)
        graphicsNotices(Gdx.graphics.deltaTime.coerceIn(0f, 0.5f))
        if (menu.screen == Menu.Screen.PAUSE) {
            ui.begin()
            drawControls(ui.k)
            ui.end()
        }
        profiler?.end(ui, bloom)
        console.render(realTime)

        if (snapPath != null && !snapped && frames >= 8 && realTime >= snapTime) {
            snapped = true
            println("FPS ${Gdx.graphics.framesPerSecond}")
            captureScreenshot(snapPath)
            Gdx.app.exit()
        }
    }

    private var victoryHold = 0f

    private fun simulate(dt: Float, rawDt: Float, fighting: Boolean, keyW: Boolean, keyA: Boolean, keyS: Boolean, keyD: Boolean) {
        structures.updateAnimations(dt, time, true)
        val dragging = stage == Stage.PUZZLES && puzzle.holding
        if (dragging) {
            val f = (if (keyW) 1f else 0f) - (if (keyS) 1f else 0f)
            val r = (if (keyD) 1f else 0f) - (if (keyA) 1f else 0f)
            puzzle.dragInput(tmpCamDir.x * f - tmpCamDir.z * r, tmpCamDir.z * f + tmpCamDir.x * r, controller.body.pos)
        }
        controller.update(
            dt, time, tmpCamDir, keyW && !dragging, keyA && !dragging, keyS && !dragging, keyD && !dragging,
            lockToggled || lockHeld || padLock, null, false, enemyHitDir,
            lockTarget = if (fighting) fight.lockTarget else null, lockRange = 160f,
        )

        when (stage) {
            Stage.TITLE -> {
                stageTime += dt
                colossus.update(dt)
            }
            Stage.ENDING -> {
                updateEnding(dt)
                fx.update(dt)
            }
            Stage.PUZZLES -> {
                puzzle.update(dt, time, controller, world)
                fx.update(dt)
                val target = if (puzzle.solved) 0f else 1f
                seal += (target - seal).coerceIn(-dt * 1.35f, dt * 1.35f)
                val lock = seal * seal * (3f - 2f * seal)
                corePt.set(puzzle.altarPos).add(0f, 3.6f - 1.53f * lock, 0f)
                coreNode.animate(corePt, time, 0.38f + 0.62f * lock, lock)
                if (puzzle.solved) Settings.reachCheckpoint(2)
                if (puzzle.solved != altarOpen) {
                    altarOpen = puzzle.solved
                    if (altarOpen) Audio.music(null, fadeOut = ALTAR_FADE) else Audio.music(Audio.Track.DESERT)
                }
            }
            Stage.AWAKENING -> {
                if (stageTime < FLIGHT_END) puzzle.update(dt, time, controller, world)
                updateAwakening(dt)
                fx.update(dt)
            }
            Stage.FIGHT -> {
                val beforeCollapse = fight.collapseU <= 0f
                fight.update(dt, time)
                if (beforeCollapse && fight.collapseU > 0f) colossusRenderer.captureCollapsePose()
                fightSounds()
                clampToArena()
                hitStop = max(hitStop, fight.hitStop); fight.hitStop = 0f
                shake = max(shake, fight.shake); fight.shake = 0f
                flash = max(flash, fight.flash); fight.flash = 0f
                lastPhase = fight.phase
                if (fight.phase == ColossusFight.Phase.DEFEAT && fight.phaseTime > DEATH_MENU_DELAY && !menu.active) {
                    rogue.pelvis.getWorldPosition(tmpV)
                    camera.project(tmpV)
                    menu.deathSpot.set(tmpV.x, tmpV.y)
                    menu.open(Menu.Screen.DEAD)
                    Audio.music(null)
                }
                if (fight.phase == ColossusFight.Phase.VICTORY && fight.collapseU >= 1f) {
                    victoryHold += dt
                    if (victoryHold > 1.6f) beginEnding()
                } else victoryHold = 0f
            }
        }
        updateResonance(dt)
        playerSounds()
        Audio.ambience = stage != Stage.ENDING && stage != Stage.AWAKENING
        Audio.dread = (stage == Stage.PUZZLES && altarOpen) || stage == Stage.AWAKENING
        Audio.update(
            rawDt,
            controller.body.pos.y - Terrain.height(controller.body.pos.x, controller.body.pos.z),
            if (stage == Stage.FIGHT) 0f else puzzle.beamProximity(controller.body.pos),
            resonance,
        )
        puzzleBannerTime = max(0f, puzzleBannerTime - rawDt)
        decor.update(controller.body.pos)
        decorSmall.update(controller.body.pos)
        updateCulling()
        shake = max(0f, shake - rawDt * 0.8f)
        flash = max(0f, flash - rawDt * 1.4f)
    }

    private fun rebuildCollisions() {
        world.rebuild(structures.stoneNodes)
        world.boxes.addAll(decor.boxes)
        world.boxes.addAll(decorSmall.boxes)
    }

    private fun renderDecor(view: Camera, depth: Boolean) {
        val s = if (depth) renderCtx.decorDepthShader else renderCtx.decorShader
        s.bind()
        if (depth) s.setUniformMatrix("u_projView", view.combined)
        else renderCtx.bindLandscape(s, view.combined, view.position, ground.fogScale)
        decor.render(view, renderCtx.cullCenter, s)
        decorSmall.render(view, renderCtx.cullCenter, s)
    }

    private fun renderHorizon() {
        sky.render(camera, time)
        if (Settings.preset != GraphicsQuality.POTATO) mountains.render(camera)
    }

    private fun renderScene(bigColossus: Boolean) {
        val preset = Settings.preset
        if (renderCtx.resizeShadows(preset)) farShadowDirty = true
        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(true)
        tmpShadowCenter.set(rogue.root.position)
        renderCtx.updateShadowCenter(tmpShadowCenter, sunOffset, halfExtent = 28.0f)
        structures.prepareDrawLists(sceneRoot, renderCtx, camera)
        rebuildCollisions()

        val potato = preset == GraphicsQuality.POTATO
        if (!potato) {
            renderCtx.beginShadowPass()
            structures.renderShadowPass(renderCtx, renderCtx.shadowCam)
            renderDecor(renderCtx.shadowCam, true)
            renderCtx.endShadowPass()
            val folding = stage == Stage.AWAKENING && stageTime > FLIGHT_END
            // Refresh before the previous player position leaves the near cascade.
            val refreshDistance = renderCtx.nearHalfExtent * 0.7f
            if (folding || farShadowDirty || farBakeCenter.dst2(tmpShadowCenter) > refreshDistance * refreshDistance) {
                farShadowDirty = false
                farBakeCenter.set(tmpShadowCenter)
                renderCtx.updateFarShadow(tmpShadowCenter, sunOffset, halfExtent = 125f)
                renderCtx.beginFarShadowPass()
                structures.renderShadowPass(renderCtx, renderCtx.farCam)
                renderDecor(renderCtx.farCam, true)
                renderCtx.endFarShadowPass()
            }
        }

        colossusRenderer.coarse = potato
        colossusRenderer.lowDetail = potato || preset == GraphicsQuality.LOW || colossus.assembly < 0.05f || (preset == GraphicsQuality.MEDIUM && camera.position.dst(colossus.position) > LOW_DETAIL_DIST)
        val shadowStrength = when (stage) {
            Stage.AWAKENING, Stage.FIGHT -> smoothstep(0.76f, 1f, colossus.assembly)
            Stage.ENDING -> endingFade(0f)
            else -> 0f
        }
        renderCtx.giantShadow.render(renderCtx.sunDir, if (potato) 0f else shadowStrength)

        profiler?.afterShadows()
        bloom.begin()
        Gdx.gl.glViewport(0, 0, bloom.sceneWidth, bloom.sceneHeight)
        val bg = renderCtx.clearColorSRGB()
        ScreenUtils.clear(bg.r, bg.g, bg.b, 1f, true)

        fx.updateGround(ground)
        val hb = horizonBlend()
        ground.fogScale = MathUtils.lerp(PLAY_GROUND_FOG, HORIZON_GROUND_FOG, hb)
        ground.paving = when (stage) {
            Stage.PUZZLES -> 1f
            Stage.AWAKENING -> 1f - smoothstep(0.05f, 0.45f, colossus.assembly)
            else -> 0f
        }
        ground.render(renderCtx, camera)
        profiler?.afterGround()
        // The ending blends fading giants against the horizon. Elsewhere, defer
        // the sky until the depth buffer includes all opaque scene geometry.
        if (stage == Stage.ENDING) renderHorizon()
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        colossusRenderer.fogAmount = when (stage) {
            Stage.TITLE -> HORIZON_FOG
            Stage.ENDING -> MathUtils.lerp(ENDING_FOG, ENDING_CLEAR_FOG, endingEmerge())
            else -> 1f
        }
        colossusRenderer.hazeMix = if (stage == Stage.TITLE || stage == Stage.ENDING) 1f else 0f
        colossusRenderer.baseMist = if (stage == Stage.TITLE) BASE_MIST else 0f
        colossusRenderer.alpha = if (stage == Stage.ENDING) endingFade(0f) else 1f
        profiler?.beforeColossus()
        val collapseTime = if (stage == Stage.FIGHT && fight.phase == ColossusFight.Phase.VICTORY)
            fight.collapseU * ColossusFight.COLLAPSE_TIME else 0f
        if (bigColossus) colossusRenderer.render(camera, time, 0f, 0f, collapseTime)
        else if (!potato || colossus.assembly > 0f) colossusRenderer.render(camera, time, PuzzleWorld.HUB_X, PuzzleWorld.SANCT_Z)
        if (stage == Stage.ENDING) {
            renderHorde()
            colossusRenderer.alpha = 1f
            renderFallen()
        }
        profiler?.afterColossus()
        renderDecor(camera, false)
        structures.renderOpaquePass(renderCtx, camera)
        if (stage != Stage.ENDING) renderHorizon()
        structures.renderTransparentPass(renderCtx, camera, false)
        if (bigColossus || colossus.eyeGlow > 0.01f) colossusRenderer.renderEyeGlow(camera, time)
        rogue.drawJointGlows(fx.particles, time)
        fx.particles.render(camera, renderCtx.fogColorLinear, renderCtx.fogDensity)
        if (!potato) particles.render(camera, time)
        bloom.rayScale = if (stage == Stage.AWAKENING && stageTime < FLIGHT_END + ASSEMBLE * 0.6f) {
            val u = ((stageTime - FLIGHT_END) / (ASSEMBLE * 0.6f)).coerceIn(0f, 1f)
            val dim = ((stageTime - BLADE_FREE) / 0.8f).coerceIn(0f, 1f)
            1f - dim * (1f - u) * 0.85f
        } else if (stage == Stage.FIGHT && fight.phase == ColossusFight.Phase.VICTORY) {
            0.3f + 0.7f * colossus.assembly
        } else if (stage == Stage.ENDING) {
            0.3f + 0.7f * endingEmerge()
        } else 1f
        if (preset == GraphicsQuality.LOW) bloom.rayScale = 0f
        bloom.end(camera, preset.bloom)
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
                val lift = smoothstep(BLADE_FREE, PULL_END, t)
                tmpCamPos.lerp(tmpV.set(p.x + 3.2f, p.y + 1.9f, p.z + 7.2f), lift)
                cineLook.lerp(tmpV.set(corePt.x, corePt.y - 3.4f, corePt.z), lift)
                fov = 50f - e * 3f + 2f * lift
            }
            t < FLIGHT_END -> {
                val u = ((t - PULL_END) / (FLIGHT_END - PULL_END)).coerceIn(0f, 1f)
                val e = u * u * (3f - 2f * u)
                tmpCamPos.set(p.x + 3.2f + e * 2.8f, p.y + 1.9f + e * 1.4f, p.z + 7.2f + e * 3.5f)
                cineLook.set(corePt)
                val hd = hypot(cineLook.x - tmpCamPos.x, cineLook.z - tmpCamPos.z)
                cineLook.y = min(cineLook.y, tmpCamPos.y + hd * (0.43f - 0.11f * e))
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

    private var lastSwing = 0
    private var lastLock = false

    private fun playerSounds() {
        val b = controller.body
        val stone = b.groundY > Terrain.height(b.pos.x, b.pos.z) + 0.01f
        if (b.justLeftGround && !controller.isFlying) Audio.play("player_jump", 0.4f, jitter = 0.1f)
        if (b.justLanded && b.landSpeed > 2f) {
            val k = ((b.landSpeed - 2f) / 10f).coerceIn(0.25f, 1f)
            Audio.play("player_land", 0.28f + 0.44f * k, pitch = if (stone) 1.08f else 0.88f, jitter = 0.08f)
        }
        if (rogue.swingId != lastSwing) {
            lastSwing = rogue.swingId
            if (lastSwing % 2 == 0) Audio.play("sword_slash", 0.7f, pitch = 1.06f, jitter = 0.07f)
            else Audio.play("sword_slash", 0.68f, pitch = 0.94f, jitter = 0.07f)
        }
        val lock = stage == Stage.FIGHT && (lockToggled || lockHeld || padLock)
        if (lock != lastLock) {
            lastLock = lock
            if (lock) Audio.play("target_lock", 0.56f, jitter = 0.03f) else Audio.play("target_unlock", 0.46f, jitter = 0.03f)
        }
    }

    private fun fightSounds() {
        if (colossus.justStepped && fight.phase != ColossusFight.Phase.VICTORY) {
            val d = hypot(colossus.stepOrigin.x - controller.body.pos.x, colossus.stepOrigin.z - controller.body.pos.z)
            val near = (1f - d / 260f).coerceIn(0f, 1f)
            Audio.play("titan_step", 0.6f + 0.4f * near, jitter = 0.05f)
        }
        val phase = fight.phase
        if (phase == lastPhase) return
        when (phase) {
            ColossusFight.Phase.INTRO -> {
                Audio.music(Audio.Track.COLOSSUS)
                Audio.play("colossus_roar", 0.9f, jitter = 0.03f)
            }
            ColossusFight.Phase.STAGGER -> Audio.play("chain_tighten", 0.95f, jitter = 0.03f)
            ColossusFight.Phase.KNEEL -> {
                Audio.play("stomp_boom", 0.95f, pitch = 0.85f, jitter = 0.03f)
                Audio.play("slab_rise", 0.8f, pitch = 0.9f, jitter = 0.03f)
            }
            ColossusFight.Phase.RECOVER -> Audio.play("chain_break", 0.9f, jitter = 0.03f)
            ColossusFight.Phase.LAUNCH -> Audio.play("chain_tighten", 0.9f, pitch = 0.85f, jitter = 0.03f)
            ColossusFight.Phase.VICTORY -> {
                Audio.play("weakpoint_hit", 0.96f, jitter = 0.03f)
                Audio.play("sword_cleave", 0.85f, pitch = 0.9f, jitter = 0.03f)
                Audio.music(null)
            }
            ColossusFight.Phase.DEFEAT -> {
                Audio.music(null)
            }
            else -> Unit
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
        val horizon = stage == Stage.TITLE || stage == Stage.ENDING
        camera.far = HORIZON_FAR
        if (stage == Stage.ENDING) {
            camera.position.set(endingCamPos)
            camera.update()
            return
        }
        if (horizon) {
            horizonCamera(p)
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

    private var shownHearts = ColossusFight.MAX_HEARTS
    private val heartLostT = FloatArray(ColossusFight.MAX_HEARTS)

    private fun renderHud() {
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        ui.begin()
        val w = ui.w
        val h = ui.h
        val k = ui.k
        val fighting = stage == Stage.FIGHT
        val playing = (stage == Stage.PUZZLES || fighting) && !menu.active
        if (playing) {
            drawBadges(w, h)
            if (fighting) drawHearts(k, h)
            val tgt = controller.target
            if (fighting && tgt != null && !fight.inputLocked) {
                tmpV.set(tgt.pos.x, tgt.pos.y + 1.6f + sin(time * 5f) * 0.06f, tgt.pos.z)
                camera.project(tmpV)
                if (tmpV.z in 0f..1f) {
                    val sh = ui.shapes()
                    sh.color = Color(1f, 0.85f, 0.25f, 1f)
                    sh.triangle(tmpV.x - 13f * k, tmpV.y + 16f * k, tmpV.x + 13f * k, tmpV.y + 16f * k, tmpV.x, tmpV.y)
                }
            }
            if (fighting) { ui.shapes(); drawStatusBars(w, h) }
            touch?.draw(ui, promptInReach, realTime)
        }
        if (flash > 0.01f) {
            val white = !fighting || fight.phase == ColossusFight.Phase.VICTORY
            ui.rect(0f, 0f, w, h, if (white) Color(1f, 0.96f, 0.85f, flash * 0.6f) else Color(0.9f, 0.1f, 0.05f, flash * 0.35f))
        }
        if (stage == Stage.ENDING) drawEnding(k, w, h)
        if (coverShot) drawCover(k, w, h)
        ui.end()
    }

    private var coverShot = false

    /** Store cover: exact title-screen lighting and framing, without menu items and with the title lowered slightly. */
    private fun drawCover(k: Float, w: Float, h: Float) {
        ui.gradient(0f, h * 0.5f, Ui.INK, 0.7f, 0f)
        ui.gradient(h * 0.6f, h, Ui.INK, 0f, 0.5f)
        ui.hgradient(0f, w * 0.42f, Ui.INK, 0.45f, 0f)
        val name = "COLOSSUS AWAKE"
        val px = 78f * k * (w * 0.84f) / ui.measure(ui.title, name, 78f * k)
        val ty = h * 0.77f
        ui.text(ui.title, name, w * 0.5f, ty, px, Ui.CREAM, Align.center)
        val lw = ui.measure(ui.title, name, px) * 0.36f
        ui.rect(w * 0.5f - lw, ty - px * 0.66f, lw * 2f, 1.5f * k, Ui.GOLD, 0.8f)
        ui.diamond(w * 0.5f, ty - px * 0.66f + k, 4.5f * k, Ui.GOLD, 1f)
    }

    private fun drawHearts(k: Float, h: Float) {
        val hearts = fight.hearts
        if (hearts < shownHearts) for (i in hearts until shownHearts) heartLostT[i] = HEART_BREAK
        if (hearts > shownHearts) heartLostT.fill(0f)
        shownHearts = hearts
        val size = 52f * k
        for (i in 0 until ColossusFight.MAX_HEARTS) {
            heartLostT[i] = max(0f, heartLostT[i] - Gdx.graphics.deltaTime)
            val x = 36f * k + i * 40f * k
            val y = h - 36f * k
            val beat = if (hearts == 1 && i == 0) 1f + 0.09f * max(0f, sin(time * 7f)) else 1f
            ui.heart(x, y, size * beat, i < hearts)
            val q = heartLostT[i] / HEART_BREAK
            if (q > 0f) ui.heart(x, y + (1f - q) * 10f * k, size * (1f + 0.7f * (1f - q)), true, q, Color(0.85f, 1f, 1f, 1f))
        }
    }


    private fun drawControls(k: Float) {
        if (touch != null) return
        if (Gamepad.connected) return drawPadControls(k)
        val a = 0.85f
        val ks = 21f * k
        val g = 3f * k
        val gap = 24f * k
        val y0 = 18f * k
        val mid = y0 + ks + g * 0.5f
        var x = 22f * k
        ui.keycap(x + ks + g, y0 + ks + g, ks, ks, "W", a)
        ui.keycap(x, y0, ks, ks, "A", a)
        ui.keycap(x + ks + g, y0, ks, ks, "S", a)
        ui.keycap(x + (ks + g) * 2f, y0, ks, ks, "D", a)
        x += (ks + g) * 3f + 6f * k
        ui.keycap(x, y0, ks * 2.9f, ks, "SPACE", a)
        x += ks * 2.9f + 8f * k
        x += ui.hintLabel("Movement", x, mid, a) + gap
        ui.keycap(x, y0 + (ks + g) * 0.5f, ks * 2.2f, ks, "SHIFT", a)
        x += ks * 2.2f + 8f * k
        x += ui.hintLabel("Sprint", x, mid, a) + gap
        if (hasSword) {
            val mh = ks * 1.3f
            ui.mouseIcon(x, mid - mh * 0.5f, mh, a)
            x += mh * 0.68f + 8f * k
            x += ui.hintLabel("Attack", x, mid, a) + gap
        }
        fun key(key: String, label: String) {
            ui.keycap(x, y0 + (ks + g) * 0.5f, ks, ks, key, a)
            x += ks + 8f * k
            x += ui.hintLabel(label, x, mid, a) + gap
        }
        if (stage == Stage.FIGHT) key("Q", "Lock On")
        key("E", if (stage == Stage.FIGHT) "Interact" else "Interact / Grab")
        key("P", "Menu")
        key("M", "Mute")
    }

    private fun drawPadControls(k: Float) {
        val a = 0.85f
        val ks = 21f * k
        val gap = 24f * k
        val y0 = 18f * k + ks * 0.5f
        val mid = y0 + ks * 0.5f
        var x = 22f * k
        fun key(caps: String, label: String) {
            for (cap in caps.split(' ')) {
                val w = ks * max(1f, cap.length * 0.62f)
                ui.keycap(x, y0, w, ks, cap, a)
                x += w + 4f * k
            }
            x += 4f * k
            x += ui.hintLabel(label, x, mid, a) + gap
        }
        key("LS", "Move")
        key("RS", "Camera")
        key("A", "Jump")
        key("RT", "Sprint")
        if (hasSword) key("X", "Attack")
        if (stage == Stage.FIGHT) key("LT RB", "Lock On")
        key("Y", if (stage == Stage.FIGHT) "Interact" else "Interact / Grab")
        key("START", "Menu")
    }

    private fun drawEnding(k: Float, w: Float, h: Float) {
        val t = stageTime
        fun window(a: Float, b: Float, f: Float = 0.9f) = (min((t - a) / f, (b - t) / f)).coerceIn(0f, 1f)
        val black = ((t - (ENDING_BLACK - 1.4f)) / 1.4f).coerceIn(0f, 1f)
        if (black > 0f) ui.rect(0f, 0f, w, h, Ui.INK, black)
        ui.text(ui.title, "TO BE CONTINUED", w * 0.5f, h * 0.5f, 46f * k, Ui.CREAM, Align.center, window(13.8f, ENDING_ROLL - 0.2f, 1.1f))
    }

    private var promptInReach = false

    private fun drawBadges(w: Float, h: Float) {
        collectBadges(w, h)
        val pulse = 0.85f + 0.15f * sin(time * 5.2f)
        promptInReach = false
        for (i in 0 until badgeCount) {
            if (badges[i * BADGE_STRIDE + 2] > 0.5f && badges[i * BADGE_STRIDE + 3] < 0.5f) promptInReach = true
            val bx = badges[i * BADGE_STRIDE]
            val by = badges[i * BADGE_STRIDE + 1]
            val on = badges[i * BADGE_STRIDE + 2] > 0.5f
            val locked = badges[i * BADGE_STRIDE + 3] > 0.5f
            val sz = if (on) 34f else 24f
            val a = if (on) 0.98f else 0.6f
            val edge = Color(1f, 0.72f * pulse, 0.25f, 1f)
            ui.panel(bx - sz * 0.5f, by, sz, sz, 5f, Color(0.16f, 0.09f, 0.05f, 0.94f), edge, a)
            if (locked) { ui.shapes(); drawPadlock(bx, by + sz * 0.5f, sz, Color(1f, 0.72f * pulse, 0.25f, a)) }
            else ui.text(ui.heading, if (Gamepad.connected) "Y" else "E", bx, by + sz * 0.5f, if (on) 22f else 16f, Color(1f, 0.93f, 0.78f, 1f), Align.center, a, shadow = false)
        }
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
            else -> Unit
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
        if (width <= 0 || height <= 0) return
        camera.viewportWidth = width.toFloat()
        camera.viewportHeight = height.toFloat()
        camera.update()
    }

    override fun dispose() {
        profiler?.disable()
        renderCtx.dispose()
        structures.dispose()
        rogue.dispose()
        fx.dispose()
        ground.dispose()
        bloom.dispose()
        sky.dispose()
        mountains.dispose()
        particles.dispose()
        colossusRenderer.dispose()
        shapes.dispose()
        batch.dispose()
        ui.dispose()
        shapeShader.dispose()
        batchShader.dispose()
        Audio.dispose()
    }

    companion object {
        private val WARDEN_SHARDS = intArrayOf(FightFx.SHARD_STONE, FightFx.SHARD_DARK, FightFx.SHARD_GOLD, FightFx.SHARD_EMBER)
        const val DEATH_MENU_DELAY = 1.7f
        const val SWARM_SIZE = 5
        const val FIGHT_CLEAR_ALTAR = 12f
        const val FIGHT_CLEAR_PATH = 18f
        const val BADGE_STRIDE = 4
        const val CULL_DISTANCE = 165f
        const val INTRO_TIME = 5f
        const val HEAVE_START = 0.9f
        const val BLADE_FREE = 2.02f
        const val PULL_END = 2.85f
        const val FLIGHT_END = PULL_END + 2.95f
        const val ASSEMBLE = 4.45f
        const val STAND_OFFSET = 0.62f
        const val FIGHT_PITCH = -0.35f
        const val FIGHT_DIST = 12f
        const val ARENA_LIMIT = 150f
        const val HEART_BREAK = 0.7f
        const val BASE_MIST = 5.5f
        const val FOOT_SPREAD = 30f
        const val FOOT_SINK = 3f
        const val ENDING_BLEND = 3.5f
        const val TITLE_DIST = 380f
        const val HORIZON_TURN = 0.95f
        const val HORIZON_FOG = 0.34f
        const val HORIZON_STRETCH = 3f
        const val PLAY_GROUND_FOG = 0.65f
        const val HORIZON_GROUND_FOG = 0.45f
        const val ENDING_DIST = 245f
        const val ENDING_FAR = 400f
        const val ENDING_GAIT = 3f
        const val ENDING_FOG = 1.15f
        const val HORIZON_FAR = 1200f
        const val MOUSE_YAW = 0.0032f
        const val PAD_YAW = 3.2f
        const val KILL_RANGE = 40f
        const val ALTAR_FADE = 0.22f
        const val PAD_PITCH = 2.2f
        const val PAD_MOVE = 0.35f
        const val TOUCH_YAW = 2.8f
        const val TOUCH_PITCH = 1.7f
        const val MOUSE_PITCH = 0.0027f
        const val ENDING_BLACK = 13.8f
        const val LOW_DETAIL_DIST = 140f
        const val ENDING_CLEAR_FOG = 0.24f

        /** The ending horde as (turn from the lead's bearing in radians, metres behind the lead) pairs; the lead first. */
        val HORDE = floatArrayOf(
            0f, 0f, -0.13f, 90f, 0.15f, 60f, -0.27f, 200f, 0.29f, 170f, -0.05f, 320f,
            0.08f, 420f, -0.40f, 380f, 0.42f, 300f, -0.18f, 480f, 0.24f, 520f,
        )
        const val ENDING_EMERGE = 1f
        const val ENDING_EYES = 8.6f
        const val ENDING_ROLL = 16.5f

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
