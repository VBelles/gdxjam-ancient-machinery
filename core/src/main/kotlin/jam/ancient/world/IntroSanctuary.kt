package jam.ancient.world

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class InteractKind(val label: String) {
    PYLON_1("ROTATE GROUND PYLON"),
    PYLON_2("ROTATE COLONNADE PYLON"),
    PYLON_3("ROTATE NORTH PRISM"),
    GEAR_CRANK_WEST("CRANK OUTER+INNER GEAR"),
    GEAR_CRANK_EAST("CRANK INNER GEAR"),
    DRAG_BLOCK_0("DRAG RUNE CUBE"),
    DRAG_BLOCK_1("DRAG RUNE CUBE"),
    SWORD_ALTAR("PULL RELIC BLADE"),
}

class InteractTarget(
    val kind: InteractKind,
    val pos: Vector3,
    val radius: Float,
)

class BeamSegment(
    val start: Vector3 = Vector3(),
    val end: Vector3 = Vector3(),
    var active: Boolean = false,
    var fadesOut: Boolean = false,
)

/** Heavy Zelda-style stone & bronze Rune Cube that can be grabbed/dragged with [E], dropped off ledges, and placed on Pressure Plates. */
class DraggableBlock(
    val id: Int,
    val homePos: Vector3,
    val halfSize: Float = 0.78f,
) {
    val pos = Vector3(homePos)
    var velY = 0f
    var onGround = true
    var justLanded = false
    var onPlate = false

    fun reset() {
        pos.set(homePos)
        velY = 0f
        onGround = true
        justLanded = false
        onPlate = false
    }
}

/** Floor-mounted bronze weight plate depressed by the player OR any heavy [DraggableBlock]. */
class PressurePlate(
    val id: Int,
    val x: Float,
    val z: Float,
    val baseY: Float,
    val radius: Float = 1.65f,
    val conduitTarget: Vector3,
) {
    var pressed = false
        private set
    var pressAmount = 0f
        private set
    var justPressed = false
        private set
    var justReleased = false
        private set

    fun reset() {
        pressed = false
        pressAmount = 0f
        justPressed = false
        justReleased = false
    }

    fun update(dt: Float, isWeighedDown: Boolean) {
        justPressed = !pressed && isWeighedDown
        justReleased = pressed && !isWeighedDown
        pressed = isWeighedDown
        val target = if (pressed) 1f else 0f
        pressAmount += (target - pressAmount) * min(1f, dt * 10f)
    }
}

/** Rising levitating stone slab belonging to the intro sanctuary. */
class SanctuaryPlatform(
    val x: Float,
    val z: Float,
    val restY: Float,
    val activeY: Float,
    val radius: Float,
    val thickness: Float,
    val phase: Float,
    val group: Int, // 0 = east staircase, 1 = east-to-north bridge, 2 = west descent step
) {
    var y = restY
        private set
    var prevY = restY
        private set
    var reveal = 0f
        private set

    val dy: Float get() = y - prevY
    val topY: Float get() = y + thickness * 0.5f
    val isSolid: Boolean get() = reveal > 0.25f

    fun containsHoriz(wx: Float, wz: Float, margin: Float = 0f): Boolean {
        val ox = wx - x
        val oz = wz - z
        val r = radius + margin
        return ox * ox + oz * oz <= r * r
    }

    fun reset() {
        reveal = 0f
        y = restY
        prevY = restY
    }

    fun update(dt: Float, time: Float, powered: Boolean) {
        prevY = y
        val target = if (powered) 1f else 0f
        val rate = if (powered) 1.35f else 1.8f
        reveal = if (reveal < target) min(target, reveal + dt * rate) else max(target, reveal - dt * rate)
        val smooth = reveal * reveal * (3f - 2f * reveal)
        val bob = sin(time * 1.45f + phase) * 0.15f * smooth
        y = restY + (activeY - restY) * smooth + bob
    }
}

/**
 * Expanded 5-stage Zelda / Immortals-style "Solar Conduit" Sanctuary Puzzle:
 * 1. Sun-Magnifier Lens focuses the storm sun East -> blocked by a heavy Stone Shutter.
 *    Drag Rune Cube A ([E]) onto Bronze Pressure Plate 1 to hold the Shutter down -> powers Pylon 1!
 * 2. Rotate Ground Pylon 1 North -> wakes 3 East Floating Slabs & powers East Balcony Pylon 2.
 *    Climb & rotate Pylon 2 West -> powers North Arch Pylon 3 & wakes the East-North Bridge Slab.
 * 3. Rotate North Arch Pylon 3 West -> unchains the West Axle Crank & wakes the West Floating Step!
 * 4. Traverse to West Gear Cradle & West Ruin Terrace -> drag Rune Cube B off the terrace onto
 *    Bronze Pressure Plate 2 to shatter the Sword Altar's Ground Seal!
 * 5. Rotate North Arch Pylon 3 South & combine the West Crank (Outer+90, Inner+180) + East Crank (Inner+90)
 *    to align BOTH Twin Meshed Cogwheel apertures at the top -> Solar Seal breaks -> Pull Relic Blade!
 */
class IntroSanctuary {
    val centerX: Float = Terrain.valleyCenterX(SANCTUARY_Z) + 6f
    val centerZ: Float = SANCTUARY_Z
    val refY: Float

    val spawnPos = Vector3()
    val altarPos = Vector3()
    val bladePos = Vector3()
    val cagedCorePos = Vector3()
    val sourcePos = Vector3()
    val shutterPos = Vector3()
    val pylon1Pos = Vector3()
    val eastRelayPos = Vector3()
    val pylon2Pos = Vector3()
    val pylon3Pos = Vector3()
    val westLockPos = Vector3()
    val gearCenter = Vector3()
    val westCrankPos = Vector3()
    val eastCrankPos = Vector3()
    val gearBlockPoint = Vector3()
    val shutterBlockPoint = Vector3()

