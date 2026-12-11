package jam.ancient.world

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import jam.ancient.colossus.Colossus
import jam.ancient.colossus.ColossusFightState
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

enum class ArenaInteractKind {
    ISLAND0_CUBE,
    ISLAND0_PYLON,
    ISLAND1_PYLON_A,
    ISLAND1_PYLON_B,
    ISLAND1_PYLON_C,
    ISLAND2_CRANK_WEST,
    ISLAND2_CRANK_EAST,
    ISLAND2_CRANK_OUTER,
    ISLAND2_HARPOON,
}

class ArenaInteractTarget(
    val kind: ArenaInteractKind,
    val islandIndex: Int,
    val pos: Vector3,
    val radius: Float,
)

/** Orbiting stepping slab or dynamic Sky-Bridge slab moving smoothly WITH the marching Colossus. */
class ArenaMovingPlatform(
    val id: Int,
    val stage: Int, // 0 = always active (entry->island0), 1 = unlocked after island0, 2 = unlocked after island1, 3 = final sky-bridge
    val baseAngle: Float,
    val orbitRadius: Float,
    val heightOffset: Float,
    val radius: Float,
    val thickness: Float,
    val phase: Float,
    val isBridge: Boolean = false,
) {
    var x = 0f
    var y = 0f
    var z = 0f
    var prevX = 0f
    var prevY = 0f
    var prevZ = 0f
    var reveal = 0f
    var glow = 0f
    private var initialized = false

    val dx: Float get() = x - prevX
    val dy: Float get() = y - prevY
    val dz: Float get() = z - prevZ
    val topY: Float get() = y + thickness * 0.5f
    val isSolid: Boolean get() = reveal > 0.30f

    fun containsHoriz(wx: Float, wz: Float, margin: Float = 0f): Boolean {
        val ox = wx - x
        val oz = wz - z
        val r = radius + margin
        return ox * ox + oz * oz <= r * r
    }

    fun reset() {
        reveal = 0f
        glow = 0f
        initialized = false
    }

    fun updateOrbit(
        dt: Float,
        time: Float,
        colossusPos: Vector3,
        orbitAngle: Float,
        unlocked: Boolean,
        stepAge: Float,
        stepStrength: Float,
    ) {
        if (initialized) {
            prevX = x; prevY = y; prevZ = z
        }
        val targetRev = if (unlocked) 1f else 0f
        val rate = if (unlocked) 1.55f else 2.2f
        reveal = if (reveal < targetRev) min(targetRev, reveal + dt * rate) else max(targetRev, reveal - dt * rate)
        val smooth = reveal * reveal * (3f - 2f * reveal)
        glow = smooth

        val ang = baseAngle + orbitAngle
        val wx = colossusPos.x + sin(ang) * orbitRadius
        val wz = colossusPos.z + cos(ang) * orbitRadius
        var stepLift = 0f
        if (stepAge < 4.5f && stepStrength > 0.001f) {
            val localT = stepAge - heightOffset * 0.022f
            if (localT > 0f && localT < 3.2f) {
                val env = (1f - kotlin.math.exp(-localT * 8.0f)) * kotlin.math.exp(-localT * 1.2f) *
                    ((3.2f - localT) / 0.8f).coerceIn(0f, 1f)
                stepLift = -sin(localT * 4.0f) * env * stepStrength * 0.38f
            }
        }
        val bob = sin(time * 0.95f + phase) * 0.16f * smooth
        val minY = Terrain.height(wx, wz) + 2.0f
        val targetY = max(minY, colossusPos.y + heightOffset + bob + stepLift)
        x = wx
        z = wz
        y = targetY - (1f - smooth) * 9.0f
        if (!initialized) {
            prevX = x; prevY = y; prevZ = z
            initialized = true
        }
    }

    fun updateDynamicBridge(dt: Float, time: Float, active: Boolean, targetX: Float, targetY: Float, targetZ: Float) {
        if (initialized) {
            prevX = x; prevY = y; prevZ = z
        }
        val targetRev = if (active) 1f else 0f
        val rate = if (active) 1.75f else 2.4f
        reveal = if (reveal < targetRev) min(targetRev, reveal + dt * rate) else max(targetRev, reveal - dt * rate)
        val smooth = reveal * reveal * (3f - 2f * reveal)
        val bob = sin(time * 1.6f + phase) * 0.12f * smooth
        val riseY = targetY - (1f - smooth) * 6.5f + bob
        if (!initialized || (reveal < 0.05f && active)) {
            x = targetX; y = riseY; z = targetZ
            prevX = x; prevY = y; prevZ = z
            initialized = true
        } else {
            val follow = min(1f, dt * 8.5f)
            x += (targetX - x) * follow
            y += (riseY - y) * follow
            z += (targetZ - z) * follow
        }
        glow = smooth
    }
}

/** One glowing Aether Launch Pad riding on an orbiting platform or Fold-Out Island. */
class AetherLaunchPad(
    val id: Int,
    val islandIndex: Int, // -1 = Entry Step 0 express pad, 0..2 = island pad
    val isCrownPad: Boolean = false,
    val radius: Float = 1.80f,
    val flightTime: Float = 1.10f,
    val extraApex: Float = 2.6f,
) {
    val pos = Vector3()
    val target = Vector3()
    var active = false
    var cooldown = 0f
    var pulseFlash = 0f
}

/**
 * One Fold-Out Floating Puzzle Island orbiting the marching 64m Colossus!
 * - When the player is away, its 3 architectural wing decks fold/retract smoothly beneath the Core Deck.
 * - The instant the player lands on or nears it, its Left, Right, and Outer Wings unfold flush into a
 *   spacious 20m x 15m airborne temple courtyard moving smoothly WITH the Colossus!
 */
