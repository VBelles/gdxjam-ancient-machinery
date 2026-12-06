package jam.ancient.player

import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import jam.ancient.colossus.Colossus
import jam.ancient.colossus.Material
import jam.ancient.colossus.SurfaceHit
import jam.ancient.world.Terrain
import jam.ancient.world.WorldProps
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class PlayerState {
    FREE,
    STANDING,
}

class PlayerInput {
    var moveX = 0f
    var moveY = 0f
    var jumpJustPressed = false
    var jumpHeld = false
    var sprintHeld = false
}

/**
 * Third-person platforming controller: runs & sprints across the desert valley, jumps onto
 * boulders and ancient ruins, and platforms up the walking colossus' bone-space terraces
 * all the way to the head weak point.
 *
 * [position] is always the player's body center.
 */
class Player {
    var state = PlayerState.FREE
        private set
    val position = Vector3(0f, HALF_HEIGHT, 42f)
    val velocity = Vector3()
    var onGround = true
        private set
    var airTime = 0f
        private set
    var sprinting = false
        private set
    var nearWeakPoint = false
        private set

    var attachedBone = -1
        private set
    var surfaceMaterial = Material.EMPTY
        private set
    val localPos = Vector3()
    val localNormal = Vector3(0f, 1f, 0f)
    val worldNormal = Vector3(0f, 1f, 0f)

    var facingYaw = MathUtils.PI
        private set
    var animPhase = 0f
        private set
    var moveRatio = 0f
        private set

    private var coyoteTimer = 0f
    private var jumpBuffer = 0f

    // Reusable scratch vectors
    private val camFwd = Vector3()
    private val camRight = Vector3()
    private val wishDir = Vector3()
    private val boneVel = Vector3()
    private val relVel = Vector3()
    private val queryPos = Vector3()
    private val propNormal = Vector3()
    private val weakPos = Vector3()
    private val hit = SurfaceHit()
    private val topHit = SurfaceHit()
    private val wallHit = SurfaceHit()

    fun resetInFrontOf(colossus: Colossus) {
        state = PlayerState.FREE
        attachedBone = -1
        surfaceMaterial = Material.EMPTY
        velocity.setZero()
        onGround = true
        airTime = 0f
        sprinting = false
        nearWeakPoint = false
        coyoteTimer = 0f
        jumpBuffer = 0f
        val sinH = MathUtils.sin(colossus.heading)
        val cosH = MathUtils.cos(colossus.heading)
        val px = colossus.position.x + sinH * 44f + cosH * 8f
        val pz = colossus.position.z + cosH * 44f - sinH * 8f
        position.set(px, Terrain.height(px, pz) + HALF_HEIGHT, pz)
        facingYaw = atan2(colossus.position.x - position.x, colossus.position.z - position.z)
        worldNormal.set(Vector3.Y)
    }

    fun update(dt: Float, colossus: Colossus, worldProps: WorldProps, camera: Camera, input: PlayerInput) {
        if (input.jumpJustPressed) jumpBuffer = JUMP_BUFFER_TIME
        else jumpBuffer = max(0f, jumpBuffer - dt)
        coyoteTimer = max(0f, coyoteTimer - dt)
        sprinting = input.sprintHeld

        when (state) {
            PlayerState.FREE -> updateFree(dt, colossus, worldProps, camera, input)
            PlayerState.STANDING -> updateStanding(dt, colossus, camera, input)
        }

        colossus.weakPointWorldPos(weakPos)
        nearWeakPoint = position.dst2(weakPos) < 4.0f * 4.0f
    }