    val solidBoxes = mutableListOf<SolidBox>()
    val platforms = mutableListOf<SanctuaryPlatform>()
    val blocks = mutableListOf<DraggableBlock>()
    val plates = mutableListOf<PressurePlate>()
    val beams = Array(7) { BeamSegment() }

    /** False while the sanctuary ruins have lifted off to become part of the living Colossus. */
    var solidsActive = true
    var bladePullOffset = 0f

    /** Animated 0..1 open state of the Stone Shutter blocking the initial Sun-Magnifier beam. */
    var shutterOpen = 0f
        private set

    // Cardinal steps: 0=+Z (South), 1=-X (West), 2=-Z (North), 3=+X (East)
    var pylon1Step = 0
        private set
    var pylon2Step = 3
        private set
    var pylon3Step = 2
        private set

    // Coupled Twin Meshed Cogwheels: Outer starts 90 deg (1), Inner starts 90 deg (1)
    var outerGearStep = 1
        private set
    var innerGearStep = 1
        private set
    var westCrankUnlocked = false
        private set

    var pylon1Angle = stepToYaw(pylon1Step)
        private set
    var pylon2Angle = stepToYaw(pylon2Step)
        private set
    var pylon3Angle = stepToYaw(pylon3Step)
        private set
    var outerGearAngle = outerGearStep * MathUtils.HALF_PI
        private set
    var innerGearAngle = innerGearStep * MathUtils.HALF_PI
        private set

    var pylon1Lit = false
        private set
    var shutterBlockingBeam = false
        private set
    var eastRelayLit = false
        private set
    var northPrismLit = false
        private set
    var westLockBeamActive = false
        private set
    var northSouthBeam = false
        private set
    val gearsAligned: Boolean get() = outerGearStep == 0 && innerGearStep == 0
    var gearBlocked = false
        private set
    var solarSealOpen = false
        private set
    var groundSealOpen = false
        private set
    var altarUnsealed = false
        private set
    var bladePulled = false
        private set

    var unsealFlash = 0f
        private set
    var lastSupport: SanctuaryPlatform? = null
        private set

    /** Currently grabbed draggable Rune Cube (null when not dragging). */
    var grabbedBlock: DraggableBlock? = null
        private set

    val interactTargets = mutableListOf<InteractTarget>()
    var nearestInteract: InteractTarget? = null
        private set
    var nearLockedWestCrank = false
        private set

    private val tmpSeg = Vector3()
    private val tmpToP = Vector3()

    init {
        val hCenter = Terrain.height(centerX, centerZ)
        val hN = Terrain.height(centerX, centerZ - 13f)
        val hS = Terrain.height(centerX, centerZ + 12f)
        val hE = Terrain.height(centerX + 11f, centerZ)
        val hW = Terrain.height(centerX - 11f, centerZ)
        refY = maxOf(hCenter, hN, hS, hE, hW) + 0.25f

        val spawnZ = centerZ + 23f
        spawnPos.set(centerX, Terrain.height(centerX, spawnZ) + 0.85f, spawnZ)

        altarPos.set(centerX, refY, centerZ + 3f)
        bladePos.set(centerX, refY + 1.15f, centerZ + 3f)
        cagedCorePos.set(centerX, refY + 4.30f, centerZ + 3f)

        sourcePos.set(centerX - 11f, refY + 2.45f, centerZ + 12f)
        shutterPos.set(centerX - 3.2f, refY, centerZ + 12f)
        shutterBlockPoint.set(shutterPos.x - 0.8f, sourcePos.y, shutterPos.z)
        pylon1Pos.set(centerX + 11f, refY + 2.45f, centerZ + 12f)
        eastRelayPos.set(centerX + 11f, refY + 2.45f, centerZ - 13f)
        pylon2Pos.set(centerX + 11f, refY + 7.20f, centerZ - 13f)
        pylon3Pos.set(centerX, refY + 7.20f, centerZ - 13f)
        westLockPos.set(centerX - 10.5f, refY + 7.20f, centerZ - 13f)
        gearCenter.set(centerX, refY + 3.30f, centerZ - 5.5f)
        westCrankPos.set(centerX - 7.1f, refY + 3.45f, centerZ - 5.5f)
        eastCrankPos.set(centerX + 7.1f, refY + 3.45f, centerZ - 5.5f)

        val tGear = (gearCenter.z - pylon3Pos.z) / (cagedCorePos.z - pylon3Pos.z)
        gearBlockPoint.set(
            pylon3Pos.x,
            pylon3Pos.y + (cagedCorePos.y - pylon3Pos.y) * tGear,
            gearCenter.z,
        )

        buildGeometry()
        buildInteractTargets()
        recomputeBeams()
    }

