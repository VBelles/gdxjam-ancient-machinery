package jam.colossusawake.game

import com.badlogic.gdx.Input
import com.badlogic.gdx.graphics.Color

/** Typed debug commands: T opens it, Enter runs the line, Up recalls the last one, Esc closes. */
class DebugConsole(private val ui: Ui) {
    var open = false
        private set

    private class Command(val help: String, val run: (List<String>) -> String)

    private val commands = LinkedHashMap<String, Command>()
    private val line = StringBuilder()
    private val log = ArrayDeque<String>()
    private var last = ""
    private var swallowT = false

    fun command(name: String, help: String, run: (args: List<String>) -> String) {
        commands[name] = Command(help, run)
    }

    fun keyDown(key: Int): Boolean {
        if (!open) {
            if (key != Input.Keys.T) return false
            open = true
            swallowT = true
            return true
        }
        when (key) {
            Input.Keys.ESCAPE -> open = false
            Input.Keys.ENTER, Input.Keys.NUMPAD_ENTER -> execute()
            Input.Keys.BACKSPACE -> if (line.isNotEmpty()) line.setLength(line.length - 1)
            Input.Keys.UP -> { line.setLength(0); line.append(last) }
        }
        return true
    }

    fun keyTyped(c: Char): Boolean {
        if (!open) return false
        if (swallowT) {
            swallowT = false
            if (c == 't' || c == 'T') return true
        }
        if (c >= ' ' && line.length < MAX_LINE) line.append(c)
        return true
    }

    /** Runs one command line as if typed, e.g. from the launcher's --cmd flag. */
    fun run(text: String) {
        line.setLength(0)
        line.append(text)
        execute()
    }

    private fun execute() {
        val text = line.toString().trim()
        line.setLength(0)
        if (text.isEmpty()) return
        last = text
        say("> $text")
        val words = text.lowercase().split(Regex("\\s+"))
        val name = words.first()
        val out = when {
            name == "help" -> commands.entries.joinToString("   ") { "${it.key}${it.value.help.let { h -> if (h.startsWith("<")) " $h" else "" }}" }
            commands[name] != null -> runCatching { commands[name]!!.run(words.drop(1)) }.getOrElse { "error: ${it.message}" }
            else -> "unknown command, try help"
        }
        if (out.isNotEmpty()) say(out)
    }

    private fun say(s: String) {
        log.addLast(s)
        while (log.size > MAX_LOG) log.removeFirst()
    }

    fun render(time: Float) {
        if (!open) return
        val k = ui.k
        val pad = 10f * k
        val size = 17f * k
        val row = size * 1.25f
        val h = row * (MAX_LOG + 1) + pad * 2f
        val y0 = ui.h - h
        ui.begin()
        ui.rect(0f, y0, ui.w, h, Ui.INK, 0.82f)
        var y = ui.h - pad - row * 0.5f
        for (s in log) {
            ui.text(ui.body, s, pad, y, size, if (s.startsWith(">")) DIM else TEXT, shadow = false)
            y -= row
        }
        val caret = if ((time * 2f).toInt() % 2 == 0) "_" else ""
        ui.text(ui.body, "> $line$caret", pad, y0 + pad + row * 0.5f, size, PROMPT, shadow = false)
        ui.end()
    }

    private companion object {
        const val MAX_LINE = 64
        const val MAX_LOG = 7
        val TEXT = Color(0.92f, 0.88f, 0.8f, 1f)
        val DIM = Color(0.62f, 0.58f, 0.52f, 1f)
        val PROMPT = Color(1f, 0.78f, 0.42f, 1f)
    }
}
