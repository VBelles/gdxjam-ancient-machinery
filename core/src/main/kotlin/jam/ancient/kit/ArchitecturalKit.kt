package jam.ancient.kit

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.math.Intersector
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.math.collision.BoundingBox
import com.badlogic.gdx.math.collision.Ray
import com.badlogic.gdx.utils.Disposable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Material descriptor for non-carved Standard/Glow PBR meshes. */
class KitStandardMat(
    val colorLinear: Vector3,
    val emissiveLinear: Vector3 = Vector3(0f, 0f, 0f),
    var emissiveIntensity: Float = 0f,
    var roughness: Float = 0.25f,
    var metalness: Float = 0.1f,
    var opacity: Float = 1.0f,
    var doubleSided: Boolean = false,
)

/** Material descriptor for unlit Basic meshes (laser core + halo + trail). */
class KitBasicMat(
    val colorLinear: Vector3,
    var opacity: Float = 1.0f,
    var doubleSided: Boolean = false,
    var texture: Texture? = null,
)

/** Lightweight hierarchical transform node matching Three.js Group/Object3D. */
open class KitNode {
    val position = Vector3()
    var rotX = 0f
    var rotY = 0f
    var rotZ = 0f
    val quaternion = Quaternion()
    var useQuaternion = false
    val scale = Vector3(1f, 1f, 1f)
    var visible = true

    var basePos: Vector3? = null
    var explodeVec: Vector3? = null

    var leverIndex: Int? = null
    var isLaserTurret: Boolean = false

    /** When > 0 the subtree is skipped once its origin is farther than the context cull distance + this radius. */
    var cullRadius = 0f

    /** Stone pieces of this node take part in [KitCollisionWorld] while true. */
    var collidable = true

    fun setCollidableSubtree(value: Boolean) {
        collidable = value
        for (i in 0 until children.size) children[i].setCollidableSubtree(value)
    }

    val children = ArrayList<KitNode>()
    val localMatrix = Matrix4()
    val worldMatrix = Matrix4()

    fun add(child: KitNode): KitNode {
        children.add(child)
        return child
    }

    fun setFromUnitVectors(from: Vector3, to: Vector3) {
        quaternion.setFromCross(from, to)
        useQuaternion = true
    }

    fun lookAtZ(tx: Float, ty: Float, tz: Float) {
        val dir = Vector3(tx - position.x, ty - position.y, tz - position.z).nor()
        if (dir.len2() > 1e-8f) {
            quaternion.setFromCross(Vector3.Z, dir)
            useQuaternion = true
        }
    }

    fun getWorldPosition(out: Vector3): Vector3 = worldMatrix.getTranslation(out)

    fun getWorldQuaternion(out: Quaternion): Quaternion = worldMatrix.getRotation(out, true)

    fun worldToLocal(v: Vector3): Vector3 {
        val inv = Matrix4(worldMatrix).inv()
        return v.mul(inv)
    }

    fun updateWorldMatrices(parentWorld: Matrix4?) {
        localMatrix.idt().translate(position)
        if (useQuaternion) {
            localMatrix.rotate(quaternion)
        } else {
            localMatrix
                .rotateRad(Vector3.X, rotX)
                .rotateRad(Vector3.Y, rotY)
                .rotateRad(Vector3.Z, rotZ)
        }
        localMatrix.scale(scale.x, scale.y, scale.z)

        if (parentWorld != null) {
            worldMatrix.set(parentWorld).mul(localMatrix)
        } else {
            worldMatrix.set(localMatrix)
        }
        for (i in 0 until children.size) {
            children[i].updateWorldMatrices(worldMatrix)
        }
    }

    fun applyExplode(amount: Float) {
        val bp = basePos
        val ev = explodeVec
        if (bp != null && ev != null) {
            position.set(bp).mulAdd(ev, amount)
        }
        for (i in 0 until children.size) {
            children[i].applyExplode(amount)
        }
    }

    fun markSubtree(leverIdx: Int? = null, laserTurret: Boolean? = null) {
        if (leverIdx != null) this.leverIndex = leverIdx
        if (laserTurret != null) this.isLaserTurret = laserTurret
        for (i in 0 until children.size) {
            children[i].markSubtree(leverIdx, laserTurret)
        }
    }
}

/** Carved stone mesh node rendered with the procedural SDF stone shader. */
class KitStoneNode(
    val geo: CarvedGeometry,
    val baseColorLinear: Vector3,
    val roughness: Float = 0.87f,
    val metalness: Float = 0.02f,
    val castShadow: Boolean = true,
) : KitNode() {
    val planeData: FloatArray = FloatArray(PolyhedronBuilder.MAX_SHADER_PLANES * 4).apply {
        val count = min(geo.planes.size, PolyhedronBuilder.MAX_SHADER_PLANES)
        for (i in 0 until PolyhedronBuilder.MAX_SHADER_PLANES) {
            if (i < count) {
                val pl = geo.planes[i]
                this[i * 4] = pl.n.x
                this[i * 4 + 1] = pl.n.y
                this[i * 4 + 2] = pl.n.z
                this[i * 4 + 3] = pl.d
            } else {
                this[i * 4] = 0f
                this[i * 4 + 1] = 1f
                this[i * 4 + 2] = 0f
                this[i * 4 + 3] = 999f
            }
        }
    }
    val planeCount: Int = min(geo.planes.size, PolyhedronBuilder.MAX_SHADER_PLANES)
}

/** Standard / emissive PBR mesh node (runes, crystals, ticks, glowing keystones). */
class KitStandardNode(
    val mesh: Mesh,
    val mat: KitStandardMat,
    val castShadow: Boolean = false,
    val localBounds: BoundingBox = BoundingBox(Vector3(-0.3f, -0.3f, -0.3f), Vector3(0.3f, 0.3f, 0.3f)),
) : KitNode()

/** Unlit basic mesh node (laser core, halo cylinders, and sword trail). */
class KitBasicNode(
    val mesh: Mesh,
    val mat: KitBasicMat,
    var drawIndexCount: Int = -1,
) : KitNode()

/** Point light attached to a KitNode transform. */
class KitLightNode(
    val colorLinear: Vector3,
    var intensity: Float,
    val distance: Float,
) : KitNode()

// -----------------------------------------------------------------------------
// Animation state containers
// -----------------------------------------------------------------------------

class AnimatedPlatform(
    val movingGrp: KitNode,
    val baseY: Float,
    var liftHeight: Float,
    var curLift: Float = 0f,
    val slabGlowMat: KitStandardMat,
    val socketGlowMat: KitStandardMat,
    val liftLight: KitLightNode,
)

class AnimatedCrate(
    val runeMat: KitStandardMat,
    val glowLight: KitLightNode,
)

class AnimatedPlate(
    val slabGrp: KitNode,
    val demoCrate: KitNode,
    val demoCrateRuneMat: KitStandardMat,
    var curProgress: Float = 0f,
    val plateGlowMat: KitStandardMat,
    val plateLight: KitLightNode,
)

class AnimatedLaser(
    val turretGrp: KitNode,
    val crystal: KitNode?,
    val outBeams: List<KitNode>,
    val inBeam: KitNode?,
    val laserGlowMat: KitStandardMat,
    val laserLight: KitLightNode,
    val runeMat: KitStandardMat? = null,
    val rotSpeed: Float = 9.0f,
    val crystalSpeed: Float = 1.4f,
    var stepIndex: Int = 0,
    var curAngle: Float = 0f,
)

class LeverHandleAnim(
    val handleGrp: KitNode,
    var curRotY: Float = 0f,
    var targetRotY: Float = 0f,
)

class AnimatedGearPuzzle(
    val ringGroups: List<KitNode>,
    val ringSteps: IntArray = intArrayOf(0, 0, 0),
    val curAngles: FloatArray = floatArrayOf(0f, 0f, 0f),
    val targetAngles: FloatArray = floatArrayOf(0f, 0f, 0f),
    val indicatorMats: List<KitStandardMat>,
    val indicatorNodes: List<KitNode>,
    val leverHandles: List<LeverHandleAnim>,
    val solvedLight: KitLightNode,
)

/**
 * Complete 1:1 port of the 10 architectural & mechanism structures from the Three.js HTML kit,
 * with animation updates, shadow/opaque/transparent/wireframe rendering, and 3D raycast picking.
 */
class ArchitecturalKit : Disposable {
    private val ownedCarvedGeos = ArrayList<CarvedGeometry>()
    private val ownedMeshes = ArrayList<Mesh>()

    val animatedPlatforms = ArrayList<AnimatedPlatform>()
    val animatedCrates = ArrayList<AnimatedCrate>()
    val animatedPlates = ArrayList<AnimatedPlate>()
    val animatedLasers = ArrayList<AnimatedLaser>()
    internal var lastObeliskBeam: KitNode? = null
    internal var lastSunBeams: List<KitNode> = emptyList()
    internal var lastCradleBeams: List<KitNode> = emptyList()
    internal var lastCradleCore: KitNode? = null
    val animatedGearPuzzles = ArrayList<AnimatedGearPuzzle>()
    private val animUpdaters = ArrayList<(dt: Float, t: Float, pulse: Float, mechActive: Boolean) -> Unit>()

    val structures: LinkedHashMap<String, KitNode> = LinkedHashMap()

    /** Sword node of the most recently built sword altar. */
    var altarSword: KitNode? = null
        private set

    /** Stone pieces gathered by the last [prepareDrawLists] (used to build collision boxes). */
    val stoneNodes: List<KitStoneNode> get() = stoneDrawList

    // Reusable scratch collections for rendering & picking
    private val stoneDrawList = ArrayList<KitStoneNode>(64)
    private val opaqueStdList = ArrayList<KitStandardNode>(64)
    private val transStdList = ArrayList<KitStandardNode>(16)
    private val opaqueBasicList = ArrayList<KitBasicNode>(8)
    private val transBasicList = ArrayList<KitBasicNode>(8)
    private val tmpVec = Vector3()
    private val tmpBox = BoundingBox()
    private val tmpHit = Vector3()

    init {
        for (key in STRUCTURE_KEYS) {
            structures[key] = buildStructure(key)!!
        }
    }

    fun buildStructure(key: String): KitNode? = when (key) {
        "conduit" -> buildConduitKit()
        "sun_magnifier" -> buildSunMagnifier()
        "splitter" -> buildLaserSplitter()
        "seal_obelisk" -> buildSealObelisk()
        "shutter_gate" -> buildShutterGate()
        "launch_pad" -> buildLaunchPad()
        "sword_altar" -> buildSwordAltar()
        "core_cradle" -> buildCoreCradle()
        "solar_harpoon" -> buildSolarHarpoon()
        "floor_stairs" -> buildFloorAndStairs()
        "wall_corner" -> buildWallCornerRuin()
        "desert_props" -> buildDesertProps()
        "gears" -> buildGearPuzzle()
        "laser" -> buildLaserRelay()
        "plate" -> buildPressurePlate()
        "platform" -> buildLiftPlatform()
        "crate" -> buildRunicCrate(registerAnim = true).first
        "wall" -> buildModularWall()
        "arch" -> buildStoneArch()
        "capital" -> buildCapitalPillar()
        "small" -> buildSmallPillar()
        "ruin" -> buildRuinSet()
        "rocks" -> buildRockCluster()
        "cactus" -> buildCactusSet()
        else -> null
    }

    private fun track(geo: CarvedGeometry): CarvedGeometry {
        ownedCarvedGeos.add(geo)
        return geo
    }

    internal fun track(mesh: Mesh): Mesh {
        ownedMeshes.add(mesh)
        return mesh
    }

    private fun addStonePiece(
        parent: KitNode,
        geo: CarvedGeometry,
        pos: Vector3 = Vector3(),
        rotX: Float = 0f,
        rotY: Float = 0f,
        rotZ: Float = 0f,
        tintHex: Int = KitColors.BASE_STONE_HEX,
        toneShift: Float = 0f,
        roughness: Float = 0.87f,
        explode: Vector3 = Vector3(),
    ): KitStoneNode {
        val node = KitStoneNode(
            geo = geo,
            baseColorLinear = KitColors.hexToLinear(tintHex, toneShift),
            roughness = roughness,
            metalness = 0.02f,
            castShadow = true,
        )
        node.position.set(pos)
        node.rotX = rotX
        node.rotY = rotY
        node.rotZ = rotZ
        node.basePos = Vector3(pos)
        node.explodeVec = Vector3(explode)
        parent.add(node)
        return node
    }

    private fun createGlowMat(hexColor: Int, intensity: Float = 1.6f, opacity: Float = 1.0f): KitStandardMat {
        val c = KitColors.hexToLinear(hexColor)
        return KitStandardMat(
            colorLinear = Vector3(c),
            emissiveLinear = Vector3(c),
            emissiveIntensity = intensity,
            roughness = 0.25f,
            metalness = 0.1f,
            opacity = opacity,
        )
    }

    internal fun createLaserBeam(
        length: Float,
        colorHex: Int = 0xff4518,
        coreHex: Int = 0xfff0d4,
        radius: Float = 0.032f,
    ): KitNode {
        val grp = KitNode()
        val coreMesh = track(PolyhedronBuilder.createCylinderMesh(radius, radius, length, 8))
        grp.add(
            KitBasicNode(coreMesh, KitBasicMat(KitColors.hexToLinear(coreHex), 1.0f)).apply {
                rotX = (PI * 0.5).toFloat()
                position.set(0f, 0f, length * 0.5f)
            },
        )
        val haloMesh = track(PolyhedronBuilder.createCylinderMesh(radius * 2.5f, radius * 2.5f, length, 8))
        grp.add(
            KitBasicNode(haloMesh, KitBasicMat(KitColors.hexToLinear(colorHex), 0.42f)).apply {
                rotX = (PI * 0.5).toFloat()
                position.set(0f, 0f, length * 0.5f)
            },
        )
        return grp
    }

    // =========================================================================
    // 1. CONDUCTO RÚNICO MODULAR
    // =========================================================================
    private fun buildConduitKit(): KitNode {
        val group = KitNode()
        val glowMat = createGlowMat(0x36efff, 1.8f)

        data class PulseBead(val node: KitNode, val range: Float, val phase: Float)
        val pulseBeads = ArrayList<PulseBead>()

        val baseGeoCache = HashMap<Float, CarvedGeometry>()
        val curbGeoCache = HashMap<Float, CarvedGeometry>()
        val lineGeoCache = HashMap<Float, Mesh>()

        fun makeChannelSegment(parent: KitNode, len: Float, rotY: Float, offset: Vector3, exp: Vector3) {
            val seg = KitNode().apply {
                position.set(offset)
                this.rotY = rotY
            }
            parent.add(seg)

            val baseGeo = baseGeoCache.getOrPut(len) {
                track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.46f, d = len, h = 0.08f, bevelV = 0.02f, bevelTop = 0.015f, bevelBot = 0.01f))
            }
            addStonePiece(seg, baseGeo, pos = Vector3(0f, 0.04f, 0f), toneShift = -0.03f, explode = Vector3(exp.x, 0f, exp.z))

