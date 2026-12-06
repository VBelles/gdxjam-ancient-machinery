package jam.ancient.colossus

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.RandomXS128
import com.badlogic.gdx.math.Vector3
import jam.ancient.world.Terrain
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * A towering (~46-52m) organic walking ancient fortress-colossus built from sculpted voxel parts.
 * Carved with rocky protuberances, jutting armor crags, spinal spires, and deliberate flat
 * bronze-trimmed platforming terraces ascending from the heels/ankles all the way to the
 * crowned head altar where the glowing crimson weak point sits.
 */
class Colossus(seed: Long) {
    val cell = 0.94f
    val skeleton: Skeleton
    val parts = mutableListOf<VoxelPart>()
    val position = Vector3()
    var heading = 0f
    var walking = true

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

    init {
        // Truly titanic ~64m tall walking-mountain proportions (~40x the player's height!)
        val thighLen = rnd.range(12.8f, 15.2f)
        val shinLen = rnd.range(12.8f, 15.2f)
        val footHeight = 3.6f
        val hipHalf = rnd.range(7.2f, 9.0f)
        val spineLen = rnd.range(8.2f, 10.0f)
        val chestLen = rnd.range(11.8f, 14.0f)
        val shoulderHalf = rnd.range(12.6f, 15.6f)
        val armHalf = rnd.range(3.3f, 4.2f)
        val upperArmLen = rnd.range(14.0f, 17.0f)
        val forearmLen = rnd.range(14.5f, 17.5f)
        val headSize = rnd.range(4.0f, 5.0f)

        legLength = thighLen + shinLen
        val hipOffsetY = 1.9f
        pelvisHeight = legLength + footHeight + hipOffsetY

        // 1. Pelvis: broad flared stone hip-fortress with rear & side corbeled balcony ledges
        pelvis = bone(-1, 0f, pelvisHeight, 0f)
        val pelvisPart = organicSegment(
            pelvis, -3.5f, 2.9f,
            hipHalf * 1.12f, 5.7f, hipHalf * 1.04f, 6.0f,
            cragAmt = 0.24f, padXZ = 3.4f, padY = 0.7f,
        )
        addCorbeledLedge(pelvisPart, topY = -0.4f, cx = 0f, cz = -6.1f, rx = hipHalf * 0.95f, rz = 3.2f, depth = 2.8f)
        addCorbeledLedge(pelvisPart, topY = 2.4f, cx = 0f, cz = -5.8f, rx = hipHalf * 1.05f, rz = 3.3f, depth = 2.5f)

        // 2. Spine: narrow waist with staggered dorsal stone steps & jagged vertebrae fins
        spine = bone(pelvis, 0f, 2.9f, 0f)
        val spinePart = organicSegment(
            spine, 0f, spineLen,
            hipHalf * 0.84f, 5.0f, shoulderHalf * 0.80f, 6.2f,
            cragAmt = 0.26f, padXZ = 3.7f, padY = 0.7f,
        )
        addCorbeledLedge(spinePart, topY = spineLen * 0.34f, cx = -2.9f, cz = -6.4f, rx = 5.6f, rz = 2.9f, depth = 2.6f)
        addCorbeledLedge(spinePart, topY = spineLen * 0.70f, cx = 2.9f, cz = -6.9f, rx = 5.8f, rz = 3.0f, depth = 2.8f)
        addSpire(spinePart, cx = 0f, baseY = spineLen * 0.25f, cz = -6.1f, r = 1.85f, h = 3.7f, leanZ = -0.55f)
        addSpire(spinePart, cx = 0f, baseY = spineLen * 0.62f, cz = -6.6f, r = 2.0f, h = 4.2f, leanZ = -0.55f)

        // 3. Chest: gigantic hunched stone citadel with huge shoulder pauldrons, horn spires & flat upper decks
        chest = bone(spine, 0f, spineLen, 0f)
        val chestPart = organicSegment(
            chest, 0f, chestLen,
            shoulderHalf * 0.80f, 6.8f, shoulderHalf * 1.04f, 7.6f,
            cragAmt = 0.28f, padXZ = 4.2f, padY = 6.4f,
        )
        // Staggered back terraces leading right up onto the broad shoulder battlements
        addCorbeledLedge(chestPart, topY = chestLen * 0.28f, cx = -3.4f, cz = -7.7f, rx = 7.2f, rz = 3.2f, depth = 2.9f)
        addCorbeledLedge(chestPart, topY = chestLen * 0.58f, cx = 3.4f, cz = -8.0f, rx = 7.7f, rz = 3.3f, depth = 3.0f)
        // Broad flat citadel deck across upper shoulders (top of chest)
        addCorbeledLedge(chestPart, topY = chestLen * 0.90f, cx = 0f, cz = -0.5f, rx = shoulderHalf * 1.02f, rz = 7.2f, depth = 2.9f)
        // Towering jagged stone shoulder spires/citadel horns rising organically off both shoulders
        for (side in -1..1 step 2) {
            addSpire(chestPart, cx = side * shoulderHalf * 0.88f, baseY = chestLen * 0.82f, cz = -1.6f, r = 3.2f, h = 6.9f, leanX = side * 0.35f, leanZ = -0.25f)
            addSpire(chestPart, cx = side * shoulderHalf * 0.62f, baseY = chestLen * 0.86f, cz = -5.0f, r = 2.25f, h = 5.0f, leanX = side * 0.15f, leanZ = -0.45f)
            addSpire(chestPart, cx = side * 5.0f, baseY = chestLen * 0.40f, cz = 6.0f, r = 2.1f, h = 4.0f, leanZ = 0.35f)
        }

        // 4. Head: horned ancient monolith helm with deep brow, glowing red eyes & top Weak-Point Sanctum!
        head = bone(chest, 0f, chestLen, 1.6f)
        val headPart = organicSegment(
            head, 0f, headSize * 2.15f,
            headSize * 1.05f, headSize * 1.25f, headSize * 0.90f, headSize * 1.10f,
            cragAmt = 0.22f, padXZ = 3.2f, padY = 5.0f,
        )
        // Heavy overhanging stone brow ridge above the eyes
        addCorbeledLedge(headPart, topY = headSize * 1.55f, cx = 0f, cz = headSize * 0.95f, rx = headSize * 1.12f, rz = headSize * 0.72f, depth = 1.7f, mat = Material.STONE)
        // Two curved crown horns framing the top head altar
        for (side in -1..1 step 2) {
            addSpire(headPart, cx = side * headSize * 0.85f, baseY = headSize * 1.75f, cz = -0.8f, r = 1.5f, h = 5.0f, leanX = side * 0.38f, leanZ = -0.30f)
        }
        // Flat bronze-ringed sanctum platform on the crown of the head + glowing crimson Weak Point!
        val crownY = headSize * 2.15f
        addCorbeledLedge(headPart, topY = crownY, cx = 0f, cz = 0f, rx = headSize * 0.88f, rz = headSize * 0.92f, depth = 1.85f)
        paintTopCore(headPart, crownY + 0.12f, radius = 1.65f)
        weakPointLocal.set(0f, crownY + 0.8f, 0f)

        // Recessed menacing red eyes spaced cleanly apart beneath the overhanging brow
        val eyeY = ((headSize * 1.12f - headPart.origin.y) / cell).toInt().coerceIn(2, headPart.sy - 3)
        val leftEyeX = (headPart.sx / 2 - 3).coerceAtLeast(1)
        val rightEyeX = (headPart.sx / 2 + 2).coerceAtMost(headPart.sx - 2)
        paintSurface(headPart, leftEyeX, eyeY, front = true, radius = 0, material = Material.EYE)
        paintSurface(headPart, rightEyeX, eyeY, front = true, radius = 0, material = Material.EYE)
        recordEyeLocal(headPart, leftEyeX, eyeY, eyeLocal[0])
        recordEyeLocal(headPart, rightEyeX, eyeY, eyeLocal[1])

        // 5. Limbs: hulking craggy stone limbs with ASYMMETRIC corbeled spiral stepping ledges (no rings!)
        val legHalf = hipHalf * 0.44f
        for (side in 0..1) {
            val sign = if (side == 0) 1f else -1f

            // Upper arm + outer shoulder/elbow rocky buttress
            upperArm[side] = bone(chest, sign * (shoulderHalf + armHalf * 0.65f), chestLen - armHalf * 0.8f, 0f)
            val uaPart = organicSegment(
                upperArm[side], 0f, -upperArmLen,
                armHalf * 1.15f, armHalf * 1.15f, armHalf * 0.92f, armHalf * 0.92f,
                cragAmt = 0.25f, padXZ = 2.9f, padY = 1.0f,
            )
            addCorbeledLedge(uaPart, topY = -upperArmLen * 0.48f, cx = sign * armHalf * 0.85f, cz = -0.5f, rx = armHalf * 0.95f, rz = armHalf * 1.05f, depth = 2.9f)
            addSpire(uaPart, cx = sign * armHalf * 0.95f, baseY = -upperArmLen * 0.35f, cz = -0.65f, r = 1.6f, h = 3.7f, leanX = sign * 0.65f)

            // Massive armored forearm gauntlet + outer bracer stone shelf
            forearm[side] = bone(upperArm[side], 0f, -upperArmLen, 0f)
            val faPart = organicSegment(
                forearm[side], 0f, -forearmLen,
                armHalf * 0.95f, armHalf * 0.95f, armHalf * 1.45f, armHalf * 1.35f,
                cragAmt = 0.26f, padXZ = 3.2f, padY = 1.3f,
            )
            addCorbeledLedge(faPart, topY = -forearmLen * 0.38f, cx = sign * armHalf * 0.95f, cz = 0.8f, rx = armHalf * 1.05f, rz = armHalf * 1.15f, depth = 3.2f)
            addCorbeledLedge(faPart, topY = -forearmLen * 0.76f, cx = sign * armHalf * 0.85f, cz = -1.0f, rx = armHalf * 1.15f, rz = armHalf * 1.15f, depth = 3.2f)

            // Thigh: 3 asymmetric corbeled stone ledges spiraling from outer knee -> outer thigh -> rear hip!
            thigh[side] = bone(pelvis, sign * (hipHalf - legHalf * 0.85f), -hipOffsetY, 0f)
            val thighPart = organicSegment(
                thigh[side], 0f, -thighLen,
                legHalf * 1.12f, legHalf * 1.12f, legHalf * 0.92f, legHalf * 0.92f,
                cragAmt = 0.25f, padXZ = 3.7f, padY = 0.8f,
            )
            addCorbeledLedge(thighPart, topY = -thighLen * 0.74f, cx = sign * legHalf * 0.95f, cz = legHalf * 0.65f, rx = legHalf * 1.05f, rz = legHalf * 1.05f, depth = 3.2f)
            addCorbeledLedge(thighPart, topY = -thighLen * 0.46f, cx = sign * legHalf * 1.05f, cz = -legHalf * 0.55f, rx = legHalf * 1.05f, rz = legHalf * 1.10f, depth = 3.3f)
            addCorbeledLedge(thighPart, topY = -thighLen * 0.18f, cx = sign * legHalf * 0.35f, cz = -legHalf * 1.15f, rx = legHalf * 1.25f, rz = legHalf * 1.05f, depth = 3.2f)
            addSpire(thighPart, cx = sign * legHalf * 0.95f, baseY = -thighLen * 0.45f, cz = 0.8f, r = 1.7f, h = 3.4f, leanX = sign * 0.55f)

            // Shin: 4 asymmetric corbeled stepping buttresses spiraling naturally up calf -> outer shin -> knee greave!
            shin[side] = bone(thigh[side], 0f, -thighLen, 0f)
            val shinPart = organicSegment(
                shin[side], 0f, -shinLen,
                legHalf * 0.92f, legHalf * 0.92f, legHalf * 1.14f, legHalf * 1.20f,
                cragAmt = 0.26f, padXZ = 4.0f, padY = 0.8f,
            )
            addCorbeledLedge(shinPart, topY = -shinLen * 0.78f, cx = 0f, cz = -legHalf * 1.15f, rx = legHalf * 1.25f, rz = legHalf * 1.05f, depth = 2.9f)
            addCorbeledLedge(shinPart, topY = -shinLen * 0.52f, cx = sign * legHalf * 1.05f, cz = -legHalf * 0.35f, rx = legHalf * 1.05f, rz = legHalf * 1.15f, depth = 3.2f)
            addCorbeledLedge(shinPart, topY = -shinLen * 0.26f, cx = sign * legHalf * 0.95f, cz = legHalf * 0.75f, rx = legHalf * 1.05f, rz = legHalf * 1.15f, depth = 3.2f)
            addCorbeledLedge(shinPart, topY = -shinLen * 0.02f, cx = sign * legHalf * 0.25f, cz = legHalf * 1.15f, rx = legHalf * 1.25f, rz = legHalf * 1.05f, depth = 3.2f)
            // Jagged stone knee crest
            addSpire(shinPart, cx = 0f, baseY = -1.8f, cz = legHalf * 1.1f, r = 1.8f, h = 3.4f, leanZ = 0.55f)

            // Foot: wide rocky claws + rear heel entry step (jumpable right off the desert floor!)
            foot[side] = bone(shin[side], 0f, -shinLen, 0f)
            val footPart = organicSegment(
                foot[side], 0f, -footHeight,
                legHalf * 1.28f, legHalf * 1.95f, legHalf * 1.46f, legHalf * 2.20f,
                centerZ = legHalf * 0.85f, cragAmt = 0.22f, padXZ = 2.6f, padY = 0.5f,
            )
            // Flat stone/bronze heel step at the back of the ankle (~2.2m off ground -> entry point up the calf!)
            addCorbeledLedge(footPart, topY = -footHeight * 0.34f, cx = 0f, cz = -legHalf * 0.95f, rx = legHalf * 1.35f, rz = legHalf * 1.25f, depth = 2.1f)
        }

        skeleton = Skeleton(bones)
        val startX = Terrain.valleyCenterX(0f)
        position.set(startX, Terrain.height(startX, 0f), 0f)
        update(0f)
    }

