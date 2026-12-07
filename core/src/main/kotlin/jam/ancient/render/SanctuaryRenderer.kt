package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.ancient.colossus.Colossus
import jam.ancient.world.AwakeningCinematic
import jam.ancient.world.IntroSanctuary
import kotlin.math.cos
import kotlin.math.sin

/**
 * Renders the expanded 5-stage Solar Conduit Sanctuary:
 * - Ancient Bronze Sun-Magnifier Ring with translucent glowing solar glass lens & incoming sun shaft
 * - Rising/sinking Stone Shutter & Bronze Floor Pressure Plates with glowing floor conduits
 * - Heavy Draggable Rune Cubes (Zelda-style E-to-drag)
 * - 3 rotating conduit pylons, West Lock Pillar, Twin Meshed Cogwheels, and Dual-Seal Sword Altar
 * - Energy-fading long solar beams (fade out gracefully over 56m when aimed into open air)
 * - Every sanctuary piece lifts off and merges into the assembling Colossus (and crashes back down when defeated!)
 */
class SanctuaryRenderer : Disposable {
    private val boxMesh = weatheredStoneMesh()
    private val cylMesh = cylinderMesh(12)
    private val flareQuad = quadMesh()

    private val solidShader = shader(SOLID_VERTEX, SOLID_FRAGMENT)
    private val beamShader = shader(BEAM_VERTEX, BEAM_FRAGMENT)
    private val flareShader = shader(FLARE_VERTEX, FLARE_FRAGMENT)

    private val model = Matrix4()
    private val dir = Vector3()
    private val mid = Vector3()
    private val camRight = Vector3()
    private val camUp = Vector3()
    private val upRef = Vector3()
    private val axis = Vector3()
    private val colossusBodyTarget = Vector3()
    private val sunInStart = Vector3()
    private var pieceIndex = 0

    fun render(
        camera: Camera,
        sanctuary: IntroSanctuary,
        cinematic: AwakeningCinematic,
        colossus: Colossus,
        time: Float,
    ) {
        val asm = colossus.assembly
        val drawMasonry = asm < 0.985f

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)

        solidShader.bind()
        solidShader.setUniformMatrix("u_projView", camera.combined)
        solidShader.setUniformf("u_camPos", camera.position)
        solidShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        solidShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        solidShader.setUniformf("u_time", time)
        colossusBodyTarget.set(colossus.position.x, colossus.position.y + 34f, colossus.position.z)
        solidShader.setUniformf("u_colossusTarget", colossusBodyTarget)
        solidShader.setUniformf("u_assembly", asm)

        pieceIndex = 0

        if (drawMasonry) {
            // 1. Solid masonry plinths & colonnades
            for (s in sanctuary.solidBoxes) {
                if (kotlin.math.abs(s.cx - sanctuary.gearCenter.x) < 0.1f &&
                    kotlin.math.abs(s.cz - sanctuary.gearCenter.z) < 0.1f &&
                    kotlin.math.abs(s.cy - sanctuary.gearCenter.y) < 0.1f
                ) continue
                drawBox(s.cx, s.cy, s.cz, s.hx * 2f, s.hy * 2f, s.hz * 2f, s.yaw, 0f, 0f, 0.24f, 0.22f, 0.20f, 0f)
                if (s.hx >= 1.2f && s.hy >= 0.7f) {
                    drawBox(
                        s.cx, s.cy + s.hy - 0.16f, s.cz,
                        s.hx * 2.06f, 0.22f, s.hz * 2.06f,
                        s.yaw, 0f, 0f,
                        0.34f, 0.24f, 0.14f, 0f,
                    )
                }
            }

            // 2. Bronze Floor Pressure Plates & Floor Conduit Lines
            drawPressurePlates(sanctuary, time)

            // 3. Stone Shutter blocking initial Sun-Magnifier beam until Plate 1 is weighed down
            drawSunShutter(sanctuary)

            // 4. Heavy Draggable Rune Cubes (Zelda-style E-to-drag!)
            drawDraggableBlocks(sanctuary, time)

            // 5. Awakening levitating stone slabs
            for (p in sanctuary.platforms) {
                val glow = p.reveal * 0.85f
                drawCyl(p.x, p.y, p.z, p.radius, p.thickness, time * 0.22f + p.phase, 0.23f, 0.21f, 0.20f, 0f)
                drawCyl(p.x, p.y - p.thickness * 0.42f, p.z, p.radius * 0.82f, 0.20f, -time * 0.4f + p.phase, 0.42f, 0.28f, 0.16f, glow * 0.25f)
                if (p.reveal > 0.08f) {
                    drawBox(p.x, p.y - p.thickness * 0.72f, p.z, 0.55f, 0.55f, 0.55f, time * 1.4f + p.phase, 0.5f, 0.5f, 2.2f, 0.28f, 0.08f, glow)
                }
            }

            // 6. Ancient Sun-Magnifier Ring Cradle, Rotating Pylons 1-3, East Relay & West Lock Pillar
            drawSunMagnifierFrame(sanctuary.sourcePos, lit = !sanctuary.bladePulled)
            drawPylonTurret(sanctuary.pylon1Pos, sanctuary.pylon1Angle, lit = sanctuary.pylon1Lit)
            drawRelayCrystal(sanctuary.eastRelayPos, lit = sanctuary.eastRelayLit, time = time)
            drawPylonTurret(sanctuary.pylon2Pos, sanctuary.pylon2Angle, lit = sanctuary.eastRelayLit)
            drawPylonTurret(sanctuary.pylon3Pos, sanctuary.pylon3Angle, lit = sanctuary.northPrismLit)
            drawRelayCrystal(sanctuary.westLockPos, lit = sanctuary.westCrankUnlocked, time = time)

            // 7. Twin Meshed Giant Cogwheels + West & East Axle Cranks
            drawTwinMeshedGears(sanctuary, time)
            drawAxleCrank(sanctuary.westCrankPos, sanctuary.outerGearAngle, locked = !sanctuary.westCrankUnlocked, highlight = sanctuary.gearBlocked && sanctuary.westCrankUnlocked, time = time)
            drawAxleCrank(sanctuary.eastCrankPos, sanctuary.innerGearAngle, locked = false, highlight = sanctuary.gearBlocked, time = time)

            // 8. Planted Ancient Relic Blade + Dual Seals on the Central Sword Altar
            if (!sanctuary.bladePulled) {
                solidShader.setUniformf("u_assembly", 0f)
                drawPlantedBlade(sanctuary, time)
                solidShader.setUniformf("u_assembly", asm)
            }
        }

