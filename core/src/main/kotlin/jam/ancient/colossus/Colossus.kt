package jam.ancient.colossus

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.RandomXS128
import com.badlogic.gdx.math.Vector3
import jam.ancient.world.Terrain
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class ColossusFightState {
    PATROL,
    STAGGERING,
    KNEELING,
    RECOVERING,
}

/**
 * A towering (~64m) organic, diabolical ancient titan sculpted from volcanic basalt crags:
 * hunched skeletal-citadel torso with a smoldering hellfire ribcage furnace, sweeping curved
 * demon horns, fanged ember maw, dorsal obsidian spine blades, clawed talons, and organic
 * forged-bronze climbing terraces ascending from the heels to the crowned head weak point.
 */
class Colossus(seed: Long) {
    val cell = 0.94f
    val skeleton: Skeleton
    val parts = mutableListOf<VoxelPart>()
    val position = Vector3()
    var heading = 0f
    var walking = true
    /** When set, the march steers toward this heading (radians) instead of following the valley. */
    var steerHeading: Float? = null
    private var walkBlend = 0f
    /** 0 = scattered across the desert floor as ancient rubble, 1 = fully assembled 64m titan. */
    var assembly = 1f
    /** 0 = dormant dark obsidian, 1 = blazing hellfire eyes, furnace & weak point. */
    var eyeGlow = 1f
    /** Weak-point health; striking the exposed glowing crown core 3 times shatters the Colossus! */
    var hp = MAX_HP
    val isDead: Boolean get() = hp <= 0
    /** World position of the levitating glowing weak-point core (tracks crown when assembled). */
    val corePos = Vector3()
    val isAssembled: Boolean get() = assembly >= 0.99f && hp > 0

    // Boss encounter state machine (Infinite Valley March -> Final Tether Stagger -> Kneeling -> Final Strike!)
    val initialPos = Vector3()
    var fightState = ColossusFightState.PATROL
        private set
    var kneelAmount = 0f
        private set
    var kneelTimeLeft = 0f
        private set
    val kneelTimeFraction: Float get() = (kneelTimeLeft / KNEEL_DURATION).coerceIn(0f, 1f)
    var tetherBastionIndex = -1
        private set
    val tetherOrigin = Vector3()
    var justKnelt = false
        private set
    var justBrokeFree = false
        private set
    val isTethered: Boolean get() = fightState == ColossusFightState.STAGGERING || fightState == ColossusFightState.KNEELING
    val isKneeling: Boolean get() = fightState == ColossusFightState.KNEELING
    val isCrownVulnerable: Boolean get() = isAssembled && fightState == ColossusFightState.KNEELING && !crownHitThisKneel

    private var stateTimer = 0f
    private var crownHitThisKneel = false
    private var kneelTargetHeading = 0f
    private var staggerStartHeading = 0f

    private val rnd = RandomXS128(seed)
    private val root = Matrix4()
    private val legLength: Float
    private val pelvisHeight: Float
    private val cadence = rnd.range(0.35f, 0.43f) // massive, monumental gait
    private val stride = rnd.range(0.20f, 0.25f)
    private var phase = 0f
    val gaitPhase: Float get() = phase
    private var prevCos = 1f
    private var time = 0f

    // Living-block shockwave & invulnerable deflection ripple state (read by ColossusRenderer GPU shader).
    val stepOrigin = Vector3()
    var stepAge = 99f
        private set
    var stepStrength = 0f
        private set
    var justStepped = false
        private set

    val hitPos = Array(MAX_HITS) { Vector3() }
    val hitDir = Array(MAX_HITS) { Vector3(0f, 1f, 0f) }
    val hitAge = FloatArray(MAX_HITS) { 99f }
    val hitStrength = FloatArray(MAX_HITS) { 0f }
    private var nextHitSlot = 0

    private val bones = mutableListOf<Bone>()
    private val pelvis: Int
    private val spine: Int
    private val chest: Int
    private val head: Int
    private val upperArm = IntArray(2)
    private val forearm = IntArray(2)
    private val thigh = IntArray(2)
    private val shin = IntArray(2)
    private val foot = IntArray(2)
    private val eyeLocal = arrayOf(Vector3(), Vector3())
    private val weakPointLocal = Vector3()
    private val chestCoreLocal = Vector3()
    private val jawCoreLocal = Vector3()
    private val footRuneLocal = arrayOf(Vector3(), Vector3())
    private val footSoleLocal = Vector3()
    var stompSide = -1
    var stompLift = 0f