    private fun updateFree(dt: Float, colossus: Colossus, worldProps: WorldProps, camera: Camera, input: PlayerInput) {
        computeHorizontalWish(camera, input, wishDir)
        val topSpeed = if (input.sprintHeld) SPRINT_SPEED else RUN_SPEED
        val accel = if (onGround) GROUND_ACCEL else AIR_ACCEL
        velocity.x = approach(velocity.x, wishDir.x * topSpeed, accel * dt)
        velocity.z = approach(velocity.z, wishDir.z * topSpeed, accel * dt)

        if (wishDir.len2() > 0.01f) {
            facingYaw = lerpAngle(facingYaw, atan2(wishDir.x, wishDir.z), min(1f, 12f * dt))
        }

        val wasGrounded = onGround
        var justJumped = false
        if ((onGround || coyoteTimer > 0f) && jumpBuffer > 0f) {
            velocity.y = JUMP_SPEED
            onGround = false
            justJumped = true
            coyoteTimer = 0f
            jumpBuffer = 0f
        }

        // Variable jump height: releasing Space early allows crisp short hops onto close ledges.
        if (!input.jumpHeld && velocity.y > 5.5f) {
            velocity.y -= GRAVITY * 1.15f * dt
        }

        velocity.y -= GRAVITY * dt
        position.mulAdd(velocity, dt)

        val groundY = Terrain.height(position.x, position.z) + HALF_HEIGHT
        // Snap gently to descending dune slopes when walking/sprinting so running downhill never triggers AIR/fly!
        val snapMargin = if (wasGrounded && !justJumped && velocity.y <= 0f) GROUND_SNAP else 0f
        if (position.y <= groundY + snapMargin) {
            position.y = groundY
            if (velocity.y < 0f) velocity.y = 0f
            onGround = true
            coyoteTimer = COYOTE_TIME
        } else {
            onGround = false
        }

        // 1. Solid world props (boulders, temple plinths, arches, dead tree trunks)
        val feetOffset = HALF_HEIGHT - RADIUS
        for (pass in 0..1) {
            val isFeet = pass == 0
            val yOff = if (isFeet) -feetOffset else feetOffset
            queryPos.set(position.x, position.y + yOff, position.z)
            if (worldProps.resolveSphere(queryPos, RADIUS, propNormal)) {
                position.set(queryPos.x, queryPos.y - yOff, queryPos.z)
                val vn = velocity.dot(propNormal)
                if (vn < 0f) velocity.mulAdd(propNormal, -vn)
                if (isFeet && propNormal.y > 0.52f) {
                    onGround = true
                    coyoteTimer = COYOTE_TIME
                }
            }
        }

        // 2. Colossus platforming collision + forgiving auto-mantle onto waist-high ledge lips!
        for (pass in 0..1) {
            val isFeet = pass == 0
            queryPos.set(position.x, position.y + if (isFeet) -feetOffset else feetOffset, position.z)
            if (!colossus.findClosestSurface(queryPos, RADIUS + 0.08f, -1, hit)) continue
            if (hit.distance >= RADIUS) continue

            colossus.skeleton.pointVelocity(hit.bone, hit.worldPoint, dt, boneVel)
            relVel.set(velocity).sub(boneVel)

            // Land cleanly on any top terrace or sloped stone ridge.
            if (isFeet && hit.worldNormal.y > 0.45f && relVel.dot(hit.worldNormal) <= 2.0f) {
                enterStanding(colossus, hit)
                return
            }

            // Forgiving ledge step-up / mantle: if you jump right up to a ledge lip, pop cleanly onto the top!
            if (hit.worldNormal.y <= 0.45f && velocity.y > -5.5f && wishDir.len2() > 0.02f) {
                val probeX = hit.worldPoint.x - hit.worldNormal.x * 0.45f
                val probeZ = hit.worldPoint.z - hit.worldNormal.z * 0.45f
                val probeY = position.y + 0.55f
                queryPos.set(probeX, probeY, probeZ)
                if (colossus.findClosestSurface(queryPos, 1.15f, hit.bone, topHit) &&
                    topHit.worldNormal.y > 0.62f &&
                    topHit.worldPoint.y >= position.y - HALF_HEIGHT + 0.1f &&
                    topHit.worldPoint.y <= position.y + 0.45f
                ) {
                    enterStanding(colossus, topHit)
                    return
                }
            }

            val pen = RADIUS - hit.distance
            position.mulAdd(hit.worldNormal, pen)
            val vn = relVel.dot(hit.worldNormal)
            if (vn < 0f) {
                velocity.mulAdd(hit.worldNormal, -vn)
            }
            val groundFloor = Terrain.height(position.x, position.z) + HALF_HEIGHT
            if (position.y < groundFloor) {
                position.y = groundFloor
                onGround = true
                coyoteTimer = COYOTE_TIME
            }
        }

        airTime = if (onGround) 0f else airTime + dt
        val horizSpeed = sqrt(velocity.x * velocity.x + velocity.z * velocity.z)
        moveRatio = if (onGround || airTime < 0.12f) MathUtils.clamp(horizSpeed / RUN_SPEED, 0f, 1.4f) else 0f
        animPhase += moveRatio * dt * 10.5f
    }