    private fun buildGeometry() {
        solidBoxes.clear()
        platforms.clear()
        blocks.clear()
        plates.clear()

        // 1. Stepped Central Sword Altar dais
        addAnchoredBox(altarPos.x, refY + 0.55f, altarPos.z, 3.6f, 3.6f, 0f)
        addAnchoredBox(altarPos.x, refY + 1.10f, altarPos.z, 2.0f, 2.0f, 0f)

        // 2. Sun-Magnifier Monolith & Ground Pylon 1 pedestals
        addAnchoredBox(sourcePos.x, refY + 1.65f, sourcePos.z, 1.45f, 1.45f, 0f)
        addAnchoredBox(pylon1Pos.x, refY + 1.55f, pylon1Pos.z, 1.35f, 1.35f, 0f)

        // 3. East Colonnade Tower (walkable balcony at refY + 5.6f) + Pylon 2 pedestal
        addAnchoredBox(eastRelayPos.x, refY + 5.6f, eastRelayPos.z, 2.85f, 2.85f, 0f)
        addAnchoredBox(pylon2Pos.x, refY + 6.45f, pylon2Pos.z, 0.92f, 0.92f, 0f)

        // 4. North Prism Arch Tower (walkable at refY + 5.6f) + Pylon 3 pedestal
        addAnchoredBox(pylon3Pos.x, refY + 5.6f, pylon3Pos.z, 2.85f, 2.65f, 0f)
        addAnchoredBox(pylon3Pos.x, refY + 6.45f, pylon3Pos.z, 0.92f, 0.92f, 0f)

        // 5. West Lock Pillar (receives Pylon 3 West beam to unchain the West Gear Crank!)
        addAnchoredBox(westLockPos.x, refY + 6.45f, westLockPos.z, 1.45f, 1.45f, 0f)

        // 6. West Giant-Gear Axle Cradle Platform (walkable at refY + 2.8f)
        addAnchoredBox(centerX - 7.6f, refY + 2.8f, centerZ - 5.5f, 2.45f, 2.45f, 0f)

        // 7. West Ruin Terrace holding Rune Cube B (reachable via easy jump from West Gear Cradle!)
        addAnchoredBox(centerX - 12.6f, refY + 3.65f, centerZ - 2.6f, 2.45f, 2.45f, 0f)

        // 8. East Giant-Gear Axle Cradle Platform (walkable at refY + 2.8f, with rubble step on East flank)
        addAnchoredBox(centerX + 7.6f, refY + 2.8f, centerZ - 5.5f, 2.45f, 2.45f, 0f)
        addAnchoredBox(centerX + 11.4f, refY + 1.4f, centerZ - 4.2f, 1.55f, 1.65f, -0.12f)

        // 9. Solid collider for the Twin Giant Gear body
        solidBoxes += SolidBox(gearCenter.x, gearCenter.y, gearCenter.z, 4.45f, 4.45f, 0.72f, 0f)

        // 10. Wide framing entrance pillars flanking spawn
        addAnchoredBox(centerX - 14.5f, refY + 3.6f, centerZ + 18.5f, 1.15f, 1.15f, 0f)
        addAnchoredBox(centerX + 14.5f, refY + 3.6f, centerZ + 18.5f, 1.15f, 1.15f, 0f)

        // 11. Awakening floating slabs
        val s0G = Terrain.height(centerX + 15.2f, centerZ + 5.5f) - 0.65f
        val s1G = Terrain.height(centerX + 16.0f, centerZ - 1.5f) - 0.65f
        val s2G = Terrain.height(centerX + 14.8f, centerZ - 8.2f) - 0.65f
        platforms += SanctuaryPlatform(centerX + 15.2f, centerZ + 5.5f, s0G, refY + 2.05f, 2.45f, 0.85f, 0.0f, group = 0)
        platforms += SanctuaryPlatform(centerX + 16.0f, centerZ - 1.5f, s1G, refY + 3.70f, 2.45f, 0.85f, 1.4f, group = 0)
        platforms += SanctuaryPlatform(centerX + 14.8f, centerZ - 8.2f, s2G, refY + 5.15f, 2.55f, 0.85f, 2.8f, group = 0)

        val brG = Terrain.height(centerX + 5.5f, centerZ - 13f) - 0.7f
        platforms += SanctuaryPlatform(centerX + 5.5f, centerZ - 13f, brG, refY + 5.25f, 2.35f, 0.85f, 0.9f, group = 1)

        val wStepG = Terrain.height(centerX - 5.4f, centerZ - 9.6f) - 0.7f
        platforms += SanctuaryPlatform(centerX - 5.4f, centerZ - 9.6f, wStepG, refY + 4.20f, 2.40f, 0.85f, 2.1f, group = 2)

        // 12. Two Bronze Floor Pressure Plates
        val p1X = centerX - 6.6f
        val p1Z = centerZ + 16.4f
        plates += PressurePlate(0, p1X, p1Z, Terrain.height(p1X, p1Z) + 0.14f, 1.65f, Vector3(shutterPos.x, Terrain.height(shutterPos.x, shutterPos.z) + 0.15f, shutterPos.z))

        val p2X = centerX - 6.8f
        val p2Z = centerZ + 3.0f
        plates += PressurePlate(1, p2X, p2Z, Terrain.height(p2X, p2Z) + 0.14f, 1.65f, Vector3(altarPos.x - 3.6f, refY + 0.25f, altarPos.z))

        // 13. Two Heavy Draggable Rune Cubes!
        // Cube A: on the South-West courtyard floor near Plate 1
        val b0X = centerX - 11.4f
        val b0Z = centerZ + 17.6f
        blocks += DraggableBlock(0, Vector3(b0X, Terrain.height(b0X, b0Z) + 0.78f, b0Z))

        // Cube B: perched up on the West Ruin Terrace (drag off edge -> drops to floor -> drag onto Plate 2!)
        blocks += DraggableBlock(1, Vector3(centerX - 12.6f, refY + 3.65f + 0.78f, centerZ - 2.6f))
    }

    private fun addAnchoredBox(cx: Float, topY: Float, cz: Float, hx: Float, hz: Float, yaw: Float) {
        val bottomY = Terrain.height(cx, cz) - 3.0f
        val height = max(0.8f, topY - bottomY)
        solidBoxes += SolidBox(cx, bottomY + height * 0.5f, cz, hx, height * 0.5f, hz, yaw)
    }

