package jam.colossusawake.game

import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.colossusawake.world.Terrain
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The player character, a floating-joint construct:
 * - rig with pelvis, torso, mantle, hood and tail, blinking eyes, 2-bone IK arms, gauntlets, greatsword and legs
 * - Verlet cape (7x9) and hood tail colliding with 7 body spheres
 * - sand dust puffs and a sword trail ribbon
 * - layered procedural animations: idle, run, jump and a two-handed combo
 */
class RogueCharacter : Disposable {
    val root = SceneNode()
    val worldEffectsRoot = SceneNode() // World-space nodes (cape, hood tail, wrist bridges, dust, trail)

    private val ownedMeshes = ArrayList<Mesh>()
    private val ownedTextures = ArrayList<Texture>()

    private val ownedGeos = ArrayList<CarvedGeometry>()

    private fun track(mesh: Mesh): Mesh {
        ownedMeshes.add(mesh)
        return mesh
    }

    private fun track(geo: CarvedGeometry): CarvedGeometry {
        ownedGeos.add(geo)
        return geo
    }

    // Rig nodes
    val pelvis = SceneNode().apply { position.set(0f, 0.96f, 0f) }
    val torso = SceneNode().apply { position.set(0f, 0.165f, 0f) }
    val head = SceneNode().apply { position.set(0f, 0.56f, 0.015f) }
    val eyesGrp = SceneNode().apply { position.set(0f, 0.062f, 0.155f) }

    private val hoodAnchor = SceneNode().apply { position.set(0f, 0.06f, -0.31f) }
    private lateinit var hoodTailMeshNode: SceneNode
    private val hoodTipPos = Vector3()
    private val hoodTipPrev = Vector3()
    private val hoodRestLen = 0.38f
    private var hoodInitialized = false

    private class DetachedArm(
        val side: Float,
        val shoulder: SceneNode,
        val elbow: SceneNode,
        val wristEnd: SceneNode,
        val bridgeGrp: SceneNode,
        val upperLen: Float,
        val lowerLen: Float,
    )

    private class DetachedLeg(val hip: SceneNode, val knee: SceneNode)

    private class ArcaneSpinner(val node: SceneNode, val speed: Float, val phase: Float, val radius: Float)

    private class BodyCollider(val node: SceneNode, val radius: Float, val worldPos: Vector3 = Vector3())

    private val arcaneSpinners = ArrayList<ArcaneSpinner>()
    private val colliders = ArrayList<BodyCollider>()
    private val capeAnchors = ArrayList<SceneNode>()

    private val leftArm: DetachedArm
    private val rightArm: DetachedArm
    private val leftLeg: DetachedLeg
    private val rightLeg: DetachedLeg

    private val swordRig = SceneNode().apply { position.set(0.24f, 0.22f, 0.46f) }
    private val swordYawGrp = SceneNode()
    private val swordPitchGrp = SceneNode()
    private val swordModel = SceneNode()
    private val weapon = SceneNode().apply { rotX = (PI * 0.5).toFloat() }
    private val gripTop = SceneNode().apply { position.set(0f, 0.10f, 0f) }
    private val gripBottom = SceneNode().apply { position.set(0f, -0.15f, 0f) }
    private val armedHands = ArrayList<SceneNode>()
    private val freeHands = ArrayList<SceneNode>()
    private val idleHandL = SceneNode().apply { position.set(-0.36f, -0.24f, 0.07f) }
    private val idleHandR = SceneNode().apply { position.set(0.36f, -0.24f, 0.07f) }
    private val weaponBladeBase = SceneNode().apply { position.set(0f, 0.29f, 0f) }
    private val weaponTip = SceneNode().apply { position.set(0f, 1.80f, 0f) }

    private val arcaneMat: StandardMaterial
    private val cloakMat: StandardMaterial

    // Simulations & VFX
    private val cape: CapeSimulation

    fun showCapeLife(lives: Int, time: Float) = cape.showLife(lives, time)
    private val dragDust: SwordDragDust
    private val swordTrail: SwordTrailRibbon
    private val swordArc: SwordTrailRibbon

    private val relic: RelicSword

    /** 0..1: the blade wakes up while the Rogue faces or runs toward the Colossus. */
    var resonance = 0f

    // Animation & movement state
    var swordVisible: Boolean
        get() = swordModel.visible
        set(v) { swordModel.visible = v }

    /**
     * Sword-pull cinematic pose, -1 when off. 0..[PULL_FREE]: unarmed, hands clamp onto [pullGrip] (world) and heave it up;
     * [PULL_FREE]..1: armed, blade hoisted overhead.
     */
    var pullPose = -1f
    val pullGrip = Vector3()

    /** Seconds since the hero was struck down and started collapsing backwards, -1 while alive. */
    var deathTime = -1f
    private var deathLanded = false

    var windStrength = 0.45f
    private var blinkTimer = 2.6f
    private var attackTimer = 0f
    private val attackDuration = 0.72f
    private var comboSide = 1f
    private var activeSwingFrom = 1f

    // Scratch math
    private val airFlow = Vector3()

    private val ikTargetLocal = Vector3()
    private val ikST = Vector3()
    private val ikU = Vector3()
    private val ikV = Vector3()
    private val ikElbow = Vector3()
    private val ikDirUpper = Vector3()
    private val ikDirLower = Vector3()
    private val ikX = Vector3()
    private val ikY = Vector3()
    private val ikZ = Vector3()
    private val ikMat = Matrix4()
    private val ikGripWorld = Vector3()
    private val ikWristWorld = Vector3()
    private val ikPole = Vector3()
    private val ikWristLocal = Vector3()

