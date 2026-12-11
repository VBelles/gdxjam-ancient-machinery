package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.ancient.colossus.Colossus
import jam.ancient.world.ColossusArena
import jam.ancient.world.FoldOutIsland
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Renders the Orbiting 3-Stage Fold-Out Floating Puzzle Island Gauntlet traveling WITH the marching Colossus:
 * - 9 Ascending Orbiting Stepping Platforms (Stages 0, 1, 2) + 2 Dynamic Final Sky-Bridge Slabs
 * - 3 Fold-Out Floating Puzzle Islands whose Left, Right & Outer Wings unfold smoothly like an ancient
 *   clockwork lotus when the rogue lands on them, and fold back cleanly when left!
 * - Island 0: Counterweight Draggable Rune Cube, Bronze Pressure Plate & Floor Conduit
 * - Island 1: Solar Mirror Relay (Sun-Source, Pylon A, Pylon B, Seal Receiver & 90-deg Solar Beams)
 * - Island 2: Monumental Twin Meshed Cogwheels, Coupled Cranks & Summit Solar Anchor Harpoon
 * - Aether Launch Pads, Active Tether Beam & Exposed Crown Beacon!
 */
class ArenaRenderer : Disposable {
    private val boxMesh = weatheredStoneMesh()
    private val railMesh = cubeMesh()
    private val cylMesh = cylinderMesh(12)
    private val gearMesh = loadObjMesh("models/temple_gear.obj", zUpToYUp = false)
    private val runeCubeMesh = loadObjMesh("models/rune_cube.obj", smoothThresholdDeg = 38f)
    private val crankMesh = loadObjMesh("models/axle_crank.obj")
    private val plateMesh = loadObjMesh("models/pressure_plate.obj", smoothThresholdDeg = 42f)
    private val crystalMesh = loadObjMesh("models/relay_crystal.obj", smoothThresholdDeg = 0f)
    private val slabMesh = loadObjMesh("models/floating_slab.obj", smoothThresholdDeg = 42f)
    private val shutterMesh = loadObjMesh("models/shutter_gate.obj", smoothThresholdDeg = 38f)
    private val turretMesh = loadObjMesh("models/pylon_turret.obj")
    private val harpoonMesh = loadObjMesh("models/solar_harpoon.obj", smoothThresholdDeg = 42f)
    private val launchPadMesh = loadObjMesh("models/launch_pad.obj", smoothThresholdDeg = 42f)
    private val obeliskMesh = loadObjMesh("models/seal_obelisk.obj", smoothThresholdDeg = 42f)
    private val flareQuad = quadMesh()

    private val solidShader = shader(SOLID_VERTEX, SOLID_FRAGMENT)
    private val beamShader = shader(BEAM_VERTEX, BEAM_FRAGMENT)
    private val flareShader = shader(FLARE_VERTEX, FLARE_FRAGMENT)

    private val model = Matrix4()
    private val dir = Vector3()
    private val mid = Vector3()
    private val upRef = Vector3()
    private val axis = Vector3()
    private val camRight = Vector3()
    private val camUp = Vector3()
    private val tmpP = Vector3()
    private val tmpStart = Vector3()
    private val tmpEnd = Vector3()
    private val tmpCrown = Vector3()
    private var shadowShader: ShaderProgram? = null

    fun renderShadow(shadow: ShadowMapper, arena: ColossusArena, colossus: Colossus, time: Float, reveal: Float = 1f) {
        if (!arena.active || reveal <= 0.01f) return
        val easeRev = reveal * reveal * (3f - 2f * reveal)
        val sh = shadow.modelDepthShader
        sh.bind()
        sh.setUniformMatrix("u_lightProjView", shadow.lightProjView)
        shadowShader = sh
        drawAllSolids(arena, colossus, easeRev, time)
        shadowShader = null
    }

    fun render(camera: Camera, arena: ColossusArena, colossus: Colossus, time: Float, reveal: Float = 1f, shadow: ShadowMapper? = null) {
        if (!arena.active || reveal <= 0.01f) return
        val easeRev = reveal * reveal * (3f - 2f * reveal)

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)

        solidShader.bind()
        solidShader.setUniformMatrix("u_projView", camera.combined)
        solidShader.setUniformf("u_camPos", camera.position)
        solidShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        solidShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        solidShader.setUniformf("u_time", time)
        shadow?.bindToShader(solidShader)