    private fun buildInteractTargets() {
        interactTargets.clear()
        interactTargets += InteractTarget(InteractKind.PYLON_1, Vector3(pylon1Pos.x, refY + 1.85f, pylon1Pos.z), radius = 4.0f)
        interactTargets += InteractTarget(InteractKind.PYLON_2, Vector3(pylon2Pos.x, refY + 6.75f, pylon2Pos.z), radius = 3.9f)
        interactTargets += InteractTarget(InteractKind.PYLON_3, Vector3(pylon3Pos.x, refY + 6.75f, pylon3Pos.z), radius = 3.9f)
        interactTargets += InteractTarget(InteractKind.GEAR_CRANK_WEST, Vector3(westCrankPos), radius = 3.9f)
        interactTargets += InteractTarget(InteractKind.GEAR_CRANK_EAST, Vector3(eastCrankPos), radius = 3.9f)
        interactTargets += InteractTarget(InteractKind.DRAG_BLOCK_0, Vector3(blocks[0].pos), radius = 3.1f)
        interactTargets += InteractTarget(InteractKind.DRAG_BLOCK_1, Vector3(blocks[1].pos), radius = 3.1f)
        interactTargets += InteractTarget(InteractKind.SWORD_ALTAR, Vector3(bladePos.x, bladePos.y + 0.8f, bladePos.z), radius = 4.4f)
    }

    fun reset() {
        pylon1Step = 0
        pylon2Step = 3
        pylon3Step = 2
        outerGearStep = 1
        innerGearStep = 1
        westCrankUnlocked = false
        shutterOpen = 0f
        pylon1Angle = stepToYaw(pylon1Step)
        pylon2Angle = stepToYaw(pylon2Step)
        pylon3Angle = stepToYaw(pylon3Step)
        outerGearAngle = outerGearStep * MathUtils.HALF_PI
        innerGearAngle = innerGearStep * MathUtils.HALF_PI
        bladePulled = false
        bladePullOffset = 0f
        solidsActive = true
        unsealFlash = 0f
        grabbedBlock = null
        for (p in platforms) p.reset()
        for (b in blocks) b.reset()
        for (pl in plates) pl.reset()
        recomputeBeams()
    }

    fun solveInstantly() {
        grabbedBlock = null
        // Snap Rune Cubes onto Plate 1 & Plate 2
        blocks[0].pos.set(plates[0].x, plates[0].baseY + blocks[0].halfSize, plates[0].z)
        blocks[1].pos.set(plates[1].x, plates[1].baseY + blocks[1].halfSize, plates[1].z)
        plates[0].update(1f, true)
        plates[1].update(1f, true)
        shutterOpen = 1f
        pylon1Step = 2
        pylon2Step = 1
        pylon3Step = 0
        outerGearStep = 0
        innerGearStep = 0
        westCrankUnlocked = true
        pylon1Angle = stepToYaw(pylon1Step)
        pylon2Angle = stepToYaw(pylon2Step)
        pylon3Angle = stepToYaw(pylon3Step)
        outerGearAngle = 0f
        innerGearAngle = 0f
        bladePulled = false
        bladePullOffset = 0f
        solidsActive = true
        unsealFlash = 1f
        recomputeBeams()
    }

    /** Debug preset: Plate 1 weighed down, Pylons lit, West Crank unlocked, Twin Gears misaligned at (1, 1)! */
    fun alignToGearBlocked() {
        grabbedBlock = null
        blocks[0].pos.set(plates[0].x, plates[0].baseY + blocks[0].halfSize, plates[0].z)
        plates[0].update(1f, true)
        shutterOpen = 1f
        pylon1Step = 2
        pylon2Step = 1
        pylon3Step = 0
        outerGearStep = 1
        innerGearStep = 1
        westCrankUnlocked = true
        pylon1Angle = stepToYaw(pylon1Step)
        pylon2Angle = stepToYaw(pylon2Step)
        pylon3Angle = stepToYaw(pylon3Step)
        outerGearAngle = outerGearStep * MathUtils.HALF_PI
        innerGearAngle = innerGearStep * MathUtils.HALF_PI
        bladePulled = false
        bladePullOffset = 0f
        solidsActive = true
        recomputeBeams()
    }

    fun markBladePulled() {
        grabbedBlock = null
        bladePulled = true
        recomputeBeams()
    }

    fun releaseGrabbedBlock() {
        grabbedBlock = null
    }

