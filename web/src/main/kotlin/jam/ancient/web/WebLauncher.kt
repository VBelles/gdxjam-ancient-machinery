package jam.ancient.web

import com.github.xpenatan.gdx.teavm.backends.web.WebApplication
import com.github.xpenatan.gdx.teavm.backends.web.WebApplicationConfiguration
import jam.ancient.AncientMachinery
import org.teavm.jso.JSBody

fun main() {
    val config = WebApplicationConfiguration().apply {
        width = 0
        height = 0
        useGL30 = true
    }
    WebApplication(AncientMachinery(touchControlsEnabled = prepareMobilePage()), config)
}

/**
 * Detects a touch-first device (phone/tablet). When found, adds a proper viewport so the
 * page isn't zoomed out or pinch-zoomed while playing. Returns whether touch controls should show.
 */
@JSBody(
    script = """
        var coarse = window.matchMedia && window.matchMedia('(pointer: coarse)').matches;
        var touch = (navigator.maxTouchPoints || 0) > 0 || ('ontouchstart' in window);
        var mobile = coarse && touch;
        if (mobile) {
            var meta = document.createElement('meta');
            meta.name = 'viewport';
            meta.content = 'width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no, viewport-fit=cover';
            document.head.appendChild(meta);
            document.body.style.touchAction = 'none';
            document.body.style.webkitUserSelect = 'none';
            document.body.style.userSelect = 'none';
        }
        return mobile;
    """,
)
private external fun prepareMobilePage(): Boolean