    init {
        val cloakMat = StandardMaterial(Colors.hexToLinear(0x9e2124), roughness = 0.84f, metalness = 0.03f, doubleSided = true)
        this.cloakMat = cloakMat
        // Use the ruins' cut planes with the rig's shared materials and shadow batches.
        fun carved(w: Float, h: Float, d: Float, corner: Float, bevel: Float, taper: Float = 0f): Mesh =
            track(PolyhedronBuilder.createCarvedBlockGeo(
                w = w, h = h, d = d, taperX = taper, bevelV = corner, bevelTop = bevel, bevelBot = bevel,
            )).mesh

        val stoneDarkMat = StandardMaterial(Colors.hexToLinear(0x423b36), roughness = 0.78f, metalness = 0.14f)
        val stoneCarvedMat = StandardMaterial(Colors.hexToLinear(0xa39278), roughness = 0.84f, metalness = 0.08f)
        val bronzeMat = StandardMaterial(Colors.hexToLinear(0x6b5139), roughness = 0.56f, metalness = 0.38f)
        val goldMat = StandardMaterial(Colors.hexToLinear(0xd4a44a), roughness = 0.40f, metalness = 0.52f)
        arcaneMat = StandardMaterial(
            colorLinear = Colors.hexToLinear(0x36efff),
            emissiveLinear = Colors.hexToLinear(0x22d3ee),
            emissiveIntensity = 1.9f,
            roughness = 0.2f,
            metalness = 0.1f,
        )
        val eyesMat = BasicMaterial(Colors.hexToLinear(0xffd75e))

        fun addArcaneMote(parent: SceneNode, pos: Vector3, orbRadius: Float = 0.026f, speed: Float = 2.0f) {
            val jGrp = SceneNode().apply { position.set(pos) }
            parent.add(jGrp)
            val orb = StandardNode(track(PolyhedronBuilder.createOctahedronMesh(orbRadius)), arcaneMat, castShadow = false)
            jGrp.add(orb)
            arcaneSpinners.add(ArcaneSpinner(orb, speed, MathUtils.random(0f, MathUtils.PI2), orbRadius))
        }

        // --- PELVIS ---
        root.add(pelvis)
        val waistMesh = track(PolyhedronBuilder.createCylinderMesh(0.185f, 0.205f, 0.16f, 8))
        pelvis.add(StandardNode(waistMesh, stoneDarkMat, castShadow = true).apply { position.set(0f, -0.02f, 0f); scale.set(1.08f, 1f, 0.86f) })
        val beltMesh = track(PolyhedronBuilder.createCylinderMesh(0.198f, 0.198f, 0.042f, 8))
        pelvis.add(StandardNode(beltMesh, bronzeMat, castShadow = true).apply { position.set(0f, 0.035f, 0f); scale.set(1.08f, 1f, 0.86f) })

        val flapFrontMesh = carved(0.18f, 0.25f, 0.036f, 0.009f, 0.008f, 0.075f)
        pelvis.add(StandardNode(flapFrontMesh, stoneDarkMat, castShadow = true).apply { position.set(0f, -0.18f, 0.165f); rotX = -0.09f })
        val flapTrimMesh = carved(0.173f, 0.021f, 0.04f, 0.009f, 0.004f)
        pelvis.add(StandardNode(flapTrimMesh, goldMat, castShadow = true).apply { position.set(0f, -0.29f, 0.175f); rotX = -0.09f })
        val flapBackMesh = track(PolyhedronBuilder.createBoxMesh(0.21f, 0.26f, 0.032f))
        pelvis.add(StandardNode(flapBackMesh, stoneDarkMat, castShadow = true).apply { position.set(0f, -0.18f, -0.165f); rotX = 0.10f })

        addArcaneMote(pelvis, Vector3(0f, 0.11f, 0f), 0.046f, 1.6f)

        // --- TORSO & MANTLE ---
        pelvis.add(torso)
        val torsoMesh = track(PolyhedronBuilder.createCylinderMesh(0.24f, 0.16f, 0.46f, 8))
        torso.add(StandardNode(torsoMesh, stoneDarkMat, castShadow = true).apply { position.set(0f, 0.26f, 0f); scale.set(1.06f, 1f, 0.82f) })
        val chestTabMesh = track(PolyhedronBuilder.createBoxMesh(0.065f, 0.16f, 0.032f))
        torso.add(StandardNode(chestTabMesh, stoneCarvedMat, castShadow = true).apply { position.set(0f, 0.14f, 0.158f) })
        val chestGemMesh = track(PolyhedronBuilder.createOctahedronMesh(0.026f))
        torso.add(StandardNode(chestGemMesh, arcaneMat, castShadow = false).apply { position.set(0f, 0.13f, 0.178f); scale.set(0.8f, 1.35f, 0.6f) })

        buildMantle(bronzeMat)

        // --- HEAD & OPEN HOOD ---
        torso.add(head)
        head.add(eyesGrp)
        val eyeMesh = track(PolyhedronBuilder.createBoxMesh(0.052f, 0.016f, 0.014f))
        eyesGrp.add(BasicNode(eyeMesh, eyesMat).apply { position.set(-0.050f, 0f, 0f); rotY = -0.18f; rotZ = -0.20f })
        eyesGrp.add(BasicNode(eyeMesh, eyesMat).apply { position.set(0.050f, 0f, 0f); rotY = 0.18f; rotZ = 0.20f })

        buildHood(bronzeMat)
        head.add(StandardNode(track(PolyhedronBuilder.createOctahedronMesh(0.032f)), goldMat).apply {
            position.set(0f, -0.126f, 0.266f)
            scale.set(0.85f, 1.24f, 0.48f)
        })

        head.add(hoodAnchor)
        val hoodTailContainer = SceneNode()
        val hoodTailCone = track(PolyhedronBuilder.createConeMesh(0.095f, 0.40f, 5))
        hoodTailContainer.add(
            StandardNode(hoodTailCone, cloakMat, castShadow = true).apply {
                rotX = (PI * 0.5).toFloat()
                position.set(0f, 0f, 0.20f)
            },
        )
        hoodTailMeshNode = hoodTailContainer
        worldEffectsRoot.add(hoodTailMeshNode)

        // --- DETACHED ARMS ---
        val armUpperLen = 0.37f
        val armLowerLen = 0.34f
        val upperArmMesh = carved(0.134f, 0.25f, 0.134f, 0.036f, 0.016f, 0.10f)
        val upperCuffMesh = track(PolyhedronBuilder.createCylinderMesh(0.076f, 0.076f, 0.032f, 8))
        val lowerArmMesh = carved(0.148f, 0.24f, 0.142f, 0.038f, 0.018f, -0.12f)
        val lowerCuffMesh = carved(0.172f, 0.029f, 0.166f, 0.041f, 0.005f)
        val wristRadius = 0.026f
        val bridgeOrbMesh = track(PolyhedronBuilder.createOctahedronMesh(wristRadius))

        fun createDetachedArm(side: Float): DetachedArm {
            val shoulder = SceneNode().apply { position.set(side * 0.30f, 0.42f, 0f) }
            torso.add(shoulder)
            shoulder.add(StandardNode(upperArmMesh, stoneDarkMat, castShadow = true).apply { position.set(0f, -0.17f, 0f) })
            shoulder.add(StandardNode(upperCuffMesh, bronzeMat, castShadow = true).apply { position.set(0f, -0.26f, 0f) })

            val elbow = SceneNode().apply { position.set(0f, -armUpperLen, 0f) }
            shoulder.add(elbow)
            addArcaneMote(elbow, Vector3(0f, 0.01f, 0f), 0.030f, -side * 2.2f)

            elbow.add(StandardNode(lowerArmMesh, stoneCarvedMat, castShadow = true).apply { position.set(0f, -0.185f, 0f) })
            elbow.add(StandardNode(lowerCuffMesh, bronzeMat, castShadow = true).apply { position.set(0f, -0.28f, 0f) })

            val wristEnd = SceneNode().apply { position.set(0f, -armLowerLen, 0f) }
            elbow.add(wristEnd)

            val bridgeGrp = SceneNode()
            worldEffectsRoot.add(bridgeGrp)
            val bridgeOrb = StandardNode(bridgeOrbMesh, arcaneMat, castShadow = false)
            bridgeGrp.add(bridgeOrb)
            arcaneSpinners.add(ArcaneSpinner(bridgeOrb, side * 2.8f, side, wristRadius))

            return DetachedArm(side, shoulder, elbow, wristEnd, bridgeGrp, armUpperLen, armLowerLen)
        }

        leftArm = createDetachedArm(-1f)
        rightArm = createDetachedArm(1f)

        // --- TWO-HANDED GREATSWORD RIG ---
        torso.add(swordRig)
        torso.add(idleHandL)
        torso.add(idleHandR)
        swordRig.add(swordYawGrp)
        swordYawGrp.add(swordPitchGrp)
        swordPitchGrp.add(weapon)

        swordModel.rotX = PI.toFloat()
        swordModel.position.y = RelicSword.GRIP_Y
        weapon.add(swordModel)
        relic = RelicSword.build(swordModel, ::track, ::track)

        val handBaseMesh = carved(0.10f, 0.104f, 0.112f, 0.021f, 0.013f)
        val handPlateMesh = carved(0.112f, 0.05f, 0.118f, 0.022f, 0.009f)
        fun addGauntlet(parent: SceneNode, yPos: Float): SceneNode {
            val hGrp = SceneNode().apply { position.set(0f, yPos, 0f) }
            parent.add(hGrp)
            hGrp.add(StandardNode(handBaseMesh, stoneDarkMat, castShadow = true))
            hGrp.add(StandardNode(handPlateMesh, stoneCarvedMat, castShadow = true).apply { position.set(0f, 0.01f, 0.008f) })
            return hGrp
        }
        armedHands.add(addGauntlet(weapon, 0.10f))
        armedHands.add(addGauntlet(weapon, -0.15f))
        freeHands.add(addGauntlet(idleHandR, 0f))
        freeHands.add(addGauntlet(idleHandL, 0f))

        weapon.add(gripTop)
        weapon.add(gripBottom)

        weapon.add(weaponBladeBase)
        weapon.add(weaponTip)

        // --- DETACHED LEGS ---
        val thighMesh = carved(0.176f, 0.30f, 0.166f, 0.044f, 0.017f, 0.10f)
        val shinMesh = carved(0.166f, 0.27f, 0.16f, 0.042f, 0.015f, -0.06f)
        val greaveMesh = carved(0.116f, 0.218f, 0.074f, 0.022f, 0.016f, 0.14f)
        val ankleCuffMesh = track(PolyhedronBuilder.createCylinderMesh(0.098f, 0.098f, 0.032f, 7))
        val bootMesh = carved(0.15f, 0.088f, 0.255f, 0.028f, 0.014f)
        val toeMesh = carved(0.135f, 0.042f, 0.133f, 0.025f, 0.011f)

        fun createDetachedLeg(side: Float): DetachedLeg {
            val hip = SceneNode().apply { position.set(side * 0.155f, -0.05f, 0f) }
            pelvis.add(hip)
            hip.add(StandardNode(thighMesh, stoneDarkMat, castShadow = true).apply { position.set(0f, -0.20f, 0f) })

            val knee = SceneNode().apply { position.set(0f, -0.44f, 0f) }
            hip.add(knee)
            addArcaneMote(knee, Vector3(0f, 0.015f, 0f), 0.032f, -side * 2.1f)

            knee.add(StandardNode(shinMesh, stoneDarkMat, castShadow = true).apply { position.set(0f, -0.195f, 0f) })
            knee.add(StandardNode(greaveMesh, stoneCarvedMat, castShadow = true).apply { position.set(0f, -0.19f, 0.072f) })
            knee.add(StandardNode(ankleCuffMesh, bronzeMat, castShadow = true).apply { position.set(0f, -0.31f, 0f) })
            addArcaneMote(knee, Vector3(0f, -0.349f, 0.01f), 0.023f, side * 2.6f)

            knee.add(StandardNode(bootMesh, stoneDarkMat, castShadow = true).apply { position.set(0f, -0.419f, 0.042f) })
            knee.add(StandardNode(toeMesh, stoneCarvedMat, castShadow = true).apply { position.set(0f, -0.388f, 0.095f) })
            return DetachedLeg(hip, knee)
        }

        leftLeg = createDetachedLeg(-1f)
        rightLeg = createDetachedLeg(1f)

        // --- CAPE ANCHORS ---
        val cols = 9
        for (c in 0 until cols) {
            val u = c.toFloat() / (cols - 1)
            val ang = (u - 0.5f) * PI.toFloat() * 0.78f
            val ax = sin(ang) * 0.305f
            val az = -cos(ang) * 0.195f - 0.012f
            val ay = 0.455f - abs(u - 0.5f) * 0.06f
            val anchor = SceneNode().apply { position.set(ax, ay, az) }
            torso.add(anchor)
            capeAnchors.add(anchor)
        }

        // --- BODY SPHERE COLLIDERS ---
        fun addCollider(parent: SceneNode, x: Float, y: Float, z: Float, radius: Float) {
            val node = SceneNode().apply { position.set(x, y, z) }
            parent.add(node)
            colliders.add(BodyCollider(node, radius))
        }
        addCollider(head, 0f, 0.06f, -0.02f, 0.23f)
        addCollider(torso, 0f, 0.26f, 0.01f, 0.27f)
        addCollider(pelvis, 0f, -0.02f, 0.01f, 0.24f)
        addCollider(leftLeg.hip, 0f, -0.21f, 0f, 0.14f)
        addCollider(rightLeg.hip, 0f, -0.21f, 0f, 0.14f)
        addCollider(leftLeg.knee, 0f, -0.21f, 0f, 0.13f)
        addCollider(rightLeg.knee, 0f, -0.21f, 0f, 0.13f)

        root.updateWorldMatrices(null)
        cape = CapeSimulation(StandardMaterial(goldMat.colorLinear, roughness = 0.65f, doubleSided = true))
        dragDust = SwordDragDust(40)
        swordTrail = SwordTrailRibbon(48)
        swordArc = SwordTrailRibbon(48, vertical = true)
    }

    /** Per-frame state fed by the physics controller (movement itself lives outside the rig). */
    class Motion {
        val moveVel = Vector3()
        var moving = false
        var airborne = false
        var vy = 0f
        var jumpV0 = 5f
        /** 0 = takeoff, 0.5 = apex, 1 = landing (jump from vy, dodge from its timer). */
        var airT = 0f
        var lockedOn = false
        var dodging = false
        /** Dodge direction in character-local axes: x = local +X (character's left), z = forward. */
        val dodgeLocal = Vector3()
        var groundY = 0f
        /** Signed run-cycle speed factor (negative = backpedal). */
        var runSpeedFactor = 1f
        var justTookOff = false
        var justLanded = false
        var landImpact = 0f
    }

    var floorY = 0f
        private set
    private var runPhase = 0f
    private var landTimer = 0f
    private var landDur = 0.14f

    /** Long, deep three-point landing used after leaping off the Colossus. */
    private var clothResetPending = false
    private var clothCalm = 0f

    /** After a teleport: on the next update the cape and hood tail are laid back in their rest drape on the new pose,
     *  pre-settled, and held calm for a moment while the body blends into it. */
    fun settleCloth() {
        clothResetPending = true
    }

    fun heroLanding() {
        landTimer = HERO_LAND
        landDur = HERO_LAND
    }

    var swingId = 0
        private set

    /** 0..1 progress through the current swing, or -1 when not attacking. */
    val attackCycle: Float
        get() = if (attackTimer > 0f) MathUtils.clamp(1f - attackTimer / attackDuration, 0f, 1f) else -1f

    val isAttacking: Boolean get() = attackTimer > 0f

    fun triggerAttack(): Boolean {
        if (attackTimer > 0.16f) return false
        if (attackTimer > 0f) {
            comboSide = -activeSwingFrom
        }
        activeSwingFrom = comboSide
        attackTimer = attackDuration
        swingId++
        return true
    }

    fun cancelAttack() {
        if (attackTimer > 0f) {
            attackTimer = 0f
            comboSide = -activeSwingFrom
        }
    }

    fun getBladeSegment(outBase: Vector3, outTip: Vector3) {
        weaponBladeBase.getWorldPosition(outBase)
        weaponTip.getWorldPosition(outTip)
    }

