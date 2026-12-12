package jam.colossusawake.lwjgl3

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import jam.colossusawake.game.ColossusAwake
import jam.colossusawake.game.Gamepad
import jam.colossusawake.game.GamepadSource
import org.lwjgl.glfw.GLFW
import org.lwjgl.glfw.GLFWGamepadState
import java.io.File

/**
 * Debug flags: --stage=0..4 (title, puzzles, solved puzzles, fight, awakening; title by default), --phase=swarm|harpoon|kneel|victory,
 * --cmd="kneel;heal" runs debug console commands at start (T opens the console in game), --at=x,z[,y] to place the player, --cam=yaw,pitch,dist[,x,y,z] to pin the camera, --snap=out.png --t=seconds, --touch shows the phone controls.
 */
fun main(args: Array<String>) {
    if (restartOnFirstThreadIfNeeded(args)) return
    fun arg(name: String): String? = args.firstOrNull { it.startsWith("--$name=") }?.substringAfter('=')
    fun floats(name: String): FloatArray? = arg(name)?.split(',')?.map { it.toFloat() }?.toFloatArray()

    val config = Lwjgl3ApplicationConfiguration().apply {
        setTitle("Colossus Awake")
        val size = arg("size")?.split('x')?.map { it.toInt() }
        setWindowedMode(size?.get(0) ?: 1280, size?.get(1) ?: 720)
        setWindowPosition(80, 80)
        setBackBufferConfig(8, 8, 8, 8, 24, 0, 4)
        useVsync(true)
        setForegroundFPS(Lwjgl3ApplicationConfiguration.getDisplayMode().refreshRate + 1)
        setOpenGLEmulation(Lwjgl3ApplicationConfiguration.GLEmulation.GL30, 3, 2)
    }
    val game = ColossusAwake(
        snapPath = arg("snap")?.takeIf { it.isNotEmpty() },
        debugCam = floats("cam"),
        startStage = arg("stage")?.toIntOrNull() ?: 0,
        startPhase = arg("phase"),
        startCommands = arg("cmd"),
        startAt = floats("at"),
        snapTime = arg("t")?.toFloat() ?: 0f,
        touchScreen = "--touch" in args,
    )
    Gamepad.source = glfwGamepad()
    Lwjgl3Application(game, config)
}

/** Relaunches the JVM with -XstartOnFirstThread on macOS so `java -jar` works without extra flags. */
private fun restartOnFirstThreadIfNeeded(args: Array<String>): Boolean {
    if (!System.getProperty("os.name").startsWith("Mac", ignoreCase = true)) return false
    if (System.getenv("JAVA_STARTED_ON_FIRST_THREAD_${ProcessHandle.current().pid()}") == "1") return false
    if (System.getProperty("jvmRestarted") == "true") return false
    val javaBin = File(System.getProperty("java.home"), "bin/java")
    if (!javaBin.canExecute()) return false
    val cmd = buildList {
        add(javaBin.absolutePath)
        add("-XstartOnFirstThread")
        add("-DjvmRestarted=true")
        add("-cp")
        add(System.getProperty("java.class.path"))
        add("jam.colossusawake.lwjgl3.Lwjgl3LauncherKt")
        addAll(args)
    }
    ProcessBuilder(cmd).inheritIO().start().waitFor()
    return true
}

/** GLFW's built-in mappings already present every known pad in the Xbox layout. */
private fun glfwGamepad(): GamepadSource {
    val state = GLFWGamepadState.create()
    var current = -1
    val buttons = intArrayOf(
        GLFW.GLFW_GAMEPAD_BUTTON_A, GLFW.GLFW_GAMEPAD_BUTTON_B, GLFW.GLFW_GAMEPAD_BUTTON_X, GLFW.GLFW_GAMEPAD_BUTTON_Y,
        GLFW.GLFW_GAMEPAD_BUTTON_LEFT_BUMPER, GLFW.GLFW_GAMEPAD_BUTTON_RIGHT_BUMPER, GLFW.GLFW_GAMEPAD_BUTTON_BACK, GLFW.GLFW_GAMEPAD_BUTTON_START,
        GLFW.GLFW_GAMEPAD_BUTTON_LEFT_THUMB, GLFW.GLFW_GAMEPAD_BUTTON_RIGHT_THUMB, GLFW.GLFW_GAMEPAD_BUTTON_DPAD_UP, GLFW.GLFW_GAMEPAD_BUTTON_DPAD_DOWN,
        GLFW.GLFW_GAMEPAD_BUTTON_DPAD_LEFT, GLFW.GLFW_GAMEPAD_BUTTON_DPAD_RIGHT,
    )
    return GamepadSource { raw ->
        for (jid in GLFW.GLFW_JOYSTICK_1..GLFW.GLFW_JOYSTICK_LAST) {
            if (!GLFW.glfwJoystickIsGamepad(jid) || !GLFW.glfwGetGamepadState(jid, state)) continue
            if (current != jid) {
                current = jid
                val name = GLFW.glfwGetGamepadName(jid).orEmpty().lowercase()
                Gamepad.playStation = "playstation" in name || "dualsense" in name || "dualshock" in name ||
                    "ps4" in name || "ps5" in name
            }
            for (i in 0 until 4) raw[i] = state.axes(i)
            raw[Gamepad.LT] = (state.axes(GLFW.GLFW_GAMEPAD_AXIS_LEFT_TRIGGER) + 1f) * 0.5f
            raw[Gamepad.RT] = (state.axes(GLFW.GLFW_GAMEPAD_AXIS_RIGHT_TRIGGER) + 1f) * 0.5f
            for ((i, b) in buttons.withIndex()) raw[6 + i] = state.buttons(b).toFloat()
            return@GamepadSource true
        }
        current = -1
        false
    }
}