class FoldOutIsland(
    val index: Int,
    val baseAngle: Float,
    val orbitRadius: Float,
    val heightOffset: Float,
) {
    val center = Vector3()
    val prevCenter = Vector3()
    var yaw = 0f // points along +radial (outward away from Colossus)
    var radX = 0f
    var radZ = 1f
    var tangX = 1f
    var tangZ = 0f

    /** 0 = folded compact hovering monolith; 1 = fully unfolded spacious puzzle island! */
    var expand = 0f
    var playerInside = false
    var justExpanded = false
    var justCollapsed = false
    var unlocked = (index == 0)
    var solved = false

    val deckThickness = 1.15f
    val coreHalfT = 4.8f
    val coreHalfR = 4.6f
    private var initialized = false

    val dx: Float get() = center.x - prevCenter.x
    val dy: Float get() = center.y - prevCenter.y
    val dz: Float get() = center.z - prevCenter.z
    val topY: Float get() = center.y + deckThickness * 0.5f
    val isSolid: Boolean get() = unlocked

    /** Converts island-local (tx = along +tangent, ly = above deck topY, rx = along +radial outward) to world space. */
    fun toWorld(tx: Float, ly: Float, rx: Float, out: Vector3 = Vector3()): Vector3 {
        out.set(
            center.x + tangX * tx + radX * rx,
            topY + ly,
            center.z + tangZ * tx + radZ * rx,
        )
        return out
    }

    /** Converts world (wx, wz) into island-local (tx, rx). */
    fun worldToLocalTR(wx: Float, wz: Float, out: Vector3): Vector3 {
        val ox = wx - center.x
        val oz = wz - center.z
        out.set(ox * tangX + oz * tangZ, 0f, ox * radX + oz * radZ)
        return out
    }

    /** Exact smooth-unfolded T-shaped walkable deck test (Core + Left Wing + Right Wing + Outer Wing). */
    fun containsHoriz(wx: Float, wz: Float, margin: Float = 0f): Boolean {
        val ox = wx - center.x
        val oz = wz - center.z
        val tx = ox * tangX + oz * tangZ
        val rx = ox * radX + oz * radZ

        // Core deck is always solid whenever unlocked
        if (abs(tx) <= coreHalfT + margin && abs(rx) <= coreHalfR + margin) return true

        // Fold-out wings become walkable once expanded past 35%
        if (expand > 0.35f) {
            val e = ((expand - 0.25f) / 0.75f).coerceIn(0f, 1f)
            val wingReachT = 4.4f + 5.8f * e // extends smoothly to +/- 10.2m
            val wingReachR = 4.2f + 5.6f * e // extends smoothly to +9.8m outward
            // Left & Right Wings
            if (abs(tx) <= wingReachT + margin && abs(rx) <= 3.6f + margin) return true
            // Outer Wing (away from Colossus, never clipping into arms!)
            if (abs(tx) <= 4.0f + margin && rx >= -0.2f && rx <= wingReachR + margin) return true
        }
        return false
    }

    /** Clamps a point (localT, localR) cleanly onto the unfolded island deck so draggable cubes can never fall off! */
    fun clampLocalCube(tx: Float, rx: Float, out: Vector3) {
        val inOuter = rx > 3.2f && abs(tx) < 3.4f
        if (inOuter) {
            out.set(MathUtils.clamp(tx, -3.1f, 3.1f), 0f, MathUtils.clamp(rx, -3.6f, 8.6f))
        } else {
            val maxR = if (abs(tx) <= 4.1f) 3.7f else 2.7f
            out.set(MathUtils.clamp(tx, -9.2f, 9.2f), 0f, MathUtils.clamp(rx, -maxR, maxR))
        }
    }

    fun reset() {
        expand = 0f
        playerInside = false
        justExpanded = false
        justCollapsed = false
        unlocked = (index == 0)
        solved = false
        initialized = false
    }

    fun update(
        dt: Float,
        time: Float,
        colossusPos: Vector3,
        orbitAngle: Float,
        playerPos: Vector3,
        keepExpanded: Boolean = false,
    ) {
        if (initialized) prevCenter.set(center)
        justExpanded = false
        justCollapsed = false

        val ang = baseAngle + orbitAngle
        radX = sin(ang)
        radZ = cos(ang)
        // Right-handed tangent (+tx points along increasing orbit angle!)
        tangX = cos(ang)
        tangZ = -sin(ang)
        yaw = atan2(radX, radZ)

        val bob = sin(time * 0.72f + index * 1.9f) * 0.14f
        val wx = colossusPos.x + radX * orbitRadius
        val wz = colossusPos.z + radZ * orbitRadius
        val wy = max(Terrain.height(wx, wz) + 4.0f, colossusPos.y + heightOffset + bob)
        center.set(wx, wy, wz)
        if (!initialized) {
            prevCenter.set(center)
            initialized = true
        }

        // Expand smoothly when player lands on or approaches closely; fold back into compact monolith when player leaves!
        val dxP = playerPos.x - center.x
        val dzP = playerPos.z - center.z
        val horizDist = sqrt(dxP * dxP + dzP * dzP)
        val dyP = playerPos.y - topY
        val triggerRadius = if (playerInside) 13.8f else 10.6f
        val nowInside = unlocked && (keepExpanded || (horizDist <= triggerRadius && dyP > -4.5f && dyP < 8.5f))
        if (nowInside && !playerInside) justExpanded = true
        if (!nowInside && playerInside) justCollapsed = true
        playerInside = nowInside

        val targetExp = if (nowInside) 1f else 0f
        val rate = if (nowInside) 1.85f else 1.35f
        expand = if (expand < targetExp) min(targetExp, expand + dt * rate) else max(targetExp, expand - dt * rate)
    }
}

/**
 * Orbiting 3-Stage Floating Puzzle Island Gauntlet traveling infinitely WITH the marching 64m Colossus:
 * - Stage 1: Jump 3 stepping platforms (2.5m -> 5.3m -> 8.1m) -> Island 0 (11.0m):
 *   Unfolds into a Counterweight Deck! Drag Rune Cube across to Bronze Pressure Plate -> unlocks Stage 2!
 * - Stage 2: Jump 3 stepping platforms (14.0m -> 17.0m -> 20.0m) -> Island 1 (23.0m):
 *   Unfolds into a Solar Mirror Relay Deck! Align Pylon A & Pylon B along exact 90-deg beams -> unlocks Stage 3!
 * - Stage 3: Jump 3 stepping platforms (26.0m -> 29.0m -> 32.0m) -> Island 2 (34.8m):
 *   Unfolds into the Twin-Cog Tether Citadel! Align Twin Meshed Cogwheels -> unlocks Solar Anchor Harpoon!
 * - Final Climax: Fire Harpoon ([E]) -> Colossus halts & KNEELS facing Island 2 -> 2-slab Sky-Bridge & Crown
 *   Launch Pad lead straight onto the horned skull for the 1-Hit Final Strike, Leap-Off & Collapse Cinematic!
 */
class ColossusArena {
    val islands = ArrayList<FoldOutIsland>(3)
    val platforms = mutableListOf<ArenaMovingPlatform>()
    val skyBridge = ArrayList<ArenaMovingPlatform>(2)
    val launchPads = mutableListOf<AetherLaunchPad>()
    val interactTargets = mutableListOf<ArenaInteractTarget>()

    // Stepping platform shortcut handles
    lateinit var entryStep: ArenaMovingPlatform
        private set

    // Island 0: Gated Counterweight Seal (Shutter Pylon + Sliding Stone Shutter + Draggable Rune Cube + Pressure Plate)
    val i0Cube = DraggableBlock(10, Vector3(), halfSize = 0.78f)
    var i0CubeLocalT = -7.2f
        private set
    var i0CubeLocalR = 0.0f
        private set
    val i0Plate = PressurePlate(10, 0f, 0f, 0f, radius = 1.85f, conduitTarget = Vector3())
    val i0PlatePos = Vector3()
    val i0SealPos = Vector3()
    val i0SourcePos = Vector3()
    val i0PylonPos = Vector3()
    val i0ShutterPos = Vector3()
    val i0LockCrystalPos = Vector3()
    var i0PylonStep = 0
        private set
    var i0PylonAngle = 0f
        private set
    var i0ShutterUnlocked = false
        private set
    var i0ShutterOpen = 0f
        private set
    val i0Beams = Array(2) { BeamSegment() }
    var grabbedBlock: DraggableBlock? = null
        private set

    // Island 1: Two-Phase 3-Pylon Solar Mirror Relay (exact 90-degree local grid + Chained Pylon C!)
    val i1SourcePos = Vector3()
    val i1PylonAPos = Vector3()
    val i1PylonBPos = Vector3()
    val i1PylonCPos = Vector3()
    val i1LockCrystalPos = Vector3()
    val i1ReceiverPos = Vector3()
    var i1PylonAStep = 0
        private set
    var i1PylonBStep = 3
        private set
    var i1PylonCStep = 1
        private set
    var i1PylonAAngle = 0f
        private set
    var i1PylonBAngle = 0f
        private set
    var i1PylonCAngle = 0f
        private set
    var i1PylonCUnlocked = false
        private set
    val i1PylonBLit: Boolean get() = i1PylonAStep == 1
    val i1LockHit: Boolean get() = i1PylonBLit && i1PylonBStep == 0
    val i1PylonCLit: Boolean get() = i1PylonBLit && i1PylonBStep == 1
    val i1Solved: Boolean get() = i1PylonCLit && i1PylonCUnlocked && i1PylonCStep == 2
    val i1Beams = Array(4) { BeamSegment() }