    fun update(dt: Float, t: Float, m: Motion) {
        val shimmer = resonance * (0.85f + 0.15f * sin(t * 7f))
        relic.bladeMat.emissiveIntensity = 0.55f + 2.6f * shimmer
        relic.glowMat.emissiveIntensity = 2.2f + 3.5f * shimmer
        airFlow.set(0f, 0f, 0f)
        floorY = m.groundY
        airFlow.x -= m.moveVel.x * 2.2f
        airFlow.z -= m.moveVel.z * 2.2f

        if (m.justTookOff) dragDust.burst(root.position, 5, 0.95f)
        if (m.justLanded) {
            dragDust.burst(root.position, 7, 1.15f)
            if (m.landImpact > 3f && landTimer < 0.14f) { landTimer = 0.14f; landDur = 0.14f }
        }
        if (landTimer > 0f) landTimer = max(0f, landTimer - dt)
        val stride = (runPhase / PI).toInt()
        runPhase += dt * 10.2f * m.runSpeedFactor
        if (m.moving && (runPhase / PI).toInt() != stride) {
            val stone = m.groundY > Terrain.height(root.position.x, root.position.z) + 0.01f
            Audio.play(if (stone) "footstep_stone" else "footstep_sand", 0.24f, jitter = 0.1f)
        }

        val landing = landTimer > 0f && !m.airborne && !m.dodging
        if (deathTime >= 0f) {
            deathTime += dt
            if (!deathLanded && deathTime > DEATH_FALL) {
                deathLanded = true
                dragDust.burst(root.position, 9, 1.2f)
                Audio.play("player_land", 0.9f, pitch = 0.8f, jitter = 0.04f)
            }
        } else if (deathLanded) {
            deathLanded = false
            pelvis.position.set(0f, 0.96f, 0f)
        }
        val lowerState = when {
            deathTime >= 0f -> "dead"
            pullPose >= 0f -> "pose"
            m.dodging -> "dodge"
            m.airborne -> "jump"
            landing -> "land"
            m.moving -> "run"
            else -> "idle"
        }
        val upperState = when {
            deathTime >= 0f -> "dead"
            pullPose >= 0f -> "pose"
            attackTimer > 0f -> "attack"
            m.dodging -> "dodge"
            m.airborne || landing -> "jump"
            m.lockedOn -> "idle"
            m.moving -> "run"
            else -> "idle"
        }
        var trailEmitting = false
        val airT = if (landing) 1f else m.airT

        val hoverTorso = sin(t * 3.0f) * 0.010f
        torso.position.y = 0.165f + hoverTorso

        // --- LAYER 1: LOWER BODY ---
        var pelvisYawOffset = 0f
        when (lowerState) {
            "dead" -> {
                val f = (deathTime / DEATH_FALL).coerceAtMost(1f)
                val after = max(0f, deathTime - DEATH_FALL)
                val bounce = exp(-after * 7f) * sin(after * 15f) * 0.16f
                val tip = 1.42f * f * f - bounce
                val buckle = smoothstep(0f, 0.45f, deathTime)
                val reach = 0.96f - 0.32f * buckle
                pelvis.position.set(0f, max(0.16f, reach * cos(tip)), -reach * sin(tip))
                pelvis.rotX = -tip
                pelvis.rotY = dampVal(pelvis.rotY, 0.18f, 6f, dt)
                pelvis.rotZ = dampVal(pelvis.rotZ, 0.12f, 6f, dt)
                dampRot(leftLeg.hip, -0.55f * buckle + 0.35f * f, 0f, -0.22f, 9f, dt)
                dampRot(leftLeg.knee, 0.95f * buckle - 0.55f * f, 0f, 0f, 9f, dt)
                dampRot(rightLeg.hip, -0.25f * buckle + 0.15f * f, 0f, 0.30f, 9f, dt)
                dampRot(rightLeg.knee, 0.70f * buckle - 0.30f * f, 0f, 0f, 9f, dt)
            }
            "pose" -> {
                val heave = smoothstep(0.30f, PULL_FREE, pullPose) * (1f - smoothstep(PULL_FREE, 0.9f, pullPose))
                pelvis.position.y = MathUtils.lerp(pelvis.position.y, 0.96f - heave * 0.14f, 1f - exp(-10f * dt))
                dampRot(pelvis, 0.06f - heave * 0.08f, 0f, 0f, 10f, dt)
                dampRot(leftLeg.hip, -0.30f - heave * 0.35f, 0f, -0.10f, 10f, dt)
                dampRot(leftLeg.knee, 0.30f + heave * 0.55f, 0f, 0f, 10f, dt)
                dampRot(rightLeg.hip, 0.26f - heave * 0.10f, 0f, 0.10f, 10f, dt)
                dampRot(rightLeg.knee, 0.22f + heave * 0.40f, 0f, 0f, 10f, dt)
            }
            "idle" -> {
                val breath = sin(t * 2.1f)
                pelvis.position.y = MathUtils.lerp(pelvis.position.y, 0.96f + breath * 0.016f, 1f - exp(-10f * dt))
                pelvisYawOffset = comboSide * 0.16f
                dampRot(pelvis, 0.04f, pelvisYawOffset, 0f, 10f, dt)
                dampRot(leftLeg.hip, -0.10f, 0f, -0.07f, 10f, dt)
                dampRot(leftLeg.knee, 0.16f, 0f, 0f, 10f, dt)
                dampRot(rightLeg.hip, 0.12f, 0f, 0.07f, 10f, dt)
                dampRot(rightLeg.knee, 0.14f, 0f, 0f, 10f, dt)
            }
            "run" -> {
                val w = runPhase
                val s = sin(w)
                val bounce = abs(cos(w)) * 0.088f
                pelvis.position.y = MathUtils.lerp(pelvis.position.y, 0.91f + bounce, 1f - exp(-18f * dt))
                pelvisYawOffset = -s * 0.14f
                dampRot(pelvis, 0.14f, pelvisYawOffset, s * 0.04f, 16f, dt)
                dampRot(leftLeg.hip, s * 0.88f - 0.10f, 0f, -0.05f, 18f, dt)
                dampRot(leftLeg.knee, max(0.08f, -cos(w) * 1.0f + 0.50f), 0f, 0f, 18f, dt)
                dampRot(rightLeg.hip, -s * 0.88f - 0.10f, 0f, 0.05f, 18f, dt)
                dampRot(rightLeg.knee, max(0.08f, cos(w) * 1.0f + 0.50f), 0f, 0f, 18f, dt)
            }
            "jump" -> {
                pelvis.position.y = MathUtils.lerp(pelvis.position.y, 0.95f, 1f - exp(-26f * dt))
                pelvisYawOffset = comboSide * blendJumpPhase(0.22f, 0.14f, 0.06f, airT)
                dampRot(
                    pelvis,
                    blendJumpPhase(0.20f, 0.15f, 0.10f, airT),
                    pelvisYawOffset,
                    blendJumpPhase(-0.04f, 0f, 0.03f, airT),
                    20f,
                    dt,
                )
                dampRot(leftLeg.hip, blendJumpPhase(-0.86f, -0.98f, -0.34f, airT), 0f, -0.08f, 22f, dt)
                dampRot(leftLeg.knee, blendJumpPhase(1.18f, 1.42f, 0.42f, airT), 0f, 0f, 22f, dt)
                dampRot(rightLeg.hip, blendJumpPhase(0.44f, 0.10f, 0.22f, airT), 0f, 0.08f, 22f, dt)
                dampRot(rightLeg.knee, blendJumpPhase(0.14f, 1.02f, 0.66f, airT), 0f, 0f, 22f, dt)
            }
            "land" -> {
                val landT = 1f - landTimer / landDur
                val hero = if (landDur > 0.14f) (if (landT < 0.7f) 1f else (1f - landT) / 0.3f) else 0f
                val jumpH = -sin(landT * PI.toFloat()) * 0.20f * (1f - hero) - 0.42f * hero
                pelvis.position.y = MathUtils.lerp(pelvis.position.y, 0.95f + jumpH, 1f - exp(-28f * dt))
                pelvisYawOffset = comboSide * 0.10f
                dampRot(pelvis, 0.28f + 0.3f * hero, pelvisYawOffset, 0f, 24f, dt)
                dampRot(leftLeg.hip, -0.78f - 0.55f * hero, 0f, -0.08f, 24f, dt)
                dampRot(leftLeg.knee, 1.26f + 0.6f * hero, 0f, 0f, 24f, dt)
                dampRot(rightLeg.hip, 0.24f + 0.5f * hero, 0f, 0.08f, 24f, dt)
                dampRot(rightLeg.knee, 0.92f + 0.9f * hero, 0f, 0f, 24f, dt)
            }
            "dodge" -> {
                // Quick evasive hop: legs tuck mid-air, body leans into the hop direction.
                val tuck = sin(airT.coerceIn(0f, 1f) * PI.toFloat())
                val dx = m.dodgeLocal.x
                val dz = m.dodgeLocal.z
                pelvis.position.y = MathUtils.lerp(pelvis.position.y, 0.93f - tuck * 0.03f, 1f - exp(-26f * dt))
                pelvisYawOffset = comboSide * 0.10f
                dampRot(pelvis, 0.10f + dz * 0.16f, pelvisYawOffset, -dx * 0.14f, 22f, dt)
                dampRot(leftLeg.hip, -0.30f - tuck * 0.55f + dz * 0.20f, 0f, -0.06f + dx * 0.10f, 24f, dt)
                dampRot(leftLeg.knee, 0.60f + tuck * 0.80f, 0f, 0f, 24f, dt)
                dampRot(rightLeg.hip, 0.18f - tuck * 0.30f - dz * 0.20f, 0f, 0.06f + dx * 0.10f, 24f, dt)
                dampRot(rightLeg.knee, 0.50f + tuck * 0.55f, 0f, 0f, 24f, dt)
            }
        }

        // --- LAYER 2: UPPER BODY + TWO-HANDED GREATSWORD ---
        var ikSideHint = comboSide
        floorBlend = if (upperState == "attack") 0f else min(1f, floorBlend + dt / FLOOR_EASE)
        val free = !swordModel.visible && upperState != "pose"
        if (free) {
            val running = upperState == "run"
            val swing = sin(runPhase - 0.12f)
            val breath = sin(t * 2.1f)
            for (side in -1..1 step 2) {
                val hand = if (side < 0) idleHandL else idleHandR
                val forward = -side * swing
                when {
                    running -> dampPos(hand, side * (0.36f - 0.055f * forward),
                        -0.13f + 0.16f * forward + 0.09f * forward * forward,
                        0.14f + 0.38f * forward, 21f, dt)
                    upperState == "jump" -> dampPos(hand, side * (0.48f + 0.20f * sin(PI * airT).toFloat()),
                        -0.12f, 0.13f + side * 0.14f, 14f, dt)
                    upperState == "dodge" -> dampPos(hand, side * 0.31f, 0.12f, 0.38f, 20f, dt)
                    else -> dampPos(hand, side * 0.37f, -0.325f + breath * 0.009f,
                        0.085f + side * 0.035f + breath * 0.018f, 12f, dt)
                }
            }
        }
        when (upperState) {
            "dead" -> {
                val limp = smoothstep(0f, DEATH_FALL, deathTime)
                dampRot(torso, -0.10f * limp, 0.20f * limp, 0f, 8f, dt)
                dampRot(head, -0.35f * limp, 0.55f * limp, 0.15f * limp, 7f, dt)
                dampPos(swordRig, 0.30f, 0.05f, 0.30f, 6f, dt)
                dampRot(swordRig, 0f, 0f, 0.5f * limp, 6f, dt)
                swordYawGrp.rotY = dampVal(swordYawGrp.rotY, 1.9f, 6f, dt)
                swordPitchGrp.rotX = dampVal(swordPitchGrp.rotX, 1.2f, 6f, dt)
            }
            "pose" -> {
                ikSideHint = 0f
                if (pullPose < PULL_FREE) {
                    val reach = smoothstep(0f, 0.30f, pullPose)
                    val heave = smoothstep(0.30f, PULL_FREE, pullPose)
                    dampRot(torso, 0.22f * reach - heave * 0.30f, 0f, 0f, 9f, dt)
                    dampRot(head, -0.28f * reach + heave * 0.10f, 0f, 0f, 9f, dt)
                    root.updateWorldMatrices(null)
                    ikGripWorld.set(pullGrip)
                    torso.worldToLocal(ikGripWorld)
                    val k = 1f - exp(-14f * dt)
                    idleHandR.position.lerp(ikTargetLocal.set(ikGripWorld).add(0.05f, 0.06f, 0f), k * reach + (1f - reach) * 0.08f)
                    idleHandL.position.lerp(ikTargetLocal.set(ikGripWorld).add(-0.05f, -0.06f, 0f), k * reach + (1f - reach) * 0.08f)
                } else {
                    val hoist = smoothstep(PULL_FREE, 0.86f, pullPose)
                    dampRot(torso, -0.16f * hoist, 0f, 0f, 12f, dt)
                    dampRot(head, -0.30f * hoist, 0f, 0f, 12f, dt)
                    dampPos(swordRig, 0.02f, MathUtils.lerp(0.36f, 0.72f, hoist), MathUtils.lerp(0.40f, 0.10f, hoist), 16f, dt)
                    dampRot(swordRig, 0f, 0f, 0f, 16f, dt)
                    swordYawGrp.rotY = dampVal(swordYawGrp.rotY, 0f, 16f, dt)
                    swordPitchGrp.rotX = dampVal(swordPitchGrp.rotX, MathUtils.lerp(-1.2f, -1.52f, hoist), 16f, dt)
                    trailEmitting = hoist in 0.05f..0.7f
                }
            }
            "idle" -> {
                val breath = sin(t * 2.1f)
                val s = if (free) 0.2f else comboSide
                dampRot(torso, 0.07f + breath * 0.02f, s * 0.24f, 0f, 10f, dt)
                dampRot(head, -0.05f, -s * 0.34f, 0f, 10f, dt)
                val px = if (s > 0f) 0.26f else -0.18f
                dampPos(swordRig, px, 0.16f + breath * 0.015f, 0.45f, 10f, dt)
                dampRot(swordRig, 0f, 0f, s * 0.16f, 10f, dt)
                swordYawGrp.rotY = dampVal(swordYawGrp.rotY, s * 1.62f, 10f, dt)
                swordPitchGrp.rotX = dampVal(swordPitchGrp.rotX, 0.28f + breath * 0.025f, 10f, dt)
                if (!free && (lowerState == "idle" || lowerState == "run")) dragTipOnFloor(floorY + 0.02f)
            }
            "run" -> {
                val w = runPhase
                val osc = sin(w)
                if (free) {
                    dampRot(torso, 0.17f, osc * 0.34f, -osc * 0.045f, 18f, dt)
                    dampRot(head, -0.17f, -osc * 0.18f, 0f, 18f, dt)
                } else {
                    val s = comboSide
                    dampRot(torso, 0.30f, s * 0.26f + osc * 0.08f, -s * 0.04f, 14f, dt)
                    dampRot(head, -0.20f, -s * 0.26f - osc * 0.06f, 0f, 14f, dt)
                    val px = if (s > 0f) 0.30f else -0.22f
                    dampPos(swordRig, px, 0.06f + abs(osc) * 0.02f, 0.32f, 14f, dt)
                    dampRot(swordRig, 0f, 0f, s * 0.14f, 14f, dt)
                    swordYawGrp.rotY = dampVal(swordYawGrp.rotY, s * 2.26f + osc * 0.04f, 14f, dt)
                    swordPitchGrp.rotX = dampVal(swordPitchGrp.rotX, 0.74f - abs(osc) * 0.04f, 14f, dt)
                    if (lowerState == "run") dragTipOnFloor(floorY + 0.02f)
                }
            }
            "jump" -> {
                val s = comboSide
                val px = if (s > 0f) 0.28f else -0.20f
                dampRot(torso, blendJumpPhase(0.20f, 0.26f, 0.12f, airT), s * blendJumpPhase(0.24f, 0.16f, 0.20f, airT), 0f, 20f, dt)
                dampRot(head, blendJumpPhase(-0.16f, -0.04f, 0.08f, airT), -s * blendJumpPhase(0.24f, 0.16f, 0.18f, airT), 0f, 18f, dt)
                dampPos(swordRig, px, blendJumpPhase(0.10f, 0.18f, 0.24f, airT), 0.42f, 20f, dt)
                dampRot(swordRig, 0f, 0f, s * blendJumpPhase(0.18f, 0.12f, 0.08f, airT), 20f, dt)
                swordYawGrp.rotY = dampVal(swordYawGrp.rotY, s * blendJumpPhase(2.12f, 1.98f, 1.84f, airT), 20f, dt)
                swordPitchGrp.rotX = dampVal(swordPitchGrp.rotX, blendJumpPhase(0.56f, 0.32f, 0.08f, airT), 20f, dt)
            }
            "dodge" -> {
                val s = comboSide
                val px = if (s > 0f) 0.28f else -0.20f
                val dx = m.dodgeLocal.x
                val dz = m.dodgeLocal.z
                dampRot(torso, 0.10f + dz * 0.32f, s * 0.20f, -dx * 0.28f, 22f, dt)
                dampRot(head, -0.08f - dz * 0.14f, -s * 0.22f, dx * 0.10f, 20f, dt)
                dampPos(swordRig, px, 0.14f, 0.42f - dz * 0.06f, 20f, dt)
                dampRot(swordRig, 0f, 0f, s * 0.16f, 20f, dt)
                swordYawGrp.rotY = dampVal(swordYawGrp.rotY, s * 1.80f, 20f, dt)
                swordPitchGrp.rotX = dampVal(swordPitchGrp.rotX, 0.30f, 20f, dt)
            }
            "attack" -> {
                val fromSide = activeSwingFrom
                val cycle = MathUtils.clamp(1f - attackTimer / attackDuration, 0f, 1f)
                attackTimer = max(0f, attackTimer - dt)
                if (attackTimer <= 0f) {
                    comboSide = -activeSwingFrom
                }

                val toSide = -fromSide
                ikSideHint = if (cycle < 0.42f) fromSide else toSide

                val torsoBaseLean = if (lowerState == "run") 0.22f else 0.13f
                val startYaw = fromSide * 1.66f
                val windupYaw = fromSide * 2.15f
                val endSweepYaw = toSide * 1.98f
                val settleYaw = toSide * 1.66f
                val slashRoll = fromSide * 0.20f

                if (cycle < 0.22f) {
                    val u = smoothstep(0f, 1f, cycle / 0.22f)
                    val yawNow = MathUtils.lerp(startYaw, windupYaw, u)
                    val px = if (fromSide > 0f) 0.28f else -0.20f
                    dampRot(torso, torsoBaseLean, fromSide * 0.58f - pelvisYawOffset, fromSide * 0.06f, 20f, dt)
                    dampRot(head, -0.07f, -fromSide * 0.52f, 0f, 20f, dt)
                    dampPos(swordRig, px, 0.24f, 0.44f, 22f, dt)
                    dampRot(swordRig, 0f, 0f, slashRoll, 20f, dt)
                    swordYawGrp.rotY = dampVal(swordYawGrp.rotY, yawNow, 26f, dt)
                    swordPitchGrp.rotX = dampVal(swordPitchGrp.rotX, 0.12f, 20f, dt)
                    levelBlade(-0.08f, smoothstep(0f, 1f, cycle / 0.22f))
                } else if (cycle < 0.54f) {
                    val rawP = (cycle - 0.22f) / 0.32f
                    val u = if (rawP < 0.5f) 4f * rawP * rawP * rawP else 1f - (-2f * rawP + 2f).pow(3) / 2f
                    val yawNow = MathUtils.lerp(windupYaw, endSweepYaw, u)
                    val torsoYaw = MathUtils.lerp(fromSide * 0.58f, toSide * 0.64f, u)
                    val pxFrom = if (fromSide > 0f) 0.28f else -0.20f
                    val pxTo = if (toSide > 0f) 0.28f else -0.20f
                    val px = MathUtils.lerp(pxFrom, pxTo, u)
                    val forwardReach = 0.46f + sin(u * PI.toFloat()) * 0.14f

                    dampRot(torso, torsoBaseLean + 0.06f, torsoYaw - pelvisYawOffset, -fromSide * 0.07f, 28f, dt)
                    dampRot(head, -0.09f, -torsoYaw * 0.85f, 0f, 24f, dt)

                    swordRig.position.set(px, 0.25f, forwardReach)
                    swordRig.rotX = 0f; swordRig.rotY = 0f; swordRig.rotZ = slashRoll
                    swordYawGrp.rotY = yawNow
                    swordPitchGrp.rotX = 0.05f
                    levelBlade(0.03f, 1f)

                    trailEmitting = rawP > 0.04f && rawP < 0.96f
                    airFlow.x += toSide * 6.5f
                    airFlow.z -= 6.0f
                } else {
                    val restP = (cycle - 0.54f) / 0.46f
                    val overshoot = sin(min(restP * 2.2f, 1f) * PI.toFloat()) * toSide * 0.10f
                    val yawNow = MathUtils.lerp(endSweepYaw, settleYaw, smoothstep(0f, 0.65f, restP)) + overshoot
                    val px = if (toSide > 0f) 0.26f else -0.18f

                    dampRot(torso, torsoBaseLean, toSide * 0.32f - pelvisYawOffset, 0f, 12f, dt)
                    dampRot(head, -0.05f, -toSide * 0.36f, 0f, 12f, dt)
                    dampPos(swordRig, px, MathUtils.lerp(0.25f, 0.17f, restP), 0.45f, 14f, dt)
                    dampRot(swordRig, 0f, 0f, MathUtils.lerp(slashRoll, toSide * 0.16f, restP), 14f, dt)
                    swordYawGrp.rotY = dampVal(swordYawGrp.rotY, yawNow, 18f, dt)
                    swordPitchGrp.rotX = dampVal(swordPitchGrp.rotX, MathUtils.lerp(-0.08f, 0.28f, restP), 14f, dt)
                }
            }
        }

        val armed = swordModel.visible
        for (h in armedHands) h.visible = armed
        for (h in freeHands) h.visible = !armed
        if (!armed) trailEmitting = false

        // Solve 2-Bone IK for both detached arms
        updateTwoHandedArmIK(ikSideHint)

        // Arcane joint motes pulse & spin
        val pulse = 2.15f + sin(t * 3.4f) * 0.45f
        arcaneMat.emissiveIntensity = pulse
        for (i in 0 until arcaneSpinners.size) {
            val sp = arcaneSpinners[i]
            sp.node.rotY = t * sp.speed + sp.phase
            sp.node.rotX = sin(t * 2.0f + sp.phase) * 0.35f
        }

        // Subtle golden eye blink
        blinkTimer -= dt
        if (blinkTimer <= 0f) {
            eyesGrp.scale.y = 0.08f
            if (blinkTimer < -0.11f) {
                eyesGrp.scale.y = 1.0f
                blinkTimer = 2.4f + MathUtils.random(3.2f)
            }
        } else {
            eyesGrp.scale.y = MathUtils.lerp(eyesGrp.scale.y, 1.0f, 1f - exp(-22f * dt))
        }

        if (clothResetPending) {
            clothResetPending = false
            clothCalm = CLOTH_CALM
            cape.reset()
            hoodInitialized = false
            repeat(30) { cape.update(1f / 60f, 0f, 0f, Vector3.Zero, 0.6f) }
        }
        clothCalm = max(0f, clothCalm - dt)
        val calm = clothCalm / CLOTH_CALM
        cape.update(dt, t, windStrength * (1f - calm), airFlow, 1f - 0.5f * calm)
        dragDust.update(dt, upperState == "run" || (m.moving && !m.airborne && !m.dodging), airFlow, armed)
        swordTrail.update(dt, trailEmitting)
        swordArc.update(dt, trailEmitting)
    }

