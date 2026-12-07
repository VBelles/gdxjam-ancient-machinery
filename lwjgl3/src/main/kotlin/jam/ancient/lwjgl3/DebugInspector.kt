package jam.ancient.lwjgl3

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.PixmapIO
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import jam.ancient.AncientMachinery
import java.io.File
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater

/**
 * Localhost-only debug inspector for automated visual & gameplay verification.
 * Activated via `--inspect` (or `--inspect=PORT`, default 18472).
 *
 * Endpoints:
 *   GET /state
 *   GET /screenshot?out=/abs/path.png
 *   GET /camera?yaw=&pitch=&dist=&overview=&preset=
 *   GET /player?x=&y=&z=&reset=true
 *   GET /colossus?walking=&seed=
 *   GET /input?mx=&my=&jump=&sprint=&dur=
 */
class DebugInspector(private val game: AncientMachinery, port: Int = DEFAULT_PORT) {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", port), 0)
    private val pending = ConcurrentLinkedQueue<() -> Unit>()

    init {
        game.onAfterRender = {
            while (true) {
                val task = pending.poll() ?: break
                task()
            }
        }

        handle("/state") { _ ->
            onRenderThread { game.stateJson() }
        }
        handle("/camera") { q ->
            onRenderThread {
                q["preset"]?.let { game.applyPreset(it) }
                game.setCameraControl(
                    yaw = q["yaw"]?.toFloatOrNull(),
                    pitch = q["pitch"]?.toFloatOrNull(),
                    dist = q["dist"]?.toFloatOrNull(),
                    overview = q["overview"]?.toBooleanStrictOrNull(),
                )
                game.stateJson()
            }
        }
        handle("/player") { q ->
            onRenderThread {
                if (q["reset"] == "true") {
                    game.resetPlayer()
                } else {
                    val x = q["x"]?.toFloatOrNull()
                    val z = q["z"]?.toFloatOrNull()
                    if (x != null && z != null) game.setPlayerPos(x, q["y"]?.toFloatOrNull(), z)
                }
                game.stateJson()
            }
        }
        handle("/colossus") { q ->
            onRenderThread {
                game.setColossusControl(
                    walking = q["walking"]?.toBooleanStrictOrNull(),
                    newSeed = q["seed"]?.toLongOrNull(),
                    triggerStep = q["step"]?.toBooleanStrictOrNull(),
                    triggerHit = q["hit"]?.toBooleanStrictOrNull(),
                )
                game.stateJson()
            }
        }
        handle("/input") { q ->
            onRenderThread {
                game.setScriptedInput(
                    mx = q["mx"]?.toFloatOrNull() ?: 0f,
                    my = q["my"]?.toFloatOrNull() ?: 0f,
                    jump = q["jump"]?.toBooleanStrictOrNull() ?: false,
                    sprint = q["sprint"]?.toBooleanStrictOrNull() ?: false,
                    duration = q["dur"]?.toFloatOrNull() ?: 0.5f,
                    attack = q["attack"]?.toBooleanStrictOrNull() ?: false,
                    lock = q["lock"]?.toBooleanStrictOrNull(),
                )
                game.stateJson()
            }
        }
        handle("/interact") { _ ->
            onRenderThread {
                game.handleInteract()
                game.stateJson()
            }
        }
        handle("/screenshot") { q ->
            val outPath = q["out"] ?: File(System.getProperty("java.io.tmpdir"), "ancient_frame.png").absolutePath
            onRenderThread {
                val w = Gdx.graphics.backBufferWidth
                val h = Gdx.graphics.backBufferHeight
                val pixmap = Pixmap.createFromFrameBuffer(0, 0, w, h)
                val file = File(outPath)
                file.parentFile?.mkdirs()
                PixmapIO.writePNG(FileHandle(file), pixmap, Deflater.DEFAULT_COMPRESSION, true)
                pixmap.dispose()
                "{\"path\":\"${file.absolutePath.replace("\\", "\\\\")}\",\"width\":$w,\"height\":$h}"
            }
        }

        server.executor = Executors.newCachedThreadPool { r -> Thread(r, "debug-inspector").apply { isDaemon = true } }
        server.start()
        Runtime.getRuntime().addShutdownHook(Thread { server.stop(0) })
        println("[inspector] listening on http://127.0.0.1:$port")
    }

    private fun handle(path: String, fn: (Map<String, String>) -> String) {
        server.createContext(path) { ex ->
            try {
                val q = parseQuery(ex.requestURI.rawQuery)
                respond(ex, fn(q), 200)
            } catch (t: Throwable) {
                t.printStackTrace()
                val msg = (t.message ?: t.javaClass.simpleName).replace("\"", "'")
                respond(ex, "{\"error\":\"$msg\"}", 500)
            }
        }
    }

    private fun <T> onRenderThread(block: () -> T): T {
        val future = CompletableFuture<T>()
        pending.add {
            try {
                future.complete(block())
            } catch (t: Throwable) {
                future.completeExceptionally(t)
            }
        }
        return future.get(5, TimeUnit.SECONDS)
    }

    private fun respond(ex: HttpExchange, body: String, status: Int) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        ex.responseHeaders.set("Content-Type", "application/json; charset=utf-8")
        ex.sendResponseHeaders(status, bytes.size.toLong())
        ex.responseBody.use { it.write(bytes) }
    }

    private fun parseQuery(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split('&').mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else URLDecoder.decode(pair.substring(0, idx), "UTF-8") to URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
        }.toMap()
    }

    companion object {
        const val DEFAULT_PORT = 18472
    }
}