    init {
        // Truly titanic ~64m tall diabolical volcanic titan with predatory V-tapered proportions
        val thighLen = rnd.range(12.8f, 14.8f)
        val shinLen = rnd.range(13.0f, 15.0f)
        val footHeight = 3.7f
        val hipHalf = rnd.range(7.0f, 8.4f)
        val spineLen = rnd.range(8.6f, 10.2f)
        val chestLen = rnd.range(12.4f, 14.4f)
        val shoulderHalf = rnd.range(13.4f, 16.0f)
        val armHalf = rnd.range(3.3f, 4.1f)
        val upperArmLen = rnd.range(14.5f, 17.2f)
        val forearmLen = rnd.range(15.2f, 18.0f)
        val headSize = rnd.range(4.3f, 5.1f)

        legLength = thighLen + shinLen
        val hipOffsetY = 1.9f
        pelvisHeight = legLength + footHeight + hipOffsetY

        // 1. Pelvis: jagged obsidian hip-armor & flared demonic tassets with rear climbing terraces
        pelvis = bone(-1, 0f, pelvisHeight, 0f)
        val pelvisPart = organicSegment(
            pelvis, -3.8f, 2.9f,
            hipHalf * 1.14f, 5.4f, hipHalf * 0.78f, 4.8f,
            midScaleX = 1.04f, midScaleZ = 1.06f,
            cragAmt = 0.28f, padXZ = 4.6f, padY = 2.0f,
        )
        // Flared jagged hip-crest armor blades jutting outward from both flanks
        for (side in -1..1 step 2) {
            addCurvedHorn(
                pelvisPart,
                side * hipHalf * 0.78f, 0.8f, 0.4f,
                side * (hipHalf * 1.28f), 2.4f, -0.6f,
                side * (hipHalf * 1.48f), 4.8f, -2.0f,
                r0 = 2.3f, r1 = 0.55f,
            )
            addCurvedHorn(
                pelvisPart,
                side * hipHalf * 0.88f, -0.6f, 2.6f,
                side * hipHalf * 1.02f, -2.5f, 3.2f,
                side * hipHalf * 0.82f, -4.8f, 2.5f,
                r0 = 1.9f, r1 = 0.65f,
            )
        }
        addCorbeledLedge(pelvisPart, topY = -0.3f, cx = 0f, cz = -5.6f, rx = hipHalf * 0.92f, rz = 3.1f, depth = 2.9f)
        addCorbeledLedge(pelvisPart, topY = 2.4f, cx = 0f, cz = -5.4f, rx = hipHalf * 0.96f, rz = 3.1f, depth = 2.6f)

        // 2. Spine: gaunt, narrow skeletal waist curving forward with dorsal obsidian spine blades & ember cleft
        spine = bone(pelvis, 0f, 2.9f, 0f)
        val spinePart = organicSegment(
            spine, 0f, spineLen,
            hipHalf * 0.64f, 4.4f, shoulderHalf * 0.62f, 5.5f,
            midScaleX = 0.86f, midScaleZ = 0.90f, bendZ = 1.1f,
            cragAmt = 0.28f, padXZ = 5.4f, padY = 2.2f,
        )
        // Carve recessed volcanic ember fissure down the front abdomen + lower floating ribs
        carveCavity(spinePart, 0f, spineLen * 0.52f, 4.4f, 2.2f, spineLen * 0.36f, 2.1f, innerMat = Material.EMBER)
        for (side in -1..1 step 2) {
            for (r in 0..1) {
                val ry = spineLen * (0.34f + r * 0.34f)
                addCurvedHorn(
                    spinePart,
                    side * 1.6f, ry - 0.5f, -3.2f,
                    side * (hipHalf * 0.82f + r * 1.1f), ry + 0.3f, 0.8f,
                    side * 2.0f, ry - 0.8f, 4.4f,
                    r0 = 1.45f, r1 = 0.95f,
                )
            }
        }
        // Sweeping backward dorsal spine blades (vertebrae spikes)
        addCurvedHorn(spinePart, 0f, spineLen * 0.22f, -4.0f, 0f, spineLen * 0.36f, -7.2f, 0f, spineLen * 0.60f, -9.2f, 1.9f, 0.45f)
        addCurvedHorn(spinePart, 0f, spineLen * 0.60f, -4.4f, 0f, spineLen * 0.78f, -8.2f, 0f, spineLen * 1.05f, -10.5f, 2.1f, 0.45f)
        // Staggered climbing terraces along the flanks/back of the spine
        addCorbeledLedge(spinePart, topY = spineLen * 0.34f, cx = -3.1f, cz = -5.9f, rx = 5.2f, rz = 2.9f, depth = 2.6f)
        addCorbeledLedge(spinePart, topY = spineLen * 0.70f, cx = 3.1f, cz = -6.3f, rx = 5.4f, rz = 3.0f, depth = 2.8f)

        // 3. Chest: titanic hunched obsidian ribcage citadel with hellfire furnace core & soaring curved shoulder horns
        chest = bone(spine, 0f, spineLen, 1.1f)
        val chestPart = organicSegment(
            chest, 0f, chestLen,
            shoulderHalf * 0.64f, 5.8f, shoulderHalf * 1.06f, 7.6f,
            midScaleX = 1.08f, midScaleZ = 1.05f, bendZ = 1.6f,
            cragAmt = 0.30f, padXZ = 8.8f, padY = 10.8f,
        )
        // Carve cavernous demonic furnace chest hollow and paint its deep heart with glowing molten EMBER!
        val coreY = chestLen * 0.54f
        carveCavity(chestPart, 0f, coreY, 6.4f, 4.6f, 4.8f, 4.6f, innerMat = Material.EMBER)
        chestCoreLocal.set(0f, coreY, 6.2f)
        // 3 pairs of thick curved volcanic obsidian ribs arching dramatically across the glowing molten chest furnace!
        for (side in -1..1 step 2) {
            for (ri in 0..2) {
                val ribY = chestLen * (0.26f + ri * 0.24f)
                val flareX = shoulderHalf * (0.64f + ri * 0.13f)
                addCurvedHorn(
                    chestPart,
                    side * flareX, ribY + 0.6f, 2.2f,
                    side * (flareX * 0.66f), ribY - 0.5f, 7.8f,
                    side * 1.6f, ribY - 1.3f, 7.4f,
                    r0 = 1.85f, r1 = 0.95f,
                )
            }
            // Enormous sweeping demon-wing / obsidian pauldron horns erupting outward, back & skyward off both shoulders!
            addCurvedHorn(
                chestPart,
                side * shoulderHalf * 0.78f, chestLen * 0.78f, 0.2f,
                side * (shoulderHalf * 1.24f), chestLen * 1.18f, -2.0f,
                side * (shoulderHalf * 1.46f), chestLen * 1.64f, -4.6f,
                r0 = 3.5f, r1 = 0.55f,
            )
            // Secondary jagged outer shoulder blade jutting laterally
            addCurvedHorn(
                chestPart,
                side * shoulderHalf * 0.88f, chestLen * 0.66f, 1.4f,
                side * (shoulderHalf * 1.32f), chestLen * 0.82f, 0.2f,
                side * (shoulderHalf * 1.54f), chestLen * 1.08f, -1.6f,
                r0 = 2.6f, r1 = 0.50f,
            )
            // Swept-back upper dorsal wing-fangs rising behind the hunched shoulders
            addCurvedHorn(
                chestPart,
                side * shoulderHalf * 0.44f, chestLen * 0.82f, -4.8f,
                side * shoulderHalf * 0.68f, chestLen * 1.18f, -8.8f,
                side * shoulderHalf * 0.84f, chestLen * 1.56f, -11.4f,
                r0 = 2.4f, r1 = 0.45f,
            )
        }
        // Central dorsal spine crest curving sharply BACKWARD (stays below crown so twin head horns dominate the skyline!)
        addCurvedHorn(chestPart, 0f, chestLen * 0.44f, -5.6f, 0f, chestLen * 0.64f, -9.8f, 0f, chestLen * 0.86f, -12.6f, 2.3f, 0.45f)
        // Staggered back terraces leading smoothly up to the broad shoulder deck + forward neck collar deck
        addCorbeledLedge(chestPart, topY = chestLen * 0.28f, cx = -3.6f, cz = -7.2f, rx = 6.8f, rz = 3.2f, depth = 2.9f)
        addCorbeledLedge(chestPart, topY = chestLen * 0.58f, cx = 3.6f, cz = -7.6f, rx = 7.2f, rz = 3.3f, depth = 3.0f)
        addCorbeledLedge(chestPart, topY = chestLen * 0.90f, cx = 0f, cz = -0.4f, rx = shoulderHalf * 0.96f, rz = 7.4f, depth = 2.9f)

        // 4. Head: terrifying horned obsidian demon skull — angular cheekbones, frowning V-brow, hellfire maw & sweeping horns!
        head = bone(chest, 0f, chestLen * 1.04f, 3.6f)
        val headPart = organicSegment(
            head, -1.2f, headSize * 2.25f,
            headSize * 0.64f, headSize * 0.80f, headSize * 0.96f, headSize * 1.06f,
            midScaleX = 1.20f, midScaleZ = 1.18f, bendZ = 0.55f,
            cragAmt = 0.20f, padXZ = 10.6f, padY = 12.0f,
        )
        // Jutting angular demonic lower jaw / chin + jagged cheekbones
        addCurvedHorn(
            headPart,
            0f, headSize * 0.35f, headSize * 0.55f,
            0f, -0.55f, headSize * 1.15f,
            0f, -1.85f, headSize * 1.38f,
            r0 = headSize * 0.48f, r1 = headSize * 0.20f,
        )
        for (side in -1..1 step 2) {
            // Swept angular cheekbone ridges framing the eyes & jaw
            addCurvedHorn(
                headPart,
                side * headSize * 0.52f, headSize * 0.78f, headSize * 0.88f,
                side * headSize * 1.16f, headSize * 0.88f, headSize * 0.42f,
                side * headSize * 1.38f, headSize * 1.12f, -headSize * 0.50f,
                r0 = 1.35f, r1 = 0.50f,
            )
            // Furious V-angled overhanging brow ridges ABOVE the eyes (leaving eye sockets wide open!)
            addCurvedHorn(
                headPart,
                0f, headSize * 1.44f, headSize * 1.28f,
                side * headSize * 0.68f, headSize * 1.66f, headSize * 1.24f,
                side * headSize * 1.28f, headSize * 1.88f, headSize * 0.55f,
                r0 = 1.15f, r1 = 0.82f,
            )
            // ICONIC HUGE SWEEPING CURVED DEMON HORNS: burst outward from temples, sweep wide & back, then hook fiercely skyward!
            addCurvedHorn(
                headPart,
                side * headSize * 0.84f, headSize * 1.72f, headSize * 0.08f,
                side * headSize * 2.28f, headSize * 2.30f, -headSize * 0.50f,
                side * headSize * 2.70f, headSize * 4.25f, headSize * 0.35f,
                r0 = 2.05f, r1 = 0.38f,
            )
            // Smaller swept-back lower temple horns (stay lower so twin primary horns own the crown silhouette!)
            addCurvedHorn(
                headPart,
                side * headSize * 0.82f, headSize * 1.42f, -headSize * 0.45f,
                side * headSize * 1.55f, headSize * 1.80f, -headSize * 1.25f,
                side * headSize * 1.92f, headSize * 2.45f, -headSize * 1.95f,
                r0 = 1.25f, r1 = 0.32f,
            )
        }
        // Carve recessed smoldering fanged jaw maw low beneath the cheekbones + dark obsidian fangs!
        carveCavity(headPart, 0f, headSize * 0.36f, headSize * 1.08f, headSize * 0.58f, headSize * 0.28f, headSize * 0.55f, innerMat = Material.EMBER)
        jawCoreLocal.set(0f, headSize * 0.36f, headSize * 1.08f)
        for (side in -1..1 step 2) {
            addCurvedHorn(
                headPart,
                side * headSize * 0.30f, headSize * 0.56f, headSize * 1.22f,
                side * headSize * 0.32f, headSize * 0.32f, headSize * 1.28f,
                side * headSize * 0.26f, headSize * 0.12f, headSize * 1.18f,
                r0 = 0.58f, r1 = 0.34f,
            )
        }

        // Broad flat forged-bronze sanctum altar on the crown of the skull + glowing crimson Weak Point!
        val crownY = headSize * 2.22f
        addCorbeledLedge(headPart, topY = crownY, cx = 0f, cz = 0.05f, rx = headSize * 1.04f, rz = headSize * 1.06f, depth = 2.0f)
        paintTopCore(headPart, crownY + 0.12f, radius = 2.15f)
        weakPointLocal.set(0f, crownY + 0.85f, 0.05f)

        // Deep-set, unmistakably clear slanted demonic eyes cleanly framed below the V-angled brow ridge
        val eyeY = ((headSize * 1.18f - headPart.origin.y) / cell).toInt().coerceIn(2, headPart.sy - 3)
        val leftEyeX = (headPart.sx / 2 - 3).coerceAtLeast(1)
        val rightEyeX = (headPart.sx / 2 + 3).coerceAtMost(headPart.sx - 2)
        // Paint crisp 2-voxel slanted predatory eye slits on the front face
        paintSurface(headPart, leftEyeX, eyeY, front = true, radius = 0, material = Material.EYE)
        paintSurface(headPart, (leftEyeX - 1).coerceAtLeast(1), (eyeY + 1).coerceAtMost(headPart.sy - 2), front = true, radius = 0, material = Material.EYE)
        paintSurface(headPart, rightEyeX, eyeY, front = true, radius = 0, material = Material.EYE)
        paintSurface(headPart, (rightEyeX + 1).coerceAtMost(headPart.sx - 2), (eyeY + 1).coerceAtMost(headPart.sy - 2), front = true, radius = 0, material = Material.EYE)
        recordEyeLocal(headPart, leftEyeX, eyeY, eyeLocal[0])
        recordEyeLocal(headPart, rightEyeX, eyeY, eyeLocal[1])

        // 5. Limbs: gnarled muscular basalt arms with clawed talons & beastly armored legs with 3-clawed feet
        val legHalf = hipHalf * 0.44f
        for (side in 0..1) {
            val sign = if (side == 0) 1f else -1f

            // Upper arm: broad muscular shoulder deltoid tapering to elbow + jagged backward elbow horn-spur
            upperArm[side] = bone(chest, sign * (shoulderHalf + armHalf * 0.55f), chestLen - armHalf * 0.7f, 0.6f)
            val uaPart = organicSegment(
                upperArm[side], 0f, -upperArmLen,
                armHalf * 1.24f, armHalf * 1.22f, armHalf * 0.84f, armHalf * 0.86f,
                midScaleX = 1.08f, midScaleZ = 1.06f,
                cragAmt = 0.28f, padXZ = 4.2f, padY = 2.0f,
            )
            // Sweeping backward obsidian elbow blade & outer deltoid horn
            addCurvedHorn(
                uaPart,
                sign * armHalf * 0.65f, -upperArmLen * 0.72f, -armHalf * 0.4f,
                sign * armHalf * 1.15f, -upperArmLen * 0.64f, -armHalf * 1.35f,
                sign * armHalf * 1.45f, -upperArmLen * 0.44f, -armHalf * 2.15f,
                r0 = 2.0f, r1 = 0.45f,
            )
            addCorbeledLedge(uaPart, topY = -upperArmLen * 0.48f, cx = sign * armHalf * 0.88f, cz = -0.5f, rx = armHalf * 0.95f, rz = armHalf * 1.05f, depth = 2.9f)

            // Massive armored forearm gauntlet flaring into 3 menacing curved obsidian claws/talons!
            forearm[side] = bone(upperArm[side], 0f, -upperArmLen, 0f)
            val faPart = organicSegment(
                forearm[side], 0f, -forearmLen * 0.78f,
                armHalf * 0.86f, armHalf * 0.86f, armHalf * 1.48f, armHalf * 1.36f,
                midScaleX = 1.10f, midScaleZ = 1.08f,
                cragAmt = 0.30f, padXZ = 4.6f, padY = 5.8f,
            )
            // Outer forearm curved blade ridge
            addCurvedHorn(
                faPart,
                sign * armHalf * 1.05f, -forearmLen * 0.42f, -0.6f,
                sign * armHalf * 1.75f, -forearmLen * 0.30f, -1.6f,
                sign * armHalf * 2.15f, -forearmLen * 0.10f, -2.5f,
                r0 = 1.95f, r1 = 0.45f,
            )
            // 3 huge demonic clawed talons curling inward/forward from the gauntlet fist!
            val handY = -forearmLen * 0.76f
            for (ci in -1..1) {
                val spreadZ = ci * armHalf * 0.72f
                val spreadX = sign * (armHalf * 0.42f - abs(ci) * 0.35f)
                addCurvedHorn(
                    faPart,
                    spreadX, handY, spreadZ,
                    spreadX + sign * 0.45f, handY - 3.0f, spreadZ + 0.9f,
                    spreadX - sign * 1.65f, handY - 5.4f, spreadZ + 1.85f,
                    r0 = 1.35f, r1 = 0.38f,
                )
            }
            // Inner thumb claw opposing the talons
            addCurvedHorn(
                faPart,
                -sign * armHalf * 0.65f, handY + 0.4f, armHalf * 0.65f,
                -sign * armHalf * 1.15f, handY - 1.8f, armHalf * 1.25f,
                -sign * armHalf * 0.55f, handY - 3.6f, armHalf * 1.55f,
                r0 = 1.25f, r1 = 0.38f,
            )
            addCorbeledLedge(faPart, topY = -forearmLen * 0.36f, cx = sign * armHalf * 0.96f, cz = 0.8f, rx = armHalf * 1.05f, rz = armHalf * 1.15f, depth = 3.2f)
            addCorbeledLedge(faPart, topY = -forearmLen * 0.70f, cx = sign * armHalf * 0.88f, cz = -1.0f, rx = armHalf * 1.10f, rz = armHalf * 1.12f, depth = 3.2f)

            // Thigh: gnarled muscular basalt leg + sweeping side armor horn + 3 asymmetric spiral ledges
            thigh[side] = bone(pelvis, sign * (hipHalf - legHalf * 0.80f), -hipOffsetY, 0f)
            val thighPart = organicSegment(
                thigh[side], 0f, -thighLen,
                legHalf * 1.22f, legHalf * 1.22f, legHalf * 0.88f, legHalf * 0.90f,
                midScaleX = 1.10f, midScaleZ = 1.12f,
                cragAmt = 0.28f, padXZ = 4.4f, padY = 1.4f,
            )
            addCurvedHorn(
                thighPart,
                sign * legHalf * 0.88f, -thighLen * 0.52f, 0.7f,
                sign * legHalf * 1.45f, -thighLen * 0.42f, 1.3f,
                sign * legHalf * 1.78f, -thighLen * 0.20f, 0.5f,
                r0 = 1.95f, r1 = 0.45f,
            )
            addCorbeledLedge(thighPart, topY = -thighLen * 0.74f, cx = sign * legHalf * 0.95f, cz = legHalf * 0.65f, rx = legHalf * 1.05f, rz = legHalf * 1.05f, depth = 3.2f)
            addCorbeledLedge(thighPart, topY = -thighLen * 0.46f, cx = sign * legHalf * 1.05f, cz = -legHalf * 0.55f, rx = legHalf * 1.05f, rz = legHalf * 1.10f, depth = 3.3f)
            addCorbeledLedge(thighPart, topY = -thighLen * 0.18f, cx = sign * legHalf * 0.35f, cz = -legHalf * 1.15f, rx = legHalf * 1.25f, rz = legHalf * 1.05f, depth = 3.2f)

            // Shin: aggressive curved obsidian knee-horn + sculpted greave + 4 asymmetric stepping buttresses
            shin[side] = bone(thigh[side], 0f, -thighLen, 0f)
            val shinPart = organicSegment(
                shin[side], 0f, -shinLen,
                legHalf * 0.92f, legHalf * 0.96f, legHalf * 1.12f, legHalf * 1.18f,
                midScaleX = 1.06f, midScaleZ = 1.08f,
                cragAmt = 0.28f, padXZ = 4.6f, padY = 2.6f,
            )
            // Dramatic curved forward/upward obsidian knee horn
            addCurvedHorn(
                shinPart,
                0f, -2.0f, legHalf * 0.85f,
                0f, -0.4f, legHalf * 1.75f,
                0f, 2.2f, legHalf * 1.95f,
                r0 = 2.1f, r1 = 0.48f,
            )
            addCorbeledLedge(shinPart, topY = -shinLen * 0.78f, cx = 0f, cz = -legHalf * 1.15f, rx = legHalf * 1.25f, rz = legHalf * 1.05f, depth = 2.9f)
            addCorbeledLedge(shinPart, topY = -shinLen * 0.52f, cx = sign * legHalf * 1.05f, cz = -legHalf * 0.35f, rx = legHalf * 1.05f, rz = legHalf * 1.15f, depth = 3.2f)
            addCorbeledLedge(shinPart, topY = -shinLen * 0.26f, cx = sign * legHalf * 0.95f, cz = legHalf * 0.75f, rx = legHalf * 1.05f, rz = legHalf * 1.15f, depth = 3.2f)
            addCorbeledLedge(shinPart, topY = -shinLen * 0.02f, cx = sign * legHalf * 0.25f, cz = legHalf * 1.15f, rx = legHalf * 1.25f, rz = legHalf * 1.05f, depth = 3.2f)

            // Foot: splayed 3-clawed obsidian talons gripping the earth + flat rear heel entry step!
            foot[side] = bone(shin[side], 0f, -shinLen, 0f)
            val footPart = organicSegment(
                foot[side], 0f, -footHeight,
                legHalf * 1.16f, legHalf * 1.55f, legHalf * 1.38f, legHalf * 1.78f,
                centerZ = legHalf * 0.45f, cragAmt = 0.24f, padXZ = 4.6f, padY = 0.6f,
            )
            // 3 splayed forward-curving beastly toe claws
            for (ti in -1..1) {
                val tx = ti * legHalf * 0.76f
                addCurvedHorn(
                    footPart,
                    tx, -footHeight * 0.48f, legHalf * 1.55f,
                    tx * 1.25f, -footHeight * 0.70f, legHalf * 2.55f,
                    tx * 1.40f, -footHeight * 0.95f, legHalf * 3.15f,
                    r0 = 1.45f, r1 = 0.48f,
                )
            }
            // Rear heel climbing entry terrace (~2.2m off ground, jumpable right from the desert floor!)
            addCorbeledLedge(footPart, topY = -footHeight * 0.34f, cx = 0f, cz = -legHalf * 0.98f, rx = legHalf * 1.38f, rz = legHalf * 1.28f, depth = 2.1f)
            footRuneLocal[side].set(sign * legHalf * 1.55f, -footHeight * 0.55f, legHalf * 1.3f)
            footSoleLocal.set(0f, -footHeight, legHalf * 0.45f)
        }

        skeleton = Skeleton(bones)
        val startX = Terrain.valleyCenterX(START_Z)
        initialPos.set(startX, Terrain.height(startX, START_Z), START_Z)
        position.set(initialPos)
        update(0f)
    }

