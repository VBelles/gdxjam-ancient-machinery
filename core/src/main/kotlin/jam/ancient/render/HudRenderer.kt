package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.ancient.colossus.Colossus
import jam.ancient.input.TouchControls
import jam.ancient.player.Player
import jam.ancient.world.ArenaInteractKind
import jam.ancient.world.AwakeningCinematic
import jam.ancient.world.ColossusArena
import jam.ancient.world.InteractKind
import jam.ancient.world.IntroSanctuary
import kotlin.math.sin

/**
 * 100% procedural, TeaVM/WebGL2-safe crisp HUD renderer drawn AFTER post-processing:
 * - Floating world-space `[E]` interaction badges & action prompts above nearby puzzle mechanisms
 * - Bottom-left atmospheric keycap & mouse-icon controls strip (WASD, Shift, Space, E, LMB, RMB)
 * - Subtle cinematic skip hint & Colossus weak-point HP pips
 */
class HudRenderer : Disposable {
    private val quad = Mesh(
        true, 4, 6,
        VertexAttribute.Position(),
        VertexAttribute.TexCoords(0),
    ).apply {
        setVertices(
            floatArrayOf(
                0f, 0f, 0f, 0f, 1f,
                1f, 0f, 0f, 1f, 1f,
                1f, 1f, 0f, 1f, 0f,
                0f, 1f, 0f, 0f, 0f,
            ),
        )
        setIndices(shortArrayOf(0, 1, 2, 2, 3, 0))
    }

    private val rectShader = shader(RECT_VERTEX, RECT_FRAGMENT)
    private val texShader = shader(TEX_VERTEX, TEX_FRAGMENT)
    private val circleShader = shader(RECT_VERTEX, CIRCLE_FRAGMENT)
    private val fontTex: Texture
    private val lmbTex: Texture
    private val rmbTex: Texture
    private val lockTex: Texture
    private val swordTex: Texture
    private val jumpTex: Texture

    private val proj = Vector3()
    private val worldTmp = Vector3()

    private var screenW = 1280f
    private var screenH = 720f

    init {
        fontTex = buildFontAtlas()
        lmbTex = buildMouseIcon(leftHighlighted = true)
        rmbTex = buildMouseIcon(leftHighlighted = false)
        lockTex = buildLockIcon()
        swordTex = buildSwordIcon()
        jumpTex = buildJumpIcon()
    }

    fun render(
        camera: Camera,
        sanctuary: IntroSanctuary,
        arena: ColossusArena,
        cinematic: AwakeningCinematic,
        colossus: Colossus,
        player: Player,
        time: Float,
        touch: TouchControls? = null,
    ) {
        val bw = Gdx.graphics.backBufferWidth.coerceAtLeast(1)
        val bh = Gdx.graphics.backBufferHeight.coerceAtLeast(1)
        // Virtual 720p-normalized UI coordinate space (crisp on both 1280x720 and Retina 2560x1440!)
        screenH = 720f
        screenW = 720f * (bw.toFloat() / bh.toFloat())

        Gdx.gl.glViewport(0, 0, bw, bh)
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)

