package jam.colossusawake.web

import com.github.xpenatan.gdx.teavm.backends.web.WebApplication
import com.github.xpenatan.gdx.teavm.backends.web.WebApplicationConfiguration
import jam.colossusawake.game.ColossusAwake
import jam.colossusawake.game.Gamepad
import jam.colossusawake.game.GamepadSource
import org.teavm.jso.JSBody

fun main() {
    val mobile = prepareMobilePage()
    val config = WebApplicationConfiguration().apply {
        width = 0
        height = 0
        useGL30 = true
        // Mobile viewport meta switches the page to CSS pixels (~844x390 in landscape);
        // scale the WebGL backing buffer by devicePixelRatio so mobile renders at native resolution.
        usePhysicalPixels = mobile
    }
    Gamepad.source = GamepadSource { raw ->
        if (!pollPad()) return@GamepadSource false
        Gamepad.playStation = padValue(20) > 0f
        for (i in raw.indices) raw[i] = padValue(i)
        true
    }
    WebApplication(ColossusAwake(touchScreen = mobile, softwareRenderer = { isSoftwareRenderer() }), config)
}

// Query the game's existing context after creation. Hidden renderer details are inconclusive.
@JSBody(script = """
    try {
        var canvas = document.getElementById('canvas') || document.querySelector('canvas');
        var gl = canvas && canvas.getContext('webgl2');
        if (!gl) return false;
        var info = gl.getExtension('WEBGL_debug_renderer_info');
        var name = gl.getParameter(info ? info.UNMASKED_RENDERER_WEBGL : gl.RENDERER);
        return /swiftshader|llvmpipe|softpipe|swrast|software rasterizer|microsoft basic render driver|lavapipe/i.test(name);
    } catch (e) {
        return false;
    }
""")
private external fun isSoftwareRenderer(): Boolean

/**
 * Detects a touch-first device (phone/tablet). When found, configures mobile viewport & web-app
 * meta tags, forces landscape orientation with a rotate prompt overlay, and requests fullscreen
 * on user interaction. Returns whether touch controls should show.
 */
