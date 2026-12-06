#!/usr/bin/env kotlin
@file:Repository("https://repo1.maven.org/maven2/")
@file:Repository("https://central.sonatype.com/repository/maven-snapshots/")
@file:DependsOn("com.badlogicgames.gdx:gdx:1.14.2")
@file:DependsOn("com.badlogicgames.gdx:gdx-backend-lwjgl3:1.14.2")
@file:DependsOn("com.badlogicgames.gdx:gdx-platform:jar:natives-desktop:1.14.2")
@file:DependsOn("com.github.xpenatan.gdx-teavm:backend-web:006cd25-SNAPSHOT")

import java.io.File
import java.net.URLClassLoader
import kotlin.system.exitProcess

val root: File = __FILE__.absoluteFile.parentFile
val out = File(root, "out")
val m2 = File(System.getProperty("user.home"), ".m2/repository").path

val deps: List<File> = generateSequence(object {}.javaClass.classLoader) { it.parent }
    .filterIsInstance<URLClassLoader>()
    .flatMap { it.urLs.asSequence() }
    .map { File(it.toURI()) }
    .filter { it.path.startsWith(m2) }
    .distinct()
    .toList()
val stdlib = File(KotlinVersion::class.java.protectionDomain.codeSource.location.toURI())

val webOnly = listOf("/org/teavm/", "/gdx-teavm/", "/org/eclipse/jetty/")
val desktopOnly = listOf("/org/lwjgl/", "/gdx-backend-lwjgl3/", "/gdx-platform/")
val desktopCp = deps.filter { f -> webOnly.none { it in f.path } }
val webCp = deps.filter { f -> desktopOnly.none { it in f.path } }

fun run(vararg cmd: String, dir: File = root) {
    val code = ProcessBuilder(*cmd).directory(dir).inheritIO().start().waitFor()
    if (code != 0) exitProcess(code)
}

fun cp(vararg parts: Any): String = parts.flatMap { if (it is List<*>) it else listOf(it) }.joinToString(File.pathSeparator)

fun compile(classes: File, classpath: List<File>, vararg sources: String) {
    classes.deleteRecursively()
    run("kotlinc", "-jvm-target", "17", "-nowarn", "-d", classes.path, "-cp", cp(classpath), *sources)
}

val java = File(System.getProperty("java.home"), "bin/java").path
val isMac = System.getProperty("os.name").contains("Mac")

when (args.firstOrNull()) {
    "desktop" -> {
        val classes = File(out, "desktop/classes")
        compile(classes, desktopCp, "core/src/main/kotlin", "lwjgl3/src/main/kotlin")
        val jvmArgs = listOfNotNull("-XstartOnFirstThread".takeIf { isMac }, "--enable-native-access=ALL-UNNAMED")
        run(java, *jvmArgs.toTypedArray(), "-cp", cp(classes, stdlib, desktopCp), "jam.ancient.lwjgl3.Lwjgl3LauncherKt", dir = File(root, "assets"))
    }
    "js", "wasm" -> {
        val target = args[0]
        val classes = File(out, "web/classes")
        compile(classes, webCp, "core/src/main/kotlin", "web/src/main/kotlin", "web/builder")
        run(java, "-cp", cp(classes, stdlib, webCp), "BuildWebKt", target, File(out, "web/$target").path, *args.drop(1).toTypedArray())
    }
    else -> {
        System.err.println("usage: kotlinc -script build.main.kts desktop | js [serve] | wasm [serve]")
        exitProcess(1)
    }
}
