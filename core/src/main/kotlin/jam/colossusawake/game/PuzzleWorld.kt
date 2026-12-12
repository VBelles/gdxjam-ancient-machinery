package jam.colossusawake.game

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import jam.colossusawake.world.Terrain
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The sanctuary puzzles, laid out on one shared lattice of [CELL] m cells with heights in whole metres.
 *
 * Rules (one role per piece):
 *  - Sun magnifier: fixed source, fires one way.
 *  - Laser relay: [E] turns it 90° clockwise; whatever light reaches its crystal leaves where its arrow points.
 *  - Splitter: same, but light leaves through both nozzles (arrow and 90° to its left).
 *  - Seal obelisk: only receives. While lit, its conduit carries power.
 *  - Pressure plate: pressed by the player or a rune crate; its conduit carries power.
 *  - Gear machine: its conduit carries power while the three rings are aligned (levers turn two rings each).
 *  - Powered conduits open shutter gates, wake lifts and unlock relays / the altar. Unpowered pieces stay dark.
 *  - A powered lift rises while the player or a crate stands on it; crates ride it up and are pulled off at the top.
 *  - Warden sentinel: guards its court; lured into charging across a beam it shatters, and its conduit carries power.
 *  - Light flies [BEAM_H] above the floor it starts on and stops at walls two levels higher, crates and closed gates.
 *  - Each wing's last beam leaves through its exit and crosses the causeway into the hub's core cradle.
 */
class PuzzleWorld(private val structures: Structures, private val fx: FightFx) {

    enum class Dir(val dx: Int, val dz: Int) {
        N(0, -1), E(1, 0), S(0, 1), W(-1, 0);

        val cw: Dir get() = entries[(ordinal + 1) % 4]
        val ccw: Dir get() = entries[(ordinal + 3) % 4]
        val yaw: Float get() = atan2(dx.toFloat(), dz.toFloat())
    }

    private interface Source {
        val powerOut: Boolean
    }

    private abstract class Piece(val gx: Int, val gz: Int, val level: Int) {
        val links = ArrayList<Link>()
        val powered: Boolean get() = links.any { it.on }
    }

    private class Sun(gx: Int, gz: Int, level: Int, val dir: Dir, val mech: Structures.Mechanism) : Piece(gx, gz, level)

    private class Relay(
        gx: Int, gz: Int, level: Int,
        val startDir: Dir, val solveDir: Dir, val splitter: Boolean,
        val mech: Structures.Mechanism,
    ) : Piece(gx, gz, level) {
        var dir = startDir
        var lit = false
        val locked: Boolean get() = links.isNotEmpty() && !powered
        fun outputs(): Array<Dir> = if (splitter) arrayOf(dir, dir.ccw) else arrayOf(dir)
    }

    private class Obelisk(gx: Int, gz: Int, level: Int, val mech: Structures.Mechanism) : Piece(gx, gz, level), Source {
        var lit = false
        override val powerOut: Boolean get() = lit
    }

    private class Plate(gx: Int, gz: Int, level: Int, val mech: Structures.Mechanism) : Piece(gx, gz, level), Source {
        var pressed = false
        override val powerOut: Boolean get() = pressed
    }

    private class Shutter(gx: Int, gz: Int, level: Int, val mech: Structures.Mechanism) : Piece(gx, gz, level) {
        var open = 0f
    }

    private class Lift(gx: Int, gz: Int, level: Int, val rise: Int, val mech: Structures.Mechanism) : Piece(gx, gz, level) {
        val top: Float get() = level + LIFT_REST + mech.platforms.first().curLift
    }

    private class Gears(gx: Int, gz: Int, level: Int, val gp: AnimatedGearPuzzle, val levers: List<Vector3>) : Piece(gx, gz, level), Source {
        override val powerOut: Boolean get() = gp.ringSteps.all { ((it % 8) + 8) % 8 == 0 }
    }

    private class Cradle(gx: Int, gz: Int, level: Int, val mech: Structures.Mechanism) : Piece(gx, gz, level), Source {
        val inputs = HashSet<Dir>()
        var full = false
        override val powerOut: Boolean get() = full
    }

    private class Altar(gx: Int, gz: Int, level: Int, val mech: Structures.Mechanism) : Piece(gx, gz, level)

    private class Block(gx: Int, gz: Int, level: Int, val top: Float, val radius: Float) : Piece(gx, gz, level)

    /** The warden sentinel: guards its court and only a sunbeam crossed mid-lunge breaks it. Dead, it powers its conduit. */
    private class Warden(val enemy: PracticeEnemy, val home: Vector3, val minX: Float, val maxX: Float, val minZ: Float, val maxZ: Float) : Source {
        override val powerOut: Boolean get() = !enemy.alive
    }

    private class Link(val source: Source, val run: Structures.ConduitRun, val path: List<Vector3>, val length: Float) {
        val on: Boolean get() = source.powerOut
        val beads = ArrayList<SceneNode>()
    }

    private class Crate(val startGx: Int, val startGz: Int, val solveGx: Int, val solveGz: Int, val startLevel: Int, val node: SceneNode) {
        var level = startLevel
        var gx = startGx
        var gz = startGz
        var fromGx = startGx
        var fromGz = startGz
        var t = 1f
        val moving: Boolean get() = t < 1f
    }

    /** A precinct's height map ('.' = ground, digits = metres) centred on lattice cell (ox, oz). */
    private class Area(ox: Int, oz: Int, val heights: Array<String>, localExit: Triple<Int, Int, Dir>?) {
        val cols = heights[0].length
        val rows = heights.size
        init {
            require(heights.all { row -> row.length == cols && row.all { it == '.' || it in '1'..'4' } })
        }
        val minGx = ox - cols / 2
        val minGz = oz - rows / 2
        val exit = localExit?.let { Triple(minGx + it.first, minGz + it.second, it.third) }
        fun contains(gx: Int, gz: Int) = gx - minGx in 0 until cols && gz - minGz in 0 until rows
        fun height(gx: Int, gz: Int): Int {
            val ch = heights[gz - minGz][gx - minGx]
            return if (ch in '0'..'9') ch - '0' else 0
        }
        fun gx(c: Int) = minGx + c
        fun gz(r: Int) = minGz + r
    }

    private class BeamSeg(val start: Vector3 = Vector3(), val end: Vector3 = Vector3(), var open: Boolean = false, var grand: Boolean = false)

    private class BeamVis(val root: SceneNode, val body: SceneNode, val tail: SceneNode, val halo: SceneNode)

    val root = SceneNode()
    var onEvent: (String) -> Unit = {}
    var onShatter: (Vector3) -> Unit = {}

    val spawn = Vector3()
    val altarPos = Vector3()
    val courtFront = Vector3()

    private val baseY = Terrain.height(HUB_X, SANCT_Z)

    var swordPulled = false
        private set
    val cradleCorePos = Vector3()
    private var cradleCore: SceneNode? = null
    private var time = 0f

    private val areas = ArrayList<Area>()
    private val pieces = HashMap<Long, Piece>()
    private val suns = ArrayList<Sun>()
    private val relays = ArrayList<Relay>()
    private val obelisks = ArrayList<Obelisk>()
    private val plates = ArrayList<Plate>()
    private val shutters = ArrayList<Shutter>()
    private val lifts = ArrayList<Lift>()
    private val gears = ArrayList<Gears>()
    private val links = ArrayList<Link>()
    private val crates = ArrayList<Crate>()
    private val foldRecs = ArrayList<FoldRec>()
    private lateinit var cradle: Cradle
    private val wardenLane = FightFx.MAX_LANES - 1
    private var warden: Warden? = null
    private val hitDir = Vector3()
    private lateinit var altar: Altar
    private lateinit var swordNode: SceneNode

    private val segs = ArrayList<BeamSeg>()
    private var segCount = 0
    private val beamPool = ArrayList<BeamVis>()
    private val beadPool = ArrayList<SceneNode>()
    private val visited = HashSet<Long>()
    private lateinit var beadMesh: com.badlogic.gdx.graphics.Mesh
    private lateinit var beadMat: StandardMaterial
    private val bodyLayers = beamLayers(false)
    private val tailLayers = beamLayers(true)
    private val haloLayers = listOf(
        BasicNode(structures.track(PolyhedronBuilder.createIcosahedronMesh(0.5f, 1)), BasicMaterial(Colors.hexToLinear(0xff6a1a).scl(0.8f), 0.12f)),
        BasicNode(structures.track(PolyhedronBuilder.createIcosahedronMesh(0.24f, 1)), BasicMaterial(Colors.hexToLinear(0xffa040), 0.3f)),
        BasicNode(structures.track(PolyhedronBuilder.createIcosahedronMesh(0.1f, 1)), BasicMaterial(Colors.hexToLinear(0xfff0d0), 0.85f)),
    )
    private val beamBeadMesh = structures.track(PolyhedronBuilder.createOctahedronMesh(0.11f))
    private val beamBeadMat = BasicMaterial(Colors.hexToLinear(0xfff4d8), 1f)

