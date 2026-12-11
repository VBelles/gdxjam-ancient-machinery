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
import com.badlogic.gdx.math.Rectangle
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.BufferUtils
import com.badlogic.gdx.utils.ScreenUtils
import jam.ancient.render.shader
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Interactive 1:1 libGDX port of `kit_arquitect_nico_low_poly_three_js.html` (`--kit`).
 * Renders the 10 procedural low-poly architectural & mechanism structures with exact half-space
 * geometry, SDF edge-wear stone shader, Three.js PBR + ACES Filmic tone mapping, Exp2 fog,
 * 2048px soft PCF shadows, damped OrbitControls, 3D raycast picking, and the floating UI panel.
 */
class KitShowcaseApp(
    private val initialStruct: String = "gears",
    private val snapPath: String? = null,
) : ApplicationAdapter() {

    private lateinit var camera: PerspectiveCamera
    private lateinit var renderCtx: KitRenderContext
    private lateinit var kit: ArchitecturalKit
    private lateinit var groundMesh: Mesh
    private val identityMatrix = Matrix4()

    // UI renderer (pure libGDX, GL30/WebGL2 Core Profile shaders)
    private lateinit var uiCam: OrthographicCamera
    private lateinit var shapeShader: ShaderProgram
    private lateinit var batchShader: ShaderProgram
    private lateinit var shapes: ShapeRenderer
    private lateinit var batch: SpriteBatch
    private lateinit var font: BitmapFont
    private val glyphLayout = GlyphLayout()

    // Orbit camera state (spherical coordinates around camTarget with damping)
    private val camTarget = Vector3(0f, 2.55f, 0.4f)
    private var curYaw = 0f
    private var curPitch = 0f
    private var curDist = 9f
    private var targetYaw = 0f
    private var targetPitch = 0f
    private var targetDist = 9f

    private var camLerpActive = false
    private val camGoalPos = Vector3()
    private val camGoalTarget = Vector3()

    // Interactive state matching the HTML controls
    private var activeStructKey = initialStruct
    private var activeCamKey = "front"
    private var mechActive = true
    private var explodeValue = 0f // 0..1
    private var sunAngleDeg = -38f // -180..180
    private var showWireframe = false
    private var panelCollapsed = false

    private var time = 0f
    private var frames = 0
    private var snapped = false

    // Interactive UI layout hit-rects (in logical UI coords, Y-up)
    private data class UiButton(
        val rect: Rectangle,
        val label: String,
        val active: Boolean = false,
        val accent: Int = 0, // 0=amber, 1=cyan, 2=orange, 3=emerald, 4=neutral
        val badge: String? = null,
        val dots: IntArray? = null,
        val onClick: () -> Unit,
    )

    private data class UiSlider(
        val rect: Rectangle,
        val trackRect: Rectangle,
        val label: String,
        val valueText: String,
        val normValue: Float,
        val onDrag: (Float) -> Unit,
    )

    private val uiButtons = ArrayList<UiButton>()
    private val uiSliders = ArrayList<UiSlider>()
    private val panelBounds = Rectangle()
    private var draggingSlider: UiSlider? = null

    private data class CamPreset(val pos: Vector3, val target: Vector3)

    private val cameraPresets: Map<String, Map<String, CamPreset>> = mapOf(
        "conduit" to mapOf(
            "front" to CamPreset(Vector3(-3.4f, 3.0f, 4.2f), Vector3(0.0f, 0.2f, 0.0f)),
            "detail" to CamPreset(Vector3(-1.4f, 1.5f, 2.1f), Vector3(0.0f, 0.2f, 0.15f)),
            "back" to CamPreset(Vector3(3.4f, 3.0f, -4.0f), Vector3(0.0f, 0.2f, 0.0f)),
            "top" to CamPreset(Vector3(0.0f, 5.8f, 1.2f), Vector3(0.0f, 0.1f, 0.0f)),
        ),
        "sun_magnifier" to mapOf(
            "front" to CamPreset(Vector3(-3.8f, 3.1f, 4.6f), Vector3(0.0f, 1.5f, 0.3f)),
            "detail" to CamPreset(Vector3(-1.6f, 2.5f, 2.4f), Vector3(0.0f, 2.1f, 0.0f)),
            "back" to CamPreset(Vector3(3.6f, 3.0f, -4.4f), Vector3(0.0f, 1.5f, 0.0f)),
            "top" to CamPreset(Vector3(0.0f, 6.8f, 2.4f), Vector3(0.0f, 1.2f, 0.2f)),
        ),
        "splitter" to mapOf(
            "front" to CamPreset(Vector3(-3.4f, 2.7f, 3.8f), Vector3(0.2f, 0.9f, 0.2f)),
            "detail" to CamPreset(Vector3(-1.5f, 1.8f, 2.0f), Vector3(0.0f, 1.0f, 0.0f)),
            "back" to CamPreset(Vector3(3.4f, 2.7f, -3.6f), Vector3(0.0f, 0.9f, 0.0f)),
            "top" to CamPreset(Vector3(0.0f, 6.0f, 2.0f), Vector3(0.0f, 0.7f, 0.0f)),
        ),
        "seal_obelisk" to mapOf(
            "front" to CamPreset(Vector3(-4.0f, 3.2f, 4.8f), Vector3(0.0f, 1.8f, 0.0f)),
            "detail" to CamPreset(Vector3(-1.8f, 3.3f, 2.3f), Vector3(0.0f, 3.0f, 0.0f)),
            "back" to CamPreset(Vector3(4.0f, 3.2f, -4.6f), Vector3(0.0f, 1.8f, 0.0f)),
            "top" to CamPreset(Vector3(0.0f, 7.2f, 2.4f), Vector3(0.0f, 1.5f, 0.0f)),
        ),
        "shutter_gate" to mapOf(
            "front" to CamPreset(Vector3(-4.2f, 3.1f, 5.4f), Vector3(0.0f, 1.7f, 0.0f)),
            "detail" to CamPreset(Vector3(-1.8f, 1.9f, 2.8f), Vector3(0.0f, 1.5f, 0.0f)),
            "back" to CamPreset(Vector3(4.2f, 3.1f, -5.2f), Vector3(0.0f, 1.7f, 0.0f)),
            "top" to CamPreset(Vector3(0.0f, 7.6f, 2.6f), Vector3(0.0f, 1.4f, 0.0f)),
        ),
        "launch_pad" to mapOf(
            "front" to CamPreset(Vector3(-3.2f, 2.6f, 3.6f), Vector3(0.0f, 0.9f, 0.0f)),
            "detail" to CamPreset(Vector3(-1.6f, 1.4f, 2.0f), Vector3(0.0f, 0.5f, 0.0f)),
            "back" to CamPreset(Vector3(3.2f, 2.6f, -3.5f), Vector3(0.0f, 0.9f, 0.0f)),
            "top" to CamPreset(Vector3(0.0f, 5.8f, 1.4f), Vector3(0.0f, 0.6f, 0.0f)),
        ),
        "sword_altar" to mapOf(
            "front" to CamPreset(Vector3(-4.2f, 3.2f, 4.8f), Vector3(0.0f, 1.4f, 0.0f)),
            "detail" to CamPreset(Vector3(-1.6f, 2.3f, 2.2f), Vector3(0.0f, 1.9f, 0.0f)),
            "back" to CamPreset(Vector3(4.2f, 3.2f, -4.6f), Vector3(0.0f, 1.4f, 0.0f)),
            "top" to CamPreset(Vector3(0.0f, 7.0f, 2.2f), Vector3(0.0f, 1.2f, 0.0f)),
        ),
        "core_cradle" to mapOf(
            "front" to CamPreset(Vector3(-4.6f, 3.5f, 5.4f), Vector3(0.0f, 2.0f, 0.0f)),
            "detail" to CamPreset(Vector3(-2.0f, 2.8f, 2.6f), Vector3(0.0f, 2.3f, 0.0f)),
            "back" to CamPreset(Vector3(4.6f, 3.5f, -5.2f), Vector3(0.0f, 2.0f, 0.0f)),
            "top" to CamPreset(Vector3(0.0f, 8.2f, 2.6f), Vector3(0.0f, 1.8f, 0.0f)),
        ),
        "solar_harpoon" to mapOf(
            "front" to CamPreset(Vector3(-4.2f, 3.0f, 4.8f), Vector3(0.0f, 1.2f, 0.4f)),
            "detail" to CamPreset(Vector3(-1.9f, 2.1f, 2.6f), Vector3(0.0f, 1.4f, 0.6f)),
            "back" to CamPreset(Vector3(4.2f, 3.0f, -4.6f), Vector3(0.0f, 1.2f, 0.2f)),
            "top" to CamPreset(Vector3(0.0f, 7.2f, 2.2f), Vector3(0.0f, 1.0f, 0.4f)),
        ),
        "floor_stairs" to mapOf(
            "front" to CamPreset(Vector3(-4.6f, 3.6f, 5.4f), Vector3(0.4f, 0.7f, 0.0f)),
            "detail" to CamPreset(Vector3(-2.1f, 2.0f, 2.8f), Vector3(0.0f, 0.7f, 0.4f)),
            "back" to CamPreset(Vector3(4.6f, 3.6f, -5.2f), Vector3(0.2f, 0.7f, 0.0f)),
            "top" to CamPreset(Vector3(0.0f, 8.0f, 2.4f), Vector3(0.3f, 0.5f, 0.0f)),
        ),
        "wall_corner" to mapOf(
            "front" to CamPreset(Vector3(3.6f, 2.9f, 4.4f), Vector3(-0.2f, 0.8f, 0.0f)),
            "detail" to CamPreset(Vector3(1.8f, 1.8f, 2.2f), Vector3(-0.6f, 0.8f, 0.2f)),
            "back" to CamPreset(Vector3(-3.6f, 2.9f, -4.2f), Vector3(-0.2f, 0.8f, 0.0f)),
            "top" to CamPreset(Vector3(0.0f, 6.8f, 2.2f), Vector3(-0.2f, 0.6f, 0.0f)),
        ),
        "desert_props" to mapOf(
            "front" to CamPreset(Vector3(-4.2f, 2.8f, 5.2f), Vector3(0.1f, 1.0f, 0.0f)),
            "detail" to CamPreset(Vector3(1.2f, 1.8f, 2.4f), Vector3(0.4f, 1.1f, 0.2f)),
            "back" to CamPreset(Vector3(4.2f, 2.8f, -5.0f), Vector3(0.1f, 1.0f, 0.0f)),
            "top" to CamPreset(Vector3(0.0f, 7.4f, 2.4f), Vector3(0.1f, 0.8f, 0.0f)),
        ),
        "gears" to mapOf(
            "front" to CamPreset(Vector3(-4.6f, 4.3f, 7.6f), Vector3(0f, 2.55f, 0.4f)),
            "detail" to CamPreset(Vector3(-1.8f, 3.7f, 4.1f), Vector3(0f, 3.25f, 0f)),
            "back" to CamPreset(Vector3(4.5f, 4.2f, -7.2f), Vector3(0f, 2.6f, -0.2f)),
            "top" to CamPreset(Vector3(0f, 9.6f, 4.6f), Vector3(0f, 2.0f, 0.5f)),
        ),
        "laser" to mapOf(
            "front" to CamPreset(Vector3(-3.2f, 2.5f, 3.6f), Vector3(0f, 0.85f, 0.2f)),
            "detail" to CamPreset(Vector3(-1.4f, 1.5f, 1.9f), Vector3(0f, 0.95f, 0.2f)),
            "back" to CamPreset(Vector3(3.0f, 2.4f, -3.4f), Vector3(0f, 0.85f, 0f)),
            "top" to CamPreset(Vector3(0f, 5.4f, 1.8f), Vector3(0f, 0.6f, 0f)),
        ),
        "plate" to mapOf(
            "front" to CamPreset(Vector3(-2.8f, 2.4f, 3.2f), Vector3(0f, 0.55f, 0f)),
            "detail" to CamPreset(Vector3(-1.6f, 1.1f, 1.9f), Vector3(0f, 0.35f, 0f)),
            "back" to CamPreset(Vector3(2.8f, 2.4f, -3.0f), Vector3(0f, 0.55f, 0f)),
            "top" to CamPreset(Vector3(0f, 5.2f, 1.2f), Vector3(0f, 0.3f, 0f)),
        ),
        "platform" to mapOf(
            "front" to CamPreset(Vector3(-3.6f, 2.8f, 4.2f), Vector3(0f, 1.0f, 0f)),
            "detail" to CamPreset(Vector3(-2.2f, 1.8f, 2.4f), Vector3(0f, 1.1f, 0f)),
            "back" to CamPreset(Vector3(3.6f, 2.8f, -4.0f), Vector3(0f, 1.0f, 0f)),
            "top" to CamPreset(Vector3(0f, 6.2f, 1.8f), Vector3(0f, 0.8f, 0f)),
        ),
        "crate" to mapOf(
            "front" to CamPreset(Vector3(-2.4f, 1.8f, 2.6f), Vector3(0f, 0.6f, 0f)),
            "detail" to CamPreset(Vector3(-1.3f, 1.1f, 1.5f), Vector3(0f, 0.6f, 0f)),
            "back" to CamPreset(Vector3(2.4f, 1.8f, -2.5f), Vector3(0f, 0.6f, 0f)),
            "top" to CamPreset(Vector3(0f, 4.2f, 1.0f), Vector3(0f, 0.5f, 0f)),
        ),
        "wall" to mapOf(
            "front" to CamPreset(Vector3(-2.6f, 2.3f, 4.2f), Vector3(0f, 0.75f, 0f)),
            "detail" to CamPreset(Vector3(1.8f, 1.9f, 2.4f), Vector3(0.8f, 0.9f, 0f)),
            "back" to CamPreset(Vector3(2.6f, 2.3f, -4.0f), Vector3(0f, 0.75f, 0f)),
            "top" to CamPreset(Vector3(0f, 5.6f, 2.2f), Vector3(0f, 0.6f, 0f)),
        ),
        "arch" to mapOf(
            "front" to CamPreset(Vector3(-4.8f, 4.2f, 6.8f), Vector3(0f, 2.5f, 0f)),
            "detail" to CamPreset(Vector3(-2.2f, 4.4f, 3.6f), Vector3(0f, 3.8f, 0f)),
            "back" to CamPreset(Vector3(4.8f, 4.2f, -6.8f), Vector3(0f, 2.5f, 0f)),
            "top" to CamPreset(Vector3(0f, 9.5f, 3.6f), Vector3(0f, 2.2f, 0f)),
        ),
        "capital" to mapOf(
            "front" to CamPreset(Vector3(-3.8f, 3.4f, 5.2f), Vector3(0f, 2.1f, 0f)),
            "detail" to CamPreset(Vector3(-2.0f, 4.0f, 2.6f), Vector3(0f, 3.4f, 0f)),
            "back" to CamPreset(Vector3(3.8f, 3.4f, -5.0f), Vector3(0f, 2.1f, 0f)),
            "top" to CamPreset(Vector3(0f, 8.2f, 2.2f), Vector3(0f, 2.0f, 0f)),
        ),
        "small" to mapOf(
            "front" to CamPreset(Vector3(-2.8f, 2.2f, 3.2f), Vector3(0f, 1.05f, 0f)),
            "detail" to CamPreset(Vector3(-1.5f, 1.5f, 1.8f), Vector3(0f, 1.25f, 0f)),
            "back" to CamPreset(Vector3(2.8f, 2.2f, -3.1f), Vector3(0f, 1.05f, 0f)),
            "top" to CamPreset(Vector3(0f, 5.2f, 1.4f), Vector3(0f, 0.9f, 0f)),
        ),
        "ruin" to mapOf(
            "front" to CamPreset(Vector3(-6.8f, 5.6f, 9.2f), Vector3(0f, 1.8f, 0.2f)),
            "detail" to CamPreset(Vector3(-3.2f, 3.2f, 4.8f), Vector3(0f, 1.5f, 0.5f)),
            "back" to CamPreset(Vector3(6.8f, 5.6f, -8.8f), Vector3(0f, 1.8f, 0f)),
            "top" to CamPreset(Vector3(0f, 13.5f, 5.5f), Vector3(0f, 1.0f, 0f)),
        ),
    )

    override fun create() {
        camera = PerspectiveCamera(40f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat()).apply {
            near = 0.1f
            far = 140f
        }
        renderCtx = KitRenderContext()
        kit = ArchitecturalKit()
        groundMesh = PolyhedronBuilder.createCircleGroundMesh(65f, 48, 16f)

        uiCam = OrthographicCamera()
        shapeShader = shader(UI_SHAPE_VERT, UI_SHAPE_FRAG)
        batchShader = shader(UI_BATCH_VERT, UI_BATCH_FRAG)
        shapes = ShapeRenderer(5000, shapeShader)
        batch = SpriteBatch(1000, batchShader)
        font = BitmapFont().apply {
            data.setScale(0.92f)
        }

        if (!kit.structures.containsKey(activeStructKey)) activeStructKey = "gears"
        setActiveStructure(activeStructKey, instantCam = true)

        Gdx.input.inputProcessor = object : InputAdapter() {
            private var downX = 0
            private var downY = 0
            private var lastX = 0
            private var lastY = 0
            private var orbiting = false

            override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                downX = screenX; downY = screenY
                lastX = screenX; lastY = screenY
                val uiY = Gdx.graphics.height - screenY.toFloat()
                val uiX = screenX.toFloat()

                // Check sliders first
                for (sl in uiSliders) {
                    if (sl.rect.contains(uiX, uiY)) {
                        draggingSlider = sl
                        updateSliderFromX(sl, uiX)
                        return true
                    }
                }
                // Check buttons
                for (btn in uiButtons) {
                    if (btn.rect.contains(uiX, uiY)) {
                        btn.onClick()
                        return true
                    }
                }
                // Swallow clicks inside the panel body
                if (panelBounds.contains(uiX, uiY)) return true

                orbiting = true
                camLerpActive = false
                return true
            }

            override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
                val sl = draggingSlider
                if (sl != null) {
                    updateSliderFromX(sl, screenX.toFloat())
                    return true
                }
                if (orbiting) {
                    val dx = screenX - lastX
                    val dy = screenY - lastY
                    targetYaw -= dx * 0.0065f
                    targetPitch = MathUtils.clamp(targetPitch + dy * 0.0055f, 0.03f, (PI * 0.5 - 0.03).toFloat())
                    lastX = screenX; lastY = screenY
                    return true
                }
                return false
            }

            override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                if (draggingSlider != null) {
                    draggingSlider = null
                    return true
                }
                if (orbiting) {
                    orbiting = false
                    val dist = hypot((screenX - downX).toDouble(), (screenY - downY).toDouble())
                    if (dist <= 6.0) {
                        val ray = camera.getPickRay(screenX.toFloat(), screenY.toFloat())
                        when (val hit = kit.pickInteractive(ray)) {
                            is ArchitecturalKit.PickResult.Lever -> kit.applyGearLeverAll(hit.index)
                            is ArchitecturalKit.PickResult.LaserTurret -> kit.rotateLaserRelays()
                            null -> Unit
                        }
                    }
                    return true
                }
                return false
            }

            override fun scrolled(amountX: Float, amountY: Float): Boolean {
                camLerpActive = false
                targetDist = MathUtils.clamp(targetDist * (1f + amountY * 0.1f), 1.6f, 26f)
                return true
            }

            override fun keyDown(keycode: Int): Boolean {
                when (keycode) {
                    Input.Keys.NUM_1 -> kit.applyGearLeverAll(0)
                    Input.Keys.NUM_2 -> kit.applyGearLeverAll(1)
                    Input.Keys.NUM_3 -> kit.applyGearLeverAll(2)
                    Input.Keys.R -> kit.rotateLaserRelays()
                    Input.Keys.SPACE -> mechActive = !mechActive
                    Input.Keys.W -> showWireframe = !showWireframe
                    else -> return false
                }
                return true
            }
        }
    }

    private fun updateSliderFromX(sl: UiSlider, uiX: Float) {
        val t = MathUtils.clamp((uiX - sl.trackRect.x) / sl.trackRect.width, 0f, 1f)
        sl.onDrag(t)
    }

    private fun setActiveStructure(key: String, instantCam: Boolean) {
        if (!kit.structures.containsKey(key)) return
        activeStructKey = key
        kit.structures[key]?.applyExplode(explodeValue)
        setCameraPreset(activeCamKey, instantCam)
    }

    private fun setCameraPreset(camKey: String, instant: Boolean) {
        activeCamKey = camKey
        val p = cameraPresets[activeStructKey]?.get(camKey) ?: cameraPresets["gears"]!!["front"]!!
        camGoalPos.set(p.pos)
        camGoalTarget.set(p.target)
        if (instant) {
            camTarget.set(camGoalTarget)
            syncSphericalFromPos(camGoalPos, camTarget)
            curYaw = targetYaw; curPitch = targetPitch; curDist = targetDist
            camLerpActive = false
        } else {
            camLerpActive = true
        }
    }

    private fun syncSphericalFromPos(pos: Vector3, target: Vector3) {
        val dx = pos.x - target.x
        val dy = pos.y - target.y
        val dz = pos.z - target.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1.6f)
        targetDist = dist
        targetPitch = MathUtils.clamp(kotlin.math.asin((dy / dist).coerceIn(-1f, 1f)), 0.03f, (PI * 0.5 - 0.03).toFloat())
        targetYaw = atan2(dx, dz)
    }

    override fun resize(width: Int, height: Int) {
        camera.viewportWidth = width.toFloat().coerceAtLeast(1f)
        camera.viewportHeight = height.toFloat().coerceAtLeast(1f)
        camera.update()
        uiCam.setToOrtho(false, width.toFloat().coerceAtLeast(1f), height.toFloat().coerceAtLeast(1f))
        uiCam.update()
    }

    override fun render() {
        val dt = Gdx.graphics.deltaTime.coerceAtMost(0.05f)
        time += dt
        frames++

        // Smooth camera preset transition or damped OrbitControls
        if (camLerpActive) {
            val k = 1f - exp(-6.5f * dt)
            camera.position.lerp(camGoalPos, k)
            camTarget.lerp(camGoalTarget, k)
            syncSphericalFromPos(camera.position, camTarget)
            curYaw = targetYaw; curPitch = targetPitch; curDist = targetDist
            if (camera.position.dst(camGoalPos) < 0.02f) {
                camLerpActive = false
            }
        } else {
            val damp = 1f - exp(-10f * dt)
            curYaw += (targetYaw - curYaw) * damp
            curPitch += (targetPitch - curPitch) * damp
            curDist += (targetDist - curDist) * damp
            val cp = cos(curPitch)
            camera.position.set(
                camTarget.x + sin(curYaw) * cp * curDist,
                camTarget.y + sin(curPitch) * curDist,
                camTarget.z + cos(curYaw) * cp * curDist,
            )
        }
        camera.lookAt(camTarget)
        camera.up.set(Vector3.Y)
        camera.update()

        // Update mechanism animations
        kit.updateAnimations(dt, time, mechActive)

        val activeRoot = kit.structures[activeStructKey] ?: return
        kit.prepareDrawLists(activeRoot, renderCtx)

        // 1. Shadow Pass (2048x2048)
        renderCtx.beginShadowPass()
        kit.renderShadowPass(renderCtx)
        renderCtx.endShadowPass()

        // 2. Main Color Pass
        Gdx.gl.glViewport(0, 0, Gdx.graphics.backBufferWidth, Gdx.graphics.backBufferHeight)
        val bg = renderCtx.clearColorSRGB()
        Gdx.gl.glClearColor(bg.r, bg.g, bg.b, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)

        // Draw procedural sand ground
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        Gdx.gl.glCullFace(GL20.GL_BACK)
        val gs = renderCtx.groundShader
        gs.bind()
        renderCtx.sandTexture.bind(0)
        gs.setUniformi("u_sandTex", 0)
        renderCtx.bindCommonLighting(gs, camera.combined, camera.position)
        gs.setUniformMatrix("u_model", identityMatrix)
        groundMesh.render(gs, GL20.GL_TRIANGLES)

        // Draw active architectural structure
        kit.renderColorPass(renderCtx, camera.combined, camera.position, showWireframe)

        // 3. Draw Floating UI Panel (skip when taking clean --snap screenshots? Keep it visible so user can see UI too, or draw it normally)
        renderUiPanel()

        if (snapPath != null && !snapped && frames >= 12) {
            snapped = true
            captureScreenshot(snapPath)
            Gdx.app.exit()
        }
    }

    private fun captureScreenshot(path: String) {
        val w = Gdx.graphics.backBufferWidth
        val h = Gdx.graphics.backBufferHeight
        val pixels = ScreenUtils.getFrameBufferPixels(0, 0, w, h, true)
        val pixmap = Pixmap(w, h, Pixmap.Format.RGBA8888)
        BufferUtils.copy(pixels, 0, pixmap.pixels, pixels.size)
        PixmapIO.writePNG(Gdx.files.absolute(path), pixmap)
        pixmap.dispose()
    }

    // =========================================================================
    // Floating Left UI Panel (matching the HTML layout)
    // =========================================================================

    private fun buildUiLayout() {
        uiButtons.clear()
        uiSliders.clear()

        val h = Gdx.graphics.height.toFloat()
        val px = 16f
        val pw = 276f
        val pad = 12f
        val innerW = pw - pad * 2f
        val topY = h - 16f
        var curY = topY - 32f

        // Header collapse button
        uiButtons.add(
            UiButton(
                rect = Rectangle(px + pw - 34f, topY - 30f, 24f, 24f),
                label = if (panelCollapsed) "+" else "-",
                accent = 4,
            ) { panelCollapsed = !panelCollapsed },
        )

        if (panelCollapsed) {
            panelBounds.set(px, topY - 38f, pw, 38f)
            return
        }

        curY -= 16f // "ESTRUCTURA" label

        val structEntries = listOf(
            "conduit" to "1. Conducto",
            "sun_magnifier" to "2. Emisor Solar",
            "splitter" to "3. Divisor 90",
            "seal_obelisk" to "4. Obelisco",
            "shutter_gate" to "5. Compuerta",
            "launch_pad" to "6. Impulso",
            "sword_altar" to "7. Altar Espada",
            "core_cradle" to "8. Cuna Nucleo",
            "solar_harpoon" to "9. Arpon Solar",
            "floor_stairs" to "10. Escaleras",
            "wall_corner" to "11. Esquina",
            "desert_props" to "12. Desierto",
            "gears" to "Engranajes",
            "laser" to "Rele Laser",
            "plate" to "Placa Presion",
            "platform" to "Plataforma",
            "crate" to "Caja Runica",
            "wall" to "Muro Modular",
            "arch" to "Arco Piedra",
            "capital" to "Pilar+Capitel",
            "small" to "Pilar 3 Pzas",
            "ruin" to "Conjunto Ruina",
        )
        val colW = (innerW - 6f) * 0.5f
        val btnH = 22f
        val gap = 3f

        for (i in structEntries.indices) {
            val col = i % 2
            val bx = px + pad + col * (colW + 6f)
            val (key, label) = structEntries[i]
            uiButtons.add(
                UiButton(
                    rect = Rectangle(bx, curY - btnH, colW, btnH),
                    label = label,
                    active = activeStructKey == key,
                    accent = 0,
                ) { setActiveStructure(key, instantCam = false) },
            )
            if (col == 1 || i == structEntries.lastIndex) curY -= (btnH + gap)
        }
        curY -= 6f

        // Mechanism toggle
        uiButtons.add(
            UiButton(
                rect = Rectangle(px + pad, curY - btnH, innerW, btnH),
                label = "Activar Mecanismo",
                active = mechActive,
                accent = 1,
                badge = if (mechActive) "ON" else "OFF",
            ) { mechActive = !mechActive },
        )
        curY -= (btnH + 8f)

        // Gear puzzle controls
        if (activeStructKey == "gears") {
            val aligned = kit.alignedGearCount()
            curY -= 16f // header line for levers
            val levW = (innerW - 10f) / 3f
            val dotPairs = arrayOf(
                intArrayOf(0x36efff, 0xffcf33),
                intArrayOf(0xffcf33, 0xff584a),
                intArrayOf(0x36efff, 0xff584a),
            )
            for (l in 0 until 3) {
                uiButtons.add(
                    UiButton(
                        rect = Rectangle(px + pad + l * (levW + 5f), curY - 30f, levW, 30f),
                        label = "Pal.${l + 1}",
                        accent = 4,
                        dots = dotPairs[l],
                    ) { kit.applyGearLeverAll(l) },
                )
            }
            curY -= 35f
            uiButtons.add(
                UiButton(
                    rect = Rectangle(px + pad, curY - 24f, colW, 24f),
                    label = "Mezclar",
                    accent = 4,
                ) { kit.scrambleGearPuzzles() },
            )
            uiButtons.add(
                UiButton(
                    rect = Rectangle(px + pad + colW + 6f, curY - 24f, colW, 24f),
                    label = if (aligned == 3) "Alineado!" else "Alinear ($aligned/3)",
                    active = aligned == 3,
                    accent = 3,
                ) { kit.solveGearPuzzles() },
            )
            curY -= 32f
        }

        // Laser / turret rotate button
        if (activeStructKey == "laser" || activeStructKey == "splitter" || activeStructKey == "solar_harpoon" || activeStructKey == "ruin") {
            uiButtons.add(
                UiButton(
                    rect = Rectangle(px + pad, curY - btnH, innerW, btnH),
                    label = "Rotar Torreta (+45)",
                    active = true,
                    accent = 2,
                    badge = "${kit.laserAngleDeg()} deg",
                ) { kit.rotateLaserRelays() },
            )
            curY -= (btnH + 8f)
        }

        // Camera angle presets
        curY -= 16f // "CAMARA" label
        val camEntries = listOf(
            "front" to "Vista 3/4",
            "detail" to "Detalle",
            "back" to "Trasera",
            "top" to "Superior",
        )
        for (i in camEntries.indices) {
            val col = i % 2
            val bx = px + pad + col * (colW + 6f)
            val (ck, cl) = camEntries[i]
            uiButtons.add(
                UiButton(
                    rect = Rectangle(bx, curY - 24f, colW, 24f),
                    label = cl,
                    active = activeCamKey == ck,
                    accent = 0,
                ) { setCameraPreset(ck, instant = false) },
            )
            if (col == 1) curY -= (24f + gap)
        }
        curY -= 6f

        // Explode slider
        val expTrack = Rectangle(px + pad, curY - 26f, innerW, 10f)
        uiSliders.add(
            UiSlider(
                rect = Rectangle(px + pad, curY - 32f, innerW, 32f),
                trackRect = expTrack,
                label = "Separar Piezas",
                valueText = "${(explodeValue * 100f).toInt()}%",
                normValue = explodeValue,
            ) { t ->
                explodeValue = t
                kit.structures[activeStructKey]?.applyExplode(explodeValue)
            },
        )
        curY -= 38f

        // Sun angle slider
        val sunNorm = (sunAngleDeg + 180f) / 360f
        val sunTrack = Rectangle(px + pad, curY - 26f, innerW, 10f)
        uiSliders.add(
            UiSlider(
                rect = Rectangle(px + pad, curY - 32f, innerW, 32f),
                trackRect = sunTrack,
                label = "Angulo de Luz",
                valueText = "${sunAngleDeg.toInt()} deg",
                normValue = sunNorm,
            ) { t ->
                sunAngleDeg = -180f + t * 360f
                renderCtx.updateSunAngle(sunAngleDeg)
            },
        )
        curY -= 40f

        // Wireframe toggle
        uiButtons.add(
            UiButton(
                rect = Rectangle(px + pad, curY - btnH, innerW, btnH),
                label = "Wireframe",
                active = showWireframe,
                accent = 0,
                badge = if (showWireframe) "ON" else "OFF",
            ) { showWireframe = !showWireframe },
        )
        curY -= (btnH + pad)

        panelBounds.set(px, curY, pw, topY - curY)
    }

    private fun renderUiPanel() {
        buildUiLayout()

        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)

        shapes.projectionMatrix = uiCam.combined
        batch.projectionMatrix = uiCam.combined

        // Panel background + buttons + sliders
        shapes.begin(ShapeRenderer.ShapeType.Filled)
        shapes.setColor(0.11f, 0.10f, 0.09f, 0.82f)
        shapes.rect(panelBounds.x, panelBounds.y, panelBounds.width, panelBounds.height)

        // Bottom help pill
        shapes.setColor(0.11f, 0.10f, 0.09f, 0.68f)
        shapes.rect(16f, 14f, 470f, 26f)

        for (btn in uiButtons) {
            when {
                btn.active && btn.accent == 0 -> shapes.setColor(0.96f, 0.62f, 0.04f, 0.30f)
                btn.active && btn.accent == 1 -> shapes.setColor(0.02f, 0.71f, 0.83f, 0.28f)
                btn.active && btn.accent == 2 -> shapes.setColor(0.98f, 0.45f, 0.09f, 0.28f)
                btn.active && btn.accent == 3 -> shapes.setColor(0.06f, 0.73f, 0.51f, 0.30f)
                else -> shapes.setColor(1f, 1f, 1f, 0.07f)
            }
            shapes.rect(btn.rect.x, btn.rect.y, btn.rect.width, btn.rect.height)

            val dots = btn.dots
            if (dots != null) {
                for (di in dots.indices) {
                    val hex = dots[di]
                    shapes.setColor(((hex shr 16) and 0xFF) / 255f, ((hex shr 8) and 0xFF) / 255f, (hex and 0xFF) / 255f, 1f)
                    val cx = btn.rect.x + btn.rect.width * 0.5f + (di - 0.5f) * 14f
                    val cy = btn.rect.y + 7f
                    shapes.circle(cx, cy, 4f, 12)
                }
            }
        }

        for (sl in uiSliders) {
            val tr = sl.trackRect
            shapes.setColor(0.27f, 0.25f, 0.24f, 1f)
            shapes.rect(tr.x, tr.y + 3f, tr.width, 4f)
            shapes.setColor(0.96f, 0.62f, 0.04f, 1f)
            shapes.rect(tr.x, tr.y + 3f, tr.width * sl.normValue, 4f)
            shapes.circle(tr.x + tr.width * sl.normValue, tr.y + 5f, 6f, 14)
        }
        shapes.end()

        // Borders
        shapes.begin(ShapeRenderer.ShapeType.Line)
        shapes.setColor(1f, 1f, 1f, 0.16f)
        shapes.rect(panelBounds.x, panelBounds.y, panelBounds.width, panelBounds.height)
        for (btn in uiButtons) {
            when {
                btn.active && btn.accent == 0 -> shapes.setColor(0.98f, 0.75f, 0.14f, 0.55f)
                btn.active && btn.accent == 1 -> shapes.setColor(0.13f, 0.83f, 0.93f, 0.50f)
                btn.active && btn.accent == 2 -> shapes.setColor(0.98f, 0.57f, 0.24f, 0.50f)
                btn.active && btn.accent == 3 -> shapes.setColor(0.20f, 0.83f, 0.60f, 0.50f)
                else -> shapes.setColor(1f, 1f, 1f, 0.12f)
            }
            shapes.rect(btn.rect.x, btn.rect.y, btn.rect.width, btn.rect.height)
        }
        shapes.end()

        // Text labels
        batch.begin()
        val topY = Gdx.graphics.height - 16f
        font.color = Color(0.99f, 0.90f, 0.54f, 1f)
        font.draw(batch, "Kit Piedra Low-Poly (libGDX)", 28f, topY - 12f)

        if (!panelCollapsed) {
            font.color = Color(0.66f, 0.63f, 0.61f, 1f)
            font.draw(batch, "ESTRUCTURA", 28f, topY - 38f)

            for (btn in uiButtons) {
                font.color = if (btn.active) Color(1f, 0.95f, 0.84f, 1f) else Color(0.90f, 0.89f, 0.87f, 1f)
                val textY = if (btn.dots != null) btn.rect.y + btn.rect.height - 5f else btn.rect.y + btn.rect.height * 0.5f + 5f
                if (btn.badge != null) {
                    font.draw(batch, btn.label, btn.rect.x + 8f, textY)
                    glyphLayout.setText(font, btn.badge)
                    font.color = Color(0.99f, 0.90f, 0.54f, 1f)
                    font.draw(batch, btn.badge, btn.rect.x + btn.rect.width - glyphLayout.width - 8f, textY)
                } else {
                    glyphLayout.setText(font, btn.label)
                    font.draw(batch, btn.label, btn.rect.x + (btn.rect.width - glyphLayout.width) * 0.5f, textY)
                }
            }

            for (sl in uiSliders) {
                font.color = Color(0.66f, 0.63f, 0.61f, 1f)
                font.draw(batch, sl.label, sl.rect.x, sl.rect.y + sl.rect.height - 2f)
                glyphLayout.setText(font, sl.valueText)
                font.color = Color(0.99f, 0.90f, 0.54f, 1f)
                font.draw(batch, sl.valueText, sl.rect.x + sl.rect.width - glyphLayout.width, sl.rect.y + sl.rect.height - 2f)
            }
        }

        font.color = Color(0.90f, 0.88f, 0.85f, 0.9f)
        font.draw(batch, "Arrastrar: Orbitar | Rueda: Zoom | Clic/1-2-3: Palancas | R: Rele | W: Wire", 26f, 31f)
        batch.end()

        Gdx.gl.glDisable(GL20.GL_BLEND)
    }

    override fun dispose() {
        renderCtx.dispose()
        kit.dispose()
        groundMesh.dispose()
        shapes.dispose()
        batch.dispose()
        shapeShader.dispose()
        batchShader.dispose()
        font.dispose()
    }

    companion object {
        private const val UI_SHAPE_VERT = """
in vec4 a_position;
in vec4 a_color;
uniform mat4 u_projModelView;
out vec4 v_col;
void main() {
    gl_Position = u_projModelView * a_position;
    v_col = a_color;
}
"""
        private const val UI_SHAPE_FRAG = """
in vec4 v_col;
out vec4 fragColor;
void main() {
    fragColor = v_col;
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
    v_color.a = v_color.a * (255.0 / 254.0);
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
