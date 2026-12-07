package jam.ancient.world

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class InteractKind {
    PYLON,
    GEAR_CRANK,
    DRAG_BLOCK,
    SWORD_ALTAR,
}

class InteractTarget(
    val kind: InteractKind,
    val index: Int,
    val pos: Vector3,
    val radius: Float,
    val areaId: Int,
)

class BeamSegment(
    val start: Vector3 = Vector3(),
    val end: Vector3 = Vector3(),
    var active: Boolean = false,
    var fadesOut: Boolean = false,
    var grand: Boolean = false,
)

class AreaClearZone(
    val x: Float,
    val z: Float,
    val radius: Float,
)

class SanctuaryArea(
    val id: Int,
    val name: String,
    val centerX: Float,
    val centerZ: Float,
    val refY: Float,
    val clearRadius: Float,
)

class AreaBox(
    val box: SolidBox,
    val areaId: Int,
    val drawCap: Boolean = true,
)

class SunSource(
    val id: String,
    val pos: Vector3,
    val dirStep: Int,
    val areaId: Int,
)

class PylonNode(
    val id: String,
    val pos: Vector3,
    val defaultStep: Int,
    val areaId: Int,
    val isSplitter: Boolean = false,
    val startsLocked: Boolean = false,
    val isBeacon: Boolean = false,
    val beaconStep: Int = 0,
) {
    var step = defaultStep
    var angle = IntroSanctuary.stepToYaw(defaultStep)
    var lit = false
    var unlocked = !startsLocked

    fun reset() {
        step = defaultStep
        angle = IntroSanctuary.stepToYaw(defaultStep)
        lit = false
        unlocked = !startsLocked
    }
}

class RelayCrystal(
    val id: String,
    val pos: Vector3,
    val areaId: Int,
    val isLockReceiver: Boolean = false,
    val conduitTarget: Vector3? = null,
) {
    var lit = false

    fun reset() {
        lit = false
    }
}

class StoneShutter(
    val id: String,
    val basePos: Vector3, // x, floorY, z
    val halfX: Float,
    val halfZ: Float,
    val height: Float,
    val requiredPlateIds: IntArray,
    val areaId: Int,
    val blockPoint: Vector3 = Vector3(),
) {
    var open = 0f
    var blockingBeam = false
    val isOpenForBeam: Boolean get() = open > 0.55f
    val currentCenterY: Float get() = basePos.y + height * 0.5f - open * (height + 0.15f)

    fun reset() {
        open = 0f
        blockingBeam = false
    }
}

class GearAssembly(
    val id: String,
    val center: Vector3,
    val yaw: Float,
    val ringCount: Int,
    val defaultSteps: IntArray,
    val radii: FloatArray,
    val blockPoint: Vector3,
    val areaId: Int,
) {
    val steps = defaultSteps.copyOf()
    val angles = FloatArray(ringCount) { defaultSteps[it] * MathUtils.HALF_PI }
    var blocked = false
    val aligned: Boolean get() = steps.all { it == 0 }

    fun reset() {
        for (i in 0 until ringCount) {
            steps[i] = defaultSteps[i]
            angles[i] = steps[i] * MathUtils.HALF_PI
        }
        blocked = false
    }

    fun solve() {
        for (i in 0 until ringCount) {
            steps[i] = 0
            angles[i] = 0f
        }
        blocked = false
    }
}

class AxleCrank(
    val id: String,
    val pos: Vector3,
    val gearIndex: Int,
    val deltas: IntArray,
    val startsLocked: Boolean,
    val areaId: Int,
) {
    var unlocked = !startsLocked
    var spinAngle = 0f

    fun reset() {
        unlocked = !startsLocked
        spinAngle = 0f
    }
}

/** Heavy Zelda-style stone & bronze Rune Cube that can be grabbed/dragged with [E], ridden on Elevators, dropped off ledges, and placed on Pressure Plates. */
class DraggableBlock(
    val id: Int,
    val homePos: Vector3,
    val halfSize: Float = 0.78f,
    val areaCenterX: Float = homePos.x,
    val areaCenterZ: Float = homePos.z,
    val areaBoundRadius: Float = 24f,
    val areaId: Int = 0,
) {
    val pos = Vector3(homePos)
    var velY = 0f
    var onGround = true
    var justLanded = false
    var onPlate = false
    var ridingPlatform: SanctuaryPlatform? = null

    fun reset() {
        pos.set(homePos)
        velY = 0f
        onGround = true
        justLanded = false
        onPlate = false
        ridingPlatform = null
    }
}

/** Floor- or terrace-mounted bronze weight plate depressed by the player OR any heavy [DraggableBlock]. */
class PressurePlate(
    val id: Int,
    val x: Float,
    val z: Float,
    val baseY: Float,
    val radius: Float = 1.65f,
    val conduitTarget: Vector3,
    val areaId: Int = 0,
    val elevated: Boolean = false,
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

/** Rising levitating stone slab OR flush-docking Cube Elevator lift belonging to the sanctuary complex. */
class SanctuaryPlatform(
    val x: Float,
    val z: Float,
    val restY: Float,
    val activeY: Float,
    val radius: Float,
    val thickness: Float,
    val phase: Float,
    val powerKey: String,
    val areaId: Int,
    val isElevator: Boolean = false,
) {
    var y = restY
        private set
    var prevY = restY
        private set
    var reveal = 0f
        private set
    var poweredNow = false
        private set

    val dy: Float get() = y - prevY
    val topY: Float get() = y + thickness * 0.5f
    val isSolid: Boolean get() = isElevator || reveal > 0.25f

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
        poweredNow = false
    }

    fun update(dt: Float, time: Float, powered: Boolean) {
        prevY = y
        poweredNow = powered
        val target = if (powered) 1f else 0f
        val rate = if (isElevator) 0.72f else if (powered) 1.35f else 1.8f
        reveal = if (reveal < target) min(target, reveal + dt * rate) else max(target, reveal - dt * rate)
        val smooth = reveal * reveal * (3f - 2f * reveal)
        val bob = if (isElevator) 0f else sin(time * 1.45f + phase) * 0.14f * smooth
        y = restY + (activeY - restY) * smooth + bob
    }
}

/**
 * Grand 4-Area Ancient Machinery Sanctuary Complex (~15–20+ minutes of wordless 3D puzzle gameplay):
 *
 * - **Area 0 (Central Sanctuary Hub)**: Holds the Relic Blade Altar locked by 3 Wing Seals + the Final Convergence Lock.
 *   Three ancient bronze conduit avenues radiate East, West, and North to the 3 Outer Precincts.
 * - **Area 1 (East — The Solar Colonnade)**: 2-tier sunlit colonnade with Stone Shutters, a powered Cube Elevator,
 *   5 Pylons including a 90° Dual-Output Splitter Prism that simultaneously unchains & powers the East Wing Beacon.
 * - **Area 2 (West — The Clockwork Foundry)**: Colossal 3-Ring Coupled Astrolabe Cogwheel driven by 3 cranks
 *   (A: +1,+1,0; B: 0,+1,+2 [locked]; C: +2,0,+1 [high gantry]), unlocked via a Dual-Plate Vault, Alcove Cube Drop,
 *   and dual-purpose routing Pylon W1.
 * - **Area 3 (North — The Sun Observatory)**: 3-tier stepped ziggurat (`0m / +4.2m / +8.4m`) with a Ground Cube Vault,
 *   West & East Ground Elevators, a jumping-only Mid Stepping Pier, a Mid-Tier Shutter, and a 2-stage Upper Crown Elevator
 *   that must be cycled down & up to hoist a Rune Cube to the `+8.4m` Crown Shield before firing the North Wing Beacon.
 * - **Central Convergence Finale**: All 3 grand sky-beams converge onto the Hub North Prism and unchain the Hub West Crank.
 *   Align the Central Twin Meshed Giant Cogwheel & aim the Hub North Prism South -> Unseal & Pull the Relic Blade!
 */
class IntroSanctuary {
    val centerX: Float = HUB_X
    val centerZ: Float = SANCTUARY_Z
    val refY: Float

    val areas = mutableListOf<SanctuaryArea>()
    val areaBoxes = mutableListOf<AreaBox>()
    val solidBoxes = mutableListOf<SolidBox>()
    val platforms = mutableListOf<SanctuaryPlatform>()
    val blocks = mutableListOf<DraggableBlock>()
    val plates = mutableListOf<PressurePlate>()
    val sources = mutableListOf<SunSource>()
    val pylons = mutableListOf<PylonNode>()
    val relays = mutableListOf<RelayCrystal>()
    val shutters = mutableListOf<StoneShutter>()
    val gears = mutableListOf<GearAssembly>()
    val cranks = mutableListOf<AxleCrank>()
    val beams = Array(MAX_BEAMS) { BeamSegment() }
    val causeways = mutableListOf<Pair<Vector3, Vector3>>()

    // Named Hub key positions used by camera, cinematic, and renderer
    val spawnPos = Vector3()
    val altarPos = Vector3()
    val bladePos = Vector3()
    val cagedCorePos = Vector3()
    val hubEastSpirePos = Vector3()
    val hubWestSpirePos = Vector3()
    val hubNorthPrismPos = Vector3()
    val gearCenter = Vector3()
    val westCrankPos = Vector3()
    val eastCrankPos = Vector3()

    // Named indices into our data-driven lists
    private var idxPyHubNorth = 0
    private var idxPyE1 = 0
    private var idxPyE2 = 0
    private var idxPyE3 = 0
    private var idxPyE4Split = 0
    private var idxPyE5Beacon = 0
    private var idxPyW1 = 0
    private var idxPyN1 = 0
    private var idxPyN2 = 0
    private var idxPyN3 = 0
    private var idxPyN4 = 0
    private var idxPyN5Beacon = 0

    private var idxGearHub = 0
    private var idxGearWest = 0
    private var idxCrankHubW = 0
    private var idxCrankHubE = 0
    private var idxCrankWA = 0
    private var idxCrankWB = 0
    private var idxCrankWC = 0

    private var idxShE1 = 0
    private var idxShE2 = 0
    private var idxShW1 = 0
    private var idxShN0 = 0
    private var idxShN1 = 0
    private var idxShN2 = 0

    private var idxRelHubE = 0
    private var idxRelHubW = 0
    private var idxRelELift = 0
    private var idxRelETower = 0
    private var idxRelELock = 0
    private var idxRelWBeacon = 0
    private var idxRelWLock = 0
    private var idxRelWGantry = 0
    private var idxRelNWest = 0
    private var idxRelNEast = 0
    private var idxRelNCrown = 0

    private var idxSrcE = 0
    private var idxSrcWMain = 0
    private var idxSrcWSub = 0
    private var idxSrcN = 0