    private var pullT = 1f
    private val pullFrom = Vector3()
    private val pullTo = Vector3()
    private var pullYaw = 0f

    private val runeOn = Colors.hexToLinear(0x36efff)
    private val runeOff = Colors.hexToLinear(0x2c3236)

    private val tmpA = Vector3()
    private val tmpB = Vector3()
    private val lastOn = HashMap<Any, Boolean>()
    private val tmpP = Vector3()

    init {
        beadMesh = structures.track(PolyhedronBuilder.createBoxMesh(0.13f, 0.06f, 0.13f))
        beadMat = StandardMaterial(Colors.hexToLinear(0xb8faff), Colors.hexToLinear(0xb8faff), 2.5f, 0.25f, 0.1f)
        buildHub()
        buildEast()
        buildWest()
        buildNorth()
        for (a in areas) buildLedges(a)
        buildMarkers()
        spawn.set(HUB_X, Terrain.height(HUB_X, SANCT_Z + SPAWN_BACK), SANCT_Z + SPAWN_BACK)
        altarPos.set(wx(altar.gx), baseY, wz(altar.gz))
        courtFront.set(altarPos.x, baseY, altarPos.z + 5f)
        resetAll()
    }

    // ------------------------------------------------------------------ layout

    /*
     * Hub. Light from the three wings meets at the core cradle; its conduit unseals the sword altar.
     *
     *     0 1 2 3 4 5 6 7 8 9 A B C
     *  0  . . . . . . | . . . . . .      | = beam from the north wing
     *  3  . . . c . . | . . c . . .      c = capital pillar
     *  6  - - - - - - K - - - - - -      K = core cradle, - = beams from west / east
     *  9  . . . c . . A . . c . . .      A = sword altar (conduit from K)
     */
    private fun buildHub() {
        val a = area(0, 0, Array(13) { "............." }, null)
        cradle = Cradle(a.gx(6), a.gz(6), 0, mech("core_cradle", a.gx(6), a.gz(6), 0, 0f)).also { put(it) }
        cradleCore = structures.lastCradleCore
        cradleCorePos.set(wx(a.gx(6)), baseY + CRADLE_CORE_Y, wz(a.gz(6)))
        altar = Altar(a.gx(6), a.gz(9), 0, mech("sword_altar", a.gx(6), a.gz(9), 0, PI.toFloat())).also { put(it) }
        swordNode = structures.altarSword ?: error("altar sword")
        link(cradle, altar, listOf(a.gx(6) to a.gz(6), a.gx(6) to a.gz(9)), 1.7f, 2.4f)
        for ((c, r) in listOf(3 to 3, 9 to 3, 3 to 9, 9 to 9)) decor("capital", a.gx(c), a.gz(r), 0)
    }

    /*
     * East wing, "Sun Court": the sun's beam splits the court in two. A crate pushed into it casts a shadow to cross;
     * the second crate goes through that shadow into the niche plate, which opens the gate and frees the relay. The
     * shield crate then has to come out of the beam so the light reaches the relay again.
     *
     *     0 1 2 3 4 5 6 7 8 9 A B C
     *  1  2 2 2 2 . . . . . | 2 P 2      P  plate (conduits -> gate G and relay R), 2 wall / niche
     *  6  < . . . G . . . . R . . 2      R  relay (locked by P), G gate, < exit towards the hub
     *  9  1 . . A . . . . . | . . .      A, B  crates: one shields, the other rides the shadow to the plate
     * 11  2 B . . . . . . . S . . 1      S  sun (north)
     */
    private fun buildEast() {
        val a = area(SIDE_OFFSET, 0, arrayOf(
            "22221...12222",
            "2222......2.2",
            "222.......2.2",
            "1.........2.2",
            "............1",
            ".............",
            "............2",
            "............2",
            "............1",
            "1............",
            "2............",
            "2...........1",
            "221...1122222",
        ), Triple(0, 6, Dir.W))
        // Broad stair to the broken overlook, clear of the northbound crate route.
        for (c in 1..2) {
            stairs(a, c, 4, 0, Dir.N)
            stairs(a, c, 3, 1, Dir.N)
        }
        sun(a, 9, 11, Dir.N)
        val r = relay(a, 9, 6, Dir.N, Dir.W)
        val p = plate(a, 11, 1)
        val g = shutter(a, 4, 6, alongX = false)
        crate(a, 3, 9, 11, 1)
        crate(a, 1, 11, 10, 10)
        link(p, r, cells(a, 11 to 1, 11 to 6, 9 to 6), 1.0f, 0.9f)
        link(p, g, cells(a, 11 to 1, 11 to 4, 4 to 4, 4 to 6), 1.0f, 0.5f)
        for ((c, rr) in listOf(12 to 0, 0 to 12, 12 to 12)) decor("small", a.gx(c), a.gz(rr), 2)
    }

    /*
     * West wing, "Foundry": one crate on the plate wakes the lift that carries the other crate up to the terrace plate,
     * but the first crate sits in the sun's path, so it must come off again once the second is safely on the terrace.
     *
     *     0 1 2 3 4 5 6 7 8 9 A B C
     *  1  2 2 2 2 # # V # # 2 2 2 2      V  gear machine (conduit -> relay R2), terrace at 2 m
     *  2  2 2 2 2 2 2 2 2 = 2 Q 2 2      Q  terrace plate (conduit -> gate G)
     *  4  2 . . . L . . . = ^ ^ . 1      L  lift (0 -> 2) powered by plate P, ^ stairs
     *  6  . . . . . . . . R2- - G >      R2 relay locked by the gears, G gate, > exit towards the hub
     *  7  . . . . . C . . | . . # .      C  crates
     *  8  1 . . C . . . . | . . . .
     * 10  2 S - - - P - - R1. . . 2      S  sun (east), P plate, R1 relay
     */
    private fun buildWest() {
        val a = area(-SIDE_OFFSET, 0, arrayOf(
            "2222222222222",
            "2222222222222",
            "2222222222222",
            "2222222222222",
            "2...........1",
            "1............",
            ".............",
            ".............",
            "1............",
            "2...........1",
            "2...........2",
            "2...........2",
            "211...122..12",
        ), Triple(12, 6, Dir.E))
        sun(a, 1, 10, Dir.E)
        relay(a, 8, 10, Dir.E, Dir.N)
        val r2 = relay(a, 8, 6, Dir.N, Dir.E)
        val g = gearMachine(a, 6, 1, 2)
        val l = lift(a, 4, 4, 2)
        val p = plate(a, 5, 10)
        val q = plate(a, 10, 2)
        val gate = shutter(a, 11, 6, alongX = false)
        for (c in 9..10) {
            stairs(a, c, 5, 0, Dir.N)
            stairs(a, c, 4, 1, Dir.N)
        }
        crate(a, 3, 8, 5, 9)
        crate(a, 6, 7, 10, 2)
        link(g, r2, cells(a, 8 to 1, 8 to 3, 8 to 4, 8 to 6), 0f, 0.8f)
        link(p, l, cells(a, 5 to 10, 5 to 4, 4 to 4), 1.0f, 1.0f)
        link(q, gate, cells(a, 10 to 2, 11 to 2, 11 to 6), 1.0f, 0.5f)
        for ((c, r) in listOf(0 to 12, 12 to 12, 0 to 0)) decor("small", a.gx(c), a.gz(r), 2)
    }