            val curbGeo = curbGeoCache.getOrPut(len) {
                track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.12f, d = len, h = 0.09f, bevelV = 0.018f, bevelTop = 0.022f, bevelBot = 0.01f))
            }
            for (sx in floatArrayOf(-0.17f, 0.17f)) {
                addStonePiece(seg, curbGeo, pos = Vector3(sx, 0.10f, 0f), toneShift = 0.01f, explode = Vector3(exp.x + sx * 0.6f, 0.18f, exp.z))
            }

            val lineMesh = lineGeoCache.getOrPut(len) {
                track(PolyhedronBuilder.createBoxMesh(0.11f, 0.028f, len - 0.02f))
            }
            seg.add(KitStandardNode(lineMesh, glowMat).apply { position.set(0f, 0.085f, 0f) })
        }

        // A) Tramo recto a la izquierda
        val straightGrp = KitNode().apply { position.set(-1.65f, 0f, 0f) }
        group.add(straightGrp)
        makeChannelSegment(straightGrp, 1.9f, 0f, Vector3(0f, 0f, 0f), Vector3(-0.45f, 0f, 0f))
        val beadMat = createGlowMat(0xb8faff, 2.5f)
        val beadMesh = track(PolyhedronBuilder.createBoxMesh(0.13f, 0.045f, 0.24f))
        val bead1 = KitStandardNode(beadMesh, beadMat).apply { position.set(0f, 0.095f, 0f) }
        straightGrp.add(bead1)
        pulseBeads.add(PulseBead(bead1, 0.78f, 0f))

        // B) Codo 90° en el centro
        val elbowGrp = KitNode().apply { position.set(0f, 0f, 0.15f) }
        group.add(elbowGrp)
        makeChannelSegment(elbowGrp, 1.05f, 0f, Vector3(0f, 0f, 0.42f), Vector3(0f, 0f, 0.3f))
        makeChannelSegment(elbowGrp, 1.05f, (PI * 0.5).toFloat(), Vector3(0.42f, 0f, 0f), Vector3(0.3f, 0f, 0f))
        val cornerHubGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.56f, d = 0.56f, h = 0.13f, bevelV = 0.06f, bevelTop = 0.025f, bevelBot = 0.01f))
        addStonePiece(elbowGrp, cornerHubGeo, pos = Vector3(0f, 0.065f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.6f, explode = Vector3(0f, 0.25f, 0f))
        val cGemMesh = track(PolyhedronBuilder.createBoxMesh(0.18f, 0.04f, 0.18f))
        elbowGrp.add(
            KitStandardNode(cGemMesh, glowMat).apply {
                rotY = (PI * 0.25).toFloat()
                position.set(0f, 0.135f, 0f)
            },
        )

        // C) Conector / Unión en T a la derecha
        val teeGrp = KitNode().apply { position.set(1.85f, 0f, 0f) }
        group.add(teeGrp)
        makeChannelSegment(teeGrp, 1.85f, 0f, Vector3(0f, 0f, 0f), Vector3(0.45f, 0f, 0f))
        makeChannelSegment(teeGrp, 0.95f, (PI * 0.5).toFloat(), Vector3(0.48f, 0f, 0f), Vector3(0.75f, 0f, 0f))
        val teeHubGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.36f, h = 0.15f, bevelTop = 0.03f, bevelBot = 0.01f))
        addStonePiece(teeGrp, teeHubGeo, pos = Vector3(0f, 0.075f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.58f, explode = Vector3(0.45f, 0.32f, 0f))
        val tGemMesh = track(PolyhedronBuilder.createCylinderMesh(0.17f, 0.17f, 0.04f, 8))
        teeGrp.add(KitStandardNode(tGemMesh, glowMat).apply { position.set(0f, 0.155f, 0f) })

        val conduitLight = KitLightNode(KitColors.hexToLinear(0x36efff), 1.5f, 6.0f).apply {
            position.set(0f, 0.7f, 0.2f)
        }
        group.add(conduitLight)

        animUpdaters.add { _, t, pulse, mechActive ->
            glowMat.emissiveIntensity = if (mechActive) 1.8f * pulse else 0.12f
            conduitLight.intensity = if (mechActive) 1.5f * pulse else 0.05f
            for (b in pulseBeads) {
                b.node.visible = mechActive
                b.node.position.z = sin(t * 2.4f + b.phase) * b.range
            }
        }
        return group
    }

    // =========================================================================
    // 2. EMISOR SOLAR (SUN MAGNIFIER)
    // =========================================================================
    private fun buildSunMagnifier(): KitNode {
        val group = KitNode()

        val baseGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.72f, d = 1.72f, h = 0.34f, taperX = -0.06f, bevelV = 0.08f, bevelTop = 0.05f, bevelBot = 0.02f))
        addStonePiece(group, baseGeo, pos = Vector3(0f, 0.17f, 0f), toneShift = -0.04f, explode = Vector3(0f, -0.2f, 0f))

        val pedGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.24f, d = 1.24f, h = 0.82f, taperX = -0.05f, bevelV = 0.065f, bevelTop = 0.04f, bevelBot = 0.02f))
        addStonePiece(group, pedGeo, pos = Vector3(0f, 0.75f, 0f), toneShift = -0.01f, explode = Vector3(0f, 0.05f, 0f))

        val goldCollarGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.32f, d = 1.32f, h = 0.14f, bevelV = 0.04f, bevelTop = 0.025f, bevelBot = 0.025f))
        addStonePiece(group, goldCollarGeo, pos = Vector3(0f, 1.23f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.28f, 0f))

        val armGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.28f, d = 0.44f, h = 1.12f, taperX = -0.06f, bevelV = 0.035f, bevelTop = 0.03f, bevelBot = 0.02f))
        for (sx in floatArrayOf(-0.78f, 0.78f)) {
            addStonePiece(group, armGeo, pos = Vector3(sx, 1.72f, -0.08f), toneShift = 0.015f, explode = Vector3(sx * 0.45f, 0.45f, 0f))
        }

        val ringGrp = KitNode().apply {
            position.set(0f, 2.25f, -0.08f)
            rotX = -0.28f
        }
        group.add(ringGrp)

        val segs = 8
        val span = (PI * 2.0 / segs).toFloat()
        val ringSegGeo = track(PolyhedronBuilder.createArchVoussoirGeo(innerR = 0.56f, outerR = 0.82f, thickness = 0.22f, spanAngle = span, bevel = 0.03f, seamGap = 0f))
        for (i in 0 until segs) {
            val ang = i * span
            addStonePiece(
                ringGrp, ringSegGeo,
                pos = Vector3(cos(ang) * 0.69f, sin(ang) * 0.69f, 0f),
                rotZ = ang - (PI * 0.5).toFloat(),
                tintHex = KitColors.GOLD_HEX,
                roughness = 0.5f,
                explode = Vector3(cos(ang) * 0.35f, sin(ang) * 0.35f + 0.45f, 0f),
            )
        }

        val solarMat = createGlowMat(0xffb830, 2.1f)
        val lensMat = KitStandardMat(
            colorLinear = KitColors.hexToLinear(0xffd26a),
            emissiveLinear = KitColors.hexToLinear(0xff9a1f),
            emissiveIntensity = 1.4f,
            roughness = 0.15f,
            metalness = 0.1f,
            opacity = 0.86f,
        )
        val lensMesh = track(PolyhedronBuilder.createCylinderMesh(0.54f, 0.54f, 0.14f, 8))
        ringGrp.add(KitStandardNode(lensMesh, lensMat).apply { rotX = (PI * 0.5).toFloat() })

        val sunCoreMesh = track(PolyhedronBuilder.createOctahedronMesh(0.20f))
        val sunCore = KitStandardNode(sunCoreMesh, solarMat)
        ringGrp.add(sunCore)

        val nozzleGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.44f, d = 0.52f, h = 0.34f, taperX = -0.08f, bevelV = 0.035f, bevelTop = 0.025f, bevelBot = 0.02f))
        addStonePiece(group, nozzleGeo, pos = Vector3(0f, 1.50f, 0.62f), tintHex = KitColors.GOLD_HEX, roughness = 0.52f, explode = Vector3(0f, 0.35f, 0.45f))
        val emitGemMesh = track(PolyhedronBuilder.createBoxMesh(0.24f, 0.16f, 0.08f))
        group.add(KitStandardNode(emitGemMesh, solarMat).apply { position.set(0f, 1.50f, 0.88f) })

        val focusBeam = createLaserBeam(0.88f, 0xffaa22, 0xfff6d6, 0.026f).apply {
            position.set(0f, 2.25f, -0.08f)
            lookAtZ(0f, 1.50f, 0.62f)
        }
        group.add(focusBeam)

        val outBeam = createLaserBeam(4.2f, 0xff6a18, 0xfff5d6, 0.038f).apply {
            position.set(0f, 1.50f, 0.90f)
        }
        group.add(outBeam)
        lastSunBeams = listOf(outBeam)

        val sunPt = KitLightNode(KitColors.hexToLinear(0xffaa2b), 2.6f, 8.0f).apply {
            position.set(0f, 2.15f, 0.5f)
        }
        group.add(sunPt)

        animUpdaters.add { _, t, pulse, mechActive ->
            sunCore.rotZ = t * 1.2f
            sunCore.rotY = t * 0.9f
            focusBeam.visible = mechActive
            outBeam.visible = mechActive
            solarMat.emissiveIntensity = if (mechActive) 2.1f * pulse else 0.25f
            sunPt.intensity = if (mechActive) 2.6f * pulse else 0.2f
        }
        return group
    }

    // =========================================================================
    // 3. RELÉ DIVISOR 90° (SPLITTER)
    // =========================================================================
    private fun buildLaserSplitter(): KitNode {
        val group = KitNode()

        val pedGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.52f, d = 1.52f, h = 0.56f, taperX = -0.04f, bevelV = 0.075f, bevelTop = 0.05f, bevelBot = 0.025f))
        addStonePiece(group, pedGeo, pos = Vector3(0f, 0.28f, 0f), toneShift = -0.02f, explode = Vector3(0f, -0.18f, 0f))

        val runeMat = createGlowMat(0x36efff, 1.45f)
        val hBarMesh = track(PolyhedronBuilder.createBoxMesh(0.56f, 0.05f, 0.02f))
        val diaMesh = track(PolyhedronBuilder.createBoxMesh(0.13f, 0.13f, 0.025f))
        for (i in 0 until 4) {
            val face = KitNode().apply { rotY = i * (PI * 0.5).toFloat() }
            face.add(KitStandardNode(hBarMesh, runeMat).apply { position.set(0f, 0.28f, 0.762f) })
            face.add(KitStandardNode(diaMesh, runeMat).apply { rotZ = (PI * 0.25).toFloat(); position.set(-0.14f, 0.28f, 0.765f) })
            face.add(KitStandardNode(diaMesh, runeMat).apply { rotZ = (PI * 0.25).toFloat(); position.set(0.14f, 0.28f, 0.765f) })
            group.add(face)
        }

        val turretGrp = KitNode().apply { position.set(0f, 0.56f, 0f) }
        group.add(turretGrp)

        val collarGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.62f, h = 0.16f, bevelTop = 0.025f, bevelBot = 0.02f))
        addStonePiece(turretGrp, collarGeo, pos = Vector3(0f, 0.08f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.18f, 0f))

        val strutGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.15f, d = 0.15f, h = 0.48f, bevelV = 0.025f, bevelTop = 0.015f, bevelBot = 0.015f))
        for (i in 0 until 4) {
            val ang = i * (PI * 0.5).toFloat() + (PI * 0.25).toFloat()
            addStonePiece(
                turretGrp, strutGeo,
                pos = Vector3(cos(ang) * 0.41f, 0.40f, sin(ang) * 0.41f),
                rotY = ang,
                tintHex = KitColors.DARK_STONE_HEX,
                explode = Vector3(cos(ang) * 0.28f, 0.42f, sin(ang) * 0.28f),
            )
        }

        val laserGlowMat = createGlowMat(0xff5226, 2.2f)
        val crystalMesh = track(PolyhedronBuilder.createOctahedronMesh(0.28f))
        val crystalMat = KitStandardMat(
            colorLinear = KitColors.hexToLinear(0xff9a5c),
            emissiveLinear = KitColors.hexToLinear(0xff3d14),
            emissiveIntensity = 1.5f,
            roughness = 0.15f,
            metalness = 0.15f,
            opacity = 0.88f,
        )
        val crystal = KitStandardNode(crystalMesh, crystalMat).apply {
            position.set(0f, 0.40f, 0f)
            scale.set(1.0f, 1.25f, 1.0f)
        }
        turretGrp.add(crystal)

        val crown1Geo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.60f, h = 0.12f, bevelTop = 0.02f, bevelBot = 0.02f))
        addStonePiece(turretGrp, crown1Geo, pos = Vector3(0f, 0.70f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.72f, 0f))
        val domeGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.48f, h = 0.20f, taper = -0.25f, bevelTop = 0.035f, bevelBot = 0.02f))
        addStonePiece(turretGrp, domeGeo, pos = Vector3(0f, 0.86f, 0f), toneShift = 0.02f, explode = Vector3(0f, 0.96f, 0f))

        val lBar1Mesh = track(PolyhedronBuilder.createBoxMesh(0.08f, 0.035f, 0.30f))
        val lBar2Mesh = track(PolyhedronBuilder.createBoxMesh(0.30f, 0.035f, 0.08f))
        turretGrp.add(KitStandardNode(lBar1Mesh, laserGlowMat).apply { position.set(0f, 0.975f, 0.11f) })
        turretGrp.add(KitStandardNode(lBar2Mesh, laserGlowMat).apply { position.set(0.11f, 0.975f, 0f) })

        val jTopGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.34f, d = 0.46f, h = 0.11f, bevelV = 0.025f, bevelTop = 0.02f, bevelBot = 0.015f))
        val jBotGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.34f, d = 0.46f, h = 0.11f, bevelV = 0.025f, bevelTop = 0.015f, bevelBot = 0.02f))
        val lensMesh = track(PolyhedronBuilder.createBoxMesh(0.24f, 0.10f, 0.08f))
        val outBeams = ArrayList<KitNode>(2)
        for (ry in floatArrayOf(0f, (PI * 0.5).toFloat())) {
            val nozzle = KitNode().apply { rotY = ry }
            turretGrp.add(nozzle)
            addStonePiece(nozzle, jTopGeo, pos = Vector3(0f, 0.49f, 0.52f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.55f, 0.35f))
            addStonePiece(nozzle, jBotGeo, pos = Vector3(0f, 0.31f, 0.52f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.32f, 0.35f))
            nozzle.add(KitStandardNode(lensMesh, laserGlowMat).apply { position.set(0f, 0.40f, 0.72f) })
            val beam = createLaserBeam(3.5f, 0xff4518, 0xfff0d4, 0.03f).apply { position.set(0f, 0.40f, 0.74f) }
            nozzle.add(beam)
            outBeams.add(beam)
        }

        val inBeam = createLaserBeam(3.0f, 0xff5a22, 0xfff0d4, 0.028f).apply {
            rotY = (PI * 0.5).toFloat()
            position.set(-3.0f, 0.96f, 0f)
        }
        group.add(inBeam)

        turretGrp.markSubtree(laserTurret = true)
        val ptLight = KitLightNode(KitColors.hexToLinear(0xff4a1c), 2.3f, 6.5f).apply {
            position.set(0.3f, 1.0f, 0.3f)
        }
        turretGrp.add(ptLight)

        animatedLasers.add(
            AnimatedLaser(
                turretGrp = turretGrp,
                crystal = crystal,
                outBeams = outBeams,
                inBeam = inBeam,
                laserGlowMat = laserGlowMat,
                laserLight = ptLight,
                runeMat = runeMat,
                rotSpeed = 9.0f,
                crystalSpeed = 1.6f,
            ),
        )
        return group
    }

    // =========================================================================
    // 4. OBELISCO RECEPTOR LÁSER (SEAL OBELISK)
    // =========================================================================
    private fun buildSealObelisk(): KitNode {
        val group = KitNode()

        val baseGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.12f, h = 0.32f, taper = -0.08f, bevelTop = 0.04f, bevelBot = 0.02f))
        addStonePiece(group, baseGeo, pos = Vector3(0f, 0.16f, 0f), toneShift = -0.04f, explode = Vector3(0f, -0.2f, 0f))

        val coreGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.74f, d = 0.74f, h = 2.35f, taperX = -0.14f, bevelV = 0.05f, bevelTop = 0.03f, bevelBot = 0.02f))
        addStonePiece(group, coreGeo, pos = Vector3(0f, 1.48f, 0f), tintHex = KitColors.DARK_STONE_HEX, explode = Vector3(0f, 0.15f, 0f))

        val sealMat = createGlowMat(0x36efff, 1.9f)
        val ribGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.34f, d = 0.34f, h = 2.18f, taperX = -0.12f, bevelV = 0.04f, bevelTop = 0.035f, bevelBot = 0.02f))
        val slitMesh = track(PolyhedronBuilder.createBoxMesh(0.08f, 1.75f, 0.04f))
        for (i in 0 until 4) {
            val ang = i * (PI * 0.5).toFloat() + (PI * 0.25).toFloat()
            addStonePiece(
                group, ribGeo,
                pos = Vector3(cos(ang) * 0.42f, 1.40f, sin(ang) * 0.42f),
                rotY = ang,
                toneShift = 0.015f,
                explode = Vector3(cos(ang) * 0.45f, 0.25f, sin(ang) * 0.45f),
            )
            val slitAng = i * (PI * 0.5).toFloat()
            group.add(
                KitStandardNode(slitMesh, sealMat).apply {
                    position.set(sin(slitAng) * 0.36f, 1.45f, cos(slitAng) * 0.36f)
                    rotY = slitAng
                },
            )
        }

        val collarGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.58f, h = 0.18f, bevelTop = 0.03f, bevelBot = 0.025f))
        addStonePiece(group, collarGeo, pos = Vector3(0f, 2.72f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.58f, 0f))

        val prongGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.14f, d = 0.18f, h = 0.56f, taperX = -0.2f, bevelV = 0.02f, bevelTop = 0.02f, bevelBot = 0.015f))
        for (i in 0 until 4) {
            val ang = i * (PI * 0.5).toFloat() + (PI * 0.25).toFloat()
            addStonePiece(
                group, prongGeo,
                pos = Vector3(cos(ang) * 0.36f, 3.05f, sin(ang) * 0.36f),
                rotY = -ang,
                rotZ = 0.18f,
                tintHex = KitColors.GOLD_HEX,
                roughness = 0.52f,
                explode = Vector3(cos(ang) * 0.35f, 0.85f, sin(ang) * 0.35f),
            )
        }

        val crystalMesh = track(PolyhedronBuilder.createOctahedronMesh(0.32f))
        val crystal = KitStandardNode(crystalMesh, sealMat).apply {
            position.set(0f, 3.16f, 0f)
            scale.set(0.85f, 1.4f, 0.85f)
        }
        group.add(crystal)

        val stubGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.44f, d = 0.85f, h = 0.12f, bevelV = 0.02f, bevelTop = 0.02f, bevelBot = 0.01f))
        addStonePiece(group, stubGeo, pos = Vector3(0f, 0.06f, 1.32f), toneShift = -0.02f, explode = Vector3(0f, 0f, 0.45f))
        val stubLineMesh = track(PolyhedronBuilder.createBoxMesh(0.11f, 0.03f, 0.84f))
        group.add(KitStandardNode(stubLineMesh, sealMat).apply { position.set(0f, 0.125f, 1.32f) })

        val inBeam = createLaserBeam(3.2f, 0xff5a22, 0xfff0d4, 0.03f).apply {
            rotY = (PI * 0.5).toFloat()
            position.set(-3.2f, 3.16f, 0f)
        }
        group.add(inBeam)
        lastObeliskBeam = inBeam

        val obLight = KitLightNode(KitColors.hexToLinear(0x36efff), 2.4f, 8.0f).apply {
            position.set(0f, 3.16f, 0.5f)
        }
        group.add(obLight)

        animUpdaters.add { _, t, pulse, mechActive ->
            crystal.rotY = t * (if (mechActive) 2.2f else 0.4f)
            crystal.position.y = 3.16f + sin(t * 2.5f) * (if (mechActive) 0.07f else 0.02f)
            inBeam.visible = mechActive
            sealMat.emissiveIntensity = if (mechActive) 2.1f * pulse else 0.18f
            obLight.intensity = if (mechActive) 2.4f * pulse else 0.1f
        }
        return group
    }

    // =========================================================================
    // 5. COMPUERTA DE PIEDRA (SHUTTER GATE)
    // =========================================================================
    private fun buildShutterGate(): KitNode {
        val group = KitNode()

        val baseGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.92f, d = 1.04f, h = 0.34f, taperX = -0.04f, bevelV = 0.05f, bevelTop = 0.04f, bevelBot = 0.02f))
        val jambGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.72f, d = 0.84f, h = 2.52f, taperX = -0.02f, bevelV = 0.055f, bevelTop = 0.035f, bevelBot = 0.02f))
        val capGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.86f, d = 0.96f, h = 0.22f, bevelV = 0.04f, bevelTop = 0.03f, bevelBot = 0.02f))
        for (px in floatArrayOf(-1.55f, 1.55f)) {
            val s = kotlin.math.sign(px)
            addStonePiece(group, baseGeo, pos = Vector3(px, 0.17f, 0f), toneShift = -0.04f, explode = Vector3(s * 0.4f, -0.1f, 0f))
            addStonePiece(group, jambGeo, pos = Vector3(px, 1.60f, 0f), toneShift = -0.01f, explode = Vector3(s * 0.4f, 0.15f, 0f))
            addStonePiece(group, capGeo, pos = Vector3(px, 2.97f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.58f, explode = Vector3(s * 0.4f, 0.4f, 0f))
        }

        val lintelGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 3.92f, d = 0.96f, h = 0.46f, taperX = 0.03f, bevelV = 0.06f, bevelTop = 0.05f, bevelBot = 0.035f))
        addStonePiece(group, lintelGeo, pos = Vector3(0f, 3.31f, 0f), toneShift = 0.02f, explode = Vector3(0f, 0.85f, 0f))

        val sillGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 2.38f, d = 0.72f, h = 0.14f, bevelV = 0.03f, bevelTop = 0.025f, bevelBot = 0.01f))
        addStonePiece(group, sillGeo, pos = Vector3(0f, 0.07f, 0f), tintHex = KitColors.DARK_STONE_HEX, explode = Vector3(0f, -0.18f, 0f))

        val gateGlowMat = createGlowMat(0x36efff, 1.7f)
        val sillLightMesh = track(PolyhedronBuilder.createBoxMesh(2.15f, 0.03f, 0.34f))
        group.add(KitStandardNode(sillLightMesh, gateGlowMat).apply { position.set(0f, 0.145f, 0f) })

        val doorGrp = KitNode()
        group.add(doorGrp)

        val slabGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 2.32f, d = 0.32f, h = 2.74f, bevelV = 0.045f, bevelTop = 0.04f, bevelBot = 0.02f))
        addStonePiece(doorGrp, slabGeo, pos = Vector3(0f, 1.51f, 0f), toneShift = 0.01f, explode = Vector3(0f, 0.35f, 0.65f))

        val bandGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 2.36f, d = 0.36f, h = 0.12f, bevelV = 0.02f, bevelTop = 0.015f, bevelBot = 0.015f))
        for (hy in floatArrayOf(0.85f, 2.15f)) {
            addStonePiece(doorGrp, bandGeo, pos = Vector3(0f, hy, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.58f)
        }
        val diaMesh = track(PolyhedronBuilder.createBoxMesh(0.42f, 0.42f, 0.03f))
        for (fz in floatArrayOf(-0.17f, 0.17f)) {
            doorGrp.add(
                KitStandardNode(diaMesh, gateGlowMat).apply {
                    rotZ = (PI * 0.25).toFloat()
                    position.set(0f, 1.50f, fz)
                },
            )
        }

        var openProgress = 0f
        animUpdaters.add { dt, _, pulse, mechActive ->
            val target = if (mechActive) 1f else 0f
            openProgress = MathUtils.lerp(openProgress, target, 1f - exp(-4.5f * dt))
            doorGrp.position.y = -openProgress * 2.62f
            doorGrp.scale.y = MathUtils.lerp(1f, 0.06f, max(0f, (openProgress - 0.72f) / 0.28f))
            doorGrp.visible = openProgress < 0.995f
            gateGlowMat.emissiveIntensity = if (mechActive) 2.0f * pulse else 0.25f
        }
        return group
    }

    // =========================================================================
    // 6. PLATAFORMA DE IMPULSO (LAUNCH PAD)
    // =========================================================================
    private fun buildLaunchPad(): KitNode {
        val group = KitNode()

        val outerGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.48f, h = 0.22f, taper = -0.18f, bevelTop = 0.04f, bevelBot = 0.015f))
        addStonePiece(group, outerGeo, pos = Vector3(0f, 0.11f, 0f), toneShift = -0.03f, explode = Vector3(0f, -0.15f, 0f))

        val rimGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.04f, h = 0.12f, bevelTop = 0.025f, bevelBot = 0.015f))
        addStonePiece(group, rimGeo, pos = Vector3(0f, 0.22f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.18f, 0f))

        val finGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.24f, d = 0.44f, h = 0.22f, taperX = -0.2f, bevelV = 0.03f, bevelTop = 0.03f, bevelBot = 0.02f))
        for (i in 0 until 4) {
            val ang = i * (PI * 0.5).toFloat() + (PI * 0.25).toFloat()
            addStonePiece(
                group, finGeo,
                pos = Vector3(cos(ang) * 1.05f, 0.28f, sin(ang) * 1.05f),
                rotY = -ang + (PI * 0.5).toFloat(),
                toneShift = 0.02f,
                explode = Vector3(cos(ang) * 0.45f, 0.35f, sin(ang) * 0.45f),
            )
        }

        val padGlowMat = createGlowMat(0x36efff, 2.0f)
        val coreWellMesh = track(PolyhedronBuilder.createCylinderMesh(0.76f, 0.64f, 0.05f, 8))
        group.add(
            KitStandardNode(coreWellMesh, padGlowMat).apply {
                position.set(0f, 0.26f, 0f)
                rotY = (PI / 8.0).toFloat()
            },
        )

        data class LaunchRing(val node: KitBasicNode, val mat: KitBasicMat, val offset: Float)
        val rings = ArrayList<LaunchRing>(3)
        val ringMesh = track(PolyhedronBuilder.createRingMesh(0.46f, 0.62f, 8))
        val ringColor = KitColors.hexToLinear(0x5ef4ff)
        for (i in 0 until 3) {
            val rMat = KitBasicMat(Vector3(ringColor), 0.65f)
            val rNode = KitBasicNode(ringMesh, rMat).apply {
                rotX = -(PI * 0.5).toFloat()
                position.y = 0.35f + i * 0.65f
            }
            group.add(rNode)
            rings.add(LaunchRing(rNode, rMat, i / 3f))
        }

        val padLight = KitLightNode(KitColors.hexToLinear(0x36efff), 2.2f, 6.5f).apply {
            position.set(0f, 0.8f, 0f)
        }
        group.add(padLight)

        animUpdaters.add { _, t, pulse, mechActive ->
            padGlowMat.emissiveIntensity = if (mechActive) 2.0f * pulse else 0.2f
            padLight.intensity = if (mechActive) 2.2f * pulse else 0.1f
            for (r in rings) {
                r.node.visible = mechActive
                val cyc = (t * 0.9f + r.offset) % 1f
                r.node.position.y = 0.30f + cyc * 1.95f
                val s = 0.72f + cyc * 0.42f
                r.node.scale.set(s, s, 1f)
                r.mat.opacity = sin(cyc * PI.toFloat()) * 0.78f
            }
        }
        return group
    }

    // =========================================================================
    // 7. ALTAR DE LA ESPADA + ESPADA RELIQUIA (SWORD ALTAR)
    // =========================================================================
    private fun buildSwordAltar(): KitNode {
        val group = KitNode()

        val tier1Geo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 2.35f, h = 0.28f, taper = -0.05f, bevelTop = 0.045f, bevelBot = 0.02f))
        addStonePiece(group, tier1Geo, pos = Vector3(0f, 0.14f, 0f), toneShift = -0.04f, explode = Vector3(0f, -0.2f, 0f))

        val tier2Geo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.72f, h = 0.26f, taper = -0.06f, bevelTop = 0.04f, bevelBot = 0.02f))
        addStonePiece(group, tier2Geo, pos = Vector3(0f, 0.41f, 0f), toneShift = -0.015f, explode = Vector3(0f, 0.05f, 0f))

        val plinthGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.86f, h = 0.56f, taper = -0.14f, bevelTop = 0.055f, bevelBot = 0.02f))
        addStonePiece(group, plinthGeo, pos = Vector3(0f, 0.82f, 0f), toneShift = 0.02f, explode = Vector3(0f, 0.32f, 0f))

        val goldRingGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.92f, h = 0.10f, bevelTop = 0.02f, bevelBot = 0.02f))
        addStonePiece(group, goldRingGeo, pos = Vector3(0f, 0.62f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.52f, explode = Vector3(0f, 0.22f, 0f))

        val sealColors = intArrayOf(0x36efff, 0xffcf33, 0xff584a, 0x6cff9e)
        val sealMats = ArrayList<KitStandardMat>(4)
        val pGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.42f, d = 0.42f, h = 0.36f, taperX = -0.08f, bevelV = 0.04f, bevelTop = 0.03f, bevelBot = 0.02f))
        val gemMesh = track(PolyhedronBuilder.createOctahedronMesh(0.14f))
        for (i in 0 until 4) {
            val ang = i * (PI * 0.5).toFloat() + (PI * 0.25).toFloat()
            val px = cos(ang) * 1.48f
            val pz = sin(ang) * 1.48f
            addStonePiece(
                group, pGeo,
                pos = Vector3(px, 0.54f, pz),
                rotY = -ang,
                tintHex = KitColors.DARK_STONE_HEX,
                explode = Vector3(cos(ang) * 0.55f, 0.25f, sin(ang) * 0.55f),
            )
            val sMat = createGlowMat(sealColors[i], 1.9f)
            sealMats.add(sMat)
            group.add(KitStandardNode(gemMesh, sMat).apply { position.set(px, 0.84f, pz) })
        }

        val swordGrp = KitNode().apply {
            position.set(0f, 1.06f, 0f)
            basePos = Vector3(0f, 1.06f, 0f)
            explodeVec = Vector3(0f, 1.1f, 0f)
        }
        group.add(swordGrp)

        altarSword = swordGrp
        val relic = RelicSword.build(swordGrp, ::track, ::track)
        val bladeMat = relic.bladeMat
        val swordGlowMat = relic.glowMat

        val altarLight = KitLightNode(KitColors.hexToLinear(0x66e8ff), 2.4f, 8.5f).apply {
            position.set(0f, 2.2f, 0.6f)
        }
        group.add(altarLight)

        animUpdaters.add { _, _, pulse, mechActive ->
            swordGlowMat.emissiveIntensity = if (mechActive) 2.2f * pulse else 0.25f
            bladeMat.emissiveIntensity = if (mechActive) 0.6f * pulse else 0.08f
            for (m in sealMats) m.emissiveIntensity = if (mechActive) 1.9f * pulse else 0.18f
            altarLight.intensity = if (mechActive) 2.4f * pulse else 0.15f
        }
        return group
    }

    // =========================================================================
    // 8. CUNA DE CONVERGENCIA (CORE CRADLE)
    // =========================================================================
    private fun buildCoreCradle(): KitNode {
        val group = KitNode()

        val b1Geo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.56f, h = 0.34f, taper = -0.06f, bevelTop = 0.045f, bevelBot = 0.02f))
        addStonePiece(group, b1Geo, pos = Vector3(0f, 0.17f, 0f), toneShift = -0.04f, explode = Vector3(0f, -0.2f, 0f))
        val b2Geo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.12f, h = 0.32f, taper = -0.08f, bevelTop = 0.04f, bevelBot = 0.02f))
        addStonePiece(group, b2Geo, pos = Vector3(0f, 0.50f, 0f), toneShift = -0.01f, explode = Vector3(0f, 0.05f, 0f))

        val lowerArmGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.44f, d = 0.52f, h = 1.55f, taperX = -0.1f, bevelV = 0.045f, bevelTop = 0.03f, bevelBot = 0.02f))
        val upperTipGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.34f, d = 0.42f, h = 1.24f, taperX = -0.25f, bevelV = 0.04f, bevelTop = 0.035f, bevelBot = 0.02f))
        for (i in 0 until 3) {
            val armGrp = KitNode().apply { rotY = i * (PI * 2.0 / 3.0).toFloat() }
            group.add(armGrp)
            addStonePiece(armGrp, lowerArmGeo, pos = Vector3(0f, 1.32f, 0.86f), rotX = -0.14f, toneShift = 0.01f, explode = Vector3(0f, 0.25f, 0.55f))
            addStonePiece(armGrp, upperTipGeo, pos = Vector3(0f, 2.52f, 0.68f), rotX = 0.22f, tintHex = KitColors.GOLD_HEX, roughness = 0.52f, explode = Vector3(0f, 0.65f, 0.65f))
        }

        val coreMat = createGlowMat(0x52f2ff, 2.3f)
        val coreMesh = track(PolyhedronBuilder.createOctahedronMesh(0.46f))
        val core = KitStandardNode(coreMesh, coreMat).apply {
            position.set(0f, 2.32f, 0f)
            scale.set(0.85f, 1.35f, 0.85f)
        }
        group.add(core)
        lastCradleCore = core

        val orbitMesh = track(PolyhedronBuilder.createTorusMesh(0.72f, 0.045f, 6, 12))
        val orbitMat = KitStandardMat(KitColors.hexToLinear(KitColors.GOLD_HEX), roughness = 0.45f, metalness = 0.4f)
        val orbitRing = KitStandardNode(orbitMesh, orbitMat).apply { position.set(0f, 2.32f, 0f) }
        group.add(orbitRing)

        val beams = ArrayList<KitNode>(3)
        lastCradleBeams = beams
        for (i in 0 until 3) {
            val ang = i * (PI * 2.0 / 3.0).toFloat() + (PI / 3.0).toFloat()
            val b = createLaserBeam(3.0f, 0x36efff, 0xe8ffff, 0.025f).apply {
                position.set(sin(ang) * 3.0f, 2.32f, cos(ang) * 3.0f)
                lookAtZ(0f, 2.32f, 0f)
            }
            group.add(b)
            beams.add(b)
        }
        val skyBeacon = createLaserBeam(4.2f, 0x36efff, 0xffffff, 0.055f).apply {
            position.set(0f, 2.32f, 0f)
            rotX = -(PI * 0.5).toFloat()
        }
        group.add(skyBeacon)

        val cradleLight = KitLightNode(KitColors.hexToLinear(0x36efff), 2.8f, 10.0f).apply {
            position.set(0f, 2.4f, 0.4f)
        }
        group.add(cradleLight)

        animUpdaters.add { _, t, pulse, mechActive ->
            core.rotY = t * (if (mechActive) 1.8f else 0.35f)
            core.position.y = 2.32f + sin(t * 2.2f) * 0.08f
            orbitRing.rotX = t * (if (mechActive) 1.3f else 0.25f)
            orbitRing.rotY = t * 0.9f
            for (b in beams) b.visible = mechActive
            skyBeacon.visible = mechActive
            coreMat.emissiveIntensity = if (mechActive) 2.3f * pulse else 0.25f
            cradleLight.intensity = if (mechActive) 2.8f * pulse else 0.2f
        }
        return group
    }

    // =========================================================================
    // 9. ARPÓN SOLAR (SOLAR HARPOON)
    // =========================================================================
    private fun buildSolarHarpoon(): KitNode {
        val group = KitNode()

        val baseGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.56f, h = 0.34f, taper = -0.05f, bevelTop = 0.045f, bevelBot = 0.02f))
        addStonePiece(group, baseGeo, pos = Vector3(0f, 0.17f, 0f), toneShift = -0.04f, explode = Vector3(0f, -0.2f, 0f))

        val ringGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.24f, h = 0.18f, bevelTop = 0.03f, bevelBot = 0.02f))
        addStonePiece(group, ringGeo, pos = Vector3(0f, 0.43f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.05f, 0f))

        val turretGrp = KitNode().apply { position.set(0f, 0.52f, 0f) }
        group.add(turretGrp)

        val mountGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.72f, d = 0.96f, h = 0.72f, taperX = -0.08f, bevelV = 0.05f, bevelTop = 0.035f, bevelBot = 0.02f))
        addStonePiece(turretGrp, mountGeo, pos = Vector3(0f, 0.36f, -0.1f), toneShift = -0.01f, explode = Vector3(0f, 0.18f, 0f))

        val carriage = KitNode().apply {
            position.set(0f, 0.86f, 0.05f)
            rotX = -0.18f
        }
        turretGrp.add(carriage)

        val railGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.48f, d = 2.25f, h = 0.24f, bevelV = 0.035f, bevelTop = 0.025f, bevelBot = 0.02f))
        addStonePiece(carriage, railGeo, pos = Vector3(0f, 0f, 0.2f), tintHex = KitColors.DARK_STONE_HEX, explode = Vector3(0f, 0.35f, 0.25f))

        val solarMat = createGlowMat(0xffb830, 2.2f)
        val pNock = Vector3(0f, 0.22f, -0.72f)
        val limbGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.38f, d = 0.30f, h = 0.24f, taperX = -0.12f, bevelV = 0.035f, bevelTop = 0.025f, bevelBot = 0.02f))
        val pinMesh = track(PolyhedronBuilder.createOctahedronMesh(0.075f))

        for (side in floatArrayOf(-1f, 1f)) {
            val limbRotY = side * 0.28f
            val limbPos = Vector3(side * 0.84f, 0.08f, 0.56f)
            addStonePiece(
                carriage, limbGeo,
                pos = limbPos,
                rotY = limbRotY,
                tintHex = KitColors.GOLD_HEX,
                roughness = 0.5f,
                explode = Vector3(side * 0.55f, 0.4f, 0.35f),
            )

            val tipLocal = Vector3(side * 0.65f, 0.10f, 0f).rotateRad(Vector3.Y, limbRotY)
            val pTip = Vector3(limbPos).add(tipLocal)
            carriage.add(KitStandardNode(pinMesh, solarMat).apply { position.set(pTip) })

            val dir = Vector3(pNock).sub(pTip)
            val cordLen = dir.len()
            val cordMesh = track(PolyhedronBuilder.createCylinderMesh(0.025f, 0.025f, cordLen, 6))
            carriage.add(
                KitStandardNode(cordMesh, solarMat).apply {
                    position.set(pTip).mulAdd(dir, 0.5f)
                    setFromUnitVectors(Vector3.Y, dir.nor())
                },
            )
        }

        val nockMesh = track(PolyhedronBuilder.createOctahedronMesh(0.08f))
        carriage.add(KitStandardNode(nockMesh, solarMat).apply { position.set(pNock) })

        val spearGrp = KitNode().apply {
            position.set(0f, 0.22f, 0f)
            basePos = Vector3(0f, 0.22f, 0f)
            explodeVec = Vector3(0f, 0.45f, 0.75f)
        }
        carriage.add(spearGrp)

        val shaftMesh = track(PolyhedronBuilder.createCylinderMesh(0.055f, 0.045f, 2.20f, 6))
        val shaftMat = KitStandardMat(KitColors.hexToLinear(0x5c4838), roughness = 0.75f, metalness = 0.0f)
        spearGrp.add(
            KitStandardNode(shaftMesh, shaftMat, castShadow = true).apply {
                rotX = (PI * 0.5).toFloat()
                position.set(0f, 0f, 0.38f)
            },
        )

        val spearTipMesh = track(PolyhedronBuilder.createConeMesh(0.16f, 0.56f, 4))
        spearGrp.add(
            KitStandardNode(spearTipMesh, solarMat).apply {
                rotX = (PI * 0.5).toFloat()
                rotY = (PI * 0.25).toFloat()
                position.set(0f, 0f, 1.66f)
            },
        )

        val barbMesh = track(PolyhedronBuilder.createBoxMesh(0.28f, 0.05f, 0.14f))
        for (s in floatArrayOf(-1f, 1f)) {
            spearGrp.add(
                KitStandardNode(barbMesh, solarMat).apply {
                    position.set(s * 0.14f, 0f, 1.42f)
                    rotY = s * -0.45f
                },
            )
        }

        val aimBeam = createLaserBeam(4.5f, 0xffaa22, 0xfff6d6, 0.026f).apply {
            position.set(0f, 0.22f, 1.88f)
        }
        carriage.add(aimBeam)

        turretGrp.markSubtree(laserTurret = true)

        val harpoonLight = KitLightNode(KitColors.hexToLinear(0xffaa2b), 2.4f, 7.5f).apply {
            position.set(0f, 0.55f, 1.4f)
        }
        carriage.add(harpoonLight)

        animatedLasers.add(
            AnimatedLaser(
                turretGrp = turretGrp,
                crystal = null,
                outBeams = listOf(aimBeam),
                inBeam = null,
                laserGlowMat = solarMat,
                laserLight = harpoonLight,
                rotSpeed = 8.5f,
            ),
        )
        return group
    }

    // =========================================================================
    // 10. LOSAS DE SUELO Y ESCALERAS BISELADAS
    // =========================================================================
    private fun buildFloorAndStairs(): KitNode {
        val group = KitNode()
        val platY = 1.0f

        val underGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 2.86f, d = 2.26f, h = platY - 0.18f, taperX = -0.04f, bevelV = 0.06f, bevelTop = 0.03f, bevelBot = 0.02f))
        addStonePiece(group, underGeo, pos = Vector3(0f, (platY - 0.18f) * 0.5f, -1.15f), toneShift = -0.045f, explode = Vector3(0f, -0.18f, -0.3f))

        val trimGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 2.94f, d = 2.34f, h = 0.09f, bevelV = 0.03f, bevelTop = 0.015f, bevelBot = 0.015f))
        addStonePiece(group, trimGeo, pos = Vector3(0f, platY - 0.14f, -1.15f), tintHex = KitColors.GOLD_HEX, roughness = 0.58f, explode = Vector3(0f, 0.05f, -0.3f))

        val tilePlainGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.44f, d = 1.10f, h = 0.18f, bevelV = 0.04f, bevelTop = 0.03f, bevelBot = 0.015f))
        val tileChipGeo = track(
            PolyhedronBuilder.createCarvedBlockGeo(
                w = 1.44f, d = 1.10f, h = 0.18f, bevelV = 0.04f, bevelTop = 0.03f, bevelBot = 0.015f,
                chips = listOf(PlaneSpec.fromNormalPoint(0.8f, 0.8f, -0.7f, 0.62f, 0.04f, -0.45f)),
            ),
        )
        val tileCoords = arrayOf(
            -0.74f to -1.72f,
            0.74f to -1.72f,
            -0.74f to -0.58f,
            0.74f to -0.58f,
        )
        tileCoords.forEachIndexed { idx, (tx, tz) ->
            addStonePiece(
                group,
                if (idx == 1) tileChipGeo else tilePlainGeo,
                pos = Vector3(tx, platY - 0.01f + (idx % 2) * 0.01f, tz),
                toneShift = if (idx % 2 == 0) 0.02f else -0.01f,
                explode = Vector3(kotlin.math.sign(tx) * 0.25f, 0.38f, if (tz < -1.1f) -0.45f else -0.15f),
            )
        }

        val steps = 5
        for (i in 0 until steps) {
            val hStep = platY * ((steps - i).toFloat() / steps)
            val stepGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 2.16f, d = 0.44f, h = hStep, bevelV = 0.035f, bevelTop = 0.032f, bevelBot = 0.015f))
            addStonePiece(
                group, stepGeo,
                pos = Vector3(0f, hStep * 0.5f, 0.18f + i * 0.42f),
                toneShift = -0.01f + (i % 2) * 0.02f,
                explode = Vector3(0f, 0.1f * (steps - i), 0.22f * (i + 1)),
            )
        }

        val wallAGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.36f, d = 1.15f, h = 0.88f, bevelV = 0.04f, bevelTop = 0.035f, bevelBot = 0.02f))
        val wallBGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.36f, d = 1.05f, h = 0.50f, bevelV = 0.04f, bevelTop = 0.035f, bevelBot = 0.02f))
        for (sx in floatArrayOf(-1.28f, 1.28f)) {
            val s = kotlin.math.sign(sx)
            addStonePiece(group, wallAGeo, pos = Vector3(sx, 0.44f, 0.55f), toneShift = -0.02f, explode = Vector3(s * 0.45f, 0.15f, 0.2f))
            addStonePiece(group, wallBGeo, pos = Vector3(sx, 0.25f, 1.62f), toneShift = -0.03f, explode = Vector3(s * 0.45f, 0.05f, 0.45f))
        }

        val floatGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.56f, d = 1.56f, h = 0.34f, taperX = 0.18f, bevelV = 0.06f, bevelTop = 0.035f, bevelBot = 0.04f))
        addStonePiece(group, floatGeo, pos = Vector3(2.75f, 0.72f, -0.3f), toneShift = 0.02f, explode = Vector3(0.6f, 0.35f, 0f))

        return group
    }

    // =========================================================================
    // 11. ESQUINA DE MURO EN L + VARIANTE ROTA EN RUINA
    // =========================================================================
    private fun buildWallCornerRuin(): KitNode {
        val group = KitNode()

        val cornerPostGeo = track(
            PolyhedronBuilder.createCarvedBlockGeo(
                w = 0.88f, d = 0.88f, h = 1.78f, taperX = -0.03f, bevelV = 0.065f, bevelTop = 0.05f, bevelBot = 0.02f,
                chips = listOf(PlaneSpec.fromNormalPoint(0.7f, 0.8f, 0.7f, 0.34f, 0.78f, 0.34f)),
            ),
        )
        addStonePiece(group, cornerPostGeo, pos = Vector3(-0.9f, 0.89f, -0.9f), toneShift = -0.02f, explode = Vector3(-0.25f, 0.2f, -0.25f))

        data class WingBlock(val coord: Float, val y: Float, val size: Float, val h: Float, val sh: Float, val chips: List<PlaneSpec> = emptyList())
        val wingX = listOf(
            WingBlock(0.04f, 0.24f, 0.96f, 0.48f, -0.03f),
            WingBlock(1.02f, 0.24f, 0.96f, 0.48f, -0.01f),
            WingBlock(0.16f, 0.72f, 0.92f, 0.48f, 0.01f),
            WingBlock(1.10f, 0.72f, 0.90f, 0.48f, -0.015f),
            WingBlock(0.02f, 1.20f, 0.94f, 0.48f, 0.025f, listOf(PlaneSpec.fromNormalPoint(0.8f, 0.85f, 0.3f, 0.36f, 0.14f, 0.12f))),
        )
        wingX.forEachIndexed { i, b ->
            val g = track(PolyhedronBuilder.createCarvedBlockGeo(w = b.size, d = 0.64f, h = b.h, bevelV = 0.05f, bevelTop = 0.04f, bevelBot = 0.02f, chips = b.chips))
            addStonePiece(group, g, pos = Vector3(b.coord, b.y, -0.9f), toneShift = b.sh, explode = Vector3(0.25f + i * 0.08f, b.y * 0.3f, -0.25f))
        }

        val wingZ = listOf(
            WingBlock(0.04f, 0.24f, 0.96f, 0.48f, -0.02f),
            WingBlock(1.02f, 0.22f, 0.92f, 0.44f, -0.04f, listOf(PlaneSpec.fromNormalPoint(0.3f, 0.85f, 0.8f, 0.14f, 0.12f, 0.36f))),
            WingBlock(0.12f, 0.72f, 0.88f, 0.48f, 0.02f, listOf(PlaneSpec.fromNormalPoint(0.4f, 0.9f, 0.75f, 0.16f, 0.14f, 0.30f))),
        )
        wingZ.forEachIndexed { i, b ->
            val g = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.64f, d = b.size, h = b.h, bevelV = 0.05f, bevelTop = 0.04f, bevelBot = 0.02f, chips = b.chips))
            addStonePiece(group, g, pos = Vector3(-0.9f, b.y, b.coord), toneShift = b.sh, explode = Vector3(-0.25f, b.y * 0.3f, 0.25f + i * 0.12f))
        }

        val rub1Geo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.56f, d = 0.48f, h = 0.34f, bevelV = 0.06f, bevelTop = 0.05f, bevelBot = 0.02f))
        addStonePiece(group, rub1Geo, pos = Vector3(-0.55f, 0.16f, 1.85f), rotX = 0.12f, rotY = 0.45f, rotZ = -0.08f, toneShift = 0.01f, explode = Vector3(0.1f, 0.1f, 0.55f))
        val rub2Geo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.42f, d = 0.38f, h = 0.28f, bevelV = 0.05f, bevelTop = 0.05f, bevelBot = 0.02f))
        addStonePiece(group, rub2Geo, pos = Vector3(-1.42f, 0.14f, 1.72f), rotX = -0.1f, rotY = -0.5f, rotZ = 0.15f, toneShift = -0.02f, explode = Vector3(-0.35f, 0.1f, 0.5f))

        return group
    }

    // =========================================================================
    // 12. PROPS DE DESIERTO (ROCAS + CACTUS SAGUARO/BARRIL + ÁRBOL SECO)
    // =========================================================================
    private fun makeBoulder(rx: Float, ry: Float, rz: Float, seed: Float): CarvedGeometry {
        val planes = ArrayList<PlaneSpec>(13)
        planes.add(PlaneSpec.fromNormalD(0f, -1f, 0f, ry * 0.45f))
        val dirs = arrayOf(
            floatArrayOf(1f, 0.2f, 0f), floatArrayOf(-1f, 0.25f, 0f), floatArrayOf(0f, 0.2f, 1f), floatArrayOf(0f, 0.22f, -1f),
            floatArrayOf(0.7f, 0.6f, 0.7f), floatArrayOf(-0.7f, 0.65f, 0.7f), floatArrayOf(0.7f, 0.55f, -0.7f), floatArrayOf(-0.7f, 0.7f, -0.7f),
            floatArrayOf(0.2f, 1f, -0.15f), floatArrayOf(-0.3f, 0.9f, 0.35f), floatArrayOf(0.6f, -0.1f, 0.8f), floatArrayOf(-0.8f, -0.1f, -0.5f),
        )
        dirs.forEachIndexed { idx, d ->
            val jitter = 0.82f + ((sin(seed * 19.3f + idx * 7.1f) * 0.5f + 0.5f) * 0.34f)
            val n = Vector3(d[0], d[1], d[2]).nor()
            val dist = kotlin.math.sqrt(n.x * rx * n.x * rx + n.y * ry * n.y * ry + n.z * rz * n.z * rz) * jitter
            planes.add(PlaneSpec(n, dist))
        }
        return track(PolyhedronBuilder.createPolyhedronFromPlanes(planes))
    }

    private fun buildRockCluster(): KitNode {
        val group = KitNode()
        val specs = arrayOf(
            floatArrayOf(0f, 0f, 0.95f, 0.7f, 0.82f, 1.3f),
            floatArrayOf(1.25f, 0.5f, 0.55f, 0.42f, 0.5f, 4.1f),
            floatArrayOf(-0.9f, -0.7f, 0.4f, 0.3f, 0.36f, 7.3f),
            floatArrayOf(0.4f, -1.2f, 0.28f, 0.2f, 0.26f, 2.2f),
        )
        for ((i, sp) in specs.withIndex()) {
            val geo = makeBoulder(sp[2], sp[3], sp[4], sp[5])
            addStonePiece(group, geo, pos = Vector3(sp[0], sp[3] * 0.42f, sp[1]), tintHex = KitColors.ROCK_HEX, toneShift = (i - 1) * 0.025f, rotY = sp[5])
        }
        return group
    }

    private fun buildCactusSet(): KitNode {
        val group = KitNode()
        val cactusMat = KitStandardMat(KitColors.hexToLinear(KitColors.CACTUS_HEX), roughness = 0.86f, metalness = 0.0f)
        val trunkMesh = track(PolyhedronBuilder.createFlutedCylinderMesh(0.24f, 0.21f, 2.04f, 8))
        val capMesh = track(PolyhedronBuilder.createFlutedCapMesh(0.24f, 8))
        val arm1Mesh = track(PolyhedronBuilder.createFlutedArmMesh(1f, 0.42f, 0.62f, 0.175f, 8))
        val arm2Mesh = track(PolyhedronBuilder.createFlutedArmMesh(-1f, 0.34f, 0.50f, 0.175f, 8))
        val saguaro = KitNode()
        saguaro.add(KitStandardNode(trunkMesh, cactusMat, castShadow = true).apply { position.y = 1.02f })
        saguaro.add(KitStandardNode(capMesh, cactusMat, castShadow = true).apply { position.y = 2.04f })
        saguaro.add(KitStandardNode(arm1Mesh, cactusMat, castShadow = true).apply { position.set(0f, 1.05f, 0f) })
        saguaro.add(KitStandardNode(arm2Mesh, cactusMat, castShadow = true).apply { position.set(0f, 1.32f, 0f) })
        group.add(saguaro)
        val bMesh = track(PolyhedronBuilder.createBarrelCactusMesh(0.3f, 9))
        group.add(KitStandardNode(bMesh, cactusMat, castShadow = true).apply { position.set(1.1f, 0.2f, 0.5f) })
        val bMesh2 = track(PolyhedronBuilder.createBarrelCactusMesh(0.2f, 9))
        group.add(KitStandardNode(bMesh2, cactusMat, castShadow = true).apply { position.set(-0.9f, 0.13f, 0.8f) })
        return group
    }

    private fun buildDesertProps(): KitNode {
        val group = KitNode()

        addStonePiece(group, makeBoulder(1.18f, 0.88f, 0.96f, 1.2f), pos = Vector3(-1.85f, 0.36f, -0.35f), tintHex = KitColors.ROCK_HEX, toneShift = -0.02f, explode = Vector3(-0.5f, 0.15f, 0f))
        addStonePiece(group, makeBoulder(0.68f, 0.52f, 0.62f, 3.7f), pos = Vector3(-1.05f, 0.20f, 0.55f), tintHex = KitColors.ROCK_HEX, toneShift = 0.03f, explode = Vector3(-0.3f, 0.1f, 0.3f))
        addStonePiece(group, makeBoulder(0.45f, 0.34f, 0.42f, 6.4f), pos = Vector3(-2.45f, 0.14f, 0.62f), tintHex = KitColors.ROCK_HEX, toneShift = -0.05f, explode = Vector3(-0.7f, 0.05f, 0.3f))

        val cactusMat = KitStandardMat(KitColors.hexToLinear(KitColors.CACTUS_HEX), roughness = 0.86f, metalness = 0.0f)
        val flowerMat = KitStandardMat(KitColors.hexToLinear(0xe84a8a), roughness = 0.55f, metalness = 0.0f)

        val saguaro = KitNode().apply {
            position.set(0.35f, 0f, -0.15f)
            basePos = Vector3(position)
            explodeVec = Vector3(0.1f, 0.25f, 0f)
        }
        group.add(saguaro)

        val trunkMesh = track(PolyhedronBuilder.createFlutedCylinderMesh(0.24f, 0.21f, 2.04f, 8))
        saguaro.add(KitStandardNode(trunkMesh, cactusMat, castShadow = true).apply { position.y = 1.02f })
        val capMesh = track(PolyhedronBuilder.createFlutedCapMesh(0.24f, 8))
        saguaro.add(KitStandardNode(capMesh, cactusMat, castShadow = true).apply { position.y = 2.04f })

        val arm1Mesh = track(PolyhedronBuilder.createFlutedArmMesh(1f, 0.42f, 0.62f, 0.175f, 8))
        saguaro.add(KitStandardNode(arm1Mesh, cactusMat, castShadow = true).apply { position.set(0f, 1.05f, 0f) })
        val arm2Mesh = track(PolyhedronBuilder.createFlutedArmMesh(-1f, 0.34f, 0.50f, 0.175f, 8))
        saguaro.add(KitStandardNode(arm2Mesh, cactusMat, castShadow = true).apply { position.set(0f, 1.32f, 0f) })

        val barrels = arrayOf(
            Triple(0.95f, 0.78f, 0.34f),
            Triple(0.48f, 0.96f, 0.23f),
        )
        for ((bx, bz, br) in barrels) {
            val bMesh = track(PolyhedronBuilder.createBarrelCactusMesh(br, 9))
            group.add(KitStandardNode(bMesh, cactusMat, castShadow = true).apply { position.set(bx, br * 0.65f, bz) })
            val flMesh = track(PolyhedronBuilder.createDodecahedronMesh(br * 0.28f))
            group.add(
                KitStandardNode(flMesh, flowerMat, castShadow = true).apply {
                    scale.set(1.15f, 0.75f, 1.15f)
                    position.set(bx, br * (0.65f + 0.86f) + br * 0.08f, bz)
                },
            )
        }

        val treeMat = KitStandardMat(KitColors.hexToLinear(KitColors.WOOD_HEX), roughness = 0.92f, metalness = 0.0f)
        val tree = KitNode().apply {
            position.set(2.15f, 0f, -0.45f)
            basePos = Vector3(position)
            explodeVec = Vector3(0.55f, 0.2f, 0f)
        }
        group.add(tree)

        fun addConnectedBranch(pStart: Vector3, pEnd: Vector3, rBot: Float, rTop: Float, embedStart: Boolean = true) {
            val v0 = Vector3(pStart)
            val dirNorm = Vector3(pEnd).sub(v0).nor()
            if (embedStart) v0.mulAdd(dirNorm, -rBot * 0.55f)
            val fullDir = Vector3(pEnd).sub(v0)
            val mesh = track(PolyhedronBuilder.createCylinderMesh(rTop, rBot, fullDir.len(), 6))
            tree.add(
                KitStandardNode(mesh, treeMat, castShadow = true).apply {
                    position.set(v0).mulAdd(fullDir, 0.5f)
                    setFromUnitVectors(Vector3.Y, dirNorm)
                },
            )
        }

        addConnectedBranch(Vector3(0f, 0f, 0f), Vector3(0.08f, 0.95f, 0.04f), 0.25f, 0.16f, embedStart = false)
        addConnectedBranch(Vector3(0.08f, 0.95f, 0.04f), Vector3(0.22f, 1.72f, 0.10f), 0.155f, 0.115f)
        addConnectedBranch(Vector3(0.22f, 1.72f, 0.10f), Vector3(0.72f, 2.28f, 0.22f), 0.105f, 0.062f)
        addConnectedBranch(Vector3(0.72f, 2.28f, 0.22f), Vector3(1.12f, 2.66f, 0.14f), 0.058f, 0.022f)
        addConnectedBranch(Vector3(0.72f, 2.28f, 0.22f), Vector3(0.64f, 2.74f, 0.56f), 0.052f, 0.020f)
        addConnectedBranch(Vector3(0.08f, 0.95f, 0.04f), Vector3(-0.36f, 1.62f, -0.14f), 0.125f, 0.075f)
        addConnectedBranch(Vector3(-0.36f, 1.62f, -0.14f), Vector3(-0.84f, 2.18f, -0.32f), 0.070f, 0.026f)
        addConnectedBranch(Vector3(-0.36f, 1.62f, -0.14f), Vector3(-0.22f, 2.16f, -0.52f), 0.055f, 0.022f)
        addConnectedBranch(Vector3(0.22f, 1.72f, 0.10f), Vector3(0.08f, 2.34f, -0.44f), 0.090f, 0.030f)

        return group
    }

    // =========================================================================
    // A. PILAR DE 3 PIEZAS
    // =========================================================================
    /** Hovering stone training sentinel used to test attacks, lock-on and dodges. */
    fun buildSentinelRig(): SentinelRig {
        val root = KitNode()

        val baseGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.62f, h = 0.16f, taper = -0.1f, bevelTop = 0.03f, bevelBot = 0.02f))
        addStonePiece(root, baseGeo, pos = Vector3(0f, 0.08f, 0f), tintHex = KitColors.DARK_STONE_HEX)
        val rimGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.5f, h = 0.06f, bevelTop = 0.02f, bevelBot = 0.015f))
        addStonePiece(root, rimGeo, pos = Vector3(0f, 0.19f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f)

        val bodyGrp = KitNode().apply { position.set(0f, 0.15f, 0f) }
        root.add(bodyGrp)

        val glowMat = createGlowMat(0xff5a22, 2.0f)

        val coreGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.62f, d = 0.46f, h = 0.5f, taperX = -0.1f, bevelV = 0.05f, bevelTop = 0.03f, bevelBot = 0.03f))
        addStonePiece(bodyGrp, coreGeo, pos = Vector3(0f, 0.55f, 0f), tintHex = KitColors.DARK_STONE_HEX)
        val torsoGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.95f, d = 0.6f, h = 0.85f, taperX = -0.12f, bevelV = 0.06f, bevelTop = 0.04f, bevelBot = 0.03f))
        addStonePiece(bodyGrp, torsoGeo, pos = Vector3(0f, 1.25f, 0f), toneShift = -0.01f)
        val beltGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.0f, d = 0.64f, h = 0.1f, bevelV = 0.02f, bevelTop = 0.015f, bevelBot = 0.015f))
        addStonePiece(bodyGrp, beltGeo, pos = Vector3(0f, 0.86f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f)

        val runeMesh = track(PolyhedronBuilder.createBoxMesh(0.28f, 0.28f, 0.04f))
        bodyGrp.add(KitStandardNode(runeMesh, glowMat).apply { position.set(0f, 1.3f, 0.31f); rotZ = (PI * 0.25).toFloat() })

        val shoulderGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.38f, d = 0.44f, h = 0.3f, bevelV = 0.04f, bevelTop = 0.03f, bevelBot = 0.02f))
        val armGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.26f, d = 0.26f, h = 0.9f, taperX = -0.1f, bevelV = 0.03f, bevelTop = 0.03f, bevelBot = 0.02f))
        val fistGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.34f, d = 0.34f, h = 0.34f, bevelV = 0.04f, bevelTop = 0.04f, bevelBot = 0.04f))
        for (sx in floatArrayOf(-1f, 1f)) {
            addStonePiece(bodyGrp, shoulderGeo, pos = Vector3(sx * 0.68f, 1.6f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f)
            addStonePiece(bodyGrp, armGeo, pos = Vector3(sx * 0.74f, 0.98f, 0f), tintHex = KitColors.DARK_STONE_HEX)
            addStonePiece(bodyGrp, fistGeo, pos = Vector3(sx * 0.74f, 0.32f, 0.04f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f)
        }

        val collarGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.3f, h = 0.1f, bevelTop = 0.02f, bevelBot = 0.02f))
        addStonePiece(bodyGrp, collarGeo, pos = Vector3(0f, 1.72f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f)

        val crystalMesh = track(PolyhedronBuilder.createOctahedronMesh(0.28f))
        val crystal = KitStandardNode(crystalMesh, glowMat).apply {
            position.set(0f, 2.08f, 0f)
            scale.set(0.9f, 1.35f, 0.9f)
        }
        bodyGrp.add(crystal)

        val ringMesh = track(PolyhedronBuilder.createTorusMesh(0.98f, 0.05f, 6, 16))
        val ringMat = KitStandardMat(KitColors.hexToLinear(KitColors.GOLD_HEX), roughness = 0.45f, metalness = 0.4f)
        val ring = KitStandardNode(ringMesh, ringMat).apply {
            position.set(0f, 1.2f, 0f)
            rotX = (PI * 0.5).toFloat()
        }
        bodyGrp.add(ring)

        val light = KitLightNode(KitColors.hexToLinear(0xff5a22), 1.6f, 5.0f).apply { position.set(0f, 1.9f, 0.5f) }
        bodyGrp.add(light)

        val shellMat = KitStandardMat(KitColors.hexToLinear(0xa8e6ff), KitColors.hexToLinear(0x6fd6ff), 1.2f, 0.2f, 0.1f, opacity = 0.2f)
        val shell = KitStandardNode(track(PolyhedronBuilder.createIcosahedronMesh(1f, 0)), shellMat).apply {
            position.set(0f, 1.15f, 0f)
            visible = false
        }
        bodyGrp.add(shell)

        root.setCollidableSubtree(false)
        return SentinelRig(root, bodyGrp, crystal, ring, glowMat, light, shell, shellMat)
    }

    private fun buildSmallPillar(): KitNode {
        val group = KitNode()

        val baseGeo = track(
            PolyhedronBuilder.createCarvedBlockGeo(
                w = 1.56f, d = 1.56f, h = 0.34f,
                taperX = -0.05f, bevelV = 0.08f, bevelTop = 0.055f, bevelBot = 0.02f,
                chips = listOf(PlaneSpec.fromNormalPoint(1f, 0.7f, 1f, 0.68f, 0.08f, 0.68f)),
            ),
        )
        addStonePiece(group, baseGeo, pos = Vector3(0f, 0.17f, 0f), toneShift = -0.03f, explode = Vector3(0f, -0.15f, 0f))

        val slopeN = Vector3(0.08f, 1.0f, -0.05f).nor()

        val lowerGeo = track(
            PolyhedronBuilder.createCarvedBlockGeo(
                w = 1.16f, d = 1.14f, h = 0.86f,
                taperX = -0.03f, bevelV = 0.075f, bevelTop = 0.035f, bevelBot = 0.03f,
                topNormal = slopeN,
                jointPlane = PlaneSpec(Vector3(slopeN), 0.43f),
            ),
        )
        addStonePiece(group, lowerGeo, pos = Vector3(0f, 0.34f + 0.43f, 0f), toneShift = 0.0f, explode = Vector3(0f, 0.18f, 0f))

        val negSlope = Vector3(slopeN).scl(-1f)
        val upperGeo = track(
            PolyhedronBuilder.createCarvedBlockGeo(
                w = 1.12f, d = 1.08f, h = 0.88f,
                taperX = -0.06f, bevelV = 0.085f, bevelTop = 0.075f, bevelBot = 0.03f,
                bottomNormal = negSlope,
                topNormal = Vector3(-0.04f, 1.0f, 0.03f),
                chips = listOf(PlaneSpec.fromNormalPoint(0.75f, 0.9f, 0.65f, 0.42f, 0.32f, 0.40f)),
                jointPlane = PlaneSpec(Vector3(negSlope), 0.44f),
            ),
        )
        addStonePiece(
            group, upperGeo,
            pos = Vector3(0.01f, 0.34f + 0.86f + 0.44f, -0.01f),
            toneShift = 0.025f,
            explode = Vector3(0f, 0.72f, 0f),
        )

        return group
    }

    // =========================================================================
    // B. PILAR CON CAPITEL
    // =========================================================================
    private fun buildCapitalPillar(): KitNode {
        val group = KitNode()

        val plBase = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.85f, d = 1.85f, h = 0.32f, taperX = -0.05f, bevelV = 0.08f, bevelTop = 0.05f))
        addStonePiece(group, plBase, pos = Vector3(0f, 0.16f, 0f), toneShift = -0.04f, explode = Vector3(0f, -0.25f, 0f))

        val plMid = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.48f, d = 1.48f, h = 0.28f, taperX = -0.08f, bevelV = 0.06f, bevelTop = 0.045f))
        addStonePiece(group, plMid, pos = Vector3(0f, 0.46f, 0f), toneShift = -0.02f, explode = Vector3(0f, -0.08f, 0f))

        val shaftHeights = floatArrayOf(0.88f, 0.84f, 0.78f)
        var curY = 0.60f
        shaftHeights.forEachIndexed { idx, sh ->
            val w = 1.08f - idx * 0.03f
            val chips = if (idx == 1) {
                listOf(PlaneSpec.fromNormalPoint(-0.8f, 0.6f, 0.8f, -w * 0.42f, sh * 0.35f, w * 0.42f))
            } else {
                emptyList()
            }
            val sGeo = track(
                PolyhedronBuilder.createCarvedBlockGeo(
                    w = w, d = w, h = sh,
                    taperX = -0.02f, bevelV = 0.065f, bevelTop = 0.032f, bevelBot = 0.032f,
                    chips = chips,
                ),
            )
            addStonePiece(
                group, sGeo,
                pos = Vector3(0f, curY + sh * 0.5f, 0f),
                toneShift = (idx - 1) * 0.018f,
                explode = Vector3(0f, 0.12f + idx * 0.26f, 0f),
            )
            curY += sh
        }

        val trimGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.14f, d = 1.14f, h = 0.18f, bevelV = 0.04f, bevelTop = 0.028f, bevelBot = 0.028f))
        addStonePiece(group, trimGeo, pos = Vector3(0f, curY + 0.09f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.65f, explode = Vector3(0f, 0.92f, 0f))
        curY += 0.18f

        val echinusGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.44f, d = 1.44f, h = 0.36f, taperX = 0.16f, bevelV = 0.065f, bevelTop = 0.04f, bevelBot = 0.04f))
        addStonePiece(group, echinusGeo, pos = Vector3(0f, curY + 0.18f, 0f), toneShift = 0.02f, explode = Vector3(0f, 1.18f, 0f))
        curY += 0.36f

        val abacusGeo = track(
            PolyhedronBuilder.createCarvedBlockGeo(
                w = 1.88f, d = 1.88f, h = 0.34f,
                taperX = 0.03f, bevelV = 0.08f, bevelTop = 0.055f, bevelBot = 0.035f,
                chips = listOf(PlaneSpec.fromNormalPoint(0.85f, 0.7f, -0.7f, 0.80f, 0.08f, -0.78f)),
            ),
        )
        addStonePiece(group, abacusGeo, pos = Vector3(0f, curY + 0.17f, 0f), toneShift = 0.035f, explode = Vector3(0f, 1.52f, 0f))

        return group
    }

    // =========================================================================
    // C. ARCO DE PIEDRA
    // =========================================================================
    private fun buildStoneArch(): KitNode {
        val group = KitNode()
        val spanHalf = 2.02f
        val springY = 2.65f

        for (side in floatArrayOf(-1f, 1f)) {
            val x = side * spanHalf
            val bGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.24f, d = 1.22f, h = 0.34f, taperX = -0.05f, bevelV = 0.06f, bevelTop = 0.045f))
            addStonePiece(group, bGeo, pos = Vector3(x, 0.17f, 0f), toneShift = -0.03f, explode = Vector3(side * 0.35f, -0.15f, 0f))

            val s1 = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.94f, d = 0.94f, h = 1.02f, bevelV = 0.055f, bevelTop = 0.03f, bevelBot = 0.03f))
            addStonePiece(group, s1, pos = Vector3(x, 0.34f + 0.51f, 0f), toneShift = -0.01f, explode = Vector3(side * 0.35f, 0.08f, 0f))

            val s2 = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.92f, d = 0.92f, h = 0.88f, bevelV = 0.055f, bevelTop = 0.03f, bevelBot = 0.03f))
            addStonePiece(group, s2, pos = Vector3(x, 1.36f + 0.44f, 0f), toneShift = 0.01f, explode = Vector3(side * 0.35f, 0.32f, 0f))

            val trim = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.02f, d = 1.02f, h = 0.15f, bevelV = 0.035f, bevelTop = 0.022f, bevelBot = 0.022f))
            addStonePiece(group, trim, pos = Vector3(x, 2.24f + 0.075f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.65f, explode = Vector3(side * 0.35f, 0.55f, 0f))

            val imp = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.18f, d = 1.16f, h = 0.26f, taperX = 0.08f, bevelV = 0.05f, bevelTop = 0.035f, bevelBot = 0.03f))
            addStonePiece(group, imp, pos = Vector3(x, 2.39f + 0.13f, 0f), toneShift = 0.025f, explode = Vector3(side * 0.35f, 0.78f, 0f))
        }

        val numVoussoirs = 9
        val spanAngle = (PI / numVoussoirs).toFloat()
        val innerR = 1.62f
        val outerR = 2.34f
        val midR = (innerR + outerR) * 0.5f

        for (i in 0 until numVoussoirs) {
            val isKeystone = i == numVoussoirs / 2
            val ang = (i + 0.5f) * spanAngle
            val cx = cos(ang) * midR
            val cy = springY + sin(ang) * midR

            val vGeo = track(
                PolyhedronBuilder.createArchVoussoirGeo(
                    innerR = if (isKeystone) innerR - 0.05f else innerR,
                    outerR = if (isKeystone) outerR + 0.16f else outerR,
                    thickness = if (isKeystone) 0.96f else 0.84f,
                    spanAngle = spanAngle,
                    bevel = 0.038f,
                    seamGap = 0.004f,
                ),
            )
            val expR = if (isKeystone) 1.25f else 0.9f
            addStonePiece(
                group, vGeo,
                pos = Vector3(cx, cy, 0f),
                rotZ = ang - (PI * 0.5).toFloat(),
                toneShift = if (isKeystone) 0.045f else if (i % 2 == 0) -0.015f else 0.015f,
                explode = Vector3(cos(ang) * expR, sin(ang) * expR + 0.55f, 0f),
            )
        }

        return group
    }

    // =========================================================================
    // D. MURO MODULAR
    // =========================================================================
    private fun createWallSegmentModule(
        w: Float = 0.96f,
        d: Float = 0.62f,
        h: Float = 0.44f,
        chips: List<PlaneSpec> = emptyList(),
    ): CarvedGeometry = track(
        PolyhedronBuilder.createCarvedBlockGeo(
            w = w, d = d, h = h,
            taperX = -0.03f, bevelV = 0.055f, bevelTop = 0.045f, bevelBot = 0.025f,
            chips = chips,
        ),
    )

    private fun buildModularWall(): KitNode {
        val group = KitNode()

        val row1X = floatArrayOf(-1.48f, -0.50f, 0.48f, 1.46f)
        val row1W = floatArrayOf(0.96f, 0.98f, 0.96f, 0.98f)
        val row1S = floatArrayOf(-0.03f, -0.01f, -0.02f, 0.00f)
        for (i in 0 until 4) {
            val g = createWallSegmentModule(w = row1W[i], d = 0.66f, h = 0.44f)
            addStonePiece(group, g, pos = Vector3(row1X[i], 0.22f, 0f), toneShift = row1S[i], explode = Vector3((i - 1.5f) * 0.22f, 0f, 0f))
        }

        val row2X = floatArrayOf(-0.96f, 0.00f, 0.98f)
        val row2W = floatArrayOf(0.94f, 0.96f, 0.98f)
        val row2S = floatArrayOf(0.01f, -0.015f, 0.02f)
        for (i in 0 until 3) {
            val chips = if (i == 0) listOf(PlaneSpec.fromNormalPoint(-0.8f, 0.85f, 0.35f, -0.34f, 0.12f, 0.14f)) else emptyList()
            val g = createWallSegmentModule(w = row2W[i], d = 0.62f, h = 0.44f, chips = chips)
            addStonePiece(group, g, pos = Vector3(row2X[i], 0.66f, 0f), toneShift = row2S[i], explode = Vector3((i - 1f) * 0.22f, 0.32f, 0f))
        }

        val midChipGeo = createWallSegmentModule(
            w = 0.92f, d = 0.58f, h = 0.46f,
            chips = listOf(
                PlaneSpec.fromNormalPoint(-0.75f, 0.9f, 0.45f, -0.26f, 0.10f, 0.12f),
                PlaneSpec.fromNormalPoint(-0.45f, 0.85f, -0.5f, -0.20f, 0.14f, -0.14f),
            ),
        )
        addStonePiece(group, midChipGeo, pos = Vector3(0.46f, 1.11f, 0f), toneShift = 0.025f, explode = Vector3(0.12f, 0.66f, 0f))

        val highCapGeo = createWallSegmentModule(
            w = 0.94f, d = 0.60f, h = 0.54f,
            chips = listOf(PlaneSpec.fromNormalPoint(-0.6f, 0.9f, 0.5f, -0.32f, 0.16f, 0.18f)),
        )
        addStonePiece(group, highCapGeo, pos = Vector3(1.42f, 1.15f, 0f), toneShift = 0.035f, explode = Vector3(0.36f, 0.72f, 0f))

        val endPostGeo = track(
            PolyhedronBuilder.createCarvedBlockGeo(
                w = 0.76f, d = 0.76f, h = 1.72f,
                taperX = -0.025f, bevelV = 0.06f, bevelTop = 0.05f, bevelBot = 0.025f,
            ),
        )
        addStonePiece(group, endPostGeo, pos = Vector3(2.28f, 0.86f, 0f), toneShift = -0.015f, explode = Vector3(0.75f, 0.22f, 0f))

        return group
    }

    // =========================================================================
    // E. CAJA RÚNICA
    // =========================================================================
    private fun buildRunicCrate(registerAnim: Boolean): Pair<KitNode, KitStandardMat> {
        val group = KitNode()
        val size = 1.12f

        val blockGeo = track(
            PolyhedronBuilder.createCarvedBlockGeo(
                w = size, d = size, h = size,
                taperX = -0.02f, bevelV = 0.085f, bevelTop = 0.075f, bevelBot = 0.055f,
                chips = listOf(
                    PlaneSpec.fromNormalPoint(0.75f, 0.85f, 0.65f, 0.44f, 0.44f, 0.44f),
                    PlaneSpec.fromNormalPoint(-0.8f, 0.6f, -0.7f, -0.46f, 0.42f, -0.45f),
                ),
            ),
        )
        addStonePiece(group, blockGeo, pos = Vector3(0f, size * 0.5f, 0f), toneShift = -0.01f, explode = Vector3(0f, 0.25f, 0f))

        val runeMat = createGlowMat(0x36efff, 1.55f)
        val runeGrp = KitNode().apply {
            basePos = Vector3(0f, 0f, 0f)
            explodeVec = Vector3(0f, 0.55f, 0f)
        }
        val half = size * 0.5f + 0.006f
        val barMesh = track(PolyhedronBuilder.createBoxMesh(0.06f, 0.44f, 0.02f))
        val diaMesh = track(PolyhedronBuilder.createBoxMesh(0.18f, 0.18f, 0.024f))

        for (i in 0 until 4) {
            val face = KitNode().apply { rotY = i * (PI * 0.5).toFloat() }
            face.add(KitStandardNode(barMesh, runeMat).apply { position.set(0f, size * 0.5f, half) })
            face.add(
                KitStandardNode(diaMesh, runeMat).apply {
                    rotZ = (PI * 0.25).toFloat()
                    position.set(0f, size * 0.5f, half + 0.002f)
                },
            )
            runeGrp.add(face)
        }

        val topRingMesh = track(PolyhedronBuilder.createBoxMesh(0.32f, 0.02f, 0.32f))
        runeGrp.add(
            KitStandardNode(topRingMesh, runeMat).apply {
                rotY = (PI * 0.25).toFloat()
                position.set(0f, size + 0.006f, 0f)
            },
        )

        val topInnerMesh = track(PolyhedronBuilder.createBoxMesh(0.20f, 0.024f, 0.20f))
        val topInnerMat = KitStandardMat(KitColors.hexToLinear(KitColors.BASE_STONE_HEX), roughness = 0.88f, metalness = 0f)
        runeGrp.add(
            KitStandardNode(topInnerMesh, topInnerMat).apply {
                rotY = (PI * 0.25).toFloat()
                position.set(0f, size + 0.008f, 0f)
            },
        )

        group.add(runeGrp)

        if (registerAnim) {
            val glowLight = KitLightNode(KitColors.hexToLinear(0x36efff), 1.1f, 4.2f).apply {
                position.set(0f, size * 0.65f, 0f)
            }
            group.add(glowLight)
            animatedCrates.add(AnimatedCrate(runeMat, glowLight))
        }

        return group to runeMat
    }

    // =========================================================================
    // F. PLATAFORMA ELEVABLE LEVITANTE
    // =========================================================================
    private fun buildLiftPlatform(): KitNode {
        val group = KitNode()

        val socketGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.62f, h = 0.14f, taper = -0.05f, bevelTop = 0.035f, bevelBot = 0.015f))
        addStonePiece(group, socketGeo, pos = Vector3(0f, 0.07f, 0f), toneShift = -0.05f, explode = Vector3(0f, -0.22f, 0f))

        val socketGlowMat = createGlowMat(0x36efff, 1.5f)
        val socketSealMesh = track(PolyhedronBuilder.createCylinderMesh(0.68f, 0.68f, 0.025f, 8))
        group.add(
            KitStandardNode(socketSealMesh, socketGlowMat).apply {
                position.set(0f, 0.145f, 0f)
                rotY = (PI / 8.0).toFloat()
            },
        )

        val movingGrp = KitNode()
        val baseY = 0.22f
        movingGrp.position.y = baseY
        group.add(movingGrp)

        val slabGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.44f, h = 0.26f, taper = 0.04f, bevelTop = 0.035f, bevelBot = 0.045f))
        addStonePiece(movingGrp, slabGeo, pos = Vector3(0f, 0.13f, 0f), toneShift = 0.0f, explode = Vector3(0f, 0.35f, 0f))

        val trimGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.48f, h = 0.07f, bevelTop = 0.018f, bevelBot = 0.018f))
        addStonePiece(movingGrp, trimGeo, pos = Vector3(0f, 0.14f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.62f, explode = Vector3(0f, 0.45f, 0f))

        val qSize = 0.86f
        val qOffset = 0.51f
        val qGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = qSize, d = qSize, h = 0.08f, bevelV = 0.045f, bevelTop = 0.024f, bevelBot = 0.01f))
        for (sx in floatArrayOf(-1f, 1f)) {
            for (sz in floatArrayOf(-1f, 1f)) {
                addStonePiece(
                    movingGrp, qGeo,
                    pos = Vector3(sx * qOffset, 0.28f, sz * qOffset),
                    toneShift = 0.025f,
                    explode = Vector3(sx * 0.28f, 0.72f, sz * 0.28f),
                )
            }
        }

        val slabGlowMat = createGlowMat(0x36efff, 1.8f)
        val cross1Mesh = track(PolyhedronBuilder.createBoxMesh(2.12f, 0.03f, 0.09f))
        movingGrp.add(KitStandardNode(cross1Mesh, slabGlowMat).apply { position.set(0f, 0.275f, 0f) })
        val cross2Mesh = track(PolyhedronBuilder.createBoxMesh(0.09f, 0.03f, 2.12f))
        movingGrp.add(KitStandardNode(cross2Mesh, slabGlowMat).apply { position.set(0f, 0.275f, 0f) })

        val coreFrameGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.38f, h = 0.07f, bevelTop = 0.02f, bevelBot = 0.01f))
        addStonePiece(movingGrp, coreFrameGeo, pos = Vector3(0f, 0.295f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.6f, explode = Vector3(0f, 0.92f, 0f))

        val coreCrystalMesh = track(PolyhedronBuilder.createCylinderMesh(0.24f, 0.24f, 0.05f, 8))
        movingGrp.add(
            KitStandardNode(coreCrystalMesh, slabGlowMat).apply {
                position.set(0f, 0.32f, 0f)
                rotY = (PI / 8.0).toFloat()
            },
        )

        val underSealMesh = track(PolyhedronBuilder.createCylinderMesh(0.56f, 0.42f, 0.03f, 8))
        movingGrp.add(
            KitStandardNode(underSealMesh, slabGlowMat).apply {
                position.set(0f, -0.01f, 0f)
                rotY = (PI / 8.0).toFloat()
            },
        )

        val liftLight = KitLightNode(KitColors.hexToLinear(0x36efff), 2.1f, 6.0f).apply {
            position.set(0f, -0.25f, 0f)
        }
        movingGrp.add(liftLight)

        animatedPlatforms.add(
            AnimatedPlatform(
                movingGrp = movingGrp,
                baseY = baseY,
                liftHeight = 1.35f,
                slabGlowMat = slabGlowMat,
                socketGlowMat = socketGlowMat,
                liftLight = liftLight,
            ),
        )

        return group
    }

    // =========================================================================
    // G. PLACA DE PRESIÓN
    // =========================================================================
    private fun buildPressurePlate(): KitNode {
        val group = KitNode()

        val frameOffset = 0.86f
        val barLen = 1.98f
        val barThick = 0.34f
        data class FrameSpec(val pos: Vector3, val w: Float, val d: Float, val exp: Vector3)
        val frameSpecs = listOf(
            FrameSpec(Vector3(0f, 0.11f, frameOffset), barLen, barThick, Vector3(0f, 0.05f, 0.32f)),
            FrameSpec(Vector3(0f, 0.11f, -frameOffset), barLen, barThick, Vector3(0f, 0.05f, -0.32f)),
            FrameSpec(Vector3(frameOffset, 0.11f, 0f), barThick, barLen - barThick * 2f, Vector3(0.32f, 0.05f, 0f)),
            FrameSpec(Vector3(-frameOffset, 0.11f, 0f), barThick, barLen - barThick * 2f, Vector3(-0.32f, 0.05f, 0f)),
        )
        frameSpecs.forEachIndexed { idx, f ->
            val fGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = f.w, d = f.d, h = 0.22f, bevelV = 0.04f, bevelTop = 0.035f, bevelBot = 0.015f))
            addStonePiece(group, fGeo, pos = f.pos, toneShift = if (idx % 2 == 0) -0.04f else -0.025f, explode = f.exp)
        }

        val plateGlowMat = createGlowMat(0x36efff, 1.6f)
        val grooveMesh = track(PolyhedronBuilder.createBoxMesh(1.36f, 0.03f, 1.36f))
        group.add(KitStandardNode(grooveMesh, plateGlowMat).apply { position.set(0f, 0.04f, 0f) })

        val slabGrp = KitNode().apply { position.y = 0.14f }
        group.add(slabGrp)

        val padGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.24f, d = 1.24f, h = 0.16f, bevelV = 0.05f, bevelTop = 0.03f, bevelBot = 0.015f))
        addStonePiece(slabGrp, padGeo, pos = Vector3(0f, 0.08f, 0f), toneShift = 0.02f, explode = Vector3(0f, 0.45f, 0f))

        val goldRimGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.28f, d = 1.28f, h = 0.05f, bevelV = 0.03f, bevelTop = 0.015f, bevelBot = 0.015f))
        addStonePiece(slabGrp, goldRimGeo, pos = Vector3(0f, 0.075f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.62f, explode = Vector3(0f, 0.35f, 0f))

        val markMesh = track(PolyhedronBuilder.createBoxMesh(0.16f, 0.025f, 0.16f))
        for (sx in floatArrayOf(-1f, 1f)) {
            for (sz in floatArrayOf(-1f, 1f)) {
                group.add(
                    KitStandardNode(markMesh, plateGlowMat).apply {
                        rotY = (PI * 0.25).toFloat()
                        position.set(sx * 0.85f, 0.225f, sz * 0.85f)
                    },
                )
            }
        }

        val plateLight = KitLightNode(KitColors.hexToLinear(0x36efff), 1.4f, 5.0f).apply {
            position.set(0f, 0.55f, 0f)
        }
        group.add(plateLight)

        val (demoCrate, demoCrateRuneMat) = buildRunicCrate(registerAnim = false)
        demoCrate.position.set(-1.85f, 0f, 0f)
        group.add(demoCrate)

        animatedPlates.add(
            AnimatedPlate(
                slabGrp = slabGrp,
                demoCrate = demoCrate,
                demoCrateRuneMat = demoCrateRuneMat,
                plateGlowMat = plateGlowMat,
                plateLight = plateLight,
            ),
        )

        return group
    }

    // =========================================================================
    // H. RELÉ LÁSER ROTATORIO
    // =========================================================================
    private fun buildLaserRelay(): KitNode {
        val group = KitNode()

        val pedGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.42f, d = 1.42f, h = 0.56f, taperX = -0.04f, bevelV = 0.075f, bevelTop = 0.05f, bevelBot = 0.025f))
        addStonePiece(group, pedGeo, pos = Vector3(0f, 0.28f, 0f), toneShift = -0.02f, explode = Vector3(0f, -0.18f, 0f))

        val runeMat = createGlowMat(0x36efff, 1.45f)
        val hBarMesh = track(PolyhedronBuilder.createBoxMesh(0.54f, 0.05f, 0.02f))
        val cDiaMesh = track(PolyhedronBuilder.createBoxMesh(0.15f, 0.15f, 0.026f))
        for (i in 0 until 4) {
            val face = KitNode().apply { rotY = i * (PI * 0.5).toFloat() }
            face.add(KitStandardNode(hBarMesh, runeMat).apply { position.set(0f, 0.28f, 0.712f) })
            face.add(
                KitStandardNode(cDiaMesh, runeMat).apply {
                    rotZ = (PI * 0.25).toFloat()
                    position.set(0f, 0.28f, 0.715f)
                },
            )
            group.add(face)
        }

        val tickMat = KitStandardMat(KitColors.hexToLinear(KitColors.GOLD_HEX), roughness = 0.55f, metalness = 0.2f)
        val tickMesh = track(PolyhedronBuilder.createBoxMesh(0.06f, 0.025f, 0.14f))
        for (i in 0 until 8) {
            val ang = i * (PI * 0.25).toFloat()
            group.add(
                KitStandardNode(tickMesh, tickMat).apply {
                    position.set(sin(ang) * 0.56f, 0.568f, cos(ang) * 0.56f)
                    rotY = ang
                },
            )
        }

        val turretGrp = KitNode().apply { position.set(0f, 0.56f, 0f) }
        group.add(turretGrp)

        val collarGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.56f, h = 0.16f, bevelTop = 0.025f, bevelBot = 0.02f))
        addStonePiece(turretGrp, collarGeo, pos = Vector3(0f, 0.08f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.58f, explode = Vector3(0f, 0.18f, 0f))

        val strutGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.14f, d = 0.14f, h = 0.46f, bevelV = 0.025f, bevelTop = 0.015f, bevelBot = 0.015f))
        for (i in 0 until 4) {
            val ang = i * (PI * 0.5).toFloat() + (PI * 0.25).toFloat()
            addStonePiece(
                turretGrp, strutGeo,
                pos = Vector3(cos(ang) * 0.36f, 0.39f, sin(ang) * 0.36f),
                rotY = ang,
                tintHex = KitColors.DARK_STONE_HEX,
                explode = Vector3(cos(ang) * 0.25f, 0.42f, sin(ang) * 0.25f),
            )
        }

        val laserGlowMat = createGlowMat(0xff5226, 2.2f)
        val crystalMesh = track(PolyhedronBuilder.createOctahedronMesh(0.24f))
        val crystalMat = KitStandardMat(
            colorLinear = KitColors.hexToLinear(0xff8a4c),
            emissiveLinear = KitColors.hexToLinear(0xff3d14),
            emissiveIntensity = 1.4f,
            roughness = 0.18f,
            metalness = 0.15f,
            opacity = 0.88f,
        )
        val crystal = KitStandardNode(crystalMesh, crystalMat).apply {
            position.set(0f, 0.39f, 0f)
            scale.set(0.9f, 1.25f, 0.9f)
        }
        val innerCoreMesh = track(PolyhedronBuilder.createOctahedronMesh(0.11f))
        crystal.add(KitStandardNode(innerCoreMesh, laserGlowMat))
        turretGrp.add(crystal)

        val crownGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.54f, h = 0.14f, bevelTop = 0.025f, bevelBot = 0.02f))
        addStonePiece(turretGrp, crownGeo, pos = Vector3(0f, 0.69f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.58f, explode = Vector3(0f, 0.72f, 0f))

        val domeGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.42f, h = 0.22f, taper = -0.28f, bevelTop = 0.04f, bevelBot = 0.02f))
        addStonePiece(turretGrp, domeGeo, pos = Vector3(0f, 0.87f, 0f), toneShift = 0.02f, explode = Vector3(0f, 0.96f, 0f))

        val arrowGrp = KitNode().apply { position.set(0f, 0.99f, 0f) }
        val aStemMesh = track(PolyhedronBuilder.createBoxMesh(0.08f, 0.03f, 0.24f))
        arrowGrp.add(KitStandardNode(aStemMesh, laserGlowMat).apply { position.set(0f, 0f, -0.04f) })
        val aHeadMesh = track(PolyhedronBuilder.createConeMesh(0.12f, 0.22f, 4))
        arrowGrp.add(
            KitStandardNode(aHeadMesh, laserGlowMat).apply {
                rotX = (PI * 0.5).toFloat()
                rotY = (PI * 0.25).toFloat()
                position.set(0f, 0f, 0.16f)
            },
        )
        turretGrp.add(arrowGrp)

        val jawTopGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.34f, d = 0.46f, h = 0.11f, bevelV = 0.025f, bevelTop = 0.02f, bevelBot = 0.015f))
        addStonePiece(turretGrp, jawTopGeo, pos = Vector3(0f, 0.48f, 0.48f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.55f, 0.35f))

        val jawBotGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.34f, d = 0.46f, h = 0.11f, bevelV = 0.025f, bevelTop = 0.015f, bevelBot = 0.02f))
        addStonePiece(turretGrp, jawBotGeo, pos = Vector3(0f, 0.30f, 0.48f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.32f, 0.35f))

        val emitterLensMesh = track(PolyhedronBuilder.createBoxMesh(0.24f, 0.10f, 0.08f))
        turretGrp.add(KitStandardNode(emitterLensMesh, laserGlowMat).apply { position.set(0f, 0.39f, 0.68f) })

        // Outgoing beam
        val outBeam = KitNode()
        val outLen = 3.8f
        val outCoreMesh = track(PolyhedronBuilder.createCylinderMesh(0.032f, 0.032f, outLen, 8))
        outBeam.add(
            KitBasicNode(outCoreMesh, KitBasicMat(KitColors.hexToLinear(0xfff0d4), 1.0f)).apply {
                rotX = (PI * 0.5).toFloat()
                position.set(0f, 0.39f, 0.70f + outLen * 0.5f)
            },
        )
        val outHaloMesh = track(PolyhedronBuilder.createCylinderMesh(0.085f, 0.085f, outLen, 8))
        outBeam.add(
            KitBasicNode(outHaloMesh, KitBasicMat(KitColors.hexToLinear(0xff4518), 0.42f)).apply {
                rotX = (PI * 0.5).toFloat()
                position.set(0f, 0.39f, 0.70f + outLen * 0.5f)
            },
        )
        turretGrp.add(outBeam)

        // Incoming beam
        val inBeam = KitNode()
        val inLen = 3.2f
        val inCoreMesh = track(PolyhedronBuilder.createCylinderMesh(0.028f, 0.028f, inLen, 8))
        inBeam.add(
            KitBasicNode(inCoreMesh, KitBasicMat(KitColors.hexToLinear(0xfff0d4), 1.0f)).apply {
                rotZ = (PI * 0.5).toFloat()
                position.set(-inLen * 0.5f, 0.95f, 0f)
            },
        )
        val inHaloMesh = track(PolyhedronBuilder.createCylinderMesh(0.075f, 0.075f, inLen, 8))
        inBeam.add(
            KitBasicNode(inHaloMesh, KitBasicMat(KitColors.hexToLinear(0xff5a22), 0.38f)).apply {
                rotZ = (PI * 0.5).toFloat()
                position.set(-inLen * 0.5f, 0.95f, 0f)
            },
        )
        group.add(inBeam)

        turretGrp.markSubtree(laserTurret = true)

        val laserLight = KitLightNode(KitColors.hexToLinear(0xff4a1c), 2.2f, 6.5f).apply {
            position.set(0f, 0.95f, 0.45f)
        }
        turretGrp.add(laserLight)

        animatedLasers.add(
            AnimatedLaser(
                turretGrp = turretGrp,
                crystal = crystal,
                outBeams = listOf(outBeam),
                inBeam = inBeam,
                laserGlowMat = laserGlowMat,
                laserLight = laserLight,
                runeMat = runeMat,
            ),
        )

        return group
    }

    // =========================================================================
    // I. PUZZLE DE 3 ENGRANAJES CONCÉNTRICOS Y PALANCAS
    // =========================================================================
    private fun buildGearPuzzle(): KitNode {
        val group = KitNode()
        val centerY = 2.88f
        val ringColors = intArrayOf(0x36efff, 0xffcf33, 0xff584a)

        val pillarX = floatArrayOf(-2.95f, 2.95f)
        pillarX.forEachIndexed { idx, px ->
            val s = if (idx == 0) -1f else 1f
            val bGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.12f, d = 1.12f, h = 0.34f, taperX = -0.05f, bevelV = 0.06f, bevelTop = 0.04f))
            addStonePiece(group, bGeo, pos = Vector3(px, 0.17f, 0f), toneShift = -0.04f, explode = Vector3(s * 0.45f, -0.1f, 0f))

            val pGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.82f, d = 0.82f, h = 2.68f, taperX = -0.03f, bevelV = 0.055f, bevelTop = 0.04f))
            addStonePiece(group, pGeo, pos = Vector3(px, 0.34f + 1.34f, 0f), toneShift = -0.015f, explode = Vector3(s * 0.45f, 0.12f, 0f))

            val capGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.98f, d = 0.98f, h = 0.28f, taperX = 0.06f, bevelV = 0.05f, bevelTop = 0.035f))
            addStonePiece(group, capGeo, pos = Vector3(px, 3.16f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.62f, explode = Vector3(s * 0.45f, 0.35f, 0f))
        }

        val axleGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 6.1f, d = 0.26f, h = 0.26f, bevelV = 0.03f, bevelTop = 0.03f, bevelBot = 0.03f))
        addStonePiece(group, axleGeo, pos = Vector3(0f, centerY, 0f), tintHex = KitColors.DARK_STONE_HEX, explode = Vector3(0f, 0f, -0.35f))

        val hubGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.66f, d = 0.66f, h = 0.66f, bevelV = 0.06f, bevelTop = 0.06f, bevelBot = 0.06f))
        addStonePiece(group, hubGeo, pos = Vector3(0f, centerY, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.58f, explode = Vector3(0f, 0f, 0.45f))

        data class RingCfg(
            val innerR: Float,
            val outerR: Float,
            val thick: Float,
            val zOff: Float,
            val bevel: Float,
            val tint: Int,
            val tone: Float,
            val teeth: Boolean,
            val color: Int,
        )
        val ringConfigs = listOf(
            RingCfg(1.98f, 2.38f, 0.34f, -0.14f, 0.048f, KitColors.DARK_STONE_HEX, -0.03f, true, ringColors[0]),
            RingCfg(1.40f, 1.80f, 0.32f, 0.00f, 0.044f, KitColors.BASE_STONE_HEX, 0.00f, false, ringColors[1]),
            RingCfg(0.82f, 1.22f, 0.30f, 0.14f, 0.040f, KitColors.BASE_STONE_HEX, 0.04f, false, ringColors[2]),
        )

        val ringGroups = ArrayList<KitNode>(3)
        val segments = 8
        val spanAngle = (PI * 2.0 / segments).toFloat()

        ringConfigs.forEachIndexed { rIdx, cfg ->
            val rGrp = KitNode().apply { position.set(0f, centerY, cfg.zOff) }
            group.add(rGrp)
            ringGroups.add(rGrp)

            val midR = (cfg.innerR + cfg.outerR) * 0.5f
            val segGeo = track(
                PolyhedronBuilder.createArchVoussoirGeo(
                    innerR = cfg.innerR,
                    outerR = cfg.outerR,
                    thickness = cfg.thick,
                    spanAngle = spanAngle,
                    bevel = cfg.bevel,
                    seamGap = 0.0f,
                ),
            )
            val toothGeo = if (cfg.teeth) {
                track(
                    PolyhedronBuilder.createCarvedBlockGeo(
                        w = 0.32f, d = cfg.thick * 0.82f, h = 0.28f,
                        taperX = -0.14f, bevelV = 0.04f, bevelTop = 0.035f, bevelBot = 0.02f,
                    ),
                )
            } else {
                null
            }

            val keyGlowMat = createGlowMat(cfg.color, 0.9f)

            for (s in 0 until segments) {
                val ang = (PI * 0.5).toFloat() - s * spanAngle
                val cx = cos(ang) * midR
                val cy = sin(ang) * midR
                val isKey = (s == 0)

                if (isKey) {
                    val keyNode = KitStandardNode(segGeo.mesh, keyGlowMat, castShadow = true, localBounds = segGeo.boundingBox).apply {
                        position.set(cx, cy, 0f)
                        rotZ = ang - (PI * 0.5).toFloat()
                        scale.set(1.03f, 1.06f, 1.18f)
                        basePos = Vector3(cx, cy, 0f)
                        explodeVec = Vector3(cos(ang) * 0.45f, sin(ang) * 0.45f, (1 - rIdx) * 0.35f)
                    }
                    rGrp.add(keyNode)
                } else {
                    addStonePiece(
                        rGrp, segGeo,
                        pos = Vector3(cx, cy, 0f),
                        rotZ = ang - (PI * 0.5).toFloat(),
                        tintHex = cfg.tint,
                        toneShift = cfg.tone + if (s % 2 == 0) -0.012f else 0.012f,
                        explode = Vector3(cos(ang) * 0.35f, sin(ang) * 0.35f, (1 - rIdx) * 0.35f),
                    )
                }

                if (toothGeo != null) {
                    val toothR = cfg.outerR + 0.14f
                    if (isKey) {
                        rGrp.add(
                            KitStandardNode(toothGeo.mesh, keyGlowMat, castShadow = true, localBounds = toothGeo.boundingBox).apply {
                                position.set(cos(ang) * toothR, sin(ang) * toothR, 0f)
                                rotZ = ang - (PI * 0.5).toFloat()
                            },
                        )
                    } else {
                        addStonePiece(
                            rGrp, toothGeo,
                            pos = Vector3(cos(ang) * toothR, sin(ang) * toothR, 0f),
                            rotZ = ang - (PI * 0.5).toFloat(),
                            tintHex = KitColors.DARK_STONE_HEX,
                            toneShift = -0.02f,
                            explode = Vector3(cos(ang) * 0.55f, sin(ang) * 0.55f, 0.35f),
                        )
                    }
                }
            }
        }

        // Top alignment crown + 3 indicator crystals
        val crownY = centerY + 2.78f
        val crownBase = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.56f, d = 0.52f, h = 0.32f, taperX = 0.08f, bevelV = 0.05f, bevelTop = 0.035f, bevelBot = 0.025f))
        addStonePiece(group, crownBase, pos = Vector3(0f, crownY, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.6f, explode = Vector3(0f, 0.65f, 0f))

        val indicatorMats = ArrayList<KitStandardMat>(3)
        val indicatorNodes = ArrayList<KitNode>(3)
        val indMesh = track(PolyhedronBuilder.createOctahedronMesh(0.14f))
        val indX = floatArrayOf(-0.44f, 0.0f, 0.44f)
        for (rIdx in 0 until 3) {
            val iMat = createGlowMat(ringColors[rIdx], 0.25f)
            val iNode = KitStandardNode(indMesh, iMat).apply {
                position.set(indX[rIdx], crownY + 0.28f, 0f)
                scale.set(0.85f, 1.35f, 0.85f)
            }
            group.add(iNode)
            indicatorMats.add(iMat)
            indicatorNodes.add(iNode)
        }

        val solvedLight = KitLightNode(KitColors.hexToLinear(0xffe08a), 0f, 10f).apply {
            position.set(0f, centerY + 0.6f, 1.8f)
        }
        group.add(solvedLight)

        // 3 interactive levers in front
        val leverHandles = ArrayList<LeverHandleAnim>(3)
        val pedGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.84f, d = 0.84f, h = 0.72f, taperX = -0.06f, bevelV = 0.055f, bevelTop = 0.04f, bevelBot = 0.02f))
        val stemGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.24f, d = 0.24f, h = 0.36f, bevelV = 0.03f, bevelTop = 0.02f, bevelBot = 0.02f))
        val bar1Geo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.76f, d = 0.12f, h = 0.12f, bevelV = 0.02f, bevelTop = 0.02f, bevelBot = 0.02f))
        val bar2Geo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.12f, d = 0.76f, h = 0.12f, bevelV = 0.02f, bevelTop = 0.02f, bevelBot = 0.02f))
        val botGemMesh = track(PolyhedronBuilder.createCylinderMesh(0.13f, 0.14f, 0.13f, 6))
        val topGemMesh = track(PolyhedronBuilder.createCylinderMesh(0.11f, 0.12f, 0.13f, 6))

        val leverXs = floatArrayOf(-1.75f, 0.0f, 1.75f)
        for (lIdx in 0 until 3) {
            val lGrp = KitNode().apply { position.set(leverXs[lIdx], 0f, 2.35f) }
            group.add(lGrp)

            addStonePiece(lGrp, pedGeo, pos = Vector3(0f, 0.36f, 0f), toneShift = -0.02f, explode = Vector3(0f, -0.1f, 0.35f))

            val handleGrp = KitNode().apply { position.set(0f, 0.72f, 0f) }
            lGrp.add(handleGrp)

            addStonePiece(handleGrp, stemGeo, pos = Vector3(0f, 0.18f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f)
            addStonePiece(handleGrp, bar1Geo, pos = Vector3(0f, 0.28f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f)
            addStonePiece(handleGrp, bar2Geo, pos = Vector3(0f, 0.28f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.55f)

            val pair = GEAR_LEVER_PAIRS[lIdx]
            handleGrp.add(
                KitStandardNode(botGemMesh, createGlowMat(ringColors[pair[0]], 1.0f)).apply {
                    position.set(0f, 0.44f, 0f)
                },
            )
            handleGrp.add(
                KitStandardNode(topGemMesh, createGlowMat(ringColors[pair[1]], 1.0f)).apply {
                    position.set(0f, 0.60f, 0f)
                },
            )

            lGrp.markSubtree(leverIdx = lIdx)
            leverHandles.add(LeverHandleAnim(handleGrp))
        }

        val puzzleObj = AnimatedGearPuzzle(
            ringGroups = ringGroups,
            indicatorMats = indicatorMats,
            indicatorNodes = indicatorNodes,
            leverHandles = leverHandles,
            solvedLight = solvedLight,
        )

        // Deterministic initial scramble (3 moves from solved)
        applyGearLever(puzzleObj, 0, instant = true)
        applyGearLever(puzzleObj, 1, instant = true)
        applyGearLever(puzzleObj, 2, instant = true)
        for (r in 0 until 3) {
            ringGroups[r].rotZ = puzzleObj.curAngles[r]
        }

        animatedGearPuzzles.add(puzzleObj)
        return group
    }

    // =========================================================================
    // J. CONJUNTO RUINA
    // =========================================================================
    private fun buildRuinSet(): KitNode {
        val group = KitNode()

        val arch = buildStoneArch().apply { position.set(0f, 0f, -2.6f) }
        group.add(arch)

        val modWall = buildModularWall().apply {
            position.set(2.35f, 0f, -0.9f)
            rotY = -0.45f
        }
        group.add(modWall)

        val capPillar = buildCapitalPillar().apply { position.set(-3.6f, 0f, -0.4f) }
        group.add(capPillar)

        val smallPillar = buildSmallPillar().apply {
            position.set(3.4f, 0f, -0.8f)
            rotY = -0.35f
        }
        group.add(smallPillar)

        val plat = buildLiftPlatform().apply { position.set(0f, 0f, 0.35f) }
        group.add(plat)

        val plate = buildPressurePlate().apply { position.set(-2.5f, 0f, 2.35f) }
        group.add(plate)

        val laser = buildLaserRelay().apply { position.set(2.45f, 0f, 2.25f) }
        group.add(laser)

        return group
    }

    // =========================================================================
    // Mechanism interactions & animation update
    // =========================================================================

    fun applyGearLeverAll(leverIdx: Int) {
        for (gp in animatedGearPuzzles) applyGearLever(gp, leverIdx, instant = false)
    }

    fun applyGearLever(gp: AnimatedGearPuzzle, leverIdx: Int, instant: Boolean = false) {
        val pair = GEAR_LEVER_PAIRS.getOrNull(leverIdx) ?: return
        for (rIdx in pair) {
            gp.ringSteps[rIdx] = (gp.ringSteps[rIdx] + 1) % 8
            gp.targetAngles[rIdx] -= (PI * 0.25).toFloat()
            if (instant) gp.curAngles[rIdx] = gp.targetAngles[rIdx]
        }
        val lh = gp.leverHandles.getOrNull(leverIdx)
        if (lh != null) {
            lh.targetRotY += (PI * 0.5).toFloat()
            if (instant) lh.curRotY = lh.targetRotY
        }
    }

    fun solveGearPuzzles() {
        for (gp in animatedGearPuzzles) {
            for (r in 0 until 3) {
                val rem = ((gp.ringSteps[r] % 8) + 8) % 8
                if (rem != 0) {
                    val stepsToZero = 8 - rem
                    gp.ringSteps[r] = 0
                    gp.targetAngles[r] -= stepsToZero * (PI * 0.25).toFloat()
                }
            }
        }
    }

    fun scrambleGearPuzzles() {
        for (gp in animatedGearPuzzles) {
            val moves = 4 + MathUtils.random(2)
            for (m in 0 until moves) {
                applyGearLever(gp, MathUtils.random(2), instant = false)
            }
            val allZero = gp.ringSteps.all { ((it % 8) + 8) % 8 == 0 }
            if (allZero) applyGearLever(gp, 0, instant = false)
        }
    }

    fun alignedGearCount(): Int {
        val gp = animatedGearPuzzles.firstOrNull() ?: return 0
        var c = 0
        for (r in 0 until 3) if (((gp.ringSteps[r] % 8) + 8) % 8 == 0) c++
        return c
    }

    fun rotateLaserRelays() {
        for (l in animatedLasers) {
            l.stepIndex = (l.stepIndex + 1) % 8
        }
    }

    fun laserAngleDeg(): Int = (animatedLasers.firstOrNull()?.stepIndex ?: 0) * 45

    /** A kit structure with its own power flag, driven apart from the global [updateAnimations] switch. */
    class Mechanism(
        val node: KitNode,
        internal val updaters: List<(dt: Float, t: Float, pulse: Float, mechActive: Boolean) -> Unit>,
        internal val platforms: List<AnimatedPlatform>,
        internal val plates: List<AnimatedPlate>,
        internal val lasers: List<AnimatedLaser> = emptyList(),
    ) {
        var powered = false
        var press = 0f
            internal set
        internal val sunBeams = ArrayList<KitNode>()
    }

    fun buildMechanism(key: String, liftHeight: Float? = null): Mechanism {
        val u0 = animUpdaters.size
        val p0 = animatedPlatforms.size
        val pl0 = animatedPlates.size
        val l0 = animatedLasers.size
        val node = buildStructure(key) ?: error(key)
        val updaters = ArrayList(animUpdaters.subList(u0, animUpdaters.size))
        val platforms = ArrayList(animatedPlatforms.subList(p0, animatedPlatforms.size))
        val plates = ArrayList(animatedPlates.subList(pl0, animatedPlates.size))
        val lasers = ArrayList(animatedLasers.subList(l0, animatedLasers.size))
        animatedLasers.subList(l0, animatedLasers.size).clear()
        animUpdaters.subList(u0, animUpdaters.size).clear()
        animatedPlatforms.subList(p0, animatedPlatforms.size).clear()
        animatedPlates.subList(pl0, animatedPlates.size).clear()
        if (liftHeight != null) for (p in platforms) p.liftHeight = liftHeight
        return Mechanism(node, updaters, platforms, plates, lasers).also { if (key == "sun_magnifier") it.sunBeams.addAll(lastSunBeams); if (key == "seal_obelisk") lastObeliskBeam?.let { b -> it.sunBeams.add(b) }; if (key == "core_cradle") it.sunBeams.addAll(lastCradleBeams) }
    }

    fun updateMechanism(m: Mechanism, dt: Float, time: Float) {
        val pulse = 0.85f + sin(time * 3.2f) * 0.15f
        val on = m.powered
        for (p in m.platforms) {
            val target = if (on) p.liftHeight else 0f
            val ease = (target - p.curLift) * (1f - exp(-4.5f * dt))
            p.curLift += ease.coerceIn(-LIFT_SPEED * dt, LIFT_SPEED * dt)
            val hover = if (on && abs(target - p.curLift) < 0.02f) sin(time * 2.2f) * 0.04f else 0f
            p.movingGrp.position.y = p.baseY + p.curLift + hover
            p.slabGlowMat.emissiveIntensity = if (on) 1.8f * pulse else 0.25f
            p.socketGlowMat.emissiveIntensity = if (on) 1.5f * pulse else 0.2f
            p.liftLight.intensity = if (on) 2.1f * pulse else 0.15f
        }
        m.press = MathUtils.lerp(m.press, if (on) 1f else 0f, 1f - exp(-9f * dt))
        for (pl in m.plates) {
            pl.demoCrate.visible = false
            pl.slabGrp.position.y = MathUtils.lerp(0.14f, 0.03f, m.press)
            pl.plateGlowMat.emissiveIntensity = MathUtils.lerp(0.25f, 1.9f * pulse, m.press)
            pl.plateLight.intensity = MathUtils.lerp(0.1f, 1.8f * pulse, m.press)
        }
        for (l in m.lasers) {
            val targetA = l.stepIndex * (PI * 0.25).toFloat()
            var diff = targetA - l.curAngle
            while (diff > PI) diff -= MathUtils.PI2
            while (diff < -PI) diff += MathUtils.PI2
            l.curAngle += diff * (1f - exp(-l.rotSpeed * dt))
            l.turretGrp.rotY = l.curAngle
            l.crystal?.rotY = time * l.crystalSpeed
            for (b in l.outBeams) b.visible = false
            l.inBeam?.visible = false
            l.laserGlowMat.emissiveIntensity = if (on) 2.2f * pulse else 0.3f
            l.laserLight.intensity = if (on) 2.2f * pulse else 0.15f
        }
        for (u in m.updaters) u(dt, time, pulse, on)
        m.sunBeams.forEach { it.visible = false }
    }

    /** Plain carved stone block (origin at the centre of its base) used for ledges and raised walkways. */
    fun buildLedge(w: Float, d: Float, h: Float): KitNode {
        val group = KitNode()
        val geo = track(PolyhedronBuilder.createCarvedBlockGeo(w = w, d = d, h = h, taperX = -0.02f, bevelV = 0.07f, bevelTop = 0.05f, bevelBot = 0.03f))
        addStonePiece(group, geo, pos = Vector3(0f, h * 0.5f, 0f), toneShift = -0.02f)
        val trimGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = w + 0.08f, d = d + 0.08f, h = 0.08f, bevelV = 0.03f, bevelTop = 0.02f, bevelBot = 0.015f))
        addStonePiece(group, trimGeo, pos = Vector3(0f, h - 0.03f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.6f)
        return group
    }

    class ConduitRun(val node: KitNode, val glowMat: KitStandardMat)

    /**
     * Rune conduit (same channel, curbs and glow line as [buildConduitKit]) following a polyline of world
     * points. Legs are either horizontal or vertical; vertical legs climb the face of the higher ledge.
     */
    fun buildConduitRun(points: List<Vector3>): ConduitRun {
        val group = KitNode()
        val glowMat = createGlowMat(0x36efff, 1.8f)
        val lineH = PolyhedronBuilder.createBoxMesh(0.11f, 0.028f, 1f)
        val lineV = PolyhedronBuilder.createBoxMesh(0.11f, 1f, 0.028f)
        track(lineH)
        track(lineV)
        val hubGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.56f, d = 0.56f, h = 0.13f, bevelV = 0.06f, bevelTop = 0.025f, bevelBot = 0.01f))
        val gemMesh = track(PolyhedronBuilder.createBoxMesh(0.18f, 0.04f, 0.18f))
        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            val dx = b.x - a.x
            val dz = b.z - a.z
            val horiz = hypot(dx, dz)
            if (horiz > 0.01f) {
                val seg = KitNode().apply {
                    position.set((a.x + b.x) * 0.5f, a.y, (a.z + b.z) * 0.5f)
                    rotY = atan2(dx, dz)
                }
                group.add(seg)
                addStonePiece(seg, track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.46f, d = horiz, h = 0.08f, bevelV = 0.02f, bevelTop = 0.015f, bevelBot = 0.01f)), pos = Vector3(0f, 0.04f, 0f), toneShift = -0.03f)
                val curb = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.12f, d = horiz, h = 0.09f, bevelV = 0.018f, bevelTop = 0.022f, bevelBot = 0.01f))
                for (sx in floatArrayOf(-0.17f, 0.17f)) addStonePiece(seg, curb, pos = Vector3(sx, 0.10f, 0f), toneShift = 0.01f)
                seg.add(KitStandardNode(lineH, glowMat).apply { position.set(0f, 0.085f, 0f); scale.z = horiz - 0.02f })
                continue
            }
            val h = abs(b.y - a.y)
            if (h < 0.01f) continue
            val low = if (b.y < a.y) points.getOrNull(i + 2) else points.getOrNull(i - 1)
            val nx = if (low != null) low.x - a.x else 0f
            val nz = if (low != null) low.z - a.z else 1f
            val nl = max(hypot(nx, nz), 1e-4f)
            val face = KitNode().apply {
                position.set(a.x + nx / nl * 0.05f, min(a.y, b.y), a.z + nz / nl * 0.05f)
                rotY = atan2(nx, nz)
            }
            group.add(face)
            addStonePiece(face, track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.46f, d = 0.1f, h = h + 0.08f, bevelV = 0.02f, bevelTop = 0.015f, bevelBot = 0.01f)), pos = Vector3(0f, (h + 0.08f) * 0.5f, 0f), toneShift = -0.03f)
            face.add(KitStandardNode(lineV, glowMat).apply { position.set(0f, h * 0.5f + 0.04f, 0.06f); scale.y = h })
        }
        for (i in 1 until points.size - 1) {
            val p = points[i]
            if (abs(points[i - 1].y - p.y) > 0.01f || abs(points[i + 1].y - p.y) > 0.01f) continue
            val hub = KitNode().apply { position.set(p) }
            group.add(hub)
            addStonePiece(hub, hubGeo, pos = Vector3(0f, 0.065f, 0f), tintHex = KitColors.GOLD_HEX, roughness = 0.6f)
            hub.add(KitStandardNode(gemMesh, glowMat).apply { rotY = (PI * 0.25).toFloat(); position.set(0f, 0.135f, 0f) })
        }
        return ConduitRun(group, glowMat)
    }

    /** Straight flight of five risers (the steps of [buildFloorAndStairs]) climbing [rise] towards local -Z. */
    fun buildStairFlight(fromH: Float, rise: Float = 1f, run: Float = 2f, width: Float = 2f, sink: Float = 0.2f): KitNode {
        val group = KitNode()
        val steps = 5
        val depth = run / steps
        for (k in 0 until steps) {
            val top = fromH + rise * (k + 1) / steps
            val h = top + sink
            val geo = track(PolyhedronBuilder.createCarvedBlockGeo(w = width, d = depth + 0.02f, h = h, bevelV = 0.035f, bevelTop = 0.032f, bevelBot = 0.015f))
            addStonePiece(group, geo, pos = Vector3(0f, top - h * 0.5f, run * 0.5f - (k + 0.5f) * depth), toneShift = -0.01f + (k % 2) * 0.02f)
        }
        return group
    }

    fun updateAnimations(dt: Float, time: Float, mechActive: Boolean) {
        val pulse = 0.85f + sin(time * 3.2f) * 0.15f

        for (p in animatedPlatforms) {
            val targetLift = if (mechActive) p.liftHeight else 0f
            p.curLift = MathUtils.lerp(p.curLift, targetLift, 1f - exp(-4.5f * dt))
            val hover = if (mechActive) sin(time * 2.2f) * 0.06f else 0f
            p.movingGrp.position.y = p.baseY + p.curLift + hover
            p.slabGlowMat.emissiveIntensity = if (mechActive) 1.8f * pulse else 0.25f
            p.socketGlowMat.emissiveIntensity = if (mechActive) 1.5f * pulse else 0.2f
            p.liftLight.intensity = if (mechActive) 2.1f * pulse else 0.15f
        }

        for (c in animatedCrates) {
            c.runeMat.emissiveIntensity = if (mechActive) 1.55f * pulse else 0.25f
            c.glowLight.intensity = if (mechActive) 1.1f * pulse else 0.1f
        }

        for (pl in animatedPlates) {
            val targetP = if (mechActive) 1f else 0f
            pl.curProgress = MathUtils.lerp(pl.curProgress, targetP, 1f - exp(-5.0f * dt))
            val crateX = MathUtils.lerp(-1.85f, 0f, pl.curProgress)
            val mount = smoothstep(0.12f, 0.52f, pl.curProgress)
            val sink = max(0f, (pl.curProgress - 0.55f) / 0.45f)
            val slabY = MathUtils.lerp(0.14f, 0.03f, sink)
            val crateY = MathUtils.lerp(0f, slabY + 0.16f, mount)
            pl.slabGrp.position.y = slabY
            pl.demoCrate.position.set(crateX, crateY, 0f)
            pl.plateGlowMat.emissiveIntensity = MathUtils.lerp(0.25f, 1.9f * pulse, sink)
            pl.plateLight.intensity = MathUtils.lerp(0.1f, 1.8f * pulse, sink)
            pl.demoCrateRuneMat.emissiveIntensity = MathUtils.lerp(0.3f, 1.7f * pulse, sink)
        }

        for (l in animatedLasers) {
            val targetA = l.stepIndex * (PI * 0.25).toFloat()
            var diff = targetA - l.curAngle
            while (diff > PI) diff -= MathUtils.PI2
            while (diff < -PI) diff += MathUtils.PI2
            l.curAngle += diff * (1f - exp(-l.rotSpeed * dt))
            l.turretGrp.rotY = l.curAngle
            l.crystal?.rotY = time * l.crystalSpeed
            for (b in l.outBeams) b.visible = mechActive
            l.inBeam?.visible = mechActive
            l.laserGlowMat.emissiveIntensity = if (mechActive) 2.2f * pulse else 0.3f
            l.laserLight.intensity = if (mechActive) 2.2f * pulse else 0.15f
        }

        for (i in 0 until animUpdaters.size) {
            animUpdaters[i](dt, time, pulse, mechActive)
        }

        for (gp in animatedGearPuzzles) {
            var alignedCount = 0
            for (r in 0 until 3) {
                gp.curAngles[r] = MathUtils.lerp(gp.curAngles[r], gp.targetAngles[r], 1f - exp(-6.5f * dt))
                gp.ringGroups[r].rotZ = gp.curAngles[r]

                val isAligned = ((gp.ringSteps[r] % 8) + 8) % 8 == 0
                if (isAligned) alignedCount++
                gp.indicatorMats[r].emissiveIntensity = if (isAligned) 1.0f * pulse else 0.2f
                gp.indicatorNodes[r].rotY = time * (if (isAligned) 2.4f else 0.5f)
            }

            for (lh in gp.leverHandles) {
                lh.curRotY = MathUtils.lerp(lh.curRotY, lh.targetRotY, 1f - exp(-9.0f * dt))
                lh.handleGrp.rotY = lh.curRotY
            }

            val solved = alignedCount == 3
            gp.solvedLight.intensity = MathUtils.lerp(
                gp.solvedLight.intensity,
                if (solved) 3.2f * pulse else 0f,
                1f - exp(-4.0f * dt),
            )
        }
    }

    // =========================================================================
    // Rendering & Raycasting
    // =========================================================================

    fun prepareDrawLists(root: KitNode, ctx: KitRenderContext) {
        root.updateWorldMatrices(null)
        stoneDrawList.clear()
        opaqueStdList.clear()
        transStdList.clear()
        opaqueBasicList.clear()
        transBasicList.clear()
        ctx.activePointLights.clear()
        lightCandidates.clear()
        collectNodes(root, ctx)
        if (lightCandidates.size > KitRenderContext.MAX_POINT_LIGHTS) {
            val c = ctx.cullCenter
            lightCandidates.sortBy { it.position.dst2(c) / (it.distance * it.distance) }
        }
        for (i in 0 until min(lightCandidates.size, KitRenderContext.MAX_POINT_LIGHTS)) ctx.activePointLights.add(lightCandidates[i])
    }

    private val lightCandidates = ArrayList<KitPointLight>(32)

    private fun collectNodes(node: KitNode, ctx: KitRenderContext) {
        if (!node.visible) return
        if (node.cullRadius > 0f && ctx.cullDistance < Float.MAX_VALUE) {
            node.worldMatrix.getTranslation(tmpVec)
            val reach = ctx.cullDistance + node.cullRadius
            if (tmpVec.dst2(ctx.cullCenter) > reach * reach) return
        }
        when (node) {
            is KitStoneNode -> stoneDrawList.add(node)
            is KitStandardNode -> {
                if (node.mat.opacity < 0.999f) transStdList.add(node) else opaqueStdList.add(node)
            }
            is KitBasicNode -> {
                if (node.mat.opacity < 0.999f) transBasicList.add(node) else opaqueBasicList.add(node)
            }
            is KitLightNode -> {
                if (node.intensity > 0.001f) {
                    node.worldMatrix.getTranslation(tmpVec)
                    lightCandidates.add(
                        KitPointLight(
                            position = Vector3(tmpVec),
                            colorLinear = node.colorLinear,
                            intensity = node.intensity,
                            distance = node.distance,
                        ),
                    )
                }
            }
        }
        for (i in 0 until node.children.size) {
            collectNodes(node.children[i], ctx)
        }
    }

    fun renderShadowPass(ctx: KitRenderContext) {
        val ds = ctx.depthShader
        for (i in 0 until stoneDrawList.size) {
            val n = stoneDrawList[i]
            if (!n.castShadow) continue
            ds.setUniformMatrix("u_model", n.worldMatrix)
            n.geo.mesh.render(ds, GL20.GL_TRIANGLES)
        }
        for (i in 0 until opaqueStdList.size) {
            val n = opaqueStdList[i]
            if (!n.castShadow) continue
            if (n.mat.doubleSided) Gdx.gl.glDisable(GL20.GL_CULL_FACE) else Gdx.gl.glEnable(GL20.GL_CULL_FACE)
            ds.setUniformMatrix("u_model", n.worldMatrix)
            n.mesh.render(ds, GL20.GL_TRIANGLES)
        }
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    fun renderColorPass(ctx: KitRenderContext, projView: Matrix4, camPos: Vector3, showWireframe: Boolean) {
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        Gdx.gl.glCullFace(GL20.GL_BACK)

        // 1. Procedural Carved Stone pieces
        if (stoneDrawList.isNotEmpty()) {
            val s = ctx.stoneShader
            s.bind()
            ctx.bindCommonLighting(s, projView, camPos)
            s.setUniformf("u_gradStrength", ctx.gradStrength)
            s.setUniformf("u_noiseStrength", ctx.noiseStrength)
            s.setUniformf("u_edgeStrength", ctx.edgeStrength)

            for (i in 0 until stoneDrawList.size) {
                val n = stoneDrawList[i]
                s.setUniformMatrix("u_model", n.worldMatrix)
                s.setUniformf("u_baseColor", n.baseColorLinear)
                s.setUniformf("u_roughness", n.roughness)
                s.setUniformf("u_metalness", n.metalness)
                s.setUniform4fv("u_planes", n.planeData, 0, PolyhedronBuilder.MAX_SHADER_PLANES * 4)
                s.setUniformi("u_planeCount", n.planeCount)
                s.setUniformf("u_minY", n.geo.minY)
                s.setUniformf("u_maxY", n.geo.maxY)
                val jp = n.geo.jointPlane
                if (jp != null) {
                    s.setUniformf("u_hasJoint", 1f)
                    s.setUniformf("u_jointPlane", jp.n.x, jp.n.y, jp.n.z, jp.d)
                } else {
                    s.setUniformf("u_hasJoint", 0f)
                    s.setUniformf("u_jointPlane", 0f, 1f, 0f, 999f)
                }
                n.geo.mesh.render(s, GL20.GL_TRIANGLES)
            }
        }

        // 2. Opaque Standard/Glow PBR pieces
        if (opaqueStdList.isNotEmpty()) {
            val s = ctx.standardShader
            s.bind()
            ctx.bindCommonLighting(s, projView, camPos)
            for (i in 0 until opaqueStdList.size) {
                val n = opaqueStdList[i]
                if (n.mat.doubleSided) Gdx.gl.glDisable(GL20.GL_CULL_FACE) else Gdx.gl.glEnable(GL20.GL_CULL_FACE)
                s.setUniformMatrix("u_model", n.worldMatrix)
                s.setUniformf("u_baseColor", n.mat.colorLinear)
                s.setUniformf("u_emissiveColor", n.mat.emissiveLinear)
                s.setUniformf("u_emissiveIntensity", n.mat.emissiveIntensity)
                s.setUniformf("u_roughness", n.mat.roughness)
                s.setUniformf("u_metalness", n.mat.metalness)
                s.setUniformf("u_opacity", 1.0f)
                n.mesh.render(s, GL20.GL_TRIANGLES)
            }
            Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        }

        // 3. Opaque Basic Unlit pieces (laser core)
        if (opaqueBasicList.isNotEmpty()) {
            val s = ctx.basicShader
            s.bind()
            s.setUniformMatrix("u_projView", projView)
            s.setUniformf("u_camPos", camPos)
            s.setUniformf("u_fogColor", ctx.fogColorLinear)
            s.setUniformf("u_fogDensity", ctx.fogDensity)
            s.setUniformf("u_exposure", ctx.exposure)
            for (i in 0 until opaqueBasicList.size) {
                val n = opaqueBasicList[i]
                if (n.mat.doubleSided) Gdx.gl.glDisable(GL20.GL_CULL_FACE) else Gdx.gl.glEnable(GL20.GL_CULL_FACE)
                val tex = n.mat.texture
                if (tex != null) {
                    tex.bind(0)
                    s.setUniformi("u_useTex", 1)
                    s.setUniformi("u_tex", 0)
                } else {
                    s.setUniformi("u_useTex", 0)
                }
                s.setUniformMatrix("u_model", n.worldMatrix)
                s.setUniformf("u_baseColor", n.mat.colorLinear)
                s.setUniformf("u_opacity", 1.0f)
                val cnt = n.drawIndexCount
                if (cnt == 0) continue
                if (cnt > 0) n.mesh.render(s, GL20.GL_TRIANGLES, 0, cnt) else n.mesh.render(s, GL20.GL_TRIANGLES)
            }
            Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        }

        // 4. Transparent pieces (laser crystal + laser halo + trail)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        Gdx.gl.glDepthMask(false)

        if (transStdList.isNotEmpty()) {
            val s = ctx.standardShader
            s.bind()
            ctx.bindCommonLighting(s, projView, camPos)
            for (i in 0 until transStdList.size) {
                val n = transStdList[i]
                if (n.mat.doubleSided) Gdx.gl.glDisable(GL20.GL_CULL_FACE) else Gdx.gl.glEnable(GL20.GL_CULL_FACE)
                s.setUniformMatrix("u_model", n.worldMatrix)
                s.setUniformf("u_baseColor", n.mat.colorLinear)
                s.setUniformf("u_emissiveColor", n.mat.emissiveLinear)
                s.setUniformf("u_emissiveIntensity", n.mat.emissiveIntensity)
                s.setUniformf("u_roughness", n.mat.roughness)
                s.setUniformf("u_metalness", n.mat.metalness)
                s.setUniformf("u_opacity", n.mat.opacity)
                n.mesh.render(s, GL20.GL_TRIANGLES)
            }
            Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        }

        if (transBasicList.isNotEmpty()) {
            val s = ctx.basicShader
            s.bind()
            s.setUniformMatrix("u_projView", projView)
            s.setUniformf("u_camPos", camPos)
            s.setUniformf("u_fogColor", ctx.fogColorLinear)
            s.setUniformf("u_fogDensity", ctx.fogDensity)
            s.setUniformf("u_exposure", ctx.exposure)
            for (i in 0 until transBasicList.size) {
                val n = transBasicList[i]
                val cnt = n.drawIndexCount
                if (cnt == 0) continue
                if (n.mat.doubleSided) Gdx.gl.glDisable(GL20.GL_CULL_FACE) else Gdx.gl.glEnable(GL20.GL_CULL_FACE)
                val tex = n.mat.texture
                if (tex != null) {
                    tex.bind(0)
                    s.setUniformi("u_useTex", 1)
                    s.setUniformi("u_tex", 0)
                } else {
                    s.setUniformi("u_useTex", 0)
                }
                s.setUniformMatrix("u_model", n.worldMatrix)
                s.setUniformf("u_baseColor", n.mat.colorLinear)
                s.setUniformf("u_opacity", n.mat.opacity)
                if (cnt > 0) n.mesh.render(s, GL20.GL_TRIANGLES, 0, cnt) else n.mesh.render(s, GL20.GL_TRIANGLES)
            }
            Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        }

        // 5. Optional Wireframe topology overlay
        if (showWireframe && stoneDrawList.isNotEmpty()) {
            val ws = ctx.wireShader
            ws.bind()
            ws.setUniformMatrix("u_projView", projView)
            for (i in 0 until stoneDrawList.size) {
                val n = stoneDrawList[i]
                ws.setUniformMatrix("u_model", n.worldMatrix)
                n.geo.wireMesh.render(ws, GL20.GL_LINES)
            }
        }

        Gdx.gl.glDepthMask(true)
        Gdx.gl.glDisable(GL20.GL_BLEND)
    }

    /** Raycasts interactive levers and laser turret against the currently prepared draw lists. */
    fun pickInteractive(ray: Ray): PickResult? {
        var bestDist2 = Float.MAX_VALUE
        var best: PickResult? = null

        fun testBox(localBB: BoundingBox, worldMat: Matrix4, leverIdx: Int?, isTurret: Boolean) {
            if (leverIdx == null && !isTurret) return
            tmpBox.set(localBB).mul(worldMat)
            if (Intersector.intersectRayBounds(ray, tmpBox, tmpHit)) {
                val d2 = ray.origin.dst2(tmpHit)
                if (d2 < bestDist2) {
                    bestDist2 = d2
                    best = if (leverIdx != null) PickResult.Lever(leverIdx) else PickResult.LaserTurret
                }
            }
        }

        for (n in stoneDrawList) testBox(n.geo.boundingBox, n.worldMatrix, n.leverIndex, n.isLaserTurret)
        for (n in opaqueStdList) testBox(n.localBounds, n.worldMatrix, n.leverIndex, n.isLaserTurret)
        for (n in transStdList) testBox(n.localBounds, n.worldMatrix, n.leverIndex, n.isLaserTurret)
        return best
    }

    override fun dispose() {
        for (g in ownedCarvedGeos) g.dispose()
        for (m in ownedMeshes) m.dispose()
    }

    sealed class PickResult {
        data class Lever(val index: Int) : PickResult()
        data object LaserTurret : PickResult()
    }

    companion object {
        val STRUCTURE_KEYS = listOf(
            "conduit", "sun_magnifier", "splitter", "seal_obelisk", "shutter_gate", "launch_pad",
            "sword_altar", "core_cradle", "solar_harpoon",
            "floor_stairs", "wall_corner", "desert_props",
            "gears", "laser", "plate", "platform", "crate", "wall", "arch", "capital", "small", "ruin",
        )

        val GEAR_LEVER_PAIRS = arrayOf(
            intArrayOf(0, 1),
            intArrayOf(1, 2),
            intArrayOf(0, 2),
        )

        const val LIFT_SPEED = 1.6f

        private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
            val t = MathUtils.clamp((x - edge0) / (edge1 - edge0), 0f, 1f)
            return t * t * (3f - 2f * t)
        }
    }
}