    // Island 2: 3-Ring Coupled Clockwork Astrolabe + Sword-Breakable Lock Crystal + Summit Harpoon
    val i2GearCenter = Vector3()
    val i2WestCrankPos = Vector3()
    val i2EastCrankPos = Vector3()
    val i2OuterCrankPos = Vector3()
    val i2LockCrystalPos = Vector3()
    val i2HarpoonPos = Vector3()
    val i2BridgeStartPos = Vector3()
    var i2OuterStep = 1
        private set
    var i2MidStep = 2
        private set
    var i2InnerStep = 3
        private set
    var i2OuterAngle = MathUtils.HALF_PI
        private set
    var i2MidAngle = MathUtils.PI
        private set
    var i2InnerAngle = MathUtils.HALF_PI * 3f
        private set
    var i2OuterCrankUnlocked = false
        private set
    val i2GearsAligned: Boolean get() = i2OuterStep == 0 && i2MidStep == 0 && i2InnerStep == 0
    val i2Beam = BeamSegment()

    val activeTetherBeam = BeamSegment()
    val crownBeaconEnd = Vector3()

    var active = false
    var orbitAngle = 0f
        private set
    var nearestInteract: ArenaInteractTarget? = null
        private set
    var nearLockedInteract = false
        private set
    var nearLockedHarpoon = false
        private set
    var lastSupport: ArenaMovingPlatform? = null
        private set
    var lastIslandSupport: FoldOutIsland? = null
        private set

    // One-frame FX/Audio flags
    var justTriggeredLaunchPad: AetherLaunchPad? = null
        private set
    var justExpandedAnyIsland = false
        private set
    var justCollapsedAnyIsland = false
        private set
    var justSolvedIsland = -1
        private set
    var justUnchainedLockPos: Vector3? = null
        private set
    var justOpenedShutter = false
        private set

    private val tmpLocal = Vector3()
    private val tmpCrown = Vector3()
    private val tmpChest = Vector3()
    private val tmpEdge = Vector3()

    val solvedCount: Int get() = islands.count { it.solved }

    init {
        buildGauntlet()
        reset()
    }

    private fun buildGauntlet() {
        islands.clear()
        platforms.clear()
        skyBridge.clear()
        launchPads.clear()
        interactTargets.clear()

        // Stage 1: 3 rhythmic stepping platforms (2.4m -> 5.2m -> 8.1m) -> Fold-Out Island 0 (11.0m)
        entryStep = ArenaMovingPlatform(0, stage = 0, baseAngle = 0.00f, orbitRadius = 26.8f, heightOffset = 2.4f, radius = 4.4f, thickness = 1.05f, phase = 0.0f)
        platforms += entryStep
        platforms += ArenaMovingPlatform(1, stage = 0, baseAngle = 0.35f, orbitRadius = 27.6f, heightOffset = 5.2f, radius = 3.8f, thickness = 1.00f, phase = 0.8f)
        platforms += ArenaMovingPlatform(2, stage = 0, baseAngle = 0.69f, orbitRadius = 28.6f, heightOffset = 8.1f, radius = 3.8f, thickness = 1.00f, phase = 1.6f)
        islands += FoldOutIsland(index = 0, baseAngle = 1.06f, orbitRadius = 30.2f, heightOffset = 11.0f)

        // Stage 2: 3 ascending stepping platforms (14.0m -> 17.0m -> 20.0m) -> Fold-Out Island 1 (23.0m)
        platforms += ArenaMovingPlatform(3, stage = 1, baseAngle = 1.48f, orbitRadius = 29.4f, heightOffset = 14.0f, radius = 3.9f, thickness = 1.00f, phase = 2.4f)
        platforms += ArenaMovingPlatform(4, stage = 1, baseAngle = 1.84f, orbitRadius = 29.0f, heightOffset = 17.0f, radius = 3.8f, thickness = 1.00f, phase = 3.2f)
        platforms += ArenaMovingPlatform(5, stage = 1, baseAngle = 2.19f, orbitRadius = 29.2f, heightOffset = 20.0f, radius = 4.0f, thickness = 1.05f, phase = 4.0f)
        islands += FoldOutIsland(index = 1, baseAngle = 2.57f, orbitRadius = 30.4f, heightOffset = 23.0f)

        // Stage 3: 3 upper stepping platforms (26.0m -> 29.0m -> 32.0m) -> Fold-Out Island 2 (34.8m)
        platforms += ArenaMovingPlatform(6, stage = 2, baseAngle = 2.98f, orbitRadius = 29.4f, heightOffset = 26.0f, radius = 3.9f, thickness = 1.00f, phase = 4.8f)
        platforms += ArenaMovingPlatform(7, stage = 2, baseAngle = 3.34f, orbitRadius = 29.0f, heightOffset = 29.0f, radius = 3.8f, thickness = 1.00f, phase = 5.6f)
        platforms += ArenaMovingPlatform(8, stage = 2, baseAngle = 3.69f, orbitRadius = 29.2f, heightOffset = 32.0f, radius = 4.0f, thickness = 1.05f, phase = 6.4f)
        islands += FoldOutIsland(index = 2, baseAngle = 4.07f, orbitRadius = 30.5f, heightOffset = 34.8f)

        // Dynamic 2-Slab Final Aether Sky-Bridge spanning Island 2 -> Kneeling Colossus Crown!
        for (i in 0 until 2) {
            val slab = ArenaMovingPlatform(
                id = 100 + i, stage = 3,
                baseAngle = 0f, orbitRadius = 0f, heightOffset = 0f,
                radius = if (i == 1) 2.65f else 2.50f,
                thickness = 0.90f,
                phase = i * 1.15f,
                isBridge = true,
            )
            skyBridge += slab
            platforms += slab
        }

        // Launch Pads:
        // 0: Entry Step 0 Express Recall Pad (unlocks once Island 0 solved -> skips straight to furthest unlocked Island!)
        // 1: Island 0 Outer Wing boost pad (optional boost up toward Stage 2!)
        // 2: Island 1 Outer Wing boost pad (optional boost up toward Stage 3!)
        // 3: Island 2 Summit Crown Launch Pad (ignites when Colossus kneels -> heroic leap straight onto the horned skull!)
        launchPads += AetherLaunchPad(0, islandIndex = -1, isCrownPad = false, radius = 1.75f, flightTime = 1.38f, extraApex = 4.4f)
        launchPads += AetherLaunchPad(1, islandIndex = 0, isCrownPad = false, radius = 1.80f, flightTime = 1.05f, extraApex = 2.8f)
        launchPads += AetherLaunchPad(2, islandIndex = 1, isCrownPad = false, radius = 1.80f, flightTime = 1.05f, extraApex = 2.8f)
        launchPads += AetherLaunchPad(3, islandIndex = 2, isCrownPad = true, radius = 1.85f, flightTime = 1.15f, extraApex = 3.0f)

        // Interactables (live world positions synced every frame from their host Fold-Out Island!)
        interactTargets += ArenaInteractTarget(ArenaInteractKind.ISLAND0_CUBE, 0, Vector3(), radius = 3.3f)
        interactTargets += ArenaInteractTarget(ArenaInteractKind.ISLAND0_PYLON, 0, Vector3(), radius = 3.9f)
        interactTargets += ArenaInteractTarget(ArenaInteractKind.ISLAND1_PYLON_A, 1, Vector3(), radius = 4.0f)
        interactTargets += ArenaInteractTarget(ArenaInteractKind.ISLAND1_PYLON_B, 1, Vector3(), radius = 4.0f)
        interactTargets += ArenaInteractTarget(ArenaInteractKind.ISLAND1_PYLON_C, 1, Vector3(), radius = 4.0f)
        interactTargets += ArenaInteractTarget(ArenaInteractKind.ISLAND2_CRANK_WEST, 2, Vector3(), radius = 3.9f)
        interactTargets += ArenaInteractTarget(ArenaInteractKind.ISLAND2_CRANK_EAST, 2, Vector3(), radius = 3.9f)
        interactTargets += ArenaInteractTarget(ArenaInteractKind.ISLAND2_CRANK_OUTER, 2, Vector3(), radius = 3.9f)
        interactTargets += ArenaInteractTarget(ArenaInteractKind.ISLAND2_HARPOON, 2, Vector3(), radius = 4.3f)
    }