    /*
     * North wing, "Warden's Court": the sun's relay is locked by a plate across the gallery; once it turns, light runs
     * down to the court, where the warden sentinel guards the splitter. Lure it into the beam: its lunge shatters it and
     * frees the splitter, whose west nozzle lights the obelisk that wakes the lift to the terrace, and the terrace plate
     * opens the last gate.
     *
     *     0 1 2 3 4 5 6 7 8 9 A B C
     *  1  4 S - - - - - - - - R1. 4      R1 relay (locked by plate A)
     *  2  2 . . A . . . . . . | . 2      A  plate for crate C
     *  3  1 . . . . . . > > 2 | . 1      > <  stairs up to the gallery terraces, so no corner of the court traps you
     *  4  2 2 2 2 2 . . 2 2 2 C . 2      C  crate in the gap, 4 outer wall
     *  5  2 2 < < . . . . . . . . 2
     *  7  2 O - - - - X - - - R2. 2      X  splitter (locked by the warden), O obelisk (conduit -> lift L)
     *  8  . . . . K . | . 2 2 2 Q 2      K  warden's court (cols 1-7, rows 5-11), Q terrace plate (conduit -> gate G)
     *  9  . . . . . . | L 2 2 2 2 2      L  lift (0 -> 2)
     * 10  1 . . . . . . . 2 D 2 2 2      G  gate, D crate for Q
     * 11  2 . . . . # G # . 2 2 2 2      # gate posts
     * 12  4 2 2 1 . . v . . 2 2 2 2      v  exit towards the hub
     */
    private fun buildNorth() {
        val a = area(0, -NORTH_OFFSET, arrayOf(
            "44222...22244",
            "4...........4",
            "2...........2",
            "1........2..1",
            "22222..222..2",
            "22..........2",
            "1............",
            "2...........2",
            "........22222",
            "........22222",
            "1.......22222",
            "2........2222",
            "4221.....2222",
        ), Triple(6, 12, Dir.S))
        sun(a, 1, 1, Dir.E)
        val r1 = relay(a, 10, 1, Dir.E, Dir.S)
        relay(a, 10, 7, Dir.S, Dir.W)
        val x = relay(a, 6, 7, Dir.N, Dir.W, splitter = true)
        val o = obelisk(a, 1, 7)
        val l = lift(a, 7, 9, 2)
        val g = shutter(a, 6, 11, alongX = true)
        val pa = plate(a, 3, 2)
        val q = plate(a, 11, 8)
        stairs(a, 3, 5, 0, Dir.W)
        stairs(a, 2, 5, 1, Dir.W)
        stairs(a, 7, 3, 0, Dir.E)
        stairs(a, 8, 3, 1, Dir.E)
        crate(a, 10, 4, 3, 2)
        crate(a, 9, 10, 11, 8)
        val w = warden(a, 4, 8, 1, 5, 7, 11)
        link(pa, r1, cells(a, 3 to 2, 9 to 2, 9 to 1), 1.0f, 0.9f)
        link(w, x, cells(a, 4 to 8, 4 to 6, 6 to 6, 6 to 7), 0.6f, 0.9f)
        link(o, l, cells(a, 1 to 7, 1 to 8, 7 to 8, 7 to 9), 1.75f, 1.0f)
        link(q, g, cells(a, 11 to 8, 11 to 10, 6 to 10, 6 to 11), 1.0f, 0.5f)
        for ((c, r) in listOf(0 to 0, 12 to 0, 0 to 12)) decor("small", a.gx(c), a.gz(r), 4)
    }

    // ------------------------------------------------------------------ builders

    private fun area(ox: Int, oz: Int, heights: Array<String>, exit: Triple<Int, Int, Dir>?): Area =
        Area(ox, oz, heights, exit).also { areas.add(it) }

    private fun key(gx: Int, gz: Int): Long = (gx.toLong() shl 32) or (gz.toLong() and 0xffffffffL)

    private fun put(p: Piece) {
        val area = checkNotNull(areaOf(p.gx, p.gz))
        check(area.height(p.gx, p.gz) == p.level) { "Wrong elevation at (${p.gx}, ${p.gz})" }
        check(pieces.put(key(p.gx, p.gz), p) == null) { "Occupied puzzle cell (${p.gx}, ${p.gz})" }
    }

    private fun wx(gx: Int): Float = HUB_X + gx * CELL
    private fun gridX(x: Float): Int = ((x - HUB_X) / CELL).roundToInt()
    private fun gridZ(z: Float): Int = ((z - SANCT_Z) / CELL).roundToInt()
    private fun wz(gz: Int): Float = SANCT_Z + gz * CELL

    private fun areaOf(gx: Int, gz: Int): Area? = areas.firstOrNull { it.contains(gx, gz) }

    private fun height(gx: Int, gz: Int): Int = areaOf(gx, gz)?.height(gx, gz) ?: 0

    private fun cells(a: Area, vararg corners: Pair<Int, Int>): List<Pair<Int, Int>> = corners.map { a.gx(it.first) to a.gz(it.second) }

    private fun place(node: SceneNode, gx: Int, gz: Int, level: Float, rotY: Float = 0f, cull: Float = 16f): SceneNode {
        node.position.set(wx(gx), baseY + level, wz(gz))
        node.rotY = rotY
        node.cullRadius = cull
        root.add(node)
        return node
    }

    private fun mech(key: String, gx: Int, gz: Int, level: Int, rotY: Float, lift: Float = 0f): Structures.Mechanism {
        val m = structures.buildMechanism(key)
        place(m.node, gx, gz, level.toFloat() + lift, rotY)
        return m
    }

    private fun sun(a: Area, c: Int, r: Int, dir: Dir) {
        val gx = a.gx(c)
        val gz = a.gz(r)
        val lv = a.height(gx, gz)
        suns.add(Sun(gx, gz, lv, dir, mech("sun_magnifier", gx, gz, lv, dir.yaw).also { it.powered = true }).also { put(it) })
    }

    private fun relay(a: Area, c: Int, r: Int, start: Dir, solve: Dir, splitter: Boolean = false): Relay {
        val gx = a.gx(c)
        val gz = a.gz(r)
        val lv = a.height(gx, gz)
        place(structures.buildLedge(1.6f, 1.6f, PLINTH), gx, gz, lv.toFloat())
        val m = mech(if (splitter) "splitter" else "laser", gx, gz, lv, 0f, PLINTH)
        return Relay(gx, gz, lv, start, solve, splitter, m).also { relays.add(it); put(it) }
    }

    private fun obelisk(a: Area, c: Int, r: Int): Obelisk {
        val gx = a.gx(c)
        val gz = a.gz(r)
        val lv = a.height(gx, gz)
        return Obelisk(gx, gz, lv, mech("seal_obelisk", gx, gz, lv, 0f)).also { obelisks.add(it); put(it) }
    }

    private fun plate(a: Area, c: Int, r: Int): Plate {
        val gx = a.gx(c)
        val gz = a.gz(r)
        val lv = a.height(gx, gz)
        return Plate(gx, gz, lv, mech("plate", gx, gz, lv, 0f, -0.06f)).also { plates.add(it); put(it) }
    }

    private fun shutter(a: Area, c: Int, r: Int, alongX: Boolean): Shutter {
        val gx = a.gx(c)
        val gz = a.gz(r)
        val lv = a.height(gx, gz)
        // The beam runs through the centre. Both jambs occupy neighbouring cells.
        for (side in intArrayOf(-1, 1)) {
            val x = if (alongX) gx + side else gx
            val z = if (alongX) gz else gz + side
            check(a.height(x, z) == lv)
            put(Block(x, z, lv, lv + 3.5f, 0.46f))
        }
        return Shutter(gx, gz, lv, mech("shutter_gate", gx, gz, lv, if (alongX) 0f else (PI / 2.0).toFloat())).also { shutters.add(it); put(it) }
    }

    private fun lift(a: Area, c: Int, r: Int, rise: Int): Lift {
        val gx = a.gx(c)
        val gz = a.gz(r)
        val lv = a.height(gx, gz)
        val m = structures.buildMechanism("platform", rise - LIFT_REST)
        place(m.node, gx, gz, lv + LIFT_REST - LIFT_TOP)
        m.node.scale.set(LIFT_SCALE, 1f, LIFT_SCALE)
        return Lift(gx, gz, lv, rise, m).also { lifts.add(it); put(it) }
    }

    private fun gearMachine(a: Area, c: Int, r: Int, level: Int): Gears {
        val gx = a.gx(c)
        val gz = a.gz(r)
        val node = place(structures.buildStructure("gears") ?: error("gears"), gx, gz, level.toFloat(), cull = 20f)
        val gp = structures.animatedGearPuzzles.last()
        val levers = node.children.filter { it.leverIndex != null }.sortedBy { it.leverIndex }
            .map { Vector3(node.position).add(it.position) }
        val g = Gears(gx, gz, level, gp, levers)
        gears.add(g)
        for (dc in -2..2) if (dc != 0) put(Block(gx + dc, gz, level, level + 6f, 0.6f))
        for (dc in -1..1) put(Block(gx + dc, gz + 1, level, level + 1.7f, 0.42f))
        put(g)
        return g
    }

    /** The warden hovers at (c, r) and is leashed to the cells (c0, r0)..(c1, r1). */
    private fun warden(a: Area, c: Int, r: Int, c0: Int, r0: Int, c1: Int, r1: Int): Warden {
        val rig = structures.buildSentinelRig()
        rig.root.setCollidableSubtree(false)
        root.add(rig.root)
        val home = Vector3(wx(a.gx(c)), baseY, wz(a.gz(r)))
        val e = PracticeEnemy(rig, Vector3(home), fx.particles, maxHp = 1, respawns = false, fierce = true)
        val h = CELL * 0.5f
        return Warden(e, home, wx(a.gx(c0)) - h, wx(a.gx(c1)) + h, wz(a.gz(r0)) - h, wz(a.gz(r1)) + h).also { warden = it }
    }

