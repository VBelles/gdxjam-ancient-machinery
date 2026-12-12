package jam.colossusawake.game

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.math.collision.BoundingBox
import com.badlogic.gdx.utils.Disposable
import jam.colossusawake.render.DrawBounds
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
class StandardMaterial(
    val colorLinear: Vector3,
    val emissiveLinear: Vector3 = Vector3(0f, 0f, 0f),
    var emissiveIntensity: Float = 0f,
    var roughness: Float = 0.25f,
    var metalness: Float = 0.1f,
    var opacity: Float = 1.0f,
    var doubleSided: Boolean = false,
)

/** Material descriptor for unlit Basic meshes (laser core + halo + trail). */
class BasicMaterial(
    val colorLinear: Vector3,
    var opacity: Float = 1.0f,
    var doubleSided: Boolean = false,
    var texture: Texture? = null,
)

/** Lightweight hierarchical transform node. */
open class SceneNode {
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

    /** Stone pieces of this node take part in [CollisionWorld] while true. */
    var collidable = true

    fun setCollidableSubtree(value: Boolean) {
        collidable = value
        for (i in 0 until children.size) children[i].setCollidableSubtree(value)
    }

    val children = ArrayList<SceneNode>()
    val localMatrix = Matrix4()
    val worldMatrix = Matrix4()

    fun add(child: SceneNode): SceneNode {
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

    internal fun updateWorldMatrix(parentWorld: Matrix4?) {
        localMatrix.idt().translate(position)
        if (useQuaternion) {
            localMatrix.rotate(quaternion)
        } else {
            if (rotX != 0f) localMatrix.rotateRad(Vector3.X, rotX)
            if (rotY != 0f) localMatrix.rotateRad(Vector3.Y, rotY)
            if (rotZ != 0f) localMatrix.rotateRad(Vector3.Z, rotZ)
        }
        localMatrix.scale(scale.x, scale.y, scale.z)

        if (parentWorld != null) {
            worldMatrix.set(parentWorld).mul(localMatrix)
        } else {
            worldMatrix.set(localMatrix)
        }
    }

    fun updateWorldMatrices(parentWorld: Matrix4?) {
        updateWorldMatrix(parentWorld)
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
class StoneNode(
    val geo: CarvedGeometry,
    val baseColorLinear: Vector3,
    val roughness: Float = 0.87f,
    val metalness: Float = 0.02f,
    val castShadow: Boolean = true,
) : SceneNode() {
    internal var batch: ArrayList<StoneNode>? = null
    internal var runeGlow = 0f
    internal val worldBounds = DrawBounds()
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

/** Static mesh bounds follow the node transform. Cloth and trails stream world-space vertices. */
abstract class MeshNode(val mesh: Mesh, private val localBounds: BoundingBox?) : SceneNode() {
    private val worldBounds = DrawBounds()

    internal val staticGeometry get() = localBounds != null

    fun updateBounds() {
        if (localBounds != null) worldBounds.update(localBounds, worldMatrix)
    }

    fun inView(camera: Camera): Boolean = localBounds == null || worldBounds.inView(camera)
}

/** Standard / emissive PBR mesh node (runes, crystals, ticks, glowing keystones). */
class StandardNode(
    mesh: Mesh,
    val mat: StandardMaterial,
    val castShadow: Boolean = false,
    localBounds: BoundingBox? = mesh.calculateBoundingBox(),
) : MeshNode(mesh, localBounds)

/** Unlit basic mesh node (laser core, halo cylinders, and sword trail). */
class BasicNode(
    mesh: Mesh,
    val mat: BasicMaterial,
    var drawIndexCount: Int = -1,
) : MeshNode(mesh, if (drawIndexCount < 0) mesh.calculateBoundingBox() else null)

/** Point light attached to a SceneNode transform. */
class LightNode(
    val colorLinear: Vector3,
    var intensity: Float,
    val distance: Float,
) : SceneNode() {
    internal val light = PointLight(colorLinear = colorLinear, distance = distance)
}

class AnimatedPlatform(
    val movingGrp: SceneNode,
    val baseY: Float,
    var liftHeight: Float,
    var curLift: Float = 0f,
    val slabGlowMat: StandardMaterial,
    val socketGlowMat: StandardMaterial,
    val liftLight: LightNode,
)

class AnimatedCrate(
    val runeMat: StandardMaterial,
    val glowLight: LightNode,
)

class AnimatedPlate(
    val slabGrp: SceneNode,
    val demoCrate: SceneNode,
    val demoCrateRuneMat: StandardMaterial,
    var curProgress: Float = 0f,
    val plateGlowMat: StandardMaterial,
    val plateLight: LightNode,
)

class AnimatedLaser(
    val turretGrp: SceneNode,
    val crystal: SceneNode?,
    val outBeams: List<SceneNode>,
    val inBeam: SceneNode?,
    val laserGlowMat: StandardMaterial,
    val laserLight: LightNode,
    val runeMat: StandardMaterial? = null,
    val rotSpeed: Float = 9.0f,
    val crystalSpeed: Float = 1.4f,
    var stepIndex: Int = 0,
    var curAngle: Float = 0f,
)

class LeverHandleAnim(
    val handleGrp: SceneNode,
    var curRotY: Float = 0f,
    var targetRotY: Float = 0f,
)

class AnimatedGearPuzzle(
    val ringGroups: List<SceneNode>,
    val ringSteps: IntArray = intArrayOf(0, 0, 0),
    val curAngles: FloatArray = floatArrayOf(0f, 0f, 0f),
    val targetAngles: FloatArray = floatArrayOf(0f, 0f, 0f),
    val indicatorMats: List<StandardMaterial>,
    val indicatorNodes: List<SceneNode>,
    val leverHandles: List<LeverHandleAnim>,
    val solvedLight: LightNode,
)

/** Builds, animates and draws the low-poly temple pieces and mechanisms. */
class Structures : Disposable {
    private val ownedCarvedGeos = ArrayList<CarvedGeometry>()
    private val ownedMeshes = ArrayList<Mesh>()

    val animatedPlatforms = ArrayList<AnimatedPlatform>()
    val animatedCrates = ArrayList<AnimatedCrate>()
    val animatedPlates = ArrayList<AnimatedPlate>()
    val animatedLasers = ArrayList<AnimatedLaser>()
    internal var lastObeliskBeam: SceneNode? = null
    internal var lastSunBeams: List<SceneNode> = emptyList()
    internal var lastCradleBeams: List<SceneNode> = emptyList()
    internal var lastCradleCore: SceneNode? = null
    val animatedGearPuzzles = ArrayList<AnimatedGearPuzzle>()
    private val animUpdaters = ArrayList<(dt: Float, t: Float, pulse: Float, mechActive: Boolean) -> Unit>()

    /** Sword node of the most recently built sword altar. */
    var altarSword: SceneNode? = null
        private set

    /** Stone pieces gathered by the last [prepareDrawLists] (used to build collision boxes). */
    val stoneNodes: List<StoneNode> get() = stoneDrawList

    // Reusable scratch collections for rendering & picking
    // Geometry is generated deterministically from the ordered planes. Group only stones
    // with identical shading inputs, keeping their transforms and collisions independent.
    private data class StoneKey(
        val planes: List<PlaneSpec>, val joint: PlaneSpec?, val minY: Float, val maxY: Float,
        val color: Vector3, val roughness: Float, val metalness: Float,
    )
    // Materials animate independently. Group by object identity, never by current colour or opacity.
    private class MaterialGroup<M, N : MeshNode>(val material: M) {
        val byMesh = HashMap<Mesh, ArrayList<N>>()
        val active = ArrayList<ArrayList<N>>()
    }

    private class OpaqueBatches<M : Any, N : MeshNode> {
        private val byMaterial = HashMap<M, MaterialGroup<M, N>>()
        val active = ArrayList<MaterialGroup<M, N>>()

        fun add(material: M, node: N) {
            val group = byMaterial.getOrPut(material) { MaterialGroup(material) }
            val batch = group.byMesh.getOrPut(node.mesh) { ArrayList() }
            if (group.active.isEmpty()) active.add(group)
            if (batch.isEmpty()) group.active.add(batch)
            batch.add(node)
        }

        fun clear() {
            for (group in active) {
                for (batch in group.active) batch.clear()
                group.active.clear()
            }
            active.clear()
        }
    }

    private val stoneGroups = HashMap<StoneKey, ArrayList<StoneNode>>()
    private val activeGroups = ArrayList<ArrayList<StoneNode>>()
    private val models = FloatArray(Shaders.MODEL_BATCH_SIZE * 16)
    private val stoneDrawList = ArrayList<StoneNode>(64)
    private val opaqueStd = OpaqueBatches<StandardMaterial, StandardNode>()
    private val transStdList = ArrayList<StandardNode>(16)
    private val opaqueBasic = OpaqueBatches<BasicMaterial, BasicNode>()
    private val transBasicList = ArrayList<BasicNode>(8)
    private val tmpVec = Vector3()

    fun buildStructure(key: String): SceneNode? = when (key) {
        "sun_magnifier" -> buildSunMagnifier()
        "splitter" -> buildLaserSplitter()
        "seal_obelisk" -> buildSealObelisk()
        "shutter_gate" -> buildShutterGate()
        "sword_altar" -> buildSwordAltar()
        "core_cradle" -> buildCoreCradle()
        "solar_harpoon" -> buildSolarHarpoon()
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
        parent: SceneNode,
        geo: CarvedGeometry,
        pos: Vector3 = Vector3(),
        rotX: Float = 0f,
        rotY: Float = 0f,
        rotZ: Float = 0f,
        tintHex: Int = Colors.BASE_STONE_HEX,
        toneShift: Float = 0f,
        roughness: Float = 0.87f,
        explode: Vector3 = Vector3(),
    ): StoneNode {
        val node = StoneNode(
            geo = geo,
            baseColorLinear = Colors.hexToLinear(tintHex, toneShift),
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

    private fun createGlowMat(hexColor: Int, intensity: Float = 1.6f, opacity: Float = 1.0f): StandardMaterial {
        val c = Colors.hexToLinear(hexColor)
        return StandardMaterial(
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
    ): SceneNode {
        val grp = SceneNode()
        val coreMesh = track(PolyhedronBuilder.createCylinderMesh(radius, radius, length, 8))
        grp.add(
            BasicNode(coreMesh, BasicMaterial(Colors.hexToLinear(coreHex), 1.0f)).apply {
                rotX = (PI * 0.5).toFloat()
                position.set(0f, 0f, length * 0.5f)
            },
        )
        val haloMesh = track(PolyhedronBuilder.createCylinderMesh(radius * 2.5f, radius * 2.5f, length, 8))
        grp.add(
            BasicNode(haloMesh, BasicMaterial(Colors.hexToLinear(colorHex), 0.42f)).apply {
                rotX = (PI * 0.5).toFloat()
                position.set(0f, 0f, length * 0.5f)
            },
        )
        return grp
    }

    private fun buildSunMagnifier(): SceneNode {
        val group = SceneNode()

        val baseGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.72f, d = 1.72f, h = 0.34f, taperX = -0.06f, bevelV = 0.08f, bevelTop = 0.05f, bevelBot = 0.02f))
        addStonePiece(group, baseGeo, pos = Vector3(0f, 0.17f, 0f), toneShift = -0.04f, explode = Vector3(0f, -0.2f, 0f))

        val pedGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.24f, d = 1.24f, h = 0.82f, taperX = -0.05f, bevelV = 0.065f, bevelTop = 0.04f, bevelBot = 0.02f))
        addStonePiece(group, pedGeo, pos = Vector3(0f, 0.75f, 0f), toneShift = -0.01f, explode = Vector3(0f, 0.05f, 0f))

        val goldCollarGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.32f, d = 1.32f, h = 0.14f, bevelV = 0.04f, bevelTop = 0.025f, bevelBot = 0.025f))
        addStonePiece(group, goldCollarGeo, pos = Vector3(0f, 1.23f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.28f, 0f))

        val armGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.28f, d = 0.44f, h = 1.12f, taperX = -0.06f, bevelV = 0.035f, bevelTop = 0.03f, bevelBot = 0.02f))
        for (sx in floatArrayOf(-0.78f, 0.78f)) {
            addStonePiece(group, armGeo, pos = Vector3(sx, 1.72f, -0.08f), toneShift = 0.015f, explode = Vector3(sx * 0.45f, 0.45f, 0f))
        }

