package jam.ancient.lwjgl3

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import jam.ancient.AncientMachinery
import jam.ancient.StyleLabApp
import jam.ancient.kit.KitGameApp
import jam.ancient.kit.KitSceneApp
import jam.ancient.kit.KitShowcaseApp

fun main(args: Array<String>) {
    val inspectArg = args.firstOrNull { it == "--inspect" || it.startsWith("--inspect=") }
    val snapArg = args.firstOrNull { it.startsWith("--snap=") }
    val structArg = args.firstOrNull { it.startsWith("--struct=") }
    val styleLab = "--stylelab" in args
    val kitShowcase = "--kit" in args
    val kitScene = "--scene" in args
    val legacy = "--legacy" in args
    val stageArg = args.firstOrNull { it.startsWith("--stage=") }?.substringAfter('=')?.toIntOrNull()
    val colossusFight = "--colossus" in args || stageArg != null || (!legacy && !styleLab && !kitShowcase && !kitScene)
    val config = Lwjgl3ApplicationConfiguration().apply {
        setTitle(
            when {
                colossusFight -> "Ancient Machinery"
                kitScene -> "Ancient Machinery — Escena Kit + Rogue"
                kitShowcase -> "Kit Arquitectónico Low-Poly (libGDX)"
                styleLab -> "Ancient Machinery — Style Lab"
                else -> "Ancient Machinery"
            },
        )
        setWindowedMode(1280, 720)
        if (inspectArg != null || styleLab || kitShowcase || kitScene || colossusFight) setWindowPosition(80, 80)
        setBackBufferConfig(8, 8, 8, 8, 24, 0, 4)
        useVsync(false)
        setOpenGLEmulation(Lwjgl3ApplicationConfiguration.GLEmulation.GL30, 3, 2)
    }
    if (colossusFight) {
        val snapPath = snapArg?.substringAfter('=', "")?.takeIf { it.isNotEmpty() }
        val cam = args.firstOrNull { it.startsWith("--cam=") }?.substringAfter('=')?.split(',')?.map { it.toFloat() }?.toFloatArray()
        val phase = args.firstOrNull { it.startsWith("--phase=") }?.substringAfter('=')
        val snapTime = args.firstOrNull { it.startsWith("--t=") }?.substringAfter('=')?.toFloat() ?: 0f
        val at = args.firstOrNull { it.startsWith("--at=") }?.substringAfter('=')?.split(',')?.map { it.toFloat() }?.toFloatArray()
        val stage = stageArg ?: if ("--colossus" in args) 3 else 1
        Lwjgl3Application(KitGameApp(snapPath = snapPath, debugCam = cam, startStage = stage, startPhase = phase, startAt = at, snapTime = snapTime), config)
        return
    }
    if (kitScene) {
        val snapPath = snapArg?.substringAfter('=', "")?.takeIf { it.isNotEmpty() }
        Lwjgl3Application(KitSceneApp(snapPath = snapPath), config)
        return
    }
    if (kitShowcase) {
        val snapPath = snapArg?.substringAfter('=', "")?.takeIf { it.isNotEmpty() }
        val initialStruct = structArg?.substringAfter('=', "")?.takeIf { it.isNotEmpty() } ?: "gears"
        Lwjgl3Application(KitShowcaseApp(initialStruct = initialStruct, snapPath = snapPath), config)
        return
    }
    if (styleLab) {
        val snapPath = snapArg?.substringAfter('=', "")?.takeIf { it.isNotEmpty() }
        Lwjgl3Application(StyleLabApp(snapPath), config)
        return
    }
    // --touch previews the mobile on-screen controls with the mouse.
    val game = AncientMachinery(touchControlsEnabled = "--touch" in args)
    if (inspectArg != null) {
        val port = inspectArg.substringAfter('=', "").toIntOrNull() ?: DebugInspector.DEFAULT_PORT
        DebugInspector(game, port)
    }
    Lwjgl3Application(game, config)
}