        // 9. Standalone Levitating Glowing Weak-Point Core Block
        if (cinematic.coreVisibility > 0.01f) {
            solidShader.setUniformf("u_assembly", 0f)
            drawWeakPointCore(colossus.corePos, cinematic.coreScale, cinematic.corePulseBoost, time)
        }

        // 10. Translucent Solar Magnifier Glass Lens, Incoming Sun Shaft & Energy-Fading Solar Beams
        if (!sanctuary.bladePulled && asm < 0.05f) {
            renderBeamsAndGlass(camera, sanctuary, time)
        }
    }

    /** Additive radial glare for the distant Weak-Point Core so it blazes through mist & god rays! */
    fun renderCoreBeacon(camera: Camera, colossus: Colossus, cinematic: AwakeningCinematic, time: Float) {
        if (cinematic.coreVisibility <= 0.01f) return

        camRight.set(camera.direction).crs(camera.up).nor()
        camUp.set(camRight).crs(camera.direction).nor()

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE)

        val dist = camera.position.dst(colossus.corePos)
        val size = (2.8f + dist * 0.095f) * (0.65f + 0.35f * cinematic.coreScale)
        flareShader.bind()
        flareShader.setUniformMatrix("u_projView", camera.combined)
        flareShader.setUniformf("u_camRight", camRight)
        flareShader.setUniformf("u_camUp", camUp)
        flareShader.setUniformf("u_center", colossus.corePos)
        flareShader.setUniformf("u_size", size)
        flareShader.setUniformf("u_time", time)
        flareShader.setUniformf("u_intensity", cinematic.coreVisibility * (0.55f + 0.45f * cinematic.corePulseBoost))
        flareQuad.render(flareShader, GL20.GL_TRIANGLES)

        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    /** Bronze cradle + circular sun-magnifier ring housing the glowing glass lens on the Source Monolith. */
    private fun drawSunMagnifierFrame(pos: Vector3, lit: Boolean) {
        // Forked bronze mounting arms rising from monolith top
        drawBox(pos.x, pos.y - 0.85f, pos.z - 1.15f, 0.32f, 1.35f, 0.32f, 0f, 0.25f, 0f, 0.44f, 0.30f, 0.16f, 0f)
        drawBox(pos.x, pos.y - 0.85f, pos.z + 1.15f, 0.32f, 1.35f, 0.32f, 0f, -0.25f, 0f, 0.44f, 0.30f, 0.16f, 0f)

        // Large bronze ring frame facing East (+X), tilted slightly up toward the storm sun!
        val ringR = 1.28f
        val segs = 12
        for (i in 0 until segs) {
            val a = i * (MathUtils.PI2 / segs)
            val ly = cos(a) * ringR
            val lz = sin(a) * ringR
            // Slight upward tilt around Z so lens catches the sun from above-west
            val rx = pos.x - ly * 0.22f
            val ry = pos.y + ly * 0.97f
            val rz = pos.z + lz
            drawBox(rx, ry, rz, 0.26f, 0.24f, 0.72f, 0f, a, -0.22f, 0.48f, 0.33f, 0.16f, 0f)
        }
        // Focal bronze needle ring slightly East of the glass where the solar beam concentrates
        val fGlow = if (lit) 1.0f else 0.1f
        drawBox(pos.x + 0.92f, pos.y, pos.z, 0.18f, 0.56f, 0.56f, 0f, 0.78f, 0f, if (lit) 2.6f else 0.4f, if (lit) 0.72f else 0.22f, if (lit) 0.18f else 0.12f, fGlow)
    }

    private fun drawSunShutter(sanctuary: IntroSanctuary) {
        val y = sanctuary.refY + 1.55f - sanctuary.shutterOpen * 3.1f
        val p = sanctuary.shutterPos
        drawBox(p.x, y, p.z, 1.38f, 3.85f, 3.25f, 0f, 0f, 0f, 0.20f, 0.19f, 0.18f, 0f)
        drawBox(p.x, y + 1.65f, p.z, 1.52f, 0.30f, 3.40f, 0f, 0f, 0f, 0.44f, 0.30f, 0.15f, 0f)
        val runeGlow = if (sanctuary.plates[0].pressed) 0.95f else 0.12f
        drawBox(p.x, y + 0.4f, p.z, 1.48f, 0.42f, 0.95f, 0f, 0f, 0f, 2.2f, 0.58f, 0.14f, runeGlow)
    }

    private fun drawPressurePlates(sanctuary: IntroSanctuary, time: Float) {
        for (pl in sanctuary.plates) {
            val press = pl.pressAmount
            val glow = if (pl.pressed) 0.92f else (0.14f + 0.08f * sin(time * 2.5f + pl.id))
            // Outer bronze bezel frame sunk into the desert sand
            drawCyl(pl.x, pl.baseY - 0.18f, pl.z, pl.radius + 0.26f, 0.36f, 0f, 0.38f, 0.26f, 0.14f, 0f)
            // Sinking central stone/bronze pressure pad
            val padY = pl.baseY + 0.08f - press * 0.16f
            drawCyl(pl.x, padY, pl.z, pl.radius * 0.88f, 0.22f, 0f, 0.24f, 0.22f, 0.20f, 0f)
            // Glowing rune sigil cross recessed on the plate top
            val cr = if (pl.pressed) 2.5f else 1.2f
            val cg = if (pl.pressed) 0.72f else 0.28f
            val cb = if (pl.pressed) 0.16f else 0.08f
            drawBox(pl.x, padY + 0.12f, pl.z, pl.radius * 1.15f, 0.06f, 0.24f, 0f, 0f, 0f, cr, cg, cb, glow)
            drawBox(pl.x, padY + 0.12f, pl.z, 0.24f, 0.06f, pl.radius * 1.15f, 0f, 0f, 0f, cr, cg, cb, glow)

            // Glowing floor conduit line visually wiring each Pressure Plate straight to what it activates!
            val segs = 6
            for (k in 0 until segs) {
                val f = (k + 0.5f) / segs
                val cx = MathUtils.lerp(pl.x, pl.conduitTarget.x, f)
                val cz = MathUtils.lerp(pl.z, pl.conduitTarget.z, f)
                val cy = jam.ancient.world.Terrain.height(cx, cz) + 0.09f
                val yaw = kotlin.math.atan2(pl.conduitTarget.x - pl.x, pl.conduitTarget.z - pl.z)
                val segLen = kotlin.math.hypot((pl.conduitTarget.x - pl.x).toDouble(), (pl.conduitTarget.z - pl.z).toDouble()).toFloat() / segs
                drawBox(
                    cx, cy, cz, 0.26f, 0.10f, segLen * 0.88f, yaw, 0f, 0f,
                    if (pl.pressed) 2.4f else 0.42f,
                    if (pl.pressed) 0.62f else 0.26f,
                    if (pl.pressed) 0.14f else 0.14f,
                    if (pl.pressed) 0.95f else 0.12f,
                )
            }
        }
    }

    private fun drawDraggableBlocks(sanctuary: IntroSanctuary, time: Float) {
        for (b in sanctuary.blocks) {
            val grabbed = b === sanctuary.grabbedBlock
            val lit = grabbed || b.onPlate
            val s = b.halfSize * 2f
            val glow = when {
                grabbed -> 0.95f
                b.onPlate -> 0.85f
                else -> 0.30f + 0.14f * sin(time * 2.8f + b.id * 1.7f)
            }
            // Heavy carved obsidian cube body
            drawBox(b.pos.x, b.pos.y, b.pos.z, s, s, s, 0f, 0f, 0f, 0.21f, 0.20f, 0.20f, 0f)
            // Oxidized bronze reinforced frame bands around top & bottom rims
            drawBox(b.pos.x, b.pos.y + b.halfSize - 0.14f, b.pos.z, s * 1.06f, 0.22f, s * 1.06f, 0f, 0f, 0f, 0.46f, 0.31f, 0.16f, 0f)
            drawBox(b.pos.x, b.pos.y - b.halfSize + 0.14f, b.pos.z, s * 1.06f, 0.22f, s * 1.06f, 0f, 0f, 0f, 0.46f, 0.31f, 0.16f, 0f)
            // Glowing rune sigil band inlaid around the middle so players immediately recognize it as draggable!
            drawBox(
                b.pos.x, b.pos.y, b.pos.z, s * 1.04f, 0.24f, s * 0.42f, 0f, 0f, 0f,
                if (lit) 2.5f else 1.7f, if (lit) 0.72f else 0.36f, if (lit) 0.18f else 0.10f, glow,
            )
            drawBox(
                b.pos.x, b.pos.y, b.pos.z, s * 0.42f, 0.24f, s * 1.04f, 0f, 0f, 0f,
                if (lit) 2.5f else 1.7f, if (lit) 0.72f else 0.36f, if (lit) 0.18f else 0.10f, glow,
            )
        }
    }

    private fun drawPylonTurret(pos: Vector3, yaw: Float, lit: Boolean) {
        drawCyl(pos.x, pos.y - 0.15f, pos.z, 0.78f, 0.95f, yaw, 0.36f, 0.25f, 0.14f, 0f)
        val fx = sin(yaw)
        val fz = cos(yaw)
        drawBox(pos.x + fx * 0.58f, pos.y, pos.z + fz * 0.58f, 0.52f, 0.52f, 1.10f, yaw, 0f, 0f, 0.44f, 0.30f, 0.16f, 0f)
        drawBox(
            pos.x + fx * 1.12f, pos.y, pos.z + fz * 1.12f, 0.38f, 0.38f, 0.32f, yaw, 0f, 0f,
            if (lit) 2.7f else 0.55f, if (lit) 0.28f else 0.14f, if (lit) 0.08f else 0.10f, if (lit) 1f else 0.15f,
        )
        drawBox(pos.x - fz * 0.65f, pos.y, pos.z + fx * 0.65f, 0.22f, 0.75f, 0.45f, yaw, 0f, 0f, 0.22f, 0.20f, 0.20f, 0f)
        drawBox(pos.x + fz * 0.65f, pos.y, pos.z - fx * 0.65f, 0.22f, 0.75f, 0.45f, yaw, 0f, 0f, 0.22f, 0.20f, 0.20f, 0f)
    }

    private fun drawRelayCrystal(pos: Vector3, lit: Boolean, time: Float) {
        drawBox(pos.x, pos.y - 0.45f, pos.z, 1.1f, 0.45f, 1.1f, 0f, 0f, 0f, 0.36f, 0.24f, 0.14f, 0f)
        drawBox(
            pos.x, pos.y, pos.z, 0.62f, 0.62f, 0.62f, time * 1.1f, 0.6f, 0.6f,
            if (lit) 2.8f else 0.32f, if (lit) 0.32f else 0.12f, if (lit) 0.08f else 0.10f, if (lit) 1f else 0f,
        )
    }

    private fun drawTwinMeshedGears(sanctuary: IntroSanctuary, time: Float) {
        val cx = sanctuary.gearCenter.x
        val cy = sanctuary.gearCenter.y
        val cz = sanctuary.gearCenter.z

        drawBox(cx, cy, cz, 14.2f, 0.66f, 0.66f, 0f, 0f, 0f, 0.30f, 0.21f, 0.13f, 0f)
        drawBox(cx, cy, cz, 1.55f, 1.55f, 1.65f, 0f, 0f, sanctuary.innerGearAngle, 0.44f, 0.29f, 0.15f, 0f)

        val outRot = sanctuary.outerGearAngle
        val outRimR = 3.72f
        val outToothR = 4.52f
        val outSegs = 12
        for (i in 0 until outSegs) {
            val a = i * (MathUtils.PI2 / outSegs) + outRot
            val sx = sin(a)
            val sy = cos(a)
            if (i == 0) {
                val aL = a - 0.19f
                val aR = a + 0.19f
                val glow = if (sanctuary.outerGearStep == 0) 1.0f else (0.50f + 0.25f * sin(time * 3.0f))
                drawBox(cx + sin(aL) * (outRimR + 0.35f), cy + cos(aL) * (outRimR + 0.35f), cz, 0.38f, 1.35f, 1.10f, 0f, 0f, -aL, 2.3f, 0.62f, 0.14f, glow)
                drawBox(cx + sin(aR) * (outRimR + 0.35f), cy + cos(aR) * (outRimR + 0.35f), cz, 0.38f, 1.35f, 1.10f, 0f, 0f, -aR, 2.3f, 0.62f, 0.14f, glow)
                continue
            }
            drawBox(cx + sx * outToothR, cy + sy * outToothR, cz, 0.88f, 0.90f, 0.86f, 0f, 0f, -a, 0.38f, 0.26f, 0.15f, 0f)
            drawBox(cx + sx * outRimR, cy + sy * outRimR, cz, 1.85f, 1.10f, 0.82f, 0f, 0f, -a, 0.21f, 0.19f, 0.18f, 0f)
        }

        val inRot = sanctuary.innerGearAngle
        val inRimR = 2.45f
        val inSegs = 8
        for (i in 0 until inSegs) {
            val a = i * (MathUtils.PI2 / inSegs) + inRot
            val sx = sin(a)
            val sy = cos(a)
            if (i == 0) {
                val aL = a - 0.24f
                val aR = a + 0.24f
                val glow = if (sanctuary.innerGearStep == 0) 1.0f else (0.52f + 0.25f * sin(time * 3.6f + 1.2f))
                drawBox(cx + sin(aL) * inRimR, cy + cos(aL) * inRimR, cz, 0.32f, 0.95f, 1.28f, 0f, 0f, -aL, 2.6f, 0.30f, 0.08f, glow)
                drawBox(cx + sin(aR) * inRimR, cy + cos(aR) * inRimR, cz, 0.32f, 0.95f, 1.28f, 0f, 0f, -aR, 2.6f, 0.30f, 0.08f, glow)
                continue
            }
            drawBox(cx + sx * inRimR, cy + sy * inRimR, cz, 1.55f, 0.86f, 1.16f, 0f, 0f, -a, 0.44f, 0.28f, 0.14f, 0f)
            if (i % 2 == 0) {
                drawBox(cx + sx * (inRimR * 0.55f), cy + sy * (inRimR * 0.55f), cz, 0.55f, inRimR * 0.72f, 0.95f, 0f, 0f, -a, 0.34f, 0.22f, 0.13f, 0f)
            }
        }
    }

    private fun drawAxleCrank(pos: Vector3, spinYaw: Float, locked: Boolean, highlight: Boolean, time: Float) {
        val pulse = if (highlight) 0.65f + 0.30f * sin(time * 4.5f) else 0.18f
        drawCyl(pos.x, pos.y - 0.15f, pos.z, 0.42f, 1.1f, spinYaw, 0.44f, 0.30f, 0.16f, 0f)
        drawBox(pos.x, pos.y + 0.22f, pos.z, 1.75f, 0.20f, 0.20f, spinYaw, 0f, 0f, 0.50f, 0.34f, 0.18f, 0f)
        drawBox(pos.x, pos.y + 0.22f, pos.z, 0.20f, 0.20f, 1.75f, spinYaw, 0f, 0f, 0.50f, 0.34f, 0.18f, 0f)
        if (locked) {
            for (k in 0..3) {
                val a = k * MathUtils.HALF_PI + 0.4f
                drawBox(pos.x + cos(a) * 0.85f, pos.y + 0.22f, pos.z + sin(a) * 0.85f, 0.18f, 1.25f, 0.18f, -a, 0.25f, 0f, 1.8f, 0.14f, 0.05f, 0.85f)
            }
        } else {
            drawBox(pos.x, pos.y + 0.56f, pos.z, 0.34f, 0.34f, 0.34f, time * 1.4f, 0.5f, 0.5f, 2.3f, 0.55f, 0.14f, pulse)
        }
    }

    private fun drawPlantedBlade(sanctuary: IntroSanctuary, time: Float) {
        val b = sanctuary.bladePos
        val lit = sanctuary.altarUnsealed
        val pullLift = sanctuary.bladePullOffset
        val hover = if (lit && pullLift <= 0.001f) 0.12f + sin(time * 2.8f) * 0.06f else pullLift
        drawBox(b.x, b.y + 0.65f + hover, b.z, 0.16f, 1.65f, 0.06f, 0f, 0f, 0f, if (lit) 2.3f else 0.56f, if (lit) 0.72f else 0.24f, if (lit) 0.24f else 0.18f, if (lit) 0.95f else 0.15f)
        drawBox(b.x, b.y + 1.42f + hover, b.z, 0.68f, 0.14f, 0.16f, 0f, 0f, 0f, 0.58f, 0.42f, 0.22f, if (lit) 0.40f else 0f)
        drawBox(b.x, b.y + 1.72f + hover, b.z, 0.12f, 0.48f, 0.12f, 0f, 0f, 0f, 0.20f, 0.14f, 0.10f, 0f)
        drawBox(b.x, b.y + 1.98f + hover, b.z, 0.22f, 0.22f, 0.22f, time, 0.5f, 0.5f, 2.5f, 0.45f, 0.12f, if (lit) 1.0f else 0.25f)

        // Seal 1 (Outer tall crimson bars): unlocked by the Solar Beam through the Twin Cogwheels!
        if (!sanctuary.solarSealOpen) {
            for (k in 0..3) {
                val a = time * 0.55f + k * MathUtils.HALF_PI
                drawBox(b.x + cos(a) * 1.55f, b.y + 1.35f, b.z + sin(a) * 1.55f, 0.22f, 1.45f, 0.22f, -a, 0.18f, 0f, 1.8f, 0.16f, 0.06f, 0.72f)
            }
        }
        // Seal 2 (Inner low amber-crimson lock ring): unlocked by Pressure Plate 2!
        if (!sanctuary.groundSealOpen) {
            for (k in 0..3) {
                val a = -time * 0.85f + k * MathUtils.HALF_PI + 0.78f
                drawBox(b.x + cos(a) * 0.96f, b.y + 0.65f, b.z + sin(a) * 0.96f, 0.20f, 0.85f, 0.20f, -a, -0.15f, 0f, 2.1f, 0.36f, 0.08f, 0.78f)
            }
        }
    }

    private fun drawWeakPointCore(pos: Vector3, scale: Float, pulseBoost: Float, time: Float) {
        val pulse = 0.85f + 0.25f * sin(time * 3.8f) + pulseBoost * 0.55f
        val s = 0.88f * scale
        drawBox(pos.x, pos.y, pos.z, s, s * 1.35f, s, time * 1.15f, 0.55f + sin(time * 1.3f) * 0.25f, 0.42f, 2.6f * pulse, 0.28f * pulse, 0.06f * pulse, 1.0f)
        val ringR = s * 1.25f
        for (i in 0..3) {
            val a = time * 1.8f + i * MathUtils.HALF_PI
            drawBox(
                pos.x + cos(a) * ringR, pos.y + sin(a * 0.7f) * ringR * 0.35f, pos.z + sin(a) * ringR,
                s * 0.24f, s * 0.75f, s * 0.24f, -a, 0.3f, 0f,
                0.38f, 0.24f, 0.14f, 0.25f,
            )
        }
    }

    private fun renderBeamsAndGlass(camera: Camera, sanctuary: IntroSanctuary, time: Float) {
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE)

        beamShader.bind()
        beamShader.setUniformMatrix("u_projView", camera.combined)
        beamShader.setUniformf("u_time", time)

        // 1. Translucent Glowing Amber-Gold Solar Magnifier Glass Disc inside the bronze ring!
        val sp = sanctuary.sourcePos
        model.idt().translate(sp.x, sp.y, sp.z).rotate(Vector3.Z, 78f).scale(1.16f, 0.09f, 1.16f)
        beamShader.setUniformMatrix("u_model", model)
        beamShader.setUniformf("u_color", 1.75f, 1.18f, 0.46f, 0.58f)
        beamShader.setUniformf("u_fadeTail", 0f)
        cylMesh.render(beamShader, GL20.GL_TRIANGLES)

        // 2. Incoming ethereal sun-shaft cone pouring from the storm sun into the glass magnifier!
        sunInStart.set(sp).mulAdd(Atmosphere.lightDir, 18f)
        drawBeamCylinder(sunInStart, sp, coreR = 0.85f, auraR = 1.65f, r = 1.45f, g = 1.05f, b = 0.48f, alpha = 0.14f, fadeTail = 1f, invertFade = true)

        // 3. Focused Solar Conduit Beams (taper & fade smoothly over 56m when aiming into open air!)
        for (b in sanctuary.beams) {
            if (!b.active) continue
            drawBeamCylinder(
                b.start, b.end,
                coreR = 0.11f, auraR = 0.30f,
                r = 2.8f, g = 0.62f, b = 0.18f, alpha = 0.92f,
                fadeTail = if (b.fadesOut) 1f else 0f,
                invertFade = false,
            )
        }

        // 4. Focal glare on the Sun-Magnifier glass + impact flares on Shutter / Giant Gear!
        camRight.set(camera.direction).crs(camera.up).nor()
        camUp.set(camRight).crs(camera.direction).nor()
        flareShader.bind()
        flareShader.setUniformMatrix("u_projView", camera.combined)
        flareShader.setUniformf("u_camRight", camRight)
        flareShader.setUniformf("u_camUp", camUp)
        flareShader.setUniformf("u_time", time)

        // Bright sun-glint on the magnifying glass focal point
        flareShader.setUniformf("u_center", sp.x + 0.55f, sp.y, sp.z)
        flareShader.setUniformf("u_size", 2.3f + sin(time * 4.5f) * 0.22f)
        flareShader.setUniformf("u_intensity", 0.95f)
        flareQuad.render(flareShader, GL20.GL_TRIANGLES)

        if (sanctuary.shutterBlockingBeam) {
            flareShader.setUniformf("u_center", sanctuary.shutterBlockPoint)
            flareShader.setUniformf("u_size", 2.2f + sin(time * 16f) * 0.30f)
            flareShader.setUniformf("u_intensity", 1.05f)
            flareQuad.render(flareShader, GL20.GL_TRIANGLES)
        }
        if (sanctuary.gearBlocked) {
            flareShader.setUniformf("u_center", sanctuary.gearBlockPoint)
            flareShader.setUniformf("u_size", 2.4f + sin(time * 18f) * 0.35f)
            flareShader.setUniformf("u_intensity", 1.15f)
            flareQuad.render(flareShader, GL20.GL_TRIANGLES)
        }

        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    private fun drawBeamCylinder(
        start: Vector3, end: Vector3,
        coreR: Float, auraR: Float,
        r: Float, g: Float, b: Float, alpha: Float,
        fadeTail: Float, invertFade: Boolean,
    ) {
        dir.set(end).sub(start)
        val len = dir.len()
        if (len < 0.05f) return
        mid.set(start).add(end).scl(0.5f)
        dir.scl(1f / len)

        upRef.set(0f, 1f, 0f)
        val dot = MathUtils.clamp(upRef.dot(dir), -1f, 1f)
        model.idt().translate(mid)
        if (dot < -0.999f) {
            model.rotate(Vector3.X, 180f)
        } else if (dot < 0.999f) {
            axis.set(upRef).crs(dir).nor()
            val deg = kotlin.math.acos(dot.toDouble()).toFloat() * MathUtils.radiansToDegrees
            model.rotate(axis, deg)
        }

        val fadeMode = if (invertFade) -1f else fadeTail
        beamShader.setUniformf("u_fadeTail", fadeMode)

        model.scale(coreR, len, coreR)
        beamShader.setUniformMatrix("u_model", model)
        beamShader.setUniformf("u_color", r, g, b, alpha)
        cylMesh.render(beamShader, GL20.GL_TRIANGLES)

        val ratio = auraR / coreR.coerceAtLeast(0.01f)
        model.scale(ratio, 1.0f, ratio)
        beamShader.setUniformMatrix("u_model", model)
        beamShader.setUniformf("u_color", r * 0.68f, g * 0.32f, b * 0.25f, alpha * 0.36f)
        cylMesh.render(beamShader, GL20.GL_TRIANGLES)
    }

    private fun drawBox(
        x: Float, y: Float, z: Float,
        sx: Float, sy: Float, sz: Float,
        yaw: Float, tiltX: Float, tiltZ: Float,
        r: Float, g: Float, b: Float, emissive: Float,
    ) {
        model.idt().translate(x, y, z)
        if (yaw != 0f) model.rotateRad(Vector3.Y, yaw)
        if (tiltX != 0f) model.rotateRad(Vector3.X, tiltX)
        if (tiltZ != 0f) model.rotateRad(Vector3.Z, tiltZ)
        model.scale(sx, sy, sz)
        solidShader.setUniformMatrix("u_model", model)
        solidShader.setUniformf("u_color", r, g, b)
        solidShader.setUniformf("u_emissive", emissive)
        solidShader.setUniformf("u_pieceSeed", ((pieceIndex++ * 37) % 101) / 101f)
        boxMesh.render(solidShader, GL20.GL_TRIANGLES)
    }

    private fun drawCyl(
        x: Float, y: Float, z: Float,
        radius: Float, height: Float, yaw: Float,
        r: Float, g: Float, b: Float, emissive: Float,
    ) {
        model.idt().translate(x, y, z)
        if (yaw != 0f) model.rotateRad(Vector3.Y, yaw)
        model.scale(radius, height, radius)
        solidShader.setUniformMatrix("u_model", model)
        solidShader.setUniformf("u_color", r, g, b)
        solidShader.setUniformf("u_emissive", emissive)
        solidShader.setUniformf("u_pieceSeed", ((pieceIndex++ * 37) % 101) / 101f)
        cylMesh.render(solidShader, GL20.GL_TRIANGLES)
    }

    override fun dispose() {
        boxMesh.dispose()
        cylMesh.dispose()
        flareQuad.dispose()
        solidShader.dispose()
        beamShader.dispose()
        flareShader.dispose()
    }

    private companion object {
        const val SOLID_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
uniform mat4 u_projView;
uniform mat4 u_model;
uniform float u_assembly;
uniform float u_pieceSeed;
uniform float u_time;
uniform vec3 u_colossusTarget;
out vec3 v_normal;
out vec3 v_world;
out float v_flightGlow;

mat3 rot3(float rx, float ry, float rz) {
    float cx = cos(rx), sx = sin(rx);
    float cy = cos(ry), sy = sin(ry);
    float cz = cos(rz), sz = sin(rz);
    return mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy) *
           mat3(1.0, 0.0, 0.0, 0.0, cx, -sx, 0.0, sx, cx) *
           mat3(cz, -sz, 0.0, sz, cz, 0.0, 0.0, 0.0, 1.0);
}