        if (cinematic.isPlaying) {
            // Subtle bottom-right skip pill during the cinematic
            if (touch != null) {
                val kw = measureText(TAP_TO_SKIP, 2.0f) + 28f
                drawKeycap(
                    screenW - kw - 28f, 24f, kw, 42f, TAP_TO_SKIP,
                    highlight = false, alpha = 0.82f, borderPx = 2.5f, textScale = 2.0f,
                )
            } else {
                drawPillWithKey(screenW - 156f, 24f, "SPACE", "SKIP", highlight = false, alpha = 0.72f)
            }
        } else {
            // 1. Floating world-space [E] prompts above puzzle mechanisms + subtle wordless 3-Wing Seal pips!
            if (cinematic.isDormant && sanctuary.solidsActive) {
                renderWorldPrompts(camera, sanctuary, player, time)
                renderSanctuarySealPips(sanctuary, time)
            } else if (cinematic.isAwakened && arena.active) {
                renderArenaPrompts(camera, arena, colossus, player, time, touch != null)
            }

            // 2. Bottom-left controls strip with keycaps & mouse icons, or on-screen touch controls
            if (touch != null) {
                if (!cinematic.isDefeated) renderTouchControls(touch, time)
            } else {
                renderBottomLeftControls(sanctuary, cinematic, player, time)
            }

            // 3. Colossus 3-Island Seal Progress / Crown Strike HUD / defeat banner
            if (cinematic.isAwakened && !colossus.isDead) {
                renderColossusHud(arena, colossus, player, time, touch != null)
            } else if (cinematic.isDefeated) {
                renderDefeatBanner(touch != null)
            }
        }

        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    private fun renderWorldPrompts(camera: Camera, sanctuary: IntroSanctuary, player: Player, time: Float) {
        val bob = sin(time * 3.8f) * 0.14f
        val pulse = 0.82f + 0.18f * sin(time * 5.2f)
        val activeTarget = sanctuary.nearestInteract

        for (t in sanctuary.interactTargets) {
            val isNearest = (t === activeTarget)
            val isLocked = sanctuary.isTargetLocked(t)
            if (!isLocked && !sanctuary.isTargetAvailable(t)) continue

            val dist = player.position.dst(t.pos)
            if (!isNearest && dist > 13.5f) continue
            if (isLocked && dist > 11.0f) continue

            worldTmp.set(t.pos.x, t.pos.y + 1.85f + bob, t.pos.z)
            if (!projectToHud(camera, worldTmp, proj)) continue
            if (proj.x < 32f || proj.x > screenW - 32f || proj.y < 48f || proj.y > screenH - 32f) continue

            if (isLocked) {
                val close = dist <= t.radius + 0.8f
                val alpha = if (close) 0.94f else (1f - (dist - 4.5f) / 7.5f).coerceIn(0.32f, 0.78f)
                val sz = if (close) 30f else 24f
                val px = proj.x - sz * 0.5f
                val py = proj.y
                drawPanel(px, py, sz, sz, 0.08f, 0.04f, 0.04f, alpha * 0.85f, 0.90f, 0.24f, 0.12f, alpha)
                val ico = sz - 10f
                drawIcon(lockTex, px + 5f, py + 5f, ico, ico, 1.0f, 0.36f, 0.18f, alpha)
            } else if (isNearest) {
                // Crisp glowing floating [E] only (wordless!)
                val isSword = t.kind == InteractKind.SWORD_ALTAR
                val sz = 32f
                val px = proj.x - sz * 0.5f
                val py = proj.y
                val br = if (isSword) 1.0f else 0.94f
                val bg = if (isSword) 0.72f * pulse else 0.62f * pulse
                val bb = if (isSword) 0.24f else 0.22f
                drawPanel(px, py, sz, sz, 0.16f, 0.09f, 0.05f, 0.92f, br, bg, bb, 0.98f)
                drawText("E", px + 10.5f, py + 9f, 2.2f, 1.0f, 0.95f, 0.82f, 1f)
            } else {
                // Subtle distant floating [E] hint
                val alpha = (1f - (dist - 4.5f) / 9.5f).coerceIn(0.26f, 0.72f)
                val sz = 24f
                val px = proj.x - sz * 0.5f
                val py = proj.y
                drawPanel(px, py, sz, sz, 0.07f, 0.06f, 0.06f, alpha * 0.80f, 0.78f, 0.52f, 0.24f, alpha)
                drawText("E", px + 7f, py + 5f, 2f, 1.0f, 0.86f, 0.62f, alpha)
            }
        }
    }

    private fun renderArenaPrompts(
        camera: Camera,
        arena: ColossusArena,
        colossus: Colossus,
        player: Player,
        time: Float,
        touchMode: Boolean,
    ) {
        val bob = sin(time * 3.8f) * 0.14f
        val pulse = 0.82f + 0.18f * sin(time * 5.2f)
        val activeTarget = arena.nearestInteract

        for (t in arena.interactTargets) {
            val isNearest = (t === activeTarget)
            val isHarpoon = t.kind == ArenaInteractKind.ISLAND2_HARPOON
            val isl = arena.islands[t.islandIndex]
            if (isl.expand < 0.70f) continue
            if (isHarpoon && colossus.isTethered) continue
            val isLocked = arena.isTargetLocked(t, colossus)
            if (!isLocked && !arena.isTargetAvailable(t, colossus)) continue

            val dist = player.position.dst(t.pos)
            if (!isNearest && dist > 16.5f) continue
            if (isLocked && dist > 12.0f) continue

            worldTmp.set(t.pos.x, t.pos.y + 1.95f + bob, t.pos.z)
            if (!projectToHud(camera, worldTmp, proj)) continue
            if (proj.x < 32f || proj.x > screenW - 32f || proj.y < 48f || proj.y > screenH - 32f) continue

            if (isLocked) {
                val close = dist <= t.radius + 0.8f
                val alpha = if (close) 0.94f else (1f - (dist - 4.5f) / 7.5f).coerceIn(0.32f, 0.78f)
                val sz = if (close) 30f else 24f
                val px = proj.x - sz * 0.5f
                val py = proj.y
                drawPanel(px, py, sz, sz, 0.08f, 0.04f, 0.04f, alpha * 0.85f, 0.90f, 0.24f, 0.12f, alpha)
                val ico = sz - 10f
                drawIcon(lockTex, px + 5f, py + 5f, ico, ico, 1.0f, 0.36f, 0.18f, alpha)
            } else if (isNearest) {
                val sz = 32f
                val px = proj.x - sz * 0.5f
                val py = proj.y
                val br = if (isHarpoon) 1.0f else 0.94f
                val bg = if (isHarpoon) 0.76f * pulse else 0.62f * pulse
                val bb = 0.22f
                drawPanel(px, py, sz, sz, 0.16f, 0.09f, 0.05f, 0.94f, br, bg, bb, 0.98f)
                drawText("E", px + 10.5f, py + 9f, 2.2f, 1.0f, 0.95f, 0.82f, 1f)
            } else {
                val alpha = (1f - (dist - 4.5f) / 12.0f).coerceIn(0.26f, 0.72f)
                val sz = 24f
                val px = proj.x - sz * 0.5f
                val py = proj.y
                drawPanel(px, py, sz, sz, 0.07f, 0.06f, 0.06f, alpha * 0.80f, 0.78f, 0.52f, 0.24f, alpha)
                drawText("E", px + 7f, py + 5f, 2f, 1.0f, 0.86f, 0.62f, alpha)
            }
        }

        // Pulsing LMB icon above Island 2's slashable Crimson Seal Crystal when nearby (desktop only; touch pulses Attack)!
        val isl2 = arena.islands[2]
        if (!touchMode && !arena.i2OuterCrankUnlocked && isl2.expand > 0.70f) {
            val cDist = player.position.dst(arena.i2LockCrystalPos)
            if (cDist < 9.5f) {
                worldTmp.set(arena.i2LockCrystalPos.x, arena.i2LockCrystalPos.y + 1.85f + bob, arena.i2LockCrystalPos.z)
                if (projectToHud(camera, worldTmp, proj) && proj.x in 32f..(screenW - 32f) && proj.y in 48f..(screenH - 32f)) {
                    val alpha = if (cDist < 4.2f) 0.98f else (1f - (cDist - 4.2f) / 5.3f).coerceIn(0.32f, 0.85f)
                    val sz = if (cDist < 4.2f) 32f else 26f
                    val px = proj.x - sz * 0.5f
                    val py = proj.y
                    drawPanel(px, py, sz, sz, 0.15f, 0.04f, 0.04f, alpha * 0.90f, 1.0f, 0.34f * pulse, 0.14f, alpha)
                    drawIcon(lmbTex, px + (sz - 16f) * 0.5f, py + (sz - 20f) * 0.5f, 16f, 20f, 1.0f, 0.90f, 0.74f, alpha)
                }
            }
        }
    }