    /** False while the sanctuary ruins have lifted off to become part of the living Colossus. */
    var solidsActive = true
    var bladePullOffset = 0f

    // High-level puzzle progression flags
    var eastWingSolved = false
        private set
    var westWingSolved = false
        private set
    var northWingSolved = false
        private set
    val wingsSolvedCount: Int get() = (if (eastWingSolved) 1 else 0) + (if (westWingSolved) 1 else 0) + (if (northWingSolved) 1 else 0)
    val allWingsSolved: Boolean get() = eastWingSolved && westWingSolved && northWingSolved

    var solarSealOpen = false
        private set
    var altarUnsealed = false
        private set
    var bladePulled = false
        private set
    var unsealFlash = 0f
        private set

    // Convenience accessors for audio / HUD / inspector
    val hubGearAligned: Boolean get() = gears[idxGearHub].aligned
    val hubGearBlocked: Boolean get() = gears[idxGearHub].blocked
    val westGearAligned: Boolean get() = gears[idxGearWest].aligned
    val westCrankUnlocked: Boolean get() = cranks[idxCrankHubW].unlocked
    val eastWingBeaconUnlocked: Boolean get() = pylons[idxPyE5Beacon].unlocked
    val foundryCrankBUnlocked: Boolean get() = cranks[idxCrankWB].unlocked

    var lastSupport: SanctuaryPlatform? = null
        private set
    var grabbedBlock: DraggableBlock? = null
        private set

    val interactTargets = mutableListOf<InteractTarget>()
    var nearestInteract: InteractTarget? = null
        private set
    var nearLockedTarget = false
        private set

    // Power flags for platforms / elevators
    private val powerFlags = HashMap<String, Boolean>()
    // Spark points collected each beam recompute
    val activeSparkPoints = mutableListOf<Vector3>()
    // Rising slab sound trigger flags
    var justPoweredAnySlab = false
        private set
    var justUnchainedAnyLock = false
        private set
    var justSolvedAnyWing = false
        private set

    private val prevPowerFlags = HashMap<String, Boolean>()
    private val tmpSeg = Vector3()
    private val tmpToP = Vector3()

    init {
        val hubRefY = sampleAreaRefY(HUB_X, SANCTUARY_Z, 18f)
        val eastRefY = sampleAreaRefY(EAST_X, EAST_Z, 21f)
        val westRefY = sampleAreaRefY(WEST_X, WEST_Z, 21f)
        val northRefY = sampleAreaRefY(NORTH_X, NORTH_Z, 21f)
        refY = hubRefY

        areas += SanctuaryArea(AREA_HUB, "CENTRAL SANCTUM", HUB_X, SANCTUARY_Z, hubRefY, 26f)
        areas += SanctuaryArea(AREA_EAST, "SOLAR COLONNADE", EAST_X, EAST_Z, eastRefY, 28f)
        areas += SanctuaryArea(AREA_WEST, "CLOCKWORK FOUNDRY", WEST_X, WEST_Z, westRefY, 28f)
        areas += SanctuaryArea(AREA_NORTH, "SUN OBSERVATORY", NORTH_X, NORTH_Z, northRefY, 28f)

        val spawnZ = centerZ + 23f
        spawnPos.set(centerX, Terrain.height(centerX, spawnZ) + 0.85f, spawnZ)

        buildHub(areas[AREA_HUB])
        buildEastColonnade(areas[AREA_EAST])
        buildWestFoundry(areas[AREA_WEST])
        buildNorthObservatory(areas[AREA_NORTH])
        buildCauseways()
        buildInteractTargets()
        recomputeBeams(trackEvents = false)
        prevPowerFlags.clear()
        prevPowerFlags.putAll(powerFlags)
    }

    private fun sampleAreaRefY(cx: Float, cz: Float, r: Float): Float {
        var maxH = Terrain.height(cx, cz)
        val offsets = floatArrayOf(-r, -r * 0.5f, 0f, r * 0.5f, r)
        for (ox in offsets) for (oz in offsets) {
            val h = Terrain.height(cx + ox, cz + oz)
            if (h > maxH) maxH = h
        }
        return maxH + 0.45f
    }

    private fun addAnchoredBox(
        areaId: Int,
        cx: Float,
        topY: Float,
        cz: Float,
        hx: Float,
        hz: Float,
        yaw: Float = 0f,
        drawCap: Boolean = true,
    ) {
        var minGround = Terrain.height(cx, cz)
        minGround = min(minGround, Terrain.height(cx - hx, cz - hz))
        minGround = min(minGround, Terrain.height(cx + hx, cz - hz))
        minGround = min(minGround, Terrain.height(cx - hx, cz + hz))
        minGround = min(minGround, Terrain.height(cx + hx, cz + hz))
        val bottomY = minGround - 3.2f
        val height = max(0.8f, topY - bottomY)
        val box = SolidBox(cx, bottomY + height * 0.5f, cz, hx, height * 0.5f, hz, yaw)
        solidBoxes += box
        areaBoxes += AreaBox(box, areaId, drawCap)
    }

    private fun buildHub(a: SanctuaryArea) {
        val cx = a.centerX
        val cz = a.centerZ
        val y0 = a.refY

        // Courtyard floor slab + 4 cardinal stair aprons down to the desert floor
        addAnchoredBox(AREA_HUB, cx, y0, cz, 17.8f, 16.5f, drawCap = false)
        addAnchoredBox(AREA_HUB, cx, y0 - 0.65f, cz + 17.8f, 5.5f, 1.8f, drawCap = false) // South spawn entry
        addAnchoredBox(AREA_HUB, cx + 19.0f, y0 - 0.65f, cz, 1.8f, 4.5f, drawCap = false) // East causeway entry
        addAnchoredBox(AREA_HUB, cx - 19.0f, y0 - 0.65f, cz, 1.8f, 4.5f, drawCap = false) // West causeway entry
        addAnchoredBox(AREA_HUB, cx, y0 - 0.65f, cz - 17.8f, 4.5f, 1.8f, drawCap = false) // North causeway entry

        // Stepped Central Sword Altar dais
        altarPos.set(cx, y0, cz + 3f)
        bladePos.set(cx, y0 + 1.15f, cz + 3f)
        cagedCorePos.set(cx, y0 + 4.35f, cz + 3f)
        addAnchoredBox(AREA_HUB, altarPos.x, y0 + 0.55f, altarPos.z, 3.6f, 3.6f)
        addAnchoredBox(AREA_HUB, altarPos.x, y0 + 1.10f, altarPos.z, 2.0f, 2.0f)

        // East & West Hub Receiver Spires (catching the grand sky-beams from East Colonnade & West Foundry!)
        hubEastSpirePos.set(cx + 15.5f, y0 + 7.20f, cz)
        hubWestSpirePos.set(cx - 15.5f, y0 + 7.20f, cz)
        addAnchoredBox(AREA_HUB, hubEastSpirePos.x, y0 + 6.45f, hubEastSpirePos.z, 1.55f, 1.55f)
        addAnchoredBox(AREA_HUB, hubWestSpirePos.x, y0 + 6.45f, hubWestSpirePos.z, 1.55f, 1.55f)
        idxRelHubE = relays.size
        relays += RelayCrystal("hub_east_spire", Vector3(hubEastSpirePos), AREA_HUB)
        idxRelHubW = relays.size
        relays += RelayCrystal("hub_west_spire", Vector3(hubWestSpirePos), AREA_HUB, isLockReceiver = true)

        // North Prism Arch Tower (receives all 3 converging Wing Beams!)
        hubNorthPrismPos.set(cx, y0 + 7.20f, cz - 13.5f)
        addAnchoredBox(AREA_HUB, hubNorthPrismPos.x, y0 + 5.60f, hubNorthPrismPos.z, 3.0f, 2.8f)
        addAnchoredBox(AREA_HUB, hubNorthPrismPos.x, y0 + 6.45f, hubNorthPrismPos.z, 0.92f, 0.92f)
        idxPyHubNorth = pylons.size
        pylons += PylonNode("py_hub_north", Vector3(hubNorthPrismPos), defaultStep = 2, areaId = AREA_HUB)

        // Hub Twin Meshed Giant Cogwheel + West (chained until West Wing solved!) & East Cranks
        gearCenter.set(cx, y0 + 3.30f, cz - 5.5f)
        westCrankPos.set(cx - 7.1f, y0 + 3.45f, cz - 5.5f)
        eastCrankPos.set(cx + 7.1f, y0 + 3.45f, cz - 5.5f)
        addAnchoredBox(AREA_HUB, cx - 7.6f, y0 + 2.8f, cz - 5.5f, 2.45f, 2.45f)
        addAnchoredBox(AREA_HUB, cx - 11.4f, y0 + 1.4f, cz - 4.2f, 1.55f, 1.65f, yaw = 0.12f)
        addAnchoredBox(AREA_HUB, cx + 7.6f, y0 + 2.8f, cz - 5.5f, 2.45f, 2.45f)
        addAnchoredBox(AREA_HUB, cx + 11.4f, y0 + 1.4f, cz - 4.2f, 1.55f, 1.65f, yaw = -0.12f)
        solidBoxes += SolidBox(gearCenter.x, gearCenter.y, gearCenter.z, 4.45f, 4.45f, 0.72f, 0f)

        val tGear = (gearCenter.z - hubNorthPrismPos.z) / (cagedCorePos.z - hubNorthPrismPos.z)
        val hubGearBlock = Vector3(
            hubNorthPrismPos.x,
            hubNorthPrismPos.y + (cagedCorePos.y - hubNorthPrismPos.y) * tGear,
            gearCenter.z,
        )
        idxGearHub = gears.size
        gears += GearAssembly(
            id = "gear_hub",
            center = Vector3(gearCenter),
            yaw = 0f,
            ringCount = 2,
            defaultSteps = intArrayOf(1, 1),
            radii = floatArrayOf(3.72f, 2.45f),
            blockPoint = hubGearBlock,
            areaId = AREA_HUB,
        )
        idxCrankHubW = cranks.size
        cranks += AxleCrank("crank_hub_w", Vector3(westCrankPos), idxGearHub, intArrayOf(1, 2), startsLocked = true, areaId = AREA_HUB)
        idxCrankHubE = cranks.size
        cranks += AxleCrank("crank_hub_e", Vector3(eastCrankPos), idxGearHub, intArrayOf(0, 1), startsLocked = false, areaId = AREA_HUB)

        // Entrance wayfinder obelisk framing pillars
        addAnchoredBox(AREA_HUB, cx - 13.5f, y0 + 4.2f, cz + 14.5f, 1.15f, 1.15f)
        addAnchoredBox(AREA_HUB, cx + 13.5f, y0 + 4.2f, cz + 14.5f, 1.15f, 1.15f)

        // Awakening Hub Climbing Slabs up to the North Prism Tower (wake once ANY wing lights up!)
        platforms += SanctuaryPlatform(cx + 12.8f, cz - 1.5f, y0 - 1.1f, y0 + 2.0f, 2.35f, 0.85f, 0.2f, "hub_stairs", AREA_HUB)
        platforms += SanctuaryPlatform(cx + 11.4f, cz - 7.8f, y0 - 1.1f, y0 + 3.8f, 2.35f, 0.85f, 1.5f, "hub_stairs", AREA_HUB)
        platforms += SanctuaryPlatform(cx + 6.0f, cz - 13.0f, y0 - 1.1f, y0 + 5.2f, 2.40f, 0.85f, 2.7f, "hub_stairs", AREA_HUB)
    }