    private fun stairs(a: Area, c: Int, r: Int, from: Int, up: Dir) {
        val gx = a.gx(c)
        val gz = a.gz(r)
        place(structures.buildStairFlight(from.toFloat(), run = CELL, width = CELL), gx, gz, 0f, atan2(-up.dx.toFloat(), -up.dz.toFloat()))
        put(Block(gx, gz, 0, from + 1f, 1f))
    }

    private fun decor(key: String, gx: Int, gz: Int, level: Int) {
        place(structures.buildStructure(key) ?: error(key), gx, gz, level.toFloat())
        put(Block(gx, gz, level, level + 4f, 0.5f))
    }

    private fun crate(a: Area, c: Int, r: Int, sc: Int, sr: Int) {
        val node = structures.buildStructure("crate") ?: error("crate")
        node.scale.set(CRATE_SCALE, CRATE_SCALE, CRATE_SCALE)
        node.cullRadius = 8f
        root.add(node)
        val gx = a.gx(c)
        val gz = a.gz(r)
        check(walkable(gx, gz, a.height(gx, gz))) { "Blocked crate spawn at ($gx, $gz)" }
        crates.add(Crate(gx, gz, a.gx(sc), a.gz(sr), a.height(gx, gz), node))
    }

    /** Conduit between two pieces along grid corners; [trimA]/[trimB] stop it at the pieces' rims. */
    private fun link(from: Source, to: Piece, corners: List<Pair<Int, Int>>, trimA: Float, trimB: Float) {
        val cellsPath = ArrayList<Pair<Int, Int>>()
        for (i in 0 until corners.size - 1) {
            val (ax, az) = corners[i]
            val (bx, bz) = corners[i + 1]
            val n = max(abs(bx - ax), abs(bz - az))
            for (k in 0 until n) cellsPath.add((ax + (bx - ax).coerceIn(-1, 1) * k) to (az + (bz - az).coerceIn(-1, 1) * k))
        }
        cellsPath.add(corners.last())
        val pts = ArrayList<Vector3>()
        fun add(x: Float, y: Float, z: Float) {
            if (pts.size >= 2) {
                val p = pts[pts.size - 1]
                val q = pts[pts.size - 2]
                val colX = abs(p.x - q.x) < 0.01f && abs(p.x - x) < 0.01f && abs(p.y - q.y) < 0.01f && abs(p.y - y) < 0.01f
                val colZ = abs(p.z - q.z) < 0.01f && abs(p.z - z) < 0.01f && abs(p.y - q.y) < 0.01f && abs(p.y - y) < 0.01f
                if (colX || colZ) { p.set(x, y, z); return }
            }
            pts.add(Vector3(x, y, z))
        }
        for (i in cellsPath.indices) {
            val (gx, gz) = cellsPath[i]
            val h = height(gx, gz)
            if (i > 0) {
                val (px, pz) = cellsPath[i - 1]
                val ph = height(px, pz)
                if (ph != h) {
                    val bx = (wx(px) + wx(gx)) * 0.5f
                    val bz = (wz(pz) + wz(gz)) * 0.5f
                    add(bx, baseY + ph, bz)
                    add(bx, baseY + h, bz)
                }
            }
            add(wx(gx), baseY + h, wz(gz))
        }
        trim(pts, trimA)
        pts.reverse()
        trim(pts, trimB)
        pts.reverse()
        val run = structures.buildConduitRun(pts)
        root.add(run.node.also { it.cullRadius = 0f })
        var len = 0f
        for (i in 0 until pts.size - 1) len += pts[i].dst(pts[i + 1])
        val l = Link(from, run, pts, len)
        val n = max(2, (len / 1.6f).toInt())
        repeat(n) { l.beads.add(StandardNode(beadMesh, beadMat).also { b -> root.add(b) }) }
        links.add(l)
        to.links.add(l)
        if (from is Obelisk && pts.size >= 2) {
            from.mech.node.rotY = atan2(pts[1].x - pts[0].x, pts[1].z - pts[0].z)
        }
    }

    private fun trim(pts: ArrayList<Vector3>, amount: Float) {
        var left = amount
        while (left > 0f && pts.size >= 2) {
            val a = pts[0]
            val b = pts[1]
            val d = a.dst(b)
            if (d > left + 0.05f) {
                a.lerp(b, left / d)
                return
            }
            left -= d
            pts.removeAt(0)
        }
    }

    private fun buildLedges(a: Area) {
        for (r in 0 until a.rows) for (c in 0 until a.cols) {
            val gx = a.gx(c)
            val gz = a.gz(r)
            val h = a.height(gx, gz)
            if (h == 0) continue
            val variant = ((gx * 73) xor (gz * 31 + gx * gz)) and 3
            place(structures.buildMasonry(h, variant), gx, gz, 0f, cull = h + CELL)
        }
    }

    private fun buildMarkers() {
        fun line(gx0: Int, gz0: Int, gx1: Int, gz1: Int) {
            val dx = (gx1 - gx0).coerceIn(-1, 1)
            val dz = (gz1 - gz0).coerceIn(-1, 1)
            val n = max(abs(gx1 - gx0), abs(gz1 - gz0))
            var k = 2
            while (k <= n - 2) {
                for (side in intArrayOf(-2, 2)) {
                    val gx = gx0 + dx * k + dz * side
                    val gz = gz0 + dz * k + dx * side
                    place(structures.buildStructure("small") ?: error("small"), gx, gz, 0f)
                }
                k += 5
            }
        }
        line(7, 0, 23, 0)
        line(-7, 0, -23, 0)
        line(0, -7, 0, -22)
        line(0, 7, 0, 11)
    }

    // ------------------------------------------------------------------ state

    fun markSwordPulled() {
        swordPulled = true
        swordNode.visible = false
        cradleCore?.visible = false
    }

    /** World position of the planted blade's grip, raised [lift] metres out of the stone. */
    fun bladeGrip(lift: Float, out: Vector3): Vector3 {
        swordNode.position.y = SWORD_BASE_Y + lift
        return out.set(altarPos.x, baseY + SWORD_BASE_Y + lift + RelicSword.GRIP_Y, altarPos.z)
    }

    // ------------------------------------------------------------------ awakening fold

    private class FoldRec(val node: SceneNode, val pos: Vector3, val rx: Float, val ry: Float, val rz: Float, val scale: Vector3, val cull: Float, val h1: Float, val h2: Float)

    /** Freezes the puzzles and records every piece so [fold] can fly them into the Colossus. */
    fun beginFold() {
        fx.hideLane(wardenLane)
        if (foldRecs.isNotEmpty()) return
        for (b in beamPool) { b.root.visible = false; b.halo.visible = false }
        for (b in beadPool) b.visible = false
        for (l in links) for (b in l.beads) b.visible = false
        for ((i, n) in root.children.withIndex()) {
            if (!n.visible || n === altar.mech.node) continue
            n.setCollidableSubtree(false)
            val h1 = fract(sin(i * 12.9898f) * 43758.5453f)
            val h2 = fract(sin(i * 78.233f) * 12543.123f)
            foldRecs.add(FoldRec(n, Vector3(n.position), n.rotX, n.rotY, n.rotZ, Vector3(n.scale), n.cullRadius, h1, h2))
            n.cullRadius = 0f
        }
    }

    /** Pieces lift off in a staggered vortex and are swallowed by the Colossus body around [target] (u = 0..1). */
    fun fold(u: Float, target: Vector3, eye: Vector3) {
        for (r in foldRecs) {
            val stagger = 0.08f + r.h1 * 0.34f
            val lt = ((u - stagger * 0.72f) / (1f - stagger * 0.72f)).coerceIn(0f, 1f)
            val e = smooth(lt)
            val mid = sin(e * PI.toFloat())
            val n = r.node
            n.position.set(r.pos).lerp(tmpA.set(target).add((r.h1 - 0.5f) * 18f, (r.h2 - 0.5f) * 26f, (r.h1 - r.h2) * 12f), e)
            n.position.y += mid * (16f + 22f * r.h2)
            n.position.x += mid * (if (r.h1 > 0.5f) 1f else -1f) * (8f + 14f * r.h2)
            n.rotX = r.rx + mid * (r.h1 - 0.5f) * 6.5f
            n.rotY = r.ry + mid * (r.h2 - 0.5f) * 7.5f
            n.rotZ = r.rz + mid * 5f * (r.h1 - r.h2)
            val keep = 1f - ((lt - 0.84f) / 0.15f).coerceIn(0f, 1f)
            n.scale.set(r.scale).scl(max(keep, 0.001f))
            n.visible = keep > 0.002f && n.position.dst2(eye) > 36f
        }
    }

    private fun unfold() {
        for (r in foldRecs) {
            r.node.position.set(r.pos)
            r.node.rotX = r.rx
            r.node.rotY = r.ry
            r.node.rotZ = r.rz
            r.node.scale.set(r.scale)
            r.node.cullRadius = r.cull
            r.node.visible = true
        }
        foldRecs.clear()
        root.setCollidableSubtree(true)
    }

