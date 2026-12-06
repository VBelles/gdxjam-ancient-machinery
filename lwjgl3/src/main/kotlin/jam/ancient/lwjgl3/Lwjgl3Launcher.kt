package jam.ancient.lwjgl3

import com.badlogic.gdx.backends.lwjgl3.Lwjgl3Application
import com.badlogic.gdx.backends.lwjgl3.Lwjgl3ApplicationConfiguration
import jam.ancient.AncientMachinery

fun main() {
    val config = Lwjgl3ApplicationConfiguration().apply {
        setTitle("Ancient Machinery")
        setWindowedMode(1280, 720)
        useVsync(true)
    }
    Lwjgl3Application(AncientMachinery(), config)
}