    fun update(dt: Float, time: Float, playerPos: Vector3, playerFacingYaw: Float) {
        pylon1Angle = approachAngle(pylon1Angle, stepToYaw(pylon1Step), dt * 5.2f)
        pylon2Angle = approachAngle(pylon2Angle, stepToYaw(pylon2Step), dt * 5.2f)
        pylon3Angle = approachAngle(pylon3Angle, stepToYaw(pylon3Step), dt * 5.2f)
        outerGearAngle = approachAngle(outerGearAngle, outerGearStep * MathUtils.HALF_PI, dt * 2.8f)
        innerGearAngle = approachAngle(innerGearAngle, innerGearStep * MathUtils.HALF_PI, dt * 3.8f)
        unsealFlash = max(0f, unsealFlash - dt * 1.4f)

        // 1. Update Draggable Rune Cubes (carry grabbed cube smoothly in front of rogue; drop with gravity off ledges!)
        if (solidsActive) {
            val gb = grabbedBlock
            if (gb != null) {
                val carryDist = 1.65f
                val targetX = playerPos.x + sin(playerFacingYaw) * carryDist
                val targetZ = playerPos.z + cos(playerFacingYaw) * carryDist
                val alpha = min(1f, dt * 11f)
                gb.pos.x += (targetX - gb.pos.x) * alpha
                gb.pos.z += (targetZ - gb.pos.z) * alpha
                // Keep within sanctuary bounds so a cube can never be lost miles away
                val dcx = gb.pos.x - centerX
                val dcz = gb.pos.z - centerZ
                val dLen = sqrt(dcx * dcx + dcz * dcz)
                if (dLen > 24f) {
                    gb.pos.x = centerX + dcx * (24f / dLen)
                    gb.pos.z = centerZ + dcz * (24f / dLen)
                }
                // Release automatically if player jumped far above or dropped far away from the block
                if (playerPos.dst(gb.pos) > 3.6f) {
                    grabbedBlock = null
                }
            }

            for (b in blocks) {
                b.justLanded = false
                // Push block gently out of solid masonry walls & the other block (so blocks can't overlap plinths!)
                resolveBlockHoriz(b)
                val supportY = findBlockSupportY(b)
                val wasOnGround = b.onGround
                if (b.pos.y > supportY + 0.04f || b.velY > 0f) {
                    b.velY -= 26f * dt
                    b.pos.y += b.velY * dt
                    if (b.pos.y <= supportY) {
                        b.pos.y = supportY
                        if (!wasOnGround && b.velY < -3.5f) b.justLanded = true
                        b.velY = 0f
                        b.onGround = true
                    } else {
                        b.onGround = false
                    }
                } else {
                    b.pos.y = supportY
                    b.velY = 0f
                    b.onGround = true
                }
                // Gentle magnetic snap-in when dragged close to center of an unoccupied Pressure Plate!
                b.onPlate = false
                for (pl in plates) {
                    val pdx = b.pos.x - pl.x
                    val pdz = b.pos.z - pl.z
                    val pDist = sqrt(pdx * pdx + pdz * pdz)
                    if (pDist < pl.radius + 0.15f && abs(b.pos.y - (pl.baseY + b.halfSize)) < 1.0f) {
                        b.onPlate = true
                        if (b !== grabbedBlock && pDist > 0.03f) {
                            b.pos.x += (pl.x - b.pos.x) * min(1f, dt * 6f)
                            b.pos.z += (pl.z - b.pos.z) * min(1f, dt * 6f)
                        }
                    }
                }
            }
        }

        // Sync interact targets for moving Rune Cubes
        for (t in interactTargets) {
            when (t.kind) {
                InteractKind.DRAG_BLOCK_0 -> t.pos.set(blocks[0].pos)
                InteractKind.DRAG_BLOCK_1 -> t.pos.set(blocks[1].pos)
                else -> {}
            }
        }

        // 2. Update Bronze Pressure Plates (pressed by ANY Rune Cube OR the player standing on it!)
        var plateChanged = false
        for (pl in plates) {
            val playerOn = run {
                val dx = playerPos.x - pl.x
                val dz = playerPos.z - pl.z
                dx * dx + dz * dz <= pl.radius * pl.radius && abs((playerPos.y - 0.825f) - pl.baseY) < 0.9f
            }
            val blockOn = blocks.any { b ->
                val dx = b.pos.x - pl.x
                val dz = b.pos.z - pl.z
                dx * dx + dz * dz <= (pl.radius + 0.25f) * (pl.radius + 0.25f) && abs((b.pos.y - b.halfSize) - pl.baseY) < 0.9f
            }
            val wasPressed = pl.pressed
            pl.update(dt, solidsActive && !bladePulled && (playerOn || blockOn))
            if (pl.pressed != wasPressed) plateChanged = true
        }

        // Animate Sun-Shutter smoothly based on Pressure Plate 1
        val targetShutter = if (plates[0].pressed) 1f else 0f
        val prevShutterOpen = shutterOpen > 0.55f
        shutterOpen += (targetShutter - shutterOpen) * min(1f, dt * 5.0f)
        val nowShutterOpen = shutterOpen > 0.55f
        if (plateChanged || prevShutterOpen != nowShutterOpen) {
            recomputeBeams()
        }

        // 3. Update Awakening Levitating Slabs
        for (p in platforms) {
            val powered = solidsActive && when (p.group) {
                0 -> eastRelayLit
                1 -> northPrismLit
                else -> westCrankUnlocked
            }
            p.update(dt, time, powered)
        }

        // 4. Update closest available interactable within reach
        var best: InteractTarget? = null
        var bestD2 = Float.MAX_VALUE
        nearLockedWestCrank = false
        if (solidsActive && !bladePulled) {
            if (grabbedBlock != null) {
                // While dragging a block, pressing [E] releases that block!
                val kind = if (grabbedBlock!!.id == 0) InteractKind.DRAG_BLOCK_0 else InteractKind.DRAG_BLOCK_1
                best = interactTargets.firstOrNull { it.kind == kind }
            } else {
                for (t in interactTargets) {
                    val d2 = playerPos.dst2(t.pos)
                    if (d2 > t.radius * t.radius) continue
                    if (t.kind == InteractKind.SWORD_ALTAR && !altarUnsealed) continue
                    if (t.kind == InteractKind.GEAR_CRANK_WEST && !westCrankUnlocked) {
                        nearLockedWestCrank = true
                        continue
                    }
                    if (d2 < bestD2) {
                        bestD2 = d2
                        best = t
                    }
                }
            }
        }
        nearestInteract = best
    }

    fun isTargetAvailable(t: InteractTarget): Boolean {
        if (!solidsActive || bladePulled) return false
        if (grabbedBlock != null) {
            val gKind = if (grabbedBlock!!.id == 0) InteractKind.DRAG_BLOCK_0 else InteractKind.DRAG_BLOCK_1
            return t.kind == gKind
        }
        return when (t.kind) {
            InteractKind.SWORD_ALTAR -> altarUnsealed
            InteractKind.GEAR_CRANK_WEST -> westCrankUnlocked
            else -> true
        }
    }