    /** Instantly folded away (debug jump straight to the fight). */
    fun foldAway() {
        onLayoutChanged?.invoke()
        beginFold()
        for (r in foldRecs) r.node.visible = false
    }

    private fun fract(v: Float) = v - kotlin.math.floor(v)

    var onLayoutChanged: (() -> Unit)? = null

    fun resetAll() {
        fx.hideLane(wardenLane)
        for (r in relays) { r.dir = r.startDir; snapRelay(r) }
        for (c in crates) { c.gx = c.startGx; c.gz = c.startGz; c.level = c.startLevel; c.fromGx = c.gx; c.fromGz = c.gz; c.t = 1f }
        for (g in gears) scramble(g.gp)
        unfold()
        swordPulled = false
        cradleCore?.visible = true
        swordNode.visible = true
        swordNode.position.y = SWORD_BASE_Y
        pullT = 1f
        held = null
        warden?.let { it.enemy.spawnAt(it.home, 2.5f); it.enemy.root.visible = true; it.enemy.root.setCollidableSubtree(false) }
        settle()
        onLayoutChanged?.invoke()
    }

    fun solveAll() {
        for (r in relays) { r.dir = r.solveDir; snapRelay(r) }
        for (c in crates) { c.gx = c.solveGx; c.gz = c.solveGz; c.level = height(c.gx, c.gz); c.fromGx = c.gx; c.fromGz = c.gz; c.t = 1f }
        for (g in gears) {
            for (i in 0 until 3) {
                g.gp.ringSteps[i] = 0
                g.gp.targetAngles[i] = 0f
                g.gp.curAngles[i] = 0f
            }
        }
        fx.hideLane(wardenLane)
        warden?.let { it.enemy.kill(); it.enemy.root.visible = false }
        settle()
        onLayoutChanged?.invoke()
    }

    /** Levers needed: A once, B twice, C never (each lever turns two rings one notch). */
    private fun scramble(gp: AnimatedGearPuzzle) {
        val steps = intArrayOf(7, 5, 6)
        for (i in 0 until 3) {
            gp.ringSteps[i] = steps[i]
            gp.targetAngles[i] = -steps[i] * (PI / 4.0).toFloat()
            gp.curAngles[i] = gp.targetAngles[i]
        }
    }

    private fun snapRelay(r: Relay) {
        val l = r.mech.lasers.first()
        l.stepIndex = stepIndex(r.dir)
        l.curAngle = l.stepIndex * (PI / 4.0).toFloat()
    }

    private fun stepIndex(d: Dir): Int = ((d.yaw / (PI / 4.0)).roundToInt() % 8 + 8) % 8

    private fun settle() {
        tmpP.set(0f, -500f, 0f)
        repeat(60) { step(0.1f, time, tmpP, null) }
        for (s in shutters) s.open = if (s.powered) 1f else 0f
        sync(10f, time)
        soundEdges(false)
    }

    // ------------------------------------------------------------------ interaction

    private sealed class Target {
        abstract val pos: Vector3
        class Turn(val relay: Relay, override val pos: Vector3) : Target()
        class Lever(val gears: Gears, val index: Int, override val pos: Vector3) : Target()
        class Pull(val crate: Crate, override val pos: Vector3) : Target()
        class Sword(override val pos: Vector3) : Target()
    }

    private val targets = ArrayList<Target>()
    private var nearest: Target? = null

    private fun locked(t: Target): Boolean = when (t) {
        is Target.Turn -> t.relay.locked
        is Target.Sword -> !altar.powered && !swordPulled
        else -> false
    }

    private fun collectTargets(p: Vector3) {
        targets.clear()
        for (r in relays) targets.add(Target.Turn(r, Vector3(wx(r.gx), baseY + r.level + 2.3f, wz(r.gz))))
        for (g in gears) for ((i, lv) in g.levers.withIndex()) targets.add(Target.Lever(g, i, Vector3(lv).add(0f, 1.9f, 0f)))
        for (c in crates) if (held == null && !c.moving && !riding(c) && sideOf(c, p) != null) targets.add(Target.Pull(c, Vector3(c.node.position).add(0f, 2.0f, 0f)))
        if (!swordPulled) targets.add(Target.Sword(Vector3(altarPos.x, baseY + 3.4f, altarPos.z)))
        nearest = null
        var best = Float.MAX_VALUE
        for (t in targets) {
            val d = hypot(t.pos.x - p.x, t.pos.z - p.z)
            val reach = when (t) {
                is Target.Turn -> 2.4f
                is Target.Lever -> 1.5f
                is Target.Pull -> 2.2f
                is Target.Sword -> 3.4f
            }
            if (d > reach || abs(p.y - (t.pos.y - 2.3f)) > 1.4f && t !is Target.Sword) continue
            if (d < best) { best = d; nearest = t }
        }
    }

    fun forEachPrompt(p: Vector3, visit: (pos: Vector3, active: Boolean, locked: Boolean) -> Unit) {
        for (t in targets) {
            if (hypot(p.x - t.pos.x, p.z - t.pos.z) > PROMPT_RANGE) continue
            if (t is Target.Pull && t !== nearest) continue
            visit(t.pos, t === nearest, locked(t))
        }
    }

    val solved: Boolean get() = altar.powered

    /** Returns true when the sword has just been taken. */
    fun interact(p: Vector3): Boolean {
        if (held != null) {
            held = null
            return false
        }
        val t = nearest ?: return false
        if (locked(t)) {
            Audio.play("crank_locked", 0.78f)
            return false
        }
        when (t) {
            is Target.Turn -> {
                t.relay.dir = t.relay.dir.cw
                Audio.play("pylon_turn", 0.78f, jitter = 0.07f)
            }
            is Target.Lever -> {
                structures.applyGearLever(t.gears.gp, t.index)
                Audio.play("gear_crank", 0.85f, jitter = 0.05f)
            }
            is Target.Pull -> grab(t.crate, p)
            is Target.Sword -> {
                if (swordPulled) return false
                swordPulled = true
                return true
            }
        }
        return false
    }

    // ------------------------------------------------------------------ crates

    private fun crateAt(gx: Int, gz: Int): Crate? = crates.firstOrNull { it.gx == gx && it.gz == gz }

    private fun walkable(gx: Int, gz: Int, level: Int): Boolean {
        if (areaOf(gx, gz) == null || crateAt(gx, gz) != null) return false
        return when (val p = pieces[key(gx, gz)]) {
            is Lift -> liftLevel(p) == level
            null, is Plate -> height(gx, gz) == level
            else -> false
        }
    }

    /** The floor a settled lift offers, or null while it travels. */
    private fun liftLevel(l: Lift): Int? {
        val lp = l.mech.platforms.first()
        val full = l.rise - LIFT_REST
        return when {
            lp.curLift < 0.02f -> l.level
            lp.curLift > full - 0.02f -> l.level + l.rise
            else -> null
        }
    }

    private fun liftAt(gx: Int, gz: Int): Lift? = pieces[key(gx, gz)] as? Lift

    /** A crate standing on a lift that is still travelling can't be moved. */
    private fun riding(c: Crate): Boolean = liftAt(c.gx, c.gz)?.let { liftLevel(it) == null } ?: false

    private fun surfaceY(gx: Int, gz: Int, level: Int): Float = baseY + (liftAt(gx, gz)?.top ?: level.toFloat())

    /** Direction from the crate towards the player when the player stands squarely next to it, else null. */
    private fun sideOf(c: Crate, p: Vector3): Dir? {
        val dx = p.x - wx(c.gx)
        val dz = p.z - wz(c.gz)
        if (abs(p.y - (baseY + c.level)) > 0.35f) return null
        return when {
            abs(dz) < 0.6f && abs(dx) in 0.9f..1.6f -> if (dx > 0) Dir.E else Dir.W
            abs(dx) < 0.6f && abs(dz) in 0.9f..1.6f -> if (dz > 0) Dir.S else Dir.N
            else -> null
        }
    }

    private var held: Crate? = null
    private var heldSide = Dir.N
    private var blockedDirection: Dir? = null

    /** True while the player holds a crate: movement input then drags it instead of walking. */
    val holding: Boolean get() = held != null

    private fun grab(c: Crate, p: Vector3) {
        val side = sideOf(c, p) ?: return
        held = c
        blockedDirection = null
        heldSide = side
        stepPlayer(p, c)
    }

    private fun stepPlayer(from: Vector3, c: Crate) {
        pullFrom.set(from)
        pullTo.set(wx(c.gx) + heldSide.dx * HOLD_GAP, baseY + c.level, wz(c.gz) + heldSide.dz * HOLD_GAP)
        pullYaw = atan2(-heldSide.dx.toFloat(), -heldSide.dz.toFloat())
        pullT = 0f
    }

