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
    private val cylMesh = cylinderMesh(12)
    private val gearMesh = gearMesh(12)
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

        // 5. Additive Solar Beams, Active Tether Beam, Island Guiding Beacons & Exposed Crown Beacon!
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
            drawCyl(p.x, p.y, p.z, p.radius * sc, p.thickness * sc, time * 0.22f + p.phase, slabR, slabG, slabB, 0f)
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
            drawCyl(pad.pos.x, pad.pos.y - 0.10f, pad.pos.z, r + 0.22f, 0.26f, 0f, 0.42f, 0.28f, 0.14f, 0f)
            drawCyl(pad.pos.x, pad.pos.y + 0.04f, pad.pos.z, r * 0.82f, 0.14f, 0f, 0.18f, 0.17f, 0.18f, 0f)
            val cr = if (pad.isCrownPad) 3.0f else 2.5f
            val cg = if (pad.isCrownPad) 0.86f else 0.68f
            val cb = 0.18f
            drawBox(pad.pos.x, pad.pos.y + 0.12f, pad.pos.z, r * 1.25f, 0.07f, 0.24f, time * 1.5f, 0f, 0f, cr, cg, cb, glow)
            drawBox(pad.pos.x, pad.pos.y + 0.12f, pad.pos.z, 0.24f, 0.07f, r * 1.25f, time * 1.5f, 0f, 0f, cr, cg, cb, glow)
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
            // Decorative sculpted bronze corner obelisks rising at the outer wing tips when unfolded
            if (e > 0.40f) {
                val obH = 3.2f * ((e - 0.40f) / 0.60f) * rev
                val ox = c.x + isl.tangX * (9.7f * side) + isl.radX * 2.9f
                val oz = c.z + isl.tangZ * (9.7f * side) + isl.radZ * 2.9f
                drawBox(ox, isl.topY + obH * 0.5f, oz, 0.72f, obH, 0.72f, isl.yaw, 0f, 0f, 0.26f, 0.23f, 0.21f, 0f)
                drawBox(ox, isl.topY + obH + 0.22f, oz, 0.50f, 0.44f, 0.50f, time + side, 0.4f, 0.4f, 2.5f, 0.68f, 0.16f, solvedGlow * e)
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

        // Bronze Counterweight Pressure Plate on Right Wing
        drawCyl(pp.x, pp.y - 0.06f, pp.z, (pl.radius + 0.22f) * sc, 0.22f * sc, isl.yaw, 0.40f, 0.27f, 0.14f, 0f)
        val padY = pp.y + 0.06f - press * 0.12f
        drawCyl(pp.x, padY, pp.z, pl.radius * 0.88f * sc, 0.18f * sc, isl.yaw, 0.22f, 0.21f, 0.20f, 0f)
        val cr = if (pl.pressed) 2.7f else 1.25f
        val cg = if (pl.pressed) 0.80f else 0.30f
        val cb = if (pl.pressed) 0.18f else 0.08f
        drawBox(pp.x, padY + 0.10f, pp.z, pl.radius * 1.18f * sc, 0.06f, 0.26f * sc, isl.yaw, 0f, 0f, cr, cg, cb, glow)
        drawBox(pp.x, padY + 0.10f, pp.z, 0.26f * sc, 0.06f, pl.radius * 1.18f * sc, isl.yaw, 0f, 0f, cr, cg, cb, glow)

        // Glowing Floor Conduit across the deck from Right Wing Pressure Plate -> Outer Wing Seal Pillar
        val sp = arena.i0SealPos
        val segs = 6
        val cYaw = atan2(sp.x - pp.x, sp.z - pp.z)
        val segLen = hypot((sp.x - pp.x).toDouble(), (sp.z - pp.z).toDouble()).toFloat() / segs
        for (k in 0 until segs) {
            val f = (k + 0.5f) / segs
            val cx = MathUtils.lerp(pp.x, sp.x, f)
            val cz = MathUtils.lerp(pp.z, sp.z, f)
            drawBox(
                cx, isl.topY + 0.04f, cz, 0.24f * sc, 0.08f, segLen * 0.86f * sc, cYaw, 0f, 0f,
                if (pl.pressed) 2.6f else 0.42f, if (pl.pressed) 0.72f else 0.25f, if (pl.pressed) 0.16f else 0.14f,
                if (pl.pressed) 0.95f else 0.14f,
            )
        }
        // Seal Pillar on Outer Wing edge
        drawCyl(sp.x, sp.y + 0.55f * sc, sp.z, 0.85f * sc, 1.1f * sc, isl.yaw, 0.36f, 0.25f, 0.14f, 0f)
        drawBox(
            sp.x, sp.y + 1.45f * sc, sp.z, 0.72f * sc, 0.95f * sc, 0.72f * sc, time * 1.4f, 0.4f, 0.4f,
            if (isl.solved) 2.8f else 0.75f, if (isl.solved) 0.84f else 0.22f, if (isl.solved) 0.20f else 0.10f,
            if (isl.solved) 0.98f else 0.24f,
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
        drawBox(b.pos.x, b.pos.y, b.pos.z, s, s, s, isl.yaw, 0f, 0f, 0.20f, 0.19f, 0.19f, 0f)
        drawBox(b.pos.x, b.pos.y, b.pos.z, s * 1.04f, 0.24f * sc, s * 1.04f, isl.yaw, 0f, 0f, 0.44f, 0.30f, 0.15f, 0f)
        val br = if (lit) 2.7f else 1.55f
        val bg = if (lit) 0.80f else 0.40f
        val bb = if (lit) 0.18f else 0.10f
        drawBox(b.pos.x, b.pos.y, b.pos.z, s * 1.06f, 0.16f * sc, 0.30f * sc, isl.yaw, 0f, 0f, br, bg, bb, cubeGlow)
        drawBox(b.pos.x, b.pos.y, b.pos.z, 0.30f * sc, 0.16f * sc, s * 1.06f, isl.yaw, 0f, 0f, br, bg, bb, cubeGlow)
        drawBox(b.pos.x, b.pos.y + b.halfSize * sc + 0.04f, b.pos.z, 0.56f * sc, 0.08f, 0.56f * sc, time * 0.7f, 0f, 0f, br, bg, bb, cubeGlow)
    }

    private fun drawIsland1Mechanisms(arena: ColossusArena, sc: Float, time: Float) {
        val isl = arena.islands[1]
        // Sun-Source Crystal (Left Wing inner)
        val sp = arena.i1SourcePos
        drawCyl(sp.x, sp.y - 0.65f * sc, sp.z, 0.85f * sc, 1.3f * sc, isl.yaw, 0.40f, 0.28f, 0.15f, 0f)
        drawBox(sp.x, sp.y, sp.z, 0.92f * sc, 0.92f * sc, 0.92f * sc, isl.yaw + time * 0.9f, 0.45f, 0.45f, 2.8f, 0.86f, 0.22f, 0.98f)

        // Rotating Mirror Pylon A & Pylon B
        drawPylonTurret(arena.i1PylonAPos, arena.i1PylonAAngle, sc, lit = true)
        drawPylonTurret(arena.i1PylonBPos, arena.i1PylonBAngle, sc, lit = arena.i1PylonBLit)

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
        drawCyl(pos.x, pos.y - 0.65f * sc, pos.z, 0.82f * sc, 1.25f * sc, yaw, 0.38f, 0.26f, 0.14f, 0f)
        drawBox(pos.x, pos.y + 0.04f * sc, pos.z, 1.35f * sc, 1.05f * sc, 0.48f * sc, yaw, 0f, 0f, 0.46f, 0.32f, 0.16f, 0f)
        val dx = sin(yaw); val dz = cos(yaw)
        drawBox(
            pos.x + dx * 0.76f * sc, pos.y + 0.04f * sc, pos.z + dz * 0.76f * sc,
            0.34f * sc, 0.34f * sc, 1.12f * sc, yaw, 0f, 0f,
            if (lit) 2.6f else 0.48f, if (lit) 0.76f else 0.30f, if (lit) 0.18f else 0.16f,
            if (lit) 0.94f else 0.14f,
        )
        drawBox(
            pos.x, pos.y + 0.08f * sc, pos.z, 0.56f * sc, 0.56f * sc, 0.56f * sc, yaw, 0.4f, 0.4f,
            if (lit) 2.9f else 0.6f, if (lit) 0.84f else 0.24f, if (lit) 0.22f else 0.14f,
            if (lit) 0.98f else 0.18f,
        )
    }

    private fun drawIsland2Mechanisms(arena: ColossusArena, colossus: Colossus, sc: Float, time: Float) {
        val isl = arena.islands[2]
        val gc = arena.i2GearCenter
        val aligned = arena.i2GearsAligned

        // Twin support columns anchoring the giant Twin Meshed Cogwheels cleanly at the back of the Outer Wing
        for (side in -1..1 step 2) {
            isl.toWorld(side * 3.8f, 2.2f * sc, 8.8f, tmpP)
            drawCyl(tmpP.x, tmpP.y, tmpP.z, 0.58f * sc, 4.4f * sc, isl.yaw, 0.26f, 0.23f, 0.20f, 0f)
        }
        drawRingGear(gc, radius = 3.8f * sc, thickness = 0.70f * sc, yaw = isl.yaw, spin = arena.i2OuterAngle, lit = aligned, time = time)
        drawRingGear(gc, radius = 2.35f * sc, thickness = 0.88f * sc, yaw = isl.yaw, spin = arena.i2InnerAngle, lit = aligned, time = time)
        drawBox(
            gc.x, gc.y, gc.z, 0.95f * sc, 0.95f * sc, 0.95f * sc, isl.yaw + time, 0.45f, 0.45f,
            if (aligned) 2.9f else 1.2f, if (aligned) 0.86f else 0.26f, if (aligned) 0.20f else 0.10f,
            if (aligned) 1.0f else 0.28f,
        )

        // West & East Coupled Axle Cranks on Left & Right Wings
        drawCrank(arena.i2WestCrankPos, arena.i2OuterAngle, doublePip = true, aligned = aligned, sc = sc, time = time)
        drawCrank(arena.i2EastCrankPos, arena.i2InnerAngle, doublePip = false, aligned = aligned, sc = sc, time = time)

        // Summit Solar Anchor Harpoon at Inner Edge facing straight into the Colossus!
        val hp = arena.i2HarpoonPos
        val ready = isl.solved
        val firing = colossus.isTethered
        val aimYaw = isl.yaw + MathUtils.PI // points inward (-radial) straight toward the Colossus!
        drawCyl(hp.x, hp.y - 0.88f * sc, hp.z, 1.32f * sc, 1.05f * sc, aimYaw, 0.34f, 0.24f, 0.14f, 0f)
        drawBox(hp.x, hp.y - 0.12f * sc, hp.z, 1.80f * sc, 0.52f * sc, 1.60f * sc, aimYaw, 0f, 0f, 0.26f, 0.22f, 0.19f, 0f)
        for (side in -1..1 step 2) {
            val px = hp.x + isl.tangX * side * 0.90f * sc - isl.radX * 0.48f * sc
            val pz = hp.z + isl.tangZ * side * 0.90f * sc - isl.radZ * 0.48f * sc
            drawBox(px, hp.y + 0.42f * sc, pz, 0.30f * sc, 0.52f * sc, 2.35f * sc, aimYaw, -0.14f, side * 0.16f, 0.46f, 0.32f, 0.16f, 0f)
        }
        val pulse = 0.82f + 0.18f * sin(time * (if (firing) 12f else 4.5f))
        val cSize = (if (firing) 1.08f else if (ready) 0.92f else 0.68f) * sc
        drawBox(
            hp.x, hp.y + 0.52f * sc, hp.z, cSize, cSize * 1.25f, cSize, time * (if (ready) 1.8f else 0.4f), 0.4f, 0.4f,
            if (firing) 3.4f else if (ready) 2.8f else 0.95f,
            if (firing) 0.92f else if (ready) 0.74f else 0.18f,
            if (firing) 0.26f else if (ready) 0.16f else 0.10f,
            if (firing) 1.0f else if (ready) 0.96f * pulse else 0.24f,
        )
    }

    private fun drawRingGear(center: Vector3, radius: Float, thickness: Float, yaw: Float, spin: Float, lit: Boolean, time: Float) {
        val segs = 12
        val rx = cos(yaw); val rz = -sin(yaw)
        for (i in 0 until segs) {
            if (i == 0) continue // 12-o'clock alignment aperture!
            val ang = spin + i * (MathUtils.PI2 / segs)
            val lx = sin(ang) * radius
            val ly = cos(ang) * radius
            val wx = center.x + rx * lx; val wy = center.y + ly; val wz = center.z + rz * lx
            val arcW = (MathUtils.PI2 * radius / segs) * 0.86f
            drawBox(wx, wy, wz, arcW, 0.58f, thickness, yaw, 0f, -ang, 0.34f, 0.24f, 0.14f, 0f)
            if (i % 2 == 1) {
                val tx = center.x + rx * (sin(ang) * (radius + 0.50f))
                val ty = center.y + cos(ang) * (radius + 0.50f)
                val tz = center.z + rz * (sin(ang) * (radius + 0.50f))
                drawBox(tx, ty, tz, 0.48f, 0.58f, thickness * 0.88f, yaw, 0f, -ang, 0.44f, 0.30f, 0.16f, 0f)
            }
        }
        val gx = center.x + rx * (sin(spin) * radius)
        val gy = center.y + cos(spin) * radius
        val gz = center.z + rz * (sin(spin) * radius)
        val pulse = 0.78f + 0.22f * sin(time * 4.5f)
        drawBox(
            gx, gy, gz, 0.45f, 0.45f, thickness * 1.15f, yaw, 0f, -spin,
            if (lit) 2.9f else 2.2f, if (lit) 0.86f else 0.42f, if (lit) 0.22f else 0.10f,
            if (lit) 1.0f else 0.62f * pulse,
        )
    }

    private fun drawCrank(pos: Vector3, spin: Float, doublePip: Boolean, aligned: Boolean, sc: Float, time: Float) {
        drawCyl(pos.x, pos.y - 0.44f * sc, pos.z, 0.72f * sc, 0.88f * sc, 0f, 0.32f, 0.24f, 0.16f, 0f)
        drawBox(pos.x, pos.y + 0.08f * sc, pos.z, 1.72f * sc, 0.20f * sc, 0.22f * sc, spin, 0f, 0f, 0.52f, 0.36f, 0.18f, 0f)
        drawBox(pos.x, pos.y + 0.08f * sc, pos.z, 0.22f * sc, 0.20f * sc, 1.72f * sc, spin, 0f, 0f, 0.52f, 0.36f, 0.18f, 0f)
        val glow = if (aligned) 0.96f else (0.55f + 0.25f * sin(time * 4.0f))
        drawBox(pos.x, pos.y + 0.48f * sc, pos.z, 0.34f * sc, 0.22f * sc, 0.34f * sc, time * 1.5f, 0f, 0f, 2.5f, 0.74f, 0.16f, glow)
        if (doublePip) {
            drawBox(pos.x, pos.y + 0.78f * sc, pos.z, 0.30f * sc, 0.20f * sc, 0.30f * sc, -time * 1.5f, 0f, 0f, 2.6f, 0.40f, 0.14f, glow)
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

        // 1. Island 1 Solar Mirror Beams
        for (bm in arena.i1Beams) {
            if (!bm.active) continue
            drawBeamCylinder(bm.start, bm.end, 0.16f, 0.54f, 2.7f, 0.84f, 0.22f, 0.90f * rev, if (bm.fadesOut) 1f else 0f)
        }

        // 2. Island 2 Aligned Twin-Cog Ignition Beam -> Solar Anchor Harpoon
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

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    override fun dispose() {
        boxMesh.dispose()
        cylMesh.dispose()
        gearMesh.dispose()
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

void main() {
    vec4 world = u_model * vec4(a_position, 1.0);
    v_world = world.xyz;
    v_normal = normalize(mat3(u_model) * a_normal);
    gl_Position = u_projView * world;
}
"""

        val SOLID_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
uniform vec3 u_color;
uniform float u_emissive;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}
${ShadowMapper.GLSL_SHADOW_SAMPLE}

void main() {
    vec3 n = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    float diff = max(dot(n, u_lightDir), 0.0);
    float shadow = sampleShadow(v_world, n, u_lightDir);
    float sky = 0.5 + 0.5 * n.y;
    float bounce = max(-n.y, 0.0) * 0.22;
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 3.0);

    float bronzeMask = smoothstep(0.06, 0.16, u_color.r - u_color.b);
    vec3 halfVec = normalize(u_lightDir + viewDir);
    float specPow = mix(14.0, 34.0, bronzeMask);
    float specStr = mix(0.06, 0.42, bronzeMask);
    float spec = pow(max(dot(n, halfVec), 0.0), specPow) * specStr * shadow;

    float grain = 0.90 + 0.10 * sin(v_world.x * 1.9 + v_world.z * 1.7) * cos(v_world.y * 2.3);
    vec3 keyLight = diff * shadow * vec3(1.16, 0.96, 0.76);
    vec3 ambLight = sky * vec3(0.28, 0.34, 0.42) + bounce * vec3(0.24, 0.19, 0.14);
    vec3 lit = u_color * grain * (keyLight + ambLight);
    lit += mix(vec3(0.85, 0.78, 0.70), vec3(1.05, 0.80, 0.52), bronzeMask) * spec;
    lit += vec3(0.18, 0.18, 0.20) * rim * (0.28 + 0.32 * shadow);
    vec3 color = mix(lit, u_color, clamp(u_emissive, 0.0, 1.0));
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