    val pelvisWorld: Matrix4 get() = bones[pelvis].world

    fun eyeWorldPos(index: Int, out: Vector3): Vector3 =
        out.set(eyeLocal[index]).mul(bones[head].world)

    fun weakPointWorldPos(out: Vector3): Vector3 =
        out.set(weakPointLocal).mul(bones[head].world)

    fun chestCoreWorldPos(out: Vector3): Vector3 =
        out.set(chestCoreLocal).mul(bones[chest].world)

    fun jawCoreWorldPos(out: Vector3): Vector3 =
        out.set(jawCoreLocal).mul(bones[head].world)

    fun footRuneWorldPos(side: Int, out: Vector3): Vector3 =
        out.set(footRuneLocal[side]).mul(bones[foot[side]].world)

    fun footSoleWorldPos(side: Int, out: Vector3): Vector3 =
        out.set(footSoleLocal).mul(bones[foot[side]].world)

    fun headForward(out: Vector3): Vector3 =
        out.set(0f, 0f, 1f).rot(bones[head].world).nor()

    private val queryLocal = Vector3()
    private val rayStartW = Vector3()
    private val rayEndW = Vector3()
    private val rayStartL = Vector3()
    private val rayEndL = Vector3()
    private val tmpHit = SurfaceHit()
    private val tmpWorldPt = Vector3()
    private val tmpWorldN = Vector3()