    private fun renderBottomLeftControls(
        sanctuary: IntroSanctuary,
        cinematic: AwakeningCinematic,
        player: Player,
        time: Float,
    ) {
        val x0 = 22f
        val y0 = 20f
        val alpha = 0.74f

        // Minimalist icon-only keycap cluster: WASD + SHIFT + SPACE (+ LMB once armed)
        val ks = 22f
        val kg = 3f
        // WASD
        drawKeycap(x0 + ks + kg, y0 + ks + kg, ks, ks, "W", highlight = false, alpha = alpha)
        drawKeycap(x0, y0, ks, ks, "A", highlight = false, alpha = alpha)
        drawKeycap(x0 + ks + kg, y0, ks, ks, "S", highlight = false, alpha = alpha)
        drawKeycap(x0 + (ks + kg) * 2f, y0, ks, ks, "D", highlight = false, alpha = alpha)

        // SHIFT & SPACE stacked cleanly right next to WASD
        val sx = x0 + (ks + kg) * 3f + 8f
        drawKeycap(sx, y0 + ks + kg, 54f, ks, "SHIFT", highlight = false, alpha = alpha)
        drawKeycap(sx, y0, 54f, ks, "SPACE", highlight = false, alpha = alpha)

        // LMB mouse icon once the player holds the Relic Blade
        if (player.hasWeapon) {
            val mx = sx + 64f
            val my = y0 + 10f
            drawPanel(mx, my, 26f, 30f, 0.08f, 0.08f, 0.09f, 0.72f, 0.68f, 0.48f, 0.26f, 0.80f)
            drawIcon(lmbTex, mx + 5f, my + 5f, 16f, 20f, 1.0f, 0.88f, 0.72f, 0.92f)
        }
    }

    /** Minimalist wordless top-center progress pips for the 3 Outer Precinct Seals + Central Convergence Core. */
    private fun renderSanctuarySealPips(sanctuary: IntroSanctuary, time: Float) {
        val pipW = 28f
        val gap = 8f
        val coreW = 14f
        val totalW = pipW * 3 + coreW + gap * 3
        val x0 = (screenW - totalW) * 0.5f
        val y = screenH - 32f
        val pulse = 0.85f + 0.15f * sin(time * 4.5f)

        val states = booleanArrayOf(sanctuary.westWingSolved, sanctuary.northWingSolved, sanctuary.eastWingSolved)
        var cx = x0
        for (i in 0 until 3) {
            val lit = states[i]
            drawPanel(
                cx, y, pipW, 8f,
                if (lit) 0.96f else 0.10f,
                if (lit) 0.52f else 0.09f,
                if (lit) 0.12f else 0.09f,
                0.86f,
                if (lit) 1.0f else 0.42f,
                if (lit) 0.78f * pulse else 0.30f,
                if (lit) 0.28f else 0.20f,
                0.85f,
            )
            cx += pipW + gap
        }
        // Final Central Convergence Seal pip
        val coreLit = sanctuary.altarUnsealed
        drawPanel(
            cx, y - 2f, coreW, 12f,
            if (coreLit) 1.0f else 0.12f,
            if (coreLit) 0.28f else 0.08f,
            if (coreLit) 0.08f else 0.08f,
            0.90f,
            if (coreLit) 1.0f else 0.55f,
            if (coreLit) 0.72f * pulse else 0.28f,
            if (coreLit) 0.22f else 0.18f,
            0.90f,
        )
    }