    private fun buildEastColonnade(a: SanctuaryArea) {
        val ex = a.centerX
        val ez = a.centerZ
        val y0 = a.refY

        // Main courtyard stone platform + West entry stair apron
        addAnchoredBox(AREA_EAST, ex, y0, ez, 21.0f, 17.0f, drawCap = false)
        addAnchoredBox(AREA_EAST, ex - 22.2f, y0 - 0.65f, ez, 1.8f, 5.2f, drawCap = false)

        // Monumental framing colonnade gate pillars on West entry
        addAnchoredBox(AREA_EAST, ex - 19.5f, y0 + 4.6f, ez - 6.0f, 1.1f, 1.1f)
        addAnchoredBox(AREA_EAST, ex - 19.5f, y0 + 4.6f, ez + 6.0f, 1.1f, 1.1f)

        // 1. East Sun-Magnifier Lens (shoots East along z = +12)
        val srcPos = Vector3(ex - 14.0f, y0 + 2.45f, ez + 12.0f)
        addAnchoredBox(AREA_EAST, srcPos.x, y0 + 1.65f, srcPos.z, 1.45f, 1.45f)
        idxSrcE = sources.size
        sources += SunSource("src_east", srcPos, dirStep = 3, areaId = AREA_EAST)

        // 2. Shutter E1 + Plate 0 (E1) + Cube 0 (E1)
        val shE1Pos = Vector3(ex - 4.0f, y0, ez + 12.0f)
        idxShE1 = shutters.size
        shutters += StoneShutter(
            id = "sh_e1",
            basePos = shE1Pos,
            halfX = 0.72f,
            halfZ = 1.65f,
            height = 3.65f,
            requiredPlateIds = intArrayOf(0),
            areaId = AREA_EAST,
            blockPoint = Vector3(shE1Pos.x - 0.78f, srcPos.y, shE1Pos.z),
        )
        plates += PressurePlate(0, ex - 10.0f, ez + 14.5f, y0 + 0.08f, 1.65f, Vector3(shE1Pos.x, y0 + 0.12f, shE1Pos.z), AREA_EAST)
        blocks += DraggableBlock(0, Vector3(ex - 14.0f, y0 + 0.78f, ez + 4.5f), areaCenterX = ex, areaCenterZ = ez, areaBoundRadius = 23.5f, areaId = AREA_EAST)

        // 3. Ground Pylon E1 (aims North -> Relay E-Lift, OR East -> Pylon E2)
        val pyE1Pos = Vector3(ex + 6.0f, y0 + 2.45f, ez + 12.0f)
        addAnchoredBox(AREA_EAST, pyE1Pos.x, y0 + 1.55f, pyE1Pos.z, 1.35f, 1.35f)
        idxPyE1 = pylons.size
        pylons += PylonNode("py_e1", pyE1Pos, defaultStep = 0, areaId = AREA_EAST)

        // 4. North Colonnade Terrace (+5.2m) + Relay E-Lift + Flush Cube Elevator + High Plate 1 (E2)
        addAnchoredBox(AREA_EAST, ex + 4.0f, y0 + 5.20f, ez - 12.0f, 6.0f, 3.2f)
        val relELiftPos = Vector3(ex + 6.0f, y0 + 2.45f, ez - 8.5f)
        addAnchoredBox(AREA_EAST, relELiftPos.x, y0 + 1.55f, relELiftPos.z, 1.0f, 0.9f)
        idxRelELift = relays.size
        relays += RelayCrystal("rel_e_lift", relELiftPos, AREA_EAST)

        // Flush Cube Elevator on West edge of North Balcony (`x = ex - 3.8`, overlaps balcony edge `ex - 2.0` by 0.5m!)
        platforms += SanctuaryPlatform(
            ex - 3.8f, ez - 10.5f,
            restY = y0 + 0.04f - 0.425f,
            activeY = y0 + 5.20f - 0.425f,
            radius = 2.30f, thickness = 0.85f, phase = 0.0f,
            powerKey = "e_lift", areaId = AREA_EAST, isElevator = true,
        )
        // Climbing slabs up to East side of North Balcony
        platforms += SanctuaryPlatform(ex + 11.4f, ez - 4.2f, y0 - 1.1f, y0 + 2.1f, 2.30f, 0.85f, 0.6f, "e_lift", AREA_EAST)
        platforms += SanctuaryPlatform(ex + 11.4f, ez - 10.2f, y0 - 1.1f, y0 + 4.0f, 2.35f, 0.85f, 1.9f, "e_lift", AREA_EAST)

        // High Plate 1 (E2) on North Balcony -> opens Shutter E2!
        val shE2Pos = Vector3(ex + 15.0f, y0, ez + 6.0f)
        plates += PressurePlate(
            1, ex + 6.5f, ez - 12.2f, y0 + 5.28f, 1.65f,
            Vector3(shE2Pos.x, y0 + 0.12f, shE2Pos.z), AREA_EAST, elevated = true,
        )
        // Cube 1 (E2) starts on ground floor in SE court
        blocks += DraggableBlock(1, Vector3(ex + 11.5f, y0 + 0.78f, ez + 14.5f), areaCenterX = ex, areaCenterZ = ez, areaBoundRadius = 23.5f, areaId = AREA_EAST)

        // 5. Ground Pylon E2 + Shutter E2 + East Relay Tower + High Pylon E3
        val pyE2Pos = Vector3(ex + 15.0f, y0 + 2.45f, ez + 12.0f)
        addAnchoredBox(AREA_EAST, pyE2Pos.x, y0 + 1.55f, pyE2Pos.z, 1.35f, 1.35f)
        idxPyE2 = pylons.size
        pylons += PylonNode("py_e2", pyE2Pos, defaultStep = 1, areaId = AREA_EAST)

        idxShE2 = shutters.size
        shutters += StoneShutter(
            id = "sh_e2",
            basePos = shE2Pos,
            halfX = 1.65f,
            halfZ = 0.72f,
            height = 3.65f,
            requiredPlateIds = intArrayOf(1),
            areaId = AREA_EAST,
            blockPoint = Vector3(shE2Pos.x, pyE2Pos.y, shE2Pos.z + 0.78f),
        )

        val relETowerPos = Vector3(ex + 15.0f, y0 + 2.45f, ez)
        idxRelETower = relays.size
        relays += RelayCrystal("rel_e_tower", relETowerPos, AREA_EAST)

        val pyE3Pos = Vector3(ex + 15.0f, y0 + 7.20f, ez)
        addAnchoredBox(AREA_EAST, pyE3Pos.x, y0 + 5.60f, pyE3Pos.z, 2.85f, 2.85f)
        addAnchoredBox(AREA_EAST, pyE3Pos.x, y0 + 6.45f, pyE3Pos.z, 0.92f, 0.92f)
        idxPyE3 = pylons.size
        pylons += PylonNode("py_e3", pyE3Pos, defaultStep = 3, areaId = AREA_EAST)

        // Slabs ascending to East Tower Balcony + Bridge 1 to Center High Splitter
        platforms += SanctuaryPlatform(ex + 18.8f, ez + 5.6f, y0 - 1.1f, y0 + 2.15f, 2.35f, 0.85f, 0.3f, "e_tower", AREA_EAST)
        platforms += SanctuaryPlatform(ex + 18.8f, ez + 0.6f, y0 - 1.1f, y0 + 4.20f, 2.35f, 0.85f, 1.6f, "e_tower", AREA_EAST)
        platforms += SanctuaryPlatform(ex + 8.0f, ez, y0 - 1.1f, y0 + 5.20f, 2.35f, 0.85f, 2.5f, "e_tower", AREA_EAST)

        // 6. High 90° Dual-Output Splitter Prism E4 (at Center Arch) + Lock Crystal + East Wing Beacon Turret E5!
        val pyE4Pos = Vector3(ex + 1.0f, y0 + 7.20f, ez)
        addAnchoredBox(AREA_EAST, pyE4Pos.x, y0 + 5.60f, pyE4Pos.z, 2.65f, 2.65f)
        addAnchoredBox(AREA_EAST, pyE4Pos.x, y0 + 6.45f, pyE4Pos.z, 0.92f, 0.92f)
        idxPyE4Split = pylons.size
        pylons += PylonNode("py_e4_split", pyE4Pos, defaultStep = 3, areaId = AREA_EAST, isSplitter = true)

        val lockEPos = Vector3(ex + 1.0f, y0 + 7.20f, ez - 14.3f)
        addAnchoredBox(AREA_EAST, lockEPos.x, y0 + 6.45f, lockEPos.z, 0.95f, 0.95f)
        val pyE5Pos = Vector3(ex - 14.0f, y0 + 7.20f, ez)
        idxRelELock = relays.size
        relays += RelayCrystal("rel_e_lock", lockEPos, AREA_EAST, isLockReceiver = true, conduitTarget = Vector3(pyE5Pos))

        addAnchoredBox(AREA_EAST, pyE5Pos.x, y0 + 5.60f, pyE5Pos.z, 2.70f, 2.70f)
        addAnchoredBox(AREA_EAST, pyE5Pos.x, y0 + 6.45f, pyE5Pos.z, 0.92f, 0.92f)
        idxPyE5Beacon = pylons.size
        pylons += PylonNode(
            id = "py_e5_beacon",
            pos = pyE5Pos,
            defaultStep = 2,
            areaId = AREA_EAST,
            startsLocked = true,
            isBeacon = true,
            beaconStep = 1, // West -> shoots straight into Hub East Spire!
        )

        // Bridge 2 from Splitter E4 to East Wing Beacon E5 (wakes once Lock Crystal is lit!)
        platforms += SanctuaryPlatform(ex - 6.5f, ez, y0 - 1.1f, y0 + 5.20f, 2.35f, 0.85f, 1.1f, "e_bridge2", AREA_EAST)
    }