        drawAllSolids(arena, colossus, easeRev, time)
    }

    /** Additive beams, guiding beacons & tether flares (called after SkyRenderer so sky never erases them!). */
    fun renderTransparent(camera: Camera, arena: ColossusArena, colossus: Colossus, time: Float, reveal: Float = 1f) {
        if (!arena.active || reveal <= 0.01f) return
        val easeRev = reveal * reveal * (3f - 2f * reveal)
        renderBeamsAndBeacons(camera, arena, colossus, time, easeRev)
    }

    private fun drawAllSolids(arena: ColossusArena, colossus: Colossus, easeRev: Float, time: Float) {
        // 1. Stepping Platforms & Final Sky-Bridge Slabs
        for (p in arena.platforms) {
            val s = p.reveal * easeRev
            if (s <= 0.02f) continue
            val sc = 0.12f + 0.88f * s
            val isBridge = p.isBridge
            val slabR = if (isBridge) 0.24f else 0.21f
            val slabG = if (isBridge) 0.21f else 0.195f
            val slabB = if (isBridge) 0.18f else 0.19f
            drawMesh(slabMesh, p.x, p.y, p.z, p.radius * sc, p.thickness * sc, p.radius * sc, time * 0.22f + p.phase, 0f, 0f, slabR, slabG, slabB, 0f)
            // Forged-bronze rim band
            drawCyl(
                p.x, p.y + p.thickness * 0.20f * sc, p.z,
                p.radius * (if (isBridge) 1.03f else 1.02f) * sc,
                0.16f * sc, -time * 0.35f + p.phase,
                if (isBridge) 2.3f else 0.42f,
                if (isBridge) 0.68f else 0.28f,
                if (isBridge) 0.16f else 0.15f,
                if (isBridge) p.glow * 0.65f else 0f,
            )
            // Spinning clockwork bronze gear ring underneath
            drawGear(
                p.x, p.y - p.thickness * 0.56f * sc, p.z,
                p.radius * 0.78f * sc,
                time * (if (p.id % 2 == 0) 0.46f else -0.46f) + p.phase,
                horizontal = true, yaw = 0f,
                0.40f, 0.27f, 0.15f, p.glow * 0.22f,
            )
            // Levitating ember core crystal underneath
            if (p.glow > 0.08f) {
                val cr = if (isBridge) 2.7f else 2.2f
                val cg = if (isBridge) 0.78f else 0.44f
                val cb = if (isBridge) 0.18f else 0.10f
                drawBox(p.x, p.y - p.thickness * 0.96f * sc, p.z, 0.62f * sc, 0.62f * sc, 0.62f * sc, time * 1.5f + p.phase, 0.5f, 0.5f, cr, cg, cb, p.glow)
            }
        }

        // 2. The 3 Fold-Out Floating Puzzle Islands!
        for (isl in arena.islands) {
            if (!isl.unlocked) continue
            drawFoldOutIsland(isl, easeRev, time)
        }

        // 3. Puzzle Mechanisms on Expanded Fold-Out Islands
        val e0 = smoothstep(0.32f, 0.92f, arena.islands[0].expand) * easeRev
        if (e0 > 0.02f) drawIsland0Mechanisms(arena, e0, time)

        val e1 = smoothstep(0.32f, 0.92f, arena.islands[1].expand) * easeRev
        if (e1 > 0.02f) drawIsland1Mechanisms(arena, e1, time)

        val e2 = smoothstep(0.32f, 0.92f, arena.islands[2].expand) * easeRev
        if (e2 > 0.02f) drawIsland2Mechanisms(arena, colossus, e2, time)

        // 4. Aether Launch Pads (Entry Express Recall Pad, Island Boost Pads, Final Crown Launch Pad!)
        for (pad in arena.launchPads) {
            if (!pad.active) continue
            val glow = 0.85f + 0.15f * sin(time * 5.2f + pad.id) + pad.pulseFlash * 0.6f
            val r = pad.radius * easeRev
            drawMesh(launchPadMesh, pad.pos.x, pad.pos.y - 0.02f, pad.pos.z, r, r * 0.88f, r, time * 0.18f + pad.id, 0f, 0f, 0.64f, 0.46f, 0.22f, 0f)
            val cr = if (pad.isCrownPad) 3.0f else 2.5f
            val cg = if (pad.isCrownPad) 0.86f else 0.68f
            val cb = 0.18f
            drawBox(pad.pos.x, pad.pos.y + 0.08f, pad.pos.z, r * 1.15f, 0.06f, 0.22f, time * 1.5f, 0f, 0f, cr, cg, cb, glow)
            drawBox(pad.pos.x, pad.pos.y + 0.08f, pad.pos.z, 0.22f, 0.06f, r * 1.15f, time * 1.5f, 0f, 0f, cr, cg, cb, glow)
            val lift = (time * 1.35f + pad.id * 0.35f) % 1.0f
            val ringY = pad.pos.y + 0.35f + lift * 1.85f
            drawCyl(pad.pos.x, ringY, pad.pos.z, r * (0.82f - lift * 0.28f), 0.10f, time * 2.1f, cr, cg, cb, (1f - lift) * 0.92f)
        }
    }

    /** Renders a single Fold-Out Floating Puzzle Island with animated unfolding/folding clockwork wing decks! */
    private fun drawFoldOutIsland(isl: FoldOutIsland, rev: Float, time: Float) {
        val e = isl.expand * isl.expand * (3f - 2f * isl.expand)
        val c = isl.center
        val t = isl.deckThickness * rev
        val solvedGlow = if (isl.solved) 0.88f else (0.28f + 0.14f * sin(time * 2.6f + isl.index))

        // 1. Core Deck (always solid & level!)
        drawBox(c.x, c.y, c.z, isl.coreHalfT * 2f * rev, t, isl.coreHalfR * 2f * rev, isl.yaw, 0f, 0f, 0.21f, 0.20f, 0.195f, 0f)
        // Forged-bronze chamfer trim around Core Deck (kept below the deck top so it never pokes through)
        drawBox(c.x, c.y + t * 0.22f, c.z, (isl.coreHalfT * 2f + 0.24f) * rev, 0.22f * rev, (isl.coreHalfR * 2f + 0.24f) * rev, isl.yaw, 0f, 0f, 0.40f, 0.27f, 0.14f, 0f)
        // Giant spinning bronze gear & glowing levitation heart underneath Core Deck
        drawGear(c.x, c.y - t * 0.72f, c.z, 4.4f * rev, time * (if (isl.index % 2 == 0) 0.36f else -0.36f), horizontal = true, yaw = 0f, 0.42f, 0.28f, 0.15f, solvedGlow * 0.28f)
        drawBox(c.x, c.y - t * 1.45f, c.z, 1.05f * rev, 1.05f * rev, 1.05f * rev, time * 1.2f + isl.index, 0.5f, 0.5f, if (isl.solved) 2.8f else 2.2f, if (isl.solved) 0.82f else 0.42f, 0.16f, solvedGlow)

        // 2. Left & Right Fold-Out Wings (tuck folded underneath Core when e=0; glide out flush at e=1!)
        for (side in -1..1 step 2) {
            val slideT = MathUtils.lerp(2.4f, 7.3f, e) * side
            val dropY = MathUtils.lerp(-2.1f, 0f, e)
            val foldTiltZ = (1f - e) * (-side * 1.18f) // folds downward beneath the core deck!
            val wingScale = MathUtils.lerp(0.62f, 1.0f, e) * rev
            val wx = c.x + isl.tangX * slideT
            val wy = c.y + dropY
            val wz = c.z + isl.tangZ * slideT
            drawBox(wx, wy, wz, 5.8f * wingScale, t * 0.94f, 7.2f * wingScale, isl.yaw, 0f, foldTiltZ, 0.22f, 0.205f, 0.195f, 0f)
            drawBox(wx, wy + t * 0.20f * e, wz, 5.95f * wingScale, 0.20f * rev, 7.35f * wingScale, isl.yaw, 0f, foldTiltZ, 0.39f, 0.26f, 0.14f, 0f)
            // Glowing hinge seam beam where wing locks into Core Deck!
            if (e > 0.25f) {
                val hx = c.x + isl.tangX * (4.7f * side)
                val hz = c.z + isl.tangZ * (4.7f * side)
                drawBox(hx, c.y + t * 0.51f, hz, 0.24f, 0.08f, 6.4f * e, isl.yaw, 0f, 0f, 2.5f, 0.70f, 0.16f, e * (0.45f + 0.45f * (if (isl.solved) 1f else 0f)))
            }
            // Decorative sculpted temple corner obelisks rising at the outer wing tips when unfolded
            if (e > 0.40f) {
                val obH = 3.2f * ((e - 0.40f) / 0.60f) * rev
                val ox = c.x + isl.tangX * (9.7f * side) + isl.radX * 2.9f
                val oz = c.z + isl.tangZ * (9.7f * side) + isl.radZ * 2.9f
                drawMesh(obeliskMesh, ox, isl.topY, oz, 1.05f * rev, obH, 1.05f * rev, isl.yaw, 0f, 0f, 0.64f, 0.54f, 0.40f, 0f)
                drawMesh(crystalMesh, ox, isl.topY + obH + 0.30f, oz, 0.46f * rev, 0.54f * rev, 0.46f * rev, time + side, 0f, 0f, 2.5f, 0.68f, 0.16f, solvedGlow * e)
            }
        }

        // 3. Outer Fold-Out Wing (+radial, away from Colossus!)
        val slideR = MathUtils.lerp(2.2f, 7.0f, e)
        val dropR = MathUtils.lerp(-2.2f, 0f, e)
        val foldTiltX = (1f - e) * 1.18f
        val outerScale = MathUtils.lerp(0.60f, 1.0f, e) * rev
        val owx = c.x + isl.radX * slideR
        val owy = c.y + dropR
        val owz = c.z + isl.radZ * slideR
        drawBox(owx, owy, owz, 8.0f * outerScale, t * 0.94f, 5.6f * outerScale, isl.yaw, foldTiltX, 0f, 0.22f, 0.205f, 0.195f, 0f)
        drawBox(owx, owy + t * 0.20f * e, owz, 8.15f * outerScale, 0.20f * rev, 5.75f * outerScale, isl.yaw, foldTiltX, 0f, 0.39f, 0.26f, 0.14f, 0f)
        if (e > 0.25f) {
            val hx = c.x + isl.radX * 4.5f
            val hz = c.z + isl.radZ * 4.5f
            drawBox(hx, c.y + t * 0.51f, hz, 7.2f * e, 0.08f, 0.24f, isl.yaw, 0f, 0f, 2.5f, 0.70f, 0.16f, e * (0.45f + 0.45f * (if (isl.solved) 1f else 0f)))
        }
    }

    private fun drawIsland0Mechanisms(arena: ColossusArena, sc: Float, time: Float) {
        val isl = arena.islands[0]
        val pl = arena.i0Plate
        val pp = arena.i0PlatePos
        val press = pl.pressAmount
        val glow = if (pl.pressed) 0.96f else (0.16f + 0.08f * sin(time * 2.5f))

        // Sculpted octagonal bronze Counterweight Pressure Plate on Right Wing
        val basinScale = ((pl.radius + 0.16f) / 1.16f) * sc
        drawMesh(plateMesh, pp.x, pp.y - 0.02f, pp.z, basinScale, 1.0f * sc, basinScale, isl.yaw, 0f, 0f, 0.68f, 0.50f, 0.24f, 0f)
        val padY = pp.y + 0.06f - press * 0.12f
        drawCyl(pp.x, padY, pp.z, pl.radius * 0.84f * sc, 0.18f * sc, isl.yaw, 0.70f, 0.60f, 0.46f, 0f)
        val cr = if (pl.pressed) 2.7f else 1.25f
        val cg = if (pl.pressed) 0.80f else 0.30f
        val cb = if (pl.pressed) 0.18f else 0.08f
        drawBox(pp.x, padY + 0.10f, pp.z, pl.radius * 1.18f * sc, 0.06f, 0.26f * sc, isl.yaw, 0f, 0f, cr, cg, cb, glow)
        drawBox(pp.x, padY + 0.10f, pp.z, 0.26f * sc, 0.06f, pl.radius * 1.18f * sc, isl.yaw, 0f, 0f, cr, cg, cb, glow)

        // Orthogonal 90-degree recessed bronze conduit + continuous light stream from Plate -> Seal Pillar
        if (shadowShader == null) {
            val sp = arena.i0SealPos
            // Corner at island center (local t=0, r=0) -> clean 90-deg turn across Core Deck!
            val cornerX = isl.center.x
            val cornerZ = isl.center.z
            val cy = isl.topY + 0.02f
            val pulse = if (pl.pressed) 0.90f + 0.10f * sin(time * 5.2f) else 1f
            fun drawLeg(x0: Float, z0: Float, x1: Float, z1: Float) {
                val dx = x1 - x0
                val dz = z1 - z0
                val len = hypot(dx.toDouble(), dz.toDouble()).toFloat() * sc
                if (len < 0.05f) return
                val yaw = atan2(dx, dz)
                val mx = (x0 + x1) * 0.5f
                val mz = (z0 + z1) * 0.5f
                drawRail(mx, cy + 0.02f, mz, 0.30f * sc, 0.05f, len + 0.30f * sc, yaw, 0.28f, 0.20f, 0.12f, 0f)
                drawRail(
                    mx, cy + 0.045f, mz, 0.12f * sc, 0.045f, len + 0.12f * sc, yaw,
                    if (pl.pressed) 2.7f * pulse else 0.52f,
                    if (pl.pressed) 0.76f * pulse else 0.28f,
                    if (pl.pressed) 0.16f * pulse else 0.12f,
                    if (pl.pressed) 0.96f else 0.26f,
                )
            }
            drawLeg(pp.x, pp.z, cornerX, cornerZ)
            drawLeg(cornerX, cornerZ, sp.x, sp.z)
        }
        val sp = arena.i0SealPos
        // Sculpted Seal Obelisk on Outer Wing edge
        drawMesh(obeliskMesh, sp.x, sp.y - 0.08f, sp.z, 1.25f * sc, 1.35f * sc, 1.25f * sc, isl.yaw, 0f, 0f, 0.64f, 0.48f, 0.26f, 0f)
        drawMesh(
            crystalMesh, sp.x, sp.y + 1.55f * sc, sp.z, 0.66f * sc, 0.88f * sc, 0.66f * sc, time * 1.4f, 0f, 0f,
            if (isl.solved) 2.8f else 0.75f, if (isl.solved) 0.84f else 0.22f, if (isl.solved) 0.20f else 0.10f,
            if (isl.solved) 0.98f else 0.24f,
        )

        // Outer Wing Sun-Source + Rotating Shutter Pylon
        val src0 = arena.i0SourcePos
        drawCyl(src0.x, src0.y - 0.65f * sc, src0.z, 0.78f * sc, 1.25f * sc, isl.yaw, 0.40f, 0.28f, 0.15f, 0f)
        drawMesh(crystalMesh, src0.x, src0.y + 0.04f * sc, src0.z, 0.72f * sc, 0.72f * sc, 0.72f * sc, isl.yaw + time * 0.9f, 0f, 0f, 2.8f, 0.86f, 0.22f, 0.98f)
        drawPylonTurret(arena.i0PylonPos, arena.i0PylonAngle, sc, lit = true)

        // Sliding Stone Shutter Gate across Right Wing throat + flanking gateposts + Lock Crystal
        val shPos = arena.i0ShutterPos
        for (side in -1..1 step 2) {
            isl.toWorld(2.9f, 1.6f * sc, side * 3.35f, tmpP)
            drawBox(tmpP.x, tmpP.y, tmpP.z, 0.72f * sc, 3.2f * sc, 0.72f * sc, isl.yaw, 0f, 0f, 0.25f, 0.22f, 0.19f, 0f)
        }
        val gateDrop = arena.i0ShutterOpen * 3.25f * sc
        if (arena.i0ShutterOpen < 0.96f) {
            drawMesh(
                shutterMesh,
                shPos.x, shPos.y + 1.55f * sc - gateDrop, shPos.z,
                3.05f * sc, 1.55f * sc, 0.45f * sc,
                isl.yaw + MathUtils.HALF_PI, 0f, 0f,
                0.56f, 0.46f, 0.34f, 0f,
            )
            // Crimson seal stripe across closed shutter
            val pulse = 0.75f + 0.25f * sin(time * 4.8f)
            drawBox(
                shPos.x, shPos.y + 1.65f * sc - gateDrop, shPos.z,
                0.56f * sc, 0.22f * sc, 5.4f * sc,
                isl.yaw, 0f, 0f,
                if (arena.i0ShutterUnlocked) 2.8f else 2.4f,
                if (arena.i0ShutterUnlocked) 0.82f else 0.22f,
                if (arena.i0ShutterUnlocked) 0.20f else 0.10f,
                (1f - arena.i0ShutterOpen) * 0.92f * pulse,
            )
        }
        // Shutter Lock Crystal mounted on outer gatepost
        val lc0 = arena.i0LockCrystalPos
        val lc0Open = arena.i0ShutterUnlocked
        drawMesh(
            crystalMesh, lc0.x, lc0.y + 0.12f * sc, lc0.z,
            0.66f * sc, 0.82f * sc, 0.66f * sc,
            time * 1.4f, 0f, 0f,
            if (lc0Open) 2.8f else 2.5f,
            if (lc0Open) 0.84f else 0.22f,
            if (lc0Open) 0.22f else 0.10f,
            if (lc0Open) 0.98f else (0.72f + 0.22f * sin(time * 4.5f)),
        )

        // Heavy Draggable Rune Cube
        val b = arena.i0Cube
        val grabbed = b === arena.grabbedBlock
        val lit = grabbed || b.onPlate
        val s = b.halfSize * 2f * sc
        val cubeGlow = when {
            grabbed -> 0.96f
            b.onPlate -> 0.90f
            else -> 0.34f + 0.14f * sin(time * 2.8f)
        }
        model.idt().translate(b.pos.x, b.pos.y, b.pos.z).rotateRad(Vector3.Y, isl.yaw).scale(s * 1.04f, s * 1.04f, s * 1.04f)
        val sh = shadowShader
        if (sh != null) {
            sh.setUniformMatrix("u_model", model)
            runeCubeMesh.render(sh, GL20.GL_TRIANGLES)
        } else {
            solidShader.setUniformMatrix("u_model", model)
            solidShader.setUniformf("u_color", 0.68f, 0.50f, 0.24f)
            solidShader.setUniformf("u_emissive", 0f)
            runeCubeMesh.render(solidShader, GL20.GL_TRIANGLES)
        }
        val br = if (lit) 2.7f else 1.55f
        val bg = if (lit) 0.80f else 0.40f
        val bb = if (lit) 0.18f else 0.10f
        drawBox(b.pos.x, b.pos.y, b.pos.z, s * 0.96f, 0.16f * sc, 0.30f * sc, isl.yaw, 0f, 0f, br, bg, bb, cubeGlow)
        drawBox(b.pos.x, b.pos.y, b.pos.z, 0.30f * sc, 0.15f * sc, s * 0.96f, isl.yaw, 0f, 0f, br, bg, bb, cubeGlow)
        drawBox(b.pos.x, b.pos.y + b.halfSize * sc + 0.04f, b.pos.z, 0.56f * sc, 0.08f, 0.56f * sc, time * 0.7f, 0f, 0f, br, bg, bb, cubeGlow)
    }

    private fun drawIsland1Mechanisms(arena: ColossusArena, sc: Float, time: Float) {
        val isl = arena.islands[1]
        // Sun-Source Crystal (Left Wing inner)
        val sp = arena.i1SourcePos
        drawCyl(sp.x, sp.y - 0.65f * sc, sp.z, 0.85f * sc, 1.3f * sc, isl.yaw, 0.40f, 0.28f, 0.15f, 0f)
        drawBox(sp.x, sp.y, sp.z, 0.92f * sc, 0.92f * sc, 0.92f * sc, isl.yaw + time * 0.9f, 0.45f, 0.45f, 2.8f, 0.86f, 0.22f, 0.98f)

        // Rotating Mirror Pylons A, B & C (C starts chained until Outer Wing Lock Crystal is hit!)
        drawPylonTurret(arena.i1PylonAPos, arena.i1PylonAAngle, sc, lit = true)
        drawPylonTurret(arena.i1PylonBPos, arena.i1PylonBAngle, sc, lit = arena.i1PylonBLit)
        drawPylonTurret(arena.i1PylonCPos, arena.i1PylonCAngle, sc, lit = arena.i1PylonCLit)
        if (!arena.i1PylonCUnlocked) {
            drawCrimsonLockChains(arena.i1PylonCPos, sc, time)
        }

        // Outer Wing Crimson Chain-Lock Crystal (hit by Pylon B step 0 to unchain Pylon C!)
        val lp = arena.i1LockCrystalPos
        val unlocked = arena.i1PylonCUnlocked
        drawCyl(lp.x, lp.y - 0.65f * sc, lp.z, 0.80f * sc, 1.25f * sc, isl.yaw, 0.36f, 0.24f, 0.14f, 0f)
        drawMesh(
            crystalMesh, lp.x, lp.y + 0.08f * sc, lp.z,
            0.78f * sc, 0.96f * sc, 0.78f * sc,
            time * 1.5f, 0f, 0f,
            if (unlocked) 2.6f else 2.7f,
            if (unlocked) 0.80f else 0.20f,
            if (unlocked) 0.20f else 0.08f,
            if (unlocked) 0.55f else (0.82f + 0.18f * sin(time * 5.2f)),
        )

        // Seal Receiver Crystal (Right Wing inner)
        val rp = arena.i1ReceiverPos
        val rLit = isl.solved
        drawCyl(rp.x, rp.y - 0.65f * sc, rp.z, 0.88f * sc, 1.3f * sc, isl.yaw, 0.38f, 0.26f, 0.14f, 0f)
        drawBox(
            rp.x, rp.y + 0.10f * sc, rp.z, 0.78f * sc, 1.15f * sc, 0.78f * sc, time * 1.2f, 0.35f, 0.35f,
            if (rLit) 2.8f else 0.65f, if (rLit) 0.84f else 0.24f, if (rLit) 0.20f else 0.14f,
            if (rLit) 0.98f else 0.20f,
        )
    }

    private fun drawPylonTurret(pos: Vector3, yaw: Float, sc: Float, lit: Boolean) {
        // Sculpted octagonal temple turret matching the Sanctuary's optical relays!
        drawMesh(turretMesh, pos.x, pos.y - 0.08f * sc, pos.z, sc, sc, sc, yaw, 0f, 0f, 0.68f, 0.50f, 0.24f, 0f)
        val dx = sin(yaw); val dz = cos(yaw)
        drawBox(
            pos.x + dx * 0.76f * sc, pos.y + 0.04f * sc, pos.z + dz * 0.76f * sc,
            0.34f * sc, 0.34f * sc, 1.12f * sc, yaw, 0f, 0f,
            if (lit) 2.6f else 0.48f, if (lit) 0.76f else 0.30f, if (lit) 0.18f else 0.16f,
            if (lit) 0.94f else 0.14f,
        )
        drawMesh(
            crystalMesh, pos.x, pos.y + 0.24f * sc, pos.z, 0.48f * sc, 0.54f * sc, 0.48f * sc, yaw, 0f, 0f,
            if (lit) 2.9f else 0.6f, if (lit) 0.84f else 0.24f, if (lit) 0.22f else 0.14f,
            if (lit) 0.98f else 0.18f,
        )
    }

    private fun drawIsland2Mechanisms(arena: ColossusArena, colossus: Colossus, sc: Float, time: Float) {
        val isl = arena.islands[2]
        val gc = arena.i2GearCenter
        val aligned = arena.i2GearsAligned

        // Twin support columns anchoring the giant 3-Ring Coupled Astrolabe cleanly at the back of the Outer Wing
        for (side in -1..1 step 2) {
            isl.toWorld(side * 4.35f, 2.45f * sc, 8.8f, tmpP)
            drawCyl(tmpP.x, tmpP.y, tmpP.z, 0.58f * sc, 4.9f * sc, isl.yaw, 0.26f, 0.23f, 0.20f, 0f)
        }
        // Fixed 12-o'clock Target Sight directly above the top aperture so the alignment goal is unmistakable!
        val topSightY = gc.y + 5.25f * sc
        val sightGlow = if (aligned) 1.0f else (0.78f + 0.20f * sin(time * 4.4f))
        drawBox(gc.x, topSightY + 0.26f * sc, gc.z, 1.15f * sc, 0.38f * sc, 1.25f * sc, isl.yaw, 0f, 0f, 0.42f, 0.28f, 0.12f, 0f)
        drawBox(gc.x, topSightY - 0.22f * sc, gc.z, 0.38f * sc, 0.96f * sc, 1.38f * sc, isl.yaw, 0f, 0f, 2.75f, 1.42f, 0.12f, sightGlow)

        drawRingGear(gc, ringIndex = 0, radius = 4.25f * sc, thickness = 0.64f * sc, yaw = isl.yaw, spin = arena.i2OuterAngle, ringAligned = arena.i2OuterStep == 0, time = time)
        drawRingGear(gc, ringIndex = 1, radius = 3.05f * sc, thickness = 0.78f * sc, yaw = isl.yaw, spin = arena.i2MidAngle, ringAligned = arena.i2MidStep == 0, time = time)
        drawRingGear(gc, ringIndex = 2, radius = 1.90f * sc, thickness = 0.92f * sc, yaw = isl.yaw, spin = arena.i2InnerAngle, ringAligned = arena.i2InnerStep == 0, time = time)
        drawBox(
            gc.x, gc.y, gc.z, 0.92f * sc, 0.92f * sc, 0.92f * sc, isl.yaw + time, 0.45f, 0.45f,
            if (aligned) 3.0f else 1.2f, if (aligned) 2.4f else 0.30f, if (aligned) 1.1f else 0.14f,
            if (aligned) 1.0f else 0.32f,
        )

        // West (Outer+Mid), East (Mid+Inner) & Outer (Outer+Inner) Coupled Axle Cranks with matching color-coded pips!
        drawCrank(arena.i2WestCrankPos, arena.i2OuterAngle, pipRings = intArrayOf(0, 1), aligned = aligned, sc = sc, time = time)
        drawCrank(arena.i2EastCrankPos, arena.i2InnerAngle, pipRings = intArrayOf(1, 2), aligned = aligned, sc = sc, time = time)
        drawCrank(arena.i2OuterCrankPos, arena.i2MidAngle, pipRings = intArrayOf(0, 2), aligned = aligned, sc = sc, time = time)
        if (!arena.i2OuterCrankUnlocked) {
            drawCrimsonLockChains(arena.i2OuterCrankPos, sc, time)
            // Slashable Crimson Seal Crystal right beside the locked Outer Crank!
            val cp = arena.i2LockCrystalPos
            val pulse = 0.80f + 0.20f * sin(time * 6.0f)
            drawCyl(cp.x, cp.y - 0.78f * sc, cp.z, 0.72f * sc, 1.05f * sc, isl.yaw, 0.36f, 0.22f, 0.14f, 0f)
            drawMesh(
                crystalMesh, cp.x, cp.y + 0.12f * sc + sin(time * 3.2f) * 0.10f, cp.z,
                0.86f * sc, 1.15f * sc, 0.86f * sc,
                time * 1.8f, 0.18f, 0f,
                3.0f, 0.18f, 0.08f,
                0.98f * pulse,
            )
        }

        // Sculpted Summit Solar Anchor Harpoon at Inner Edge facing straight into the Colossus!
        val hp = arena.i2HarpoonPos
        val ready = isl.solved
        val firing = colossus.isTethered
        val aimYaw = isl.yaw + MathUtils.PI // points inward (-radial) straight toward the Colossus!
        drawMesh(harpoonMesh, hp.x, hp.y - 0.14f * sc, hp.z, sc, sc, sc, aimYaw, 0f, 0f, 0.66f, 0.48f, 0.22f, 0f)
        val pulse = 0.82f + 0.18f * sin(time * (if (firing) 12f else 4.5f))
        val cSize = (if (firing) 0.88f else if (ready) 0.74f else 0.56f) * sc
        drawMesh(
            crystalMesh, hp.x, hp.y + 0.56f * sc, hp.z, cSize, cSize * 1.25f, cSize, time * (if (ready) 1.8f else 0.4f), 0f, 0f,
            if (firing) 3.4f else if (ready) 2.8f else 0.95f,
            if (firing) 0.92f else if (ready) 0.74f else 0.18f,
            if (firing) 0.26f else if (ready) 0.16f else 0.10f,
            if (firing) 1.0f else if (ready) 0.96f * pulse else 0.24f,
        )
    }

    private fun drawRingGear(
        center: Vector3,
        ringIndex: Int,
        radius: Float,
        thickness: Float,
        yaw: Float,
        spin: Float,
        ringAligned: Boolean,
        time: Float,
    ) {
        val segs = 12
        val rx = cos(yaw); val rz = -sin(yaw)
        // High-contrast material per ring:
        // 0 (Outer): Dark Obsidian Slate + Cyan-Teal notch
        // 1 (Mid):   Burnished Bronze-Gold + Solar Amber notch
        // 2 (Inner): Pale Ivory Stone + Vivid Crimson-Ruby notch
        val bodyR = when (ringIndex) { 0 -> 0.11f; 1 -> 0.56f; else -> 0.82f }
        val bodyG = when (ringIndex) { 0 -> 0.12f; 1 -> 0.39f; else -> 0.76f }
        val bodyB = when (ringIndex) { 0 -> 0.16f; 1 -> 0.17f; else -> 0.64f }
        val toothR = when (ringIndex) { 0 -> 0.13f; 1 -> 0.68f; else -> 0.90f }
        val toothG = when (ringIndex) { 0 -> 0.14f; 1 -> 0.48f; else -> 0.84f }
        val toothB = when (ringIndex) { 0 -> 0.19f; 1 -> 0.22f; else -> 0.72f }

        val notchR = if (ringAligned) 2.85f else when (ringIndex) { 0 -> 0.22f; 1 -> 2.85f; else -> 2.95f }
        val notchG = if (ringAligned) 1.52f else when (ringIndex) { 0 -> 2.35f; 1 -> 1.80f; else -> 0.24f }
        val notchB = if (ringAligned) 0.14f else when (ringIndex) { 0 -> 2.60f; 1 -> 0.18f; else -> 0.28f }

        for (i in 0 until segs) {
            if (i == 0) continue // 12-o'clock alignment aperture!
            val ang = spin + i * (MathUtils.PI2 / segs)
            val lx = sin(ang) * radius
            val ly = cos(ang) * radius
            val wx = center.x + rx * lx; val wy = center.y + ly; val wz = center.z + rz * lx
            val arcW = (MathUtils.PI2 * radius / segs) * 0.86f
            drawBox(wx, wy, wz, arcW, 0.54f, thickness, yaw, 0f, -ang, bodyR, bodyG, bodyB, 0f)
            if (i % 2 == 1) {
                val tx = center.x + rx * (sin(ang) * (radius + 0.44f))
                val ty = center.y + cos(ang) * (radius + 0.44f)
                val tz = center.z + rz * (sin(ang) * (radius + 0.44f))
                drawBox(tx, ty, tz, 0.42f, 0.48f, thickness * 0.86f, yaw, 0f, -ang, toothR, toothG, toothB, 0f)
            }
        }
        // High-contrast glowing twin aperture brackets + center keystone so the ring's slot pops at any distance!
        val pulse = 0.82f + 0.18f * sin(time * 4.5f + ringIndex)
        val glow = if (ringAligned) 1.0f else 0.92f * pulse
        val spread = 0.16f + ringIndex * 0.04f
        for (side in -1..1 step 2) {
            val a = spin + side * spread
            val bx = center.x + rx * (sin(a) * radius)
            val by = center.y + cos(a) * radius
            val bz = center.z + rz * (sin(a) * radius)
            drawBox(bx, by, bz, 0.28f, 0.84f, thickness * 1.28f, yaw, 0f, -a, notchR, notchG, notchB, glow)
        }
        val gx = center.x + rx * (sin(spin) * radius)
        val gy = center.y + cos(spin) * radius
        val gz = center.z + rz * (sin(spin) * radius)
        drawBox(gx, gy, gz, 0.48f, 0.56f, thickness * 1.38f, yaw, 0f, -spin, notchR, notchG, notchB, glow)
    }

    private fun drawCrank(pos: Vector3, spin: Float, pipRings: IntArray, aligned: Boolean, sc: Float, time: Float) {
        drawMesh(crankMesh, pos.x, pos.y - 0.18f * sc, pos.z, 1.0f * sc, 1.0f * sc, 1.0f * sc, spin, 0f, 0f, 0.68f, 0.50f, 0.24f, 0f)
        val glow = if (aligned) 1.0f else (0.78f + 0.20f * sin(time * 4.0f))
        var pipY = pos.y + 0.52f * sc
        for (ringIdx in pipRings) {
            val cr = when (ringIdx) { 0 -> 0.22f; 1 -> 2.85f; else -> 2.95f }
            val cg = when (ringIdx) { 0 -> 2.35f; 1 -> 1.80f; else -> 0.24f }
            val cb = when (ringIdx) { 0 -> 2.60f; 1 -> 0.18f; else -> 0.28f }
            drawMesh(crystalMesh, pos.x, pipY, pos.z, 0.42f * sc, 0.42f * sc, 0.42f * sc, time * 1.5f + ringIdx, 0f, 0f, cr, cg, cb, glow)
            pipY += 0.40f * sc
        }
    }

    private fun drawCrimsonLockChains(pos: Vector3, sc: Float, time: Float) {
        val pulse = 0.78f + 0.22f * sin(time * 5.6f)
        for (k in 0 until 2) {
            val yaw = k * MathUtils.HALF_PI + 0.35f
            drawBox(pos.x, pos.y + 0.12f * sc, pos.z, 1.95f * sc, 0.18f * sc, 0.18f * sc, yaw, 0f, 0.58f, 2.8f, 0.18f, 0.08f, 0.95f * pulse)
            drawBox(pos.x, pos.y + 0.12f * sc, pos.z, 1.95f * sc, 0.18f * sc, 0.18f * sc, yaw, 0f, -0.58f, 2.8f, 0.18f, 0.08f, 0.95f * pulse)
        }
    }

    private fun renderBeamsAndBeacons(camera: Camera, arena: ColossusArena, colossus: Colossus, time: Float, rev: Float) {
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE)

        beamShader.bind()
        beamShader.setUniformMatrix("u_projView", camera.combined)
        beamShader.setUniformf("u_time", time)

        // 0. Island 0 Shutter Pylon Solar Beams
        for (bm in arena.i0Beams) {
            if (!bm.active) continue
            drawBeamCylinder(bm.start, bm.end, 0.15f, 0.50f, 2.7f, 0.84f, 0.22f, 0.90f * rev, if (bm.fadesOut) 1f else 0f)
        }

        // 1. Island 1 Solar Mirror Beams + Crimson Chain-Lock Tether
        for (bm in arena.i1Beams) {
            if (!bm.active) continue
            drawBeamCylinder(bm.start, bm.end, 0.16f, 0.54f, 2.7f, 0.84f, 0.22f, 0.90f * rev, if (bm.fadesOut) 1f else 0f)
        }
        if (!arena.i1PylonCUnlocked && arena.islands[1].expand > 0.65f) {
            val pulse = 0.65f + 0.35f * sin(time * 6.2f)
            drawBeamCylinder(arena.i1LockCrystalPos, arena.i1PylonCPos, 0.08f, 0.28f, 2.8f, 0.16f, 0.08f, 0.72f * pulse * rev, 0f)
        }

        // 2. Island 2 Crimson Seal Tether + Aligned 3-Ring Ignition Beam -> Solar Anchor Harpoon
        if (!arena.i2OuterCrankUnlocked && arena.islands[2].expand > 0.65f) {
            val pulse = 0.65f + 0.35f * sin(time * 6.8f)
            drawBeamCylinder(arena.i2LockCrystalPos, arena.i2OuterCrankPos, 0.09f, 0.32f, 2.9f, 0.16f, 0.08f, 0.78f * pulse * rev, 0f)
        }
        if (arena.i2Beam.active) {
            drawBeamCylinder(arena.i2Beam.start, arena.i2Beam.end, 0.22f, 0.72f, 2.8f, 0.82f, 0.20f, 0.92f * rev, 0f)
        }

        // 3. Subtle Guiding Spire Beacon above the NEXT unsolved unlocked Fold-Out Island!
        for (isl in arena.islands) {
            if (!isl.unlocked || isl.solved || isl.playerInside) continue
            tmpStart.set(isl.center.x, isl.topY + 0.6f, isl.center.z)
            tmpEnd.set(isl.center.x, isl.topY + 14.5f, isl.center.z)
            drawBeamCylinder(tmpStart, tmpEnd, 0.14f, 0.62f, 2.3f, 0.64f, 0.16f, 0.52f * rev, 1f)
        }

        // 4. ACTIVE FINAL SOLAR ANCHOR TETHER BEAM + EXPOSED CROWN BEACON!
        if (arena.activeTetherBeam.active) {
            val warn = if (colossus.isKneeling && colossus.kneelTimeLeft < 5.0f) {
                0.45f + 0.55f * abs(sin(time * 16f))
            } else 1.0f
            drawBeamCylinder(
                arena.activeTetherBeam.start,
                arena.activeTetherBeam.end,
                0.38f * warn,
                1.45f * warn,
                3.2f, 0.78f, 0.18f, 0.96f * warn,
                0f,
            )
            if (colossus.isCrownVulnerable) {
                colossus.weakPointWorldPos(tmpCrown)
                drawBeamCylinder(tmpCrown, arena.crownBeaconEnd, 0.34f, 1.65f, 3.2f, 0.48f, 0.12f, 0.88f, 1f)
            }
        }

        // 5. Additive Radial Flares on active Tether chest impact & exposed Crown!
        camRight.set(camera.direction).crs(camera.up).nor()
        camUp.set(camRight).crs(camera.direction).nor()
        flareShader.bind()
        flareShader.setUniformMatrix("u_projView", camera.combined)
        flareShader.setUniformf("u_camRight", camRight)
        flareShader.setUniformf("u_camUp", camUp)
        flareShader.setUniformf("u_time", time)

        if (arena.activeTetherBeam.active) {
            flareShader.setUniformf("u_center", arena.activeTetherBeam.end)
            flareShader.setUniformf("u_size", 5.8f + sin(time * 9f) * 0.7f)
            flareShader.setUniformf("u_intensity", 1.15f)
            flareQuad.render(flareShader, GL20.GL_TRIANGLES)

            if (colossus.isCrownVulnerable) {
                colossus.weakPointWorldPos(tmpCrown)
                flareShader.setUniformf("u_center", tmpCrown.x, tmpCrown.y + 0.9f, tmpCrown.z)
                flareShader.setUniformf("u_size", 5.2f + sin(time * 7f) * 0.65f)
                flareShader.setUniformf("u_intensity", 1.18f)
                flareQuad.render(flareShader, GL20.GL_TRIANGLES)
            }
        }

        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    private fun drawBeamCylinder(
        start: Vector3, end: Vector3,
        coreR: Float, auraR: Float,
        r: Float, g: Float, b: Float, alpha: Float,
        fadeTail: Float,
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

        beamShader.setUniformf("u_fadeTail", fadeTail)
        model.scale(coreR, len, coreR)
        beamShader.setUniformMatrix("u_model", model)
        beamShader.setUniformf("u_color", r, g, b, alpha)
        cylMesh.render(beamShader, GL20.GL_TRIANGLES)

        val ratio = auraR / coreR.coerceAtLeast(0.01f)
        model.scale(ratio, 1.0f, ratio)
        beamShader.setUniformMatrix("u_model", model)
        beamShader.setUniformf("u_color", r * 0.68f, g * 0.34f, b * 0.24f, alpha * 0.36f)
        cylMesh.render(beamShader, GL20.GL_TRIANGLES)
    }

    private fun drawMesh(
        mesh: com.badlogic.gdx.graphics.Mesh,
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
        val sh = shadowShader
        if (sh != null) {
            sh.setUniformMatrix("u_model", model)
            mesh.render(sh, GL20.GL_TRIANGLES)
            return
        }
        solidShader.setUniformMatrix("u_model", model)
        solidShader.setUniformf("u_color", r, g, b)
        solidShader.setUniformf("u_emissive", emissive)
        mesh.render(solidShader, GL20.GL_TRIANGLES)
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
        val sh = shadowShader
        if (sh != null) {
            sh.setUniformMatrix("u_model", model)
            boxMesh.render(sh, GL20.GL_TRIANGLES)
            return
        }
        solidShader.setUniformMatrix("u_model", model)
        solidShader.setUniformf("u_color", r, g, b)
        solidShader.setUniformf("u_emissive", emissive)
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
        val sh = shadowShader
        if (sh != null) {
            sh.setUniformMatrix("u_model", model)
            cylMesh.render(sh, GL20.GL_TRIANGLES)
            return
        }
        solidShader.setUniformMatrix("u_model", model)
        solidShader.setUniformf("u_color", r, g, b)
        solidShader.setUniformf("u_emissive", emissive)
        cylMesh.render(solidShader, GL20.GL_TRIANGLES)
    }

    private fun drawGear(
        x: Float, y: Float, z: Float,
        radius: Float, spin: Float, horizontal: Boolean, yaw: Float,
        r: Float, g: Float, b: Float, emissive: Float,
    ) {
        model.idt().translate(x, y, z)
        if (horizontal) {
            model.rotateRad(Vector3.Y, spin)
            model.rotateRad(Vector3.X, MathUtils.HALF_PI)
        } else {
            model.rotateRad(Vector3.Y, yaw)
            model.rotateRad(Vector3.Z, spin)
        }
        model.scale(radius, radius, 0.85f)
        val sh = shadowShader
        if (sh != null) {
            sh.setUniformMatrix("u_model", model)
            gearMesh.render(sh, GL20.GL_TRIANGLES)
            return
        }
        solidShader.setUniformMatrix("u_model", model)
        solidShader.setUniformf("u_color", r, g, b)
        solidShader.setUniformf("u_emissive", emissive)
        gearMesh.render(solidShader, GL20.GL_TRIANGLES)
    }

    private fun drawRail(
        x: Float, y: Float, z: Float,
        sx: Float, sy: Float, sz: Float,
        yaw: Float,
        r: Float, g: Float, b: Float, emissive: Float,
    ) {
        model.idt().translate(x, y, z)
        if (yaw != 0f) model.rotateRad(Vector3.Y, yaw)
        model.scale(sx, sy, sz)
        solidShader.setUniformMatrix("u_model", model)
        solidShader.setUniformf("u_color", r, g, b)
        solidShader.setUniformf("u_emissive", emissive)
        railMesh.render(solidShader, GL20.GL_TRIANGLES)
    }

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    override fun dispose() {
        boxMesh.dispose()
        railMesh.dispose()
        cylMesh.dispose()
        gearMesh.dispose()
        runeCubeMesh.dispose()
        crankMesh.dispose()
        plateMesh.dispose()
        crystalMesh.dispose()
        slabMesh.dispose()
        shutterMesh.dispose()
        turretMesh.dispose()
        harpoonMesh.dispose()
        launchPadMesh.dispose()
        obeliskMesh.dispose()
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
out vec3 v_normal;
out vec3 v_world;
out vec3 v_local;
out vec3 v_localN;

void main() {
    vec4 world = u_model * vec4(a_position, 1.0);
    v_world = world.xyz;
    vec3 modelScale = max(vec3(length(u_model[0].xyz), length(u_model[1].xyz), length(u_model[2].xyz)), vec3(0.0001));
    mat3 rotOnly = mat3(u_model[0].xyz / modelScale.x, u_model[1].xyz / modelScale.y, u_model[2].xyz / modelScale.z);
    vec3 localN = normalize(a_normal / modelScale);
    v_local = a_position * modelScale;
    v_localN = localN;
    v_normal = normalize(rotOnly * localN);
    gl_Position = u_projView * world;
}
"""

        val SOLID_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in vec3 v_local;
in vec3 v_localN;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
uniform vec3 u_color;
uniform float u_emissive;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}
${Atmosphere.GLSL_PBR}
${ShadowMapper.GLSL_SHADOW_SAMPLE}

float aHash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

vec2 aHash2(vec2 p) {
    return fract(sin(vec2(dot(p, vec2(127.1, 311.7)), dot(p, vec2(269.5, 183.3)))) * 43758.5453);
}

float aNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(aHash(i), aHash(i + vec2(1.0, 0.0)), f.x),
        mix(aHash(i + vec2(0.0, 1.0)), aHash(i + vec2(1.0, 1.0)), f.x),
        f.y
    );
}

vec2 aVoronoi(vec2 p) {
    vec2 n = floor(p);
    vec2 f = fract(p);
    float d1 = 8.0, d2 = 8.0, id = 0.0;
    for (int j = -1; j <= 1; j++) {
        for (int i = -1; i <= 1; i++) {
            vec2 g = vec2(float(i), float(j));
            vec2 o = aHash2(n + g) * 0.78 + 0.11;
            vec2 r = g + o - f;
            float d = dot(r, r);
            if (d < d1) { d2 = d1; d1 = d; id = aHash(n + g); }
            else if (d < d2) { d2 = d; }
        }
    }
    return vec2(sqrt(d2) - sqrt(d1), id);
}

void main() {
    vec3 geomN = normalize(v_normal);
    vec3 toCam = u_camPos - v_world;
    float camDist = length(toCam);
    vec3 viewDir = toCam / max(camDist, 0.0001);
    float detailFade = 1.0 - smoothstep(18.0, 82.0, camDist);

    float bronzeMask = smoothstep(0.30, 0.40, u_color.r - u_color.b);
    bool isFloor = abs(normalize(v_localN).y) > 0.6;
    // Sample procedural stone & Voronoi in object-local meter space so moving/orbiting platforms never swim!
    vec2 uv = isFloor ? v_local.xz * 0.36 : vec2((v_local.x + v_local.z) * 0.34, v_local.y * 0.52);
    float broad = aNoise(uv * 1.4);
    float softGrain = aNoise(uv * 3.8 + vec2(3.7, -2.1));

    float mortar = 1.0;
    float tone = 1.0;
    if (isFloor && bronzeMask < 0.5) {
        vec2 vor = aVoronoi(v_local.xz * 0.38 + vec2(broad - 0.5) * 0.10);
        mortar = smoothstep(0.018, 0.068, vor.x);
        tone = 0.92 + 0.14 * vor.y;
    }

    float bumpH = mix(mortar * 0.65 + softGrain * 0.35, softGrain, bronzeMask);
    vec3 n = perturbNormal(v_world, geomN, bumpH, mix(0.16, 0.08, bronzeMask) * detailFade);
    float shadow = sampleShadow(v_world, geomN, u_lightDir);

    float liftMask = smoothstep(0.14, 0.18, u_color.r) * (1.0 - smoothstep(0.22, 0.45, u_color.r)) * (1.0 - clamp(u_emissive, 0.0, 1.0));
    vec3 stoneCol = mix(u_color, vec3(0.72, 0.62, 0.48), liftMask);
    float patina = smoothstep(0.58, 0.86, broad * 0.65 + softGrain * 0.35) * 0.42;
    vec3 bronzeCol = mix(vec3(0.68, 0.50, 0.24), vec3(0.24, 0.56, 0.52), patina);

    float stoneMod = mix(1.0, tone * (0.93 + 0.12 * broad) * (0.88 + 0.12 * mortar), detailFade);
    vec3 albedo = mix(stoneCol * stoneMod, bronzeCol * (0.94 + 0.12 * softGrain), bronzeMask);
    float ao = mix(mix(0.84, 1.0, mortar), 1.0, bronzeMask);
    float roughness = mix(mix(0.86, 0.70, softGrain), mix(0.24, 0.58, patina), bronzeMask);
    float metallic = bronzeMask * (0.84 * (1.0 - patina * 0.65));

    vec3 lit = evalPBR(albedo, n, viewDir, u_lightDir, roughness, metallic, ao, shadow);
    float em = clamp(u_emissive, 0.0, 1.0);
    // Preserve 3D faceted lighting, specular glints & grain while keeping HDR emissive bloom glow!
    float emDiff = 0.56 + 0.44 * max(dot(n, u_lightDir), 0.0);
    float emSky = 0.84 + 0.16 * (0.5 + 0.5 * n.y);
    float emRim = pow(1.0 - max(dot(n, viewDir), 0.0), 2.1);
    float emSpec = pow(max(dot(n, normalize(u_lightDir + viewDir)), 0.0), 26.0);
    float emGrain = 0.88 + 0.24 * softGrain;
    vec3 crystalShaded = u_color * (emDiff * emSky * emGrain * 1.12 + emRim * 0.62) + (u_color * 0.40 + vec3(0.55)) * emSpec * 0.55;
    vec3 color = mix(lit, crystalShaded, em);
    float fogScale = mix(1.0, 0.08, em);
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
        float taper = mix(1.0, 0.22, smoothstep(0.18, 1.0, tAlong));
        p.x *= taper;
        p.z *= taper;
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
    float wave = 0.82 + 0.18 * sin(tAlong * 24.0 - u_time * 14.0);
    float energy = 1.0;
    if (u_fadeTail > 0.5) {
        energy = 1.0 - smoothstep(0.12, 1.0, tAlong);
        energy *= energy;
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
    vec3 col = mix(vec3(1.15, 0.14, 0.03), vec3(1.6, 0.82, 0.28), clamp(core * 1.15, 0.0, 1.0));
    fragColor = vec4(col, a);
}
"""
    }
}