    val pelvisWorld: Matrix4 get() = bones[pelvis].world

    fun eyeWorldPos(index: Int, out: Vector3): Vector3 =
        out.set(eyeLocal[index]).mul(bones[head].world)

    fun weakPointWorldPos(out: Vector3): Vector3 =
        out.set(weakPointLocal).mul(bones[head].world)

    fun headForward(out: Vector3): Vector3 =
        out.set(0f, 0f, 1f).rot(bones[head].world).nor()

    private val queryLocal = Vector3()
    private val tmpHit = SurfaceHit()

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

    fun update(dt: Float) {
        time += dt
        justStepped = false
        if (stepAge < 10f) stepAge += dt
        for (i in 0 until MAX_HITS) {
            if (hitAge[i] < 10f) hitAge[i] += dt
        }

        if (walking) phase += dt * cadence
        val s = sin(phase)
        val c = cos(phase)
        val step = if (walking) 1f else 0f

        for (side in 0..1) {
            val sign = if (side == 0) 1f else -1f
            val leg = -sign * s * stride * step
            val knee = 0.08f + max(0f, sign * c) * 0.62f * step
            bones[thigh[side]].rotation.setEulerAnglesRad(0f, leg, 0f)
            bones[shin[side]].rotation.setEulerAnglesRad(0f, knee, 0f)
            bones[foot[side]].rotation.setEulerAnglesRad(0f, -(leg + knee), 0f)
            bones[upperArm[side]].rotation.setEulerAnglesRad(0f, sign * s * 0.22f * step, sign * 0.10f)
            bones[forearm[side]].rotation.setEulerAnglesRad(0f, -0.32f - max(0f, -sign * s) * 0.16f * step, 0f)
        }
        bones[pelvis].offset.y = pelvisHeight + legLength * (cos(stride * s * step) - 1f)
        bones[pelvis].rotation.setEulerAnglesRad(0.05f * s * step, 0f, 0.03f * s * step)
        bones[spine].rotation.setEulerAnglesRad(-0.035f * s * step, 0.10f, 0f) // slight monumental hunch
        bones[chest].rotation.setEulerAnglesRad(-0.025f * s * step, 0.06f, 0f)
        bones[head].rotation.setEulerAnglesRad(0.28f * sin(time * 0.19f), 0.06f + 0.04f * sin(time * 0.27f), 0f)

        if (walking) {
            val speed = legLength * stride * abs(c) * cadence * cos(stride * s)
            val targetX = Terrain.valleyCenterX(position.z + 55f)
            val steer = MathUtils.clamp((targetX - position.x) * 0.003f, -0.12f, 0.12f)
            val targetHeading = steer * 2.0f
            val headingErr = targetHeading - heading
            heading += dt * (MathUtils.clamp(headingErr * 0.30f, -0.14f, 0.14f) + 0.02f * sin(time * 0.06f))
            position.x += sin(heading) * speed * dt
            position.z += cos(heading) * speed * dt
        }
        position.y = Terrain.height(position.x, position.z)
        root.setToTranslation(position).rotateRad(Vector3.Y, heading)
        skeleton.update(root)

        // Detect heavy footfalls right as each swinging knee locks straight into ground contact.
        if (walking && dt > 0f) {
            if (prevCos > 0f && c <= 0f) {
                triggerStepPulse(0)
            } else if (prevCos < 0f && c >= 0f) {
                triggerStepPulse(1)
            }
        }
        prevCos = c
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
    }