    private val jointCenter = Vector3()

    /** Called after scene traversal so wrist bridges and rig joints share the current pose. */
    fun drawJointGlows(particles: SoftParticles, time: Float) {
        if (!root.visible || !worldEffectsRoot.visible) return
        for (joint in arcaneSpinners) {
            joint.node.getWorldPosition(jointCenter)
            val pulse = sin(time * 3.4f + joint.phase * 0.35f)
            val radius = joint.radius * (4.15f + 0.28f * pulse)
            particles.sprite(SoftParticles.GLOW_SPRITE, jointCenter, radius, 0x00baff, 0.51f + 0.07f * pulse, 0f)
        }
    }

    private val CAPE_FRONT_MARGIN = 0.05f
    private val CLOTH_CALM = 0.5f
    private val HOOD_SAMPLES = floatArrayOf(0.35f, 0.6f, 0.8f, 1f)

    private val bladeA = Vector3()
    private val bladeB = Vector3()

    private fun levelBlade(targetDown: Float, strength: Float) {
        repeat(2) {
            root.updateWorldMatrices(null)
            weaponBladeBase.getWorldPosition(bladeA)
            weaponTip.getWorldPosition(bladeB)
            val cur = atan2(bladeA.y - bladeB.y, hypot(bladeB.x - bladeA.x, bladeB.z - bladeA.z))
            swordPitchGrp.rotX += (targetDown - cur) * strength
        }
    }

    /** 0 right after a swing, easing to 1 so the blade lowers onto the floor instead of snapping there. */
    private var floorBlend = 1f

