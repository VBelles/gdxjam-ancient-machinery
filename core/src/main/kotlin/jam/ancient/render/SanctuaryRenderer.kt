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
import jam.ancient.world.AwakeningCinematic
import jam.ancient.world.GearAssembly
import jam.ancient.world.IntroSanctuary
import jam.ancient.world.PylonNode
import jam.ancient.world.SunSource
import jam.ancient.world.Terrain
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Renders the 4-Area Ancient Machinery Sanctuary Complex:
 * - Central Hub (Sword Altar with 4 Seals, Twin Cogwheel, Convergence Spires)
 * - Area 1: East Solar Colonnade (Shutters, Cube Elevator, 90° Dual-Output Splitter Prism, East Wing Beacon)
 * - Area 2: West Clockwork Foundry (3-Ring Coupled Astrolabe Cogwheel, 3 Cranks, Dual-Plate Vault)
 * - Area 3: North Sun Observatory (3-Tier Stepped Ziggurat, Ground Vault, 2-Stage Cube Elevators, Crown Beacon)
 * - Bronze desert causeway conduits & soaring grand convergence sky-beams across the valley
 * - Per-precinct frustum culling while dormant; full 4-area vortex assembly into the Colossus on awakening!
 */
class SanctuaryRenderer : Disposable {
    private val boxMesh = weatheredStoneMesh()
    private val railMesh = cubeMesh()
    private val cylMesh = cylinderMesh(12)
    private val pillarMesh = loadObjMesh("models/temple_pillar.obj")
    private val runeCubeMesh = loadObjMesh("models/rune_cube.obj", smoothThresholdDeg = 38f)
    private val magnifierMesh = loadObjMesh("models/sun_magnifier.obj")
    private val turretMesh = loadObjMesh("models/pylon_turret.obj")
    private val crankMesh = loadObjMesh("models/axle_crank.obj")
    private val plateMesh = loadObjMesh("models/pressure_plate.obj", smoothThresholdDeg = 42f)
    private val crystalMesh = loadObjMesh("models/relay_crystal.obj", smoothThresholdDeg = 0f)
    private val swordMesh = loadObjMesh("models/relic_sword.obj", smoothThresholdDeg = 0f)
    private val shutterMesh = loadObjMesh("models/shutter_gate.obj", smoothThresholdDeg = 38f)
    private val slabMesh = loadObjMesh("models/floating_slab.obj", smoothThresholdDeg = 42f)
    private val altarMesh = loadObjMesh("models/sword_altar.obj", smoothThresholdDeg = 42f)
    private val coreCradleMesh = loadObjMesh("models/core_cradle.obj", smoothThresholdDeg = 42f)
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
    private val sunInEnd = Vector3()
    private val areaVisible = BooleanArray(4) { true }
    private var pieceIndex = 0
    private var shadowShader: ShaderProgram? = null

    fun renderShadow(
        shadow: ShadowMapper,
        sanctuary: IntroSanctuary,
        colossus: Colossus,
        time: Float,
    ) {
        // Only cast masonry shadows while the sanctuary is standing (not mid-assembly flight).
        if (colossus.assembly > 0.02f) return
        // Always include all 4 sanctuary precincts in shadow passes so long low-angle shadows never pop in/out.
        for (a in sanctuary.areas) areaVisible[a.id] = true
        val sh = shadow.modelDepthShader
        sh.bind()
        sh.setUniformMatrix("u_lightProjView", shadow.lightProjView)
        shadowShader = sh

        drawAllMasonry(sanctuary, time)

        shadowShader = null
    }

    fun render(
        camera: Camera,
        sanctuary: IntroSanctuary,
        cinematic: AwakeningCinematic,
        colossus: Colossus,
        time: Float,
        shadow: ShadowMapper? = null,
    ) {
        val asm = colossus.assembly
        val drawMasonry = asm < 0.985f

        // Frustum-cull distant temple precincts when dormant; show all 4 ripping into the sky during assembly!
        for (a in sanctuary.areas) {
            areaVisible[a.id] = asm > 0.01f || camera.frustum.sphereInFrustum(a.centerX, a.refY + 5f, a.centerZ, 36f)
        }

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
        shadow?.bindToShader(solidShader)

        pieceIndex = 0

        if (drawMasonry) {
            drawAllMasonry(sanctuary, time)

            // 9. Planted Ancient Relic Blade + 4-Tier Visual Seals on the Central Sword Altar
            if (areaVisible[IntroSanctuary.AREA_HUB] && !sanctuary.bladePulled) {
                solidShader.setUniformf("u_assembly", 0f)
                drawPlantedBlade(sanctuary, time)
                solidShader.setUniformf("u_assembly", asm)
            }
        }

        // 10. Standalone Levitating Glowing Weak-Point Core Block
        if (cinematic.coreVisibility > 0.01f) {
            solidShader.setUniformf("u_assembly", 0f)
            drawWeakPointCore(colossus.corePos, cinematic.coreScale, cinematic.corePulseBoost, time)
        }
    }

    /** Transparent/additive pass (called after SkyRenderer so sky-beams & sun shafts are never erased by sky!). */
    fun renderTransparent(camera: Camera, sanctuary: IntroSanctuary, colossus: Colossus, time: Float) {
        if (!sanctuary.bladePulled && colossus.assembly < 0.05f) {
            renderBeamsAndGlass(camera, sanctuary, time)
        }
    }