    private fun renderColossusHud(arena: ColossusArena, colossus: Colossus, player: Player, time: Float, touchMode: Boolean) {
        val pipW = 36f
        val coreW = 20f
        val gap = 8f
        val totalW = pipW * 3 + coreW + gap * 3
        val x = (screenW - totalW) * 0.5f
        val y = screenH - 36f
        val pulse = 0.82f + 0.18f * sin(time * 6.0f)

        // 3 Floating Puzzle Island Seal pips + 1 Final Crown Core pip!
        var cx = x
        for (i in 0 until 3) {
            val solved = arena.islands.getOrNull(i)?.solved == true
            drawPanel(
                cx, y, pipW, 9f,
                if (solved) 0.98f else 0.12f,
                if (solved) 0.60f else 0.10f,
                if (solved) 0.14f else 0.10f,
                0.88f,
                if (solved) 1.0f else 0.40f,
                if (solved) 0.82f * pulse else 0.30f,
                if (solved) 0.26f else 0.22f,
                0.86f,
            )
            cx += pipW + gap
        }
        // Final Colossus Crown Core pip (blazes crimson-gold once tethered & kneeling!)
        val vuln = colossus.isCrownVulnerable
        drawPanel(
            cx, y - 2f, coreW, 13f,
            if (vuln) 1.0f else 0.78f,
            if (vuln) 0.34f * pulse else 0.14f,
            if (vuln) 0.08f else 0.06f,
            0.92f,
            1.0f,
            if (vuln) 0.82f * pulse else 0.42f,
            if (vuln) 0.24f else 0.16f,
            0.92f,
        )

        // Golden Tether Timer Bar directly beneath while the Colossus is kneeling!
        if (colossus.isKneeling) {
            val frac = colossus.kneelTimeFraction
            val barY = y - 11f
            val warnPulse = if (colossus.kneelTimeLeft < 5.0f) 0.55f + 0.45f * sin(time * 14f) else 1f
            drawPanel(x, barY, totalW, 5f, 0.09f, 0.08f, 0.08f, 0.78f, 0.45f, 0.34f, 0.20f, 0.75f)
            if (frac > 0.01f) {
                drawPanel(x + 1f, barY + 1f, (totalW - 2f) * frac, 3f, 1.0f * warnPulse, 0.72f * warnPulse, 0.18f, 0.94f, 1.0f, 0.85f, 0.36f, 0.95f)
            }
        }

        // Pulsing wordless LMB icon when standing on the exposed head weak point (desktop only; touch pulses Attack)
        if (!touchMode && player.nearWeakPoint) {
            val lmbPulse = 0.72f + 0.28f * sin(time * 8f)
            val mx = screenW * 0.5f - 15f
            val my = y - 52f
            drawPanel(mx, my, 30f, 34f, 0.14f, 0.05f, 0.04f, 0.88f, 1.0f, 0.42f, 0.14f, lmbPulse)
            drawIcon(lmbTex, mx + 7f, my + 7f, 16f, 20f, 1.0f, 0.90f, 0.72f, 1f)
        }
    }

    private fun renderDefeatBanner(touchMode: Boolean) {
        // Subtle top-center keycap hint to restart after collapse
        if (touchMode) {
            val w = restartButtonWidth()
            drawKeycap(
                screenW * 0.5f - w * 0.5f, screenH - RESTART_BUTTON_TOP, w, RESTART_BUTTON_H,
                RESTART_LABEL, highlight = true, alpha = 0.90f, borderPx = 2.5f, textScale = 2.1f,
            )
            return
        }
        val px = screenW * 0.5f - 14f
        val py = screenH - 46f
        drawKeycap(px, py, 28f, 28f, "1", highlight = true, alpha = 0.85f)
    }