    /** World-space movement input while holding a crate: pressing away from or towards it pushes or pulls it one cell,
     *  the player stepping along with it. Sideways input does nothing, so every move along the other axis costs a regrip. */
    fun dragInput(ix: Float, iz: Float, p: Vector3) {
        val c = held ?: return
        if (pullT < 1f || c.moving) return
        val along = ix * heldSide.dx + iz * heldSide.dz
        if (abs(along) < 0.5f) {
            blockedDirection = null
            return
        }
        val d = if (along > 0f) heldSide else Dir.entries[(heldSide.ordinal + 2) % 4]
        val px = c.gx + heldSide.dx + d.dx
        val pz = c.gz + heldSide.dz + d.dz
        val pushing = px == c.gx && pz == c.gz
        val crateFree = walkable(c.gx + d.dx, c.gz + d.dz, c.level)
        if (!crateFree || (!pushing && !walkable(px, pz, c.level)) || exposes(c, d)) {
            // Retry while held (a lift can arrive), but only sound once per blocked input.
            if (blockedDirection != d) {
                Audio.play("crank_locked", 0.35f, pitch = 0.8f)
                blockedDirection = d
            }
            return
        }
        blockedDirection = null
        moveCrate(c, d)
        stepPlayer(p, c)
    }

    /** True when moving [c] one cell along [d] would leave the player's cell crossed by a sunbeam (beams stay walls even mid-drag). */
    private fun exposes(c: Crate, d: Dir): Boolean {
        c.gx += d.dx
        c.gz += d.dz
        trace()
        val x = wx(c.gx + heldSide.dx)
        val y = baseY + c.level
        val z = wz(c.gz + heldSide.dz)
        var hit = false
        for (i in 0 until segCount) {
            val s = segs[i]
            if (y > max(s.start.y, s.end.y) + 0.3f || y + 1.8f < min(s.start.y, s.end.y) - 0.3f) continue
            val dx = s.end.x - s.start.x
            val dz = s.end.z - s.start.z
            val len2 = dx * dx + dz * dz
            val u = if (len2 < 1e-6f) 0f else (((x - s.start.x) * dx + (z - s.start.z) * dz) / len2).coerceIn(0f, 1f)
            if (hypot(x - (s.start.x + dx * u), z - (s.start.z + dz * u)) < CELL * 0.5f) { hit = true; break }
        }
        c.gx -= d.dx
        c.gz -= d.dz
        trace()
        return hit
    }

    private fun moveCrate(c: Crate, d: Dir) {
        c.fromGx = c.gx
        c.fromGz = c.gz
        c.gx += d.dx
        c.gz += d.dz
        c.t = 0f
        Audio.play("block_drag", 0.6f, jitter = 0.09f)
    }

    private fun updateCrates(dt: Float, ctrl: PlayerController?) {
        for (c in crates) {
            if (c.moving) {
                c.t = min(1f, c.t + dt / CRATE_MOVE)
                if (!c.moving) Audio.play("block_drop", 0.7f, pitch = 1.1f)
                continue
            }
            liftAt(c.gx, c.gz)?.let { l -> liftLevel(l)?.let { c.level = it } }
        }
        held?.let { c ->
            val p = ctrl?.body?.pos
            if (riding(c) || p == null || (pullT >= 1f && sideOf(c, p) != heldSide)) held = null
        }
        if (pullT < 1f && ctrl != null) {
            pullT = min(1f, pullT + dt / CRATE_MOVE)
            tmpA.set(pullFrom).lerp(pullTo, smooth(pullT))
            ctrl.place(tmpA.x, tmpA.y, tmpA.z, pullYaw, settle = false)
        }
        for (c in crates) {
            val e = smooth(c.t)
            c.node.position.set(
                MathUtils.lerp(wx(c.fromGx), wx(c.gx), e),
                MathUtils.lerp(surfaceY(c.fromGx, c.fromGz, c.level), surfaceY(c.gx, c.gz, c.level), e),
                MathUtils.lerp(wz(c.fromGz), wz(c.gz), e),
            )
        }
    }

    private fun smooth(t: Float) = t * t * (3f - 2f * t)

    // ------------------------------------------------------------------ simulation

    fun update(dt: Float, t: Float, ctrl: PlayerController, world: CollisionWorld) {
        time = t
        collectTargets(ctrl.body.pos)
        step(dt, t, ctrl.body.pos, ctrl)
        repelFromBeams(ctrl)
        if (foldRecs.isEmpty()) updateWarden(dt, t, ctrl, world)
        sync(dt, t)
        soundEdges(true)
    }

    /** Plays a cue whenever a plate, gate, lift, obelisk, gear set, cradle or the altar switches; [audible] false only records. */
    private fun soundEdges(audible: Boolean) {
        fun edge(key: Any, on: Boolean, cue: (Boolean) -> Unit) {
            val was = lastOn.put(key, on)
            if (audible && was != null && was != on) cue(on)
        }
        for (pl in plates) edge(pl, pl.pressed) { Audio.play("plate_click", if (it) 0.82f else 0.5f, pitch = if (it) 1f else 0.78f, jitter = 0.04f) }
        for (sh in shutters) edge(sh, sh.powered) { Audio.play("slab_rise", 0.72f, pitch = if (it) 1f else 0.85f, jitter = 0.05f) }
        for (l in lifts) edge(l, l.mech.powered) { if (it) Audio.play("slab_rise", 0.55f, pitch = 1.15f, jitter = 0.05f) }
        for (o in obelisks) edge(o, o.lit) { if (it) Audio.play("gear_aligned", 0.8f, pitch = 1.2f, jitter = 0.02f) }
        for (d in Dir.entries) edge(d, d in cradle.inputs) { if (it) Audio.play("puzzle_solved", 0.9f, jitter = 0f) }
        for (g in gears) edge(g, g.powerOut) { if (it) Audio.play("gear_aligned", 0.9f, jitter = 0.02f) }
        edge(cradle, cradle.full) { if (it) Audio.play("puzzle_solved", 0.9f, pitch = 0.75f, jitter = 0f) }
        edge(altar, altar.powered) { if (it) Audio.play("altar_unseal", 0.92f, jitter = 0.02f) }
    }

    /** Debug console: shatters the warden if it is alive. */
    fun debugKillWarden(): Boolean {
        fx.hideLane(wardenLane)
        val e = warden?.enemy ?: return false
        if (!e.alive) return false
        e.kill()
        e.root.visible = false
        onShatter(tmpA.set(e.body.pos).add(0f, 1.1f, 0f))
        Audio.play("sentinel_shatter", 0.9f, jitter = 0.08f)
        return true
    }

    /** Chases and lunges at the player inside its court; a beam shoves it while it drifts and shatters it mid-lunge. */
    private fun updateWarden(dt: Float, t: Float, ctrl: PlayerController, world: CollisionWorld) {
        val w = warden ?: return
        val e = w.enemy
        if (!e.alive) return
        val p = ctrl.body.pos
        val inside = p.x in w.minX..w.maxX && p.z in w.minZ..w.maxZ && abs(p.y - baseY) < 1f
        e.mayAttack = inside
        if (inside && beamBetween(e.body.pos, p)) e.provoke()
        if (e.update(dt, t, world, if (inside) p else w.home, Units.PLAYER_RADIUS, true, hitDir) && inside) {
            if (ctrl.receiveHit(hitDir, 9f, 4f)) Audio.play("player_hurt", 0.75f)
        }
        val m = PracticeEnemy.RADIUS
        e.body.pos.x = e.body.pos.x.coerceIn(w.minX + m, w.maxX - m)
        e.body.pos.z = e.body.pos.z.coerceIn(w.minZ + m, w.maxZ - m)
        val ep = e.body.pos
        for (i in 0 until segCount) {
            val s = segs[i]
            if (abs(s.start.y - (baseY + BEAM_H)) > 0.5f) continue
            val dx = s.end.x - s.start.x
            val dz = s.end.z - s.start.z
            val len2 = dx * dx + dz * dz
            val u = if (len2 < 1e-6f) 0f else (((ep.x - s.start.x) * dx + (ep.z - s.start.z) * dz) / len2).coerceIn(0f, 1f)
            tmpB.set(ep.x - (s.start.x + dx * u), 0f, ep.z - (s.start.z + dz * u))
            val d = tmpB.len()
            if (e.state == PracticeEnemy.State.LUNGE && d < WARDEN_BURN) {
                fx.hideLane(wardenLane)
                e.kill()
                e.root.visible = false
                tmpA.set(ep).add(0f, 1.1f, 0f)
                onShatter(tmpA)
                Audio.play("sentinel_shatter", 0.9f, jitter = 0.08f)
                return
            }
            if (d < WARDEN_SHOVE && e.state != PracticeEnemy.State.LUNGE) {
                if (d < 1e-3f) tmpB.set(-dz, 0f, dx)
                tmpB.nor().scl(WARDEN_SHOVE - d)
                ep.add(tmpB)
            }
        }
        e.root.position.set(ep)
        var reach = e.lungeReach
        if (e.state == PracticeEnemy.State.TELEGRAPH) {
            val d = e.lungeDir
            if (d.x > 0f) reach = min(reach, (w.maxX - m - ep.x) / d.x)
            if (d.x < 0f) reach = min(reach, (w.minX + m - ep.x) / d.x)
            if (d.z > 0f) reach = min(reach, (w.maxZ - m - ep.z) / d.z)
            if (d.z < 0f) reach = min(reach, (w.minZ + m - ep.z) / d.z)
        }
        fx.updateLane(wardenLane, e, reach)
    }