        val ringGrp = SceneNode().apply {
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
                tintHex = Colors.GOLD_HEX,
                roughness = 0.5f,
                explode = Vector3(cos(ang) * 0.35f, sin(ang) * 0.35f + 0.45f, 0f),
            )
        }

        val solarMat = createGlowMat(0xffb830, 2.1f)
        val lensMat = StandardMaterial(
            colorLinear = Colors.hexToLinear(0xffd26a),
            emissiveLinear = Colors.hexToLinear(0xff9a1f),
            emissiveIntensity = 1.4f,
            roughness = 0.15f,
            metalness = 0.1f,
            opacity = 0.86f,
        )
        val lensMesh = track(PolyhedronBuilder.createCylinderMesh(0.54f, 0.54f, 0.14f, 8))
        ringGrp.add(StandardNode(lensMesh, lensMat).apply { rotX = (PI * 0.5).toFloat() })

        val sunCoreMesh = track(PolyhedronBuilder.createOctahedronMesh(0.20f))
        val sunCore = StandardNode(sunCoreMesh, solarMat)
        ringGrp.add(sunCore)

        val nozzleGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.44f, d = 0.52f, h = 0.34f, taperX = -0.08f, bevelV = 0.035f, bevelTop = 0.025f, bevelBot = 0.02f))
        addStonePiece(group, nozzleGeo, pos = Vector3(0f, 1.50f, 0.62f), tintHex = Colors.GOLD_HEX, roughness = 0.52f, explode = Vector3(0f, 0.35f, 0.45f))
        val emitGemMesh = track(PolyhedronBuilder.createBoxMesh(0.24f, 0.16f, 0.08f))
        group.add(StandardNode(emitGemMesh, solarMat).apply { position.set(0f, 1.50f, 0.88f) })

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

        val sunPt = LightNode(Colors.hexToLinear(0xffaa2b), 2.6f, 8.0f).apply {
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

    private fun buildLaserSplitter(): SceneNode {
        val group = SceneNode()

        val pedGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.52f, d = 1.52f, h = 0.56f, taperX = -0.04f, bevelV = 0.075f, bevelTop = 0.05f, bevelBot = 0.025f))
        addStonePiece(group, pedGeo, pos = Vector3(0f, 0.28f, 0f), toneShift = -0.02f, explode = Vector3(0f, -0.18f, 0f))

        val runeMat = createGlowMat(0x36efff, 1.45f)
        val hBarMesh = track(PolyhedronBuilder.createBoxMesh(0.56f, 0.05f, 0.02f))
        val diaMesh = track(PolyhedronBuilder.createBoxMesh(0.13f, 0.13f, 0.025f))
        for (i in 0 until 4) {
            val face = SceneNode().apply { rotY = i * (PI * 0.5).toFloat() }
            face.add(StandardNode(hBarMesh, runeMat).apply { position.set(0f, 0.28f, 0.762f) })
            face.add(StandardNode(diaMesh, runeMat).apply { rotZ = (PI * 0.25).toFloat(); position.set(-0.14f, 0.28f, 0.765f) })
            face.add(StandardNode(diaMesh, runeMat).apply { rotZ = (PI * 0.25).toFloat(); position.set(0.14f, 0.28f, 0.765f) })
            group.add(face)
        }

        val turretGrp = SceneNode().apply { position.set(0f, 0.56f, 0f) }
        group.add(turretGrp)

        val collarGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.62f, h = 0.16f, bevelTop = 0.025f, bevelBot = 0.02f))
        addStonePiece(turretGrp, collarGeo, pos = Vector3(0f, 0.08f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.18f, 0f))

        val strutGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.15f, d = 0.15f, h = 0.48f, bevelV = 0.025f, bevelTop = 0.015f, bevelBot = 0.015f))
        for (i in 0 until 4) {
            val ang = i * (PI * 0.5).toFloat() + (PI * 0.25).toFloat()
            addStonePiece(
                turretGrp, strutGeo,
                pos = Vector3(cos(ang) * 0.41f, 0.40f, sin(ang) * 0.41f),
                rotY = ang,
                tintHex = Colors.DARK_STONE_HEX,
                explode = Vector3(cos(ang) * 0.28f, 0.42f, sin(ang) * 0.28f),
            )
        }

        val laserGlowMat = createGlowMat(0xff5226, 2.2f)
        val crystalMesh = track(PolyhedronBuilder.createOctahedronMesh(0.28f))
        val crystalMat = StandardMaterial(
            colorLinear = Colors.hexToLinear(0xff9a5c),
            emissiveLinear = Colors.hexToLinear(0xff3d14),
            emissiveIntensity = 1.5f,
            roughness = 0.15f,
            metalness = 0.15f,
            opacity = 0.88f,
        )
        val crystal = StandardNode(crystalMesh, crystalMat).apply {
            position.set(0f, 0.40f, 0f)
            scale.set(1.0f, 1.25f, 1.0f)
        }
        turretGrp.add(crystal)

        val crown1Geo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.60f, h = 0.12f, bevelTop = 0.02f, bevelBot = 0.02f))
        addStonePiece(turretGrp, crown1Geo, pos = Vector3(0f, 0.70f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.72f, 0f))
        val domeGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.48f, h = 0.20f, taper = -0.25f, bevelTop = 0.035f, bevelBot = 0.02f))
        addStonePiece(turretGrp, domeGeo, pos = Vector3(0f, 0.86f, 0f), toneShift = 0.02f, explode = Vector3(0f, 0.96f, 0f))

        val lBar1Mesh = track(PolyhedronBuilder.createBoxMesh(0.08f, 0.035f, 0.30f))
        val lBar2Mesh = track(PolyhedronBuilder.createBoxMesh(0.30f, 0.035f, 0.08f))
        turretGrp.add(StandardNode(lBar1Mesh, laserGlowMat).apply { position.set(0f, 0.975f, 0.11f) })
        turretGrp.add(StandardNode(lBar2Mesh, laserGlowMat).apply { position.set(0.11f, 0.975f, 0f) })

        val jTopGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.34f, d = 0.46f, h = 0.11f, bevelV = 0.025f, bevelTop = 0.02f, bevelBot = 0.015f))
        val jBotGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.34f, d = 0.46f, h = 0.11f, bevelV = 0.025f, bevelTop = 0.015f, bevelBot = 0.02f))
        val lensMesh = track(PolyhedronBuilder.createBoxMesh(0.24f, 0.10f, 0.08f))
        val outBeams = ArrayList<SceneNode>(2)
        for (ry in floatArrayOf(0f, (PI * 0.5).toFloat())) {
            val nozzle = SceneNode().apply { rotY = ry }
            turretGrp.add(nozzle)
            addStonePiece(nozzle, jTopGeo, pos = Vector3(0f, 0.49f, 0.52f), tintHex = Colors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.55f, 0.35f))
            addStonePiece(nozzle, jBotGeo, pos = Vector3(0f, 0.31f, 0.52f), tintHex = Colors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.32f, 0.35f))
            nozzle.add(StandardNode(lensMesh, laserGlowMat).apply { position.set(0f, 0.40f, 0.72f) })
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
        val ptLight = LightNode(Colors.hexToLinear(0xff4a1c), 2.3f, 6.5f).apply {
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

    private fun buildSealObelisk(): SceneNode {
        val group = SceneNode()

        val baseGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.12f, h = 0.32f, taper = -0.08f, bevelTop = 0.04f, bevelBot = 0.02f))
        addStonePiece(group, baseGeo, pos = Vector3(0f, 0.16f, 0f), toneShift = -0.04f, explode = Vector3(0f, -0.2f, 0f))

        val coreGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.74f, d = 0.74f, h = 2.35f, taperX = -0.14f, bevelV = 0.05f, bevelTop = 0.03f, bevelBot = 0.02f))
        addStonePiece(group, coreGeo, pos = Vector3(0f, 1.48f, 0f), tintHex = Colors.DARK_STONE_HEX, explode = Vector3(0f, 0.15f, 0f))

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
                StandardNode(slitMesh, sealMat).apply {
                    position.set(sin(slitAng) * 0.36f, 1.45f, cos(slitAng) * 0.36f)
                    rotY = slitAng
                },
            )
        }

        val collarGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.58f, h = 0.18f, bevelTop = 0.03f, bevelBot = 0.025f))
        addStonePiece(group, collarGeo, pos = Vector3(0f, 2.72f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.58f, 0f))

        val prongGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.14f, d = 0.18f, h = 0.56f, taperX = -0.2f, bevelV = 0.02f, bevelTop = 0.02f, bevelBot = 0.015f))
        for (i in 0 until 4) {
            val ang = i * (PI * 0.5).toFloat() + (PI * 0.25).toFloat()
            addStonePiece(
                group, prongGeo,
                pos = Vector3(cos(ang) * 0.36f, 3.05f, sin(ang) * 0.36f),
                rotY = -ang,
                rotZ = 0.18f,
                tintHex = Colors.GOLD_HEX,
                roughness = 0.52f,
                explode = Vector3(cos(ang) * 0.35f, 0.85f, sin(ang) * 0.35f),
            )
        }

        val crystalMesh = track(PolyhedronBuilder.createOctahedronMesh(0.32f))
        val crystal = StandardNode(crystalMesh, sealMat).apply {
            position.set(0f, 3.16f, 0f)
            scale.set(0.85f, 1.4f, 0.85f)
        }
        group.add(crystal)

        val stubGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.44f, d = 0.85f, h = 0.12f, bevelV = 0.02f, bevelTop = 0.02f, bevelBot = 0.01f))
        addStonePiece(group, stubGeo, pos = Vector3(0f, 0.06f, 1.32f), toneShift = -0.02f, explode = Vector3(0f, 0f, 0.45f))
        val stubLineMesh = track(PolyhedronBuilder.createBoxMesh(0.11f, 0.03f, 0.84f))
        group.add(StandardNode(stubLineMesh, sealMat).apply { position.set(0f, 0.125f, 1.32f) })

        val inBeam = createLaserBeam(3.2f, 0xff5a22, 0xfff0d4, 0.03f).apply {
            rotY = (PI * 0.5).toFloat()
            position.set(-3.2f, 3.16f, 0f)
        }
        group.add(inBeam)
        lastObeliskBeam = inBeam

        val obLight = LightNode(Colors.hexToLinear(0x36efff), 2.4f, 8.0f).apply {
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

    private fun buildShutterGate(): SceneNode {
        val group = SceneNode()

        val baseGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.92f, d = 1.04f, h = 0.34f, taperX = -0.04f, bevelV = 0.05f, bevelTop = 0.04f, bevelBot = 0.02f))
        val jambGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.72f, d = 0.84f, h = 2.52f, taperX = -0.02f, bevelV = 0.055f, bevelTop = 0.035f, bevelBot = 0.02f))
        val capGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.86f, d = 0.96f, h = 0.22f, bevelV = 0.04f, bevelTop = 0.03f, bevelBot = 0.02f))
        for (px in floatArrayOf(-PuzzleWorld.CELL, PuzzleWorld.CELL)) {
            val s = kotlin.math.sign(px)
            addStonePiece(group, baseGeo, pos = Vector3(px, 0.17f, 0f), toneShift = -0.04f, explode = Vector3(s * 0.4f, -0.1f, 0f))
            addStonePiece(group, jambGeo, pos = Vector3(px, 1.60f, 0f), toneShift = -0.01f, explode = Vector3(s * 0.4f, 0.15f, 0f))
            addStonePiece(group, capGeo, pos = Vector3(px, 2.97f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.58f, explode = Vector3(s * 0.4f, 0.4f, 0f))
        }

        val lintelGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 5f, d = 0.96f, h = 0.46f, taperX = 0.03f, bevelV = 0.06f, bevelTop = 0.05f, bevelBot = 0.035f))
        addStonePiece(group, lintelGeo, pos = Vector3(0f, 3.31f, 0f), toneShift = 0.02f, explode = Vector3(0f, 0.85f, 0f))

        val sillGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 3.26f, d = 0.72f, h = 0.14f, bevelV = 0.03f, bevelTop = 0.025f, bevelBot = 0.01f))
        addStonePiece(group, sillGeo, pos = Vector3(0f, 0.07f, 0f), tintHex = Colors.DARK_STONE_HEX, explode = Vector3(0f, -0.18f, 0f))

        val gateGlowMat = createGlowMat(0x36efff, 1.7f)
        val sillLightMesh = track(PolyhedronBuilder.createBoxMesh(3.1f, 0.03f, 0.34f))
        group.add(StandardNode(sillLightMesh, gateGlowMat).apply { position.set(0f, 0.145f, 0f) })

        val doorGrp = SceneNode()
        group.add(doorGrp)

        val slabGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 3.28f, d = 0.32f, h = 2.74f, bevelV = 0.045f, bevelTop = 0.04f, bevelBot = 0.02f))
        val door = addStonePiece(doorGrp, slabGeo, pos = Vector3(0f, 1.51f, 0f), toneShift = 0.01f, explode = Vector3(0f, 0.35f, 0.65f))

        val bandGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 3.32f, d = 0.39f, h = 0.12f, bevelV = 0.02f, bevelTop = 0.015f, bevelBot = 0.015f))
        for (hy in floatArrayOf(0.85f, 2.15f)) {
            addStonePiece(doorGrp, bandGeo, pos = Vector3(0f, hy, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.58f)
        }
        // A bronze bezel surrounds the darker socket. The crystal has a separate
        // luminous core so its facets stay visible even when the shutter is powered.
        val bezel = track(PolyhedronBuilder.createBoxMesh(0.68f, 0.68f, 0.08f))
        val socket = track(PolyhedronBuilder.createBoxMesh(0.57f, 0.57f, 0.06f))
        val gem = track(PolyhedronBuilder.createOctahedronMesh(0.34f))
        val bronze = StandardMaterial(Colors.hexToLinear(0xe0aa53), roughness = 0.4f, metalness = 0.32f)
        val inset = StandardMaterial(Colors.hexToLinear(0x30292b), roughness = 0.55f, metalness = 0.42f)
        val crystal = createGlowMat(0x09adcb)
        val heart = createGlowMat(0x54faff)
        val wing = track(PolyhedronBuilder.createBoxMesh(0.78f, 0.065f, 0.055f))
        val pin = track(PolyhedronBuilder.createBoxMesh(0.115f, 0.115f, 0.065f))
        for (side in floatArrayOf(-1f, 1f)) {
            val face = SceneNode().apply {
                position.set(0f, 1.5f, side * 0.16f)
                if (side < 0f) rotY = MathUtils.PI
            }
            doorGrp.add(face)
            for (sign in floatArrayOf(-1f, 1f)) {
                face.add(StandardNode(wing, bronze).apply { position.set(sign * 0.86f, 0f, 0.02f) })
                face.add(StandardNode(pin, bronze).apply {
                    rotZ = MathUtils.PI / 4f
                    position.set(sign * 1.28f, 0f, 0.025f)
                })
            }
            face.add(StandardNode(bezel, bronze).apply { rotZ = MathUtils.PI / 4f; position.z = 0.03f })
            face.add(StandardNode(socket, inset).apply { rotZ = MathUtils.PI / 4f; position.z = 0.08f })
            face.add(StandardNode(gem, crystal).apply { position.z = 0.11f; scale.z = 0.52f })
            face.add(StandardNode(gem, heart).apply { position.z = 0.212f; scale.set(0.4f, 0.4f, 0.34f) })
        }

        var openProgress = 0f
        animUpdaters.add { dt, _, pulse, mechActive ->
            val target = if (mechActive) 1f else 0f
            openProgress = MathUtils.lerp(openProgress, target, 1f - exp(-4.5f * dt))
            doorGrp.position.y = -openProgress * 2.62f
            doorGrp.scale.y = MathUtils.lerp(1f, 0.06f, max(0f, (openProgress - 0.72f) / 0.28f))
            doorGrp.visible = openProgress < 0.995f
            gateGlowMat.emissiveIntensity = if (mechActive) 2.4f * pulse else 0.25f
            door.runeGlow = if (mechActive) 1.7f * pulse else 0.60f * pulse
            crystal.emissiveIntensity = if (mechActive) 3.4f * pulse else 1.35f * pulse
            heart.emissiveIntensity = if (mechActive) 5f else 2.1f * pulse
        }
        return group
    }

    private fun buildSwordAltar(): SceneNode {
        val group = SceneNode()

        val tier1Geo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 2.35f, h = 0.28f, taper = -0.05f, bevelTop = 0.045f, bevelBot = 0.02f))
        addStonePiece(group, tier1Geo, pos = Vector3(0f, 0.14f, 0f), toneShift = -0.04f, explode = Vector3(0f, -0.2f, 0f))

        val tier2Geo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.72f, h = 0.26f, taper = -0.06f, bevelTop = 0.04f, bevelBot = 0.02f))
        addStonePiece(group, tier2Geo, pos = Vector3(0f, 0.41f, 0f), toneShift = -0.015f, explode = Vector3(0f, 0.05f, 0f))

        val plinthGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.86f, h = 0.56f, taper = -0.14f, bevelTop = 0.055f, bevelBot = 0.02f))
        addStonePiece(group, plinthGeo, pos = Vector3(0f, 0.82f, 0f), toneShift = 0.02f, explode = Vector3(0f, 0.32f, 0f))

        val goldRingGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.92f, h = 0.10f, bevelTop = 0.02f, bevelBot = 0.02f))
        addStonePiece(group, goldRingGeo, pos = Vector3(0f, 0.62f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.52f, explode = Vector3(0f, 0.22f, 0f))

        val sealColors = intArrayOf(0x36efff, 0xffcf33, 0xff584a, 0x6cff9e)
        val sealMats = ArrayList<StandardMaterial>(4)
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
                tintHex = Colors.DARK_STONE_HEX,
                explode = Vector3(cos(ang) * 0.55f, 0.25f, sin(ang) * 0.55f),
            )
            val sMat = createGlowMat(sealColors[i], 1.9f)
            sealMats.add(sMat)
            group.add(StandardNode(gemMesh, sMat).apply { position.set(px, 0.84f, pz) })
        }

        val swordGrp = SceneNode().apply {
            position.set(0f, 1.06f, 0f)
            basePos = Vector3(0f, 1.06f, 0f)
            explodeVec = Vector3(0f, 1.1f, 0f)
        }
        group.add(swordGrp)

        altarSword = swordGrp
        val relic = RelicSword.build(swordGrp, ::track, ::track)
        val bladeMat = relic.bladeMat
        val swordGlowMat = relic.glowMat

        val altarLight = LightNode(Colors.hexToLinear(0x66e8ff), 2.4f, 8.5f).apply {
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

    private fun buildCoreCradle(): SceneNode {
        val group = SceneNode()

        val b1Geo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.56f, h = 0.34f, taper = -0.06f, bevelTop = 0.045f, bevelBot = 0.02f))
        addStonePiece(group, b1Geo, pos = Vector3(0f, 0.17f, 0f), toneShift = -0.04f, explode = Vector3(0f, -0.2f, 0f))
        val b2Geo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.12f, h = 0.32f, taper = -0.08f, bevelTop = 0.04f, bevelBot = 0.02f))
        addStonePiece(group, b2Geo, pos = Vector3(0f, 0.50f, 0f), toneShift = -0.01f, explode = Vector3(0f, 0.05f, 0f))

        val lowerArmGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.44f, d = 0.52f, h = 1.55f, taperX = -0.1f, bevelV = 0.045f, bevelTop = 0.03f, bevelBot = 0.02f))
        val upperTipGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.34f, d = 0.42f, h = 1.24f, taperX = -0.25f, bevelV = 0.04f, bevelTop = 0.035f, bevelBot = 0.02f))
        for (i in 0 until 3) {
            val armGrp = SceneNode().apply { rotY = i * (PI * 2.0 / 3.0).toFloat() }
            group.add(armGrp)
            addStonePiece(armGrp, lowerArmGeo, pos = Vector3(0f, 1.32f, 0.86f), rotX = -0.14f, toneShift = 0.01f, explode = Vector3(0f, 0.25f, 0.55f))
            addStonePiece(armGrp, upperTipGeo, pos = Vector3(0f, 2.52f, 0.68f), rotX = 0.22f, tintHex = Colors.GOLD_HEX, roughness = 0.52f, explode = Vector3(0f, 0.65f, 0.65f))
        }

        val coreMat = createGlowMat(0x52f2ff, 2.3f)
        val coreMesh = track(PolyhedronBuilder.createOctahedronMesh(0.46f))
        val core = StandardNode(coreMesh, coreMat).apply {
            position.set(0f, 2.32f, 0f)
            scale.set(0.85f, 1.35f, 0.85f)
        }
        group.add(core)
        lastCradleCore = core

        val orbitMesh = track(PolyhedronBuilder.createTorusMesh(0.72f, 0.045f, 6, 12))
        val orbitMat = StandardMaterial(Colors.hexToLinear(Colors.GOLD_HEX), roughness = 0.45f, metalness = 0.4f)
        val orbitRing = StandardNode(orbitMesh, orbitMat).apply { position.set(0f, 2.32f, 0f) }
        group.add(orbitRing)

        val beams = ArrayList<SceneNode>(3)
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
        val skyBeacon = SceneNode().apply {
            position.y = 2.32f
            visible = false
        }
        group.add(skyBeacon)
        fun column(base: Float, top: Float, color: Int, opacity: Float) {
            val mesh = track(PolyhedronBuilder.createCylinderMesh(top, base, 96f, 10))
            skyBeacon.add(BasicNode(mesh, BasicMaterial(Colors.hexToLinear(color), opacity)).apply { position.y = 48f })
        }
        column(0.17f, 0.045f, 0xf2ffff, 1f)
        column(0.39f, 0.11f, 0x36efff, 0.52f)
        column(0.86f, 0.17f, 0x25cfff, 0.14f)
        val streams = StandardNode(track(PolyhedronBuilder.createBeaconStreams()),
            StandardMaterial(Colors.hexToLinear(0x64fcff), Colors.hexToLinear(0x32eaff), 2.1f,
                opacity = 0.76f, doubleSided = true))
        skyBeacon.add(streams)
        val waveMat = BasicMaterial(Colors.hexToLinear(0x94ffff), doubleSided = true)
        val wave = BasicNode(track(PolyhedronBuilder.createTorusMesh(1f, 0.026f, 4, 40)), waveMat)
        wave.rotX = MathUtils.PI * 0.5f
        skyBeacon.add(wave)
        var charge = 0f

        val cradleLight = LightNode(Colors.hexToLinear(0x36efff), 2.8f, 10.0f).apply {
            position.set(0f, 2.4f, 0.4f)
        }
        group.add(cradleLight)

        animUpdaters.add { dt, t, pulse, mechActive ->
            val active = mechActive && core.visible
            charge = if (active) min(1f, charge + dt * 1.55f) else 0f
            val surge = sin(charge * MathUtils.PI)
            core.rotY += dt * (0.35f + 1.45f * charge)
            core.position.y = 2.32f + sin(t * 2.2f) * 0.08f
            orbitRing.rotX += dt * (0.25f + 1.05f * charge)
            orbitRing.rotY = t * 0.9f
            for (b in beams) b.visible = active
            skyBeacon.visible = active
            if (active) {
                val width = 0.9f + 0.13f * pulse + 0.85f * surge
                skyBeacon.scale.set(width, charge * charge, width)
                streams.rotY = -t * 2.2f
                val u = (t * 0.56f) % 1f
                val radius = 0.52f + 1.5f * u
                wave.scale.set(radius, radius, 1f)
                wave.position.y = 9f * u
                waveMat.opacity = 0.65f * sin(u * MathUtils.PI)
            }
            coreMat.emissiveIntensity = if (active) 3f * pulse + 3f * surge else 0.25f
            cradleLight.intensity = if (active) 3.5f * pulse + 5f * surge else 0.2f
        }
        return group
    }

    private fun buildSolarHarpoon(): SceneNode {
        val group = SceneNode()

        val baseGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.56f, h = 0.34f, taper = -0.05f, bevelTop = 0.045f, bevelBot = 0.02f))
        addStonePiece(group, baseGeo, pos = Vector3(0f, 0.17f, 0f), toneShift = -0.04f, explode = Vector3(0f, -0.2f, 0f))

        val ringGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.24f, h = 0.18f, bevelTop = 0.03f, bevelBot = 0.02f))
        addStonePiece(group, ringGeo, pos = Vector3(0f, 0.43f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.05f, 0f))

        val turretGrp = SceneNode().apply { position.set(0f, 0.52f, 0f) }
        group.add(turretGrp)

        val mountGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.72f, d = 0.96f, h = 0.72f, taperX = -0.08f, bevelV = 0.05f, bevelTop = 0.035f, bevelBot = 0.02f))
        addStonePiece(turretGrp, mountGeo, pos = Vector3(0f, 0.36f, -0.1f), toneShift = -0.01f, explode = Vector3(0f, 0.18f, 0f))

        val carriage = SceneNode().apply {
            position.set(0f, 0.86f, 0.05f)
            rotX = -0.18f
        }
        turretGrp.add(carriage)

        val railGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.48f, d = 2.25f, h = 0.24f, bevelV = 0.035f, bevelTop = 0.025f, bevelBot = 0.02f))
        addStonePiece(carriage, railGeo, pos = Vector3(0f, 0f, 0.2f), tintHex = Colors.DARK_STONE_HEX, explode = Vector3(0f, 0.35f, 0.25f))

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
                tintHex = Colors.GOLD_HEX,
                roughness = 0.5f,
                explode = Vector3(side * 0.55f, 0.4f, 0.35f),
            )

            val tipLocal = Vector3(side * 0.65f, 0.10f, 0f).rotateRad(Vector3.Y, limbRotY)
            val pTip = Vector3(limbPos).add(tipLocal)
            carriage.add(StandardNode(pinMesh, solarMat).apply { position.set(pTip) })

            val dir = Vector3(pNock).sub(pTip)
            val cordLen = dir.len()
            val cordMesh = track(PolyhedronBuilder.createCylinderMesh(0.025f, 0.025f, cordLen, 6))
            carriage.add(
                StandardNode(cordMesh, solarMat).apply {
                    position.set(pTip).mulAdd(dir, 0.5f)
                    setFromUnitVectors(Vector3.Y, dir.nor())
                },
            )
        }

        val nockMesh = track(PolyhedronBuilder.createOctahedronMesh(0.08f))
        carriage.add(StandardNode(nockMesh, solarMat).apply { position.set(pNock) })

        turretGrp.markSubtree(laserTurret = true)

        val harpoonLight = LightNode(Colors.hexToLinear(0xffaa2b), 2.4f, 7.5f).apply {
            position.set(0f, 0.55f, 1.4f)
        }
        carriage.add(harpoonLight)

        animatedLasers.add(
            AnimatedLaser(
                turretGrp = turretGrp,
                crystal = null,
                outBeams = emptyList(),
                inBeam = null,
                laserGlowMat = solarMat,
                laserLight = harpoonLight,
                rotSpeed = 8.5f,
            ),
        )
        return group
    }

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

    private fun buildRockCluster(): SceneNode {
        val group = SceneNode()
        val specs = arrayOf(
            floatArrayOf(0f, 0f, 0.95f, 0.7f, 0.82f, 1.3f),
            floatArrayOf(1.25f, 0.5f, 0.55f, 0.42f, 0.5f, 4.1f),
            floatArrayOf(-0.9f, -0.7f, 0.4f, 0.3f, 0.36f, 7.3f),
            floatArrayOf(0.4f, -1.2f, 0.28f, 0.2f, 0.26f, 2.2f),
        )
        for ((i, sp) in specs.withIndex()) {
            val geo = makeBoulder(sp[2], sp[3], sp[4], sp[5])
            addStonePiece(group, geo, pos = Vector3(sp[0], sp[3] * 0.42f, sp[1]), tintHex = Colors.ROCK_HEX, toneShift = (i - 1) * 0.025f, rotY = sp[5])
        }
        return group
    }

    private fun buildCactusSet(): SceneNode {
        val group = SceneNode()
        val cactusMat = StandardMaterial(Colors.hexToLinear(Colors.CACTUS_HEX), roughness = 0.86f, metalness = 0.0f)
        val trunkMesh = track(PolyhedronBuilder.createFlutedCylinderMesh(0.24f, 0.21f, 2.04f, 8))
        val capMesh = track(PolyhedronBuilder.createFlutedCapMesh(0.24f, 8))
        val arm1Mesh = track(PolyhedronBuilder.createFlutedArmMesh(1f, 0.42f, 0.62f, 0.175f, 8))
        val arm2Mesh = track(PolyhedronBuilder.createFlutedArmMesh(-1f, 0.34f, 0.50f, 0.175f, 8))
        val saguaro = SceneNode()
        saguaro.add(StandardNode(trunkMesh, cactusMat, castShadow = true).apply { position.y = 1.02f })
        saguaro.add(StandardNode(capMesh, cactusMat, castShadow = true).apply { position.y = 2.04f })
        saguaro.add(StandardNode(arm1Mesh, cactusMat, castShadow = true).apply { position.set(0f, 1.05f, 0f) })
        saguaro.add(StandardNode(arm2Mesh, cactusMat, castShadow = true).apply { position.set(0f, 1.32f, 0f) })
        group.add(saguaro)
        val bMesh = track(PolyhedronBuilder.createBarrelCactusMesh(0.3f, 9))
        group.add(StandardNode(bMesh, cactusMat, castShadow = true).apply { position.set(1.1f, 0.2f, 0.5f) })
        val bMesh2 = track(PolyhedronBuilder.createBarrelCactusMesh(0.2f, 9))
        group.add(StandardNode(bMesh2, cactusMat, castShadow = true).apply { position.set(-0.9f, 0.13f, 0.8f) })
        return group
    }

    private fun buildDesertProps(): SceneNode {
        val group = SceneNode()

        addStonePiece(group, makeBoulder(1.18f, 0.88f, 0.96f, 1.2f), pos = Vector3(-1.85f, 0.36f, -0.35f), tintHex = Colors.ROCK_HEX, toneShift = -0.02f, explode = Vector3(-0.5f, 0.15f, 0f))
        addStonePiece(group, makeBoulder(0.68f, 0.52f, 0.62f, 3.7f), pos = Vector3(-1.05f, 0.20f, 0.55f), tintHex = Colors.ROCK_HEX, toneShift = 0.03f, explode = Vector3(-0.3f, 0.1f, 0.3f))
        addStonePiece(group, makeBoulder(0.45f, 0.34f, 0.42f, 6.4f), pos = Vector3(-2.45f, 0.14f, 0.62f), tintHex = Colors.ROCK_HEX, toneShift = -0.05f, explode = Vector3(-0.7f, 0.05f, 0.3f))

        val cactusMat = StandardMaterial(Colors.hexToLinear(Colors.CACTUS_HEX), roughness = 0.86f, metalness = 0.0f)
        val flowerMat = StandardMaterial(Colors.hexToLinear(0xe84a8a), roughness = 0.55f, metalness = 0.0f)

        val saguaro = SceneNode().apply {
            position.set(0.35f, 0f, -0.15f)
            basePos = Vector3(position)
            explodeVec = Vector3(0.1f, 0.25f, 0f)
        }
        group.add(saguaro)

        val trunkMesh = track(PolyhedronBuilder.createFlutedCylinderMesh(0.24f, 0.21f, 2.04f, 8))
        saguaro.add(StandardNode(trunkMesh, cactusMat, castShadow = true).apply { position.y = 1.02f })
        val capMesh = track(PolyhedronBuilder.createFlutedCapMesh(0.24f, 8))
        saguaro.add(StandardNode(capMesh, cactusMat, castShadow = true).apply { position.y = 2.04f })

        val arm1Mesh = track(PolyhedronBuilder.createFlutedArmMesh(1f, 0.42f, 0.62f, 0.175f, 8))
        saguaro.add(StandardNode(arm1Mesh, cactusMat, castShadow = true).apply { position.set(0f, 1.05f, 0f) })
        val arm2Mesh = track(PolyhedronBuilder.createFlutedArmMesh(-1f, 0.34f, 0.50f, 0.175f, 8))
        saguaro.add(StandardNode(arm2Mesh, cactusMat, castShadow = true).apply { position.set(0f, 1.32f, 0f) })

        val barrels = arrayOf(
            Triple(0.95f, 0.78f, 0.34f),
            Triple(0.48f, 0.96f, 0.23f),
        )
        for ((bx, bz, br) in barrels) {
            val bMesh = track(PolyhedronBuilder.createBarrelCactusMesh(br, 9))
            group.add(StandardNode(bMesh, cactusMat, castShadow = true).apply { position.set(bx, br * 0.65f, bz) })
            val flMesh = track(PolyhedronBuilder.createDodecahedronMesh(br * 0.28f))
            group.add(
                StandardNode(flMesh, flowerMat, castShadow = true).apply {
                    scale.set(1.15f, 0.75f, 1.15f)
                    position.set(bx, br * (0.65f + 0.86f) + br * 0.08f, bz)
                },
            )
        }

        val treeMat = StandardMaterial(Colors.hexToLinear(Colors.WOOD_HEX), roughness = 0.92f, metalness = 0.0f)
        val tree = SceneNode().apply {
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
                StandardNode(mesh, treeMat, castShadow = true).apply {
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

    // Share the same few meshes across the whole swarm for instanced stone draws.
    private val basalt by lazy { makeBoulder(0.48f, 0.62f, 0.48f, 3.7f) }
    private val fang by lazy {
        track(PolyhedronBuilder.createCarvedBlockGeo(taperX = -0.75f, taperZ = -0.6f, bevelV = 0.08f))
    }
    private val ember by lazy { track(PolyhedronBuilder.createOctahedronMesh(1f)) }
    private val ward by lazy { track(PolyhedronBuilder.createIcosahedronMesh(1f, 0)) }

    /** A fractured basalt mask suspended around a furnace, with a rotating seal behind it. */
    fun buildSentinelRig(): SentinelRig {
        val root = SceneNode()
        val bodyGrp = SceneNode().apply { position.y = 0.15f }
        root.add(bodyGrp)
        val glowMat = createGlowMat(0xff4816, 2f)
        val obsidian = 0x332732
        val ash = 0x594343
        val bronze = 0xad713a

        fun stone(x: Float, y: Float, z: Float, w: Float, h: Float, d: Float, roll: Float,
                  color: Int = obsidian, geo: CarvedGeometry = basalt, parent: SceneNode = bodyGrp) =
            addStonePiece(parent, geo, Vector3(x, y, z), rotZ = roll, tintHex = color).apply {
                scale.set(w, h, d)
            }

        fun fire(x: Float, y: Float, z: Float, w: Float, h: Float, d: Float, roll: Float = 0f) =
            StandardNode(ember, glowMat).apply {
                position.set(x, y, z)
                scale.set(w, h, d)
                rotZ = roll
                bodyGrp.add(this)
            }

        // Recessed eye, pointed chin and a second, exposed core between the ribs.
        stone(0f, 1.49f, 0f, 0.83f, 0.79f, 0.70f, 0f)
        stone(0f, 1.29f, 0.32f, 0.19f, 0.38f, 0.16f, MathUtils.PI, ash, fang)
        stone(0f, 1.91f, 0.24f, 0.15f, 0.39f, 0.21f, 0f, bronze, fang)
        fire(0f, 1.66f, 0.39f, 0.075f, 0.19f, 0.07f)
        val crystal = fire(0f, 1.02f, 0.06f, 0.22f, 0.34f, 0.22f)
        stone(0f, 0.64f, -0.03f, 0.29f, 0.51f, 0.29f, MathUtils.PI, ash, fang)
        fire(0f, 0.39f, -0.03f, 0.045f, 0.12f, 0.045f)

        for (s in floatArrayOf(-1f, 1f)) {
            // Swept brow and broken horns, with seams of molten rock.
            stone(s * 0.24f, 1.78f, 0.29f, 0.46f, 0.22f, 0.32f, s * 0.43f, ash)
            fire(s * 0.19f, 1.63f, 0.36f, 0.16f, 0.032f, 0.045f, s * 0.38f)
            stone(s * 0.28f, 1.38f, 0.26f, 0.15f, 0.55f, 0.21f, MathUtils.PI - s * 0.32f, obsidian, fang)
            stone(s * 0.49f, 1.93f, 0f, 0.27f, 0.44f, 0.28f, -s * 0.79f, ash)
            fire(s * 0.63f, 2.08f, 0f, 0.12f, 0.06f, 0.12f, s * 0.44f)
            stone(s * 0.69f, 2.28f, 0f, 0.135f, 0.40f, 0.16f, -s * 0.22f, obsidian, fang)

            for (i in 0..2) {
                stone(s * (0.32f - i * 0.052f), 1.17f - i * 0.21f, 0.09f,
                    0.46f - i * 0.07f, 0.15f, 0.46f - i * 0.07f, s * 0.52f, if (i == 1) bronze else ash)
            }
            // Detached pauldrons trail down into inward-facing talons.
            stone(s * 0.67f, 1.42f, -0.02f, 0.51f, 0.55f, 0.58f, -s * 0.36f, ash)
            stone(s * 0.90f, 1.62f, -0.06f, 0.16f, 0.55f, 0.20f, -s * 0.72f, obsidian, fang)
            fire(s * 0.76f, 1.19f, 0.02f, 0.15f, 0.16f, 0.14f)
            stone(s * 0.81f, 0.98f, 0.07f, 0.33f, 0.44f, 0.40f, s * 0.21f)
            stone(s * 0.69f, 0.63f, 0.17f, 0.15f, 0.55f, 0.22f, MathUtils.PI - s * 0.42f, ash, fang)
        }

        val fragments = Array(9) { i ->
            stone(0f, 0f, 0f, 0.06f, 0.06f, 0.06f, i * 2.4f, if (i % 3 == 0) ash else obsidian)
        }
        val ring = SceneNode().apply { position.set(0f, 1.36f, -0.32f) }
        bodyGrp.add(ring)
        for (i in 0 until 8) {
            val a = i * MathUtils.PI2 / 8f
            stone(-sin(a) * 0.84f, cos(a) * 0.84f, 0f, 0.105f, 0.23f, 0.11f, a, bronze, fang, ring)
        }

        val light = LightNode(Colors.hexToLinear(0xff4816), 1.6f, 5f).apply { position.set(0f, 1.46f, 0.55f) }
        bodyGrp.add(light)

        val shellMat = StandardMaterial(Colors.hexToLinear(0xa8e6ff), Colors.hexToLinear(0x6fd6ff), 1.2f, 0.2f, 0.1f, opacity = 0.2f)
        val shell = StandardNode(ward, shellMat).apply {
            position.set(0f, 1.15f, 0f)
            visible = false
        }
        bodyGrp.add(shell)

        root.setCollidableSubtree(false)
        return SentinelRig(root, bodyGrp, crystal, ring, fragments, glowMat, light, shell, shellMat)
    }

    private fun buildSmallPillar(): SceneNode {
        val group = SceneNode()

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

    private fun buildCapitalPillar(): SceneNode {
        val group = SceneNode()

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
        addStonePiece(group, trimGeo, pos = Vector3(0f, curY + 0.09f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.65f, explode = Vector3(0f, 0.92f, 0f))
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

    private fun buildStoneArch(): SceneNode {
        val group = SceneNode()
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
            addStonePiece(group, trim, pos = Vector3(x, 2.24f + 0.075f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.65f, explode = Vector3(side * 0.35f, 0.55f, 0f))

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

    private fun buildModularWall(): SceneNode {
        val group = SceneNode()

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

    private fun buildRunicCrate(registerAnim: Boolean): Pair<SceneNode, StandardMaterial> {
        val group = SceneNode()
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
        val runeGrp = SceneNode().apply {
            basePos = Vector3(0f, 0f, 0f)
            explodeVec = Vector3(0f, 0.55f, 0f)
        }
        val half = size * 0.5f + 0.006f
        val barMesh = track(PolyhedronBuilder.createBoxMesh(0.06f, 0.44f, 0.02f))
        val diaMesh = track(PolyhedronBuilder.createBoxMesh(0.18f, 0.18f, 0.024f))

        for (i in 0 until 4) {
            val face = SceneNode().apply { rotY = i * (PI * 0.5).toFloat() }
            face.add(StandardNode(barMesh, runeMat).apply { position.set(0f, size * 0.5f, half) })
            face.add(
                StandardNode(diaMesh, runeMat).apply {
                    rotZ = (PI * 0.25).toFloat()
                    position.set(0f, size * 0.5f, half + 0.002f)
                },
            )
            runeGrp.add(face)
        }

        val topRingMesh = track(PolyhedronBuilder.createBoxMesh(0.32f, 0.02f, 0.32f))
        runeGrp.add(
            StandardNode(topRingMesh, runeMat).apply {
                rotY = (PI * 0.25).toFloat()
                position.set(0f, size + 0.006f, 0f)
            },
        )

        val topInnerMesh = track(PolyhedronBuilder.createBoxMesh(0.20f, 0.024f, 0.20f))
        val topInnerMat = StandardMaterial(Colors.hexToLinear(Colors.BASE_STONE_HEX), roughness = 0.88f, metalness = 0f)
        runeGrp.add(
            StandardNode(topInnerMesh, topInnerMat).apply {
                rotY = (PI * 0.25).toFloat()
                position.set(0f, size + 0.008f, 0f)
            },
        )

        group.add(runeGrp)

        if (registerAnim) {
            val glowLight = LightNode(Colors.hexToLinear(0x36efff), 1.1f, 4.2f).apply {
                position.set(0f, size * 0.65f, 0f)
            }
            group.add(glowLight)
            animatedCrates.add(AnimatedCrate(runeMat, glowLight))
        }

        return group to runeMat
    }

    private fun buildLiftPlatform(): SceneNode {
        val group = SceneNode()

        val socketGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.46f, h = 0.14f, taper = -0.05f, bevelTop = 0.035f, bevelBot = 0.015f))
        addStonePiece(group, socketGeo, pos = Vector3(0f, 0.07f, 0f), toneShift = -0.05f, explode = Vector3(0f, -0.22f, 0f))

        val socketGlowMat = createGlowMat(0x36efff, 1.5f)
        val socketSealMesh = track(PolyhedronBuilder.createCylinderMesh(0.68f, 0.68f, 0.025f, 8))
        group.add(
            StandardNode(socketSealMesh, socketGlowMat).apply {
                position.set(0f, 0.145f, 0f)
                rotY = (PI / 8.0).toFloat()
            },
        )

        val movingGrp = SceneNode()
        val baseY = 0.22f
        movingGrp.position.y = baseY
        group.add(movingGrp)

        val slabGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.44f, h = 0.26f, taper = 0.04f, bevelTop = 0.035f, bevelBot = 0.045f))
        addStonePiece(movingGrp, slabGeo, pos = Vector3(0f, 0.13f, 0f), toneShift = 0.0f, explode = Vector3(0f, 0.35f, 0f))

        val trimGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 1.48f, h = 0.07f, bevelTop = 0.018f, bevelBot = 0.018f))
        addStonePiece(movingGrp, trimGeo, pos = Vector3(0f, 0.14f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.62f, explode = Vector3(0f, 0.45f, 0f))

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
        movingGrp.add(StandardNode(cross1Mesh, slabGlowMat).apply { position.set(0f, 0.275f, 0f) })
        val cross2Mesh = track(PolyhedronBuilder.createBoxMesh(0.09f, 0.03f, 2.12f))
        movingGrp.add(StandardNode(cross2Mesh, slabGlowMat).apply { position.set(0f, 0.275f, 0f) })

        val coreFrameGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.38f, h = 0.07f, bevelTop = 0.02f, bevelBot = 0.01f))
        addStonePiece(movingGrp, coreFrameGeo, pos = Vector3(0f, 0.295f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.6f, explode = Vector3(0f, 0.92f, 0f))

        val coreCrystalMesh = track(PolyhedronBuilder.createCylinderMesh(0.24f, 0.24f, 0.05f, 8))
        movingGrp.add(
            StandardNode(coreCrystalMesh, slabGlowMat).apply {
                position.set(0f, 0.32f, 0f)
                rotY = (PI / 8.0).toFloat()
            },
        )

        val underSealMesh = track(PolyhedronBuilder.createCylinderMesh(0.56f, 0.42f, 0.03f, 8))
        movingGrp.add(
            StandardNode(underSealMesh, slabGlowMat).apply {
                position.set(0f, -0.01f, 0f)
                rotY = (PI / 8.0).toFloat()
            },
        )

        val liftLight = LightNode(Colors.hexToLinear(0x36efff), 2.1f, 6.0f).apply {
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

    private fun buildPressurePlate(): SceneNode {
        val group = SceneNode()

        val frameOffset = 0.82f
        val barLen = 1.96f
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
        group.add(StandardNode(grooveMesh, plateGlowMat).apply { position.set(0f, 0.04f, 0f) })

        val slabGrp = SceneNode().apply { position.y = 0.14f }
        group.add(slabGrp)

        val padGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.24f, d = 1.24f, h = 0.16f, bevelV = 0.05f, bevelTop = 0.03f, bevelBot = 0.015f))
        addStonePiece(slabGrp, padGeo, pos = Vector3(0f, 0.08f, 0f), toneShift = 0.02f, explode = Vector3(0f, 0.45f, 0f))

        val goldRimGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.28f, d = 1.28f, h = 0.05f, bevelV = 0.03f, bevelTop = 0.015f, bevelBot = 0.015f))
        addStonePiece(slabGrp, goldRimGeo, pos = Vector3(0f, 0.075f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.62f, explode = Vector3(0f, 0.35f, 0f))

        val markMesh = track(PolyhedronBuilder.createBoxMesh(0.16f, 0.025f, 0.16f))
        for (sx in floatArrayOf(-1f, 1f)) {
            for (sz in floatArrayOf(-1f, 1f)) {
                group.add(
                    StandardNode(markMesh, plateGlowMat).apply {
                        rotY = (PI * 0.25).toFloat()
                        position.set(sx * 0.85f, 0.225f, sz * 0.85f)
                    },
                )
            }
        }

        val plateLight = LightNode(Colors.hexToLinear(0x36efff), 1.4f, 5.0f).apply {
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

    private fun buildLaserRelay(): SceneNode {
        val group = SceneNode()

        val pedGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 1.42f, d = 1.42f, h = 0.56f, taperX = -0.04f, bevelV = 0.075f, bevelTop = 0.05f, bevelBot = 0.025f))
        addStonePiece(group, pedGeo, pos = Vector3(0f, 0.28f, 0f), toneShift = -0.02f, explode = Vector3(0f, -0.18f, 0f))

        val runeMat = createGlowMat(0x36efff, 1.45f)
        val hBarMesh = track(PolyhedronBuilder.createBoxMesh(0.54f, 0.05f, 0.02f))
        val cDiaMesh = track(PolyhedronBuilder.createBoxMesh(0.15f, 0.15f, 0.026f))
        for (i in 0 until 4) {
            val face = SceneNode().apply { rotY = i * (PI * 0.5).toFloat() }
            face.add(StandardNode(hBarMesh, runeMat).apply { position.set(0f, 0.28f, 0.712f) })
            face.add(
                StandardNode(cDiaMesh, runeMat).apply {
                    rotZ = (PI * 0.25).toFloat()
                    position.set(0f, 0.28f, 0.715f)
                },
            )
            group.add(face)
        }

        val tickMat = StandardMaterial(Colors.hexToLinear(Colors.GOLD_HEX), roughness = 0.55f, metalness = 0.2f)
        val tickMesh = track(PolyhedronBuilder.createBoxMesh(0.06f, 0.025f, 0.14f))
        for (i in 0 until 8) {
            val ang = i * (PI * 0.25).toFloat()
            group.add(
                StandardNode(tickMesh, tickMat).apply {
                    position.set(sin(ang) * 0.56f, 0.568f, cos(ang) * 0.56f)
                    rotY = ang
                },
            )
        }

        val turretGrp = SceneNode().apply { position.set(0f, 0.56f, 0f) }
        group.add(turretGrp)

        val collarGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.56f, h = 0.16f, bevelTop = 0.025f, bevelBot = 0.02f))
        addStonePiece(turretGrp, collarGeo, pos = Vector3(0f, 0.08f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.58f, explode = Vector3(0f, 0.18f, 0f))

        val strutGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.14f, d = 0.14f, h = 0.46f, bevelV = 0.025f, bevelTop = 0.015f, bevelBot = 0.015f))
        for (i in 0 until 4) {
            val ang = i * (PI * 0.5).toFloat() + (PI * 0.25).toFloat()
            addStonePiece(
                turretGrp, strutGeo,
                pos = Vector3(cos(ang) * 0.36f, 0.39f, sin(ang) * 0.36f),
                rotY = ang,
                tintHex = Colors.DARK_STONE_HEX,
                explode = Vector3(cos(ang) * 0.25f, 0.42f, sin(ang) * 0.25f),
            )
        }

        val laserGlowMat = createGlowMat(0xff5226, 2.2f)
        val crystalMesh = track(PolyhedronBuilder.createOctahedronMesh(0.24f))
        val crystalMat = StandardMaterial(
            colorLinear = Colors.hexToLinear(0xff8a4c),
            emissiveLinear = Colors.hexToLinear(0xff3d14),
            emissiveIntensity = 1.4f,
            roughness = 0.18f,
            metalness = 0.15f,
            opacity = 0.88f,
        )
        val crystal = StandardNode(crystalMesh, crystalMat).apply {
            position.set(0f, 0.39f, 0f)
            scale.set(0.9f, 1.25f, 0.9f)
        }
        val innerCoreMesh = track(PolyhedronBuilder.createOctahedronMesh(0.11f))
        crystal.add(StandardNode(innerCoreMesh, laserGlowMat))
        turretGrp.add(crystal)

        val crownGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.54f, h = 0.14f, bevelTop = 0.025f, bevelBot = 0.02f))
        addStonePiece(turretGrp, crownGeo, pos = Vector3(0f, 0.69f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.58f, explode = Vector3(0f, 0.72f, 0f))

        val domeGeo = track(PolyhedronBuilder.createOctagonBlockGeo(radius = 0.42f, h = 0.22f, taper = -0.28f, bevelTop = 0.04f, bevelBot = 0.02f))
        addStonePiece(turretGrp, domeGeo, pos = Vector3(0f, 0.87f, 0f), toneShift = 0.02f, explode = Vector3(0f, 0.96f, 0f))

        val arrowGrp = SceneNode().apply { position.set(0f, 0.99f, 0f) }
        val aStemMesh = track(PolyhedronBuilder.createBoxMesh(0.08f, 0.03f, 0.24f))
        arrowGrp.add(StandardNode(aStemMesh, laserGlowMat).apply { position.set(0f, 0f, -0.04f) })
        val aHeadMesh = track(PolyhedronBuilder.createConeMesh(0.12f, 0.22f, 4))
        arrowGrp.add(
            StandardNode(aHeadMesh, laserGlowMat).apply {
                rotX = (PI * 0.5).toFloat()
                rotY = (PI * 0.25).toFloat()
                position.set(0f, 0f, 0.16f)
            },
        )
        turretGrp.add(arrowGrp)

        val jawTopGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.34f, d = 0.46f, h = 0.11f, bevelV = 0.025f, bevelTop = 0.02f, bevelBot = 0.015f))
        addStonePiece(turretGrp, jawTopGeo, pos = Vector3(0f, 0.48f, 0.48f), tintHex = Colors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.55f, 0.35f))

        val jawBotGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.34f, d = 0.46f, h = 0.11f, bevelV = 0.025f, bevelTop = 0.015f, bevelBot = 0.02f))
        addStonePiece(turretGrp, jawBotGeo, pos = Vector3(0f, 0.30f, 0.48f), tintHex = Colors.GOLD_HEX, roughness = 0.55f, explode = Vector3(0f, 0.32f, 0.35f))

        val emitterLensMesh = track(PolyhedronBuilder.createBoxMesh(0.24f, 0.10f, 0.08f))
        turretGrp.add(StandardNode(emitterLensMesh, laserGlowMat).apply { position.set(0f, 0.39f, 0.68f) })

        // Outgoing beam
        val outBeam = SceneNode()
        val outLen = 3.8f
        val outCoreMesh = track(PolyhedronBuilder.createCylinderMesh(0.032f, 0.032f, outLen, 8))
        outBeam.add(
            BasicNode(outCoreMesh, BasicMaterial(Colors.hexToLinear(0xfff0d4), 1.0f)).apply {
                rotX = (PI * 0.5).toFloat()
                position.set(0f, 0.39f, 0.70f + outLen * 0.5f)
            },
        )
        val outHaloMesh = track(PolyhedronBuilder.createCylinderMesh(0.085f, 0.085f, outLen, 8))
        outBeam.add(
            BasicNode(outHaloMesh, BasicMaterial(Colors.hexToLinear(0xff4518), 0.42f)).apply {
                rotX = (PI * 0.5).toFloat()
                position.set(0f, 0.39f, 0.70f + outLen * 0.5f)
            },
        )
        turretGrp.add(outBeam)

        // Incoming beam
        val inBeam = SceneNode()
        val inLen = 3.2f
        val inCoreMesh = track(PolyhedronBuilder.createCylinderMesh(0.028f, 0.028f, inLen, 8))
        inBeam.add(
            BasicNode(inCoreMesh, BasicMaterial(Colors.hexToLinear(0xfff0d4), 1.0f)).apply {
                rotZ = (PI * 0.5).toFloat()
                position.set(-inLen * 0.5f, 0.95f, 0f)
            },
        )
        val inHaloMesh = track(PolyhedronBuilder.createCylinderMesh(0.075f, 0.075f, inLen, 8))
        inBeam.add(
            BasicNode(inHaloMesh, BasicMaterial(Colors.hexToLinear(0xff5a22), 0.38f)).apply {
                rotZ = (PI * 0.5).toFloat()
                position.set(-inLen * 0.5f, 0.95f, 0f)
            },
        )
        group.add(inBeam)

        turretGrp.markSubtree(laserTurret = true)

        val laserLight = LightNode(Colors.hexToLinear(0xff4a1c), 2.2f, 6.5f).apply {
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

    private fun buildGearPuzzle(): SceneNode {
        val group = SceneNode()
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
            addStonePiece(group, capGeo, pos = Vector3(px, 3.16f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.62f, explode = Vector3(s * 0.45f, 0.35f, 0f))
        }

        val axleGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 6.1f, d = 0.26f, h = 0.26f, bevelV = 0.03f, bevelTop = 0.03f, bevelBot = 0.03f))
        addStonePiece(group, axleGeo, pos = Vector3(0f, centerY, 0f), tintHex = Colors.DARK_STONE_HEX, explode = Vector3(0f, 0f, -0.35f))

        val hubGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.66f, d = 0.66f, h = 0.66f, bevelV = 0.06f, bevelTop = 0.06f, bevelBot = 0.06f))
        addStonePiece(group, hubGeo, pos = Vector3(0f, centerY, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.58f, explode = Vector3(0f, 0f, 0.45f))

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
            RingCfg(1.98f, 2.38f, 0.34f, -0.14f, 0.048f, Colors.DARK_STONE_HEX, -0.03f, true, ringColors[0]),
            RingCfg(1.40f, 1.80f, 0.32f, 0.00f, 0.044f, Colors.BASE_STONE_HEX, 0.00f, false, ringColors[1]),
            RingCfg(0.82f, 1.22f, 0.30f, 0.14f, 0.040f, Colors.BASE_STONE_HEX, 0.04f, false, ringColors[2]),
        )

        val ringGroups = ArrayList<SceneNode>(3)
        val segments = 8
        val spanAngle = (PI * 2.0 / segments).toFloat()

        ringConfigs.forEachIndexed { rIdx, cfg ->
            val rGrp = SceneNode().apply { position.set(0f, centerY, cfg.zOff) }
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
                    val keyNode = StandardNode(segGeo.mesh, keyGlowMat, castShadow = true, localBounds = segGeo.boundingBox).apply {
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
                            StandardNode(toothGeo.mesh, keyGlowMat, castShadow = true, localBounds = toothGeo.boundingBox).apply {
                                position.set(cos(ang) * toothR, sin(ang) * toothR, 0f)
                                rotZ = ang - (PI * 0.5).toFloat()
                            },
                        )
                    } else {
                        addStonePiece(
                            rGrp, toothGeo,
                            pos = Vector3(cos(ang) * toothR, sin(ang) * toothR, 0f),
                            rotZ = ang - (PI * 0.5).toFloat(),
                            tintHex = Colors.DARK_STONE_HEX,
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
        addStonePiece(group, crownBase, pos = Vector3(0f, crownY, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.6f, explode = Vector3(0f, 0.65f, 0f))

        val indicatorMats = ArrayList<StandardMaterial>(3)
        val indicatorNodes = ArrayList<SceneNode>(3)
        val indMesh = track(PolyhedronBuilder.createOctahedronMesh(0.14f))
        val indX = floatArrayOf(-0.44f, 0.0f, 0.44f)
        for (rIdx in 0 until 3) {
            val iMat = createGlowMat(ringColors[rIdx], 0.25f)
            val iNode = StandardNode(indMesh, iMat).apply {
                position.set(indX[rIdx], crownY + 0.28f, 0f)
                scale.set(0.85f, 1.35f, 0.85f)
            }
            group.add(iNode)
            indicatorMats.add(iMat)
            indicatorNodes.add(iNode)
        }

        val solvedLight = LightNode(Colors.hexToLinear(0xffe08a), 0f, 10f).apply {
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

        val leverXs = floatArrayOf(-PuzzleWorld.CELL, 0f, PuzzleWorld.CELL)
        for (lIdx in 0 until 3) {
            val lGrp = SceneNode().apply { position.set(leverXs[lIdx], 0f, PuzzleWorld.CELL) }
            group.add(lGrp)

            addStonePiece(lGrp, pedGeo, pos = Vector3(0f, 0.36f, 0f), toneShift = -0.02f, explode = Vector3(0f, -0.1f, 0.35f))

            val handleGrp = SceneNode().apply { position.set(0f, 0.72f, 0f) }
            lGrp.add(handleGrp)

            addStonePiece(handleGrp, stemGeo, pos = Vector3(0f, 0.18f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.55f)
            addStonePiece(handleGrp, bar1Geo, pos = Vector3(0f, 0.28f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.55f)
            addStonePiece(handleGrp, bar2Geo, pos = Vector3(0f, 0.28f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.55f)

            val pair = GEAR_LEVER_PAIRS[lIdx]
            handleGrp.add(
                StandardNode(botGemMesh, createGlowMat(ringColors[pair[0]], 1.0f)).apply {
                    position.set(0f, 0.44f, 0f)
                },
            )
            handleGrp.add(
                StandardNode(topGemMesh, createGlowMat(ringColors[pair[1]], 1.0f)).apply {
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

    private fun buildRuinSet(): SceneNode {
        val group = SceneNode()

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

        return group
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

    /** A structure with its own power flag, driven apart from the global [updateAnimations] switch. */
    class Mechanism(
        val node: SceneNode,
        internal val updaters: List<(dt: Float, t: Float, pulse: Float, mechActive: Boolean) -> Unit>,
        internal val platforms: List<AnimatedPlatform>,
        internal val plates: List<AnimatedPlate>,
        internal val lasers: List<AnimatedLaser> = emptyList(),
    ) {
        var powered = false
        var press = 0f
            internal set
        internal val sunBeams = ArrayList<SceneNode>()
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

    // Reuse a few cut stones for the whole sanctuary. All courses fit inside
    // the cell and the coping ends exactly at the logical walking height.
    private val masonry = HashMap<Pair<Float, Int>, CarvedGeometry>()

    fun buildMasonry(level: Int, variant: Int): SceneNode {
        val group = SceneNode()
        fun course(y: Float, height: Float, cut: Int, tone: Float) {
            val geo = masonry.getOrPut(height to cut) {
                val cap = height < 0.3f
                val width = PuzzleWorld.CELL - if (cap) 0.012f else 0.045f
                val corner = if (cut == 0) 0.70f else 0.82f
                val chips = listOf(
                    PlaneSpec.fromNormalPoint(1f, 0.8f, 0.62f, corner, height * 0.5f, 1f),
                    PlaneSpec.fromNormalPoint(-0.74f, -0.5f, -1f, -0.92f, -height * 0.5f, -corner),
                )
                track(PolyhedronBuilder.createCarvedBlockGeo(
                    w = width, d = width, h = height, bevelV = if (cap) 0.065f else 0.105f,
                    bevelTop = if (cap) 0.036f else 0.06f, bevelBot = 0.035f, chips = chips,
                ))
            }
            addStonePiece(group, geo, pos = Vector3(0f, y + height * 0.5f, 0f),
                rotY = ((variant + kotlin.math.round(y).toInt()) % 4) * MathUtils.PI / 2f, toneShift = tone)
        }
        // A metre per course, with the coping replacing the part sunk in sand.
        for (i in 0 until level) {
            val cut = (i + variant) % 2
            course(i - PuzzleWorld.SINK, 1f, cut, if (cut == 0) -0.105f else -0.055f)
        }
        course(level - PuzzleWorld.SINK, PuzzleWorld.SINK, variant % 2, if (variant % 2 == 0) 0.015f else -0.015f)
        return group
    }

    /** Plain carved stone block (origin at the centre of its base) used for ledges and raised walkways. */
    fun buildLedge(w: Float, d: Float, h: Float): SceneNode {
        val group = SceneNode()
        val geo = track(PolyhedronBuilder.createCarvedBlockGeo(w = w, d = d, h = h, taperX = -0.02f, bevelV = 0.07f, bevelTop = 0.05f, bevelBot = 0.03f))
        addStonePiece(group, geo, pos = Vector3(0f, h * 0.5f, 0f), toneShift = -0.02f)
        val trimGeo = track(PolyhedronBuilder.createCarvedBlockGeo(w = w + 0.08f, d = d + 0.08f, h = 0.08f, bevelV = 0.03f, bevelTop = 0.02f, bevelBot = 0.015f))
        addStonePiece(group, trimGeo, pos = Vector3(0f, h - 0.03f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.6f)
        return group
    }

    class ConduitRun(val node: SceneNode, val glowMat: StandardMaterial)

    /**
     * Rune conduit following a polyline of world points. Legs are either horizontal or vertical; vertical legs climb the face of the higher ledge.
     */
    fun buildConduitRun(points: List<Vector3>): ConduitRun {
        val group = SceneNode()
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
                val seg = SceneNode().apply {
                    position.set((a.x + b.x) * 0.5f, a.y, (a.z + b.z) * 0.5f)
                    rotY = atan2(dx, dz)
                }
                group.add(seg)
                addStonePiece(seg, track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.46f, d = horiz, h = 0.08f, bevelV = 0.02f, bevelTop = 0.015f, bevelBot = 0.01f)), pos = Vector3(0f, 0.04f, 0f), toneShift = -0.03f)
                val curb = track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.12f, d = horiz, h = 0.09f, bevelV = 0.018f, bevelTop = 0.022f, bevelBot = 0.01f))
                for (sx in floatArrayOf(-0.17f, 0.17f)) addStonePiece(seg, curb, pos = Vector3(sx, 0.10f, 0f), toneShift = 0.01f)
                seg.add(StandardNode(lineH, glowMat).apply { position.set(0f, 0.085f, 0f); scale.z = horiz - 0.02f })
                continue
            }
            val h = abs(b.y - a.y)
            if (h < 0.01f) continue
            val low = if (b.y < a.y) points.getOrNull(i + 2) else points.getOrNull(i - 1)
            val nx = if (low != null) low.x - a.x else 0f
            val nz = if (low != null) low.z - a.z else 1f
            val nl = max(hypot(nx, nz), 1e-4f)
            val face = SceneNode().apply {
                position.set(a.x + nx / nl * 0.05f, min(a.y, b.y), a.z + nz / nl * 0.05f)
                rotY = atan2(nx, nz)
            }
            group.add(face)
            addStonePiece(face, track(PolyhedronBuilder.createCarvedBlockGeo(w = 0.46f, d = 0.1f, h = h + 0.08f, bevelV = 0.02f, bevelTop = 0.015f, bevelBot = 0.01f)), pos = Vector3(0f, (h + 0.08f) * 0.5f, 0f), toneShift = -0.03f)
            face.add(StandardNode(lineV, glowMat).apply { position.set(0f, h * 0.5f + 0.04f, 0.06f); scale.y = h })
        }
        for (i in 1 until points.size - 1) {
            val p = points[i]
            if (abs(points[i - 1].y - p.y) > 0.01f || abs(points[i + 1].y - p.y) > 0.01f) continue
            val hub = SceneNode().apply { position.set(p) }
            group.add(hub)
            addStonePiece(hub, hubGeo, pos = Vector3(0f, 0.065f, 0f), tintHex = Colors.GOLD_HEX, roughness = 0.6f)
            hub.add(StandardNode(gemMesh, glowMat).apply { rotY = (PI * 0.25).toFloat(); position.set(0f, 0.135f, 0f) })
        }
        return ConduitRun(group, glowMat)
    }

    /** Straight flight of five risers (the steps of [buildFloorAndStairs]) climbing [rise] towards local -Z. */
    fun buildStairFlight(fromH: Float, rise: Float = 1f, run: Float = 2f, width: Float = 2f, sink: Float = 0.2f): SceneNode {
        val group = SceneNode()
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

    fun prepareDrawLists(root: SceneNode, ctx: RenderContext, camera: Camera? = null) {
        for (group in activeGroups) group.clear()
        activeGroups.clear()
        stoneDrawList.clear()
        opaqueStd.clear()
        transStdList.clear()
        opaqueBasic.clear()
        transBasicList.clear()
        ctx.activePointLights.clear()
        lightCandidates.clear()
        collectNodes(root, ctx, null)
        if (camera != null) {
            for (i in lightCandidates.indices.reversed()) {
                val light = lightCandidates[i]
                if (!camera.frustum.sphereInFrustum(light.position, light.distance)) lightCandidates.removeAt(i)
            }
        }
        if (lightCandidates.size > RenderContext.MAX_POINT_LIGHTS) {
            val c = ctx.cullCenter
            lightCandidates.sortBy { it.position.dst2(c) / (it.distance * it.distance) }
        }
        for (i in 0 until min(lightCandidates.size, RenderContext.MAX_POINT_LIGHTS)) ctx.activePointLights.add(lightCandidates[i])
    }

    private val lightCandidates = ArrayList<PointLight>(32)

    private fun collectNodes(node: SceneNode, ctx: RenderContext, parent: Matrix4?) {
        if (!node.visible) return
        node.updateWorldMatrix(parent)
        if (node.cullRadius > 0f && ctx.cullDistance < Float.MAX_VALUE) {
            node.worldMatrix.getTranslation(tmpVec)
            val reach = ctx.cullDistance + node.cullRadius
            if (tmpVec.dst2(ctx.cullCenter) > reach * reach) return
        }
        if (node is MeshNode) node.updateBounds()
        when (node) {
            is StoneNode -> {
                // Keep off-screen stones for collisions and test each camera independently.
                node.worldBounds.update(node.geo.boundingBox, node.worldMatrix)
                stoneDrawList.add(node)
                val group = node.batch ?: run {
                    val g = node.geo
                    val key = StoneKey(g.planes, g.jointPlane, g.minY, g.maxY, node.baseColorLinear, node.roughness, node.metalness)
                    stoneGroups.getOrPut(key) { ArrayList() }.also { node.batch = it }
                }
                if (group.isEmpty()) activeGroups.add(group)
                group.add(node)
            }
            is StandardNode -> {
                if (node.mat.opacity < 0.999f) transStdList.add(node) else opaqueStd.add(node.mat, node)
            }
            is BasicNode -> {
                if (node.mat.opacity < 0.999f) transBasicList.add(node) else opaqueBasic.add(node.mat, node)
            }
            is LightNode -> {
                if (node.intensity > 0.001f) {
                    node.worldMatrix.getTranslation(node.light.position)
                    node.light.intensity = node.intensity
                    lightCandidates.add(node.light)
                }
            }
        }
        for (i in 0 until node.children.size) {
            collectNodes(node.children[i], ctx, node.worldMatrix)
        }
    }

    private val stoneData = FloatArray(Shaders.STONE_BATCH_SIZE * Shaders.STONE_STRIDE * 4)
    private val stoneColorMeshes = ArrayList<CombinedMesh>()

    // Four vec4s per surface (colour/roughness, bounds/metalness/plane count,
    // joint plane, joint flag and rune glow), followed by the carving planes. See STONE_FRAGMENT.
    private fun writeStone(n: StoneNode, slot: Int) {
        val i = slot * Shaders.STONE_STRIDE * 4
        stoneData[i] = n.baseColorLinear.x
        stoneData[i + 1] = n.baseColorLinear.y
        stoneData[i + 2] = n.baseColorLinear.z
        stoneData[i + 3] = n.roughness
        stoneData[i + 4] = n.geo.minY
        stoneData[i + 5] = n.geo.maxY
        stoneData[i + 6] = n.metalness
        stoneData[i + 7] = n.planeCount.toFloat()
        val joint = n.geo.jointPlane
        stoneData[i + 12] = if (joint == null) 0f else 1f
        stoneData[i + 13] = n.runeGlow
        if (joint != null) {
            stoneData[i + 8] = joint.n.x
            stoneData[i + 9] = joint.n.y
            stoneData[i + 10] = joint.n.z
            stoneData[i + 11] = joint.d
        }
        n.planeData.copyInto(stoneData, i + 16)
    }

    private fun bindStone(s: ShaderProgram, n: StoneNode) {
        writeStone(n, 0)
        s.setUniform4fv("u_stones[0]", stoneData, 0, Shaders.STONE_STRIDE * 4)
    }

    // The depth shader ignores stone colours and carving planes. Pack small groups of
    // stones together, leaving large groups on the instanced path.
    private val stoneShadows = ArrayList<CombinedMesh>()
    private val pendingStones = ArrayList<StoneNode>(Shaders.MODEL_BATCH_SIZE)

    private fun flushStones(s: ShaderProgram, index: Int, depth: Boolean) {
        val cache = if (depth) stoneShadows else stoneColorMeshes
        if (index == cache.size) cache.add(CombinedMesh())
        val mesh = if (pendingStones.first().batch !== pendingStones.last().batch) {
            cache[index].get(pendingStones) { it.geo.mesh }
        } else null
        if (mesh != null) {
            for (i in pendingStones.indices) {
                pendingStones[i].worldMatrix.values.copyInto(models, i * 16)
                if (!depth) writeStone(pendingStones[i], i)
            }
            if (!depth) s.setUniform4fv("u_stones[0]", stoneData, 0, pendingStones.size * Shaders.STONE_STRIDE * 4)
            s.setUniformMatrix4fv("u_models[0]", models, 0, pendingStones.size * 16)
            mesh.render(s, GL20.GL_TRIANGLES)
        } else {
            // While the visible set changes, keep the original instanced draws.
            var start = 0
            while (start < pendingStones.size) {
                val first = pendingStones[start]
                var end = start
                while (end < pendingStones.size && pendingStones[end].batch === first.batch) {
                    pendingStones[end].worldMatrix.values.copyInto(models, (end - start) * 16)
                    end++
                }
                if (!depth) bindStone(s, first)
                drawModels(first.geo.mesh, s, end - start)
                start = end
            }
        }
        pendingStones.clear()
    }

    private val visibleStones = ArrayList<StoneNode>()

    private fun drawStones(camera: Camera, s: ShaderProgram, depth: Boolean, batchShadows: Boolean = false) {
        val capacity = if (depth) Shaders.MODEL_BATCH_SIZE else Shaders.STONE_BATCH_SIZE
        var index = 0
        for (group in activeGroups) {
            visibleStones.clear()
            for (i in group.indices) {
                val n = group[i]
                if (depth && !n.castShadow || !n.worldBounds.inView(camera)) continue
                visibleStones.add(n)
            }
            if (visibleStones.isEmpty()) continue

            // Keep each instanced group intact and preserve colour draw order.
            if ((!depth || batchShadows) && visibleStones.size <= 4) {
                if (pendingStones.size + visibleStones.size > capacity) flushStones(s, index++, depth)
                for (i in visibleStones.indices) pendingStones.add(visibleStones[i])
                continue
            }
            if (!depth) {
                if (pendingStones.isNotEmpty()) flushStones(s, index++, depth)
                bindStone(s, visibleStones[0])
            }
            var count = 0
            val mesh = group[0].geo.mesh
            for (i in visibleStones.indices) {
                visibleStones[i].worldMatrix.values.copyInto(models, count * 16)
                if (++count == Shaders.MODEL_BATCH_SIZE) {
                    drawModels(mesh, s, count)
                    count = 0
                }
            }
            if (count > 0) drawModels(mesh, s, count)
        }
        if (pendingStones.isNotEmpty()) flushStones(s, index, depth)
    }

    private fun drawModels(mesh: Mesh, s: ShaderProgram, count: Int) {
        s.setUniformMatrix4fv("u_models[0]", models, 0, count * 16)
        if (count == 1) {
            mesh.render(s, GL20.GL_TRIANGLES)
            return
        }
        mesh.bind(s)
        Gdx.gl30.glDrawElementsInstanced(GL20.GL_TRIANGLES, mesh.numIndices, GL20.GL_UNSIGNED_SHORT, 0, count)
        mesh.unbind(s)
    }

    private fun setDoubleSided(enabled: Boolean) {
        if (enabled) Gdx.gl.glDisable(GL20.GL_CULL_FACE) else Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    private val pieceLayout = VertexAttributes(VertexAttribute.Position(), VertexAttribute.Normal())
    private val combinedColor = HashMap<StandardMaterial, CombinedMesh>()
    private val combinedDepth = HashMap<StandardMaterial, CombinedMesh>()
    private val pieces = ArrayList<MeshNode>(Shaders.MODEL_BATCH_SIZE)

    private fun combinedMesh(group: MaterialGroup<*, *>, camera: Camera, depth: Boolean): Mesh? {
        val material = group.material as? StandardMaterial ?: return null
        if (group.active.size < 2) return null
        pieces.clear()
        for (batch in group.active) {
            for (n in batch) {
                if (depth && !(n as StandardNode).castShadow || !n.inView(camera)) continue
                if (!n.staticGeometry || pieces.size == Shaders.MODEL_BATCH_SIZE) return null
                val mesh = n.mesh
                if (mesh.numIndices == 0 || mesh.vertexAttributes != pieceLayout) return null
                pieces.add(n)
            }
        }
        if (pieces.size < 2 || pieces.first().mesh === pieces.last().mesh) return null
        val cache = if (depth) combinedDepth else combinedColor
        return cache.getOrPut(material) { CombinedMesh() }.get(pieces) { it.mesh }
    }

    private inline fun <M : Any, N : MeshNode> drawOpaque(
        batches: OpaqueBatches<M, N>, camera: Camera, s: ShaderProgram,
        depth: Boolean = false, doubleSided: (M) -> Boolean, bind: (M) -> Unit,
    ) {
        var twoSided = false
        for (group in batches.active) {
            val merged = combinedMesh(group, camera, depth)
            if (merged != null) {
                val next = doubleSided(group.material)
                if (next != twoSided) setDoubleSided(next)
                twoSided = next
                bind(group.material)
                for (i in pieces.indices) pieces[i].worldMatrix.values.copyInto(models, i * 16)
                s.setUniformMatrix4fv("u_models[0]", models, 0, pieces.size * 16)
                merged.render(s, GL20.GL_TRIANGLES)
                continue
            }
            var bound = false
            for (batch in group.active) {
                val mesh = batch[0].mesh
                var count = 0
                for (i in batch.indices) {
                    val n = batch[i]
                    if (depth && (n !is StandardNode || !n.castShadow)) continue
                    if (!n.inView(camera)) continue
                    val partial = if (n is BasicNode) n.drawIndexCount else -1
                    if (partial == 0) continue
                    if (!bound) {
                        val next = doubleSided(group.material)
                        if (next != twoSided) setDoubleSided(next)
                        twoSided = next
                        bind(group.material)
                        bound = true
                    }
                    // A streamed mesh can draw only part of its index buffer.
                    if (partial > 0 || mesh.numIndices == 0) {
                        s.setUniformMatrix("u_models[0]", n.worldMatrix)
                        if (partial > 0) mesh.render(s, GL20.GL_TRIANGLES, 0, partial)
                        else mesh.render(s, GL20.GL_TRIANGLES)
                        continue
                    }
                    n.worldMatrix.values.copyInto(models, count * 16)
                    if (++count == Shaders.MODEL_BATCH_SIZE) {
                        drawModels(mesh, s, count)
                        count = 0
                    }
                }
                if (count > 0) drawModels(mesh, s, count)
            }
        }
        if (twoSided) setDoubleSided(false)
    }

    private fun bindStandard(s: ShaderProgram, mat: StandardMaterial, opacity: Float) {
        s.setUniformf("u_baseColor", mat.colorLinear)
        s.setUniformf("u_emissiveColor", mat.emissiveLinear)
        s.setUniformf("u_emissiveIntensity", mat.emissiveIntensity)
        s.setUniformf("u_roughness", mat.roughness)
        s.setUniformf("u_metalness", mat.metalness)
        s.setUniformf("u_opacity", opacity)
    }

    private fun bindBasic(s: ShaderProgram, mat: BasicMaterial, opacity: Float) {
        val tex = mat.texture
        if (tex != null) {
            tex.bind(0)
            s.setUniformi("u_tex", 0)
        }
        s.setUniformi("u_useTex", if (tex != null) 1 else 0)
        s.setUniformf("u_baseColor", mat.colorLinear)
        s.setUniformf("u_opacity", opacity)
    }

    fun renderShadowPass(ctx: RenderContext, camera: Camera) {
        val ds = ctx.depthShader
        drawStones(camera, ds, depth = true, batchShadows = camera === ctx.shadowCam)
        drawOpaque(opaqueStd, camera, ds, depth = true, doubleSided = { it.doubleSided }) {}
    }

    fun renderOpaquePass(ctx: RenderContext, camera: Camera) {
        val projView = camera.combined
        val camPos = camera.position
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

            drawStones(camera, s, depth = false)
        }

        // 2. Opaque Standard/Glow PBR pieces
        if (opaqueStd.active.isNotEmpty()) {
            val s = ctx.standardShader
            s.bind()
            ctx.bindCommonLighting(s, projView, camPos)
            drawOpaque(opaqueStd, camera, s, doubleSided = { it.doubleSided }) {
                bindStandard(s, it, 1f)
            }
        }

        // 3. Opaque Basic Unlit pieces (laser core)
        if (opaqueBasic.active.isNotEmpty()) {
            val s = ctx.basicShader
            s.bind()
            s.setUniformMatrix("u_projView", projView)
            s.setUniformf("u_camPos", camPos)
            s.setUniformf("u_fogColor", ctx.fogColorLinear)
            s.setUniformf("u_fogDensity", ctx.fogDensity)
            s.setUniformf("u_exposure", ctx.exposure)
            drawOpaque(opaqueBasic, camera, s, doubleSided = { it.doubleSided }) {
                bindBasic(s, it, 1f)
            }
        }
    }

    fun renderTransparentPass(ctx: RenderContext, camera: Camera, showWireframe: Boolean) {
        val projView = camera.combined
        val camPos = camera.position
        // Transparent pieces (laser crystal + laser halo + trail)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
        Gdx.gl.glDepthMask(false)

        if (transStdList.isNotEmpty()) {
            val s = ctx.standardShader
            s.bind()
            ctx.bindCommonLighting(s, projView, camPos)
            var last: StandardMaterial? = null
            var twoSided = false
            for (i in 0 until transStdList.size) {
                val n = transStdList[i]
                if (n.mat.opacity <= 0f || !n.inView(camera)) continue
                if (last !== n.mat) {
                    if (twoSided != n.mat.doubleSided) setDoubleSided(n.mat.doubleSided)
                    twoSided = n.mat.doubleSided
                    bindStandard(s, n.mat, n.mat.opacity)
                    last = n.mat
                }
                s.setUniformMatrix("u_models[0]", n.worldMatrix)
                n.mesh.render(s, GL20.GL_TRIANGLES)
            }
            if (twoSided) setDoubleSided(false)
        }

        if (transBasicList.isNotEmpty()) {
            val s = ctx.basicShader
            s.bind()
            s.setUniformMatrix("u_projView", projView)
            s.setUniformf("u_camPos", camPos)
            s.setUniformf("u_fogColor", ctx.fogColorLinear)
            s.setUniformf("u_fogDensity", ctx.fogDensity)
            s.setUniformf("u_exposure", ctx.exposure)
            var last: BasicMaterial? = null
            var twoSided = false
            for (i in 0 until transBasicList.size) {
                val n = transBasicList[i]
                if (n.mat.opacity <= 0f || !n.inView(camera)) continue
                val cnt = n.drawIndexCount
                if (cnt == 0) continue
                if (last !== n.mat) {
                    if (twoSided != n.mat.doubleSided) setDoubleSided(n.mat.doubleSided)
                    twoSided = n.mat.doubleSided
                    bindBasic(s, n.mat, n.mat.opacity)
                    last = n.mat
                }
                s.setUniformMatrix("u_models[0]", n.worldMatrix)
                if (cnt > 0) n.mesh.render(s, GL20.GL_TRIANGLES, 0, cnt) else n.mesh.render(s, GL20.GL_TRIANGLES)
            }
            if (twoSided) setDoubleSided(false)
        }

        // 5. Optional Wireframe topology overlay
        if (showWireframe && stoneDrawList.isNotEmpty()) {
            val ws = ctx.wireShader
            ws.bind()
            ws.setUniformMatrix("u_projView", projView)
            for (i in 0 until stoneDrawList.size) {
                val n = stoneDrawList[i]
                if (!n.worldBounds.inView(camera)) continue
                ws.setUniformMatrix("u_model", n.worldMatrix)
                n.geo.wireMesh.render(ws, GL20.GL_LINES)
            }
        }

        Gdx.gl.glDepthMask(true)
        Gdx.gl.glDisable(GL20.GL_BLEND)
    }

    override fun dispose() {
        for (mesh in stoneColorMeshes) mesh.dispose()
        for (mesh in stoneShadows) mesh.dispose()
        for (mesh in combinedColor.values) mesh.dispose()
        for (mesh in combinedDepth.values) mesh.dispose()
        for (g in ownedCarvedGeos) g.dispose()
        for (m in ownedMeshes) m.dispose()
    }

    companion object {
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