    private fun renderTouchControls(touch: TouchControls, time: Float) {
        touch.updateLayout()
        val bw = touch.borderWidth

        for (stick in arrayOf(touch.move, touch.look)) {
            val bx = stick.drawBaseX()
            val by = stick.drawBaseY()
            val baseA = if (stick.active) 0.90f else 0.62f
            val fillA = if (stick.active) 0.56f else 0.42f
            val sprinting = stick === touch.move && stick.active && stick.magnitude >= TouchControls.SPRINT_THRESHOLD
            val rimR = if (sprinting) 1.0f else 0.80f
            val rimG = if (sprinting) 0.80f else 0.58f
            val rimB = if (sprinting) 0.34f else 0.30f
            val rimA = if (sprinting) 0.98f else baseA

            drawCircle(
                bx, by, touch.stickRadius,
                0.06f, 0.06f, 0.08f, fillA,
                rimR, rimG, rimB, rimA,
                bw,
            )

            // 4 subtle cardinal direction pips so the analog pad reads clearly at rest
            val pipOff = touch.stickRadius * 0.76f
            val pipR = bw * 0.60f
            val pipA = baseA * 0.65f
            drawCircle(bx, by + pipOff, pipR, 0.80f, 0.60f, 0.34f, pipA, 0.80f, 0.60f, 0.34f, pipA, 0f)
            drawCircle(bx, by - pipOff, pipR, 0.80f, 0.60f, 0.34f, pipA, 0.80f, 0.60f, 0.34f, pipA, 0f)
            drawCircle(bx - pipOff, by, pipR, 0.80f, 0.60f, 0.34f, pipA, 0.80f, 0.60f, 0.34f, pipA, 0f)
            drawCircle(bx + pipOff, by, pipR, 0.80f, 0.60f, 0.34f, pipA, 0.80f, 0.60f, 0.34f, pipA, 0f)

            val kx = stick.drawKnobX()
            val ky = stick.drawKnobY()
            val knobA = if (stick.active) 0.98f else 0.82f
            drawCircle(
                kx, ky, touch.knobRadius,
                0.24f, 0.17f, 0.11f, knobA * 0.92f,
                1.0f, 0.80f, 0.44f, knobA,
                bw * 0.90f,
            )
            drawCircle(
                kx, ky, touch.knobRadius * 0.38f,
                0.96f, 0.72f, 0.36f, knobA * 0.55f,
                1.0f, 0.86f, 0.56f, knobA * 0.80f,
                bw * 0.35f,
            )
        }

        val pulse = 0.75f + 0.25f * sin(time * 6f)
        for (b in touch.buttons) {
            val enabled = if (b === touch.attack) touch.attackAvailable else true
            val glow = when {
                b === touch.interact -> touch.interactAvailable
                b === touch.attack -> touch.attackUrgent
                else -> false
            }
            val alpha = when {
                b.pressed -> 0.98f
                glow -> 0.96f
                enabled -> 0.84f
                else -> 0.38f
            }
            val r = if (b.pressed) b.radius * 0.94f else b.radius
            val fillR = if (b.pressed || glow) 0.36f else 0.08f
            val fillG = if (b.pressed || glow) 0.19f else 0.08f
            val fillB = if (b.pressed || glow) 0.07f else 0.10f
            val bdG = if (glow) 0.74f * pulse else 0.56f
            drawCircle(
                b.x, b.y, r,
                fillR, fillG, fillB, alpha * 0.86f,
                1.0f, bdG, 0.26f, alpha,
                bw,
            )
            when (b) {
                touch.attack -> {
                    val sz = r * 1.18f
                    drawIcon(swordTex, b.x - sz * 0.5f + 2f, b.y - sz * 0.5f - 2f, sz, sz, 0f, 0f, 0f, alpha * 0.65f)
                    drawIcon(swordTex, b.x - sz * 0.5f, b.y - sz * 0.5f, sz, sz, 1.0f, 0.94f, 0.82f, alpha)
                }
                touch.jump -> {
                    val sz = r * 1.12f
                    drawIcon(jumpTex, b.x - sz * 0.5f + 2f, b.y - sz * 0.5f - 2f, sz, sz, 0f, 0f, 0f, alpha * 0.65f)
                    drawIcon(jumpTex, b.x - sz * 0.5f, b.y - sz * 0.5f, sz, sz, 1.0f, 0.94f, 0.82f, alpha)
                }
                else -> {
                    val scale = r / 11.5f
                    val tw = measureText(b.label, scale)
                    val tx = b.x - tw * 0.5f
                    val ty = b.y - 3.5f * scale
                    drawText(b.label, tx + 2f, ty - 2f, scale, 0f, 0f, 0f, alpha * 0.65f)
                    drawText(b.label, tx, ty, scale, 1.0f, 0.94f, 0.82f, alpha)
                }
            }
        }
    }

    private fun restartButtonWidth(): Float = measureText(RESTART_LABEL, 2.1f) + 32f

    /** Restart button rect in HUD space, shown on touch devices after the colossus falls. */
    fun restartButtonRect(screenW: Float): FloatArray {
        val w = restartButtonWidth()
        return floatArrayOf(screenW * 0.5f - w * 0.5f, 720f - RESTART_BUTTON_TOP, w, RESTART_BUTTON_H)
    }

    private fun drawCircle(
        cx: Float, cy: Float, radius: Float,
        r: Float, g: Float, b: Float, a: Float,
        br: Float, bg: Float, bb: Float, ba: Float,
        borderPx: Float,
    ) {
        circleShader.bind()
        circleShader.setUniformf("u_screen", screenW, screenH)
        circleShader.setUniformf("u_rect", cx - radius, cy - radius, radius * 2f, radius * 2f)
        circleShader.setUniformf("u_fill", r, g, b, a)
        circleShader.setUniformf("u_border", br, bg, bb, ba)
        circleShader.setUniformf("u_borderPx", borderPx)
        quad.render(circleShader, GL20.GL_TRIANGLES)
    }

    private fun drawPillWithKey(x: Float, y: Float, key: String, label: String, highlight: Boolean, alpha: Float) {
        val kw = measureText(key, 1.5f) + 12f
        drawKeycap(x + 48f, y, kw, 22f, key, highlight, alpha = alpha)
    }

    private fun drawKeycap(
        x: Float, y: Float, w: Float, h: Float,
        label: String, highlight: Boolean, highlightPulse: Float = 1f, alpha: Float = 0.92f,
        borderPx: Float = 1.5f, textScale: Float? = null,
    ) {
        val bgR = if (highlight) 0.34f * highlightPulse else 0.08f
        val bgG = if (highlight) 0.18f * highlightPulse else 0.08f
        val bgB = if (highlight) 0.07f * highlightPulse else 0.09f
        val bdR = if (highlight) 1.0f else 0.56f
        val bdG = if (highlight) 0.70f else 0.42f
        val bdB = if (highlight) 0.26f else 0.26f
        drawPanel(x, y, w, h, bgR, bgG, bgB, alpha * 0.85f, bdR, bdG, bdB, alpha, borderPx)
        val scale = textScale ?: if (label.length > 2) 1.45f else 1.8f
        val tw = measureText(label, scale)
        val th = 7f * scale
        drawText(label, x + (w - tw) * 0.5f, y + (h - th) * 0.5f + 0.5f, scale, 0.98f, 0.93f, 0.82f, alpha)
    }