    /**
     * Vertical floor probe directly beneath [worldFeetPos] within `[y - maxDown, y + maxUp]`.
     * Preserves horizontal (x, z) so standing/walking on tilted colossus bones NEVER slides downhill!
     */
    fun findFloorAt(
        worldFeetPos: Vector3,
        maxUp: Float,
        maxDown: Float,
        preferredBone: Int = -1,
        out: SurfaceHit,
    ): Boolean {
        if (!isAssembled) return false
        val offsets = FLOOR_OFFSETS
        var found = false
        var bestScore = Float.MAX_VALUE

        for (oi in 0 until offsets.size step 2) {
            val ox = offsets[oi]
            val oz = offsets[oi + 1]
            rayStartW.set(worldFeetPos.x + ox, worldFeetPos.y + maxUp, worldFeetPos.z + oz)
            rayEndW.set(worldFeetPos.x + ox, worldFeetPos.y - maxDown, worldFeetPos.z + oz)

            for (part in parts) {
                val bone = skeleton.bones[part.bone]
                rayStartL.set(rayStartW).mul(bone.invWorld)
                rayEndL.set(rayEndW).mul(bone.invWorld)
                if (!part.raycastSegment(rayStartL, rayEndL, tmpHit)) continue

                tmpWorldN.set(tmpHit.localNormal).rot(bone.world).nor()
                if (tmpWorldN.y < 0.44f) continue
                tmpWorldPt.set(tmpHit.localPoint).mul(bone.world)

                // Prefer hits closest to current foot height, with a bonus for center ray and current bone.
                val dy = abs(tmpWorldPt.y - worldFeetPos.y)
                val edgePenalty = if (oi == 0) 0f else 0.25f
                val boneBonus = if (part.bone == preferredBone) -0.22f else 0f
                val score = dy + edgePenalty + boneBonus
                if (score < bestScore) {
                    bestScore = score
                    found = true
                    out.bone = tmpHit.bone
                    out.material = tmpHit.material
                    out.distance = dy
                    out.inside = false
                    out.localPoint.set(tmpHit.localPoint)
                    out.localNormal.set(tmpHit.localNormal)
                    // Keep exact player X/Z so slopes never pull the player sideways!
                    out.worldPoint.set(worldFeetPos.x, tmpWorldPt.y, worldFeetPos.z)
                    out.worldNormal.set(tmpWorldN)
                }
            }
            if (found && oi == 0) break // exact center ray hit cleanly; no need for edge probes
        }
        return found
    }