@JSBody(
    script = """
        var coarse = window.matchMedia && window.matchMedia('(pointer: coarse)').matches;
        var touch = (navigator.maxTouchPoints || 0) > 0 || ('ontouchstart' in window);
        var mobile = coarse && touch;
        if (!mobile) return false;

        function setMeta(name, content) {
            var m = document.querySelector('meta[name="' + name + '"]');
            if (!m) {
                m = document.createElement('meta');
                m.name = name;
                document.head.appendChild(m);
            }
            m.content = content;
        }
        setMeta('viewport', 'width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no, viewport-fit=cover');
        setMeta('apple-mobile-web-app-capable', 'yes');
        setMeta('mobile-web-app-capable', 'yes');
        setMeta('apple-mobile-web-app-status-bar-style', 'black-translucent');
        setMeta('theme-color', '#000000');

        var style = document.createElement('style');
        style.textContent = [
            'html, body {',
            '  width: 100%; height: 100%; height: 100dvh;',
            '  margin: 0; padding: 0; overflow: hidden; background: #000;',
            '  position: fixed; inset: 0;',
            '  touch-action: none; overscroll-behavior: none;',
            '  user-select: none; -webkit-user-select: none; -webkit-touch-callout: none;',
            '}',
            '#canvas { display: block; touch-action: none; }',
            '#rotate-overlay {',
            '  position: fixed; inset: 0; z-index: 9999;',
            '  display: none; flex-direction: column; align-items: center; justify-content: center;',
            '  background: radial-gradient(circle at center, #181920 0%, #0d0e12 75%);',
            '  color: #f3e4cc; font-family: system-ui, -apple-system, sans-serif;',
            '  text-align: center; padding: 28px; box-sizing: border-box;',
            '  touch-action: none;',
            '}',
            '#rotate-overlay .rot-icon {',
            '  width: 72px; height: 72px; margin-bottom: 20px;',
            '  animation: rotHint 2.2s ease-in-out infinite;',
            '}',
            '@keyframes rotHint {',
            '  0%, 20% { transform: rotate(0deg); }',
            '  55%, 80% { transform: rotate(-90deg); }',
            '  100% { transform: rotate(0deg); }',
            '}',
            '#rotate-overlay .rot-title {',
            '  font-size: 20px; font-weight: 700; letter-spacing: 0.12em;',
            '  color: #e8a84c; margin-bottom: 10px;',
            '}',
            '#rotate-overlay .rot-hint {',
            '  font-size: 14px; color: #c7bba6; max-width: 280px; line-height: 1.45;',
            '}',
            '#rotate-overlay .rot-btn {',
            '  margin-top: 22px; padding: 12px 22px; border-radius: 6px;',
            '  background: rgba(232, 168, 76, 0.16); color: #f6dcb2;',
            '  border: 2px solid #e8a84c; font-size: 13px; font-weight: 700;',
            '  letter-spacing: 0.10em; cursor: pointer;',
            '}',
            '#fs-btn {',
            '  position: fixed;',
            '  top: max(12px, env(safe-area-inset-top));',
            '  right: max(12px, env(safe-area-inset-right));',
            '  width: 44px; height: 44px; z-index: 9000;',
            '  display: none; align-items: center; justify-content: center;',
            '  background: rgba(13, 14, 18, 0.84); border: 2px solid #e8a84c;',
            '  border-radius: 8px; padding: 0; margin: 0; cursor: pointer;',
            '  box-shadow: 0 2px 10px rgba(0, 0, 0, 0.55);',
            '  touch-action: manipulation;',
            '}'
        ].join('\n');
        document.head.appendChild(style);

        function isFullscreen() {
            return !!(
                document.fullscreenElement ||
                document.webkitFullscreenElement ||
                document.mozFullScreenElement ||
                document.msFullscreenElement
            );
        }

        function canFullscreen() {
            var el = document.documentElement;
            return !!(
                el.requestFullscreen ||
                el.webkitRequestFullscreen ||
                el.mozRequestFullScreen ||
                el.msRequestFullscreen
            );
        }

        function lockLandscape() {
            try {
                if (screen && screen.orientation && screen.orientation.lock) {
                    var p = screen.orientation.lock('landscape');
                    if (p && p.catch) p.catch(function() {});
                }
            } catch (err) {}
        }

        function dispatchResize() {
            try {
                window.dispatchEvent(new Event('resize'));
            } catch (err) {}
        }

        function enterFullscreenLandscape() {
            var el = document.documentElement;
            if (isFullscreen()) {
                lockLandscape();
                dispatchResize();
                return;
            }
            var req = null;
            try {
                if (el.requestFullscreen) {
                    try {
                        req = el.requestFullscreen({ navigationUI: 'hide' });
                    } catch (e1) {
                        req = el.requestFullscreen();
                    }
                } else if (el.webkitRequestFullscreen) {
                    req = el.webkitRequestFullscreen();
                } else if (el.mozRequestFullScreen) {
                    req = el.mozRequestFullScreen();
                } else if (el.msRequestFullscreen) {
                    req = el.msRequestFullscreen();
                }
            } catch (e2) {
                req = null;
            }
            if (req && typeof req.then === 'function') {
                req.then(
                    function() { lockLandscape(); dispatchResize(); },
                    function() { lockLandscape(); }
                );
            } else {
                lockLandscape();
                dispatchResize();
            }
        }

        var fsSupported = canFullscreen();

        var overlay = document.createElement('div');
        overlay.id = 'rotate-overlay';
        overlay.innerHTML =
            '<svg class="rot-icon" viewBox="0 0 64 64" fill="none" xmlns="http://www.w3.org/2000/svg">' +
            '  <rect x="18" y="8" width="28" height="48" rx="5" stroke="#e8a84c" stroke-width="3.5" fill="#14161d"/>' +
            '  <circle cx="32" cy="49" r="2.2" fill="#e8a84c"/>' +
            '  <path d="M10 28 C10 17 18 10 27 10" stroke="#e8a84c" stroke-width="2.5" stroke-linecap="round"/>' +
            '  <path d="M7 24 L10 30 L15 26" stroke="#e8a84c" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"/>' +
            '</svg>' +
            '<div class="rot-title">ROTATE TO LANDSCAPE</div>' +
            '<div class="rot-hint">' +
            (fsSupported
                ? 'Turn your device sideways and tap to play in fullscreen.'
                : 'Turn your device sideways for landscape gameplay.') +
            '</div>' +
            (fsSupported ? '<button type="button" class="rot-btn">ENTER FULLSCREEN</button>' : '');
        document.body.appendChild(overlay);

        function stopOnly(e) {
            e.stopPropagation();
        }
        function handleOverlayTap(e) {
            e.preventDefault();
            e.stopPropagation();
            enterFullscreenLandscape();
        }
        overlay.addEventListener('touchstart', stopOnly, false);
        overlay.addEventListener('touchend', handleOverlayTap, false);
        overlay.addEventListener('click', handleOverlayTap, false);

        var fsBtn = null;
        if (fsSupported) {
            fsBtn = document.createElement('button');
            fsBtn.id = 'fs-btn';
            fsBtn.type = 'button';
            fsBtn.setAttribute('aria-label', 'Enter fullscreen');
            fsBtn.innerHTML =
                '<svg width="22" height="22" viewBox="0 0 24 24" fill="none" xmlns="http://www.w3.org/2000/svg">' +
                '  <path d="M4 9V4H9M15 4H20V9M20 15V20H15M9 20H4V15" stroke="#e8a84c" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>' +
                '</svg>';
            document.body.appendChild(fsBtn);

            function handleFsTap(e) {
                e.preventDefault();
                e.stopPropagation();
                userExited = false;
                enterFullscreenLandscape();
            }
            fsBtn.addEventListener('touchstart', stopOnly, false);
            fsBtn.addEventListener('touchend', handleFsTap, false);
            fsBtn.addEventListener('click', handleFsTap, false);
        }

        var enteredOnce = false;
        var userExited = false;

        function syncOverlay() {
            var portrait = window.innerHeight > window.innerWidth;
            overlay.style.display = portrait ? 'flex' : 'none';
            if (fsBtn) {
                fsBtn.style.display = (!portrait && !isFullscreen()) ? 'flex' : 'none';
            }
        }

        function onFullscreenChange() {
            if (isFullscreen()) {
                enteredOnce = true;
                userExited = false;
            } else if (enteredOnce) {
                userExited = true;
            }
            syncOverlay();
            dispatchResize();
        }

        window.addEventListener('touchend', function(e) {
            if (overlay.contains(e.target) || (fsBtn && fsBtn.contains(e.target))) return;
            if (!isFullscreen() && !userExited && window.innerWidth >= window.innerHeight) {
                enterFullscreenLandscape();
            }
        }, { capture: true, passive: true });

        window.addEventListener('resize', syncOverlay, false);
        window.addEventListener('orientationchange', function() {
            syncOverlay();
            dispatchResize();
            setTimeout(function() { syncOverlay(); dispatchResize(); }, 150);
        }, false);
        document.addEventListener('fullscreenchange', onFullscreenChange, false);
        document.addEventListener('webkitfullscreenchange', onFullscreenChange, false);
        if (window.visualViewport) {
            window.visualViewport.addEventListener('resize', function() {
                syncOverlay();
                dispatchResize();
            }, false);
        }

        syncOverlay();
        if (window.requestAnimationFrame) {
            window.requestAnimationFrame(function() { syncOverlay(); dispatchResize(); });
        }
        setTimeout(function() { syncOverlay(); dispatchResize(); }, 150);

        return true;
    """,
)
private external fun prepareMobilePage(): Boolean

