# Ancient Machinery

libGDX Game Jam, December 2026. Theme: *ancient machinery*.

Kotlin only. Desktop runs on LWJGL3, web is compiled by [gdx-teavm](https://github.com/xpenatan/gdx-teavm)
(TeaVM compiles JVM bytecode, so Kotlin works there, unlike the old GWT backend).

| Module   | What                                      |
|----------|-------------------------------------------|
| `core`   | The game (`jam.ancient.AncientMachinery`) |
| `lwjgl3` | Desktop launcher                          |
| `web`    | TeaVM web launcher                        |
| `assets` | Shared assets, working dir for desktop    |

Versions live in `gradle/libs.versions.toml`: libGDX 1.14.2, gdx-teavm 1.6.2 (TeaVM 0.15), Kotlin 2.5.0, Gradle 9.9.3.

## Run

```bash
./gradlew :lwjgl3:run                    # desktop
./gradlew :web:gdx_teavm_web_js_run      # web, serves on http://localhost:8080
./gradlew :web:gdx_teavm_web_js_release_build   # optimized web build -> web/build/dist/js/release/webapp
```

## Kotlin on TeaVM: things to avoid

- `kotlin-reflect` / `::class.members` and friends. Plain `::class.java` style is fine-ish, but anything reflective must be
  registered via `reflection(...)` in `web/build.gradle.kts`.
- Coroutines, threads, blocking calls: the browser is single-threaded.
- JVM-only APIs (`java.io.File`, `ProcessBuilder`, ...). Use `Gdx.files`.

## Next iteration: no Gradle, just `kotlinc`

The pieces all exist as plain jars, so Gradle is only a dependency downloader + task runner here:

1. Fetch jars (gdx, gdx-backend-lwjgl3 + lwjgl natives, backend-web + TeaVM, kotlin-stdlib) into `lib/` with a small
   script (`curl` from Maven Central, or `coursier fetch` to resolve transitive deps).
2. `kotlinc core/src lwjgl3/src -cp lib/... -d out/desktop.jar` and `java -XstartOnFirstThread -cp ... jam.ancient.lwjgl3.Lwjgl3LauncherKt`.
3. For web, compile `core` + `web` + a `BuildWeb.kt` that calls gdx-teavm's builder API (`TeaBuilder` + `WebBackend`,
   see their usage docs, "Manual Builder API"), then `java -cp ... BuildWebKt` writes `build/dist/webapp`.