    private fun bone(parent: Int, x: Float, y: Float, z: Float): Int {
        bones += Bone(parent, Vector3(x, y, z))
        return bones.size - 1
    }

    /**
     * Sculpts an organic craggy boulder-like segment along bone Y with sinusoidal rock bulges,
     * extra padding for jutting protuberances/terraces, and weathered cavities.
     */
    private fun organicSegment(
        bone: Int, y0: Float, y1: Float,
        hx0: Float, hz0: Float, hx1: Float, hz1: Float,
        centerZ: Float = 0f,
        cragAmt: Float = 0.25f,
        padXZ: Float = 1.5f,
        padY: Float = 0.5f,
    ): VoxelPart {
        val hx = max(hx0, hx1) + padXZ
        val hz = max(hz0, hz1) + padXZ
        val low = min(y0, y1) - padY * 0.3f
        val high = max(y0, y1) + padY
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

            // Organic sculpted bulges & crags breaking up any flat cylindrical/boxy silhouette.
            val ang = kotlin.math.atan2(p.z - centerZ, p.x)
            val crag = 1f +
                cragAmt * sin(ang * 3f + p.y * 0.48f + phaseShift) +
                (cragAmt * 0.65f) * cos(ang * 5f - p.y * 0.72f + phaseShift * 1.7f) +
                (cragAmt * 0.45f) * sin(p.y * 1.15f + p.x * 0.4f)
            val rx = MathUtils.lerp(hx0, hx1, t) * crag
            val rz = MathUtils.lerp(hz0, hz1, t) * crag

            val dx = p.x / rx
            val dz = (p.z - centerZ) / rz
            val r2 = dx * dx + dz * dz
            if (r2 > 1.0f) continue
            if (r2 > 0.72f && rnd.nextFloat() < 0.08f) continue

            val toEnd = min(t, 1f - t) * length
            part[x, y, z] = if (toEnd < cell * 0.85f && rnd.nextFloat() < 0.45f) Material.BRONZE else Material.STONE
        }
        parts += part
        return part
    }

    /**
     * Carves an organic asymmetric cliff-like corbeled ledge jutting from one side of a limb/torso:
     * flat bronze-capped walkable platform on top, tapering inward into stone underneath like a natural
     * rock buttress (zero floating rings or pancakes!).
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
            val taper = 0.28f + 0.72f * (hFrac * (2f - hFrac))
            val curCx = cx * taper
            val curCz = cz * taper
            val curRx = max(rx * taper, cell)
            val curRz = max(rz * taper, cell)
            val dx = (p.x - curCx) / curRx
            val dz = (p.z - curCz) / curRz
            if (dx * dx + dz * dz > 1.0f) continue
            val isTopLayer = p.y > topY - cell * 1.05f
            part[x, yIdx, z] = if (isTopLayer) mat else Material.STONE
        }
    }

    /** Adds an organic leaning rocky crag, horn, or dorsal citadel spire to a bone part. */
    private fun addSpire(
        part: VoxelPart,
        cx: Float, baseY: Float, cz: Float,
        r: Float, h: Float,
        leanX: Float = 0f, leanZ: Float = 0f,
    ) {
        val p = Vector3()
        for (z in 0 until part.sz) for (yIdx in 0 until part.sy) for (x in 0 until part.sx) {
            part.center(x, yIdx, z, p)
            val dy = p.y - baseY
            if (dy < 0f || dy > h) continue
            val t = dy / h
            val curR = r * (1f - t * 0.82f)
            val scx = cx + leanX * dy
            val scz = cz + leanZ * dy
            val dx = p.x - scx
            val dz = p.z - scz
            if (dx * dx + dz * dz <= curR * curR) {
                part[x, yIdx, z] = Material.STONE
            }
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
        out.z += part.cell * 0.75f
    }
}

private fun RandomXS128.range(from: Float, to: Float) = from + nextFloat() * (to - from)
