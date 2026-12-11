import io.github.fourlastor.construo.Target

plugins {
    application
    id("io.github.fourlastor.construo") version "2.4.2"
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

sourceSets.main {
    resources.srcDir(rootProject.file("assets"))
}

tasks.jar {
    archiveBaseName.set("colossus-awake")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    manifest.attributes["Main-Class"] = application.mainClass.get()
    dependsOn(configurations.runtimeClasspath)
    from(configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/INDEX.LIST", "META-INF/versions/**/module-info.class")
}

val jdk = "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jdk"

construo {
    name.set("colossus-awake")
    humanName.set("Colossus Awake")
    jarTask.set("jar")
    jdkRoot.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }.map { it.metadata.installationPath })
    roast {
        runOnFirstThread.set(true)
    }
    targets {
        create<Target.Linux>("linuxX64") {
            architecture.set(Target.Architecture.X86_64)
            jdkUrl.set("${jdk}_x64_linux_hotspot_21.0.13.1_2.tar.gz")
        }
        create<Target.Windows>("winX64") {
            architecture.set(Target.Architecture.X86_64)
            jdkUrl.set("${jdk}_x64_windows_hotspot_21.0.13.1_2.zip")
            useGpuHint.set(false)
        }
        create<Target.MacOs>("macX64") {
            architecture.set(Target.Architecture.X86_64)
            jdkUrl.set("${jdk}_x64_mac_hotspot_21.0.13.1_2.tar.gz")
            identifier.set("io.github.vbelles.colossusawake")
        }
        create<Target.MacOs>("macM1") {
            architecture.set(Target.Architecture.AARCH64)
            jdkUrl.set("${jdk}_aarch64_mac_hotspot_21.0.13.1_2.tar.gz")
            identifier.set("io.github.vbelles.colossusawake")
        }
    }
}
