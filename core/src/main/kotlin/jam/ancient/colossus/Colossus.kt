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
 * A walking giant built from voxel parts. Every bone's rest frame is aligned with the root:
 * +Y up, +Z forward, +X to the colossus' left. Limbs hang along -Y from their joint.
 */
class Colossus(seed: Long) {
    val cell = 0.5f
    val skeleton: Skeleton
    val parts = mutableListOf<VoxelPart>()
    val position = Vector3()
    var heading = 0f
    var walking = true

    private val rnd = RandomXS128(seed)
    private val root = Matrix4()
    private val legLength: Float
    private val pelvisHeight: Float
    private val cadence = rnd.range(0.7f, 1.0f)
    private val stride = rnd.range(0.26f, 0.36f)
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

    init {
        val thighLen = rnd.range(4.5f, 6.5f)
        val shinLen = rnd.range(4.5f, 6.5f)
        val footHeight = 1.5f
        val hipHalf = rnd.range(2.5f, 3.8f)
        val spineLen = rnd.range(3f, 4.5f)
        val chestLen = rnd.range(4.5f, 6f)
        val shoulderHalf = rnd.range(4.5f, 6.5f)
        val armHalf = rnd.range(1.3f, 1.8f)
        val upperArmLen = rnd.range(5f, 7.5f)
        val forearmLen = rnd.range(5f, 7.5f)
        val headSize = rnd.range(1.4f, 2.2f)
        legLength = thighLen + shinLen
        val hipOffsetY = 0.8f
        pelvisHeight = legLength + footHeight + hipOffsetY

        pelvis = bone(-1, 0f, pelvisHeight, 0f)
        segment(pelvis, -1.5f, 1.2f, hipHalf, 2.2f, hipHalf, 2.2f)

        spine = bone(pelvis, 0f, 1.2f, 0f)
        segment(spine, 0f, spineLen, hipHalf * 0.75f, 1.8f, shoulderHalf * 0.75f, 2.6f)

        chest = bone(spine, 0f, spineLen, 0f)
        val chestPart = segment(chest, 0f, chestLen, shoulderHalf * 0.8f, 2.8f, shoulderHalf, 3.2f)
        core(chestPart, chestPart.sx / 2, chestPart.sy / 2, front = true, radius = 1)
        core(chestPart, chestPart.sx / 2, chestPart.sy * 2 / 3, front = false, radius = 1)

        head = bone(chest, 0f, chestLen, 0.6f)
        val headPart = segment(head, 0f, headSize * 2.2f, headSize, headSize * 1.1f, headSize * 0.8f, headSize)
        val eyeY = headPart.sy * 3 / 5
        val leftEyeX = headPart.sx / 2 - 2
        val rightEyeX = headPart.sx / 2 + 1
        paintSurface(headPart, leftEyeX, eyeY, front = true, radius = 0, material = Material.EYE)
        paintSurface(headPart, rightEyeX, eyeY, front = true, radius = 0, material = Material.EYE)
        // Record exact front-surface local coordinates of both eyes for volumetric red eye-glare halos.
        recordEyeLocal(headPart, leftEyeX, eyeY, eyeLocal[0])
        recordEyeLocal(headPart, rightEyeX, eyeY, eyeLocal[1])

        val legHalf = hipHalf * 0.42f
        for (side in 0..1) {
            val sign = if (side == 0) 1f else -1f
            upperArm[side] = bone(chest, sign * (shoulderHalf + armHalf * 0.8f), chestLen - armHalf, 0f)
            segment(upperArm[side], 0f, -upperArmLen, armHalf, armHalf, armHalf * 0.8f, armHalf * 0.8f)
            forearm[side] = bone(upperArm[side], 0f, -upperArmLen, 0f)
            segment(forearm[side], 0f, -forearmLen, armHalf * 0.85f, armHalf * 0.85f, armHalf * 1.2f, armHalf * 1.1f)

            thigh[side] = bone(pelvis, sign * (hipHalf - legHalf * 0.9f), -0.8f, 0f)
            segment(thigh[side], 0f, -thighLen, legHalf, legHalf, legHalf * 0.8f, legHalf * 0.8f)
            shin[side] = bone(thigh[side], 0f, -thighLen, 0f)
            segment(shin[side], 0f, -shinLen, legHalf * 0.75f, legHalf * 0.75f, legHalf * 0.95f, legHalf)
            foot[side] = bone(shin[side], 0f, -shinLen, 0f)
            segment(foot[side], 0f, -footHeight, legHalf, legHalf * 1.8f, legHalf * 1.1f, legHalf * 2f, centerZ = legHalf)
        }

        skeleton = Skeleton(bones)
        position.set(Terrain.valleyCenterX(0f), Terrain.height(Terrain.valleyCenterX(0f), 0f), 0f)
        update(0f)
    }

