package jam.ancient.web

import com.github.xpenatan.gdx.teavm.backends.web.WebApplication
import com.github.xpenatan.gdx.teavm.backends.web.WebApplicationConfiguration
import jam.ancient.AncientMachinery

fun main() {
    val config = WebApplicationConfiguration().apply {
        width = 0
        height = 0
    }
    WebApplication(AncientMachinery(), config)
}