/** Snapshots the first pad with the browser's standard (Xbox) mapping into window.__amPad, in [Gamepad]'s order. */
@JSBody(
    script = """
        var pads = navigator.getGamepads ? navigator.getGamepads() : null;
        if (!pads) return false;
        for (var i = 0; i < pads.length; i++) {
            var p = pads[i];
            if (!p || !p.connected || p.mapping !== 'standard') continue;
            var o = window.__amPad || (window.__amPad = new Float32Array(21));
            o[20] = /054c|dualsense|dualshock|playstation|sony interactive/i.test(p.id) ? 1 : 0;
            var b = p.buttons, a = p.axes;
            function v(k) { return b[k] ? (b[k].value || (b[k].pressed ? 1 : 0)) : 0; }
            for (var k = 0; k < 4; k++) o[k] = a[k] || 0;
            o[4] = v(6);
            o[5] = v(7);
            var map = [0, 1, 2, 3, 4, 5, 8, 9, 10, 11, 12, 13, 14, 15];
            for (var j = 0; j < map.length; j++) o[6 + j] = v(map[j]);
            return true;
        }
        return false;
    """,
)
private external fun pollPad(): Boolean

@JSBody(params = ["i"], script = "return window.__amPad[i];")
private external fun padValue(i: Int): Float