    val pelvisWorld: Matrix4 get() = bones[pelvis].world

    fun eyeWorldPos(index: Int, out: Vector3): Vector3 =
        out.set(eyeLocal[index]).mul(bones[head].world)

    fun headForward(out: Vector3): Vector3 =
        out.set(0f, 0f, 1f).rot(bones[head].world).nor()

    private val queryLocal = Vector3()
    private val tmpHit = SurfaceHit()

    /**
     * Queries all voxel parts for the closest surface to [worldPos] within [maxDist].
     * [preferredBone] gets a small hysteresis bonus so climbing across joints doesn't jitter.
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
                // Transform normal by upper 3x3 of rigid bone.world (no translation).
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
            val knee = 0.08f + max(0f, sign * c) * 0.75f * step
            bones[thigh[side]].rotation.setEulerAnglesRad(0f, leg, 0f)
            bones[shin[side]].rotation.setEulerAnglesRad(0f, knee, 0f)
            bones[foot[side]].rotation.setEulerAnglesRad(0f, -(leg + knee), 0f)
            bones[upperArm[side]].rotation.setEulerAnglesRad(0f, sign * s * 0.28f * step, sign * 0.08f)
            bones[forearm[side]].rotation.setEulerAnglesRad(0f, -0.35f - max(0f, -sign * s) * 0.2f * step, 0f)
        }
        bones[pelvis].offset.y = pelvisHeight + legLength * (cos(stride * s * step) - 1f)
        bones[pelvis].rotation.setEulerAnglesRad(0.06f * s * step, 0f, 0.035f * s * step)
        bones[spine].rotation.setEulerAnglesRad(-0.04f * s * step, 0.08f, 0f)
        bones[chest].rotation.setEulerAnglesRad(-0.03f * s * step, 0.04f, 0f)
        bones[head].rotation.setEulerAnglesRad(0.35f * sin(time * 0.23f), 0.05f + 0.05f * sin(time * 0.31f), 0f)

        if (walking) {
            // Matches the stance foot: the hip moves at legLength * d/dt sin(leg angle).
            val speed = legLength * stride * abs(c) * cadence * cos(stride * s)
            // Gently follow the meandering valley floor so the giant patrols the misty canyon.
            val targetX = Terrain.valleyCenterX(position.z + 35f)
            val steer = MathUtils.clamp((targetX - position.x) * 0.004f, -0.14f, 0.14f)
            val targetHeading = steer * 2.2f
            val headingErr = targetHeading - heading
            heading += dt * (MathUtils.clamp(headingErr * 0.35f, -0.18f, 0.18f) + 0.03f * sin(time * 0.08f))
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

    /** Fills a tapered box running along the bone's Y axis from [y0] to [y1], half sizes lerped between the ends. */
    private fun segment(
        bone: Int, y0: Float, y1: Float,
        hx0: Float, hz0: Float, hx1: Float, hz1: Float,
        centerZ: Float = 0f,
    ): VoxelPart {
        val hx = max(hx0, hx1)
        val hz = max(hz0, hz1)
        val low = min(y0, y1)
        val length = abs(y1 - y0)
        val sx = ceil(2 * hx / cell).toInt()
        val sy = ceil(length / cell).toInt()
        val sz = ceil(2 * hz / cell).toInt()
        val part = VoxelPart(bone, Vector3(-sx * cell / 2, low, centerZ - sz * cell / 2), cell, sx, sy, sz)
        val p = Vector3()
        for (z in 0 until sz) for (y in 0 until sy) for (x in 0 until sx) {
            part.center(x, y, z, p)
            val t = MathUtils.clamp((p.y - y0) / (y1 - y0), 0f, 1f)
            val dx = abs(p.x) / MathUtils.lerp(hx0, hx1, t)
            val dz = abs(p.z - centerZ) / MathUtils.lerp(hz0, hz1, t)
            if (dx > 1f || dz > 1f || dx * dx + dz * dz > 1.7f) continue
            if (max(dx, dz) > 0.7f && rnd.nextFloat() < 0.05f) continue
            val toEnd = min(t, 1f - t) * length
            part[x, y, z] = if (toEnd < cell * 1.5f) Material.BRONZE else Material.STONE
        }
        parts += part
        return part
    }

    /** Paints a square of glowing core blocks on the front or back surface around column [cx], row [cy]. */
    private fun core(part: VoxelPart, cx: Int, cy: Int, front: Boolean, radius: Int) {
        paintSurface(part, cx, cy, front, radius, Material.CORE)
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
        out.z += part.cell * 0.65f
    }
}

private fun RandomXS128.range(from: Float, to: Float) = from + nextFloat() * (to - from)
