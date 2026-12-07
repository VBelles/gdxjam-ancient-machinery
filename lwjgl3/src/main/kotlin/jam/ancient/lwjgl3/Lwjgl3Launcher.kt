package jam.ancient.lwjgl3

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import jam.ancient.AncientMachinery

fun main(args: Array<String>) {
    val inspectArg = args.firstOrNull { it == "--inspect" || it.startsWith("--inspect=") }
    val config = Lwjgl3ApplicationConfiguration().apply {
        setTitle("Ancient Machinery")
        setWindowedMode(1280, 720)
        if (inspectArg != null) setWindowPosition(80, 80)
        useVsync(false)
        setOpenGLEmulation(Lwjgl3ApplicationConfiguration.GLEmulation.GL30, 3, 2)
    }
    // --touch previews the mobile on-screen controls with the mouse.
    val game = AncientMachinery(touchControlsEnabled = "--touch" in args)
    if (inspectArg != null) {
        val port = inspectArg.substringAfter('=', "").toIntOrNull() ?: DebugInspector.DEFAULT_PORT
        DebugInspector(game, port)
    }
    Lwjgl3Application(game, config)
}
