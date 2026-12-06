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
    val cell = 0.72f
    val skeleton: Skeleton
    val parts = mutableListOf<VoxelPart>()
    val position = Vector3()
    var heading = 0f
    var walking = true

    private val rnd = RandomXS128(seed)
    private val root = Matrix4()
    private val legLength: Float
    private val pelvisHeight: Float
    private val cadence = rnd.range(0.46f, 0.58f) // heavy, monumental gait
    private val stride = rnd.range(0.22f, 0.28f)
    private var phase = 0f
    private var time = 0f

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
        // Massive ~48m tall proportions (~30x the player's height!)
        val thighLen = rnd.range(9.5f, 11.5f)
        val shinLen = rnd.range(9.5f, 11.5f)
        val footHeight = 2.8f
        val hipHalf = rnd.range(5.4f, 6.8f)
        val spineLen = rnd.range(6.2f, 7.6f)
        val chestLen = rnd.range(8.8f, 10.6f)
        val shoulderHalf = rnd.range(9.5f, 11.8f)
        val armHalf = rnd.range(2.5f, 3.2f)
        val upperArmLen = rnd.range(10.5f, 12.8f)
        val forearmLen = rnd.range(11.0f, 13.2f)
        val headSize = rnd.range(3.0f, 3.8f)

        legLength = thighLen + shinLen
        val hipOffsetY = 1.4f
        pelvisHeight = legLength + footHeight + hipOffsetY

        // 1. Pelvis: broad flared stone hip-fortress with wrap-around bronze platform balcony
        pelvis = bone(-1, 0f, pelvisHeight, 0f)
        val pelvisPart = organicSegment(
            pelvis, -2.6f, 2.2f,
            hipHalf * 1.15f, 4.4f, hipHalf * 1.05f, 4.6f,
            cragAmt = 0.24f, padXZ = 2.4f, padY = 0.5f,
        )
        // Walkable hip terrace shelf wrapping the back & sides so you can jump from thighs onto pelvis
        addTerrace(pelvisPart, y = -0.6f, x0 = -hipHalf * 1.15f, x1 = hipHalf * 1.15f, z0 = -5.6f, z1 = -2.2f, thickness = 1.1f)
        addTerrace(pelvisPart, y = 1.5f, x0 = -hipHalf * 1.25f, x1 = hipHalf * 1.25f, z0 = -5.4f, z1 = 4.6f, thickness = 1.0f)

        // 2. Spine: narrow waist flanked by stepped dorsal vertebrae & jutting climb terraces
        spine = bone(pelvis, 0f, 2.2f, 0f)
        val spinePart = organicSegment(
            spine, 0f, spineLen,
            hipHalf * 0.85f, 3.8f, shoulderHalf * 0.82f, 4.8f,
            cragAmt = 0.26f, padXZ = 2.6f, padY = 0.5f,
        )
        // Stepping-stone terraces ascending the back & sides of the spine (~2.4m vertical spacing -> easily jumpable!)
        addTerrace(spinePart, y = spineLen * 0.30f, x0 = -5.8f, x1 = 5.8f, z0 = -5.8f, z1 = -2.6f, thickness = 1.0f)
        addTerrace(spinePart, y = spineLen * 0.65f, x0 = -6.8f, x1 = 6.8f, z0 = -6.2f, z1 = -2.8f, thickness = 1.0f)
        // Jutting dorsal stone fins along the spine
        addSpire(spinePart, cx = 0f, baseY = spineLen * 0.25f, cz = -4.6f, r = 1.4f, h = 2.8f, leanZ = -0.55f)
        addSpire(spinePart, cx = 0f, baseY = spineLen * 0.62f, cz = -5.0f, r = 1.5f, h = 3.2f, leanZ = -0.55f)

        // 3. Chest: gigantic hunched stone citadel with huge shoulder pauldrons, horn spires & flat upper decks
        chest = bone(spine, 0f, spineLen, 0f)
        val chestPart = organicSegment(
            chest, 0f, chestLen,
            shoulderHalf * 0.82f, 5.2f, shoulderHalf * 1.05f, 5.8f,
            cragAmt = 0.28f, padXZ = 3.2f, padY = 4.8f,
        )
        // Stepped back terraces leading right up onto the broad shoulder battlements
        addTerrace(chestPart, y = chestLen * 0.26f, x0 = -7.2f, x1 = 7.2f, z0 = -7.0f, z1 = -3.8f, thickness = 1.1f)
        addTerrace(chestPart, y = chestLen * 0.56f, x0 = -8.6f, x1 = 8.6f, z0 = -7.2f, z1 = -3.8f, thickness = 1.1f)
        addTerrace(chestPart, y = chestLen * 0.88f, x0 = -shoulderHalf * 1.08f, x1 = shoulderHalf * 1.08f, z0 = -6.2f, z1 = 5.2f, thickness = 1.2f)
        // Towering jagged stone shoulder spires/citadel horns rising organically off both shoulders
        for (side in -1..1 step 2) {
            addSpire(chestPart, cx = side * shoulderHalf * 0.88f, baseY = chestLen * 0.82f, cz = -1.2f, r = 2.4f, h = 5.2f, leanX = side * 0.35f, leanZ = -0.25f)
            addSpire(chestPart, cx = side * shoulderHalf * 0.62f, baseY = chestLen * 0.86f, cz = -3.8f, r = 1.7f, h = 3.8f, leanX = side * 0.15f, leanZ = -0.45f)
            // Jutting chest rib buttresses on the front
            addSpire(chestPart, cx = side * 3.8f, baseY = chestLen * 0.40f, cz = 4.5f, r = 1.6f, h = 3.0f, leanZ = 0.35f)
        }

        // 4. Head: horned ancient monolith helm with deep brow, glowing red eyes & top Weak-Point Sanctum!
        head = bone(chest, 0f, chestLen, 1.2f)
        val headPart = organicSegment(
            head, 0f, headSize * 2.15f,
            headSize * 1.05f, headSize * 1.25f, headSize * 0.90f, headSize * 1.10f,
            cragAmt = 0.22f, padXZ = 2.4f, padY = 3.8f,
        )
        // Heavy overhanging stone brow ridge above the eyes + cheek/jaw crags
        addTerrace(headPart, y = headSize * 1.55f, x0 = -headSize * 1.15f, x1 = headSize * 1.15f, z0 = 0.8f, z1 = headSize * 1.55f, thickness = 1.1f, mat = Material.STONE)
        // Two curved crown horns framing the top head altar
        for (side in -1..1 step 2) {
            addSpire(headPart, cx = side * headSize * 0.85f, baseY = headSize * 1.75f, cz = -0.6f, r = 1.15f, h = 3.8f, leanX = side * 0.38f, leanZ = -0.30f)
        }
        // Flat bronze-ringed sanctum platform on the crown of the head + glowing crimson Weak Point!
        val crownY = headSize * 2.15f
        addTerrace(headPart, y = crownY, x0 = -headSize * 0.88f, x1 = headSize * 0.88f, z0 = -headSize * 0.92f, z1 = headSize * 0.92f, thickness = 0.95f)
        // Paint glowing weak-point sigil right in the center of the head crown
        paintTopCore(headPart, crownY + 0.1f, radius = 1.25f)
        weakPointLocal.set(0f, crownY + 0.6f, 0f)

        // Recessed menacing red eyes beneath the overhanging brow
        val eyeY = ((headSize * 1.12f - headPart.origin.y) / cell).toInt().coerceIn(2, headPart.sy - 3)
        val leftEyeX = headPart.sx / 2 - 2
        val rightEyeX = headPart.sx / 2 + 1
        paintSurface(headPart, leftEyeX, eyeY, front = true, radius = 0, material = Material.EYE)
        paintSurface(headPart, rightEyeX, eyeY, front = true, radius = 0, material = Material.EYE)
        recordEyeLocal(headPart, leftEyeX, eyeY, eyeLocal[0])
        recordEyeLocal(headPart, rightEyeX, eyeY, eyeLocal[1])

        // 5. Limbs: hulking craggy stone arms & stepped legs with platforming terraces every ~2.3m!
        val legHalf = hipHalf * 0.44f
        for (side in 0..1) {
            val sign = if (side == 0) 1f else -1f

            // Upper arm + jutting shoulder/elbow crags
            upperArm[side] = bone(chest, sign * (shoulderHalf + armHalf * 0.65f), chestLen - armHalf * 0.8f, 0f)
            val uaPart = organicSegment(
                upperArm[side], 0f, -upperArmLen,
                armHalf * 1.15f, armHalf * 1.15f, armHalf * 0.92f, armHalf * 0.92f,
                cragAmt = 0.25f, padXZ = 2.0f, padY = 0.8f,
            )
            addTerrace(uaPart, y = -upperArmLen * 0.48f, x0 = -armHalf * 1.35f, x1 = armHalf * 1.35f, z0 = -armHalf * 1.35f, z1 = armHalf * 1.35f, thickness = 1.0f)
            addSpire(uaPart, cx = sign * armHalf * 0.9f, baseY = -upperArmLen * 0.35f, cz = -0.5f, r = 1.2f, h = 2.8f, leanX = sign * 0.65f)

            // Massive armored forearm gauntlet + flat bracer platform & knuckle spikes
            forearm[side] = bone(upperArm[side], 0f, -upperArmLen, 0f)
            val faPart = organicSegment(
                forearm[side], 0f, -forearmLen,
                armHalf * 0.95f, armHalf * 0.95f, armHalf * 1.45f, armHalf * 1.35f,
                cragAmt = 0.26f, padXZ = 2.2f, padY = 1.0f,
            )
            addTerrace(faPart, y = -forearmLen * 0.35f, x0 = -armHalf * 1.45f, x1 = armHalf * 1.45f, z0 = -armHalf * 1.45f, z1 = armHalf * 1.45f, thickness = 1.1f)
            addTerrace(faPart, y = -forearmLen * 0.72f, x0 = -armHalf * 1.65f, x1 = armHalf * 1.65f, z0 = -armHalf * 1.60f, z1 = armHalf * 1.60f, thickness = 1.2f)

            // Thigh: spiral jutting bronze-stone ledges ascending from knee to pelvis
            thigh[side] = bone(pelvis, sign * (hipHalf - legHalf * 0.85f), -hipOffsetY, 0f)
            val thighPart = organicSegment(
                thigh[side], 0f, -thighLen,
                legHalf * 1.12f, legHalf * 1.12f, legHalf * 0.92f, legHalf * 0.92f,
                cragAmt = 0.25f, padXZ = 2.2f, padY = 0.5f,
            )
            // Ascending spiral steps on the thigh (~2.5m vertical steps)
            addTerrace(thighPart, y = -thighLen * 0.78f, x0 = -legHalf * 1.55f, x1 = legHalf * 1.55f, z0 = -legHalf * 1.45f, z1 = legHalf * 1.55f, thickness = 1.1f)
            addTerrace(thighPart, y = -thighLen * 0.50f, x0 = -legHalf * 1.55f, x1 = legHalf * 1.55f, z0 = -legHalf * 1.65f, z1 = legHalf * 1.25f, thickness = 1.1f)
            addTerrace(thighPart, y = -thighLen * 0.22f, x0 = -legHalf * 1.65f, x1 = legHalf * 1.65f, z0 = -legHalf * 1.75f, z1 = legHalf * 1.15f, thickness = 1.1f)
            addSpire(thighPart, cx = sign * legHalf * 0.95f, baseY = -thighLen * 0.45f, cz = 0.4f, r = 1.3f, h = 2.6f, leanX = sign * 0.55f)

            // Shin: jutting calf & knee terraces allowing the player to jump straight up from the foot!
            shin[side] = bone(thigh[side], 0f, -thighLen, 0f)
            val shinPart = organicSegment(
                shin[side], 0f, -shinLen,
                legHalf * 0.92f, legHalf * 0.92f, legHalf * 1.15f, legHalf * 1.22f,
                cragAmt = 0.26f, padXZ = 2.4f, padY = 0.5f,
            )
            // 4 staggered walkable terraces climbing up the shin (~2.4m vertical spacing!)
            addTerrace(shinPart, y = -shinLen * 0.80f, x0 = -legHalf * 1.65f, x1 = legHalf * 1.65f, z0 = -legHalf * 1.75f, z1 = legHalf * 1.55f, thickness = 1.0f)
            addTerrace(shinPart, y = -shinLen * 0.54f, x0 = -legHalf * 1.65f, x1 = legHalf * 1.65f, z0 = -legHalf * 1.55f, z1 = legHalf * 1.65f, thickness = 1.0f)
            addTerrace(shinPart, y = -shinLen * 0.28f, x0 = -legHalf * 1.65f, x1 = legHalf * 1.65f, z0 = -legHalf * 1.65f, z1 = legHalf * 1.65f, thickness = 1.0f)
            addTerrace(shinPart, y = -shinLen * 0.04f, x0 = -legHalf * 1.55f, x1 = legHalf * 1.55f, z0 = -legHalf * 1.55f, z1 = legHalf * 1.75f, thickness = 1.1f)
            // Jagged stone knee spur
            addSpire(shinPart, cx = 0f, baseY = -1.2f, cz = legHalf * 1.05f, r = 1.35f, h = 2.6f, leanZ = 0.55f)

            // Foot: wide splayed rocky foot + low bronze heel & toe stepping terraces (jumpable right off the ground!)
            foot[side] = bone(shin[side], 0f, -shinLen, 0f)
            val footPart = organicSegment(
                foot[side], 0f, -footHeight,
                legHalf * 1.30f, legHalf * 2.0f, legHalf * 1.48f, legHalf * 2.25f,
                centerZ = legHalf * 0.85f, cragAmt = 0.22f, padXZ = 1.8f, padY = 0.4f,
            )
            // Broad flat ankle/heel entry terrace (~1.8m off ground -> easy first jump from the valley floor!)
            addTerrace(footPart, y = -footHeight * 0.35f, x0 = -legHalf * 1.65f, x1 = legHalf * 1.65f, z0 = -legHalf * 1.85f, z1 = legHalf * 3.1f, thickness = 1.0f)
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
            part[x, y, z] = if (toEnd < cell * 1.3f) Material.BRONZE else Material.STONE
        }
        parts += part
        return part
    }

    /** Carves a flat, clearly readable walkable ancient bronze-trimmed stone terrace ledge. */
    private fun addTerrace(
        part: VoxelPart,
        y: Float,
        x0: Float, x1: Float,
        z0: Float, z1: Float,
        thickness: Float,
        mat: Int = Material.BRONZE,
    ) {
        val p = Vector3()
        val yMin = y - thickness
        val cx = 0.5f * (x0 + x1)
        val cz = 0.5f * (z0 + z1)
        val rx = max(0.5f * (x1 - x0), cell)
        val rz = max(0.5f * (z1 - z0), cell)

        for (z in 0 until part.sz) for (yIdx in 0 until part.sy) for (x in 0 until part.sx) {
            part.center(x, yIdx, z, p)
            if (p.y < yMin || p.y > y) continue
            val dx = (p.x - cx) / rx
            val dz = (p.z - cz) / rz
            // Rounded elliptical-chamfered terrace edge so platforms feel carved and organic, not rectangular slabs
            if (dx * dx + dz * dz > 1.05f) continue
            val isTopLayer = p.y > y - cell * 1.15f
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