    private fun updateStanding(dt: Float, colossus: Colossus, camera: Camera, input: PlayerInput) {
        val bone = colossus.skeleton.bones[attachedBone]
        position.set(localPos).mul(bone.world)
        worldNormal.set(localNormal).rot(bone.world).nor()
        colossus.skeleton.pointVelocity(attachedBone, position, dt, boneVel)

        val groundFloor = Terrain.height(position.x, position.z) + HALF_HEIGHT
        if (position.y < groundFloor) {
            position.y = groundFloor
        }

        computeHorizontalWish(camera, input, wishDir)

        // Heroic jump off the moving colossus terrace (inherits bone velocity!).
        if (jumpBuffer > 0f) {
            jumpBuffer = 0f
            val boost = if (input.sprintHeld) 6.0f else 4.2f
            velocity.set(boneVel)
            velocity.x += wishDir.x * boost
            velocity.z += wishDir.z * boost
            velocity.y = max(boneVel.y, 0f) + JUMP_SPEED
            detachToFree()
            return
        }

        // Slide off only if the limb tilts past a steep cliff angle.
        if (worldNormal.y < 0.40f) {
            velocity.set(boneVel).mulAdd(worldNormal, 2.5f)
            detachToFree()
            return
        }

        val walkSpeed = if (input.sprintHeld) STAND_SPRINT_SPEED else STAND_WALK_SPEED
        if (wishDir.len2() > 0.01f) {
            position.mulAdd(wishDir, walkSpeed * dt)
            facingYaw = lerpAngle(facingYaw, atan2(wishDir.x, wishDir.z), min(1f, 12f * dt))
        }

        // Push out of vertical colossus walls while walking along a terrace.
        if (colossus.findClosestSurface(position, RADIUS, -1, wallHit) &&
            wallHit.distance < RADIUS && wallHit.worldNormal.y < 0.45f
        ) {
            val pen = RADIUS - wallHit.distance
            position.x += wallHit.worldNormal.x * pen
            position.z += wallHit.worldNormal.z * pen
        }

        // Re-query support below feet (generous step-down/step-up across uneven rock ledges).
        queryPos.set(position.x, position.y - (HALF_HEIGHT - 0.25f), position.z)
        if (colossus.findClosestSurface(queryPos, 1.05f, attachedBone, hit) && hit.worldNormal.y > 0.42f) {
            val floor = Terrain.height(hit.worldPoint.x, hit.worldPoint.z) + HALF_HEIGHT
            position.set(hit.worldPoint.x, max(floor, hit.worldPoint.y + HALF_HEIGHT), hit.worldPoint.z)
            attachToHit(colossus, hit)
            onGround = true
            coyoteTimer = COYOTE_TIME
        } else {
            velocity.set(boneVel).mulAdd(wishDir, walkSpeed)
            coyoteTimer = COYOTE_TIME
            detachToFree()
            return
        }

        moveRatio = wishDir.len() * (if (input.sprintHeld) 1.35f else 1f)
        animPhase += moveRatio * dt * 9.5f
    }

    private fun enterStanding(colossus: Colossus, hit: SurfaceHit) {
        state = PlayerState.STANDING
        velocity.setZero()
        onGround = true
        airTime = 0f
        coyoteTimer = COYOTE_TIME
        val floor = Terrain.height(hit.worldPoint.x, hit.worldPoint.z) + HALF_HEIGHT
        position.set(hit.worldPoint.x, max(floor, hit.worldPoint.y + HALF_HEIGHT), hit.worldPoint.z)
        attachToHit(colossus, hit)
    }

    private fun attachToHit(colossus: Colossus, hit: SurfaceHit) {
        attachedBone = hit.bone
        surfaceMaterial = hit.material
        val bone = colossus.skeleton.bones[attachedBone]
        localPos.set(position).mul(bone.invWorld)
        localNormal.set(hit.localNormal).nor()
        worldNormal.set(hit.worldNormal).nor()
    }

    private fun detachToFree() {
        state = PlayerState.FREE
        attachedBone = -1
        surfaceMaterial = Material.EMPTY
        onGround = false
    }

    private fun computeHorizontalWish(camera: Camera, input: PlayerInput, out: Vector3) {
        camFwd.set(camera.direction.x, 0f, camera.direction.z)
        if (camFwd.len2() < 1e-5f) camFwd.set(0f, 0f, -1f) else camFwd.nor()
        camRight.set(-camFwd.z, 0f, camFwd.x)
        out.set(camRight).scl(input.moveX).mulAdd(camFwd, input.moveY)
        if (out.len2() > 1f) out.nor()
    }

    private fun approach(current: Float, target: Float, maxDelta: Float): Float = when {
        target > current -> min(current + maxDelta, target)
        target < current -> max(current - maxDelta, target)
        else -> target
    }

    private fun lerpAngle(a: Float, b: Float, t: Float): Float {
        var diff = (b - a) % MathUtils.PI2
        if (diff > MathUtils.PI) diff -= MathUtils.PI2
        if (diff < -MathUtils.PI) diff += MathUtils.PI2
        return a + diff * t
    }

    companion object {
        const val HEIGHT = 1.65f
        const val HALF_HEIGHT = HEIGHT * 0.5f
        const val RADIUS = 0.38f

        const val RUN_SPEED = 10.0f
        const val SPRINT_SPEED = 14.8f
        const val STAND_WALK_SPEED = 7.2f
        const val STAND_SPRINT_SPEED = 10.2f

        const val GROUND_ACCEL = 64f
        const val AIR_ACCEL = 34f
        const val JUMP_SPEED = 15.0f
        const val GRAVITY = 28f

        const val COYOTE_TIME = 0.16f
        const val JUMP_BUFFER_TIME = 0.16f
        const val GROUND_SNAP = 0.55f
    }
}
