# Colossus Awake

Entry for libGDX Jam #39, December 2026. Theme: *ancient machinery*.

Written in Kotlin only. Desktop runs on LWJGL3. Web is compiled to JavaScript or WebAssembly by
[gdx-teavm](https://github.com/xpenatan/gdx-teavm). TeaVM compiles JVM bytecode, so Kotlin works there,
unlike the old GWT backend.

| Module   | What                                      |
|----------|-------------------------------------------|
| `core`   | The game (`jam.colossusawake.ColossusAwake`) |
| `lwjgl3` | Desktop launcher                          |
| `web`    | TeaVM web launcher                        |
| `assets` | Shared assets, working dir for desktop    |

Versions: libGDX 1.14.2, gdx-teavm 1.7.0, Kotlin 2.5.0, Gradle 9.9.3.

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

## Performance overlay

Press **F2** to toggle the overlay in a running game. Alternatively, press **T**, type
`perf`, press Enter and close the console with Escape. The counters are off by default.

- FPS, mean frame time and P95 cover the last sampling window (about one second).
  P95 is the frame time below which 95% of the samples fall.
- Game measures time spent in the game loop, including submitting graphics commands
  and any driver stalls. It does not measure GPU execution time.
- Draws, submitted triangles (including instances), texture binds and internal/output
  resolutions describe the last sampled frame. The pass breakdown shows selected
  contributors to the triangle total. It excludes the overlay itself.

For a fullscreen comparison, keep the same camera and manual graphics preset.
Wait a few seconds after resizing and capture the panel in each mode.

## Control icons

`assets/ui/prompts.png` contains selected keyboard, mouse, Xbox and PlayStation glyphs from [Input Prompts 1.5A](https://kenney.nl/assets/input-prompts) by Kenney (CC0), packed into a single texture. [Source mirror](https://github.com/Maaack/Kenney-Input-Prompts/tree/68c6f1b).