    /** True when a ground-level beam crosses the straight line from [a] to [b]. */
    private fun beamBetween(a: Vector3, b: Vector3): Boolean {
        for (i in 0 until segCount) {
            val s = segs[i]
            if (abs(s.start.y - (baseY + BEAM_H)) > 0.5f) continue
            val sx = s.end.x - s.start.x
            val sz = s.end.z - s.start.z
            val ca = sx * (a.z - s.start.z) - sz * (a.x - s.start.x)
            val cb = sx * (b.z - s.start.z) - sz * (b.x - s.start.x)
            val c0 = (b.x - a.x) * (s.start.z - a.z) - (b.z - a.z) * (s.start.x - a.x)
            val c1 = (b.x - a.x) * (s.end.z - a.z) - (b.z - a.z) * (s.end.x - a.x)
            if (ca * cb < 0f && c0 * c1 < 0f) return true
        }
        return false
    }

    fun release() {
        held = null
    }

    private fun repelFromBeams(ctrl: PlayerController) {
        if (held != null || pullT < 1f) return
        val p = ctrl.body.pos
        for (i in 0 until segCount) {
            val s = segs[i]
            if (p.y > max(s.start.y, s.end.y) + 0.3f || p.y + 1.8f < min(s.start.y, s.end.y) - 0.3f) continue
            val dx = s.end.x - s.start.x
            val dz = s.end.z - s.start.z
            val len2 = dx * dx + dz * dz
            val u = if (len2 < 1e-6f) 0f else (((p.x - s.start.x) * dx + (p.z - s.start.z) * dz) / len2).coerceIn(0f, 1f)
            tmpB.set(p.x - (s.start.x + dx * u), 0f, p.z - (s.start.z + dz * u))
            if (tmpB.len2() > BEAM_REPEL * BEAM_REPEL) continue
            if (s.grand && areaOf(gridX(p.x), gridZ(p.z)).let { it == null || it === areas[0] }) continue
            if (tmpB.len2() < 1e-4f) tmpB.set(-ctrl.motion.moveVel.x, 0f, -ctrl.motion.moveVel.z)
            if (tmpB.len2() < 1e-4f) tmpB.set(-dz, 0f, dx)
            if (ctrl.repel(tmpB, 8f, 4f)) Audio.play("beam_spark", 0.8f, jitter = 0.08f)
            return
        }
    }

    /** 1 right beside a sunbeam, fading to 0 eight metres away. */
    fun beamProximity(p: Vector3): Float {
        var best = Float.MAX_VALUE
        for (i in 0 until segCount) {
            val s = segs[i]
            val dx = s.end.x - s.start.x
            val dy = s.end.y - s.start.y
            val dz = s.end.z - s.start.z
            val len2 = dx * dx + dy * dy + dz * dz
            val u = if (len2 < 1e-6f) 0f else (((p.x - s.start.x) * dx + (p.y - s.start.y) * dy + (p.z - s.start.z) * dz) / len2).coerceIn(0f, 1f)
            best = min(best, tmpA.set(s.start).mulAdd(tmpB.set(dx, dy, dz), u).dst2(p))
        }
        return (1f - sqrt(best) / 8f).coerceIn(0f, 1f)
    }

    private fun step(dt: Float, t: Float, p: Vector3, ctrl: PlayerController?) {
        updateCrates(dt, ctrl)
        for (pl in plates) {
            val onIt = abs(p.x - wx(pl.gx)) < 0.95f && abs(p.z - wz(pl.gz)) < 0.95f && abs(p.y - (baseY + pl.level)) < 0.4f
            val crate = crates.any { it.gx == pl.gx && it.gz == pl.gz && it.t > 0.6f }
            pl.pressed = onIt || crate
        }
        val k = 1f - exp(-4.5f * dt)
        for (s in shutters) s.open = MathUtils.lerp(s.open, if (s.powered) 1f else 0f, k)
        for (l in lifts) {
            val onIt = abs(p.x - wx(l.gx)) < 1.0f && abs(p.z - wz(l.gz)) < 1.0f && abs(p.y - (baseY + l.top)) < 0.5f
            val loaded = crates.any { c ->
                (c.gx == l.gx && c.gz == l.gz && c.t > 0.9f) || (c.moving && c.fromGx == l.gx && c.fromGz == l.gz)
            }
            l.mech.powered = l.powered && (onIt || loaded)
        }
        trace()
        cradle.full = cradle.inputs.size == 3
    }

    private fun trace() {
        segCount = 0
        visited.clear()
        for (r in relays) r.lit = false
        for (o in obelisks) o.lit = false
        cradle.inputs.clear()
        for (s in suns) emit(s, s.level, s.dir, SUN_NOZZLE)
    }

    private fun seg(): BeamSeg {
        while (segs.size <= segCount) segs.add(BeamSeg())
        return segs[segCount++].also { it.open = false; it.grand = false }
    }

    private fun emit(from: Piece, level: Int, dir: Dir, offset: Float) {
        if (!visited.add(key(from.gx, from.gz) xor (dir.ordinal.toLong() shl 60))) return
        if (segCount >= MAX_SEGS) return
        val y = baseY + level + BEAM_H
        val s = seg()
        s.start.set(wx(from.gx) + dir.dx * offset, y, wz(from.gz) + dir.dz * offset)
        var gx = from.gx
        var gz = from.gz
        var outside = 0
        var leftArea = false
        for (n in 0 until MAX_STEPS) {
            val a0 = areaOf(gx, gz)
            gx += dir.dx
            gz += dir.dz
            val a1 = areaOf(gx, gz)
            if (a0 != null && a1 == null) {
                val ex = a0.exit
                if (ex == null || ex.first != gx - dir.dx || ex.second != gz - dir.dz || ex.third != dir) {
                    s.end.set(wx(gx) - dir.dx * CELL * 0.5f + dir.dx * OPEN_FADE, y, wz(gz) - dir.dz * CELL * 0.5f + dir.dz * OPEN_FADE)
                    s.open = true
                    return
                }
                leftArea = true
            }
            if (a1 == null) {
                if (++outside > MAX_OUTSIDE) break
                continue
            }
            outside = 0
            s.grand = leftArea
            val cx = wx(gx)
            val cz = wz(gz)
            fun stop(at: Float) { s.end.set(cx - dir.dx * at, y, cz - dir.dz * at) }
            if (a1.height(gx, gz) >= level + 2) { stop(CELL * 0.5f); return }
            val c = crateAt(gx, gz)
            if (c != null && c.level in level..level + 1) { stop(CRATE_SCALE * 0.56f); return }
            val p = pieces[key(gx, gz)] ?: continue
            if (p.level == level + 1 && p !is Plate) { stop(0.7f); return }
            if (p.level != level) continue
            when (p) {
                is Relay -> {
                    stop(0f)
                    p.lit = true
                    for (o in p.outputs()) emit(p, level, o, RELAY_NOZZLE)
                    return
                }
                is Obelisk -> { stop(0.42f); p.lit = true; return }
                is Cradle -> { stop(0.95f); p.inputs.add(Dir.entries.first { it.dx == -dir.dx && it.dz == -dir.dz }); return }
                is Shutter -> if (p.open < 0.9f) { stop(0.2f); return }
                is Lift -> if (p.top > level + 1.2f) { stop(0.98f); return }
                is Block -> if (p.top > level + BEAM_H) { stop(p.radius); return }
                is Plate -> Unit
                else -> { stop(0.7f); return }
            }
        }
        s.end.set(wx(gx), y, wz(gz))
        s.open = true
    }

    // ------------------------------------------------------------------ visuals