void main() {
    vec4 baseWorld = u_model * vec4(a_position, 1.0);
    vec3 n = normalize(mat3(u_model) * a_normal);
    v_flightGlow = 0.0;

    if (u_assembly > 0.002) {
        vec3 pieceCenter = (u_model * vec4(0.0, 0.0, 0.0, 1.0)).xyz;
        vec3 offset = baseWorld.xyz - pieceCenter;
        float h1 = fract(u_pieceSeed * 17.31);
        float h2 = fract(u_pieceSeed * 43.17);
        float stagger = 0.08 + h1 * 0.34;
        float localT = clamp((u_assembly - stagger * 0.72) / (1.0 - stagger * 0.72), 0.0, 1.0);
        float ease = localT * localT * (3.0 - 2.0 * localT);
        float mid = sin(ease * 3.14159265);

        vec3 target = u_colossusTarget + vec3((h1 - 0.5) * 18.0, (h2 - 0.5) * 26.0, (h1 - h2) * 12.0);
        vec3 curCenter = mix(pieceCenter, target, ease);
        curCenter.y += mid * (16.0 + 22.0 * h2);
        curCenter.x += mid * (h1 > 0.5 ? 1.0 : -1.0) * (8.0 + 14.0 * h2);

        float scaleKeep = 1.0 - smoothstep(0.84, 0.99, localT);
        mat3 spin = rot3(mid * (h1 - 0.5) * 6.5, mid * (h2 - 0.5) * 7.5, mid * 5.0);
        baseWorld.xyz = curCenter + spin * (offset * scaleKeep);
        n = normalize(spin * n);
        v_flightGlow = mid * 1.15;
    }

    v_world = baseWorld.xyz;
    v_normal = n;
    gl_Position = u_projView * baseWorld;
}
"""

        val SOLID_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in float v_flightGlow;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
uniform vec3 u_color;
uniform float u_emissive;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    vec3 n = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 3.0);

    float grain = 0.92 + 0.08 * sin(v_world.x * 2.1 + v_world.z * 1.9) * cos(v_world.y * 2.4);
    vec3 lit = u_color * grain * (diff * vec3(1.12, 0.94, 0.76) + sky * vec3(0.32, 0.37, 0.44)) + vec3(0.18, 0.17, 0.16) * rim * 0.45;
    vec3 color = mix(lit, u_color, clamp(u_emissive, 0.0, 1.0));
    color += vec3(1.45, 0.32, 0.06) * v_flightGlow * (0.28 + 0.72 * rim);
    float fogScale = mix(1.0, 0.08, clamp(u_emissive, 0.0, 1.0));

    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, fogScale);
    fragColor = vec4(color, 1.0);
}
"""

        const val BEAM_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