    private fun dragTipOnFloor(tipY: Float) {
        val held = swordPitchGrp.rotX
        repeat(3) {
            root.updateWorldMatrices(null)
            weaponTip.getWorldPosition(bladeB)
            swordPitchGrp.rotX = (swordPitchGrp.rotX + (bladeB.y - tipY) / 1.9f).coerceIn(0.2f, 1.45f)
        }
        swordPitchGrp.rotX = MathUtils.lerp(held, swordPitchGrp.rotX, smoothstep(0f, 1f, floorBlend))
    }

    private fun updateTwoHandedArmIK(sideSign: Float) {
        root.updateWorldMatrices(null)
        val armed = swordModel.visible
        if (!armed) ikPole.set(0.18f, -0.25f, -1f) else ikPole.set(1.08f, -0.26f, -0.32f)
        solveDetachedArmIK(rightArm, if (armed) gripTop else idleHandR, ikPole, 0.075f)
        if (!armed) ikPole.set(-0.18f, -0.25f, -1f) else ikPole.set(-1.08f, -0.26f, -0.32f - (if (armed && sideSign > 0f) 0.14f else 0f))
        solveDetachedArmIK(leftArm, if (armed) gripBottom else idleHandL, ikPole, 0.075f)
    }

    private fun solveDetachedArmIK(arm: DetachedArm, gripObj: SceneNode, poleLocalTorso: Vector3, gapDist: Float) {
        gripObj.getWorldPosition(ikGripWorld)
        ikTargetLocal.set(ikGripWorld)
        torso.worldToLocal(ikTargetLocal)

        val sPos = arm.shoulder.position
        val l1 = arm.upperLen
        val l2 = arm.lowerLen

        ikST.set(ikTargetLocal).sub(sPos)
        val fullDist = ikST.len()
        if (fullDist < 1e-5f) return

        ikU.set(ikST).scl(1f / fullDist)
        val targetDist = max(0.18f, fullDist - gapDist)
        val d = MathUtils.clamp(targetDist, abs(l1 - l2) + 0.02f, l1 + l2 - 0.003f)

        ikV.set(poleLocalTorso).mulAdd(ikU, -poleLocalTorso.dot(ikU))
        if (ikV.len2() < 1e-5f) {
            ikV.set(arm.side, -0.35f, -0.35f)
            ikV.mulAdd(ikU, -ikV.dot(ikU))
        }
        ikV.nor()

        val cosAlpha = MathUtils.clamp((l1 * l1 + d * d - l2 * l2) / (2f * l1 * d), -1f, 1f)
        val sinAlpha = sqrt(max(0f, 1f - cosAlpha * cosAlpha))
        ikElbow.set(sPos).mulAdd(ikU, l1 * cosAlpha).mulAdd(ikV, l1 * sinAlpha)

        ikWristLocal.set(sPos).mulAdd(ikU, d)
        ikDirUpper.set(ikElbow).sub(sPos).nor()
        ikDirLower.set(ikWristLocal).sub(ikElbow).nor()

        ikY.set(ikDirUpper).scl(-1f)
        ikX.set(ikDirUpper).crs(ikV)
        if (ikX.len2() < 1e-5f) ikX.set(1f, 0f, 0f)
        ikX.nor()
        ikZ.set(ikX).crs(ikY).nor()

        // Column-major basis matrix for Quaternion.setFromMatrix
        val m = ikMat.`val`
        m[Matrix4.M00] = ikX.x; m[Matrix4.M01] = ikY.x; m[Matrix4.M02] = ikZ.x; m[Matrix4.M03] = 0f
        m[Matrix4.M10] = ikX.y; m[Matrix4.M11] = ikY.y; m[Matrix4.M12] = ikZ.y; m[Matrix4.M13] = 0f
        m[Matrix4.M20] = ikX.z; m[Matrix4.M21] = ikY.z; m[Matrix4.M22] = ikZ.z; m[Matrix4.M23] = 0f
        m[Matrix4.M30] = 0f;    m[Matrix4.M31] = 0f;    m[Matrix4.M32] = 0f;    m[Matrix4.M33] = 1f
        arm.shoulder.quaternion.setFromMatrix(true, ikMat)
        arm.shoulder.useQuaternion = true

        val bendAngle = acos(MathUtils.clamp(ikDirUpper.dot(ikDirLower), -1f, 1f))
        arm.elbow.rotX = -bendAngle
        arm.elbow.rotY = 0f
        arm.elbow.rotZ = 0f

        arm.shoulder.updateWorldMatrices(torso.worldMatrix)
        arm.wristEnd.getWorldPosition(ikWristWorld)
        arm.bridgeGrp.position.set(ikWristWorld).lerp(ikGripWorld, 0.48f)
        arm.bridgeGrp.lookAtZ(ikGripWorld.x, ikGripWorld.y, ikGripWorld.z)
    }

    private inner class CapeSimulation(hemMaterial: StandardMaterial) {
        private val cols = capeAnchors.size
        private val rows = 12
        private val segY = 1.4f / (rows - 1)

        private inner class Particle(val pos: Vector3, val prev: Vector3, val pinned: Boolean)
        private inner class Constraint(val a: Int, val b: Int, val rest: Float)
        private inner class BendLimit(val a: Int, val b: Int, val minDist: Float)

        private val particles = ArrayList<Particle>(cols * rows)
        private val normals = Array(cols * rows) { Vector3() }
        private val constraints = ArrayList<Constraint>()
        private val bends = ArrayList<BendLimit>()
        private val triIndices = ArrayList<Int>()
        private val mesh: Mesh
        private val vertBuf: FloatArray

        // Reuse the simulated triangles so the illuminated weave cannot float off the cloth.
        private val lit = ShortArray((cols - 3) * 6 * ColossusFight.MAX_HEARTS)
        private val cloth = ShortArray((cols - 1) * (rows - 1) * 6)
        private val weave = track(Mesh(false, cols * rows, lit.size, VertexAttribute.Position(), VertexAttribute.Normal()))
        private val thread = StandardMaterial(Colors.hexToLinear(0x71eeff), Colors.hexToLinear(0x20ddff),
            roughness = 0.45f, doubleSided = true)
        private val bands = StandardNode(weave, thread, castShadow = true, localBounds = null)
        private var shown = -1

        fun showLife(lives: Int, time: Float) {
            if (lives > 0) thread.emissiveIntensity = if (lives == 1) {
                0.8f + 2.4f * max(0f, sin(time * 7f))
            } else 1.65f + 0.22f * sin(time * 3f)
            if (lives == shown) return
            shown = lives
            bands.visible = lives > 0
            var nc = 0
            var nl = 0
            for (i in triIndices.indices step 6) {
                val row = triIndices[i] / cols
                val col = triIndices[i] % cols
                val band = (row - 2) / 3
                val stripe = row >= 2 && (row - 2) % 3 == 0 && band < lives && col in 1 until cols - 2
                for (j in i until i + 6) {
                    if (stripe) lit[nl++] = triIndices[j].toShort() else cloth[nc++] = triIndices[j].toShort()
                }
            }
            mesh.setIndices(cloth, 0, nc)
            if (nl > 0) {
                weave.setIndices(lit, 0, nl)
                weave.setVertices(vertBuf)
            }
        }

        // A narrow binding extends both tails directly from their simulated bottom edge.
        private val hem = track(Mesh(false, cols * 2, (cols - 3) * 6, VertexAttribute.Position(), VertexAttribute.Normal()))
        private val hemData = FloatArray(cols * 2 * 6)

        private val tmpDiff = Vector3()
        private val tmpWind = Vector3()
        private val tmpVel = Vector3()
        private val tmpHoodAnchor = Vector3()
        private val tmpHeadQuat = Quaternion()
        private val tmpHeadFwd = Vector3()
        private val tmpIdealDir = Vector3()
        private val tmpIdealTip = Vector3()
        private val tmpAnchorPos = Vector3()
        private val tmpPoint = Vector3()
        private val tmpAway = Vector3()
        private val tmpE1 = Vector3()
        private val tmpE2 = Vector3()
        private val tmpN = Vector3()
        private val torsoInv = Matrix4()
        private val lastRootPos = Vector3()
        private var rootPosKnown = false

        init {
            for (r in 0 until rows) {
                val rowT = r.toFloat() / (rows - 1)
                for (c in 0 until cols) {
                    val colU = (c.toFloat() / (cols - 1)) * 2f - 1f
                    capeAnchors[c].getWorldPosition(tmpAnchorPos)
                    val flare = 1f + rowT * 0.90f
                    val splitDrop = abs(colU) * 0.12f * rowT
                    val px = tmpAnchorPos.x * flare
                    val py = tmpAnchorPos.y - r * segY - splitDrop
                    val pz = tmpAnchorPos.z - rowT * 0.44f
                    particles.add(Particle(Vector3(px, py, pz), Vector3(px, py, pz), r == 0))
                }
            }

            fun idx(r: Int, c: Int) = r * cols + c
            fun addDist(a: Int, b: Int) {
                constraints.add(Constraint(a, b, particles[a].pos.dst(particles[b].pos)))
            }

            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    if (c < cols - 1) addDist(idx(r, c), idx(r, c + 1))
                    if (r < rows - 1) addDist(idx(r, c), idx(r + 1, c))
                    if (r < rows - 1 && c < cols - 1) {
                        addDist(idx(r, c), idx(r + 1, c + 1))
                        addDist(idx(r, c + 1), idx(r + 1, c))
                    }
                }
            }

