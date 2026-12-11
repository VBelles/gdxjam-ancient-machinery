import com.github.xpenatan.gdx.teavm.backends.shared.config.AssetFileHandle
import com.github.xpenatan.gdx.teavm.backends.shared.config.builder.TeaBuilder
import com.github.xpenatan.gdx.teavm.backends.web.config.backend.WebBackend
import org.teavm.vm.TeaVMOptimizationLevel
import java.io.File

fun main(args: Array<String>) {
    val target = args[0]
    val output = File(args[1])
    val serve = "serve" in args

    val backend = WebBackend()
        .setWebAssembly(target == "wasm")
        .setHtmlTitle("Colossus Awake")
        .setStartJettyAfterBuild(serve)
        .setJettyPort(8080)

    TeaBuilder(backend)
        .addAssets(AssetFileHandle("assets"))
        .setMainClass("jam.colossusawake.web.WebLauncherKt")
        .setOptimizationLevel(TeaVMOptimizationLevel.SIMPLE)
        .setObfuscated(false)
        .build(output)
}