    fun reset() {
        orbitAngle = 0f
        grabbedBlock = null
        for (isl in islands) isl.reset()
        for (p in platforms) p.reset()
        i0CubeLocalT = -7.2f
        i0CubeLocalR = 0.0f
        i0Cube.reset()
        i0Plate.reset()
        i0PylonStep = 0
        i0PylonAngle = 0f
        i0ShutterUnlocked = false
        i0ShutterOpen = 0f
        for (bm in i0Beams) bm.active = false
        i1PylonAStep = 0
        i1PylonBStep = 3
        i1PylonCStep = 1
        i1PylonAAngle = 0f
        i1PylonBAngle = 0f
        i1PylonCAngle = 0f
        i1PylonCUnlocked = false
        for (bm in i1Beams) bm.active = false
        i2OuterStep = 1
        i2MidStep = 2
        i2InnerStep = 3
        i2OuterAngle = i2OuterStep * MathUtils.HALF_PI
        i2MidAngle = i2MidStep * MathUtils.HALF_PI
        i2InnerAngle = i2InnerStep * MathUtils.HALF_PI
        i2OuterCrankUnlocked = false
        for (pad in launchPads) {
            pad.active = false
            pad.cooldown = 0f
            pad.pulseFlash = 0f
        }
        activeTetherBeam.active = false
        nearestInteract = null
        nearLockedInteract = false
        nearLockedHarpoon = false
        lastSupport = null
        lastIslandSupport = null
        justTriggeredLaunchPad = null
        justExpandedAnyIsland = false
        justCollapsedAnyIsland = false
        justSolvedIsland = -1
        justUnchainedLockPos = null
        justOpenedShutter = false
    }

    fun releaseGrabbedBlock() {
        grabbedBlock = null
    }

    /** Debug helper: solves islands up through [islandIndex] cleanly! */
    fun solveUpToIsland(islandIndex: Int) {
        if (islandIndex >= 0) {
            i0PylonStep = 2
            i0ShutterUnlocked = true
            i0ShutterOpen = 1f
            i0CubeLocalT = 7.2f
            i0CubeLocalR = 0.0f
            i0Plate.update(1f, true)
            islands[0].solved = true
            islands[1].unlocked = true
        }
        if (islandIndex >= 1) {
            i1PylonCUnlocked = true
            i1PylonAStep = 1
            i1PylonBStep = 1
            i1PylonCStep = 2
            islands[1].solved = true
            islands[2].unlocked = true
        }
        if (islandIndex >= 2) {
            i2OuterCrankUnlocked = true
            i2OuterStep = 0
            i2MidStep = 0
            i2InnerStep = 0
            i2OuterAngle = 0f
            i2MidAngle = 0f
            i2InnerAngle = 0f
            islands[2].solved = true
        }
    }

