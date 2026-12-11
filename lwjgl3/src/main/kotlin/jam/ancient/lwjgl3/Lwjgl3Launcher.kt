package jam.ancient.lwjgl3

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import jam.ancient.game.AncientMachinery

/**
 * Debug flags: --stage=1..4 (puzzles, solved puzzles, fight, awakening), --phase=swarm|harpoon|kneel|victory,
 * --at=x,z[,y] to place the player, --cam=yaw,pitch,dist[,x,y,z] to pin the camera, --snap=out.png --t=seconds.
 */
fun main(args: Array<String>) {
    fun arg(name: String): String? = args.firstOrNull { it.startsWith("--$name=") }?.substringAfter('=')
    fun floats(name: String): FloatArray? = arg(name)?.split(',')?.map { it.toFloat() }?.toFloatArray()

    val config = Lwjgl3ApplicationConfiguration().apply {
        setTitle("Ancient Machinery")
        setWindowedMode(1280, 720)
        setWindowPosition(80, 80)
        setBackBufferConfig(8, 8, 8, 8, 24, 0, 4)
        useVsync(false)
        setOpenGLEmulation(Lwjgl3ApplicationConfiguration.GLEmulation.GL30, 3, 2)
    }
    val game = AncientMachinery(
        snapPath = arg("snap")?.takeIf { it.isNotEmpty() },
        debugCam = floats("cam"),
        startStage = arg("stage")?.toIntOrNull() ?: 1,
        startPhase = arg("phase"),
        startAt = floats("at"),
        snapTime = arg("t")?.toFloat() ?: 0f,
    )
    Lwjgl3Application(game, config)
}
