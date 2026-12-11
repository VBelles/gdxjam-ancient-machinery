import org.teavm.gradle.api.OptimizationLevel

plugins {
    alias(libs.plugins.gdx.teavm)
}

dependencies {
    implementation(project(":core"))
}

gdxTeaVM {
    assets(rootProject.file("assets"))

    webDefaults {
        mainClass.set("jam.colossusawake.web.WebLauncherKt")
        htmlTitle.set("Colossus Awake")
        obfuscated.set(false)
    }

    js {
        optimization.set(OptimizationLevel.NONE)
    }

    wasm {
        optimization.set(OptimizationLevel.NONE)
        serverPort.set(8081)
    }

    js("release") {
        optimization.set(OptimizationLevel.BALANCED)
        obfuscated.set(true)
        serverPort.set(8181)
    }

    wasm("release") {
        optimization.set(OptimizationLevel.BALANCED)
        obfuscated.set(true)
        serverPort.set(8182)
    }
}