    fun update(dt: Float, time: Float, colossus: Colossus, playerPos: Vector3, playerFacingYaw: Float) {
        justTriggeredLaunchPad = null
        justExpandedAnyIsland = false
        justCollapsedAnyIsland = false
        justSolvedIsland = -1
        justUnchainedLockPos = null
        justOpenedShutter = false

        if (!active) {
            nearestInteract = null
            nearLockedInteract = false
            nearLockedHarpoon = false
            activeTetherBeam.active = false
            return
        }

        // Gently orbit around the marching Colossus ONLY when not solving on an expanded island or tethered!
        val anyIslandExpanded = islands.any { it.playerInside }
        if (!anyIslandExpanded && !colossus.isTethered) {
            orbitAngle += dt * 0.024f
        }

        // 1. Update the 3 Fold-Out Floating Puzzle Islands!
        // Keep orbitAngle in world space (decoupled from colossus.heading) so when the Colossus turns
        // to face Island 2 and kneel, Island 2 stays rock-solid right in front of its bowed horned skull!
        val baseOrbit = orbitAngle
        for (isl in islands) {
            val keepOpen = (isl.index == 2 && colossus.isTethered)
            isl.update(dt, time, colossus.position, baseOrbit, playerPos, keepExpanded = keepOpen)
            if (isl.justExpanded) justExpandedAnyIsland = true
            if (isl.justCollapsed) justCollapsedAnyIsland = true
        }

        // 2. Sync & update Island 0 (Gated Counterweight Seal: Shutter Pylon + Stone Shutter + Rune Cube + Plate!)
        val isl0 = islands[0]
        isl0.toWorld(-2.9f, 1.35f, 6.2f, i0SourcePos)
        isl0.toWorld(2.9f, 1.35f, 6.2f, i0PylonPos)
        isl0.toWorld(2.9f, 0.0f, 0.0f, i0ShutterPos)
        isl0.toWorld(2.9f, 1.35f, 3.85f, i0LockCrystalPos)
        i0PylonAngle = approachAngle(i0PylonAngle, islandLocalYaw(isl0, i0PylonStep), dt * 5.8f)

        val i0BeamsVisible = isl0.expand > 0.65f
        for (bm in i0Beams) {
            bm.active = false
            bm.fadesOut = false
        }
        val i0LockHit = i0PylonStep == 2
        if (i0LockHit && !i0ShutterUnlocked && isl0.expand > 0.65f) {
            i0ShutterUnlocked = true
            justOpenedShutter = true
            justUnchainedLockPos = i0LockCrystalPos
        }
        val targetShutter = if (i0ShutterUnlocked || isl0.solved) 1f else 0f
        i0ShutterOpen = if (i0ShutterOpen < targetShutter) min(targetShutter, i0ShutterOpen + dt * 1.4f) else max(targetShutter, i0ShutterOpen - dt * 1.4f)

        if (i0BeamsVisible) {
            i0Beams[0].start.set(i0SourcePos)
            i0Beams[0].end.set(i0PylonPos)
            i0Beams[0].active = true

            i0Beams[1].start.set(i0PylonPos)
            if (i0LockHit) {
                i0Beams[1].end.set(i0LockCrystalPos)
            } else {
                val yaw0 = islandLocalYaw(isl0, i0PylonStep)
                i0Beams[1].end.set(i0PylonPos.x + sin(yaw0) * 24f, i0PylonPos.y - 0.4f, i0PylonPos.z + cos(yaw0) * 24f)
                i0Beams[1].fadesOut = true
            }
            i0Beams[1].active = true
        }

        val shutterBlocking = i0ShutterOpen < 0.72f
        if (grabbedBlock === i0Cube) {
            if (!isl0.playerInside || isl0.expand < 0.45f) {
                grabbedBlock = null
            } else {
                val carryX = playerPos.x + sin(playerFacingYaw) * 1.65f
                val carryZ = playerPos.z + cos(playerFacingYaw) * 1.65f
                isl0.worldToLocalTR(carryX, carryZ, tmpLocal)
                isl0.clampLocalCube(tmpLocal.x, tmpLocal.z, tmpLocal)
                if (shutterBlocking && tmpLocal.x > 1.75f) tmpLocal.x = 1.75f
                val alpha = min(1f, dt * 11f)
                i0CubeLocalT += (tmpLocal.x - i0CubeLocalT) * alpha
                i0CubeLocalR += (tmpLocal.z - i0CubeLocalR) * alpha
            }
        } else if (!i0Cube.onPlate && !isl0.solved && colossus.stepAge < 0.28f && colossus.stepStrength > 0.25f) {
            // Subtle seismic footstep tremor from the marching 64m Colossus nudges an unsecured cube (clamped to walkable deck!).
            val tremor = sin(time * 28f) * 0.45f * colossus.stepStrength * dt
            val nextT = i0CubeLocalT - 0.42f * colossus.stepStrength * dt + tremor
            isl0.clampLocalCube(nextT, i0CubeLocalR, tmpLocal)
            if (shutterBlocking && tmpLocal.x > 1.75f) tmpLocal.x = 1.75f
            i0CubeLocalT = tmpLocal.x
            i0CubeLocalR = tmpLocal.z
        }
        // Magnetic snap onto Right Wing Pressure Plate at (+7.2, 0.0)!
        val plateDist = sqrt((i0CubeLocalT - 7.2f) * (i0CubeLocalT - 7.2f) + i0CubeLocalR * i0CubeLocalR)
        i0Cube.onPlate = !shutterBlocking && plateDist < 2.05f
        if (i0Cube.onPlate && grabbedBlock !== i0Cube && plateDist > 0.04f) {
            val snap = min(1f, dt * 6.5f)
            i0CubeLocalT += (7.2f - i0CubeLocalT) * snap
            i0CubeLocalR += (0.0f - i0CubeLocalR) * snap
        }
        isl0.toWorld(i0CubeLocalT, i0Cube.halfSize, i0CubeLocalR, i0Cube.pos)
        isl0.toWorld(7.2f, 0.08f, 0.0f, i0PlatePos)
        isl0.toWorld(0.0f, 0.14f, 8.8f, i0SealPos)
        i0Plate.conduitTarget.set(i0SealPos)

        val playerOnI0Plate = isl0.playerInside && !shutterBlocking && run {
            val dx = playerPos.x - i0PlatePos.x
            val dz = playerPos.z - i0PlatePos.z
            dx * dx + dz * dz <= i0Plate.radius * i0Plate.radius && abs((playerPos.y - 0.825f) - i0PlatePos.y) < 1.1f
        }
        val wasI0Solved = isl0.solved
        i0Plate.update(dt, isl0.solved || i0Cube.onPlate || playerOnI0Plate)
        if (i0Cube.onPlate && !isl0.solved) {
            isl0.solved = true
            islands[1].unlocked = true
            if (!wasI0Solved) justSolvedIsland = 0
        }

        // 3. Sync & update Island 1 (Two-Phase 3-Pylon Solar Mirror Relay + Chained Pylon C!)
        val isl1 = islands[1]
        isl1.toWorld(-7.4f, 1.35f, -2.5f, i1SourcePos)
        isl1.toWorld(-7.4f, 1.35f, 2.2f, i1PylonAPos)
        isl1.toWorld(0.0f, 1.35f, 2.2f, i1PylonBPos)
        isl1.toWorld(7.4f, 1.35f, 2.2f, i1PylonCPos)
        isl1.toWorld(0.0f, 1.35f, 8.3f, i1LockCrystalPos)
        isl1.toWorld(7.4f, 1.35f, -2.5f, i1ReceiverPos)
        i1PylonAAngle = approachAngle(i1PylonAAngle, islandLocalYaw(isl1, i1PylonAStep), dt * 5.8f)
        i1PylonBAngle = approachAngle(i1PylonBAngle, islandLocalYaw(isl1, i1PylonBStep), dt * 5.8f)
        i1PylonCAngle = approachAngle(i1PylonCAngle, islandLocalYaw(isl1, i1PylonCStep), dt * 5.8f)

        if (i1LockHit && !i1PylonCUnlocked && isl1.expand > 0.65f) {
            i1PylonCUnlocked = true
            justUnchainedLockPos = i1PylonCPos
        }

        val i1BeamsVisible = isl1.expand > 0.65f
        for (bm in i1Beams) {
            bm.active = false
            bm.fadesOut = false
        }
        if (i1BeamsVisible) {
            // Beam 0: Sun-Source -> Pylon A
            i1Beams[0].start.set(i1SourcePos)
            i1Beams[0].end.set(i1PylonAPos)
            i1Beams[0].active = true

            // Beam 1: Pylon A outgoing -> hits Pylon B at step == 1 (+tangent)
            i1Beams[1].start.set(i1PylonAPos)
            if (i1PylonBLit) {
                i1Beams[1].end.set(i1PylonBPos)
            } else {
                val yawA = islandLocalYaw(isl1, i1PylonAStep)
                i1Beams[1].end.set(i1PylonAPos.x + sin(yawA) * 26f, i1PylonAPos.y - 0.5f, i1PylonAPos.z + cos(yawA) * 26f)
                i1Beams[1].fadesOut = true
            }
            i1Beams[1].active = true

            // Beam 2: Pylon B outgoing -> hits Lock Crystal at step == 0 (+radial) or Pylon C at step == 1 (+tangent)
            if (i1PylonBLit) {
                i1Beams[2].start.set(i1PylonBPos)
                when {
                    i1LockHit -> i1Beams[2].end.set(i1LockCrystalPos)
                    i1PylonCLit -> i1Beams[2].end.set(i1PylonCPos)
                    else -> {
                        val yawB = islandLocalYaw(isl1, i1PylonBStep)
                        i1Beams[2].end.set(i1PylonBPos.x + sin(yawB) * 26f, i1PylonBPos.y - 0.5f, i1PylonBPos.z + cos(yawB) * 26f)
                        i1Beams[2].fadesOut = true
                    }
                }
                i1Beams[2].active = true
            }

            // Beam 3: Pylon C outgoing (when lit by Pylon B!) -> hits Seal Receiver at step == 2 (-radial)
            if (i1PylonCLit) {
                i1Beams[3].start.set(i1PylonCPos)
                if (i1Solved) {
                    i1Beams[3].end.set(i1ReceiverPos)
                } else {
                    val yawC = islandLocalYaw(isl1, i1PylonCStep)
                    i1Beams[3].end.set(i1PylonCPos.x + sin(yawC) * 26f, i1PylonCPos.y - 0.5f, i1PylonCPos.z + cos(yawC) * 26f)
                    i1Beams[3].fadesOut = true
                }
                i1Beams[3].active = true
            }
        }
        if (i1Solved && !isl1.solved) {
            isl1.solved = true
            islands[2].unlocked = true
            justSolvedIsland = 1
        }

        // 4. Sync & update Island 2 (3-Ring Coupled Clockwork Astrolabe + Sword-Breakable Lock Crystal!)
        val isl2 = islands[2]
        isl2.toWorld(0.0f, 5.55f, 8.8f, i2GearCenter)
        isl2.toWorld(-7.2f, 0.90f, 0.0f, i2WestCrankPos)
        isl2.toWorld(7.2f, 0.90f, 0.0f, i2EastCrankPos)
        isl2.toWorld(0.0f, 0.90f, 4.2f, i2OuterCrankPos)
        isl2.toWorld(2.8f, 1.35f, 5.4f, i2LockCrystalPos)
        isl2.toWorld(0.0f, 1.45f, -3.4f, i2HarpoonPos)
        isl2.toWorld(0.0f, 0.70f, -6.2f, i2BridgeStartPos)
        i2OuterAngle = approachAngle(i2OuterAngle, i2OuterStep * MathUtils.HALF_PI, dt * 3.2f)
        i2MidAngle = approachAngle(i2MidAngle, i2MidStep * MathUtils.HALF_PI, dt * 3.7f)
        i2InnerAngle = approachAngle(i2InnerAngle, i2InnerStep * MathUtils.HALF_PI, dt * 4.2f)

        i2Beam.active = isl2.expand > 0.65f && i2GearsAligned
        if (i2Beam.active) {
            i2Beam.start.set(i2GearCenter)
            i2Beam.end.set(i2HarpoonPos)
        }
        if (i2GearsAligned && !isl2.solved) {
            isl2.solved = true
            justSolvedIsland = 2
        }

        // 5. Update Stepping Platforms (Stages 0, 1, 2) + Dynamic Final Sky-Bridge (Stage 3)!
        val tetherActive = colossus.isTethered
        colossus.weakPointWorldPos(tmpCrown)
        for (p in platforms) {
            if (!p.isBridge) {
                var unlocked = when (p.stage) {
                    0 -> true
                    1 -> islands[0].solved
                    2 -> islands[1].solved
                    else -> false
                }
                // While the Colossus is tethered/kneeling, retract any stepping stone too close to its bowed head
                // so nothing ever overlaps or clips into the kneeling skull or Sky-Bridge!
                if (unlocked && tetherActive) {
                    val ang = p.baseAngle + baseOrbit
                    val px = colossus.position.x + sin(ang) * p.orbitRadius
                    val pz = colossus.position.z + cos(ang) * p.orbitRadius
                    val dxH = px - tmpCrown.x
                    val dzH = pz - tmpCrown.z
                    if (dxH * dxH + dzH * dzH < 15.5f * 15.5f) {
                        unlocked = false
                    }
                }
                p.updateOrbit(dt, time, colossus.position, baseOrbit, unlocked, colossus.stepAge, colossus.stepStrength)
            }
        }

        if (tetherActive) {
            colossus.chestCoreWorldPos(tmpChest)
            activeTetherBeam.start.set(i2HarpoonPos)
            activeTetherBeam.end.set(tmpChest)
            activeTetherBeam.active = true
            crownBeaconEnd.set(tmpCrown.x, tmpCrown.y + 42f, tmpCrown.z)

            // Position Sky-Bridge slab(s) cleanly in the open gap between Island 2's inner rim and the kneeling Crown!
            val dx = i2BridgeStartPos.x - tmpCrown.x
            val dz = i2BridgeStartPos.z - tmpCrown.z
            val hLen = sqrt(dx * dx + dz * dz).coerceAtLeast(1f)
            val ux = dx / hLen
            val uz = dz / hLen
            // Keep clear of the horned skull (6.2m from crown center) and Island 2's core rim!
            tmpEdge.set(tmpCrown.x + ux * 6.2f, tmpCrown.y - 0.55f, tmpCrown.z + uz * 6.2f)
            val gap = (hLen - 6.2f).coerceAtLeast(0f)
            val bridgeReady = colossus.kneelAmount > 0.45f
            if (gap < 6.4f) {
                // Short gap: deploy a single clean centered stepping slab so slabs never overlap each other or the head!
                val tx = MathUtils.lerp(i2BridgeStartPos.x, tmpEdge.x, 0.52f)
                val ty = MathUtils.lerp(i2BridgeStartPos.y, tmpEdge.y, 0.52f)
                val tz = MathUtils.lerp(i2BridgeStartPos.z, tmpEdge.z, 0.52f)
                skyBridge[0].updateDynamicBridge(dt, time, bridgeReady && gap > 1.2f, tx, ty, tz)
                skyBridge[1].updateDynamicBridge(dt, time, false, skyBridge[1].x, skyBridge[1].y, skyBridge[1].z)
            } else {
                // Wide gap: deploy 2 well-spaced slabs with zero overlap!
                val fracs = floatArrayOf(0.32f, 0.76f)
                for (i in 0 until skyBridge.size) {
                    val frac = fracs[i]
                    val tx = MathUtils.lerp(i2BridgeStartPos.x, tmpEdge.x, frac)
                    val ty = MathUtils.lerp(i2BridgeStartPos.y, tmpEdge.y, frac)
                    val tz = MathUtils.lerp(i2BridgeStartPos.z, tmpEdge.z, frac)
                    skyBridge[i].updateDynamicBridge(dt, time, bridgeReady, tx, ty, tz)
                }
            }
        } else {
            activeTetherBeam.active = false
            for (slab in skyBridge) {
                slab.updateDynamicBridge(dt, time, false, slab.x, slab.y, slab.z)
            }
        }

        // 6. Sync Aether Launch Pads!
        colossus.weakPointWorldPos(tmpCrown)
        for (pad in launchPads) {
            pad.cooldown = max(0f, pad.cooldown - dt)
            pad.pulseFlash = max(0f, pad.pulseFlash - dt * 2.2f)
            when (pad.id) {
                0 -> {
                    // Entry Step 0 Express Recall Pad: unlocks after Island 0 is solved so falling never feels tedious!
                    pad.pos.set(entryStep.x, entryStep.topY + 0.14f, entryStep.z)
                    pad.active = entryStep.isSolid && islands[0].solved
                    if (pad.active) {
                        val destIsl = if (islands[1].solved) islands[2] else islands[1]
                        pad.target.set(destIsl.center.x, destIsl.topY + 2.2f, destIsl.center.z)
                    }
                }
                1 -> {
                    // Island 0 Outer Wing boost -> vaults cleanly onto Step 4!
                    isl0.toWorld(0.0f, 0.14f, 6.4f, pad.pos)
                    pad.active = isl0.solved && isl0.expand > 0.78f
                    val step4 = platforms[4]
                    pad.target.set(step4.x, step4.topY + 1.8f, step4.z)
                }
                2 -> {
                    // Island 1 Outer Wing boost -> vaults cleanly onto Step 7!
                    isl1.toWorld(0.0f, 0.14f, 6.4f, pad.pos)
                    pad.active = isl1.solved && isl1.expand > 0.78f
                    val step7 = platforms[7]
                    pad.target.set(step7.x, step7.topY + 1.8f, step7.z)
                }
                3 -> {
                    // Island 2 Summit Crown Launch Pad -> launches directly onto the kneeling Colossus' horned skull!
                    isl2.toWorld(3.1f, 0.14f, -2.9f, pad.pos)
                    pad.active = colossus.isKneeling && isl2.expand > 0.75f
                    if (pad.active) {
                        pad.target.set(tmpCrown.x, tmpCrown.y + 2.1f, tmpCrown.z)
                    }
                }
            }
        }

        // 7. Sync interact target positions & find closest interactable
        for (t in interactTargets) {
            when (t.kind) {
                ArenaInteractKind.ISLAND0_CUBE -> t.pos.set(i0Cube.pos)
                ArenaInteractKind.ISLAND0_PYLON -> t.pos.set(i0PylonPos)
                ArenaInteractKind.ISLAND1_PYLON_A -> t.pos.set(i1PylonAPos)
                ArenaInteractKind.ISLAND1_PYLON_B -> t.pos.set(i1PylonBPos)
                ArenaInteractKind.ISLAND1_PYLON_C -> t.pos.set(i1PylonCPos)
                ArenaInteractKind.ISLAND2_CRANK_WEST -> t.pos.set(i2WestCrankPos)
                ArenaInteractKind.ISLAND2_CRANK_EAST -> t.pos.set(i2EastCrankPos)
                ArenaInteractKind.ISLAND2_CRANK_OUTER -> t.pos.set(i2OuterCrankPos)
                ArenaInteractKind.ISLAND2_HARPOON -> t.pos.set(i2HarpoonPos)
            }
        }

        var best: ArenaInteractTarget? = null
        var bestD2 = Float.MAX_VALUE
        nearLockedInteract = false
        nearLockedHarpoon = false
        if (grabbedBlock != null) {
            best = interactTargets.firstOrNull { it.kind == ArenaInteractKind.ISLAND0_CUBE }
        } else {
            for (t in interactTargets) {
                val isl = islands[t.islandIndex]
                if (isl.expand < 0.70f) continue
                val d2 = playerPos.dst2(t.pos)
                if (d2 > t.radius * t.radius) continue
                if (!isTargetAvailable(t, colossus)) {
                    if (isTargetLocked(t, colossus)) {
                        nearLockedInteract = true
                        if (t.kind == ArenaInteractKind.ISLAND2_HARPOON) nearLockedHarpoon = true
                    }
                    continue
                }
                if (d2 < bestD2) {
                    bestD2 = d2
                    best = t
                }
            }
        }
        nearestInteract = best
    }