    private fun projectToHud(camera: Camera, world: Vector3, out: Vector3): Boolean {
        out.set(world)
        camera.project(out, 0f, 0f, screenW, screenH)
        return out.z in 0f..1f
    }

    private fun drawPanel(
        x: Float, y: Float, w: Float, h: Float,
        r: Float, g: Float, b: Float, a: Float,
        br: Float, bg: Float, bb: Float, ba: Float,
        borderPx: Float = 1.5f,
    ) {
        rectShader.bind()
        rectShader.setUniformf("u_screen", screenW, screenH)
        rectShader.setUniformf("u_rect", x, y, w, h)
        rectShader.setUniformf("u_fill", r, g, b, a)
        rectShader.setUniformf("u_border", br, bg, bb, ba)
        rectShader.setUniformf("u_borderPx", borderPx)
        quad.render(rectShader, GL20.GL_TRIANGLES)
    }

    private fun drawIcon(tex: Texture, x: Float, y: Float, w: Float, h: Float, r: Float, g: Float, b: Float, a: Float) {
        tex.bind(0)
        texShader.bind()
        texShader.setUniformi("u_tex", 0)
        texShader.setUniformf("u_screen", screenW, screenH)
        texShader.setUniformf("u_rect", x, y, w, h)
        texShader.setUniformf("u_uvRect", 0f, 0f, 1f, 1f)
        texShader.setUniformf("u_tint", r, g, b, a)
        quad.render(texShader, GL20.GL_TRIANGLES)
    }

    private fun measureText(text: String, scale: Float): Float =
        if (text.isEmpty()) 0f else (text.length * 6f - 1f) * scale

    private fun drawText(text: String, x: Float, y: Float, scale: Float, r: Float, g: Float, b: Float, a: Float) {
        fontTex.bind(0)
        texShader.bind()
        texShader.setUniformi("u_tex", 0)
        texShader.setUniformf("u_screen", screenW, screenH)
        texShader.setUniformf("u_tint", r, g, b, a)

        val cellW = 1f / FONT_CHARS.length
        var cx = x
        val cw = 5f * scale
        val ch = 7f * scale
        for (chVal in text) {
            val idx = FONT_CHARS.indexOf(chVal.uppercaseChar())
            if (idx >= 0) {
                texShader.setUniformf("u_rect", cx, y, cw, ch)
                texShader.setUniformf("u_uvRect", idx * cellW, 0f, cellW, 1f)
                quad.render(texShader, GL20.GL_TRIANGLES)
            }
            cx += 6f * scale
        }
    }

    private fun buildFontAtlas(): Texture {
        val count = FONT_CHARS.length
        val pm = Pixmap(count * 6, 8, Pixmap.Format.RGBA8888)
        pm.setColor(0f, 0f, 0f, 0f)
        pm.fill()
        pm.setColor(1f, 1f, 1f, 1f)
        for (i in 0 until count) {
            val glyph = GLYPHS[i]
            val ox = i * 6
            for (row in 0 until 7) {
                val bits = glyph[row]
                for (col in 0 until 5) {
                    if ((bits and (1 shl (4 - col))) != 0) {
                        pm.drawPixel(ox + col, row)
                    }
                }
            }
        }
        return Texture(pm).apply {
            setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
            pm.dispose()
        }
    }

    private fun buildMouseIcon(leftHighlighted: Boolean): Texture {
        val pm = Pixmap(16, 20, Pixmap.Format.RGBA8888)
        pm.setColor(0f, 0f, 0f, 0f)
        pm.fill()
        // Outer mouse outline
        pm.setColor(0.85f, 0.80f, 0.72f, 1f)
        for (y in 2..17) {
            for (x in 2..13) {
                val inTop = y < 5 && (x < 4 || x > 11)
                val inBot = y > 14 && (x < 4 || x > 11)
                if (inTop || inBot) continue
                val border = x == 2 || x == 13 || y == 2 || y == 17 ||
                    (y == 3 && (x == 3 || x == 12)) || (y == 16 && (x == 3 || x == 12)) ||
                    y == 9 || (y < 9 && x == 7) || (y < 9 && x == 8)
                if (border) {
                    pm.setColor(0.92f, 0.84f, 0.72f, 1f)
                    pm.drawPixel(x, y)
                } else if (y in 3..8) {
                    val isLeft = x < 7
                    val active = (leftHighlighted && isLeft) || (!leftHighlighted && x > 8)
                    if (active) {
                        pm.setColor(1.0f, 0.62f, 0.18f, 1f)
                        pm.drawPixel(x, y)
                    } else {
                        pm.setColor(0.22f, 0.20f, 0.20f, 0.85f)
                        pm.drawPixel(x, y)
                    }
                } else {
                    pm.setColor(0.14f, 0.13f, 0.14f, 0.75f)
                    pm.drawPixel(x, y)
                }
            }
        }
        return Texture(pm).apply {
            setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
            pm.dispose()
        }
    }