    private fun buildWestFoundry(a: SanctuaryArea) {
        val wx = a.centerX
        val wz = a.centerZ
        val y0 = a.refY

        // Main Foundry courtyard stone platform + East entry apron facing Hub
        addAnchoredBox(AREA_WEST, wx, y0, wz, 21.0f, 17.0f, drawCap = false)
        addAnchoredBox(AREA_WEST, wx + 22.2f, y0 - 0.65f, wz, 1.8f, 5.2f, drawCap = false)

        // Monumental Foundry entry pillars
        addAnchoredBox(AREA_WEST, wx + 19.5f, y0 + 4.6f, wz - 6.0f, 1.1f, 1.1f)
        addAnchoredBox(AREA_WEST, wx + 19.5f, y0 + 4.6f, wz + 6.0f, 1.1f, 1.1f)

        // 1. Main West Sun-Magnifier Lens (tall monolith shooting East straight through 3-Ring Astrolabe Gear!)
        val mainSrcPos = Vector3(wx - 16.0f, y0 + 7.20f, wz)
        addAnchoredBox(AREA_WEST, mainSrcPos.x, y0 + 6.30f, mainSrcPos.z, 1.60f, 1.60f)
        idxSrcWMain = sources.size
        sources += SunSource("src_west_main", mainSrcPos, dirStep = 3, areaId = AREA_WEST)

        // 2. Colossal 3-Ring Coupled Astrolabe Cogwheel + West Wing Beacon Crystal
        val wGearCenter = Vector3(wx - 2.0f, y0 + 4.10f, wz)
        solidBoxes += SolidBox(wGearCenter.x, wGearCenter.y, wGearCenter.z, 0.85f, 4.55f, 4.55f, 0f)
        idxGearWest = gears.size
        gears += GearAssembly(
            id = "gear_west",
            center = wGearCenter,
            yaw = MathUtils.HALF_PI,
            ringCount = 3,
            defaultSteps = intArrayOf(3, 3, 1), // Unique mod-4 solution: 3xA + 2xB + 3xC = (0,0,0)
            radii = floatArrayOf(4.20f, 3.05f, 1.95f),
            blockPoint = Vector3(wGearCenter.x - 0.90f, y0 + 7.20f, wGearCenter.z),
            areaId = AREA_WEST,
        )

        val wBeaconPos = Vector3(wx + 14.0f, y0 + 7.20f, wz)
        addAnchoredBox(AREA_WEST, wBeaconPos.x, y0 + 6.35f, wBeaconPos.z, 1.55f, 1.55f)
        idxRelWBeacon = relays.size
        relays += RelayCrystal("rel_w_beacon", wBeaconPos, AREA_WEST)

        // 3. Three Foundry Axle Cranks on 3 distinct platforms!
        // Crank W-A (South Cradle, unlocked): Outer+1, Mid+1, Inner+0
        addAnchoredBox(AREA_WEST, wx - 2.0f, y0 + 2.80f, wz + 8.2f, 2.65f, 2.65f)
        addAnchoredBox(AREA_WEST, wx + 2.2f, y0 + 1.40f, wz + 9.0f, 1.55f, 1.60f, yaw = 0.14f)
        idxCrankWA = cranks.size
        cranks += AxleCrank("crank_w_a", Vector3(wx - 2.0f, y0 + 3.45f, wz + 7.6f), idxGearWest, intArrayOf(1, 1, 0), startsLocked = false, areaId = AREA_WEST)

        // Crank W-B (North Cradle, LOCKED by crimson chains!): Outer+0, Mid+1, Inner+2
        addAnchoredBox(AREA_WEST, wx - 2.0f, y0 + 2.80f, wz - 8.2f, 2.65f, 2.65f)
        addAnchoredBox(AREA_WEST, wx + 2.2f, y0 + 1.40f, wz - 9.0f, 1.55f, 1.60f, yaw = -0.14f)
        val crankWBPos = Vector3(wx - 2.0f, y0 + 3.45f, wz - 7.6f)
        idxCrankWB = cranks.size
        cranks += AxleCrank("crank_w_b", crankWBPos, idxGearWest, intArrayOf(0, 1, 2), startsLocked = true, areaId = AREA_WEST)

        // Crank W-C (High South-West Gantry, +6.0m, reachable via awakened Gantry Slabs!): Outer+2, Mid+0, Inner+1
        addAnchoredBox(AREA_WEST, wx - 11.5f, y0 + 6.00f, wz + 10.5f, 2.85f, 2.65f)
        idxCrankWC = cranks.size
        cranks += AxleCrank("crank_w_c", Vector3(wx - 11.5f, y0 + 6.65f, wz + 10.5f), idxGearWest, intArrayOf(2, 0, 1), startsLocked = false, areaId = AREA_WEST)

        // 4. Foundry Sub-Puzzle: Dual-Plate Shutter + High Alcove Cube Drop + Routing Pylon W1
        val subSrcPos = Vector3(wx + 14.0f, y0 + 2.45f, wz - 13.0f)
        addAnchoredBox(AREA_WEST, subSrcPos.x, y0 + 1.65f, subSrcPos.z, 1.40f, 1.40f)
        idxSrcWSub = sources.size
        sources += SunSource("src_west_sub", subSrcPos, dirStep = 1, areaId = AREA_WEST)

        val shW1Pos = Vector3(wx + 5.0f, y0, wz - 13.0f)
        idxShW1 = shutters.size
        shutters += StoneShutter(
            id = "sh_w1",
            basePos = shW1Pos,
            halfX = 0.72f,
            halfZ = 1.65f,
            height = 3.65f,
            requiredPlateIds = intArrayOf(2, 3), // BOTH Plates W1 & W2 required!
            areaId = AREA_WEST,
            blockPoint = Vector3(shW1Pos.x + 0.78f, subSrcPos.y, shW1Pos.z),
        )
        plates += PressurePlate(2, wx + 9.5f, wz - 7.5f, y0 + 0.08f, 1.65f, Vector3(shW1Pos.x, y0 + 0.12f, shW1Pos.z), AREA_WEST)
        plates += PressurePlate(3, wx + 4.5f, wz - 7.5f, y0 + 0.08f, 1.65f, Vector3(shW1Pos.x, y0 + 0.12f, shW1Pos.z), AREA_WEST)

        // Cube 2 (W1) on ground SE court
        blocks += DraggableBlock(2, Vector3(wx + 11.5f, y0 + 0.78f, wz + 6.2f), areaCenterX = wx, areaCenterZ = wz, areaBoundRadius = 23.5f, areaId = AREA_WEST)

        // Stepping Pier + High SE Ruin Alcove (+4.4m) holding Cube 3 (W2)!
        addAnchoredBox(AREA_WEST, wx + 3.6f, y0 + 3.50f, wz + 12.6f, 1.75f, 1.75f)
        addAnchoredBox(AREA_WEST, wx + 10.0f, y0 + 4.40f, wz + 13.0f, 2.55f, 2.55f)
        blocks += DraggableBlock(3, Vector3(wx + 10.0f, y0 + 4.40f + 0.78f, wz + 13.0f), areaCenterX = wx, areaCenterZ = wz, areaBoundRadius = 23.5f, areaId = AREA_WEST)

        // Foundry Pylon W1: West -> unchains Crank W-B! South -> wakes High Gantry Slabs to Crank W-C!
        val pyW1Pos = Vector3(wx - 11.5f, y0 + 2.45f, wz - 13.0f)
        addAnchoredBox(AREA_WEST, pyW1Pos.x, y0 + 1.55f, pyW1Pos.z, 1.35f, 1.35f)
        idxPyW1 = pylons.size
        pylons += PylonNode("py_w1", pyW1Pos, defaultStep = 2, areaId = AREA_WEST)

        val lockWPos = Vector3(wx - 17.5f, y0 + 2.45f, wz - 13.0f)
        addAnchoredBox(AREA_WEST, lockWPos.x, y0 + 1.55f, lockWPos.z, 1.25f, 1.25f)
        idxRelWLock = relays.size
        relays += RelayCrystal("rel_w_lock", lockWPos, AREA_WEST, isLockReceiver = true, conduitTarget = Vector3(crankWBPos))

        val relWGantryPos = Vector3(wx - 11.5f, y0 + 2.45f, wz + 4.5f)
        addAnchoredBox(AREA_WEST, relWGantryPos.x, y0 + 1.55f, relWGantryPos.z, 1.25f, 1.25f)
        idxRelWGantry = relays.size
        relays += RelayCrystal("rel_w_gantry", relWGantryPos, AREA_WEST)

        // 3 Floating Gantry Slabs ascending to High Gantry (`Crank W-C`)
        platforms += SanctuaryPlatform(wx - 16.0f, wz + 2.4f, y0 - 1.1f, y0 + 2.1f, 2.35f, 0.85f, 0.4f, "w_gantry", AREA_WEST)
        platforms += SanctuaryPlatform(wx - 16.5f, wz + 7.4f, y0 - 1.1f, y0 + 4.1f, 2.35f, 0.85f, 1.6f, "w_gantry", AREA_WEST)
        platforms += SanctuaryPlatform(wx - 15.8f, wz + 11.8f, y0 - 1.1f, y0 + 5.6f, 2.40f, 0.85f, 2.8f, "w_gantry", AREA_WEST)
    }