    fun isTargetLocked(t: ArenaInteractTarget, colossus: Colossus): Boolean {
        val isl = islands[t.islandIndex]
        if (isl.solved && t.kind != ArenaInteractKind.ISLAND2_HARPOON) return false
        return when (t.kind) {
            ArenaInteractKind.ISLAND1_PYLON_C -> !i1PylonCUnlocked
            ArenaInteractKind.ISLAND2_CRANK_OUTER -> !i2OuterCrankUnlocked
            ArenaInteractKind.ISLAND2_HARPOON -> !isl.solved && !colossus.isTethered
            else -> false
        }
    }

    fun isTargetAvailable(t: ArenaInteractTarget, colossus: Colossus): Boolean {
        if (!active) return false
        val isl = islands[t.islandIndex]
        if (isl.expand < 0.70f) return false
        if (grabbedBlock != null) return t.kind == ArenaInteractKind.ISLAND0_CUBE
        return when (t.kind) {
            ArenaInteractKind.ISLAND0_CUBE -> !isl.solved
            ArenaInteractKind.ISLAND0_PYLON -> !i0ShutterUnlocked && !isl.solved
            ArenaInteractKind.ISLAND1_PYLON_A, ArenaInteractKind.ISLAND1_PYLON_B -> !isl.solved
            ArenaInteractKind.ISLAND1_PYLON_C -> i1PylonCUnlocked && !isl.solved
            ArenaInteractKind.ISLAND2_CRANK_WEST, ArenaInteractKind.ISLAND2_CRANK_EAST -> !isl.solved
            ArenaInteractKind.ISLAND2_CRANK_OUTER -> i2OuterCrankUnlocked && !isl.solved
            ArenaInteractKind.ISLAND2_HARPOON -> isl.solved && colossus.fightState == ColossusFightState.PATROL
        }
    }