            fun addBend(a: Int, b: Int) {
                bends.add(BendLimit(a, b, particles[a].pos.dst(particles[b].pos) * 0.8f))
            }
            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    if (r + 2 < rows) addBend(idx(r, c), idx(r + 2, c))
                    if (c + 2 < cols) addBend(idx(r, c), idx(r, c + 2))
                }
            }

            val midCol = cols / 2
            for (r in 0 until rows - 1) {
                for (c in 0 until cols - 1) {
                    if (r == rows - 2 && (c == midCol - 1 || c == midCol)) continue
                    val a = idx(r, c)
                    val b = idx(r, c + 1)
                    val d = idx(r + 1, c)
                    val e = idx(r + 1, c + 1)
                    triIndices.add(a); triIndices.add(d); triIndices.add(b)
                    triIndices.add(b); triIndices.add(d); triIndices.add(e)
                }
            }

            vertBuf = FloatArray(particles.size * 6)
            mesh = track(Mesh(false, particles.size, triIndices.size, VertexAttribute.Position(), VertexAttribute.Normal()))
            val binding = ShortArray((cols - 3) * 6)
            var k = 0
            for (c in 0 until cols - 1) {
                if (c == midCol - 1 || c == midCol) continue
                for (offset in intArrayOf(0, 1, 2, 2, 1, 3)) binding[k++] = (2 * c + offset).toShort()
            }
            hem.setIndices(binding)
            worldEffectsRoot.add(StandardNode(hem, hemMaterial, localBounds = null))
            updateMeshGeometry()
            worldEffectsRoot.add(StandardNode(mesh, cloakMat, castShadow = true, localBounds = null))
            worldEffectsRoot.add(bands)
            showLife(0, 0f)
        }

        private val rootInv = Matrix4()

        fun reset() {
            root.updateWorldMatrices(null)
            rootInv.set(root.worldMatrix).inv()
            for (r in 0 until rows) {
                val rowT = r.toFloat() / (rows - 1)
                for (c in 0 until cols) {
                    val colU = (c.toFloat() / (cols - 1)) * 2f - 1f
                    capeAnchors[c].getWorldPosition(tmpAnchorPos).mul(rootInv)
                    val p = particles[r * cols + c]
                    p.pos.set(
                        tmpAnchorPos.x * (1f + rowT * 0.90f),
                        tmpAnchorPos.y - r * segY - abs(colU) * 0.12f * rowT,
                        tmpAnchorPos.z - rowT * 0.44f,
                    ).mul(root.worldMatrix)
                    p.prev.set(p.pos)
                }
            }
            lastRootPos.set(root.position)
            rootPosKnown = true
        }

        fun update(dt: Float, t: Float, windStr: Float, airFlow: Vector3, damp: Float = 1f) {
            val subSteps = 2
            val h = min(dt, 0.033f) / subSteps
            val h2 = h * h

            root.updateWorldMatrices(null)
            if (rootPosKnown && root.position.dst2(lastRootPos) > 4f) {
                tmpDiff.set(root.position).sub(lastRootPos)
                for (p in particles) {
                    p.pos.add(tmpDiff)
                    p.prev.add(tmpDiff)
                }
            }
            lastRootPos.set(root.position)
            rootPosKnown = true
            torsoInv.set(torso.worldMatrix).inv()
            for (i in 0 until colliders.size) {
                colliders[i].node.getWorldPosition(colliders[i].worldPos)
            }
            val windCos = cos(root.rotY)
            val windSin = sin(root.rotY)

            hoodAnchor.getWorldPosition(tmpHoodAnchor)
            head.getWorldQuaternion(tmpHeadQuat)
            tmpIdealDir.set(0f, -0.22f, -1.0f).mul(tmpHeadQuat).nor()
            tmpIdealTip.set(tmpHoodAnchor).mulAdd(tmpIdealDir, hoodRestLen)
            if (!hoodInitialized) {
                hoodTipPos.set(tmpIdealTip)
                hoodTipPrev.set(tmpIdealTip)
                hoodInitialized = true
            }

            for (step in 0 until subSteps) {
                for (r in 0 until rows) {
                    val rowT = r.toFloat() / (rows - 1)
                    for (c in 0 until cols) {
                        val p = particles[r * cols + c]
                        if (p.pinned) {
                            capeAnchors[c].getWorldPosition(p.pos)
                            p.prev.set(p.pos)
                            continue
                        }
                        tmpVel.set(p.pos).sub(p.prev).scl(0.972f * damp)
                        p.prev.set(p.pos)

                        val colN = c.toFloat() / (cols - 1)
                        val gust = sin(t * 3.1f + colN * 4.5f + rowT * 4.4f) * 0.5f + 0.5f
                        val flutter = cos(t * 5.6f + rowT * 8.8f - colN * 5.4f) * 0.35f
                        val wPow = windStr * (4.4f + gust * 5.6f) * (0.35f + rowT * 0.85f)

                        val localWx = wPow * 0.42f + flutter * windStr * 2.2f
                        val localWz = -wPow * 0.98f
                        tmpWind.set(
                            localWx * windCos + localWz * windSin + airFlow.x * (0.45f + rowT * 0.65f),
                            -12.8f + airFlow.y * (0.4f + rowT * 0.5f),
                            -localWx * windSin + localWz * windCos + airFlow.z * (0.55f + rowT * 0.7f),
                        )

                        p.pos.add(tmpVel).mulAdd(tmpWind, h2)
                        if (p.pos.y < floorY + 0.05f) p.pos.y = floorY + 0.05f
                    }
                }

                for (iter in 0 until 6) {
                    for (ci in 0 until constraints.size) {
                        val con = constraints[ci]
                        val pa = particles[con.a]
                        val pb = particles[con.b]
                        tmpDiff.set(pb.pos).sub(pa.pos)
                        val dist = tmpDiff.len()
                        if (dist < 1e-6f) continue
                        val diff = (dist - con.rest) / dist
                        if (pa.pinned && pb.pinned) continue
                        when {
                            pa.pinned -> pb.pos.mulAdd(tmpDiff, -diff)
                            pb.pinned -> pa.pos.mulAdd(tmpDiff, diff)
                            else -> {
                                pa.pos.mulAdd(tmpDiff, diff * 0.5f)
                                pb.pos.mulAdd(tmpDiff, -diff * 0.5f)
                            }
                        }
                    }

                    for (bi in 0 until bends.size) {
                        val bd = bends[bi]
                        val pa = particles[bd.a]
                        val pb = particles[bd.b]
                        tmpDiff.set(pb.pos).sub(pa.pos)
                        val dist = tmpDiff.len()
                        if (dist >= bd.minDist || dist < 1e-6f) continue
                        val diff = (dist - bd.minDist) / dist
                        when {
                            pa.pinned && pb.pinned -> {}
                            pa.pinned -> pb.pos.mulAdd(tmpDiff, -diff)
                            pb.pinned -> pa.pos.mulAdd(tmpDiff, diff)
                            else -> {
                                pa.pos.mulAdd(tmpDiff, diff * 0.5f)
                                pb.pos.mulAdd(tmpDiff, -diff * 0.5f)
                            }
                        }
                    }

                    for (pi in 0 until particles.size) {
                        val p = particles[pi]
                        if (p.pinned) continue
                        for (ci in 0 until colliders.size) {
                            val col = colliders[ci]
                            tmpDiff.set(p.pos).sub(col.worldPos)
                            val dSq = tmpDiff.len2()
                            val minR = col.radius + 0.025f
                            if (dSq < minR * minR && dSq > 1e-8f) {
                                val d = sqrt(dSq)
                                p.pos.set(col.worldPos).mulAdd(tmpDiff, minR / d)
                            }
                        }
                        if (p.pos.y < floorY + 0.05f) p.pos.y = floorY + 0.05f
                    }
                }

                keepCapeBehindShoulders()

                // Hood tail physics
                tmpVel.set(hoodTipPos).sub(hoodTipPrev).scl(0.88f)
                hoodTipPrev.set(hoodTipPos)

                val springX = (tmpIdealTip.x - hoodTipPos.x) * 24.0f
                val springY = (tmpIdealTip.y - hoodTipPos.y) * 24.0f
                val springZ = (tmpIdealTip.z - hoodTipPos.z) * 24.0f
                val flutterHood = sin(t * 6.2f) * windStr * 2.4f

                val hoodWx = windStr * 3.4f + flutterHood
                val hoodWz = -windStr * 4.8f
                tmpWind.set(
                    springX + hoodWx * windCos + hoodWz * windSin + airFlow.x * 0.65f,
                    springY - 4.2f + airFlow.y * 0.35f,
                    springZ - hoodWx * windSin + hoodWz * windCos + airFlow.z * 0.65f,
                )
                hoodTipPos.add(tmpVel).mulAdd(tmpWind, h2)

                tmpHeadFwd.set(0f, 0f, 1f).mul(tmpHeadQuat).nor()
                tmpDiff.set(hoodTipPos).sub(tmpHoodAnchor)
                val fwdProj = tmpDiff.dot(tmpHeadFwd)
                if (fwdProj > -0.16f) {
                    hoodTipPos.mulAdd(tmpHeadFwd, -0.16f - fwdProj)
                }

                for (ci in 0 until 2) {
                    val col = colliders[ci]
                    tmpDiff.set(hoodTipPos).sub(col.worldPos)
                    val dSq = tmpDiff.len2()
                    val minR = col.radius + 0.06f
                    if (dSq < minR * minR && dSq > 1e-8f) {
                        val d = sqrt(dSq)
                        hoodTipPos.set(col.worldPos).mulAdd(tmpDiff, minR / d)
                    }
                }

                for (sample in 0 until HOOD_SAMPLES.size * 2) {
                    val f = HOOD_SAMPLES[sample % HOOD_SAMPLES.size]
                    val clearance = 0.095f * (1f - f) + 0.06f
                    tmpDiff.set(hoodTipPos).sub(tmpHoodAnchor)
                    tmpPoint.set(tmpHoodAnchor).mulAdd(tmpDiff, f)
                    for (pi in 0 until particles.size) {
                        tmpAway.set(tmpPoint).sub(particles[pi].pos)
                        val d2 = tmpAway.len2()
                        if (d2 < clearance * clearance && d2 > 1e-8f) {
                            val d = sqrt(d2)
                            hoodTipPos.mulAdd(tmpAway, (clearance - d) / d / f)
                            tmpDiff.set(hoodTipPos).sub(tmpHoodAnchor)
                            tmpPoint.set(tmpHoodAnchor).mulAdd(tmpDiff, f)
                        }
                    }
                }

                tmpDiff.set(hoodTipPos).sub(tmpHoodAnchor)
                val hDist = tmpDiff.len()
                if (hDist > 1e-5f) {
                    hoodTipPos.set(tmpHoodAnchor).mulAdd(tmpDiff, hoodRestLen / hDist)
                }
            }

            hoodTailMeshNode.position.set(tmpHoodAnchor)
            hoodTailMeshNode.lookAtZ(hoodTipPos.x, hoodTipPos.y, hoodTipPos.z)
            updateMeshGeometry()
        }

        private fun keepCapeBehindShoulders() {
            for (r in 1 until rows) {
                for (c in 0 until cols) {
                    val p = particles[r * cols + c]
                    val a = capeAnchors[c].position
                    tmpPoint.set(p.pos).mul(torsoInv)
                    var moved = false
                    if (tmpPoint.y > a.y) { tmpPoint.y = a.y; moved = true }
                    if (tmpPoint.z > a.z + CAPE_FRONT_MARGIN) { tmpPoint.z = a.z + CAPE_FRONT_MARGIN; moved = true }
                    if (moved) p.pos.set(tmpPoint.mul(torso.worldMatrix))
                }
            }
        }

        private fun Vector3.toFloats(buffer: FloatArray, index: Int) {
            buffer[index] = x
            buffer[index + 1] = y
            buffer[index + 2] = z
        }

        private fun updateMeshGeometry() {
            for (i in 0 until normals.size) normals[i].set(0f, 0f, 0f)
            var i = 0
            while (i < triIndices.size) {
                val ia = triIndices[i]
                val ib = triIndices[i + 1]
                val ic = triIndices[i + 2]
                val a = particles[ia].pos
                tmpE1.set(particles[ib].pos).sub(a)
                tmpE2.set(particles[ic].pos).sub(a)
                tmpN.set(tmpE1).crs(tmpE2)
                normals[ia].add(tmpN)
                normals[ib].add(tmpN)
                normals[ic].add(tmpN)
                i += 3
            }
            for (n in normals) {
                if (n.len2() > 1e-10f) n.nor() else n.set(0f, 0f, -1f)
            }

            for (j in particles.indices) {
                particles[j].pos.toFloats(vertBuf, j * 6)
                normals[j].toFloats(vertBuf, j * 6 + 3)
            }
            for (c in 0 until cols) {
                val idx = (rows - 1) * cols + c
                val p = particles[idx].pos
                val n = normals[idx]
                tmpDiff.set(p).sub(particles[idx - cols].pos).nor().scl(0.018f)
                val start = c * 12
                p.toFloats(hemData, start)
                n.toFloats(hemData, start + 3)
                tmpDiff.add(p).toFloats(hemData, start + 6)
                n.toFloats(hemData, start + 9)
            }
            if (bands.visible) weave.setVertices(vertBuf)
            hem.setVertices(hemData)
            mesh.setVertices(vertBuf)
        }
    }

    private inner class SwordDragDust(maxPuffs: Int) {
        private inner class Puff(
            val node: StandardNode,
            val mat: StandardMaterial,
            val vel: Vector3 = Vector3(),
            var age: Float = 1f,
            var life: Float = 0.55f,
            var baseScale: Float = 1f,
        )

        private val puffs = ArrayList<Puff>(maxPuffs)
        private var spawnTimer = 0f
        private var footTimer = 0f
        private var footSide = false
        private val tmpTip = Vector3()
        private val tmpBase = Vector3()
        private val tmpContact = Vector3()

        init {
            val geo = track(PolyhedronBuilder.createDodecahedronMesh(0.09f))
            val sandCol = Colors.hexToLinear(0xe6cfa8)
            for (i in 0 until maxPuffs) {
                val mat = StandardMaterial(Vector3(sandCol), roughness = 0.96f, metalness = 0f, opacity = 0f)
                val node = StandardNode(geo, mat, castShadow = false).apply { visible = false }
                worldEffectsRoot.add(node)
                puffs.add(Puff(node, mat))
            }
        }

        fun spawnAt(pos: Vector3, vel: Vector3, life: Float = 0.52f, baseScale: Float = 1.0f) {
            val puff = puffs.firstOrNull { !it.node.visible } ?: puffs[0]
            puff.node.visible = true
            puff.node.position.set(pos)
            puff.node.rotX = MathUtils.random(3f)
            puff.node.rotY = MathUtils.random(3f)
            puff.node.rotZ = MathUtils.random(3f)
            puff.vel.set(vel)
            puff.age = 0f
            puff.life = life
            puff.baseScale = baseScale
            puff.mat.opacity = 0.62f
        }

        fun burst(origin: Vector3, count: Int = 6, spread: Float = 1.0f) {
            for (i in 0 until count) {
                val ang = (i.toFloat() / count) * MathUtils.PI2 + MathUtils.random(0.5f)
                val spd = (0.75f + MathUtils.random(0.85f)) * spread
                val p = Vector3(origin.x + cos(ang) * 0.16f, floorY + 0.06f, origin.z + sin(ang) * 0.16f)
                val v = Vector3(cos(ang) * spd, 0.55f + MathUtils.random(0.55f), sin(ang) * spd)
                spawnAt(p, v, 0.42f + MathUtils.random(0.2f), 0.9f + MathUtils.random(0.55f))
            }
        }

        fun update(dt: Float, isDragging: Boolean, airFlow: Vector3, armed: Boolean) {
            if (isDragging) {
                footTimer -= dt
                if (footTimer <= 0f) {
                    footTimer = 0.07f
                    val fx = sin(root.rotY)
                    val fz = cos(root.rotY)
                    val side = if (footSide) 0.12f else -0.12f
                    footSide = !footSide
                    val sp = Vector3(
                        root.position.x - fx * 0.12f + fz * side,
                        floorY + 0.05f,
                        root.position.z - fz * 0.12f - fx * side,
                    )
                    val v = Vector3(
                        -fx * 0.35f + MathUtils.random(-0.15f, 0.15f) + airFlow.x * 0.1f,
                        0.3f + MathUtils.random(0.25f),
                        -fz * 0.35f + MathUtils.random(-0.15f, 0.15f) + airFlow.z * 0.1f,
                    )
                    spawnAt(sp, v, 0.34f + MathUtils.random(0.12f), 0.42f + MathUtils.random(0.22f))
                }
            }
            if (isDragging && armed) {
                spawnTimer -= dt
                if (spawnTimer <= 0f) {
                    spawnTimer = 0.04f
                    weaponBladeBase.getWorldPosition(tmpBase)
                    weaponTip.getWorldPosition(tmpTip)
                    if (tmpTip.y < floorY + 0.30f) {
                        if (tmpTip.y < floorY + 0.04f && tmpBase.y > tmpTip.y) {
                            val t = ((tmpBase.y - floorY - 0.04f) / (tmpBase.y - tmpTip.y)).coerceIn(0f, 1f)
                            tmpContact.set(tmpBase).lerp(tmpTip, t)
                        } else {
                            tmpContact.set(tmpTip)
                        }
                        val sp = Vector3(
                            tmpContact.x + MathUtils.random(-0.05f, 0.05f),
                            floorY + 0.06f,
                            tmpContact.z + MathUtils.random(-0.05f, 0.05f),
                        )
                        val v = Vector3(
                            MathUtils.random(-0.275f, 0.275f) + airFlow.x * 0.14f,
                            0.55f + MathUtils.random(0.45f),
                            MathUtils.random(-0.275f, 0.275f) + airFlow.z * 0.22f,
                        )
                        spawnAt(sp, v, 0.48f + MathUtils.random(0.18f), 0.8f + MathUtils.random(0.55f))
                    }
                }
            }

            for (i in 0 until puffs.size) {
                val p = puffs[i]
                if (!p.node.visible) continue
                p.age += dt
                val u = p.age / p.life
                if (u >= 1f) {
                    p.node.visible = false
                    continue
                }
                p.node.position.mulAdd(p.vel, dt)
                p.vel.scl(exp(-2.8f * dt))
                p.node.rotY += dt * 1.4f
                val sc = p.baseScale * (0.55f + u * 1.35f)
                p.node.scale.set(sc, sc, sc)
                p.mat.opacity = (1f - u) * (1f - u) * 0.62f
            }
        }
    }

    private inner class SwordTrailRibbon(private val maxSamples: Int, private val vertical: Boolean = false) {
        private inner class Sample(val base: Vector3, val tip: Vector3, var age: Float)

        private val samples = ArrayList<Sample>(maxSamples)
        private val tmpBase = Vector3()
        private val tmpTip = Vector3()
        private val vertBuf = FloatArray(maxSamples * 2 * 5)
        private val mesh: Mesh
        private val node: BasicNode

        init {
            val pm = Pixmap(64, 64, Pixmap.Format.RGBA8888)
            for (x in 0 until 64) {
                val u = x / 63f
                val fadeU = u.pow(1.7f)
                for (y in 0 until 64) {
                    val v = y / 63f
                    val edgeV = sin(v.pow(0.72f) * PI.toFloat())
                    val tipBoost = 0.35f + v * 0.65f
                    val alpha = min(1f, fadeU * tipBoost * (0.25f + edgeV * 0.85f) * 0.92f)
                    val hot = u.pow(2.8f) * (0.4f + v * 0.6f)
                    val r = min(255, (130f + hot * 125f + (1f - v) * 90f).toInt())
                    val g = min(255, (215f + hot * 40f).toInt())
                    val b = min(255, (235f + hot * 20f).toInt())
                    pm.setColor(r / 255f, g / 255f, b / 255f, alpha)
                    pm.drawPixel(x, 63 - y)
                }
            }
            val tex = Texture(pm).apply {
                setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
                setWrap(Texture.TextureWrap.ClampToEdge, Texture.TextureWrap.ClampToEdge)
            }
            pm.dispose()
            ownedTextures.add(tex)

            val maxVerts = maxSamples * 2
            val maxIndices = (maxSamples - 1) * 6
            val indices = ShortArray(maxIndices)
            var k = 0
            for (i in 0 until maxSamples - 1) {
                val a = (i * 2).toShort()
                val b = (i * 2 + 1).toShort()
                val c = ((i + 1) * 2).toShort()
                val d = ((i + 1) * 2 + 1).toShort()
                indices[k++] = a; indices[k++] = b; indices[k++] = c
                indices[k++] = b; indices[k++] = d; indices[k++] = c
            }

            mesh = track(
                Mesh(
                    false,
                    maxVerts,
                    maxIndices,
                    VertexAttribute.Position(),
                    VertexAttribute.TexCoords(0),
                ),
            )
            mesh.setIndices(indices)
            val mat = BasicMaterial(Vector3(1f, 1f, 1f), opacity = 0.998f, doubleSided = true, texture = tex)
            node = BasicNode(mesh, mat, drawIndexCount = 0)
            worldEffectsRoot.add(node)
        }

        fun update(dt: Float, emitting: Boolean) {
            val maxLife = 0.28f
            for (i in samples.size - 1 downTo 0) {
                samples[i].age += dt
                if (samples[i].age >= maxLife) samples.removeAt(i)
            }

            if (emitting) {
                weaponBladeBase.getWorldPosition(tmpBase)
                weaponTip.getWorldPosition(tmpTip)
                if (vertical) {
                    tmpBase.set(tmpTip).y -= 0.26f
                    tmpTip.y += 0.26f
                }
                if (samples.isNotEmpty()) {
                    val prev = samples.last()
                    val tipMove = prev.tip.dst(tmpTip)
                    if (tipMove > 0.14f) {
                        val steps = min(4, kotlin.math.ceil(tipMove / 0.14f).toInt())
                        for (s in 1 until steps) {
                            val f = s.toFloat() / steps
                            samples.add(
                                Sample(
                                    Vector3(prev.base).lerp(tmpBase, f),
                                    Vector3(prev.tip).lerp(tmpTip, f),
                                    (1f - f) * dt * 0.5f,
                                ),
                            )
                        }
                    }
                }
                samples.add(Sample(Vector3(tmpBase), Vector3(tmpTip), 0f))
                while (samples.size > maxSamples) samples.removeAt(0)
            }

            val count = samples.size
            if (count < 2) {
                node.drawIndexCount = 0
                return
            }

            var off = 0
            for (i in 0 until count) {
                val smp = samples[i]
                val lifeU = max(0f, 1f - smp.age / maxLife)
                val orderU = i.toFloat() / (count - 1)
                val u = lifeU * orderU
                vertBuf[off++] = smp.base.x; vertBuf[off++] = smp.base.y; vertBuf[off++] = smp.base.z
                vertBuf[off++] = u; vertBuf[off++] = 0f
                vertBuf[off++] = smp.tip.x; vertBuf[off++] = smp.tip.y; vertBuf[off++] = smp.tip.z
                vertBuf[off++] = u; vertBuf[off++] = 1f
            }
            mesh.setVertices(vertBuf, 0, count * 2 * 5)
            node.drawIndexCount = (count - 1) * 6
        }
    }

    private fun buildHood(trim: StandardMaterial) {
        val rings = arrayOf(
            arrayOf(
                Vector3(0f, 0.235f, 0.286f), Vector3(0.148f, 0.174f, 0.226f),
                Vector3(0.192f, 0.036f, 0.187f), Vector3(0.167f, -0.101f, 0.195f),
                Vector3(0f, -0.165f, 0.258f), Vector3(-0.167f, -0.101f, 0.195f),
                Vector3(-0.192f, 0.036f, 0.187f), Vector3(-0.148f, 0.174f, 0.226f),
            ),
            arrayOf(
                Vector3(0.00f, 0.315f, 0.05f), Vector3(0.19f, 0.23f, 0.02f),
                Vector3(0.24f, 0.06f, 0.00f), Vector3(0.19f, -0.11f, -0.02f),
                Vector3(0.00f, -0.16f, -0.04f), Vector3(-0.19f, -0.11f, -0.02f),
                Vector3(-0.24f, 0.06f, 0.00f), Vector3(-0.19f, 0.23f, 0.02f),
            ),
            arrayOf(
                Vector3(0.00f, 0.25f, -0.18f), Vector3(0.15f, 0.18f, -0.18f),
                Vector3(0.18f, 0.05f, -0.19f), Vector3(0.14f, -0.09f, -0.17f),
                Vector3(0.00f, -0.13f, -0.17f), Vector3(-0.14f, -0.09f, -0.17f),
                Vector3(-0.18f, 0.05f, -0.19f), Vector3(-0.15f, 0.18f, -0.18f),
            ),
            arrayOf(
                Vector3(0.00f, 0.14f, -0.31f), Vector3(0.07f, 0.09f, -0.30f),
                Vector3(0.08f, 0.02f, -0.30f), Vector3(0.06f, -0.06f, -0.29f),
                Vector3(0.00f, -0.08f, -0.29f), Vector3(-0.06f, -0.06f, -0.29f),
                Vector3(-0.08f, 0.02f, -0.30f), Vector3(-0.07f, 0.09f, -0.30f),
            ),
        )
        val tip = Vector3(0.0f, 0.03f, -0.36f)
        val fine = refineRings(refineRingSegments(rings))
        val segs = fine[0].size
        val verts = ArrayList<Float>()
        for (r in 0 until fine.size - 1) {
            for (s in 0 until segs) {
                val next = (s + 1) % segs
                val a = fine[r][s]; val b = fine[r][next]
                val c = fine[r + 1][s]; val d = fine[r + 1][next]
                appendTri(verts, a, c, b)
                appendTri(verts, b, c, d)
            }
        }
        val last = fine.last()
        for (s in 0 until segs) {
            val next = (s + 1) % segs
            appendTri(verts, last[s], tip, last[next])
        }
        // Turn the fabric back into the opening. The lining shares its exact seam.
        val lip = fine.first()
        fun inset(t: Float) = Array(segs) { i ->
            val p = lip[i]
            Vector3(p.x * (1f - t), MathUtils.lerp(p.y, 0.025f, t), p.z + 0.008f - t * 0.045f)
        }
        val seam = inset(0.15f)
        fun band(out: ArrayList<Float>, outer: Array<Vector3>, inner: Array<Vector3>) {
            for (i in outer.indices) {
                val j = (i + 1) % segs
                appendTri(out, outer[i], inner[i], outer[j])
                appendTri(out, outer[j], inner[i], inner[j])
            }
        }
        val piping = ArrayList<Float>()
        val edge = inset(0.075f)
        val lining = inset(0.108f)
        band(verts, lip, edge)
        band(piping, edge, lining)
        band(verts, lining, seam)
        head.add(StandardNode(track(buildNonIndexed(verts)), cloakMat, castShadow = true).apply { position.y = 0.03f })
        head.add(StandardNode(track(buildNonIndexed(piping)), trim).apply { position.y = 0.03f })
        head.add(BasicNode(track(hoodInterior(seam)), BasicMaterial(Vector3(1f, 1f, 1f),
            doubleSided = true, texture = hoodShade())).apply { position.y = 0.03f })
    }

    // Recess the darkness behind the blinking eyes, following the folds instead of a head silhouette.
    private fun hoodInterior(seam: Array<Vector3>): Mesh {
        val n = seam.size
        val verts = ArrayList<Float>()
        fun point(i: Int, t: Float) {
            val p = seam[i % n]
            verts.add(p.x * (1f - t))
            verts.add(MathUtils.lerp(p.y, 0.025f, t))
            // Tuck the lower lining over the mantle as the head tilts.
            val collar = (-p.y / 0.07f).coerceIn(0f, 1f)
            verts.add(MathUtils.lerp(p.z, -0.025f, (2f - t) * t) + collar * t * (1f - t) * 0.34f)
            verts.add(i.toFloat() / n)
            verts.add(t)
        }
        for (i in seam.indices) {
            point(i, 0f); point(i, 0.4f); point(i + 1, 0f)
            point(i + 1, 0f); point(i, 0.4f); point(i + 1, 0.4f)
            point(i, 0.4f); point(i, 1f); point(i + 1, 0.4f)
        }
        val count = verts.size / 5
        return Mesh(true, count, count, VertexAttribute.Position(), VertexAttribute.TexCoords(0)).apply {
            setVertices(verts.toFloatArray())
            setIndices(ShortArray(count) { it.toShort() })
        }
    }

    // Bake a soft, uneven shadow into the lining once. U wraps around the hood, V runs inward.
    private fun hoodShade(): Texture {
        val pm = Pixmap(128, 64, Pixmap.Format.RGBA8888)
        for (x in 0 until pm.width) {
            val angle = MathUtils.PI2 * x / pm.width
            val falloff = 0.48f + 0.09f * cos(angle * 5f) + 0.04f * sin(angle * 11f)
            for (y in 0 until pm.height) {
                val t = (1f - y / (pm.height * falloff)).coerceAtLeast(0f)
                val light = t * t * (0.75f - 0.25f * cos(angle))
                pm.setColor(0.015f + 0.32f * light, 0.008f + 0.05f * light, 0.02f + 0.08f * light, 1f)
                pm.drawPixel(x, y)
            }
        }
        val texture = Texture(pm)
        pm.dispose()
        texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear)
        texture.setWrap(Texture.TextureWrap.Repeat, Texture.TextureWrap.ClampToEdge)
        ownedTextures.add(texture)
        return texture
    }

    private fun interp4(p0: Vector3, p1: Vector3, p2: Vector3, p3: Vector3): Vector3 =
        Vector3(p1).scl(9f).mulAdd(p2, 9f).mulAdd(p0, -1f).mulAdd(p3, -1f).scl(1f / 16f)

    private fun refineRingSegments(rings: Array<Array<Vector3>>): Array<Array<Vector3>> =
        Array(rings.size) { r ->
            val ring = rings[r]
            val n = ring.size
            Array(n * 2) { i ->
                if (i % 2 == 0) {
                    Vector3(ring[i / 2])
                } else {
                    val k = i / 2
                    interp4(ring[(k - 1 + n) % n], ring[k], ring[(k + 1) % n], ring[(k + 2) % n])
                }
            }
        }

    private fun refineRings(rings: Array<Array<Vector3>>): Array<Array<Vector3>> {
        val n = rings.size
        val out = ArrayList<Array<Vector3>>()
        for (r in 0 until n) {
            out.add(Array(rings[r].size) { Vector3(rings[r][it]) })
            if (r < n - 1) {
                out.add(
                    Array(rings[r].size) { i ->
                        val p0 = if (r == 0) Vector3(rings[0][i]).scl(2f).sub(rings[1][i]) else rings[r - 1][i]
                        val p3 = if (r + 2 > n - 1) Vector3(rings[n - 1][i]).scl(2f).sub(rings[n - 2][i]) else rings[r + 2][i]
                        interp4(p0, rings[r][i], rings[r + 1][i], p3)
                    },
                )
            }
        }
        return out.toTypedArray()
    }

    private fun buildMantle(trim: StandardMaterial) {
        data class RingSpec(
            val yBase: Float, val rx: Float, val rzFront: Float, val rzBack: Float,
            val frontDrop: Float, val sideLift: Float, val ripple: Float,
        )
        val ringSpecs = arrayOf(
            RingSpec(0.54f, 0.165f, 0.145f, 0.155f, 0.00f, 0.00f, 0.000f),
            RingSpec(0.48f, 0.280f, 0.195f, 0.195f, 0.04f, 0.01f, 0.006f),
            RingSpec(0.37f, 0.345f, 0.220f, 0.215f, 0.11f, 0.03f, 0.012f),
            RingSpec(0.28f, 0.330f, 0.215f, 0.215f, 0.196f, 0.07f, 0.022f),
        )
        val segs = 24
        val grid = Array(ringSpecs.size) { r ->
            val sp = ringSpecs[r]
            Array(segs) { s ->
                val ang = s.toFloat() / segs * MathUtils.PI2
                val sinA = sin(ang)
                val cosA = cos(ang)
                val frontFactor = max(0f, cosA)
                val sideFactor = abs(sinA)
                val rz = if (cosA >= 0f) sp.rzFront else sp.rzBack
                val fold = (cos(ang * 6f) + 0.4f * cos(ang * 9f)) * sp.ripple
                val x = sinA * (sp.rx + fold * 0.7f)
                val z = cosA * (rz + fold * 0.6f)
                val y = sp.yBase - frontFactor.pow(2.6f) * sp.frontDrop + sideFactor.pow(1.6f) * sp.sideLift + fold * 0.5f
                Vector3(x, y, z)
            }
        }
        val verts = ArrayList<Float>()
        for (r in 0 until ringSpecs.size - 1) {
            for (s in 0 until segs) {
                val next = (s + 1) % segs
                val a = grid[r][s]; val b = grid[r][next]
                val c = grid[r + 1][s]; val d = grid[r + 1][next]
                appendTri(verts, a, c, b)
                appendTri(verts, b, c, d)
            }
        }
        // Continue the folded edge into a narrow bronze hem, sharing the cloth seam.
        val hem = ArrayList<Float>()
        val edge = grid.last()
        for (i in edge.indices) {
            val a = edge[i]
            val b = edge[(i + 1) % segs]
            val c = Vector3(a).add(0f, -0.014f, 0f)
            val d = Vector3(b).add(0f, -0.014f, 0f)
            appendTri(hem, a, c, b)
            appendTri(hem, b, c, d)
        }
        torso.add(StandardNode(track(buildNonIndexed(verts)), cloakMat, castShadow = true))
        torso.add(StandardNode(track(buildNonIndexed(hem)), trim))
    }

    private fun appendTri(out: ArrayList<Float>, a: Vector3, b: Vector3, c: Vector3) {
        val e1 = Vector3(b).sub(a)
        val e2 = Vector3(c).sub(a)
        val n = e1.crs(e2)
        if (n.len2() < 1e-10f) return
        n.nor()
        out.add(a.x); out.add(a.y); out.add(a.z); out.add(n.x); out.add(n.y); out.add(n.z)
        out.add(b.x); out.add(b.y); out.add(b.z); out.add(n.x); out.add(n.y); out.add(n.z)
        out.add(c.x); out.add(c.y); out.add(c.z); out.add(n.x); out.add(n.y); out.add(n.z)
    }

    private fun smoothNormals(verts: ArrayList<Float>) {
        val count = verts.size / 6
        val sums = HashMap<Triple<Int, Int, Int>, FloatArray>()
        fun keyOf(i: Int) = Triple(
            Math.round(verts[i * 6] * 1000f),
            Math.round(verts[i * 6 + 1] * 1000f),
            Math.round(verts[i * 6 + 2] * 1000f),
        )
        for (i in 0 until count) {
            val acc = sums.getOrPut(keyOf(i)) { FloatArray(3) }
            acc[0] += verts[i * 6 + 3]; acc[1] += verts[i * 6 + 4]; acc[2] += verts[i * 6 + 5]
        }
        for (i in 0 until count) {
            val acc = sums.getValue(keyOf(i))
            val len = sqrt(acc[0] * acc[0] + acc[1] * acc[1] + acc[2] * acc[2])
            if (len > 1e-6f) {
                verts[i * 6 + 3] = acc[0] / len; verts[i * 6 + 4] = acc[1] / len; verts[i * 6 + 5] = acc[2] / len
            }
        }
    }

    private fun buildNonIndexed(verts: ArrayList<Float>): Mesh {
        smoothNormals(verts)
        val numVerts = verts.size / 6
        val vArr = FloatArray(verts.size) { verts[it] }
        val iArr = ShortArray(numVerts) { it.toShort() }
        return Mesh(true, numVerts, numVerts, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
            setVertices(vArr)
            setIndices(iArr)
        }
    }

    override fun dispose() {
        for (g in ownedGeos) g.dispose()
        for (m in ownedMeshes) m.dispose()
        for (t in ownedTextures) t.dispose()
    }

    companion object {
        const val DEATH_FALL = 0.62f
        const val FLOOR_EASE = 0.45f
        const val HERO_LAND = 1.1f
        private fun dampVal(cur: Float, target: Float, speed: Float, dt: Float): Float =
            MathUtils.lerp(cur, target, 1f - exp(-speed * dt))

        private fun dampRot(node: SceneNode, rx: Float, ry: Float, rz: Float, speed: Float, dt: Float) {
            val k = 1f - exp(-speed * dt)
            node.rotX = MathUtils.lerp(node.rotX, rx, k)
            node.rotY = MathUtils.lerp(node.rotY, ry, k)
            node.rotZ = MathUtils.lerp(node.rotZ, rz, k)
        }

        private fun dampPos(node: SceneNode, x: Float, y: Float, z: Float, speed: Float, dt: Float) {
            val k = 1f - exp(-speed * dt)
            node.position.x = MathUtils.lerp(node.position.x, x, k)
            node.position.y = MathUtils.lerp(node.position.y, y, k)
            node.position.z = MathUtils.lerp(node.position.z, z, k)
        }

        const val PULL_FREE = 0.71f

        private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
            val t = MathUtils.clamp((x - edge0) / (edge1 - edge0), 0f, 1f)
            return t * t * (3f - 2f * t)
        }

        private fun blendJumpPhase(ascentVal: Float, apexVal: Float, descentVal: Float, airT: Float): Float {
            return if (airT <= 0.5f) {
                val u = smoothstep(0f, 1f, airT / 0.5f)
                MathUtils.lerp(ascentVal, apexVal, u)
            } else {
                val u = smoothstep(0f, 1f, (airT - 0.5f) / 0.5f)
                MathUtils.lerp(apexVal, descentVal, u)
            }
        }
    }
}