    private fun sync(dt: Float, t: Float) {
        for (s in suns) structures.updateMechanism(s.mech, dt, t)
        for (r in relays) {
            val l = r.mech.lasers.first()
            l.stepIndex = stepIndex(r.dir)
            r.mech.powered = r.lit
            structures.updateMechanism(r.mech, dt, t)
            l.runeMat?.let { m ->
                m.colorLinear.set(if (r.locked) runeOff else runeOn)
                m.emissiveIntensity = if (r.locked) 0f else 1.45f
            }
        }
        for (o in obelisks) { o.mech.powered = o.lit; structures.updateMechanism(o.mech, dt, t) }
        for (pl in plates) { pl.mech.powered = pl.pressed; structures.updateMechanism(pl.mech, dt, t) }
        for (s in shutters) { s.mech.powered = s.powered; structures.updateMechanism(s.mech, dt, t) }
        for (l in lifts) {
            structures.updateMechanism(l.mech, dt, t)
            val lp = l.mech.platforms.first()
            val glow = if (l.powered) 1f else 0f
            lp.slabGlowMat.emissiveIntensity = 0.25f + 1.55f * glow
            lp.socketGlowMat.emissiveIntensity = 0.2f + 1.3f * glow
            lp.liftLight.intensity = 0.15f + 1.95f * glow
        }
        cradle.mech.powered = cradle.full
        structures.updateMechanism(cradle.mech, dt, t)
        altar.mech.powered = altar.powered || swordPulled
        structures.updateMechanism(altar.mech, dt, t)
        val pulse = 0.85f + 0.15f * sin(t * 3.2f)
        for (l in links) {
            l.run.glowMat.colorLinear.set(if (l.on) runeOn else runeOff)
            l.run.glowMat.emissiveIntensity = if (l.on) 1.8f * pulse else 0f
            val n = l.beads.size
            for (i in 0 until n) {
                val b = l.beads[i]
                b.visible = l.on
                if (!l.on) continue
                val d = ((t * BEAD_SPEED + i * l.length / n) % l.length)
                pointAlong(l.path, d, b.position)
                b.position.y += 0.12f
            }
        }
        renderBeams(t)
    }

    private fun pointAlong(path: List<Vector3>, dist: Float, out: Vector3) {
        var left = dist
        for (i in 0 until path.size - 1) {
            val d = path[i].dst(path[i + 1])
            if (left <= d) {
                out.set(path[i]).lerp(path[i + 1], if (d > 0f) left / d else 0f)
                return
            }
            left -= d
        }
        out.set(path.last())
    }

    // Beam transforms animate independently, but all segments use the same immutable parts.
    private fun beamLayers(tapered: Boolean): List<BasicNode> {
        fun layer(r: Float, hex: Int, scale: Float, opacity: Float): BasicNode {
            val m = structures.track(PolyhedronBuilder.createCylinderMesh(if (tapered) r * 0.04f else r, r, 1f, 8))
            return BasicNode(m, BasicMaterial(Colors.hexToLinear(hex).scl(scale), opacity))
        }
        return listOf(
            layer(0.30f, 0xff5a14, 0.9f, 0.14f),
            layer(0.12f, 0xff8a2a, 1f, 0.5f),
            layer(0.05f, 0xfff4d8, 1f, 1f),
        )
    }

    private fun beamVis(): BeamVis {
        fun segment(layers: List<BasicNode>) = SceneNode().apply {
            for (layer in layers) add(BasicNode(layer.mesh, layer.mat).apply {
                rotX = (PI / 2.0).toFloat()
                position.set(0f, 0f, 0.5f)
            })
        }
        val n = SceneNode()
        n.cullRadius = 70f
        val body = segment(bodyLayers)
        val tail = segment(tailLayers)
        val halo = SceneNode()
        for (layer in haloLayers) halo.add(BasicNode(layer.mesh, layer.mat))
        n.add(body)
        n.add(tail)
        root.add(n)
        halo.cullRadius = 30f
        root.add(halo)
        return BeamVis(n, body, tail, halo)
    }

    private fun beamBead(): SceneNode {
        val n = BasicNode(beamBeadMesh, beamBeadMat)
        n.cullRadius = 6f
        root.add(n)
        return n
    }

    /** Beams run from emitter to hit point; bright pulses travel along them so the direction always reads. */
    private fun renderBeams(t: Float) {
        while (beamPool.size < segCount) beamPool.add(beamVis())
        var beads = 0
        for (i in beamPool.indices) {
            val v = beamPool[i]
            if (i >= segCount) { v.root.visible = false; v.halo.visible = false; continue }
            val seg = segs[i]
            tmpA.set(seg.start)
            tmpB.set(seg.end).sub(tmpA)
            val len = tmpB.len()
            if (len < 0.05f) { v.root.visible = false; v.halo.visible = false; continue }
            tmpB.scl(1f / len)
            val w = (if (seg.grand) 1.6f else 1f) * (1f + 0.1f * sin(t * 24f + i * 1.7f))
            val tailLen = if (seg.open) len else 0f
            val bodyLen = len - tailLen
            v.root.visible = true
            v.root.rotY = atan2(tmpB.x, tmpB.z)
            v.root.position.set(tmpA)
            v.root.scale.set(w, w, 1f)
            v.body.visible = bodyLen > 0.01f
            v.body.scale.set(1f, 1f, max(bodyLen, 0.001f))
            v.tail.visible = tailLen > 0.01f
            v.tail.position.set(0f, 0f, bodyLen)
            v.tail.scale.set(1f, 1f, max(tailLen, 0.001f))
            v.halo.visible = !seg.open
            v.halo.position.set(seg.end)
            val hs = 1f + 0.15f * sin(t * 9f + i)
            v.halo.scale.set(hs, hs, hs)
            val spacing = if (seg.grand) 6f else 2.5f
            val count = (len / spacing).toInt().coerceAtLeast(1)
            for (k in 0 until count) {
                if (beads >= beadPool.size) beadPool.add(beamBead())
                val b = beadPool[beads++]
                val d = (t * BEAM_PULSE_SPEED + k * spacing) % (count * spacing)
                if (d > len) { b.visible = false; continue }
                b.visible = true
                b.position.set(tmpA).mulAdd(tmpB, d)
                val s = if (seg.open) 1f - d / len else 1f
                b.scale.set(s, s, s)
            }
        }
        for (k in beads until beadPool.size) beadPool[k].visible = false
    }

    companion object {
        const val BEAM_REPEL = 0.55f
        const val WARDEN_BURN = 0.8f
        const val WARDEN_SHOVE = 1.4f
        const val HOLD_GAP = 1.3f
        const val CELL = 2f
        const val BEAM_H = 1.5f
        const val PLINTH = 0.55f
        const val SUN_NOZZLE = 0.9f
        const val RELAY_NOZZLE = 0.7f
        const val SINK = 0.2f
        const val LIFT_SCALE = 0.61f
        const val LIFT_TOP = 0.54f
        const val LIFT_REST = 0.3f
        const val CRATE_SCALE = 1.4f
        const val CRATE_MOVE = 0.35f
        const val OPEN_FADE = 6f
        const val MAX_STEPS = 48
        const val MAX_OUTSIDE = 20
        const val MAX_SEGS = 48
        const val BEAD_SPEED = 2.2f
        const val BEAM_PULSE_SPEED = 7f
        const val PROMPT_RANGE = 9f
        const val SWORD_BASE_Y = 1.06f
        const val CRADLE_CORE_Y = 2.32f
        const val ALTAR_DAIS_Y = 1.10f
        const val SANCT_Z = 92f
        const val SPAWN_BACK = 38f
        val HUB_X: Float = Terrain.valleyCenterX(SANCT_Z) + 6f
        const val SIDE_OFFSET = 30
        const val NORTH_OFFSET = 29
        val EAST_X: Float = HUB_X + SIDE_OFFSET * CELL
        val WEST_X: Float = HUB_X - SIDE_OFFSET * CELL
        const val NORTH_Z = SANCT_Z - NORTH_OFFSET * CELL
        val NORTH_X: Float = HUB_X

        private fun distToSegment(px: Float, pz: Float, x0: Float, z0: Float, x1: Float, z1: Float): Float {
            val dx = x1 - x0
            val dz = z1 - z0
            val t = (((px - x0) * dx + (pz - z0) * dz) / (dx * dx + dz * dz)).coerceIn(0f, 1f)
            return hypot(px - (x0 + dx * t), pz - (z0 + dz * t))
        }

        /** True where scatter props must stay out: the four precincts, the causeways between them, and the arena. */
        fun isReserved(x: Float, z: Float): Boolean {
            if (hypot(x - HUB_X, z - (SANCT_Z + 23f)) < 16f) return true
            if (hypot(x - HUB_X, z - SANCT_Z) < 42f) return true
            if (hypot(x - EAST_X, z - SANCT_Z) < 42f) return true
            if (hypot(x - WEST_X, z - SANCT_Z) < 42f) return true
            if (hypot(x - NORTH_X, z - NORTH_Z) < 42f) return true
            if (distToSegment(x, z, WEST_X, SANCT_Z, EAST_X, SANCT_Z) < 9f) return true
            if (distToSegment(x, z, HUB_X, NORTH_Z, HUB_X, SANCT_Z + 62f) < 9f) return true
            if (hypot(x - HUB_X, z) < 70f) return true
            return hypot(x - Terrain.ARENA_X, z - Terrain.ARENA_Z) < 160f
        }
    }
}
