plugins {
    application
}

dependencies {
    implementation(project(":core"))
    implementation(libs.gdx.backend.lwjgl3)
    implementation(variantOf(libs.gdx.platform) { classifier("natives-desktop") })
}

application {
    mainClass.set("jam.ancient.lwjgl3.Lwjgl3LauncherKt")
    if (System.getProperty("os.name").contains("Mac")) {
        applicationDefaultJvmArgs = listOf("-XstartOnFirstThread")
    }
}

tasks.named<JavaExec>("run") {
    workingDir = rootProject.file("assets")
}