    private fun drawAllMasonry(sanctuary: IntroSanctuary, time: Float) {
        // 1. Sculpted sandstone temple pillars, stepped plinths & ziggurat terraces
        for (ab in sanctuary.areaBoxes) {
            if (!areaVisible[ab.areaId]) continue
            val s = ab.box
            val isLargeTerrace = s.hx > 3.2f || s.hz > 3.2f
            if (ab.drawCap && s.hx >= 1.0f && s.hy >= 0.6f && !isLargeTerrace) {
                // Sculpted fluted sandstone temple pillar (stepped plinth, chamfered flutes, neck & capital)
                // anchored cleanly from terrain ground up to topY, topped by a burnished gold-bronze plate.
                val capH = 0.16f
                val groundY = Terrain.height(s.cx, s.cz)
                val visibleBottom = min(groundY - 0.35f, s.cy + s.hy - 1.2f)
                val visibleTop = s.cy + s.hy - capH * 0.65f
                val visibleH = (visibleTop - visibleBottom).coerceAtLeast(0.8f)
                drawMesh(
                    pillarMesh,
                    s.cx, visibleBottom + visibleH * 0.5f, s.cz,
                    s.hx * 2.12f, visibleH, s.hz * 2.12f,
                    s.yaw, 0f, 0f,
                    0.72f, 0.62f, 0.48f, 0f,
                )
                drawBox(
                    s.cx, s.cy + s.hy - capH * 0.5f, s.cz,
                    s.hx * 2.02f, capH, s.hz * 2.02f,
                    s.yaw, 0f, 0f,
                    0.68f, 0.50f, 0.24f, 0f,
                )
            } else {
                drawBox(s.cx, s.cy, s.cz, s.hx * 2f, s.hy * 2f, s.hz * 2f, s.yaw, 0f, 0f, 0.72f, 0.62f, 0.48f, 0f)
                if (ab.drawCap && isLargeTerrace && s.hy >= 0.6f) {
                    // Large walkable terraces: clean sandstone top framed by burnished-gold perimeter cornice bars.
                    val trimW = 0.28f
                    val trimH = 0.24f
                    val trimY = s.cy + s.hy - trimH * 0.5f - 0.03f
                    val cosY = cos(s.yaw)
                    val sinY = sin(s.yaw)
                    val fullX = s.hx * 2f + trimW
                    val fullZ = s.hz * 2f + trimW
                    for (side in -1..1 step 2) {
                        val lz = side * s.hz
                        drawBox(s.cx + lz * sinY, trimY, s.cz + lz * cosY, fullX, trimH, trimW, s.yaw, 0f, 0f, 0.68f, 0.50f, 0.24f, 0f)
                    }
                    for (side in -1..1 step 2) {
                        val lx = side * s.hx
                        drawBox(s.cx + lx * cosY, trimY, s.cz - lx * sinY, trimW, trimH, fullZ, s.yaw, 0f, 0f, 0.68f, 0.50f, 0.24f, 0f)
                    }
                }
            }
        }

        // 2. Desert Bronze Conduit Causeways, Warm Stone Braziers & Wind-Fluttering Pennant Banners!
        drawCauseways(sanctuary)
        if (areaVisible[IntroSanctuary.AREA_HUB]) {
            drawHubBraziersAndBanners(sanctuary, time)
        }

        // 3. Bronze Floor & Terrace Pressure Plates + Conduit Wiring
        drawPressurePlates(sanctuary, time)

        // 4. Sliding Stone Shutters across all Precincts
        drawShutters(sanctuary)

        // 5. Heavy Draggable Rune Cubes (6 total across the 3 Outer Precincts)
        drawDraggableBlocks(sanctuary, time)

        // 6. Awakening Levitating Slabs & Flush Cube Elevators
        drawPlatforms(sanctuary, time)

        // 7. Sun-Magnifier Frames, Rotating Pylons, Splitter Prisms & Relay Crystals
        for (src in sanctuary.sources) {
            if (!areaVisible[src.areaId]) continue
            drawSunMagnifierFrame(src, lit = !sanctuary.bladePulled)
        }
        for (py in sanctuary.pylons) {
            if (!areaVisible[py.areaId]) continue
            drawPylonTurret(py, time)
        }
        for (rel in sanctuary.relays) {
            if (!areaVisible[rel.areaId]) continue
            drawRelayCrystal(rel.pos, lit = rel.lit, isLock = rel.isLockReceiver, time = time)
        }

        // 8. Giant Meshed Gear Assemblies (2-Ring Hub Gear & 3-Ring West Foundry Astrolabe) + Axle Cranks
        for (g in sanctuary.gears) {
            if (!areaVisible[g.areaId]) continue
            drawGearAssembly(g, time)
        }
        for (cr in sanctuary.cranks) {
            if (!areaVisible[cr.areaId]) continue
            val g = sanctuary.gears[cr.gearIndex]
            drawAxleCrank(
                cr.pos, cr.spinAngle,
                locked = !cr.unlocked,
                highlight = g.blocked && cr.unlocked,
                deltas = cr.deltas,
                time = time,
            )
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

    private fun drawCauseways(sanctuary: IntroSanctuary) {
        val solvedArr = booleanArrayOf(sanctuary.eastWingSolved, sanctuary.westWingSolved, sanctuary.northWingSolved)
        for ((idx, pair) in sanctuary.causeways.withIndex()) {
            val a = pair.first
            val b = pair.second
            val solved = solvedArr.getOrElse(idx) { false }
            val segs = 11
            val dx = b.x - a.x
            val dz = b.z - a.z
            val yaw = kotlin.math.atan2(dx, dz)
            val totalLen = hypot(dx.toDouble(), dz.toDouble()).toFloat()
            val segLen = totalLen / segs
            val perpX = cos(yaw)
            val perpZ = -sin(yaw)
            for (k in 0 until segs) {
                val f = (k + 0.5f) / segs
                val jitter = (if (k % 2 == 0) 0.22f else -0.22f)
                val cx = MathUtils.lerp(a.x, b.x, f) + perpX * jitter
                val cz = MathUtils.lerp(a.z, b.z, f) + perpZ * jitter
                val cy = Terrain.height(cx, cz) + 0.04f
                // Sunken weathered sandstone stepping pavers nestled softly into the desert sand
                val stoneW = if (k % 3 == 0) 2.25f else 1.85f
                drawBox(cx, cy - 0.03f, cz, stoneW, 0.14f, segLen * 0.62f, yaw + jitter * 0.28f, 0f, 0f, 0.72f, 0.62f, 0.48f, 0f)
                // Central inlaid conduit line linking the precincts
                val mx = MathUtils.lerp(a.x, b.x, f)
                val mz = MathUtils.lerp(a.z, b.z, f)
                val my = Terrain.height(mx, mz) + 0.05f
                drawBox(
                    mx, my + 0.04f, mz, 0.26f, 0.08f, segLen * 0.88f, yaw, 0f, 0f,
                    if (solved) 2.6f else 0.66f,
                    if (solved) 0.88f else 0.48f,
                    if (solved) 0.20f else 0.24f,
                    if (solved) 0.92f else 0.16f,
                )
            }
        }
    }

    /** Warm stone fire braziers & wind-fluttering terracotta/gold cloth pennant banners framing the Sanctuary Hub! */
    private fun drawHubBraziersAndBanners(sanctuary: IntroSanctuary, time: Float) {
        val cx = sanctuary.altarPos.x
        val cz = sanctuary.altarPos.z
        val offsets = arrayOf(
            -6.2f to 5.6f,
            6.2f to 5.6f,
            -6.4f to -5.2f,
            6.4f to -5.2f,
        )
        for ((idx, off) in offsets.withIndex()) {
            val bx = cx + off.first
            val bz = cz + off.second
            val by = Terrain.height(bx, bz)
            // Carved stone brazier plinth & bronze fire bowl
            drawBox(bx, by + 0.42f, bz, 0.92f, 0.84f, 0.92f, 0.35f * idx, 0f, 0f, 0.72f, 0.62f, 0.48f, 0f)
            drawCyl(bx, by + 0.96f, bz, 0.68f, 0.26f, 0f, 0.64f, 0.46f, 0.22f, 0f)
            // Flickering warm ember coals & flame core
            val flick = 0.86f + 0.14f * sin(time * 9.5f + idx * 2.1f)
            drawBox(bx, by + 1.18f, bz, 0.44f, 0.46f * flick, 0.44f, time * 1.4f + idx, 0.35f, 0.25f, 2.95f * flick, 1.05f * flick, 0.20f, 0.96f)
        }

        // Strung terracotta-red & ochre-gold cloth pennant banners hanging from a rope between twin entrance posts!
        for (side in -1..1 step 2) {
            val p1x = cx + side * 8.6f
            val p1z = cz + 8.4f
            val p2x = cx + side * 13.8f
            val p2z = cz + 5.2f
            val y1 = Terrain.height(p1x, p1z)
            val y2 = Terrain.height(p2x, p2z)
            drawMesh(pillarMesh, p1x, y1 + 1.85f, p1z, 0.40f, 1.0f, 0.40f, 0f, 0f, 0f, 0.72f, 0.62f, 0.48f, 0f)
            drawMesh(pillarMesh, p2x, y2 + 1.85f, p2z, 0.40f, 1.0f, 0.40f, 0f, 0f, 0f, 0.72f, 0.62f, 0.48f, 0f)
            val dx = p2x - p1x
            val dz = p2z - p1z
            val lineLen = hypot(dx.toDouble(), dz.toDouble()).toFloat()
            val lineYaw = kotlin.math.atan2(dx, dz)
            // Taut rope strung between the two post capitals
            drawBox((p1x + p2x) * 0.5f, (y1 + y2) * 0.5f + 3.45f, (p1z + p2z) * 0.5f, 0.06f, 0.06f, lineLen, lineYaw, 0f, 0f, 0.22f, 0.16f, 0.12f, 0f)
            for (k in 0..4) {
                val f = (k + 0.5f) / 5f
                val sag = sin(f * MathUtils.PI) * 0.22f
                val fx = MathUtils.lerp(p1x, p2x, f)
                val fz = MathUtils.lerp(p1z, p2z, f)
                val fy = MathUtils.lerp(y1, y2, f) + 3.05f - sag
                val sway = sin(time * 3.8f + k * 0.9f + side) * 0.22f
                val isRed = (k % 2 == 0)
                drawBox(
                    fx, fy, fz, 0.07f, 0.76f, 0.58f,
                    lineYaw, 0f, sway,
                    if (isRed) 0.76f else 0.88f,
                    if (isRed) 0.20f else 0.62f,
                    if (isRed) 0.14f else 0.20f,
                    0f,
                )
            }
        }

        // Weathered dark-timber desert fences, supply crates & glowing amber/turquoise crystal clusters around the Hub!
        for (side in -1..1 step 2) {
            val fx0 = cx + side * 11.2f
            val fz0 = cz + 11.6f
            val fYaw = if (side < 0) 0.38f else -0.42f
            val cosF = cos(fYaw); val sinF = sin(fYaw)
            for (k in 0..2) {
                val off = (k - 1) * 1.9f
                val px = fx0 + cosF * off
                val pz = fz0 - sinF * off
                val py = Terrain.height(px, pz)
                drawBox(px, py + 0.62f, pz, 0.16f, 1.28f, 0.16f, fYaw, 0f, 0f, 0.125f, 0.082f, 0.055f, 0f)
            }
            val railY = Terrain.height(fx0, fz0)
            drawBox(fx0, railY + 0.92f, fz0, 4.1f, 0.12f, 0.10f, fYaw, 0f, 0f, 0.13f, 0.088f, 0.058f, 0f)
            drawBox(fx0, railY + 0.48f, fz0, 4.1f, 0.12f, 0.10f, fYaw, 0f, 0f, 0.13f, 0.088f, 0.058f, 0f)

            // Stacked dark weathered supply crates right beside the fence
            val crX = fx0 + cosF * 2.5f
            val crZ = fz0 - sinF * 2.5f
            val crY = Terrain.height(crX, crZ)
            drawBox(crX, crY + 0.42f, crZ, 0.88f, 0.84f, 0.88f, fYaw + 0.25f, 0f, 0f, 0.135f, 0.092f, 0.060f, 0f)
            drawBox(crX + 0.52f, crY + 0.32f, crZ + 0.48f, 0.66f, 0.64f, 0.66f, fYaw - 0.40f, 0f, 0f, 0.12f, 0.080f, 0.052f, 0f)
        }

        // Glowing amber & turquoise crystal outcrops framing the Sanctuary altar dais
        val crystalClusters = arrayOf(
            Triple(cx - 4.2f, cz - 3.6f, true),   // warm amber cluster
            Triple(cx + 4.4f, cz - 3.2f, false),  // cool turquoise cluster
            Triple(cx + 8.8f, cz + 2.4f, false),  // turquoise outcrop along East path
        )
        for ((idx, cl) in crystalClusters.withIndex()) {
            val kx = cl.first; val kz = cl.second; val isAmber = cl.third
            val ky = Terrain.height(kx, kz)
            // Dark rock base cradling the crystal spires
            drawBox(kx, ky + 0.18f, kz, 1.15f, 0.42f, 1.05f, idx * 0.7f, 0f, 0f, 0.12f, 0.11f, 0.11f, 0f)
            val cr = if (isAmber) 2.85f else 0.25f
            val cg = if (isAmber) 1.35f else 2.15f
            val cb = if (isAmber) 0.18f else 2.85f
            val pulse = 0.82f + 0.16f * sin(time * 3.4f + idx * 1.7f)
            drawMesh(crystalMesh, kx, ky + 0.68f, kz, 0.44f, 0.82f, 0.44f, idx * 0.9f, 0.10f, -0.08f, cr, cg, cb, pulse)
            drawMesh(crystalMesh, kx + 0.34f, ky + 0.48f, kz + 0.18f, 0.30f, 0.56f, 0.30f, idx * 1.3f, 0.28f, -0.22f, cr, cg, cb, pulse)
            drawMesh(crystalMesh, kx - 0.30f, ky + 0.42f, kz - 0.20f, 0.26f, 0.48f, 0.26f, idx * 0.5f, -0.24f, 0.26f, cr, cg, cb, pulse)
        }
    }

    private fun drawSunMagnifierFrame(src: SunSource, lit: Boolean) {
        val pos = src.pos
        val dirYaw = IntroSanctuary.stepToYaw(src.dirStep)
        // Rotate local East-facing (+X) sculpted astrolabe magnifier ring to match dirStep
        val rotY = dirYaw - MathUtils.HALF_PI
        val cosY = cos(rotY)
        val sinY = sin(rotY)
        fun toWorldX(lx: Float, lz: Float) = pos.x + lx * cosY + lz * sinY
        fun toWorldZ(lx: Float, lz: Float) = pos.z - lx * sinY + lz * cosY

        // Sculpted astrolabe focusing ring, sweeping cradle yoke, stem, and sighting finials
        // Raised +0.36m at 0.76x scale so the entire circular glass & bronze ring clears the pedestal cleanly
        // while the mounting stem anchors solidly into the pedestal top!
        val ringY = pos.y + 0.36f
        val ringScale = 0.76f
        drawMesh(magnifierMesh, pos.x, ringY, pos.z, ringScale, ringScale, ringScale, rotY, 0f, -0.18f, 0.68f, 0.50f, 0.24f, 0f)
        val fGlow = if (lit) 1.0f else 0.1f
        drawBox(
            toWorldX(0.76f, 0f), pos.y, toWorldZ(0.76f, 0f),
            0.16f, 0.48f, 0.48f, rotY, 0.78f, 0f,
            if (lit) 2.6f else 0.4f, if (lit) 0.72f else 0.22f, if (lit) 0.18f else 0.12f, fGlow,
        )
    }

    private fun drawShutters(sanctuary: IntroSanctuary) {
        for (sh in sanctuary.shutters) {
            if (!areaVisible[sh.areaId]) continue
            val y = sh.currentCenterY
            val p = sh.basePos
            val w = sh.halfX * 2f
            val d = sh.halfZ * 2f
            val h = sh.height
            // Sculpted carved monolith shutter with twin recessed rune panels & beveled lintel
            drawMesh(shutterMesh, p.x, y, p.z, w, h, d, 0f, 0f, 0f, 0.70f, 0.60f, 0.46f, 0f)
            drawBox(p.x, y + h * 0.5f - 0.14f, p.z, w + 0.16f, 0.24f, d + 0.16f, 0f, 0f, 0f, 0.68f, 0.50f, 0.24f, 0f)
            val anyPressed = sh.requiredPlateIds.any { sanctuary.plates[it].pressed }
            val allPressed = sh.requiredPlateIds.all { sanctuary.plates[it].pressed }
            val runeGlow = when {
                allPressed -> 0.95f
                anyPressed -> 0.52f
                else -> 0.12f
            }
            drawBox(p.x, y + 0.35f, p.z, w + 0.08f, 0.38f, d * 0.34f, 0f, 0f, 0f, 2.2f, 0.58f, 0.14f, runeGlow)
        }
    }

    private fun drawPressurePlates(sanctuary: IntroSanctuary, time: Float) {
        for (pl in sanctuary.plates) {
            if (!areaVisible[pl.areaId]) continue
            val press = pl.pressAmount
            val glow = if (pl.pressed) 0.92f else (0.14f + 0.08f * sin(time * 2.5f + pl.id))
            // Sculpted octagonal bronze weight basin with 4 cardinal lock clasps
            val basinScale = (pl.radius + 0.18f) / 1.16f
            drawMesh(plateMesh, pl.x, pl.baseY - 0.04f, pl.z, basinScale, 1.1f, basinScale, 0f, 0f, 0f, 0.68f, 0.50f, 0.24f, 0f)
            val padY = pl.baseY + 0.06f - press * 0.12f
            drawCyl(pl.x, padY, pl.z, pl.radius * 0.84f, 0.18f, 0f, 0.68f, 0.58f, 0.44f, 0f)
            val cr = if (pl.pressed) 2.5f else 1.2f
            val cg = if (pl.pressed) 0.72f else 0.28f
            val cb = if (pl.pressed) 0.16f else 0.08f
            drawBox(pl.x, padY + 0.11f, pl.z, pl.radius * 1.15f, 0.06f, 0.24f, 0f, 0f, 0f, cr, cg, cb, glow)
            drawBox(pl.x, padY + 0.11f, pl.z, 0.24f, 0.06f, pl.radius * 1.15f, 0f, 0f, 0f, cr, cg, cb, glow)

            // Orthogonal (90-degree) recessed bronze conduit channel + continuous glowing energy stream!
            val tx = pl.conduitTarget.x
            val ty = pl.conduitTarget.y
            val tz = pl.conduitTarget.z
            val yStart = pl.baseY - 0.04f
            val yEnd = ty - 0.04f
            if (pl.elevated && kotlin.math.abs(yStart - yEnd) > 0.4f) {
                // Hug the terrace edge, drop vertically down the wall, then 90-deg L-route along the floor.
                val dzSign = if (tz >= pl.z) 1f else -1f
                val edgeZ = pl.z + dzSign * 3.4f
                drawConduitRun(pl.x, yStart, pl.z, pl.x, yStart, edgeZ, pl.pressed, time)
                drawConduitDrop(pl.x, edgeZ, yStart, yEnd, pl.pressed, time)
                drawConduitRun(pl.x, yEnd, edgeZ, tx, yEnd, edgeZ, pl.pressed, time)
                drawConduitRun(tx, yEnd, edgeZ, tx, yEnd, tz, pl.pressed, time)
            } else {
                // Clean 90-degree L-shaped conduit flush on the floor (X leg then Z leg).
                val yMid = (yStart + yEnd) * 0.5f
                drawConduitRun(pl.x, yMid, pl.z, tx, yMid, pl.z, pl.pressed, time)
                drawConduitRun(tx, yMid, pl.z, tx, yMid, tz, pl.pressed, time)
            }
        }
    }

    private fun drawConduitRun(
        x0: Float, y: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        lit: Boolean, time: Float,
    ) {
        if (shadowShader != null) return
        val dx = x1 - x0
        val dz = z1 - z0
        val len = hypot(dx.toDouble(), dz.toDouble()).toFloat()
        if (len < 0.05f) return
        val mx = (x0 + x1) * 0.5f
        val my = (y + y1) * 0.5f
        val mz = (z0 + z1) * 0.5f
        val yaw = kotlin.math.atan2(dx, dz)

        // Continuous dark bronze channel housing (overlaps corners by +0.30m for clean 90-deg miters)
        drawRail(mx, my + 0.025f, mz, 0.30f, 0.05f, len + 0.30f, yaw, 0.28f, 0.20f, 0.12f, 0f)
        // Continuous glowing energy stream nested cleanly inside the bronze channel
        val pulse = if (lit) 0.90f + 0.10f * sin(time * 5.2f) else 1f
        drawRail(
            mx, my + 0.048f, mz, 0.12f, 0.045f, len + 0.12f, yaw,
            if (lit) 2.6f * pulse else 0.52f,
            if (lit) 0.72f * pulse else 0.28f,
            if (lit) 0.16f * pulse else 0.12f,
            if (lit) 0.96f else 0.26f,
        )
    }

    private fun drawConduitDrop(x: Float, z: Float, yTop: Float, yBot: Float, lit: Boolean, time: Float) {
        if (shadowShader != null) return
        val h = kotlin.math.abs(yTop - yBot)
        if (h < 0.05f) return
        val my = (yTop + yBot) * 0.5f
        val pulse = if (lit) 0.90f + 0.10f * sin(time * 5.2f) else 1f
        drawRail(x, my, z, 0.30f, h + 0.12f, 0.30f, 0f, 0.28f, 0.20f, 0.12f, 0f)
        drawRail(
            x, my, z, 0.14f, h + 0.10f, 0.32f, 0f,
            if (lit) 2.6f * pulse else 0.52f,
            if (lit) 0.72f * pulse else 0.28f,
            if (lit) 0.16f * pulse else 0.12f,
            if (lit) 0.96f else 0.26f,
        )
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
        solidShader.setUniformf("u_pieceSeed", ((pieceIndex++ * 37) % 101) / 101f)
        railMesh.render(solidShader, GL20.GL_TRIANGLES)
    }

    private fun drawDraggableBlocks(sanctuary: IntroSanctuary, time: Float) {
        for (b in sanctuary.blocks) {
            if (!areaVisible[b.areaId]) continue
            val grabbed = b === sanctuary.grabbedBlock
            val lit = grabbed || b.onPlate
            val s = b.halfSize * 2f
            val glow = when {
                grabbed -> 0.95f
                b.onPlate -> 0.85f
                else -> 0.30f + 0.14f * sin(time * 2.8f + b.id * 1.7f)
            }
            // Sculpted chamfered rune cube with carved inset panels + glowing energy core bands
            drawMesh(runeCubeMesh, b.pos.x, b.pos.y, b.pos.z, s * 1.04f, s * 1.04f, s * 1.04f, 0f, 0f, 0f, 0.68f, 0.50f, 0.24f, 0f)
            drawBox(
                b.pos.x, b.pos.y, b.pos.z, s * 0.94f, 0.22f, s * 0.36f, 0f, 0f, 0f,
                if (lit) 2.5f else 1.7f, if (lit) 0.72f else 0.36f, if (lit) 0.18f else 0.10f, glow,
            )
            drawBox(
                b.pos.x, b.pos.y, b.pos.z, s * 0.36f, 0.20f, s * 0.94f, 0f, 0f, 0f,
                if (lit) 2.5f else 1.7f, if (lit) 0.72f else 0.36f, if (lit) 0.18f else 0.10f, glow,
            )
        }
    }

    private fun drawPlatforms(sanctuary: IntroSanctuary, time: Float) {
        for (p in sanctuary.platforms) {
            if (!areaVisible[p.areaId]) continue
            if (p.isElevator) {
                // Distinct Cargo / Cube Elevator with Sculpted octagonal hover deck & glowing cross
                val glow = if (p.poweredNow) 0.92f else (0.20f + 0.08f * sin(time * 2.2f))
                drawMesh(slabMesh, p.x, p.y, p.z, p.radius, p.thickness, p.radius, 0f, 0f, 0f, 0.72f, 0.62f, 0.48f, 0f)
                drawCyl(p.x, p.y + p.thickness * 0.32f, p.z, p.radius * 1.04f, 0.16f, 0f, 0.68f, 0.50f, 0.24f, 0f)
                // Glowing chevron/cross inlaid on elevator deck so players immediately recognize it as a Cube Lift!
                val cr = if (p.poweredNow) 2.4f else 1.4f
                val cg = if (p.poweredNow) 0.68f else 0.38f
                val cb = if (p.poweredNow) 0.16f else 0.10f
                drawBox(p.x, p.topY + 0.03f, p.z, p.radius * 1.35f, 0.06f, 0.26f, 0.785f, 0f, 0f, cr, cg, cb, glow)
                drawBox(p.x, p.topY + 0.03f, p.z, 0.26f, 0.06f, p.radius * 1.35f, 0.785f, 0f, 0f, cr, cg, cb, glow)
                // Glowing thruster crystal underneath when elevated
                if (p.reveal > 0.05f) {
                    drawMesh(crystalMesh, p.x, p.y - p.thickness * 0.85f, p.z, 0.95f, 0.85f, 0.95f, time * 1.6f, 0f, 0f, 2.4f, 0.42f, 0.10f, p.reveal)
                }
            } else {
                if (p.reveal <= 0.02f) continue
                val t = (p.reveal / 0.25f).coerceIn(0f, 1f)
                val sc = t * t * (3f - 2f * t)
                val glow = p.reveal * 0.85f
                drawMesh(slabMesh, p.x, p.y, p.z, p.radius * sc, p.thickness * sc, p.radius * sc, time * 0.22f + p.phase, 0f, 0f, 0.72f, 0.62f, 0.48f, 0f)
                drawCyl(p.x, p.y + p.thickness * 0.28f * sc, p.z, p.radius * 1.03f * sc, 0.14f * sc, -time * 0.4f + p.phase, 0.68f, 0.50f, 0.24f, glow * 0.22f)
                if (p.reveal > 0.08f) {
                    drawMesh(crystalMesh, p.x, p.y - p.thickness * 0.82f * sc, p.z, 0.78f * sc, 0.70f * sc, 0.78f * sc, time * 1.4f + p.phase, 0f, 0f, 2.2f, 0.48f, 0.12f, glow)
                }
            }
        }
    }

    private fun drawPylonTurret(py: PylonNode, time: Float) {
        val pos = py.pos
        val yaw = py.angle
        val lit = py.lit
        // Sculpted octagonal temple turret with stepped base, flared collar, tapered crown & twin fins
        drawMesh(turretMesh, pos.x, pos.y - 0.08f, pos.z, 1f, 1f, 1f, yaw, 0f, 0f, 0.68f, 0.50f, 0.24f, 0f)

        // Primary emitter barrel along `yaw`
        drawEmitterBarrel(pos, yaw, lit)

        if (py.isSplitter) {
            // 90° Dual-Output Splitter Prism: second emitter barrel at `yaw - HALF_PI` (matching `(step + 1) % 4`)!
            drawEmitterBarrel(pos, yaw - MathUtils.HALF_PI, lit)
            // Crown diamond prism distinguishing the Splitter from single pylons
            drawBox(
                pos.x, pos.y + 0.65f, pos.z, 0.56f, 0.56f, 0.56f,
                time * 1.4f, 0.78f, 0.78f,
                if (lit) 2.8f else 0.72f, if (lit) 0.82f else 0.34f, if (lit) 0.24f else 0.14f,
                if (lit) 1.0f else 0.28f,
            )
        }

        if (py.isBeacon) {
            // Grand Wing Beacon halo crown
            val bGlow = if (lit && py.unlocked) 0.95f else 0.22f
            drawCyl(pos.x, pos.y + 0.82f, pos.z, 0.96f, 0.18f, time * 0.8f, 0.56f, 0.38f, 0.18f, bGlow * 0.4f)
        }

        // Crimson lock chains if this pylon starts locked and hasn't been unchained yet!
        if (!py.unlocked) {
            for (k in 0..3) {
                val a = k * MathUtils.HALF_PI + 0.4f + time * 0.4f
                drawBox(pos.x + cos(a) * 1.05f, pos.y + 0.10f, pos.z + sin(a) * 1.05f, 0.18f, 1.35f, 0.18f, -a, 0.22f, 0f, 1.85f, 0.14f, 0.05f, 0.88f)
            }
        }
    }

    private fun drawEmitterBarrel(pos: Vector3, yaw: Float, lit: Boolean) {
        val fx = sin(yaw)
        val fz = cos(yaw)
        drawBox(pos.x + fx * 0.58f, pos.y, pos.z + fz * 0.58f, 0.52f, 0.52f, 1.10f, yaw, 0f, 0f, 0.44f, 0.30f, 0.16f, 0f)
        drawBox(
            pos.x + fx * 1.12f, pos.y, pos.z + fz * 1.12f, 0.38f, 0.38f, 0.32f, yaw, 0f, 0f,
            if (lit) 2.7f else 0.55f, if (lit) 0.34f else 0.14f, if (lit) 0.08f else 0.10f, if (lit) 1f else 0.15f,
        )
    }

    private fun drawRelayCrystal(pos: Vector3, lit: Boolean, isLock: Boolean, time: Float) {
        drawBox(pos.x, pos.y - 0.50f, pos.z, 1.05f, 0.36f, 1.05f, 0f, 0f, 0f, 0.68f, 0.50f, 0.24f, 0f)
        val r = if (lit) 2.8f else if (isLock) 1.55f else 0.42f
        val g = if (lit) 0.72f else if (isLock) 0.22f else 0.34f
        val b = if (lit) 0.18f else if (isLock) 0.10f else 0.28f
        val em = if (lit) 1.0f else if (isLock) 0.48f else 0f
        // Sculpted faceted hexagonal bipyramid crystal
        drawMesh(crystalMesh, pos.x, pos.y + 0.08f + sin(time * 2.2f) * 0.06f, pos.z, 1.05f, 1.05f, 1.05f, time * 1.1f, 0f, 0f, r, g, b, em)
    }

    /** Renders both 2-Ring (Hub) and 3-Ring (West Foundry Astrolabe) giant meshed cogwheels at arbitrary `gear.yaw`! */
    private fun drawGearAssembly(gear: GearAssembly, time: Float) {
        val cx = gear.center.x
        val cy = gear.center.y
        val cz = gear.center.z
        val yaw = gear.yaw
        val cosY = cos(yaw)
        val sinY = sin(yaw)

        // Helper mapping wheel-plane local (lx, ly, lz) -> world
        fun drawWheelBox(
            lx: Float, ly: Float, lz: Float,
            sx: Float, sy: Float, sz: Float,
            rollZ: Float,
            r: Float, g: Float, b: Float, em: Float,
        ) {
            val wx = cx + lx * cosY + lz * sinY
            val wy = cy + ly
            val wz = cz - lx * sinY + lz * cosY
            drawBox(wx, wy, wz, sx, sy, sz, yaw, 0f, rollZ, r, g, b, em)
        }

        // Main horizontal bronze axle & central hub
        drawWheelBox(0f, 0f, 0f, 14.2f, 0.66f, 0.66f, 0f, 0.30f, 0.21f, 0.13f, 0f)
        drawWheelBox(0f, 0f, 0f, 1.45f, 1.45f, 1.65f, gear.angles.last(), 0.44f, 0.29f, 0.15f, 0f)

        // Fixed 12-o'clock Target Alignment Sight directly above the top aperture so the goal position is unmistakable!
        val topR = gear.radii[0] + 1.45f
        val allAligned = gear.aligned
        val targetGlow = if (allAligned) 1.0f else (0.76f + 0.20f * sin(time * 4.2f))
        drawWheelBox(0f, topR + 0.35f, 0f, 1.15f, 0.42f, 1.35f, 0f, 0.42f, 0.28f, 0.12f, 0f)
        drawWheelBox(0f, topR - 0.18f, 0f, 0.38f, 1.05f, 1.48f, 0f, 2.75f, 1.42f, 0.12f, targetGlow)

        for (ring in 0 until gear.ringCount) {
            val rot = gear.angles[ring]
            val rimR = gear.radii[ring]
            val segs = when (ring) {
                0 -> 12
                1 -> 10
                else -> 8
            }
            val thickness = 0.78f + ring * 0.24f
            val isOuter = ring == 0
            val aligned = gear.steps[ring] == 0

            // High-contrast color-coded aperture & body material per ring:
            // Ring 0 (Outer): Dark Obsidian Slate + Bright Cyan-Teal notch
            // Ring 1 (Mid):   Burnished Bronze-Gold + Bright Solar Amber notch
            // Ring 2 (Inner): Pale Ivory Stone + Vivid Crimson-Ruby notch
            val notchR = if (aligned) 2.85f else when (ring) { 0 -> 0.22f; 1 -> 2.85f; else -> 2.95f }
            val notchG = if (aligned) 1.52f else when (ring) { 0 -> 2.35f; 1 -> 1.80f; else -> 0.24f }
            val notchB = if (aligned) 0.14f else when (ring) { 0 -> 2.60f; 1 -> 0.18f; else -> 0.28f }

            val bodyR = when (ring) { 0 -> 0.11f; 1 -> 0.54f; else -> 0.80f }
            val bodyG = when (ring) { 0 -> 0.12f; 1 -> 0.38f; else -> 0.74f }
            val bodyB = when (ring) { 0 -> 0.15f; 1 -> 0.17f; else -> 0.62f }

            for (i in 0 until segs) {
                val a = i * (MathUtils.PI2 / segs) + rot
                val sx = sin(a)
                val sy = cos(a)
                if (i == 0) {
                    val spread = 0.18f + ring * 0.04f
                    val aL = a - spread
                    val aR = a + spread
                    val glow = if (aligned) 1.0f else (0.78f + 0.20f * sin(time * (3.4f + ring * 0.6f) + ring))
                    val rMark = if (isOuter) rimR + 0.34f else rimR
                    drawWheelBox(sin(aL) * rMark, cos(aL) * rMark, 0f, 0.42f, 1.20f, thickness + 0.36f, -aL, notchR, notchG, notchB, glow)
                    drawWheelBox(sin(aR) * rMark, cos(aR) * rMark, 0f, 0.42f, 1.20f, thickness + 0.36f, -aR, notchR, notchG, notchB, glow)
                    // Bright center keystone bridging the aperture sides so the notch pops from afar!
                    drawWheelBox(sx * (rimR - 0.10f), sy * (rimR - 0.10f), 0f, 0.36f, 0.62f, thickness + 0.42f, -a, notchR, notchG, notchB, glow)
                    continue
                }
                if (isOuter) {
                    drawWheelBox(sx * (rimR + 0.78f), sy * (rimR + 0.78f), 0f, 0.84f, 0.86f, 0.84f, -a, 0.16f, 0.18f, 0.22f, 0f)
                }
                val segW = (MathUtils.PI2 * rimR / segs) * 0.90f
                drawWheelBox(sx * rimR, sy * rimR, 0f, segW, 0.86f, thickness, -a, bodyR, bodyG, bodyB, 0f)
            }
        }
    }

    private fun drawAxleCrank(
        pos: Vector3,
        spinYaw: Float,
        locked: Boolean,
        highlight: Boolean,
        deltas: IntArray,
        time: Float,
    ) {
        val pulse = if (highlight) 0.68f + 0.28f * sin(time * 4.5f) else 0.22f
        // Sculpted temple capstan wheel crank
        drawMesh(crankMesh, pos.x, pos.y - 0.04f, pos.z, 1.02f, 1.02f, 1.02f, spinYaw, 0f, 0f, 0.68f, 0.50f, 0.24f, 0f)

        if (locked) {
            for (k in 0..3) {
                val a = k * MathUtils.HALF_PI + 0.4f
                drawBox(pos.x + cos(a) * 0.85f, pos.y + 0.22f, pos.z + sin(a) * 0.85f, 0.18f, 1.25f, 0.18f, -a, 0.25f, 0f, 1.8f, 0.14f, 0.05f, 0.85f)
            }
        } else {
            // High-contrast color-coded ring pips matching each ring's aperture color (Cyan / Solar Gold / Ruby)!
            var pipY = pos.y + 0.56f
            for (r in deltas.indices) {
                if (deltas[r] == 0) continue
                val cr = when (r) { 0 -> 0.22f; 1 -> 2.85f; else -> 2.95f }
                val cg = when (r) { 0 -> 2.35f; 1 -> 1.80f; else -> 0.24f }
                val cb = when (r) { 0 -> 2.60f; 1 -> 0.18f; else -> 0.28f }
                drawBox(pos.x, pipY, pos.z, 0.42f, 0.24f, 0.42f, time * 1.4f + r, 0f, 0f, cr, cg, cb, pulse.coerceAtLeast(0.75f))
                pipY += 0.32f
            }
        }
    }

    private fun drawPlantedBlade(sanctuary: IntroSanctuary, time: Float) {
        val b = sanctuary.bladePos
        val aPos = sanctuary.altarPos
        // Sculpted 3-tier octagonal Relic Sword Altar Pedestal rising cleanly from the central dais!
        drawMesh(altarMesh, aPos.x, b.y - 0.06f, aPos.z, 0.72f, 0.68f, 0.72f, 0f, 0f, 0f, 0.68f, 0.56f, 0.38f, 0f)

        val lit = sanctuary.altarUnsealed
        val pullLift = sanctuary.bladePullOffset
        val hover = if (lit && pullLift <= 0.001f) 0.12f + sin(time * 2.8f) * 0.06f else pullLift
        // Sculpted ancient broadsword planted point-down into the altar stone!
        drawMesh(
            swordMesh,
            b.x, b.y + 1.48f + hover, b.z,
            1.18f, 1.18f, 1.18f,
            0f, MathUtils.PI, 0f,
            if (lit) 2.4f else 0.72f, if (lit) 0.86f else 0.54f, if (lit) 0.30f else 0.28f,
            if (lit) 0.88f else 0.14f,
        )

        // Seal 1 (Outer amber bars): broken by Area 1 (East Solar Colonnade)!
        if (!sanctuary.eastWingSolved) {
            for (k in 0..3) {
                val a = time * 0.45f + k * MathUtils.HALF_PI
                drawBox(b.x + cos(a) * 2.05f, b.y + 1.45f, b.z + sin(a) * 2.05f, 0.22f, 1.55f, 0.22f, -a, 0.18f, 0f, 2.1f, 0.52f, 0.10f, 0.74f)
            }
        }
        // Seal 2 (Middle crimson bars): broken by Area 2 (West Clockwork Foundry)!
        if (!sanctuary.westWingSolved) {
            for (k in 0..3) {
                val a = -time * 0.65f + k * MathUtils.HALF_PI + 0.40f
                drawBox(b.x + cos(a) * 1.48f, b.y + 1.10f, b.z + sin(a) * 1.48f, 0.20f, 1.20f, 0.20f, -a, -0.16f, 0f, 1.95f, 0.18f, 0.06f, 0.78f)
            }
        }
        // Seal 3 (Inner gold-crimson ring): broken by Area 3 (North Sun Observatory)!
        if (!sanctuary.northWingSolved) {
            for (k in 0..3) {
                val a = time * 0.90f + k * MathUtils.HALF_PI + 0.78f
                drawBox(b.x + cos(a) * 0.96f, b.y + 0.72f, b.z + sin(a) * 0.96f, 0.18f, 0.90f, 0.18f, -a, 0.14f, 0f, 2.3f, 0.34f, 0.08f, 0.82f)
            }
        }
        // Seal 4 (Upper Core Crown Cage): broken by Hub Convergence Beam through the aligned Twin Cogwheel!
        if (!sanctuary.solarSealOpen) {
            for (k in 0..3) {
                val a = -time * 1.1f + k * MathUtils.HALF_PI
                drawBox(b.x + cos(a) * 1.12f, b.y + 2.45f, b.z + sin(a) * 1.12f, 0.16f, 0.85f, 0.16f, -a, 0.25f, 0f, 2.4f, 0.14f, 0.05f, 0.84f)
            }
        }
    }

    private fun drawWeakPointCore(pos: Vector3, scale: Float, pulseBoost: Float, time: Float) {
        val pulse = 0.85f + 0.25f * sin(time * 3.8f) + pulseBoost * 0.55f
        val s = 0.88f * scale
        drawMesh(
            crystalMesh, pos.x, pos.y, pos.z,
            s * 0.92f, s * 1.28f, s * 0.92f,
            time * 1.15f, 0.28f * sin(time * 1.3f), 0.22f,
            2.6f * pulse, 0.28f * pulse, 0.06f * pulse, 1.0f,
        )
        // Sculpted bronze Astrolabe Core Cradle orbiting the levitating Weak-Point Core!
        drawMesh(
            coreCradleMesh, pos.x, pos.y, pos.z,
            s * 0.92f, s * 0.92f, s * 0.92f,
            time * 0.85f, sin(time * 0.7f) * 0.14f, cos(time * 0.6f) * 0.14f,
            0.66f, 0.48f, 0.22f, 0.22f,
        )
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

        // 1. Translucent Glowing Amber-Gold Solar Magnifier Glass Discs + Incoming Storm Sun Shafts!
        for (src in sanctuary.sources) {
            if (!areaVisible[src.areaId]) continue
            val sp = src.pos
            val ringY = sp.y + 0.36f
            val rotDeg = (IntroSanctuary.stepToYaw(src.dirStep) - MathUtils.HALF_PI) * MathUtils.radiansToDegrees
            model.idt().translate(sp.x, ringY, sp.z).rotate(Vector3.Y, rotDeg).rotate(Vector3.Z, 79.7f).scale(0.86f, 0.07f, 0.86f)
            beamShader.setUniformMatrix("u_model", model)
            beamShader.setUniformf("u_color", 1.75f, 1.18f, 0.46f, 0.58f)
            beamShader.setUniformf("u_fadeTail", 0f)
            cylMesh.render(beamShader, GL20.GL_TRIANGLES)

            sunInEnd.set(sp.x, ringY, sp.z)
            sunInStart.set(sunInEnd).mulAdd(Atmosphere.lightDir, 26f)
            drawBeamCylinder(sunInStart, sunInEnd, coreR = 0.68f, auraR = 1.32f, r = 1.45f, g = 1.05f, b = 0.48f, alpha = 0.16f, fadeTail = 1f, invertFade = true)
        }

        // 2. All Active Focused Solar Conduit Beams + Grand Wing Convergence Sky-Beams!
        for (b in sanctuary.beams) {
            if (!b.active) continue
            val coreR = if (b.grand) 0.19f else 0.11f
            val auraR = if (b.grand) 0.54f else 0.30f
            drawBeamCylinder(
                b.start, b.end,
                coreR = coreR, auraR = auraR,
                r = if (b.grand) 3.1f else 2.8f,
                g = if (b.grand) 0.78f else 0.62f,
                b = if (b.grand) 0.24f else 0.18f,
                alpha = if (b.grand) 0.96f else 0.90f,
                fadeTail = if (b.fadesOut) 1f else 0f,
                invertFade = false,
            )
        }

        // 3. Focal glares on Sun-Magnifiers + Spark flares on all blocked shutters & cogwheels!
        camRight.set(camera.direction).crs(camera.up).nor()
        camUp.set(camRight).crs(camera.direction).nor()
        flareShader.bind()
        flareShader.setUniformMatrix("u_projView", camera.combined)
        flareShader.setUniformf("u_camRight", camRight)
        flareShader.setUniformf("u_camUp", camUp)
        flareShader.setUniformf("u_time", time)

        for (src in sanctuary.sources) {
            if (!areaVisible[src.areaId]) continue
            val sp = src.pos
            val dx = IntroSanctuary.stepDirX(src.dirStep)
            val dz = IntroSanctuary.stepDirZ(src.dirStep)
            flareShader.setUniformf("u_center", sp.x + dx * 0.55f, sp.y, sp.z + dz * 0.55f)
            flareShader.setUniformf("u_size", 2.3f + sin(time * 4.5f) * 0.22f)
            flareShader.setUniformf("u_intensity", 0.95f)
            flareQuad.render(flareShader, GL20.GL_TRIANGLES)
        }

        for (pt in sanctuary.activeSparkPoints) {
            flareShader.setUniformf("u_center", pt)
            flareShader.setUniformf("u_size", 2.3f + sin(time * 17f) * 0.32f)
            flareShader.setUniformf("u_intensity", 1.12f)
            flareQuad.render(flareShader, GL20.GL_TRIANGLES)
        }

        // Warm flickering flame glow halos above the Sanctuary Hub braziers!
        if (areaVisible[IntroSanctuary.AREA_HUB]) {
            val cx = sanctuary.altarPos.x
            val cz = sanctuary.altarPos.z
            val offsets = arrayOf(-6.2f to 5.6f, 6.2f to 5.6f, -6.4f to -5.2f, 6.4f to -5.2f)
            for ((idx, off) in offsets.withIndex()) {
                val bx = cx + off.first
                val bz = cz + off.second
                val by = Terrain.height(bx, bz) + 1.35f
                val flick = 0.85f + 0.15f * sin(time * 11f + idx * 1.9f)
                flareShader.setUniformf("u_center", bx, by, bz)
                flareShader.setUniformf("u_size", 2.1f * flick)
                flareShader.setUniformf("u_intensity", 0.78f * flick)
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
        solidShader.setUniformf("u_pieceSeed", ((pieceIndex++ * 37) % 101) / 101f)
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
        val sh = shadowShader
        if (sh != null) {
            sh.setUniformMatrix("u_model", model)
            cylMesh.render(sh, GL20.GL_TRIANGLES)
            return
        }
        solidShader.setUniformMatrix("u_model", model)
        solidShader.setUniformf("u_color", r, g, b)
        solidShader.setUniformf("u_emissive", emissive)
        solidShader.setUniformf("u_pieceSeed", ((pieceIndex++ * 37) % 101) / 101f)
        cylMesh.render(solidShader, GL20.GL_TRIANGLES)
    }

    override fun dispose() {
        boxMesh.dispose()
        railMesh.dispose()
        cylMesh.dispose()
        pillarMesh.dispose()
        runeCubeMesh.dispose()
        magnifierMesh.dispose()
        turretMesh.dispose()
        crankMesh.dispose()
        plateMesh.dispose()
        crystalMesh.dispose()
        swordMesh.dispose()
        shutterMesh.dispose()
        slabMesh.dispose()
        altarMesh.dispose()
        coreCradleMesh.dispose()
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
out vec3 v_local;
out vec3 v_localN;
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
    vec3 modelScale = max(vec3(length(u_model[0].xyz), length(u_model[1].xyz), length(u_model[2].xyz)), vec3(0.0001));
    mat3 rotOnly = mat3(u_model[0].xyz / modelScale.x, u_model[1].xyz / modelScale.y, u_model[2].xyz / modelScale.z);
    vec3 localN = normalize(a_normal / modelScale);
    vec3 n = normalize(rotOnly * localN);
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
    v_local = a_position * modelScale;
    v_localN = localN;
    v_normal = n;
    gl_Position = u_projView * baseWorld;
}
"""

        val SOLID_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in vec3 v_local;
in vec3 v_localN;
in float v_flightGlow;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
uniform vec3 u_color;
uniform float u_emissive;
out vec4 fragColor;

${Terrain.GLSL_HEIGHT}
${Atmosphere.GLSL_FOG}
${Atmosphere.GLSL_PBR}
${ShadowMapper.GLSL_SHADOW_SAMPLE}

float sHash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

vec2 sHash2(vec2 p) {
    return fract(sin(vec2(dot(p, vec2(127.1, 311.7)), dot(p, vec2(269.5, 183.3)))) * 43758.5453);
}

float sNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(sHash(i), sHash(i + vec2(1.0, 0.0)), f.x),
        mix(sHash(i + vec2(0.0, 1.0)), sHash(i + vec2(1.0, 1.0)), f.x),
        f.y
    );
}

// Fast 2D Voronoi returning vec2(borderDistance, cellId) for organic temple flagstones.
vec2 voronoiStone(vec2 p) {
    vec2 n = floor(p);
    vec2 f = fract(p);
    float d1 = 8.0;
    float d2 = 8.0;
    float id = 0.0;
    for (int j = -1; j <= 1; j++) {
        for (int i = -1; i <= 1; i++) {
            vec2 g = vec2(float(i), float(j));
            vec2 o = sHash2(n + g) * 0.78 + 0.11;
            vec2 r = g + o - f;
            float d = dot(r, r);
            if (d < d1) {
                d2 = d1;
                d1 = d;
                id = sHash(n + g);
            } else if (d < d2) {
                d2 = d;
            }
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

    // Detect warm burnished-bronze/gold trim (r-b ~ 0.44, r-g < 0.28) without catching terracotta-red cloth banners!
    float bronzeMask = smoothstep(0.30, 0.40, u_color.r - u_color.b) * (1.0 - smoothstep(0.24, 0.34, u_color.r - u_color.g));
    bool isFloor = abs(normalize(v_localN).y) > 0.6;

    // Sample in object-local meter space so moving elevators, shutters, gears & dragged cubes never swim!
    vec2 uv = isFloor ? v_local.xz * 0.36 : vec2((v_local.x + v_local.z) * 0.34, v_local.y * 0.52);
    float broad = sNoise(uv * 1.4);
    float softGrain = sNoise(uv * 3.8 + vec2(3.1, -1.9));

    float mortar;
    float blockTone;
    if (isFloor && bronzeMask < 0.5) {
        vec2 vor = voronoiStone(v_local.xz * 0.36 + vec2(broad - 0.5) * 0.10);
        mortar = smoothstep(0.018, 0.068, vor.x);
        blockTone = 0.92 + 0.14 * vor.y;
    } else {
        vec2 courseUv = uv;
        courseUv.x += mod(floor(courseUv.y), 2.0) * 0.5;
        vec2 cf = fract(courseUv);
        mortar = smoothstep(0.020, 0.065, min(min(cf.x, 1.0 - cf.x), min(cf.y, 1.0 - cf.y)));
        blockTone = 0.94 + 0.10 * sHash(floor(courseUv));
    }

    // Crisp chiseled relief normal map + deep carved stone mortar & warm ground-contact AO!
    float bumpH = mix(mortar * 0.72 + softGrain * 0.28, softGrain, bronzeMask);
    float bumpStrength = mix(0.28, 0.10, bronzeMask) * detailFade;
    vec3 n = perturbNormal(v_world, geomN, bumpH, bumpStrength);

    float shadow = sampleShadow(v_world, geomN, u_lightDir);

    // Lift medium-dark grey masonry to warm sandstone while preserving intentional dark obsidian/wood (u_color.r < 0.14)!
    float liftMask = smoothstep(0.14, 0.18, u_color.r) * (1.0 - smoothstep(0.22, 0.45, u_color.r)) * (1.0 - clamp(u_emissive, 0.0, 1.0));
    vec3 stoneCol = mix(u_color, vec3(0.74, 0.64, 0.50), liftMask);
    float patina = smoothstep(0.58, 0.86, broad * 0.65 + softGrain * 0.35) * 0.42;
    vec3 bronzeCol = mix(max(u_color, vec3(0.68, 0.50, 0.24)), vec3(0.24, 0.56, 0.52), patina);

    float stoneMod = mix(1.0, blockTone * (0.92 + 0.14 * broad) * (0.68 + 0.32 * mortar), detailFade);
    vec3 albedo = mix(stoneCol * stoneMod, bronzeCol * (0.94 + 0.12 * softGrain), bronzeMask);
    float groundContactAO = mix(0.58, 1.0, smoothstep(-0.10, 0.75, v_world.y - terrainHeight(v_world.xz)));
    float ao = mix(mix(0.66, 1.0, mortar), 1.0, bronzeMask) * groundContactAO;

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
        float taper = mix(1.0, 0.24, smoothstep(0.20, 1.0, tAlong));
        p.x *= taper;
        p.z *= taper;
    } else if (u_fadeTail < -0.5) {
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