uniform mat4 u_projView;
uniform mat4 u_model;
uniform float u_fadeTail;
out vec3 v_local;

void main() {
    float tAlong = clamp(a_position.y + 0.5, 0.0, 1.0);
    vec3 p = a_position;
    if (u_fadeTail > 0.5) {
        // Taper un-aimed solar ray gently as it loses energy across 56m of desert mist
        float taper = mix(1.0, 0.24, smoothstep(0.20, 1.0, tAlong));
        p.x *= taper;
        p.z *= taper;
    } else if (u_fadeTail < -0.5) {
        // Sun-shaft cone widens toward the sky (tAlong=0) and concentrates onto the lens (tAlong=1)
        float cone = mix(1.85, 0.78, tAlong);
        p.x *= cone;
        p.z *= cone;
    }
    v_local = a_position;
    gl_Position = u_projView * (u_model * vec4(p, 1.0));
}
"""

        const val BEAM_FRAGMENT = """
in vec3 v_local;
uniform vec4 u_color;
uniform float u_time;
uniform float u_fadeTail;
out vec4 fragColor;

void main() {
    float tAlong = clamp(v_local.y + 0.5, 0.0, 1.0);
    float wave = 0.84 + 0.16 * sin(tAlong * 22.0 - u_time * 12.0);
    float energy = 1.0;
    if (u_fadeTail > 0.5) {
        energy = 1.0 - smoothstep(0.15, 1.0, tAlong);
        energy *= energy;
    } else if (u_fadeTail < -0.5) {
        // Incoming sun shaft dissolves invisibly into the overcast sky above the glass lens
        float soft = smoothstep(0.10, 0.92, tAlong);
        energy = soft * soft * 0.72;
    }
    fragColor = vec4(u_color.rgb * wave * (0.35 + 0.65 * energy), u_color.a * energy);
}
"""

        const val FLARE_VERTEX = """
