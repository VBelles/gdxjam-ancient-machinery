# Ancient Machinery

Entry for the libGDX Game Jam, December 2026. Theme: *ancient machinery*.

Written in Kotlin only. Desktop runs on LWJGL3. Web is compiled to JavaScript or WebAssembly by
[gdx-teavm](https://github.com/xpenatan/gdx-teavm). TeaVM compiles JVM bytecode, so Kotlin works there,
unlike the old GWT backend.

| Module   | What                                      |
|----------|-------------------------------------------|
| `core`   | The game (`jam.ancient.AncientMachinery`) |
| `lwjgl3` | Desktop launcher                          |
| `web`    | TeaVM web launcher                        |
| `assets` | Shared assets, working dir for desktop    |

Versions: libGDX 1.14.2, gdx-teavm `006cd25-SNAPSHOT` (pre 1.7.0, TeaVM 0.17.1), Kotlin 2.5.0, Gradle 9.9.3.
The snapshot is pinned to a commit so builds don't change under us. To move it, pick a newer one from
[the snapshot repo](https://central.sonatype.com/repository/maven-snapshots/com/github/xpenatan/gdx-teavm/backend-web/maven-metadata.xml)
and update both `gradle/libs.versions.toml` and `build.main.kts`.

## Build with Gradle

```bash
./gradlew :lwjgl3:run                      # desktop
./gradlew :web:gdx_teavm_web_js_run        # JS,   http://localhost:8080
./gradlew :web:gdx_teavm_web_wasm_run      # Wasm, http://localhost:8081
./gradlew :web:gdx_teavm_web_js_release_build
```

## Build without Gradle

`build.main.kts` is a Kotlin script that needs nothing but `kotlinc` and a JDK. It pulls dependencies from Maven
with `@file:DependsOn`, compiles the game with `kotlinc`, then runs it or hands it to the TeaVM builder
(`web/builder/BuildWeb.kt`). Output goes to `out/`.

```bash
kotlinc -script build.main.kts desktop
kotlinc -script build.main.kts js serve      # http://localhost:8080
kotlinc -script build.main.kts wasm serve
```

Drop `serve` to only build.

## Kotlin on TeaVM

- No `kotlin-reflect`. Anything reflective must be registered with `reflection(...)` in `web/build.gradle.kts`.
- Threads work as green threads (`asyncEnabled`, on by default): `Thread.start`, `Thread.sleep`, `synchronized`.
  There's still only one real thread in the browser, so heavy work blocks rendering.
- No JVM-only APIs (`java.io.File`, `ProcessBuilder`, ...). Use `Gdx.files`.