    /** Called when the player swings their Relic Sword in awakened phase — shatters Island 2's Crimson Seal Crystal! */
    fun trySlashArenaCrystal(playerPos: Vector3): Boolean {
        if (!active || i2OuterCrankUnlocked) return false
        val isl2 = islands[2]
        if (!isl2.unlocked || isl2.expand < 0.70f) return false
        if (playerPos.dst2(i2LockCrystalPos) <= 3.9f * 3.9f) {
            i2OuterCrankUnlocked = true
            return true
        }
        return false
    }

    fun triggerInteract(colossus: Colossus): ArenaInteractKind? {
        val target = nearestInteract ?: return null
        when (target.kind) {
            ArenaInteractKind.ISLAND0_CUBE -> {
                grabbedBlock = if (grabbedBlock === i0Cube) null else i0Cube
            }
            ArenaInteractKind.ISLAND0_PYLON -> {
                i0PylonStep = (i0PylonStep + 1) % 4
            }
            ArenaInteractKind.ISLAND1_PYLON_A -> {
                i1PylonAStep = (i1PylonAStep + 1) % 4
            }
            ArenaInteractKind.ISLAND1_PYLON_B -> {
                i1PylonBStep = (i1PylonBStep + 1) % 4
            }
            ArenaInteractKind.ISLAND1_PYLON_C -> {
                if (!i1PylonCUnlocked) return null
                i1PylonCStep = (i1PylonCStep + 1) % 4
            }
            ArenaInteractKind.ISLAND2_CRANK_WEST -> {
                i2OuterStep = (i2OuterStep + 1) % 4
                i2MidStep = (i2MidStep + 1) % 4
            }
            ArenaInteractKind.ISLAND2_CRANK_EAST -> {
                i2MidStep = (i2MidStep + 1) % 4
                i2InnerStep = (i2InnerStep + 1) % 4
            }
            ArenaInteractKind.ISLAND2_CRANK_OUTER -> {
                if (!i2OuterCrankUnlocked) return null
                i2OuterStep = (i2OuterStep + 1) % 4
                i2InnerStep = (i2InnerStep + 2) % 4
            }
            ArenaInteractKind.ISLAND2_HARPOON -> {
                if (!islands[2].solved) return null
                if (!colossus.triggerTetherStagger(2, i2HarpoonPos)) return null
            }
        }
        return target.kind
    }

    fun checkLaunchPadTrigger(playerFeetPos: Vector3): AetherLaunchPad? {
        if (!active) return null
        for (pad in launchPads) {
            if (!pad.active || pad.cooldown > 0f) continue
            val dx = playerFeetPos.x - pad.pos.x
            val dz = playerFeetPos.z - pad.pos.z
            val dy = abs(playerFeetPos.y - pad.pos.y)
            if (dx * dx + dz * dz <= pad.radius * pad.radius && dy < 1.25f) {
                pad.cooldown = 0.90f
                pad.pulseFlash = 1f
                justTriggeredLaunchPad = pad
                return pad
            }
        }
        return null
    }