in vec3 a_position;
uniform mat4 u_projView;
uniform vec3 u_center;
uniform vec3 u_camRight;
uniform vec3 u_camUp;
uniform float u_size;
out vec2 v_uv;

void main() {
    v_uv = a_position.xy * 2.0;
    vec3 world = u_center + u_camRight * (a_position.x * u_size) + u_camUp * (a_position.y * u_size);
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        const val FLARE_FRAGMENT = """
in vec2 v_uv;
uniform float u_time;
uniform float u_intensity;
out vec4 fragColor;

void main() {
    float r = length(v_uv);
    if (r > 1.0) discard;
    float pulse = 0.88 + 0.14 * sin(u_time * 4.5);
    float core = exp(-r * r * 14.0);
    float halo = exp(-r * r * 3.6) * 0.58;
    float crossStreak = (exp(-abs(v_uv.y) * 18.0) * exp(-abs(v_uv.x) * 2.2) +
                         exp(-abs(v_uv.x) * 18.0) * exp(-abs(v_uv.y) * 2.2)) * 0.35;
    float a = clamp((core * 1.4 + halo + crossStreak) * pulse * u_intensity, 0.0, 1.0);
    vec3 col = mix(vec3(1.15, 0.10, 0.02), vec3(1.5, 0.72, 0.25), clamp(core * 1.15, 0.0, 1.0));
    fragColor = vec4(col, a);
}
"""
    }
}