    /**
     * Queries all voxel parts for the closest surface to [worldPos] within [maxDist].
     * [preferredBone] gets a small hysteresis bonus so stepping across joints doesn't jitter.
     */
    fun findClosestSurface(
        worldPos: Vector3,
        maxDist: Float,
        preferredBone: Int = -1,
        out: SurfaceHit,
    ): Boolean {
        if (!isAssembled) return false
        var found = false
        var bestScore = Float.MAX_VALUE
        for (part in parts) {
            val bone = skeleton.bones[part.bone]
            queryLocal.set(worldPos).mul(bone.invWorld)
            if (!part.closestSurface(queryLocal, maxDist, tmpHit)) continue
            val bias = if (part.bone == preferredBone) -0.18f else 0f
            val score = tmpHit.distance + bias
            if (score < bestScore) {
                bestScore = score
                found = true
                out.bone = tmpHit.bone
                out.material = tmpHit.material
                out.distance = tmpHit.distance
                out.inside = tmpHit.inside
                out.localPoint.set(tmpHit.localPoint)
                out.localNormal.set(tmpHit.localNormal)
                out.worldPoint.set(tmpHit.localPoint).mul(bone.world)
                out.worldNormal.set(tmpHit.localNormal).rot(bone.world).nor()
            }
        }
        return found
    }

    fun resetEncounter() {
        hp = MAX_HP
        fightState = ColossusFightState.PATROL
        kneelAmount = 0f
        kneelTimeLeft = 0f
        tetherBastionIndex = -1
        crownHitThisKneel = false
        stateTimer = 0f
        justKnelt = false
        justBrokeFree = false
        heading = 0f
        position.set(initialPos)
        update(0f)
    }

    /** Fires the final Floating Island's Solar Anchor Tether, halting the march & kneeling the Colossus toward it! */
    fun triggerTetherStagger(islandIndex: Int, harpoonPos: Vector3): Boolean {
        if (!isAssembled || fightState != ColossusFightState.PATROL) return false
        fightState = ColossusFightState.STAGGERING
        stateTimer = 0f
        crownHitThisKneel = false
        tetherBastionIndex = islandIndex
        tetherOrigin.set(harpoonPos)
        staggerStartHeading = heading
        kneelTargetHeading = kotlin.math.atan2(harpoonPos.x - position.x, harpoonPos.z - position.z)
        val dx = harpoonPos.x - position.x
        val dz = harpoonPos.z - position.z
        val d = kotlin.math.sqrt(dx * dx + dz * dz).coerceAtLeast(1f)
        triggerHitRipple(chestCoreWorldPos(Vector3()), Vector3(-dx / d, 0.25f, -dz / d), intensity = 1.8f)
        return true
    }

    /** Called when the player lands the lethal Relic Blade strike on the exposed kneeling Crown Weak Point. */
    fun consumeCrownStrike(): Boolean {
        if (!isCrownVulnerable) return false
        crownHitThisKneel = true
        hp = (hp - 1).coerceAtLeast(0)
        return true
    }

    /** Keeps the Colossus pinned on its knee during the dramatic final strike & leap-off cinematic. */
    fun holdKneelingPose() {
        kneelAmount = 1f
        kneelTimeLeft = KNEEL_DURATION
    }