    /** Exact 90-deg local yaw on a Fold-Out Island: 0 = +radial (outward), 1 = +tangent (right), 2 = -radial (inward), 3 = -tangent (left). */
    fun islandLocalYaw(isl: FoldOutIsland, step: Int): Float {
        return when (step and 3) {
            0 -> atan2(isl.radX, isl.radZ)
            1 -> atan2(isl.tangX, isl.tangZ)
            2 -> atan2(-isl.radX, -isl.radZ)
            else -> atan2(-isl.tangX, -isl.tangZ)
        }
    }

    // --- Player Collision & Moving Platform / Fold-Out Island Riding ---

    fun findIslandTopSupport(feetPos: Vector3, margin: Float, maxUp: Float, maxDown: Float): FoldOutIsland? {
        if (!active) return null
        var best: FoldOutIsland? = null
        var bestDy = Float.MAX_VALUE
        for (isl in islands) {
            if (!isl.isSolid) continue
            if (!isl.containsHoriz(feetPos.x, feetPos.z, margin)) continue
            val diff = isl.topY - feetPos.y
            if (diff in -maxDown..maxUp) {
                val d = abs(diff)
                if (d < bestDy) {
                    bestDy = d
                    best = isl
                }
            }
        }
        return best
    }

    fun findIslandStepUpTop(feetPos: Vector3, maxStepUp: Float, outTopPos: Vector3): FoldOutIsland? {
        if (!active) return null
        for (isl in islands) {
            if (!isl.isSolid) continue
            if (!isl.containsHoriz(feetPos.x, feetPos.z, margin = 0.72f)) continue
            val diff = isl.topY - feetPos.y
            if (diff in -0.25f..maxStepUp) {
                // Pull gently 0.35m inward toward island center so player lands cleanly on top!
                val dx = isl.center.x - feetPos.x
                val dz = isl.center.z - feetPos.z
                val d = sqrt(dx * dx + dz * dz).coerceAtLeast(1e-4f)
                val pull = min(0.45f, d * 0.25f)
                outTopPos.set(feetPos.x + (dx / d) * pull, isl.topY, feetPos.z + (dz / d) * pull)
                return isl
            }
        }
        return null
    }

    fun resolveIslandSolids(pos: Vector3, radius: Float, outNormal: Vector3): Boolean {
        if (!active) return false
        var hitAny = false
        outNormal.setZero()
        lastIslandSupport = null
        var bestUpY = -2f

        for (isl in islands) {
            if (!isl.isSolid) continue
            val halfT = isl.deckThickness * 0.5f
            val dy = pos.y - isl.center.y
            if (abs(dy) > halfT + radius) continue
            if (!isl.containsHoriz(pos.x, pos.z, margin = radius)) continue
            if (dy >= 0f && isl.containsHoriz(pos.x, pos.z, margin = radius * 0.4f)) {
                val pen = (halfT + radius) - dy
                if (pen > 0f) {
                    pos.y += pen
                    hitAny = true
                    if (1f > bestUpY) {
                        bestUpY = 1f
                        outNormal.set(0f, 1f, 0f)
                        lastIslandSupport = isl
                    }
                }
            } else if (dy < 0f && abs(dy) < halfT + radius && isl.containsHoriz(pos.x, pos.z, margin = 0f)) {
                val pen = (halfT + radius) + dy
                if (pen > 0f) {
                    pos.y -= pen
                    hitAny = true
                    if (-1f > bestUpY) {
                        bestUpY = -1f
                        outNormal.set(0f, -1f, 0f)
                    }
                }
            }
        }

        // Solid draggable Rune Cube on Island 0 (skipped while grabbed)
        if (islands[0].expand > 0.65f && grabbedBlock !== i0Cube) {
            val h = i0Cube.halfSize
            val relX = pos.x - i0Cube.pos.x
            val relY = pos.y - i0Cube.pos.y
            val relZ = pos.z - i0Cube.pos.z
            val qx = MathUtils.clamp(relX, -h, h)
            val qy = MathUtils.clamp(relY, -h, h)
            val qz = MathUtils.clamp(relZ, -h, h)
            val dx = relX - qx; val dy = relY - qy; val dz = relZ - qz
            val d2 = dx * dx + dy * dy + dz * dz
            if (d2 < radius * radius && d2 > 1e-7f) {
                val d = sqrt(d2)
                val pen = radius - d
                val nx = dx / d; val ny = dy / d; val nz = dz / d
                pos.x += nx * pen; pos.y += ny * pen; pos.z += nz * pen
                hitAny = true
                if (ny > bestUpY) {
                    bestUpY = ny
                    outNormal.set(nx, ny, nz)
                }
            }
        }

        // Solid Stone Shutter Gate on Island 0 (blocks entering Right Wing until opened by Outer Wing Pylon!)
        val isl0 = islands[0]
        if (isl0.expand > 0.65f && i0ShutterOpen < 0.72f) {
            val gateH = 3.2f * (1f - i0ShutterOpen)
            val localY = pos.y - isl0.topY
            if (localY > -0.2f && localY < gateH + radius) {
                isl0.worldToLocalTR(pos.x, pos.z, tmpLocal)
                val relT = tmpLocal.x - 2.9f
                val relR = tmpLocal.z
                if (abs(relR) < 3.55f + radius && abs(relT) < 0.48f + radius) {
                    val pushT = (0.48f + radius) - abs(relT)
                    val sign = if (relT >= 0f) 1f else -1f
                    val nx = isl0.tangX * sign
                    val nz = isl0.tangZ * sign
                    pos.x += nx * pushT
                    pos.z += nz * pushT
                    hitAny = true
                    if (0f > bestUpY) {
                        bestUpY = 0f
                        outNormal.set(nx, 0f, nz)
                    }
                }
            }
        }
        return hitAny
    }

    fun resolvePlatforms(pos: Vector3, radius: Float, outNormal: Vector3): Boolean {
        if (!active) return false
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

            val rx = dx - qx; val ry = dy - qy; val rz = dz - qz
            val d2 = rx * rx + ry * ry + rz * rz
            if (d2 >= radius * radius) continue

            val pen: Float
            val nx: Float; val ny: Float; val nz: Float
            if (d2 > 1e-7f) {
                val d = sqrt(d2)
                pen = radius - d
                nx = rx / d; ny = ry / d; nz = rz / d
            } else {
                pen = (halfT - dy) + radius
                nx = 0f; ny = 1f; nz = 0f
            }
            pos.x += nx * pen; pos.y += ny * pen; pos.z += nz * pen
            hitAny = true
            if (ny > bestUpY) {
                bestUpY = ny
                outNormal.set(nx, ny, nz).nor()
                if (ny > 0.55f) lastSupport = p
            }
        }
        return hitAny
    }

    fun findTopSupport(feetPos: Vector3, margin: Float, maxUp: Float, maxDown: Float): ArenaMovingPlatform? {
        if (!active) return null
        var best: ArenaMovingPlatform? = null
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

    fun findStepUpTop(feetPos: Vector3, maxStepUp: Float, outTopPos: Vector3): ArenaMovingPlatform? {
        if (!active) return null
        for (p in platforms) {
            if (!p.isSolid) continue
            val dx = feetPos.x - p.x
            val dz = feetPos.z - p.z
            val r = p.radius + 0.70f
            if (dx * dx + dz * dz > r * r) continue
            val diff = p.topY - feetPos.y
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
}