    private fun buildLockIcon(): Texture {
        val pm = Pixmap(16, 16, Pixmap.Format.RGBA8888)
        pm.setColor(0f, 0f, 0f, 0f)
        pm.fill()
        pm.setColor(1f, 1f, 1f, 1f)
        // Shackle
        for (x in 5..10) pm.drawPixel(x, 2)
        for (y in 3..6) {
            pm.drawPixel(4, y); pm.drawPixel(5, y)
            pm.drawPixel(10, y); pm.drawPixel(11, y)
        }
        // Body
        for (y in 7..14) {
            for (x in 3..12) {
                val keyhole = (x in 7..8 && y in 9..12)
                if (!keyhole) pm.drawPixel(x, y)
            }
        }
        return Texture(pm).apply {
            setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
            pm.dispose()
        }
    }

    private fun buildSwordIcon(): Texture {
        val pm = Pixmap(20, 20, Pixmap.Format.RGBA8888)
        pm.setColor(0f, 0f, 0f, 0f)
        pm.fill()
        pm.setColor(1f, 1f, 1f, 1f)
        // Thick diagonal blade from (7, 12) up-right to (16, 3) + tapered tip
        for (i in 0..9) {
            val cx = 7 + i
            val cy = 12 - i
            for (dy in -1..1) {
                for (dx in -1..1) {
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) <= 1) {
                        pm.drawPixel(cx + dx, cy + dy)
                    }
                }
            }
        }
        pm.drawPixel(17, 2)
        // Bold wide crossguard perpendicular to the blade
        for (k in -4..4) {
            val cx = 7 + k
            val cy = 12 + k
            pm.drawPixel(cx, cy)
            pm.drawPixel(cx + 1, cy)
            pm.drawPixel(cx, cy + 1)
        }
        // Chunky hilt & pommel
        for (k in 1..3) {
            val cx = 7 - k
            val cy = 12 + k
            pm.drawPixel(cx, cy)
            pm.drawPixel(cx - 1, cy)
            pm.drawPixel(cx, cy + 1)
        }
        for (y in 16..18) {
            for (x in 1..3) {
                pm.drawPixel(x, y)
            }
        }
        return Texture(pm).apply {
            setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
            pm.dispose()
        }
    }

    private fun buildJumpIcon(): Texture {
        val pm = Pixmap(20, 20, Pixmap.Format.RGBA8888)
        pm.setColor(0f, 0f, 0f, 0f)
        pm.fill()
        pm.setColor(1f, 1f, 1f, 1f)
        // Two stacked bold upward chevrons (3px thick)
        for (x in 3..16) {
            val dist = if (x <= 9) 9 - x else x - 10
            val yTop = 3 + dist
            val yBot = 10 + dist
            for (t in 0..2) {
                pm.drawPixel(x, yTop + t)
                pm.drawPixel(x, yBot + t)
            }
        }
        return Texture(pm).apply {
            setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest)
            pm.dispose()
        }
    }

    override fun dispose() {
        quad.dispose()
        rectShader.dispose()
        texShader.dispose()
        circleShader.dispose()
        fontTex.dispose()
        lmbTex.dispose()
        rmbTex.dispose()
        lockTex.dispose()
        swordTex.dispose()
        jumpTex.dispose()
    }

    private companion object {
        const val FONT_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789+-[]/ "
        const val TAP_TO_SKIP = "TAP TO SKIP"
        const val RESTART_LABEL = "RESTART"
        const val RESTART_BUTTON_TOP = 72f
        const val RESTART_BUTTON_H = 48f

        // Crisp 5x7 uppercase bitmap font rows (MSB = leftmost pixel)
        val GLYPHS = arrayOf(
            intArrayOf(0b01110, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001), // A
            intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10001, 0b10001, 0b11110), // B
            intArrayOf(0b01110, 0b10001, 0b10000, 0b10000, 0b10000, 0b10001, 0b01110), // C
            intArrayOf(0b11100, 0b10010, 0b10001, 0b10001, 0b10001, 0b10010, 0b11100), // D
            intArrayOf(0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b11111), // E
            intArrayOf(0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b10000), // F
            intArrayOf(0b01110, 0b10001, 0b10000, 0b10111, 0b10001, 0b10001, 0b01110), // G
            intArrayOf(0b10001, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001), // H
            intArrayOf(0b01110, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110), // I
            intArrayOf(0b00111, 0b00010, 0b00010, 0b00010, 0b10010, 0b10010, 0b01100), // J
            intArrayOf(0b10001, 0b10010, 0b10100, 0b11000, 0b10100, 0b10010, 0b10001), // K
            intArrayOf(0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b11111), // L
            intArrayOf(0b10001, 0b11011, 0b10101, 0b10101, 0b10001, 0b10001, 0b10001), // M
            intArrayOf(0b10001, 0b11001, 0b10101, 0b10011, 0b10001, 0b10001, 0b10001), // N
            intArrayOf(0b01110, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110), // O
            intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10000, 0b10000, 0b10000), // P
            intArrayOf(0b01110, 0b10001, 0b10001, 0b10001, 0b10101, 0b10010, 0b01101), // Q
            intArrayOf(0b11110, 0b10001, 0b10001, 0b11110, 0b10100, 0b10010, 0b10001), // R
            intArrayOf(0b01111, 0b10000, 0b10000, 0b01110, 0b00001, 0b00001, 0b11110), // S
            intArrayOf(0b11111, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100, 0b00100), // T
            intArrayOf(0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110), // U
            intArrayOf(0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01010, 0b00100), // V
            intArrayOf(0b10001, 0b10001, 0b10001, 0b10101, 0b10101, 0b11011, 0b10001), // W
            intArrayOf(0b10001, 0b10001, 0b01010, 0b00100, 0b01010, 0b10001, 0b10001), // X
            intArrayOf(0b10001, 0b10001, 0b01010, 0b00100, 0b00100, 0b00100, 0b00100), // Y
            intArrayOf(0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b10000, 0b11111), // Z
            intArrayOf(0b01110, 0b10011, 0b10101, 0b10101, 0b11001, 0b10001, 0b01110), // 0
            intArrayOf(0b00100, 0b01100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110), // 1
            intArrayOf(0b01110, 0b10001, 0b00001, 0b00110, 0b01000, 0b10000, 0b11111), // 2
            intArrayOf(0b11110, 0b00001, 0b00001, 0b01110, 0b00001, 0b00001, 0b11110), // 3
            intArrayOf(0b00010, 0b00110, 0b01010, 0b10010, 0b11111, 0b00010, 0b00010), // 4
            intArrayOf(0b11111, 0b10000, 0b11110, 0b00001, 0b00001, 0b10001, 0b01110), // 5
            intArrayOf(0b01110, 0b10000, 0b11110, 0b10001, 0b10001, 0b10001, 0b01110), // 6
            intArrayOf(0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b01000, 0b01000), // 7
            intArrayOf(0b01110, 0b10001, 0b10001, 0b01110, 0b10001, 0b10001, 0b01110), // 8
            intArrayOf(0b01110, 0b10001, 0b10001, 0b01111, 0b00001, 0b00001, 0b01110), // 9
            intArrayOf(0b00000, 0b00100, 0b00100, 0b11111, 0b00100, 0b00100, 0b00000), // +
            intArrayOf(0b00000, 0b00000, 0b00000, 0b11111, 0b00000, 0b00000, 0b00000), // -
            intArrayOf(0b01110, 0b01000, 0b01000, 0b01000, 0b01000, 0b01000, 0b01110), // [
            intArrayOf(0b01110, 0b00010, 0b00010, 0b00010, 0b00010, 0b00010, 0b01110), // ]
            intArrayOf(0b00001, 0b00010, 0b00010, 0b00100, 0b01000, 0b01000, 0b10000), // /
            intArrayOf(0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b00000), // space
        )

        const val RECT_VERTEX = """
in vec3 a_position;
in vec2 a_texCoord0;
uniform vec2 u_screen;
uniform vec4 u_rect;
out vec2 v_px;
out vec2 v_size;

void main() {
    vec2 p = u_rect.xy + a_position.xy * u_rect.zw;
    vec2 ndc = (p / u_screen) * 2.0 - 1.0;
    v_px = a_position.xy * u_rect.zw;
    v_size = u_rect.zw;
    gl_Position = vec4(ndc, 0.0, 1.0);
}
"""

        const val RECT_FRAGMENT = """
in vec2 v_px;
in vec2 v_size;
uniform vec4 u_fill;
uniform vec4 u_border;
uniform float u_borderPx;
out vec4 fragColor;

void main() {
    float dx = min(v_px.x, v_size.x - v_px.x);
    float dy = min(v_px.y, v_size.y - v_px.y);
    float edge = min(dx, dy);
    // Subtle corner bevel
    if (dx + dy < 2.2) discard;
    fragColor = edge < u_borderPx ? u_border : u_fill;
}
"""

        const val CIRCLE_FRAGMENT = """
in vec2 v_px;
in vec2 v_size;
uniform vec4 u_fill;
uniform vec4 u_border;
uniform float u_borderPx;
out vec4 fragColor;

void main() {
    float radius = v_size.x * 0.5;
    vec2 rel = v_px - vec2(radius);
    float d = length(rel);
    float fw = max(fwidth(d), 0.75);
    float outerA = 1.0 - smoothstep(radius - fw, radius, d);
    if (outerA <= 0.0) discard;
    float innerEdge = max(0.0, radius - u_borderPx);
    float borderT = smoothstep(innerEdge - fw, innerEdge + fw, d);
    float ny = rel.y / max(radius, 1.0);
    vec3 fillRgb = u_fill.rgb * (1.0 + ny * 0.22);
    vec3 borderRgb = u_border.rgb * (1.0 + ny * 0.14);
    vec4 c = mix(vec4(fillRgb, u_fill.a), vec4(borderRgb, u_border.a), borderT);
    fragColor = vec4(c.rgb, c.a * outerA);
}
"""

        const val TEX_VERTEX = """
in vec3 a_position;
in vec2 a_texCoord0;
uniform vec2 u_screen;
uniform vec4 u_rect;
uniform vec4 u_uvRect;
out vec2 v_uv;

void main() {
    vec2 p = u_rect.xy + a_position.xy * u_rect.zw;
    vec2 ndc = (p / u_screen) * 2.0 - 1.0;
    v_uv = u_uvRect.xy + a_texCoord0 * u_uvRect.zw;
    gl_Position = vec4(ndc, 0.0, 1.0);
}
"""

        const val TEX_FRAGMENT = """
in vec2 v_uv;
uniform sampler2D u_tex;
uniform vec4 u_tint;
out vec4 fragColor;

void main() {
    vec4 s = texture(u_tex, v_uv);
    if (s.a < 0.05) discard;
    fragColor = s * u_tint;
}
"""
    }
}