    private fun buildNorthObservatory(a: SanctuaryArea) {
        val nx = a.centerX
        val nz = a.centerZ
        val y0 = a.refY

        // 1. Ground Floor Courtyard + South entry apron facing Hub
        addAnchoredBox(AREA_NORTH, nx, y0, nz, 21.0f, 18.0f, drawCap = false)
        addAnchoredBox(AREA_NORTH, nx, y0 - 0.65f, nz + 19.2f, 5.5f, 1.8f, drawCap = false)

        // Framing Observatory South Gate pillars
        addAnchoredBox(AREA_NORTH, nx - 6.5f, y0 + 4.8f, nz + 16.8f, 1.15f, 1.15f)
        addAnchoredBox(AREA_NORTH, nx + 6.5f, y0 + 4.8f, nz + 16.8f, 1.15f, 1.15f)

        // 2. Stepped 3-Tier Ziggurat Architecture:
        //    - Mid-West Terrace (+4.2m): x [-16.5..-3.5], z [-8.5..+2.5]
        //    - Mid-East Terrace (+4.2m): x [+3.5..+16.5], z [-8.5..+2.5]
        //    - Central Mid Stepping Pier (+4.2m): x [-1.45..+1.45], z [-7.7..-4.7] (jump-only for player, cubes can't cross!)
        //    - Mid-Tier Shutter Plinth (+4.2m): x [-1.8..+1.8], z [-3.2..+0.2] (holds Shutter N1 cleanly)
        //    - Upper Observatory Crown (+8.4m): x [-7.5..+7.5], z [-17.0..-10.0]
        addAnchoredBox(AREA_NORTH, nx - 10.0f, y0 + 4.20f, nz - 3.0f, 6.5f, 5.5f)
        addAnchoredBox(AREA_NORTH, nx + 10.0f, y0 + 4.20f, nz - 3.0f, 6.5f, 5.5f)
        addAnchoredBox(AREA_NORTH, nx, y0 + 4.20f, nz - 6.2f, 1.45f, 1.50f)
        addAnchoredBox(AREA_NORTH, nx, y0 + 4.20f, nz - 1.5f, 1.75f, 1.65f)
        addAnchoredBox(AREA_NORTH, nx, y0 + 8.40f, nz - 13.5f, 7.5f, 3.5f)

        // 3. Ground Cube Vault (SW court) trapping Cube 5 (N2) behind Vault Shutter N0!
        //    Walls are 2.5m tall: player can always jump out easily (4m jump!), Rune Cube cannot!
        addAnchoredBox(AREA_NORTH, nx - 15.8f, y0 + 2.50f, nz + 13.0f, 0.60f, 3.2f)
        addAnchoredBox(AREA_NORTH, nx - 12.4f, y0 + 2.50f, nz + 16.2f, 3.4f, 0.60f)
        addAnchoredBox(AREA_NORTH, nx - 12.4f, y0 + 2.50f, nz + 9.8f, 3.4f, 0.60f)
        val shN0Pos = Vector3(nx - 9.0f, y0, nz + 13.0f)
        idxShN0 = shutters.size
        shutters += StoneShutter(
            id = "sh_n0",
            basePos = shN0Pos,
            halfX = 0.62f,
            halfZ = 2.65f,
            height = 2.60f,
            requiredPlateIds = intArrayOf(4),
            areaId = AREA_NORTH,
            blockPoint = Vector3(shN0Pos.x, y0 + 1.3f, shN0Pos.z),
        )
        plates += PressurePlate(4, nx - 3.5f, nz + 13.0f, y0 + 0.08f, 1.65f, Vector3(shN0Pos.x, y0 + 0.12f, shN0Pos.z), AREA_NORTH)
        blocks += DraggableBlock(4, Vector3(nx + 10.5f, y0 + 0.78f, nz + 13.0f), areaCenterX = nx, areaCenterZ = nz, areaBoundRadius = 24.0f, areaId = AREA_NORTH) // Cube N1 (free)
        blocks += DraggableBlock(5, Vector3(nx - 12.4f, y0 + 0.78f, nz + 13.0f), areaCenterX = nx, areaCenterZ = nz, areaBoundRadius = 24.0f, areaId = AREA_NORTH) // Cube N2 (inside vault)

        // 4. Ground Solar Chain along z = +5.8 (Sun-Lens -> Pylon N1 -> West Lift Relay OR Pylon N2 -> East Lift Relay)
        val srcNPos = Vector3(nx - 14.8f, y0 + 2.45f, nz + 5.8f)
        addAnchoredBox(AREA_NORTH, srcNPos.x, y0 + 1.65f, srcNPos.z, 1.35f, 1.35f)
        idxSrcN = sources.size
        sources += SunSource("src_north", srcNPos, dirStep = 3, areaId = AREA_NORTH)

        val pyN1Pos = Vector3(nx - 3.0f, y0 + 2.45f, nz + 5.8f)
        addAnchoredBox(AREA_NORTH, pyN1Pos.x, y0 + 1.55f, pyN1Pos.z, 1.35f, 1.35f)
        idxPyN1 = pylons.size
        pylons += PylonNode("py_n1", pyN1Pos, defaultStep = 0, areaId = AREA_NORTH)

        val relNWestPos = Vector3(nx - 3.0f, y0 + 2.45f, nz - 2.0f)
        addAnchoredBox(AREA_NORTH, relNWestPos.x, y0 + 1.55f, relNWestPos.z, 1.0f, 1.0f)
        idxRelNWest = relays.size
        relays += RelayCrystal("rel_n_west", relNWestPos, AREA_NORTH)

        // West Ground Flush Elevator (`x = -18.5`, overlaps Mid-West Terrace edge `-16.5` by 0.25m!) + 2 West Climbing Slabs
        platforms += SanctuaryPlatform(
            nx - 18.5f, nz - 3.0f,
            restY = y0 + 0.04f - 0.425f,
            activeY = y0 + 4.20f - 0.425f,
            radius = 2.25f, thickness = 0.85f, phase = 0.0f,
            powerKey = "n_west_lift", areaId = AREA_NORTH, isElevator = true,
        )
        platforms += SanctuaryPlatform(nx - 18.4f, nz + 1.8f, y0 - 1.1f, y0 + 1.85f, 2.25f, 0.85f, 0.5f, "n_west_lift", AREA_NORTH)
        platforms += SanctuaryPlatform(nx - 14.4f, nz + 3.6f, y0 - 1.1f, y0 + 3.30f, 2.25f, 0.85f, 1.7f, "n_west_lift", AREA_NORTH)

        val pyN2Pos = Vector3(nx + 12.0f, y0 + 2.45f, nz + 5.8f)
        addAnchoredBox(AREA_NORTH, pyN2Pos.x, y0 + 1.55f, pyN2Pos.z, 1.35f, 1.35f)
        idxPyN2 = pylons.size
        pylons += PylonNode("py_n2", pyN2Pos, defaultStep = 3, areaId = AREA_NORTH)

        val relNEastPos = Vector3(nx + 12.0f, y0 + 2.45f, nz + 2.2f)
        idxRelNEast = relays.size
        relays += RelayCrystal("rel_n_east", relNEastPos, AREA_NORTH)

        // East Ground Flush Elevator (`x = +18.5`, overlaps Mid-East Terrace edge `+16.5` by 0.25m!) + 2 East Climbing Slabs
        platforms += SanctuaryPlatform(
            nx + 18.5f, nz - 3.0f,
            restY = y0 + 0.04f - 0.425f,
            activeY = y0 + 4.20f - 0.425f,
            radius = 2.25f, thickness = 0.85f, phase = 0.0f,
            powerKey = "n_east_lift", areaId = AREA_NORTH, isElevator = true,
        )
        platforms += SanctuaryPlatform(nx + 18.4f, nz + 1.8f, y0 - 1.1f, y0 + 1.85f, 2.25f, 0.85f, 0.8f, "n_east_lift", AREA_NORTH)
        platforms += SanctuaryPlatform(nx + 14.8f, nz + 3.8f, y0 - 1.1f, y0 + 3.30f, 2.25f, 0.85f, 2.0f, "n_east_lift", AREA_NORTH)

        // 5. Mid-Tier Light Chain (+4.2m terraces): Mid-East Pylon N3 -> Shutter N1 -> Mid-West Pylon N4 -> Crown Relay!
        val shN1Pos = Vector3(nx, y0 + 4.20f, nz - 1.5f)
        idxShN1 = shutters.size
        shutters += StoneShutter(
            id = "sh_n1",
            basePos = shN1Pos,
            halfX = 0.72f,
            halfZ = 1.65f,
            height = 3.25f,
            requiredPlateIds = intArrayOf(5),
            areaId = AREA_NORTH,
            blockPoint = Vector3(shN1Pos.x + 0.78f, y0 + 6.20f, shN1Pos.z),
        )
        plates += PressurePlate(
            5, nx - 12.5f, nz - 5.5f, y0 + 4.28f, 1.65f,
            Vector3(shN1Pos.x, y0 + 4.35f, shN1Pos.z), AREA_NORTH, elevated = true,
        )

        val pyN3Pos = Vector3(nx + 12.0f, y0 + 6.20f, nz - 1.5f)
        addAnchoredBox(AREA_NORTH, pyN3Pos.x, y0 + 5.40f, pyN3Pos.z, 1.05f, 1.05f)
        idxPyN3 = pylons.size
        pylons += PylonNode("py_n3", pyN3Pos, defaultStep = 0, areaId = AREA_NORTH)

        val pyN4Pos = Vector3(nx - 8.0f, y0 + 6.20f, nz - 1.5f)
        addAnchoredBox(AREA_NORTH, pyN4Pos.x, y0 + 5.40f, pyN4Pos.z, 1.05f, 1.05f)
        idxPyN4 = pylons.size
        pylons += PylonNode("py_n4", pyN4Pos, defaultStep = 1, areaId = AREA_NORTH)

        val relNCrownPos = Vector3(nx - 8.0f, y0 + 6.20f, nz - 10.2f)
        idxRelNCrown = relays.size
        relays += RelayCrystal("rel_n_crown", relNCrownPos, AREA_NORTH)

        // 2nd-Stage Upper Crown Elevator: docks flush with Mid-East North edge (+4.24m) and rises to Upper Crown East edge (+8.40m)!
        platforms += SanctuaryPlatform(
            nx + 9.5f, nz - 10.5f,
            restY = y0 + 4.24f - 0.425f,
            activeY = y0 + 8.40f - 0.425f,
            radius = 2.25f, thickness = 0.85f, phase = 0.0f,
            powerKey = "n_crown_lift", areaId = AREA_NORTH, isElevator = true,
        )
        // 2 Upper West Climbing Slabs up to the +8.4m Observatory Crown
        platforms += SanctuaryPlatform(nx - 11.4f, nz - 10.4f, y0 + 2.8f, y0 + 6.10f, 2.25f, 0.85f, 0.9f, "n_crown_lift", AREA_NORTH)
        platforms += SanctuaryPlatform(nx - 9.0f, nz - 13.6f, y0 + 2.8f, y0 + 7.65f, 2.30f, 0.85f, 2.2f, "n_crown_lift", AREA_NORTH)

        // 6. Upper Observatory Crown (+8.4m): Crown Plate 6 (N2) -> Crown Solar Shield N2 -> North Wing Beacon Turret N5!
        val shN2Pos = Vector3(nx, y0 + 8.40f, nz - 9.8f)
        idxShN2 = shutters.size
        shutters += StoneShutter(
            id = "sh_n2",
            basePos = shN2Pos,
            halfX = 1.65f,
            halfZ = 0.65f,
            height = 3.20f,
            requiredPlateIds = intArrayOf(6),
            areaId = AREA_NORTH,
            blockPoint = Vector3(shN2Pos.x, y0 + 10.20f, shN2Pos.z - 0.72f),
        )
        plates += PressurePlate(
            6, nx + 4.5f, nz - 13.5f, y0 + 8.48f, 1.65f,
            Vector3(shN2Pos.x, y0 + 8.55f, shN2Pos.z), AREA_NORTH, elevated = true,
        )

        val pyN5Pos = Vector3(nx, y0 + 10.20f, nz - 13.5f)
        addAnchoredBox(AREA_NORTH, pyN5Pos.x, y0 + 9.45f, pyN5Pos.z, 1.05f, 1.05f)
        idxPyN5Beacon = pylons.size
        pylons += PylonNode(
            id = "py_n5_beacon",
            pos = pyN5Pos,
            defaultStep = 2,
            areaId = AREA_NORTH,
            isBeacon = true,
            beaconStep = 0, // South -> shoots straight into Hub North Prism!
        )
    }