    fun triggerInteract(): InteractKind? {
        val target = nearestInteract ?: return null
        val wasUnsealed = altarUnsealed
        when (target.kind) {
            InteractKind.DRAG_BLOCK_0 -> {
                grabbedBlock = if (grabbedBlock === blocks[0]) null else blocks[0]
            }
            InteractKind.DRAG_BLOCK_1 -> {
                grabbedBlock = if (grabbedBlock === blocks[1]) null else blocks[1]
            }
            InteractKind.PYLON_1 -> {
                pylon1Step = (pylon1Step + 1) % 4
                recomputeBeams()
            }
            InteractKind.PYLON_2 -> {
                pylon2Step = (pylon2Step + 1) % 4
                recomputeBeams()
            }
            InteractKind.PYLON_3 -> {
                pylon3Step = (pylon3Step + 1) % 4
                recomputeBeams()
            }
            InteractKind.GEAR_CRANK_WEST -> {
                if (!westCrankUnlocked) return null
                outerGearStep = (outerGearStep + 1) % 4
                innerGearStep = (innerGearStep + 2) % 4
                recomputeBeams()
            }
            InteractKind.GEAR_CRANK_EAST -> {
                innerGearStep = (innerGearStep + 1) % 4
                recomputeBeams()
            }
            InteractKind.SWORD_ALTAR -> {
                if (!altarUnsealed || bladePulled) return null
            }
        }
        if (!wasUnsealed && altarUnsealed) {
            unsealFlash = 1f
        }
        return target.kind
    }

    /** Exact shortest distance from [point] to any currently active solar beam segment (drives proximity beam hum!). */
    fun distanceToClosestBeam(point: Vector3): Float {
        var best = Float.MAX_VALUE
        for (b in beams) {
            if (!b.active) continue
            tmpSeg.set(b.end).sub(b.start)
            val len2 = tmpSeg.len2()
            if (len2 < 1e-4f) continue
            tmpToP.set(point).sub(b.start)
            val t = MathUtils.clamp(tmpToP.dot(tmpSeg) / len2, 0f, 1f)
            val cx = b.start.x + tmpSeg.x * t
            val cy = b.start.y + tmpSeg.y * t
            val cz = b.start.z + tmpSeg.z * t
            val dx = point.x - cx
            val dy = point.y - cy
            val dz = point.z - cz
            val d = sqrt(dx * dx + dy * dy + dz * dz)
            if (d < best) best = d
        }
        return best
    }

    private fun recomputeBeams() {
        for (b in beams) {
            b.active = false
            b.fadesOut = false
        }

        val shutterPass = shutterOpen > 0.55f
        shutterBlockingBeam = !bladePulled && !shutterPass
        pylon1Lit = !bladePulled && shutterPass

        // Beam 0: Sun-Magnifier Lens -> Stone Shutter (if closed) OR straight into Ground Pylon 1 (if Plate 1 pressed!)
        if (!bladePulled) {
            beams[0].start.set(sourcePos)
            beams[0].end.set(if (shutterPass) pylon1Pos else shutterBlockPoint)
            beams[0].active = true
        }

        // Beam 1: Ground Pylon 1 outgoing ray (fades out far into the desert if aiming at empty space!)
        eastRelayLit = pylon1Lit && pylon1Step == 2
        if (pylon1Lit) {
            beams[1].start.set(pylon1Pos)
            if (eastRelayLit) {
                beams[1].end.set(eastRelayPos)
            } else {
                val dx = stepDirX(pylon1Step)
                val dz = stepDirZ(pylon1Step)
                beams[1].end.set(pylon1Pos.x + dx * OPEN_BEAM_RANGE, pylon1Pos.y - 1.2f, pylon1Pos.z + dz * OPEN_BEAM_RANGE)
                beams[1].fadesOut = true
            }
            beams[1].active = true
        }

        // Beam 2: Vertical conduit climbing East Colonnade Base -> High Pylon 2
        if (eastRelayLit) {
            beams[2].start.set(eastRelayPos)
            beams[2].end.set(pylon2Pos)
            beams[2].active = true
        }

        // Beam 3: High Pylon 2 outgoing ray
        northPrismLit = eastRelayLit && pylon2Step == 1
        if (eastRelayLit) {
            beams[3].start.set(pylon2Pos)
            if (northPrismLit) {
                beams[3].end.set(pylon3Pos)
            } else {
                val dx = stepDirX(pylon2Step)
                val dz = stepDirZ(pylon2Step)
                beams[3].end.set(pylon2Pos.x + dx * OPEN_BEAM_RANGE, pylon2Pos.y - 1.4f, pylon2Pos.z + dz * OPEN_BEAM_RANGE)
                beams[3].fadesOut = true
            }
            beams[3].active = true
        }

        // Beam 4: North Arch Pylon 3 outgoing ray
        westLockBeamActive = northPrismLit && pylon3Step == 1
        if (westLockBeamActive) westCrankUnlocked = true
        northSouthBeam = northPrismLit && pylon3Step == 0
        gearBlocked = northSouthBeam && !gearsAligned
        solarSealOpen = northSouthBeam && gearsAligned
        groundSealOpen = !bladePulled && plates[1].pressed
        altarUnsealed = solarSealOpen && groundSealOpen

        if (northPrismLit) {
            beams[4].start.set(pylon3Pos)
            when {
                westLockBeamActive -> beams[4].end.set(westLockPos)
                northSouthBeam -> beams[4].end.set(if (solarSealOpen) cagedCorePos else gearBlockPoint)
                else -> {
                    val dx = stepDirX(pylon3Step)
                    val dz = stepDirZ(pylon3Step)
                    beams[4].end.set(pylon3Pos.x + dx * OPEN_BEAM_RANGE, pylon3Pos.y - 1.4f, pylon3Pos.z + dz * OPEN_BEAM_RANGE)
                    beams[4].fadesOut = true
                }
            }
            beams[4].active = true
        }

        // Beam 5: West Lock Pillar -> West Crank unchain pulse
        if (westLockBeamActive) {
            beams[5].start.set(westLockPos)
            beams[5].end.set(westCrankPos)
            beams[5].active = true
        }

        // Beam 6: Vertical altar ignition pillar when BOTH seals (Solar + Ground Plate 2) are broken!
        if (altarUnsealed && !bladePulled) {
            beams[6].start.set(altarPos.x, refY + 1.15f, altarPos.z)
            beams[6].end.set(cagedCorePos)
            beams[6].active = true
        }
    }