    fun update(dt: Float) {
        time += dt
        justStepped = false
        justKnelt = false
        justBrokeFree = false
        if (stepAge < 10f) stepAge += dt
        for (i in 0 until MAX_HITS) {
            if (hitAge[i] < 10f) hitAge[i] += dt
        }

        // Advance boss fight state machine
        when (fightState) {
            ColossusFightState.PATROL -> {
                kneelAmount = max(0f, kneelAmount - dt * 1.4f)
            }
            ColossusFightState.STAGGERING -> {
                stateTimer += dt
                val u = (stateTimer / STAGGER_DURATION).coerceIn(0f, 1f)
                val ease = u * u * (3f - 2f * u)
                kneelAmount = ease
                heading = lerpAngleRad(staggerStartHeading, kneelTargetHeading, ease)
                if (u >= 1f) {
                    fightState = ColossusFightState.KNEELING
                    stateTimer = 0f
                    kneelTimeLeft = KNEEL_DURATION
                    kneelAmount = 1f
                    justKnelt = true
                    triggerStepPulse(0, strength = 1.75f)
                }
            }
            ColossusFightState.KNEELING -> {
                kneelAmount = 1f
                if (!crownHitThisKneel) {
                    kneelTimeLeft = max(0f, kneelTimeLeft - dt)
                    if (kneelTimeLeft <= 0f) {
                        fightState = ColossusFightState.RECOVERING
                        stateTimer = 0f
                        justBrokeFree = true
                        triggerStepPulse(1, strength = 1.35f)
                    }
                }
            }
            ColossusFightState.RECOVERING -> {
                stateTimer += dt
                val u = (stateTimer / RECOVER_DURATION).coerceIn(0f, 1f)
                val ease = u * u * (3f - 2f * u)
                kneelAmount = 1f - ease
                if (u >= 1f) {
                    fightState = ColossusFightState.PATROL
                    kneelAmount = 0f
                    tetherBastionIndex = -1
                    crownHitThisKneel = false
                    stateTimer = 0f
                }
            }
        }

        val walkWanted = walking && fightState == ColossusFightState.PATROL
        walkBlend = if (walkWanted) min(1f, walkBlend + dt * 1.2f) else max(0f, walkBlend - dt * 1.2f)
        val walkActive = walkBlend > 0f
        if (walkActive) phase += dt * cadence * walkBlend
        val s = sin(phase)
        val c = cos(phase)
        val step = walkBlend * (1f - kneelAmount)
        val k = kneelAmount
        val strain = if (fightState == ColossusFightState.KNEELING) {
            val warn = if (!crownHitThisKneel && kneelTimeLeft < 5.0f) (1f - kneelTimeLeft / 5.0f) else 0f
            sin(time * (2.6f + warn * 7f)) * (0.018f + warn * 0.035f)
        } else 0f

        for (side in 0..1) {
            val sign = if (side == 0) 1f else -1f
            val walkLeg = -sign * s * stride * step
            val walkKnee = 0.12f + max(0f, sign * c) * 0.62f * step
            // Kneeling legs: left (side=0) drops knee onto desert sand; right (side=1) braces forward!
            val kneelThigh = if (side == 0) 0.56f else -1.04f
            val kneelShin = if (side == 0) 1.24f else 1.18f
            val kneelFoot = -(kneelThigh + kneelShin) * 0.85f

            var leg = MathUtils.lerp(walkLeg, kneelThigh, k)
            var knee = MathUtils.lerp(walkKnee, kneelShin, k)
            var footPitch = MathUtils.lerp(-(walkLeg + walkKnee), kneelFoot, k)
            if (side == stompSide && stompLift > 0f && k == 0f) {
                leg = MathUtils.lerp(leg, STOMP_THIGH, stompLift)
                knee = MathUtils.lerp(knee, STOMP_KNEE, stompLift)
                footPitch = -(leg + knee) + 0.3f * stompLift
            }
            bones[thigh[side]].rotation.setEulerAnglesRad(0f, leg, sign * (0.04f + 0.08f * k))
            bones[shin[side]].rotation.setEulerAnglesRad(0f, knee, -sign * (0.04f + 0.06f * k))
            bones[foot[side]].rotation.setEulerAnglesRad(0f, footPitch, 0f)

            val armPitch = MathUtils.lerp(-0.06f + sign * s * 0.24f * step, -0.78f + strain * 0.8f, k)
            val armRoll = MathUtils.lerp(sign * 0.17f, sign * 0.28f, k)
            val forePitch = MathUtils.lerp(-0.44f - max(0f, -sign * s) * 0.18f * step, -0.32f, k)
            bones[upperArm[side]].rotation.setEulerAnglesRad(sign * (0.08f + 0.14f * k), armPitch, armRoll)
            bones[forearm[side]].rotation.setEulerAnglesRad(-sign * 0.12f, forePitch, -sign * 0.10f)
        }

        val standPelvisY = pelvisHeight + legLength * (cos(stride * s * step) - 1f)
        val kneelPelvisY = pelvisHeight * 0.28f
        bones[pelvis].offset.y = MathUtils.lerp(standPelvisY, kneelPelvisY, k)
        bones[pelvis].offset.x = if (stompSide >= 0 && k == 0f) (if (stompSide == 0) -1f else 1f) * 1.1f * stompLift else 0f
        bones[pelvis].rotation.setEulerAnglesRad(
            0.055f * s * step,
            MathUtils.lerp(0.03f, 0.22f, k),
            0.035f * s * step,
        )
        bones[spine].rotation.setEulerAnglesRad(
            -0.04f * s * step,
            MathUtils.lerp(0.13f + 0.02f * sin(time * 0.55f), 0.39f + strain, k),
            0f,
        )
        bones[chest].rotation.setEulerAnglesRad(
            -0.03f * s * step,
            MathUtils.lerp(0.09f + 0.025f * sin(time * 0.55f - 0.6f), 0.37f + strain, k),
            0f,
        )
        bones[head].rotation.setEulerAnglesRad(
            MathUtils.lerp(0.28f * sin(time * 0.21f), sin(time * 1.4f) * 0.05f, k),
            MathUtils.lerp(-0.06f + 0.04f * sin(time * 0.31f), -0.88f + strain * 0.6f, k),
            MathUtils.lerp(0.025f * cos(time * 0.17f), 0f, k),
        )

        if (walkActive) {
            // Monumental endless march down the infinite desert valley!
            val forwardFlow = 0.30f + 0.70f * abs(c)
            val speed = legLength * stride * forwardFlow * cadence * cos(stride * s) * walkBlend
            val aim = steerHeading
            if (fightState == ColossusFightState.PATROL) {
                if (aim != null) {
                    var err = aim - heading
                    while (err > PI) err -= MathUtils.PI2
                    while (err < -PI) err += MathUtils.PI2
                    heading += dt * MathUtils.clamp(err * 0.8f, -0.32f, 0.32f) * walkBlend
                } else {
                    val targetX = Terrain.valleyCenterX(position.z + 55f)
                    val steer = MathUtils.clamp((targetX - position.x) * 0.003f, -0.12f, 0.12f)
                    val targetHeading = steer * 2.0f
                    val headingErr = targetHeading - heading
                    heading += dt * (MathUtils.clamp(headingErr * 0.30f, -0.14f, 0.14f) + 0.02f * sin(time * 0.06f))
                }
            }
            position.x += sin(heading) * speed * dt
            position.z += cos(heading) * speed * dt
        }
        position.y = Terrain.height(position.x, position.z)
        root.setToTranslation(position).rotateRad(Vector3.Y, heading)
        skeleton.update(root)
        if (isAssembled) {
            weakPointWorldPos(corePos)
        }

        if (walkActive && dt > 0f) {
            if (prevCos > 0f && c <= 0f) {
                triggerStepPulse(0)
            } else if (prevCos < 0f && c >= 0f) {
                triggerStepPulse(1)
            }
        }
        prevCos = c
    }

