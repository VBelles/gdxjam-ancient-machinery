package jam.ancient.lwjgl3

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import jam.ancient.InstancingSpike

fun main() {
    val config = Lwjgl3ApplicationConfiguration().apply {
        setTitle("Ancient Machinery")
        setWindowedMode(1280, 720)
        useVsync(false)
        setOpenGLEmulation(Lwjgl3ApplicationConfiguration.GLEmulation.GL30, 3, 2)
    }
    Lwjgl3Application(InstancingSpike(), config)
}
