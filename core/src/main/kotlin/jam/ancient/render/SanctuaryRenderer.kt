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
    private val areaVisible = BooleanArray(4) { true }
    private var pieceIndex = 0
    private var shadowShader: ShaderProgram? = null

    fun renderShadow(
        shadow: ShadowMapper,
        sanctuary: IntroSanctuary,
        colossus: Colossus,
        time: Float,
        focus: Vector3,
    ) {
        // Only cast masonry shadows while the sanctuary is standing (not mid-assembly flight).
        if (colossus.assembly > 0.02f) return
        for (a in sanctuary.areas) {
            val dx = a.centerX - focus.x
            val dz = a.centerZ - focus.z
            areaVisible[a.id] = dx * dx + dz * dz < 88f * 88f
        }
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

        // 11. Translucent Solar Magnifier Glass Lenses, Incoming Sun Shafts & Solar Beams (including Grand Wing Beams!)
        if (!sanctuary.bladePulled && asm < 0.05f) {
            renderBeamsAndGlass(camera, sanctuary, time)
        }
    }

    private fun drawAllMasonry(sanctuary: IntroSanctuary, time: Float) {
        // 1. Solid masonry plinths, ziggurat terraces, colonnade walls & courtyard pavements
        for (ab in sanctuary.areaBoxes) {
            if (!areaVisible[ab.areaId]) continue
            val s = ab.box
            if (ab.drawCap && s.hx >= 1.0f && s.hy >= 0.6f) {
                // Seat the bronze cap solidly onto the top of the stone body with slight overlap so
                // there is never a gap at the beveled corners and the stone never pokes through the top.
                val capH = 0.22f
                val seat = 0.06f
                val bodyH = (s.hy * 2f - capH + seat).coerceAtLeast(0.1f)
                drawBox(s.cx, s.cy - (capH - seat) * 0.5f, s.cz, s.hx * 2f, bodyH, s.hz * 2f, s.yaw, 0f, 0f, 0.24f, 0.22f, 0.20f, 0f)
                drawBox(
                    s.cx, s.cy + s.hy - capH * 0.5f, s.cz,
                    s.hx * 2.05f, capH, s.hz * 2.05f,
                    s.yaw, 0f, 0f,
                    0.34f, 0.24f, 0.14f, 0f,
                )
            } else {
                drawBox(s.cx, s.cy, s.cz, s.hx * 2f, s.hy * 2f, s.hz * 2f, s.yaw, 0f, 0f, 0.24f, 0.22f, 0.20f, 0f)
            }
        }

        // 2. Desert Bronze Conduit Causeways leading from Central Hub to East, West, and North Precincts
        drawCauseways(sanctuary)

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
            val segs = 8
            val dx = b.x - a.x
            val dz = b.z - a.z
            val yaw = kotlin.math.atan2(dx, dz)
            val totalLen = hypot(dx.toDouble(), dz.toDouble()).toFloat()
            val segLen = totalLen / segs
            for (k in 0 until segs) {
                val f = (k + 0.5f) / segs
                val cx = MathUtils.lerp(a.x, b.x, f)
                val cz = MathUtils.lerp(a.z, b.z, f)
                val cy = Terrain.height(cx, cz) + 0.08f
                // Weathered stone waymarker flagstone + glowing central bronze conduit strip
                drawBox(cx, cy - 0.02f, cz, 2.6f, 0.16f, segLen * 0.72f, yaw, 0f, 0f, 0.24f, 0.22f, 0.19f, 0f)
                drawBox(
                    cx, cy + 0.07f, cz, 0.34f, 0.10f, segLen * 0.86f, yaw, 0f, 0f,
                    if (solved) 2.5f else 0.50f,
                    if (solved) 0.68f else 0.30f,
                    if (solved) 0.16f else 0.14f,
                    if (solved) 0.92f else 0.18f,
                )
            }
        }
    }

    private fun drawSunMagnifierFrame(src: SunSource, lit: Boolean) {
        val pos = src.pos
        val dirYaw = IntroSanctuary.stepToYaw(src.dirStep)
        // Rotate local East-facing (+X) magnifier ring to match dirStep
        val rotY = dirYaw - MathUtils.HALF_PI
        val cosY = cos(rotY)
        val sinY = sin(rotY)
        fun toWorldX(lx: Float, lz: Float) = pos.x + lx * cosY + lz * sinY
        fun toWorldZ(lx: Float, lz: Float) = pos.z - lx * sinY + lz * cosY

        // Forked bronze mounting arms
        drawBox(toWorldX(0f, -1.15f), pos.y - 0.85f, toWorldZ(0f, -1.15f), 0.32f, 1.35f, 0.32f, rotY, 0.25f, 0f, 0.44f, 0.30f, 0.16f, 0f)
        drawBox(toWorldX(0f, 1.15f), pos.y - 0.85f, toWorldZ(0f, 1.15f), 0.32f, 1.35f, 0.32f, rotY, -0.25f, 0f, 0.44f, 0.30f, 0.16f, 0f)

        val ringR = 1.28f
        val segs = 12
        for (i in 0 until segs) {
            val a = i * (MathUtils.PI2 / segs)
            val ly = cos(a) * ringR
            val lz = sin(a) * ringR
            val lx = -ly * 0.22f
            drawBox(toWorldX(lx, lz), pos.y + ly * 0.97f, toWorldZ(lx, lz), 0.26f, 0.24f, 0.72f, rotY, a, -0.22f, 0.48f, 0.33f, 0.16f, 0f)
        }
        val fGlow = if (lit) 1.0f else 0.1f
        drawBox(
            toWorldX(0.92f, 0f), pos.y, toWorldZ(0.92f, 0f),
            0.18f, 0.56f, 0.56f, rotY, 0.78f, 0f,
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
            val capH = 0.30f
            val bodyH = (h - capH).coerceAtLeast(0.1f)
            drawBox(p.x, y - capH * 0.5f, p.z, w, bodyH, d, 0f, 0f, 0f, 0.20f, 0.19f, 0.18f, 0f)
            drawBox(p.x, y + h * 0.5f - capH * 0.5f, p.z, w + 0.14f, capH, d + 0.14f, 0f, 0f, 0f, 0.44f, 0.30f, 0.15f, 0f)
            val anyPressed = sh.requiredPlateIds.any { sanctuary.plates[it].pressed }
            val allPressed = sh.requiredPlateIds.all { sanctuary.plates[it].pressed }
            val runeGlow = when {
                allPressed -> 0.95f
                anyPressed -> 0.52f
                else -> 0.12f
            }
            drawBox(p.x, y + 0.35f, p.z, w + 0.10f, 0.42f, d * 0.34f, 0f, 0f, 0f, 2.2f, 0.58f, 0.14f, runeGlow)
        }
    }

    private fun drawPressurePlates(sanctuary: IntroSanctuary, time: Float) {
        for (pl in sanctuary.plates) {
            if (!areaVisible[pl.areaId]) continue
            val press = pl.pressAmount
            val glow = if (pl.pressed) 0.92f else (0.14f + 0.08f * sin(time * 2.5f + pl.id))
            drawCyl(pl.x, pl.baseY - 0.14f, pl.z, pl.radius + 0.24f, 0.30f, 0f, 0.38f, 0.26f, 0.14f, 0f)
            val padY = pl.baseY + 0.06f - press * 0.14f
            drawCyl(pl.x, padY, pl.z, pl.radius * 0.88f, 0.20f, 0f, 0.24f, 0.22f, 0.20f, 0f)
            val cr = if (pl.pressed) 2.5f else 1.2f
            val cg = if (pl.pressed) 0.72f else 0.28f
            val cb = if (pl.pressed) 0.16f else 0.08f
            drawBox(pl.x, padY + 0.11f, pl.z, pl.radius * 1.15f, 0.06f, 0.24f, 0f, 0f, 0f, cr, cg, cb, glow)
            drawBox(pl.x, padY + 0.11f, pl.z, 0.24f, 0.06f, pl.radius * 1.15f, 0f, 0f, 0f, cr, cg, cb, glow)

            // Glowing conduit line visually wiring each Pressure Plate straight to its target Shutter!
            val segs = 6
            val dx = pl.conduitTarget.x - pl.x
            val dz = pl.conduitTarget.z - pl.z
            val yaw = kotlin.math.atan2(dx, dz)
            val segLen = hypot(dx.toDouble(), dz.toDouble()).toFloat() / segs
            for (k in 0 until segs) {
                val f = (k + 0.5f) / segs
                val cx = MathUtils.lerp(pl.x, pl.conduitTarget.x, f)
                val cz = MathUtils.lerp(pl.z, pl.conduitTarget.z, f)
                val cy = MathUtils.lerp(pl.baseY, pl.conduitTarget.y, f) + 0.04f
                drawBox(
                    cx, cy, cz, 0.24f, 0.10f, segLen * 0.84f, yaw, 0f, 0f,
                    if (pl.pressed) 2.4f else 0.42f,
                    if (pl.pressed) 0.62f else 0.26f,
                    if (pl.pressed) 0.14f else 0.14f,
                    if (pl.pressed) 0.95f else 0.14f,
                )
            }
        }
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
            val capH = 0.22f
            val bodyH = (s - capH * 2f).coerceAtLeast(0.1f)
            drawBox(b.pos.x, b.pos.y, b.pos.z, s, bodyH, s, 0f, 0f, 0f, 0.21f, 0.20f, 0.20f, 0f)
            drawBox(b.pos.x, b.pos.y + b.halfSize - capH * 0.5f, b.pos.z, s * 1.06f, capH, s * 1.06f, 0f, 0f, 0f, 0.46f, 0.31f, 0.16f, 0f)
            drawBox(b.pos.x, b.pos.y - b.halfSize + capH * 0.5f, b.pos.z, s * 1.06f, capH, s * 1.06f, 0f, 0f, 0f, 0.46f, 0.31f, 0.16f, 0f)
            drawBox(
                b.pos.x, b.pos.y, b.pos.z, s * 1.04f, 0.24f, s * 0.42f, 0f, 0f, 0f,
                if (lit) 2.5f else 1.7f, if (lit) 0.72f else 0.36f, if (lit) 0.18f else 0.10f, glow,
            )
            drawBox(
                b.pos.x, b.pos.y, b.pos.z, s * 0.42f, 0.22f, s * 1.04f, 0f, 0f, 0f,
                if (lit) 2.5f else 1.7f, if (lit) 0.72f else 0.36f, if (lit) 0.18f else 0.10f, glow,
            )
        }
    }

    private fun drawPlatforms(sanctuary: IntroSanctuary, time: Float) {
        for (p in sanctuary.platforms) {
            if (!areaVisible[p.areaId]) continue
            if (p.isElevator) {
                // Distinct Cargo / Cube Elevator with heavy bronze rim & 4 glowing lift brackets!
                val glow = if (p.poweredNow) 0.92f else (0.20f + 0.08f * sin(time * 2.2f))
                drawCyl(p.x, p.y, p.z, p.radius, p.thickness, 0f, 0.25f, 0.23f, 0.21f, 0f)
                drawCyl(p.x, p.y + p.thickness * 0.35f, p.z, p.radius * 1.04f, 0.18f, 0f, 0.48f, 0.32f, 0.16f, 0f)
                // Glowing chevron/cross inlaid on elevator deck so players immediately recognize it as a Cube Lift!
                val cr = if (p.poweredNow) 2.4f else 1.4f
                val cg = if (p.poweredNow) 0.68f else 0.38f
                val cb = if (p.poweredNow) 0.16f else 0.10f
                drawBox(p.x, p.topY + 0.03f, p.z, p.radius * 1.35f, 0.06f, 0.26f, 0.785f, 0f, 0f, cr, cg, cb, glow)
                drawBox(p.x, p.topY + 0.03f, p.z, 0.26f, 0.06f, p.radius * 1.35f, 0.785f, 0f, 0f, cr, cg, cb, glow)
                // Glowing thruster crystal underneath when elevated
                if (p.reveal > 0.05f) {
                    drawBox(p.x, p.y - p.thickness * 0.75f, p.z, 0.72f, 0.72f, 0.72f, time * 1.6f, 0.5f, 0.5f, 2.4f, 0.42f, 0.10f, p.reveal)
                }
            } else {
                if (p.reveal <= 0.02f) continue
                val t = (p.reveal / 0.25f).coerceIn(0f, 1f)
                val sc = t * t * (3f - 2f * t)
                val glow = p.reveal * 0.85f
                drawCyl(p.x, p.y, p.z, p.radius * sc, p.thickness * sc, time * 0.22f + p.phase, 0.23f, 0.21f, 0.20f, 0f)
                drawCyl(p.x, p.y - p.thickness * 0.42f * sc, p.z, p.radius * 0.82f * sc, 0.20f * sc, -time * 0.4f + p.phase, 0.42f, 0.28f, 0.16f, glow * 0.25f)
                if (p.reveal > 0.08f) {
                    drawBox(p.x, p.y - p.thickness * 0.72f * sc, p.z, 0.55f * sc, 0.55f * sc, 0.55f * sc, time * 1.4f + p.phase, 0.5f, 0.5f, 2.2f, 0.28f, 0.08f, glow)
                }
            }
        }
    }

    private fun drawPylonTurret(py: PylonNode, time: Float) {
        val pos = py.pos
        val yaw = py.angle
        val lit = py.lit
        drawCyl(pos.x, pos.y - 0.15f, pos.z, 0.78f, 0.95f, yaw, 0.36f, 0.25f, 0.14f, 0f)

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
        } else {
            val fx = sin(yaw)
            val fz = cos(yaw)
            drawBox(pos.x - fz * 0.65f, pos.y, pos.z + fx * 0.65f, 0.22f, 0.75f, 0.45f, yaw, 0f, 0f, 0.22f, 0.20f, 0.20f, 0f)
            drawBox(pos.x + fz * 0.65f, pos.y, pos.z - fx * 0.65f, 0.22f, 0.75f, 0.45f, yaw, 0f, 0f, 0.22f, 0.20f, 0.20f, 0f)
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
        drawBox(pos.x, pos.y - 0.45f, pos.z, 1.1f, 0.45f, 1.1f, 0f, 0f, 0f, 0.36f, 0.24f, 0.14f, 0f)
        val r = if (lit) 2.8f else if (isLock) 1.35f else 0.32f
        val g = if (lit) 0.52f else if (isLock) 0.16f else 0.12f
        val b = if (lit) 0.12f else 0.08f
        val em = if (lit) 1.0f else if (isLock) 0.45f else 0f
        drawBox(pos.x, pos.y, pos.z, 0.64f, 0.64f, 0.64f, time * 1.1f, 0.6f, 0.6f, r, g, b, em)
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

        for (ring in 0 until gear.ringCount) {
            val rot = gear.angles[ring]
            val rimR = gear.radii[ring]
            val segs = when (ring) {
                0 -> 12
                1 -> 10
                else -> 8
            }
            val thickness = 0.78f + ring * 0.22f
            val isOuter = ring == 0
            val aligned = gear.steps[ring] == 0

            // Distinct glowing aperture color per ring so players read 2-ring & 3-ring alignment effortlessly!
            val notchR = if (ring == 0) 2.4f else if (ring == 1) 2.6f else 2.8f
            val notchG = if (ring == 0) 0.72f else if (ring == 1) 0.38f else 0.18f
            val notchB = if (ring == 0) 0.14f else if (ring == 1) 0.10f else 0.26f

            for (i in 0 until segs) {
                val a = i * (MathUtils.PI2 / segs) + rot
                val sx = sin(a)
                val sy = cos(a)
                if (i == 0) {
                    val spread = 0.17f + ring * 0.04f
                    val aL = a - spread
                    val aR = a + spread
                    val glow = if (aligned) 1.0f else (0.50f + 0.26f * sin(time * (3.0f + ring * 0.6f) + ring))
                    val rMark = if (isOuter) rimR + 0.32f else rimR
                    drawWheelBox(sin(aL) * rMark, cos(aL) * rMark, 0f, 0.34f, 1.05f, thickness + 0.24f, -aL, notchR, notchG, notchB, glow)
                    drawWheelBox(sin(aR) * rMark, cos(aR) * rMark, 0f, 0.34f, 1.05f, thickness + 0.24f, -aR, notchR, notchG, notchB, glow)
                    continue
                }
                if (isOuter) {
                    drawWheelBox(sx * (rimR + 0.78f), sy * (rimR + 0.78f), 0f, 0.84f, 0.86f, 0.84f, -a, 0.38f, 0.26f, 0.15f, 0f)
                }
                val segW = (MathUtils.PI2 * rimR / segs) * 0.90f
                val bodyShade = if (ring == 0) 0.21f else if (ring == 1) 0.32f else 0.44f
                val bodyG = if (ring == 0) 0.19f else if (ring == 1) 0.23f else 0.28f
                val bodyB = if (ring == 0) 0.18f else if (ring == 1) 0.16f else 0.14f
                drawWheelBox(sx * rimR, sy * rimR, 0f, segW, 0.86f, thickness, -a, bodyShade, bodyG, bodyB, 0f)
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
        drawCyl(pos.x, pos.y - 0.15f, pos.z, 0.42f, 1.1f, spinYaw, 0.44f, 0.30f, 0.16f, 0f)
        drawBox(pos.x, pos.y + 0.22f, pos.z, 1.75f, 0.20f, 0.20f, spinYaw, 0f, 0f, 0.50f, 0.34f, 0.18f, 0f)
        drawBox(pos.x, pos.y + 0.22f, pos.z, 0.20f, 0.20f, 1.75f, spinYaw, 0f, 0f, 0.50f, 0.34f, 0.18f, 0f)

        if (locked) {
            for (k in 0..3) {
                val a = k * MathUtils.HALF_PI + 0.4f
                drawBox(pos.x + cos(a) * 0.85f, pos.y + 0.22f, pos.z + sin(a) * 0.85f, 0.18f, 1.25f, 0.18f, -a, 0.25f, 0f, 1.8f, 0.14f, 0.05f, 0.85f)
            }
        } else {
            // Subtle color-coded ring pips stacked on top of the crank showing which gear rings this crank turns!
            var pipY = pos.y + 0.52f
            for (r in deltas.indices) {
                if (deltas[r] == 0) continue
                val cr = if (r == 0) 2.4f else if (r == 1) 2.6f else 2.8f
                val cg = if (r == 0) 0.72f else if (r == 1) 0.38f else 0.18f
                val cb = if (r == 0) 0.14f else if (r == 1) 0.10f else 0.26f
                drawBox(pos.x, pipY, pos.z, 0.34f, 0.20f, 0.34f, time * 1.4f + r, 0f, 0f, cr, cg, cb, pulse)
                pipY += 0.26f
            }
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

        // 1. Translucent Glowing Amber-Gold Solar Magnifier Glass Discs + Incoming Storm Sun Shafts!
        for (src in sanctuary.sources) {
            if (!areaVisible[src.areaId]) continue
            val sp = src.pos
            val rotDeg = (IntroSanctuary.stepToYaw(src.dirStep) - MathUtils.HALF_PI) * MathUtils.radiansToDegrees
            model.idt().translate(sp.x, sp.y, sp.z).rotate(Vector3.Y, rotDeg).rotate(Vector3.Z, 78f).scale(1.16f, 0.09f, 1.16f)
            beamShader.setUniformMatrix("u_model", model)
            beamShader.setUniformf("u_color", 1.75f, 1.18f, 0.46f, 0.58f)
            beamShader.setUniformf("u_fadeTail", 0f)
            cylMesh.render(beamShader, GL20.GL_TRIANGLES)

            sunInStart.set(sp).mulAdd(Atmosphere.lightDir, 22f)
            drawBeamCylinder(sunInStart, sp, coreR = 0.85f, auraR = 1.65f, r = 1.45f, g = 1.05f, b = 0.48f, alpha = 0.14f, fadeTail = 1f, invertFade = true)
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
${ShadowMapper.GLSL_SHADOW_SAMPLE}

void main() {
    vec3 n = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    float diff = max(dot(n, u_lightDir), 0.0);
    float shadow = sampleShadow(v_world, n, u_lightDir);
    float sky = 0.5 + 0.5 * n.y;
    float bounce = max(-n.y, 0.0) * 0.22;
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 3.0);

    // Detect warm forged-bronze surfaces vs matte stone for subtle metallic specular sheen.
    float bronzeMask = smoothstep(0.06, 0.16, u_color.r - u_color.b);
    vec3 halfVec = normalize(u_lightDir + viewDir);
    float specPow = mix(14.0, 34.0, bronzeMask);
    float specStr = mix(0.06, 0.42, bronzeMask);
    float spec = pow(max(dot(n, halfVec), 0.0), specPow) * specStr * shadow;

    float grain = 0.91 + 0.09 * sin(v_world.x * 2.1 + v_world.z * 1.9) * cos(v_world.y * 2.4);
    vec3 keyLight = diff * shadow * vec3(1.18, 0.98, 0.78);
    vec3 ambLight = sky * vec3(0.28, 0.34, 0.42) + bounce * vec3(0.24, 0.19, 0.14);
    vec3 lit = u_color * grain * (keyLight + ambLight);
    lit += mix(vec3(0.85, 0.78, 0.70), vec3(1.05, 0.80, 0.52), bronzeMask) * spec;
    lit += vec3(0.18, 0.18, 0.20) * rim * (0.28 + 0.32 * shadow);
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