    private fun buildCauseways() {
        causeways.clear()
        // East, West, and North visual bronze desert conduit avenues guiding the player straight from Hub to each Precinct
        causeways += Vector3(HUB_X + 18f, 0f, SANCTUARY_Z) to Vector3(EAST_X - 21f, 0f, EAST_Z)
        causeways += Vector3(HUB_X - 18f, 0f, SANCTUARY_Z) to Vector3(WEST_X + 21f, 0f, WEST_Z)
        causeways += Vector3(HUB_X, 0f, SANCTUARY_Z - 17f) to Vector3(NORTH_X, 0f, NORTH_Z + 18f)
    }

    private fun buildInteractTargets() {
        interactTargets.clear()
        for ((i, py) in pylons.withIndex()) {
            interactTargets += InteractTarget(InteractKind.PYLON, i, Vector3(py.pos.x, py.pos.y - 0.45f, py.pos.z), radius = 3.9f, areaId = py.areaId)
        }
        for ((i, cr) in cranks.withIndex()) {
            interactTargets += InteractTarget(InteractKind.GEAR_CRANK, i, Vector3(cr.pos), radius = 3.9f, areaId = cr.areaId)
        }
        for ((i, b) in blocks.withIndex()) {
            interactTargets += InteractTarget(InteractKind.DRAG_BLOCK, i, Vector3(b.pos), radius = 3.1f, areaId = b.areaId)
        }
        interactTargets += InteractTarget(InteractKind.SWORD_ALTAR, 0, Vector3(bladePos.x, bladePos.y + 0.8f, bladePos.z), radius = 4.4f, areaId = AREA_HUB)
    }

    fun reset() {
        for (py in pylons) py.reset()
        for (r in relays) r.reset()
        for (sh in shutters) sh.reset()
        for (g in gears) g.reset()
        for (c in cranks) c.reset()
        for (p in platforms) p.reset()
        for (b in blocks) b.reset()
        for (pl in plates) pl.reset()
        bladePulled = false
        bladePullOffset = 0f
        solidsActive = true
        unsealFlash = 0f
        grabbedBlock = null
        eastWingSolved = false
        westWingSolved = false
        northWingSolved = false
        solarSealOpen = false
        altarUnsealed = false
        recomputeBeams(trackEvents = false)
        prevPowerFlags.clear()
        prevPowerFlags.putAll(powerFlags)
    }

    /** Debug preset: solves all 3 Precincts + Hub Convergence so the Sword Altar is immediately unsealed. */
    fun solveInstantly() {
        grabbedBlock = null
        // Place Rune Cubes onto their target plates
        snapBlockToPlate(0, 0) // East E1 -> Shutter E1
        snapBlockToPlate(1, 1) // East E2 -> High Plate E2 -> Shutter E2
        snapBlockToPlate(2, 2) // West W1 -> Plate W1
        snapBlockToPlate(3, 3) // West W2 -> Plate W2 -> Shutter W1
        snapBlockToPlate(5, 5) // North N2 -> Mid-West Plate N1 -> Shutter N1
        snapBlockToPlate(4, 6) // North N1 -> Crown Plate N2 -> Shutter N2
        for (pl in plates) {
            if (pl.id != 4) pl.update(1f, true)
        }
        for (sh in shutters) {
            if (sh.id != "sh_n0") sh.open = 1f
        }
        // Align East Colonnade
        setPylonInstant(idxPyE1, 3)
        setPylonInstant(idxPyE2, 2)
        setPylonInstant(idxPyE3, 1)
        setPylonInstant(idxPyE4Split, 1)
        pylons[idxPyE5Beacon].unlocked = true
        setPylonInstant(idxPyE5Beacon, 1)
        // Align West Foundry
        cranks[idxCrankWB].unlocked = true
        setPylonInstant(idxPyW1, 0)
        gears[idxGearWest].solve()
        // Align North Observatory
        setPylonInstant(idxPyN1, 3)
        setPylonInstant(idxPyN2, 2)
        setPylonInstant(idxPyN3, 1)
        setPylonInstant(idxPyN4, 2)
        setPylonInstant(idxPyN5Beacon, 0)
        // Align Hub Convergence
        cranks[idxCrankHubW].unlocked = true
        setPylonInstant(idxPyHubNorth, 0)
        gears[idxGearHub].solve()

        bladePulled = false
        bladePullOffset = 0f
        solidsActive = true
        unsealFlash = 1f
        recomputeBeams(trackEvents = false)
    }

    /** Debug preset: all 3 wings solved & firing into the Hub, Hub Twin Gear still misaligned at (1,1)! */
    fun alignToGearBlocked() {
        solveInstantly()
        gears[idxGearHub].reset()
        unsealFlash = 0f
        recomputeBeams(trackEvents = false)
    }

    private fun snapBlockToPlate(blockIdx: Int, plateIdx: Int) {
        val b = blocks[blockIdx]
        val pl = plates[plateIdx]
        b.pos.set(pl.x, pl.baseY + b.halfSize, pl.z)
        b.velY = 0f
        b.onGround = true
        b.onPlate = true
    }

    private fun setPylonInstant(idx: Int, step: Int) {
        pylons[idx].step = step
        pylons[idx].angle = stepToYaw(step)
    }

    fun markBladePulled() {
        grabbedBlock = null
        bladePulled = true
        recomputeBeams(trackEvents = false)
    }

    fun releaseGrabbedBlock() {
        grabbedBlock = null
    }