    private fun lerpAngleRad(a: Float, b: Float, t: Float): Float {
        var diff = (b - a) % MathUtils.PI2
        if (diff > MathUtils.PI) diff -= MathUtils.PI2
        if (diff < -MathUtils.PI) diff += MathUtils.PI2
        return a + diff * t
    }

    /** Triggers a heavy footstep shockwave that ripples upward through the colossus' stone blocks. */
    fun triggerStepPulse(footIndex: Int, strength: Float = 1f) {
        val idx = footIndex.coerceIn(0, 1)
        bones[foot[idx]].world.getTranslation(stepOrigin)
        stepOrigin.y = Terrain.height(stepOrigin.x, stepOrigin.z)
        stepAge = 0f
        stepStrength = strength
        justStepped = true
    }

    /** Triggers a localized block-parting ripple when the player strikes the colossus' invulnerable body. */
    fun triggerHitRipple(worldPoint: Vector3, worldNormal: Vector3, intensity: Float = 1f) {
        val slot = nextHitSlot
        nextHitSlot = (nextHitSlot + 1) % MAX_HITS
        hitPos[slot].set(worldPoint)
        hitDir[slot].set(worldNormal).nor()
        hitAge[slot] = 0f
        hitStrength[slot] = intensity
    }

    companion object {
        const val MAX_HITS = 4
        const val MAX_HP = 1
        const val START_Z = 0f
        const val STAGGER_DURATION = 1.85f
        const val KNEEL_DURATION = 36.0f
        const val RECOVER_DURATION = 2.20f
        const val STOMP_THIGH = -1.0f
        const val STOMP_KNEE = 1.6f
        private val FLOOR_OFFSETS = floatArrayOf(
            0f, 0f,
            0.24f, 0f,
            -0.24f, 0f,
            0f, 0.24f,
            0f, -0.24f,
        )
    }

    private fun bone(parent: Int, x: Float, y: Float, z: Float): Int {
        bones += Bone(parent, Vector3(x, y, z))
        return bones.size - 1
    }

    /**
     * Sculpts an organic volcanic-anatomy segment along bone Y with anatomical muscle belly shaping,
     * spinal/limb curvature ([bendZ]), twisted sinewy basalt crags, and weathered fissures.
     */
    private fun organicSegment(
        bone: Int, y0: Float, y1: Float,
        hx0: Float, hz0: Float, hx1: Float, hz1: Float,
        centerZ: Float = 0f,
        midScaleX: Float = 1.0f,
        midScaleZ: Float = 1.0f,
        bendZ: Float = 0f,
        cragAmt: Float = 0.25f,
        padXZ: Float = 1.5f,
        padY: Float = 0.5f,
    ): VoxelPart {
        val hx = max(hx0, hx1) * max(1f, midScaleX) + padXZ
        val hz = max(hz0, hz1) * max(1f, midScaleZ) + abs(bendZ) + padXZ
        val downward = y1 < y0
        val low = min(y0, y1) - if (downward) padY else min(padY * 0.65f, 3.0f)
        val high = max(y0, y1) + if (downward) min(padY, 3.2f) else padY
        val sx = ceil(2 * hx / cell).toInt()
        val sy = ceil((high - low) / cell).toInt()
        val sz = ceil(2 * hz / cell).toInt()
        val part = VoxelPart(bone, Vector3(-sx * cell / 2, low, centerZ - sz * cell / 2), cell, sx, sy, sz)
        val p = Vector3()
        val phaseShift = bone * 2.17f
        val length = abs(y1 - y0)

        for (z in 0 until sz) for (y in 0 until sy) for (x in 0 until sx) {
            part.center(x, y, z, p)
            val rawT = (p.y - y0) / (y1 - y0)
            if (rawT < -0.02f || rawT > 1.02f) continue
            val t = MathUtils.clamp(rawT, 0f, 1f)
            val belly = 4f * t * (1f - t) // 0 at ends, 1 at midpoint
            val cz = centerZ + bendZ * (t * t)

            // Twisted sinewy basalt muscle ridges & volcanic cleavage breaking any boxy/cylindrical shape.
            val ang = kotlin.math.atan2(p.z - cz, p.x)
            val twist = ang + p.y * 0.14f
            val crag = 1f +
                cragAmt * sin(twist * 3f + phaseShift) +
                (cragAmt * 0.62f) * cos(ang * 5f - p.y * 0.58f + phaseShift * 1.7f) +
                (cragAmt * 0.40f) * sin(p.y * 0.92f + p.x * 0.34f - p.z * 0.28f)
            val rx = MathUtils.lerp(hx0, hx1, t) * MathUtils.lerp(1f, midScaleX, belly) * crag
            val rz = MathUtils.lerp(hz0, hz1, t) * MathUtils.lerp(1f, midScaleZ, belly) * crag

            val dx = p.x / rx
            val dz = (p.z - cz) / rz
            val r2 = dx * dx + dz * dz
            if (r2 > 1.0f) continue
            if (r2 > 0.78f && rnd.nextFloat() < 0.06f) continue

            val toEnd = min(t, 1f - t) * length
            part[x, y, z] = if (toEnd < cell * 0.72f && rnd.nextFloat() < 0.28f) Material.BRONZE else Material.STONE
        }
        parts += part
        return part
    }