    private fun findBlockSupportY(b: DraggableBlock): Float {
        var support = Terrain.height(b.pos.x, b.pos.z) + b.halfSize
        for (s in solidBoxes) {
            val top = s.cy + s.hy
            if (b.pos.y - b.halfSize < top - 0.55f) continue
            val dx = abs(b.pos.x - s.cx)
            val dz = abs(b.pos.z - s.cz)
            if (dx <= s.hx + b.halfSize * 0.45f && dz <= s.hz + b.halfSize * 0.45f) {
                if (top + b.halfSize > support) support = top + b.halfSize
            }
        }
        return support
    }

    private fun resolveBlockHoriz(b: DraggableBlock) {
        val r = b.halfSize
        for (s in solidBoxes) {
            val top = s.cy + s.hy
            // Allow block to rest ON TOP of elevated terraces without pushing it off!
            if (b.pos.y - r >= top - 0.35f) continue
            val dx = b.pos.x - s.cx
            val dz = b.pos.z - s.cz
            val limX = s.hx + r
            val limZ = s.hz + r
            if (abs(dx) < limX && abs(dz) < limZ) {
                val penX = limX - abs(dx)
                val penZ = limZ - abs(dz)
                if (penX < penZ) b.pos.x += if (dx >= 0f) penX else -penX
                else b.pos.z += if (dz >= 0f) penZ else -penZ
            }
        }
        // Keep the two Rune Cubes from overlapping each other
        for (other in blocks) {
            if (other === b) continue
            if (abs(b.pos.y - other.pos.y) > r * 1.6f) continue
            val dx = b.pos.x - other.pos.x
            val dz = b.pos.z - other.pos.z
            val minD = r * 2.05f
            val d2 = dx * dx + dz * dz
            if (d2 < minD * minD && d2 > 1e-5f) {
                val d = sqrt(d2)
                val push = (minD - d) * 0.5f
                b.pos.x += (dx / d) * push
                b.pos.z += (dz / d) * push
            }
        }
    }

    fun resolveSolids(pos: Vector3, radius: Float, outNormal: Vector3): Boolean {
        if (!solidsActive) return false
        var hitAny = false
        outNormal.setZero()
        var bestUpY = -2f

        for (s in solidBoxes) {
            if (resolveOneObb(pos, radius, s.cx, s.cy, s.cz, s.hx, s.hy, s.hz, s.yaw, outNormal, bestUpY)) {
                hitAny = true
                if (outNormal.y > bestUpY) bestUpY = outNormal.y
            }
        }

        // Solid Sun-Shutter barrier (when raised!)
        if (shutterOpen < 0.85f) {
            val shutterY = refY + 1.55f - shutterOpen * 3.1f
            if (resolveOneObb(pos, radius, shutterPos.x, shutterY, shutterPos.z, 0.72f, 1.95f, 1.65f, 0f, outNormal, bestUpY)) {
                hitAny = true
                if (outNormal.y > bestUpY) bestUpY = outNormal.y
            }
        }

        // Solid climbable Draggable Rune Cubes (skip horizontal push against the block currently being dragged!)
        for (b in blocks) {
            if (b === grabbedBlock) continue
            if (resolveOneObb(pos, radius, b.pos.x, b.pos.y, b.pos.z, b.halfSize, b.halfSize, b.halfSize, 0f, outNormal, bestUpY)) {
                hitAny = true
                if (outNormal.y > bestUpY) bestUpY = outNormal.y
            }
        }
        return hitAny
    }

    private fun resolveOneObb(
        pos: Vector3, radius: Float,
        cx: Float, cy: Float, cz: Float,
        hx: Float, hy: Float, hz: Float, yaw: Float,
        outNormal: Vector3, bestUpY: Float,
    ): Boolean {
        val relX = pos.x - cx
        val relY = pos.y - cy
        val relZ = pos.z - cz
        val maxR = hx + hy + hz + radius
        if (abs(relX) > maxR || abs(relY) > maxR || abs(relZ) > maxR) return false

        val cyR = cos(-yaw)
        val syR = sin(-yaw)
        val lx = relX * cyR - relZ * syR
        val lz = relX * syR + relZ * cyR
        val ly = relY

        val qx = MathUtils.clamp(lx, -hx, hx)
        val qy = MathUtils.clamp(ly, -hy, hy)
        val qz = MathUtils.clamp(lz, -hz, hz)

        val dxL = lx - qx
        val dyL = ly - qy
        val dzL = lz - qz
        val d2 = dxL * dxL + dyL * dyL + dzL * dzL
        if (d2 >= radius * radius) return false

        val pen: Float
        val nLocalX: Float
        val nLocalY: Float
        val nLocalZ: Float
        if (d2 > 1e-7f) {
            val d = sqrt(d2)
            pen = radius - d
            nLocalX = dxL / d; nLocalY = dyL / d; nLocalZ = dzL / d
        } else {
            val px = hx - abs(lx)
            val py = hy - abs(ly)
            val pz = hz - abs(lz)
            when {
                py <= px && py <= pz -> {
                    pen = py + radius; nLocalX = 0f; nLocalY = if (ly >= 0f) 1f else -1f; nLocalZ = 0f
                }
                px <= pz -> {
                    pen = px + radius; nLocalX = if (lx >= 0f) 1f else -1f; nLocalY = 0f; nLocalZ = 0f
                }
                else -> {
                    pen = pz + radius; nLocalX = 0f; nLocalY = 0f; nLocalZ = if (lz >= 0f) 1f else -1f
                }
            }
        }

        val cyW = cos(yaw)
        val syW = sin(yaw)
        val wnX = nLocalX * cyW - nLocalZ * syW
        val wnZ = nLocalX * syW + nLocalZ * cyW
        val wnY = nLocalY

        pos.x += wnX * pen
        pos.y += wnY * pen
        pos.z += wnZ * pen
        if (wnY > bestUpY) {
            outNormal.set(wnX, wnY, wnZ).nor()
        }
        return true
    }