    fun update(dt: Float, time: Float, playerPos: Vector3, playerFacingYaw: Float) {
        justPoweredAnySlab = false
        justUnchainedAnyLock = false
        justSolvedAnyWing = false

        // Smoothly animate pylon yaws & gear ring rotations
        for (py in pylons) {
            py.angle = approachAngle(py.angle, stepToYaw(py.step), dt * 5.2f)
        }
        for (g in gears) {
            for (r in 0 until g.ringCount) {
                val speed = 2.6f + r * 0.7f
                g.angles[r] = approachAngle(g.angles[r], g.steps[r] * MathUtils.HALF_PI, dt * speed)
            }
        }
        for (cr in cranks) {
            val g = gears[cr.gearIndex]
            val targetAngle = g.angles[0]
            cr.spinAngle = approachAngle(cr.spinAngle, targetAngle, dt * 4.5f)
        }
        unsealFlash = max(0f, unsealFlash - dt * 1.4f)

        // 1. Update Awakening Slabs & Flush Cube Elevators FIRST, carrying any Rune Cube resting on an elevator!
        for (p in platforms) {
            val powered = solidsActive && (powerFlags[p.powerKey] == true)
            p.update(dt, time, powered)
            if (p.isElevator && abs(p.dy) > 1e-5f) {
                for (b in blocks) {
                    if (b !== grabbedBlock && b.ridingPlatform === p) {
                        b.pos.y += p.dy
                    }
                }
            }
        }

        // 2. Update Draggable Rune Cubes (carry grabbed cube smoothly; ride elevators; drop with gravity off ledges!)
        if (solidsActive) {
            val gb = grabbedBlock
            if (gb != null) {
                val carryDist = 1.65f
                val targetX = playerPos.x + sin(playerFacingYaw) * carryDist
                val targetZ = playerPos.z + cos(playerFacingYaw) * carryDist
                val alpha = min(1f, dt * 11f)
                gb.pos.x += (targetX - gb.pos.x) * alpha
                gb.pos.z += (targetZ - gb.pos.z) * alpha
                // Clamp within the cube's own Precinct bounds so it can never be lost in the desert
                val dcx = gb.pos.x - gb.areaCenterX
                val dcz = gb.pos.z - gb.areaCenterZ
                val dLen = sqrt(dcx * dcx + dcz * dcz)
                if (dLen > gb.areaBoundRadius) {
                    gb.pos.x = gb.areaCenterX + dcx * (gb.areaBoundRadius / dLen)
                    gb.pos.z = gb.areaCenterZ + dcz * (gb.areaBoundRadius / dLen)
                }
                if (playerPos.dst(gb.pos) > 3.65f) {
                    grabbedBlock = null
                }
            }

            for (b in blocks) {
                b.justLanded = false
                resolveBlockHoriz(b)
                val (supportY, ridePlat) = findBlockSupport(b)
                val wasOnGround = b.onGround
                if (b.pos.y > supportY + 0.06f || b.velY > 0f) {
                    b.velY -= 26f * dt
                    b.pos.y += b.velY * dt
                    if (b.pos.y <= supportY) {
                        b.pos.y = supportY
                        if (!wasOnGround && b.velY < -3.5f) b.justLanded = true
                        b.velY = 0f
                        b.onGround = true
                        b.ridingPlatform = ridePlat
                    } else {
                        b.onGround = false
                        b.ridingPlatform = null
                    }
                } else {
                    b.pos.y = supportY
                    b.velY = 0f
                    b.onGround = true
                    b.ridingPlatform = ridePlat
                }
                // Gentle magnetic snap onto an adjacent Pressure Plate when released
                b.onPlate = false
                for (pl in plates) {
                    val pdx = b.pos.x - pl.x
                    val pdz = b.pos.z - pl.z
                    val pDist = sqrt(pdx * pdx + pdz * pdz)
                    if (pDist < pl.radius + 0.18f && abs(b.pos.y - (pl.baseY + b.halfSize)) < 0.95f) {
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
            if (t.kind == InteractKind.DRAG_BLOCK) {
                t.pos.set(blocks[t.index].pos)
            }
        }

        // 3. Update Bronze Pressure Plates (pressed by ANY Rune Cube OR the player standing on it!)
        var stateChanged = false
        for (pl in plates) {
            val playerOn = run {
                val dx = playerPos.x - pl.x
                val dz = playerPos.z - pl.z
                dx * dx + dz * dz <= pl.radius * pl.radius && abs((playerPos.y - 0.825f) - pl.baseY) < 0.95f
            }
            val blockOn = blocks.any { b ->
                val dx = b.pos.x - pl.x
                val dz = b.pos.z - pl.z
                dx * dx + dz * dz <= (pl.radius + 0.25f) * (pl.radius + 0.25f) && abs((b.pos.y - b.halfSize) - pl.baseY) < 0.95f
            }
            val wasPressed = pl.pressed
            pl.update(dt, solidsActive && !bladePulled && (playerOn || blockOn))
            if (pl.pressed != wasPressed) stateChanged = true
        }

        // 4. Animate Stone Shutters smoothly based on their required Pressure Plates
        for (sh in shutters) {
            val allPressed = sh.requiredPlateIds.all { pid -> plates[pid].pressed }
            val target = if (allPressed) 1f else 0f
            val prevOpen = sh.isOpenForBeam
            sh.open += (target - sh.open) * min(1f, dt * 4.8f)
            if (sh.isOpenForBeam != prevOpen) stateChanged = true
        }

        if (stateChanged) {
            recomputeBeams(trackEvents = true)
        }

        // 5. Update closest available interactable within reach
        var best: InteractTarget? = null
        var bestD2 = Float.MAX_VALUE
        nearLockedTarget = false
        if (solidsActive && !bladePulled) {
            val gb = grabbedBlock
            if (gb != null) {
                best = interactTargets.firstOrNull { it.kind == InteractKind.DRAG_BLOCK && it.index == gb.id }
            } else {
                for (t in interactTargets) {
                    val d2 = playerPos.dst2(t.pos)
                    if (d2 > t.radius * t.radius) continue
                    if (isTargetLocked(t)) {
                        nearLockedTarget = true
                        continue
                    }
                    if (!isTargetAvailable(t)) continue
                    if (d2 < bestD2) {
                        bestD2 = d2
                        best = t
                    }
                }
            }
        }
        nearestInteract = best
    }

    fun isTargetLocked(t: InteractTarget): Boolean = when (t.kind) {
        InteractKind.GEAR_CRANK -> !cranks[t.index].unlocked
        InteractKind.PYLON -> !pylons[t.index].unlocked
        else -> false
    }

    fun isTargetAvailable(t: InteractTarget): Boolean {
        if (!solidsActive || bladePulled) return false
        val gb = grabbedBlock
        if (gb != null) {
            return t.kind == InteractKind.DRAG_BLOCK && t.index == gb.id
        }
        return when (t.kind) {
            InteractKind.SWORD_ALTAR -> altarUnsealed
            InteractKind.GEAR_CRANK -> cranks[t.index].unlocked
            InteractKind.PYLON -> pylons[t.index].unlocked
            InteractKind.DRAG_BLOCK -> true
        }
    }

    /** Returns the interacted target (null if none or locked). */
    fun triggerInteract(): InteractTarget? {
        val target = nearestInteract ?: return null
        val wasUnsealed = altarUnsealed
        when (target.kind) {
            InteractKind.DRAG_BLOCK -> {
                val b = blocks[target.index]
                grabbedBlock = if (grabbedBlock === b) null else b
            }
            InteractKind.PYLON -> {
                val py = pylons[target.index]
                if (!py.unlocked) return null
                py.step = (py.step + 1) % 4
                recomputeBeams(trackEvents = true)
            }
            InteractKind.GEAR_CRANK -> {
                val cr = cranks[target.index]
                if (!cr.unlocked) return null
                val g = gears[cr.gearIndex]
                for (r in 0 until g.ringCount) {
                    g.steps[r] = (g.steps[r] + cr.deltas[r]) % 4
                }
                recomputeBeams(trackEvents = true)
            }
            InteractKind.SWORD_ALTAR -> {
                if (!altarUnsealed || bladePulled) return null
            }
        }
        if (!wasUnsealed && altarUnsealed) {
            unsealFlash = 1f
        }
        return target
    }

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

    private fun recomputeBeams(trackEvents: Boolean) {
        val prevEast = eastWingSolved
        val prevWest = westWingSolved
        val prevNorth = northWingSolved
        val prevUnlockCount = countUnlockedLocks()

        for (b in beams) {
            b.active = false
            b.fadesOut = false
            b.grand = false
        }
        for (py in pylons) py.lit = false
        for (r in relays) r.lit = false
        for (sh in shutters) sh.blockingBeam = false
        for (g in gears) g.blocked = false
        activeSparkPoints.clear()
        powerFlags.clear()

        if (bladePulled) {
            eastWingSolved = false
            westWingSolved = false
            northWingSolved = false
            solarSealOpen = false
            altarUnsealed = false
            return
        }

        var bIdx = 0
        fun emitBeam(start: Vector3, end: Vector3, fadesOut: Boolean = false, grand: Boolean = false) {
            if (bIdx >= beams.size) return
            val seg = beams[bIdx++]
            seg.start.set(start)
            seg.end.set(end)
            seg.active = true
            seg.fadesOut = fadesOut
            seg.grand = grand
        }
        fun emitOpenRay(origin: Vector3, step: Int) {
            val dx = stepDirX(step)
            val dz = stepDirZ(step)
            emitBeam(origin, Vector3(origin.x + dx * OPEN_BEAM_RANGE, origin.y - 1.3f, origin.z + dz * OPEN_BEAM_RANGE), fadesOut = true)
        }

        // ==================== AREA 1: EAST SOLAR COLONNADE ====================
        val srcE = sources[idxSrcE]
        val shE1 = shutters[idxShE1]
        val pyE1 = pylons[idxPyE1]
        val pyE2 = pylons[idxPyE2]
        val shE2 = shutters[idxShE2]
        val relELift = relays[idxRelELift]
        val relETower = relays[idxRelETower]
        val pyE3 = pylons[idxPyE3]
        val pyE4 = pylons[idxPyE4Split]
        val relELock = relays[idxRelELock]
        val pyE5 = pylons[idxPyE5Beacon]

        if (shE1.isOpenForBeam) {
            pyE1.lit = true
            emitBeam(srcE.pos, pyE1.pos)
        } else {
            shE1.blockingBeam = true
            activeSparkPoints += shE1.blockPoint
            emitBeam(srcE.pos, shE1.blockPoint)
        }

        if (pyE1.lit) {
            when (pyE1.step) {
                2 -> { // North -> Relay E-Lift (wakes Cube Elevator & North Balcony stairs!)
                    relELift.lit = true
                    powerFlags["e_lift"] = true
                    emitBeam(pyE1.pos, relELift.pos)
                }
                3 -> { // East -> Pylon E2
                    pyE2.lit = true
                    emitBeam(pyE1.pos, pyE2.pos)
                }
                else -> emitOpenRay(pyE1.pos, pyE1.step)
            }
        }

        if (pyE2.lit) {
            if (pyE2.step == 2) { // North -> through Shutter E2 -> Relay E-Tower
                if (shE2.isOpenForBeam) {
                    relETower.lit = true
                    pyE3.lit = true
                    powerFlags["e_tower"] = true
                    emitBeam(pyE2.pos, relETower.pos)
                    emitBeam(relETower.pos, pyE3.pos)
                } else {
                    shE2.blockingBeam = true
                    activeSparkPoints += shE2.blockPoint
                    emitBeam(pyE2.pos, shE2.blockPoint)
                }
            } else {
                emitOpenRay(pyE2.pos, pyE2.step)
            }
        }

        if (pyE3.lit) {
            if (pyE3.step == 1) { // West -> High 90° Dual-Output Splitter Prism E4
                pyE4.lit = true
                emitBeam(pyE3.pos, pyE4.pos)
            } else {
                emitOpenRay(pyE3.pos, pyE3.step)
            }
        }

        if (pyE4.lit) {
            val outA = pyE4.step
            val outB = (pyE4.step + 1) % 4
            for (dir in intArrayOf(outA, outB)) {
                when (dir) {
                    2 -> { // North -> East Lock Crystal -> permanently unchains Beacon E5 & wakes Bridge 2!
                        relELock.lit = true
                        pyE5.unlocked = true
                        emitBeam(pyE4.pos, relELock.pos)
                        emitBeam(relELock.pos, pyE5.pos)
                    }
                    1 -> { // West -> powers East Wing Beacon E5!
                        pyE5.lit = true
                        emitBeam(pyE4.pos, pyE5.pos)
                    }
                    else -> emitOpenRay(pyE4.pos, dir)
                }
            }
        }
        if (pyE5.unlocked) {
            powerFlags["e_bridge2"] = true
        }

        eastWingSolved = pyE5.lit && pyE5.unlocked && pyE5.step == pyE5.beaconStep
        if (pyE5.lit) {
            if (eastWingSolved) {
                emitBeam(pyE5.pos, hubEastSpirePos, grand = true)
            } else {
                emitOpenRay(pyE5.pos, pyE5.step)
            }
        }

        // ==================== AREA 2: WEST CLOCKWORK FOUNDRY ====================
        val srcWMain = sources[idxSrcWMain]
        val gearWest = gears[idxGearWest]
        val relWBeacon = relays[idxRelWBeacon]
        val srcWSub = sources[idxSrcWSub]
        val shW1 = shutters[idxShW1]
        val pyW1 = pylons[idxPyW1]
        val relWLock = relays[idxRelWLock]
        val relWGantry = relays[idxRelWGantry]

        // Secondary Foundry Beam -> Dual-Plate Shutter W1 -> Pylon W1
        if (shW1.isOpenForBeam) {
            pyW1.lit = true
            emitBeam(srcWSub.pos, pyW1.pos)
        } else {
            shW1.blockingBeam = true
            activeSparkPoints += shW1.blockPoint
            emitBeam(srcWSub.pos, shW1.blockPoint)
        }

        if (pyW1.lit) {
            when (pyW1.step) {
                1 -> { // West -> Foundry Lock Crystal -> permanently unchains Crank W-B!
                    relWLock.lit = true
                    cranks[idxCrankWB].unlocked = true
                    emitBeam(pyW1.pos, relWLock.pos)
                    emitBeam(relWLock.pos, cranks[idxCrankWB].pos)
                }
                0 -> { // South -> Gantry Relay -> wakes High Gantry Slabs up to Crank W-C!
                    relWGantry.lit = true
                    powerFlags["w_gantry"] = true
                    emitBeam(pyW1.pos, relWGantry.pos)
                }
                else -> emitOpenRay(pyW1.pos, pyW1.step)
            }
        }

        // Main Foundry Beam -> 3-Ring Coupled Astrolabe Cogwheel -> West Wing Beacon!
        if (gearWest.aligned) {
            relWBeacon.lit = true
            westWingSolved = true
            emitBeam(srcWMain.pos, relWBeacon.pos)
            emitBeam(relWBeacon.pos, hubWestSpirePos, grand = true)
        } else {
            gearWest.blocked = true
            westWingSolved = false
            activeSparkPoints += gearWest.blockPoint
            emitBeam(srcWMain.pos, gearWest.blockPoint)
        }

        // ==================== AREA 3: NORTH SUN OBSERVATORY ====================
        val srcN = sources[idxSrcN]
        val pyN1 = pylons[idxPyN1]
        val pyN2 = pylons[idxPyN2]
        val pyN3 = pylons[idxPyN3]
        val pyN4 = pylons[idxPyN4]
        val pyN5 = pylons[idxPyN5Beacon]
        val relNWest = relays[idxRelNWest]
        val relNEast = relays[idxRelNEast]
        val relNCrown = relays[idxRelNCrown]
        val shN1 = shutters[idxShN1]
        val shN2 = shutters[idxShN2]

        pyN1.lit = true
        emitBeam(srcN.pos, pyN1.pos)

        if (pyN1.lit) {
            when (pyN1.step) {
                2 -> { // North -> West Ground Elevator & West Climbing Slabs!
                    relNWest.lit = true
                    powerFlags["n_west_lift"] = true
                    emitBeam(pyN1.pos, relNWest.pos)
                }
                3 -> { // East -> Ground Pylon N2
                    pyN2.lit = true
                    emitBeam(pyN1.pos, pyN2.pos)
                }
                else -> emitOpenRay(pyN1.pos, pyN1.step)
            }
        }

        if (pyN2.lit) {
            if (pyN2.step == 2) { // North -> East Ground Elevator & Mid-East Pylon N3!
                relNEast.lit = true
                pyN3.lit = true
                powerFlags["n_east_lift"] = true
                emitBeam(pyN2.pos, relNEast.pos)
                emitBeam(relNEast.pos, pyN3.pos)
            } else {
                emitOpenRay(pyN2.pos, pyN2.step)
            }
        }

        if (pyN3.lit) {
            if (pyN3.step == 1) { // West -> through Mid-Tier Shutter N1 -> Mid-West Pylon N4!
                if (shN1.isOpenForBeam) {
                    pyN4.lit = true
                    emitBeam(pyN3.pos, pyN4.pos)
                } else {
                    shN1.blockingBeam = true
                    activeSparkPoints += shN1.blockPoint
                    emitBeam(pyN3.pos, shN1.blockPoint)
                }
            } else {
                emitOpenRay(pyN3.pos, pyN3.step)
            }
        }

        if (pyN4.lit) {
            if (pyN4.step == 2) { // North -> Upper Crown Relay -> Upper Elevator + Upper Crown Beacon N5!
                relNCrown.lit = true
                pyN5.lit = true
                powerFlags["n_crown_lift"] = true
                emitBeam(pyN4.pos, relNCrown.pos)
                val crownElbow = Vector3(relNCrown.pos.x, pyN5.pos.y, pyN5.pos.z)
                emitBeam(relNCrown.pos, crownElbow)
                emitBeam(crownElbow, pyN5.pos)
            } else {
                emitOpenRay(pyN4.pos, pyN4.step)
            }
        }

        northWingSolved = false
        if (pyN5.lit) {
            if (pyN5.step == pyN5.beaconStep) { // South -> through Crown Solar Shield N2 -> Hub North Prism!
                if (shN2.isOpenForBeam) {
                    northWingSolved = true
                    emitBeam(pyN5.pos, hubNorthPrismPos, grand = true)
                } else {
                    shN2.blockingBeam = true
                    activeSparkPoints += shN2.blockPoint
                    emitBeam(pyN5.pos, shN2.blockPoint)
                }
            } else {
                emitOpenRay(pyN5.pos, pyN5.step)
            }
        }

        // ==================== AREA 0: CENTRAL SANCTUARY HUB CONVERGENCE ====================
        val relHubE = relays[idxRelHubE]
        val relHubW = relays[idxRelHubW]
        val pyHubN = pylons[idxPyHubNorth]
        val gearHub = gears[idxGearHub]

        if (eastWingSolved) {
            relHubE.lit = true
            emitBeam(hubEastSpirePos, hubNorthPrismPos)
        }
        if (westWingSolved) {
            relHubW.lit = true
            cranks[idxCrankHubW].unlocked = true
            emitBeam(hubWestSpirePos, hubNorthPrismPos)
            emitBeam(hubWestSpirePos, westCrankPos)
        }
        if (eastWingSolved || westWingSolved || northWingSolved) {
            powerFlags["hub_stairs"] = true
        }

        pyHubN.lit = allWingsSolved
        solarSealOpen = false
        if (pyHubN.lit) {
            if (pyHubN.step == 0) { // South -> through Central Twin Meshed Giant Cogwheel -> Caged Core!
                if (gearHub.aligned) {
                    solarSealOpen = true
                    emitBeam(hubNorthPrismPos, cagedCorePos, grand = true)
                } else {
                    gearHub.blocked = true
                    activeSparkPoints += gearHub.blockPoint
                    emitBeam(hubNorthPrismPos, gearHub.blockPoint)
                }
            } else {
                emitOpenRay(hubNorthPrismPos, pyHubN.step)
            }
        }

        altarUnsealed = allWingsSolved && solarSealOpen
        if (altarUnsealed) {
            emitBeam(Vector3(altarPos.x, refY + 1.15f, altarPos.z), cagedCorePos, grand = true)
        }

        if (trackEvents) {
            for ((k, v) in powerFlags) {
                if (v && prevPowerFlags[k] != true) {
                    justPoweredAnySlab = true
                }
            }
            if (countUnlockedLocks() > prevUnlockCount) {
                justUnchainedAnyLock = true
            }
            if ((!prevEast && eastWingSolved) || (!prevWest && westWingSolved) || (!prevNorth && northWingSolved)) {
                justSolvedAnyWing = true
            }
        }
        prevPowerFlags.clear()
        prevPowerFlags.putAll(powerFlags)
    }

    private fun countUnlockedLocks(): Int {
        var c = 0
        for (py in pylons) if (py.startsLocked && py.unlocked) c++
        for (cr in cranks) if (cr.startsLocked && cr.unlocked) c++
        return c
    }

    private fun findBlockSupport(b: DraggableBlock): Pair<Float, SanctuaryPlatform?> {
        var support = Terrain.height(b.pos.x, b.pos.z) + b.halfSize
        var ride: SanctuaryPlatform? = null

        for (s in solidBoxes) {
            val top = s.cy + s.hy
            if (b.pos.y - b.halfSize < top - 0.55f) continue
            val dx = abs(b.pos.x - s.cx)
            val dz = abs(b.pos.z - s.cz)
            if (dx <= s.hx + b.halfSize * 0.45f && dz <= s.hz + b.halfSize * 0.45f) {
                if (top + b.halfSize > support) {
                    support = top + b.halfSize
                    ride = null
                }
            }
        }

        for (p in platforms) {
            if (!p.isSolid) continue
            val top = p.topY
            if (b.pos.y - b.halfSize < top - 0.65f) continue
            if (p.containsHoriz(b.pos.x, b.pos.z, b.halfSize * 0.40f)) {
                if (top + b.halfSize > support) {
                    support = top + b.halfSize
                    ride = p
                }
            }
        }
        return support to ride
    }

    private fun resolveBlockHoriz(b: DraggableBlock) {
        val r = b.halfSize
        for (s in solidBoxes) {
            val top = s.cy + s.hy
            if (b.pos.y - r >= top - 0.50f) continue
            if (b.pos.y + r <= s.cy - s.hy + 0.1f) continue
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
        // Closed Stone Shutters block Rune Cubes from passing through!
        for (sh in shutters) {
            if (sh.open > 0.80f) continue
            val cy = sh.currentCenterY
            val hy = sh.height * 0.5f
            if (b.pos.y - r >= cy + hy - 0.35f) continue
            if (b.pos.y + r <= cy - hy + 0.1f) continue
            val dx = b.pos.x - sh.basePos.x
            val dz = b.pos.z - sh.basePos.z
            val limX = sh.halfX + r
            val limZ = sh.halfZ + r
            if (abs(dx) < limX && abs(dz) < limZ) {
                val penX = limX - abs(dx)
                val penZ = limZ - abs(dz)
                if (penX < penZ) b.pos.x += if (dx >= 0f) penX else -penX
                else b.pos.z += if (dz >= 0f) penZ else -penZ
            }
        }
        // Keep Rune Cubes from overlapping each other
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

        // Solid Stone Shutters (when not fully sunken!)
        for (sh in shutters) {
            if (sh.open >= 0.85f) continue
            if (resolveOneObb(
                    pos, radius,
                    sh.basePos.x, sh.currentCenterY, sh.basePos.z,
                    sh.halfX, sh.height * 0.5f, sh.halfZ, 0f, outNormal, bestUpY,
                )
            ) {
                hitAny = true
                if (outNormal.y > bestUpY) bestUpY = outNormal.y
            }
        }

        // Solid climbable Draggable Rune Cubes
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
        const val AREA_HUB = 0
        const val AREA_EAST = 1
        const val AREA_WEST = 2
        const val AREA_NORTH = 3

        const val SANCTUARY_Z = 92f
        val HUB_X: Float = Terrain.valleyCenterX(SANCTUARY_Z) + 6f

        val EAST_X: Float = HUB_X + 60f
        const val EAST_Z: Float = SANCTUARY_Z

        val WEST_X: Float = HUB_X - 60f
        const val WEST_Z: Float = SANCTUARY_Z

        val NORTH_X: Float = HUB_X
        const val NORTH_Z: Float = SANCTUARY_Z - 58f

        const val CLEAR_RADIUS = 30f
        const val OPEN_BEAM_RANGE = 56f
        const val MAX_BEAMS = 32

        /** All 4 temple precincts + connecting avenues kept clear of random boulders, trees, and scattered rubble. */
        val CLEAR_ZONES = arrayOf(
            AreaClearZone(HUB_X, SANCTUARY_Z, 28f),
            AreaClearZone(EAST_X, EAST_Z, 29f),
            AreaClearZone(WEST_X, WEST_Z, 29f),
            AreaClearZone(NORTH_X, NORTH_Z, 29f),
            AreaClearZone(HUB_X + 30f, SANCTUARY_Z, 12f),
            AreaClearZone(HUB_X - 30f, SANCTUARY_Z, 12f),
            AreaClearZone(HUB_X, SANCTUARY_Z - 29f, 12f),
        )

        fun isInsideClearZone(x: Float, z: Float): Boolean {
            for (z0 in CLEAR_ZONES) {
                val dx = x - z0.x
                val dz = z - z0.z
                if (dx * dx + dz * dz < z0.radius * z0.radius) return true
            }
            return false
        }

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