    /**
     * Sculpts a sweeping, organically curved obsidian horn, rib-arch, dorsal spine blade, or talon
     * along a quadratic Bezier spline from (x0,y0,z0) through control (x1,y1,z1) to tip (x2,y2,z2).
     */
    private fun addCurvedHorn(
        part: VoxelPart,
        x0: Float, y0: Float, z0: Float,
        x1: Float, y1: Float, z1: Float,
        x2: Float, y2: Float, z2: Float,
        r0: Float, r1: Float,
        mat: Int = Material.STONE,
    ) {
        val approxLen = kotlin.math.sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0) + (z1 - z0) * (z1 - z0)) +
            kotlin.math.sqrt((x2 - x1) * (x2 - x1) + (y2 - y1) * (y2 - y1) + (z2 - z1) * (z2 - z1))
        val steps = ceil(approxLen / (cell * 0.36f)).toInt().coerceIn(10, 72)
        val p = Vector3()

        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val omt = 1f - t
            val cx = omt * omt * x0 + 2f * omt * t * x1 + t * t * x2
            val cy = omt * omt * y0 + 2f * omt * t * y1 + t * t * y2
            val cz = omt * omt * z0 + 2f * omt * t * z1 + t * t * z2
            // Organic ridged horn taper with guaranteed >= 0.60*cell tip radius so horn tips never detach
            val ridge = 1f + 0.12f * sin(t * 22f)
            val rad = max(MathUtils.lerp(r0, r1, t * (0.75f + 0.25f * t)) * ridge, cell * 0.60f)
            val r2 = rad * rad

            val minX = ((cx - rad - part.origin.x) / cell).toInt().coerceIn(0, part.sx - 1)
            val maxX = ((cx + rad - part.origin.x) / cell).toInt().coerceIn(0, part.sx - 1)
            val minY = ((cy - rad - part.origin.y) / cell).toInt().coerceIn(0, part.sy - 1)
            val maxY = ((cy + rad - part.origin.y) / cell).toInt().coerceIn(0, part.sy - 1)
            val minZ = ((cz - rad - part.origin.z) / cell).toInt().coerceIn(0, part.sz - 1)
            val maxZ = ((cz + rad - part.origin.z) / cell).toInt().coerceIn(0, part.sz - 1)

            for (z in minZ..maxZ) for (y in minY..maxY) for (x in minX..maxX) {
                part.center(x, y, z, p)
                val dx = p.x - cx
                val dy = p.y - cy
                val dz = p.z - cz
                if (dx * dx + dy * dy + dz * dz <= r2) {
                    part[x, y, z] = mat
                }
            }
        }
    }

    /**
     * Carves an organic recessed cavity (e.g. demonic chest furnace or fanged jaw maw) and lines
     * its deep interior wall with [innerMat] so volcanic fire smolders deep inside the anatomy.
     */
    private fun carveCavity(
        part: VoxelPart,
        cx: Float, cy: Float, cz: Float,
        rx: Float, ry: Float, rz: Float,
        innerMat: Int = Material.EMBER,
    ) {
        val p = Vector3()
        val pad = cell * 1.4f
        val minX = ((cx - rx - pad - part.origin.x) / cell).toInt().coerceIn(0, part.sx - 1)
        val maxX = ((cx + rx + pad - part.origin.x) / cell).toInt().coerceIn(0, part.sx - 1)
        val minY = ((cy - ry - pad - part.origin.y) / cell).toInt().coerceIn(0, part.sy - 1)
        val maxY = ((cy + ry + pad - part.origin.y) / cell).toInt().coerceIn(0, part.sy - 1)
        val minZ = ((cz - rz - pad - part.origin.z) / cell).toInt().coerceIn(0, part.sz - 1)
        val maxZ = ((cz + rz + pad - part.origin.z) / cell).toInt().coerceIn(0, part.sz - 1)

        for (z in minZ..maxZ) for (y in minY..maxY) for (x in minX..maxX) {
            if (part[x, y, z] == Material.EMPTY) continue
            part.center(x, y, z, p)
            val dx = (p.x - cx) / rx
            val dy = (p.y - cy) / ry
            val dz = (p.z - cz) / rz
            val d2 = dx * dx + dy * dy + dz * dz
            if (d2 < 0.78f) {
                part[x, y, z] = Material.EMPTY
            } else if (d2 < 1.25f && p.z < cz + rz * 0.25f) {
                part[x, y, z] = innerMat
            }
        }
    }

    /**
     * Carves an organic asymmetric cliff-like corbeled ledge jutting from one side of a limb/torso:
     * flat forged-bronze walkable platform on top with ragged volcanic rock edges and a deep tapering
     * basalt buttress underneath (zero geometric pancakes or floating rings!).
     */
    private fun addCorbeledLedge(
        part: VoxelPart,
        topY: Float,
        cx: Float, cz: Float,
        rx: Float, rz: Float,
        depth: Float,
        mat: Int = Material.BRONZE,
    ) {
        val p = Vector3()
        val yMin = topY - depth

        for (z in 0 until part.sz) for (yIdx in 0 until part.sy) for (x in 0 until part.sx) {
            part.center(x, yIdx, z, p)
            if (p.y < yMin || p.y > topY) continue
            // Taper smoothly inward toward the bone center as we go down beneath the ledge top!
            val hFrac = ((p.y - yMin) / depth).coerceIn(0f, 1f) // 0 at bottom tip, 1 at flat top
            val taper = 0.26f + 0.74f * (hFrac * (2f - hFrac))
            val curCx = cx * taper
            val curCz = cz * taper
            val ang = kotlin.math.atan2(p.z - curCz, p.x - curCx)
            val rimCrag = 1f + 0.14f * sin(ang * 3f + topY * 0.7f) + 0.08f * cos(ang * 5f - p.y * 0.5f)
            val curRx = max(rx * taper * rimCrag, cell)
            val curRz = max(rz * taper * rimCrag, cell)
            val dx = (p.x - curCx) / curRx
            val dz = (p.z - curCz) / curRz
            val r2 = dx * dx + dz * dz
            if (r2 > 1.0f) continue
            val isTopLayer = p.y > topY - cell * 1.05f
            // Keep outer rim jagged stone while the walkable inner deck is forged bronze
            part[x, yIdx, z] = if (isTopLayer && r2 < 0.86f) mat else Material.STONE
        }
    }

    /** Paints the glowing crimson weak-point sigil across the top surface of the head sanctum. */
    private fun paintTopCore(part: VoxelPart, targetY: Float, radius: Float) {
        val p = Vector3()
        for (z in 0 until part.sz) for (x in 0 until part.sx) {
            val topY = (part.sy - 1 downTo 0).firstOrNull { part[x, it, z] != Material.EMPTY } ?: continue
            part.center(x, topY, z, p)
            if (abs(p.y - targetY) > cell * 2.0f) continue
            if (p.x * p.x + p.z * p.z <= radius * radius) {
                part[x, topY, z] = Material.CORE
            }
        }
    }

    private fun paintSurface(part: VoxelPart, cx: Int, cy: Int, front: Boolean, radius: Int, material: Int) {
        for (y in cy - radius..cy + radius) for (x in cx - radius..cx + radius) {
            val zs = if (front) (part.sz - 1 downTo 0) else (0 until part.sz)
            val z = zs.firstOrNull { part[x, y, it] != Material.EMPTY } ?: continue
            part[x, y, z] = material
        }
    }

    private fun recordEyeLocal(part: VoxelPart, cx: Int, cy: Int, out: Vector3) {
        val z = (part.sz - 1 downTo 0).firstOrNull { part[cx, cy, it] != Material.EMPTY } ?: (part.sz - 1)
        part.center(cx, cy, z, out)
        out.z += part.cell * 1.15f
    }
}

private fun RandomXS128.range(from: Float, to: Float) = from + nextFloat() * (to - from)