    fun resolvePlatforms(pos: Vector3, radius: Float, outNormal: Vector3): Boolean {
        if (!solidsActive) return false
        var hitAny = false
        outNormal.setZero()
        lastSupport = null
        var bestUpY = -2f

        for (p in platforms) {
            if (!p.isSolid) continue
            val dx = pos.x - p.x
            val dz = pos.z - p.z
            val maxH = p.radius + radius
            if (dx * dx + dz * dz > maxH * maxH) continue

            val halfT = p.thickness * 0.5f
            val dy = pos.y - p.y
            if (abs(dy) > halfT + radius) continue

            val horizDist = sqrt(dx * dx + dz * dz)
            val clampedH = horizDist.coerceAtMost(p.radius)
            val qx = if (horizDist > 1e-5f) dx * (clampedH / horizDist) else 0f
            val qz = if (horizDist > 1e-5f) dz * (clampedH / horizDist) else 0f
            val qy = MathUtils.clamp(dy, -halfT, halfT)

            val rx = dx - qx
            val ry = dy - qy
            val rz = dz - qz
            val d2 = rx * rx + ry * ry + rz * rz
            if (d2 >= radius * radius) continue

            val pen: Float
            val nx: Float
            val ny: Float
            val nz: Float
            if (d2 > 1e-7f) {
                val d = sqrt(d2)
                pen = radius - d
                nx = rx / d; ny = ry / d; nz = rz / d
            } else {
                val topDist = halfT - dy
                val botDist = halfT + dy
                val sideDist = p.radius - horizDist
                when {
                    topDist <= botDist && topDist <= sideDist -> {
                        pen = topDist + radius; nx = 0f; ny = 1f; nz = 0f
                    }
                    botDist <= sideDist -> {
                        pen = botDist + radius; nx = 0f; ny = -1f; nz = 0f
                    }
                    else -> {
                        pen = sideDist + radius
                        if (horizDist > 1e-5f) {
                            nx = dx / horizDist; ny = 0f; nz = dz / horizDist
                        } else {
                            nx = 1f; ny = 0f; nz = 0f
                        }
                    }
                }
            }

            pos.x += nx * pen
            pos.y += ny * pen
            pos.z += nz * pen
            hitAny = true
            if (ny > bestUpY) {
                bestUpY = ny
                outNormal.set(nx, ny, nz).nor()
                if (ny > 0.55f) lastSupport = p
            }
        }
        return hitAny
    }

    fun findTopSupport(feetPos: Vector3, margin: Float, maxUp: Float, maxDown: Float): SanctuaryPlatform? {
        if (!solidsActive) return null
        var best: SanctuaryPlatform? = null
        var bestDy = Float.MAX_VALUE
        for (p in platforms) {
            if (!p.isSolid) continue
            if (!p.containsHoriz(feetPos.x, feetPos.z, margin)) continue
            val diff = p.topY - feetPos.y
            if (diff in -maxDown..maxUp) {
                val d = abs(diff)
                if (d < bestDy) {
                    bestDy = d
                    best = p
                }
            }
        }
        return best
    }

    fun findStepUpTop(worldPos: Vector3, maxStepUp: Float, outTopPos: Vector3): SanctuaryPlatform? {
        if (!solidsActive) return null
        for (p in platforms) {
            if (!p.isSolid) continue
            val dx = worldPos.x - p.x
            val dz = worldPos.z - p.z
            val r = p.radius + 0.65f
            if (dx * dx + dz * dz > r * r) continue
            val diff = p.topY - worldPos.y
            if (diff in -0.25f..maxStepUp) {
                val hDist = sqrt(dx * dx + dz * dz)
                val targetR = hDist.coerceAtMost(p.radius * 0.88f)
                val sx = if (hDist > 1e-4f) p.x + dx * (targetR / hDist) else p.x
                val sz = if (hDist > 1e-4f) p.z + dz * (targetR / hDist) else p.z
                outTopPos.set(sx, p.topY, sz)
                return p
            }
        }
        return null
    }

    private fun approachAngle(cur: Float, target: Float, maxStep: Float): Float {
        var diff = (target - cur) % MathUtils.PI2
        if (diff > MathUtils.PI) diff -= MathUtils.PI2
        if (diff < -MathUtils.PI) diff += MathUtils.PI2
        return if (abs(diff) <= maxStep) target else cur + MathUtils.clamp(diff, -maxStep, maxStep)
    }

    companion object {
        const val SANCTUARY_Z = 92f
        const val CLEAR_RADIUS = 30f
        const val OPEN_BEAM_RANGE = 56f

        fun stepToYaw(step: Int): Float = when (step and 3) {
            0 -> 0f
            1 -> -MathUtils.HALF_PI
            2 -> MathUtils.PI
            else -> MathUtils.HALF_PI
        }

        fun stepDirX(step: Int): Float = when (step and 3) {
            1 -> -1f
            3 -> 1f
            else -> 0f
        }

        fun stepDirZ(step: Int): Float = when (step and 3) {
            0 -> 1f
            2 -> -1f
            else -> 0f
        }
    }
}
