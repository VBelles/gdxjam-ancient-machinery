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

enum class PlayerState {
    FREE,
    STANDING,
    CLIMBING,
}

class PlayerInput {
    var moveX = 0f
    var moveY = 0f
    var jumpJustPressed = false
    var grabHeld = false
}

/**
 * Third-person adventurer that runs on the ground, rides flat surfaces on the colossus,
 * and climbs in bone-local space across moving limbs.
 *
 * [position] is always the player's body center.
 */
class Player {
    var state = PlayerState.FREE
        private set
    val position = Vector3(0f, HALF_HEIGHT, 18f)
    val velocity = Vector3()
    var onGround = true
        private set

    var attachedBone = -1
        private set
    var surfaceMaterial = Material.EMPTY
        private set
    val localPos = Vector3()
    val localNormal = Vector3(0f, 1f, 0f)
    val worldNormal = Vector3(0f, 1f, 0f)
    val renderNormal = Vector3(0f, 1f, 0f)
    val climbUp = Vector3(0f, 1f, 0f)

    var facingYaw = MathUtils.PI
        private set
    var animPhase = 0f
        private set
    var moveRatio = 0f
        private set

    private var coyoteTimer = 0f
    private var jumpBuffer = 0f
    private var grabCooldown = 0f

    // Reusable scratch vectors (no per-frame allocations)
    private val camFwd = Vector3()
    private val camRight = Vector3()
    private val camUp = Vector3()
    private val wishDir = Vector3()
    private val upAxis = Vector3()
    private val rightAxis = Vector3()
    private val climbDir = Vector3()
    private val boneVel = Vector3()
    private val relVel = Vector3()
    private val queryPos = Vector3()
    private val prevPos = Vector3()
    private val targetUp = Vector3()
    private val propNormal = Vector3()
    private val hit = SurfaceHit()
    private val wallHit = SurfaceHit()

    fun resetInFrontOf(colossus: Colossus) {
        state = PlayerState.FREE
        attachedBone = -1
        surfaceMaterial = Material.EMPTY
        velocity.setZero()
        onGround = true
        coyoteTimer = 0f
        jumpBuffer = 0f
        grabCooldown = 0f
        val sinH = MathUtils.sin(colossus.heading)
        val cosH = MathUtils.cos(colossus.heading)
        val px = colossus.position.x + sinH * 28f + cosH * 6f
        val pz = colossus.position.z + cosH * 28f - sinH * 6f
        position.set(px, Terrain.height(px, pz) + HALF_HEIGHT, pz)
        facingYaw = atan2(colossus.position.x - position.x, colossus.position.z - position.z)
        worldNormal.set(Vector3.Y)
        renderNormal.set(Vector3.Y)
        climbUp.set(Vector3.Y)
    }

    fun update(dt: Float, colossus: Colossus, worldProps: WorldProps, camera: Camera, input: PlayerInput) {
        if (input.jumpJustPressed) jumpBuffer = JUMP_BUFFER_TIME
        else jumpBuffer = max(0f, jumpBuffer - dt)
        grabCooldown = max(0f, grabCooldown - dt)
        coyoteTimer = max(0f, coyoteTimer - dt)

        when (state) {
            PlayerState.FREE -> updateFree(dt, colossus, worldProps, camera, input)
            PlayerState.STANDING -> updateStanding(dt, colossus, camera, input)
            PlayerState.CLIMBING -> updateClimbing(dt, colossus, camera, input)
        }
    }

    private fun updateFree(dt: Float, colossus: Colossus, worldProps: WorldProps, camera: Camera, input: PlayerInput) {
        computeHorizontalWish(camera, input, wishDir)
        val accel = if (onGround) GROUND_ACCEL else AIR_ACCEL
        val targetVx = wishDir.x * RUN_SPEED
        val targetVz = wishDir.z * RUN_SPEED
        velocity.x = approach(velocity.x, targetVx, accel * dt)
        velocity.z = approach(velocity.z, targetVz, accel * dt)

        if (wishDir.len2() > 0.01f) {
            facingYaw = lerpAngle(facingYaw, atan2(wishDir.x, wishDir.z), min(1f, 12f * dt))
        }

        if ((onGround || coyoteTimer > 0f) && jumpBuffer > 0f) {
            velocity.y = JUMP_SPEED
            onGround = false
            coyoteTimer = 0f
            jumpBuffer = 0f
        }

        velocity.y -= GRAVITY * dt
        position.mulAdd(velocity, dt)

        val groundY = Terrain.height(position.x, position.z) + HALF_HEIGHT
        if (position.y <= groundY) {
            position.y = groundY
            if (velocity.y < 0f) velocity.y = 0f
            onGround = true
            coyoteTimer = COYOTE_TIME
        } else {
            onGround = false
        }

        // Try grabbing onto the colossus if holding grab.
        if (input.grabHeld && grabCooldown <= 0f) {
            var grabbed = colossus.findClosestSurface(position, GRAB_REACH, -1, hit)
            if (!grabbed) {
                queryPos.set(position.x, position.y + 0.45f, position.z)
                grabbed = colossus.findClosestSurface(queryPos, GRAB_REACH, -1, hit)
            }
            if (grabbed) {
                enterClimbing(colossus, hit)
                return
            }
        }

        // Collide 2 spheres (feet & upper torso) against solid world props (boulders, ruins, plinths, arches).
        val feetOffset = HALF_HEIGHT - RADIUS
        for (pass in 0..1) {
            val isFeet = pass == 0
            val yOff = if (isFeet) -feetOffset else feetOffset
            queryPos.set(position.x, position.y + yOff, position.z)
            if (worldProps.resolveSphere(queryPos, RADIUS, propNormal)) {
                position.set(queryPos.x, queryPos.y - yOff, queryPos.z)
                val vn = velocity.dot(propNormal)
                if (vn < 0f) velocity.mulAdd(propNormal, -vn)
                if (isFeet && propNormal.y > 0.55f) {
                    onGround = true
                    coyoteTimer = COYOTE_TIME
                }
            }
        }

        // Collide 2 spheres (feet & upper torso) against the colossus' voxel parts.
        for (pass in 0..1) {
            val isFeet = pass == 0
            queryPos.set(position.x, position.y + if (isFeet) -feetOffset else feetOffset, position.z)
            if (!colossus.findClosestSurface(queryPos, RADIUS + 0.06f, -1, hit)) continue
            if (hit.distance >= RADIUS) continue

            val pen = RADIUS - hit.distance
            position.mulAdd(hit.worldNormal, pen)
            colossus.skeleton.pointVelocity(hit.bone, hit.worldPoint, dt, boneVel)
            relVel.set(velocity).sub(boneVel)

            if (isFeet && hit.worldNormal.y > 0.6f && relVel.dot(hit.worldNormal) <= 1.2f) {
                enterStanding(colossus, hit)
                return
            }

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

        val horizSpeed = MathUtils.clamp(kotlin.math.sqrt(velocity.x * velocity.x + velocity.z * velocity.z) / RUN_SPEED, 0f, 1f)
        moveRatio = if (onGround) horizSpeed else 0f
        animPhase += moveRatio * dt * 11f
        renderNormal.lerp(Vector3.Y, min(1f, 12f * dt)).nor()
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

        // Grabbing while standing smoothly transitions to climbing right here.
        if (input.grabHeld && grabCooldown <= 0f) {
            queryPos.set(position.x, position.y - (HALF_HEIGHT - CLIMB_OFFSET), position.z)
            if (colossus.findClosestSurface(queryPos, 1.1f, attachedBone, hit)) {
                enterClimbing(colossus, hit)
                return
            }
        }

        computeHorizontalWish(camera, input, wishDir)

        // Jump off the colossus, inheriting the bone's world velocity.
        if (jumpBuffer > 0f) {
            jumpBuffer = 0f
            velocity.set(boneVel)
            velocity.x += wishDir.x * 3.5f
            velocity.z += wishDir.z * 3.5f
            velocity.y = max(boneVel.y, 0f) + JUMP_SPEED
            detachToFree()
            return
        }

        // If the limb tilted too steeply while not holding grab, slide off.
        if (worldNormal.y < 0.48f) {
            velocity.set(boneVel).mulAdd(worldNormal, 2.2f)
            detachToFree()
            return
        }

        if (wishDir.len2() > 0.01f) {
            position.mulAdd(wishDir, STAND_WALK_SPEED * dt)
            facingYaw = lerpAngle(facingYaw, atan2(wishDir.x, wishDir.z), min(1f, 12f * dt))
        }

        // Push out of any vertical walls on the colossus while walking on top of a limb/shoulder.
        if (colossus.findClosestSurface(position, RADIUS, -1, wallHit) &&
            wallHit.distance < RADIUS && wallHit.worldNormal.y < 0.45f
        ) {
            val pen = RADIUS - wallHit.distance
            position.x += wallHit.worldNormal.x * pen
            position.z += wallHit.worldNormal.z * pen
        }

        // Re-query support under feet.
        queryPos.set(position.x, position.y - (HALF_HEIGHT - 0.15f), position.z)
        if (colossus.findClosestSurface(queryPos, 0.78f, attachedBone, hit) && hit.worldNormal.y > 0.52f) {
            val groundFloor = Terrain.height(hit.worldPoint.x, hit.worldPoint.z) + HALF_HEIGHT
            position.set(hit.worldPoint.x, max(groundFloor, hit.worldPoint.y + HALF_HEIGHT), hit.worldPoint.z)
            attachToHit(colossus, hit)
            onGround = true
            coyoteTimer = COYOTE_TIME
        } else {
            velocity.set(boneVel).mulAdd(wishDir, STAND_WALK_SPEED)
            coyoteTimer = COYOTE_TIME
            detachToFree()
            return
        }

        moveRatio = wishDir.len()
        animPhase += moveRatio * dt * 9f
        renderNormal.lerp(Vector3.Y, min(1f, 12f * dt)).nor()
    }

    private fun updateClimbing(dt: Float, colossus: Colossus, camera: Camera, input: PlayerInput) {
        val bone = colossus.skeleton.bones[attachedBone]
        position.set(localPos).mul(bone.world)
        worldNormal.set(localNormal).rot(bone.world).nor()
        colossus.skeleton.pointVelocity(attachedBone, position, dt, boneVel)

        computeClimbDirection(camera, input, climbDir)

        // Wall-leap with Space while climbing!
        if (jumpBuffer > 0f) {
            jumpBuffer = 0f
            grabCooldown = GRAB_COOLDOWN_TIME
            velocity.set(boneVel)
            velocity.mulAdd(worldNormal, 4.8f)
            velocity.mulAdd(climbDir, 4.5f)
            velocity.y += JUMP_SPEED * 0.92f
            detachToFree()
            return
        }

        // Releasing grab either stands up on a flat surface or lets go.
        if (!input.grabHeld) {
            if (worldNormal.y > 0.6f) {
                queryPos.set(position)
                if (colossus.findClosestSurface(queryPos, 1.0f, attachedBone, hit)) {
                    enterStanding(colossus, hit)
                    return
                }
            }
            velocity.set(boneVel).mulAdd(worldNormal, 1.5f)
            detachToFree()
            return
        }

        prevPos.set(position)
        val climbSpeed = if (surfaceMaterial == Material.BRONZE) BRONZE_CLIMB_SPEED else STONE_CLIMB_SPEED
        val inputLen = climbDir.len()
        if (inputLen > 0.01f) {
            queryPos.set(position).mulAdd(climbDir, climbSpeed * dt)
            animPhase += inputLen * climbSpeed * dt * 2.4f
            moveRatio = inputLen
        } else {
            queryPos.set(position)
            moveRatio = 0f
        }

        // Re-snap to closest surface (automatically wraps around 90° edges and crosses bone joints!).
        if (colossus.findClosestSurface(queryPos, 1.45f, attachedBone, hit)) {
            position.set(hit.worldPoint).mulAdd(hit.worldNormal, CLIMB_OFFSET)
            val climbFloor = Terrain.height(position.x, position.z) + CLIMB_OFFSET
            if (position.y < climbFloor) position.y = climbFloor
            attachToHit(colossus, hit)
        } else {
            // Reached empty space past an edge: stay clinging safely at previous spot.
            position.set(prevPos)
        }

        // Smooth visual orientation for climbing body.
        renderNormal.lerp(worldNormal, min(1f, 16f * dt)).nor()
        // Character's head points toward world +Y projected onto the climb tangent plane (or climbDir on flat tops).
        if (worldNormal.y < 0.75f) {
            projectOntoPlane(Vector3.Y, renderNormal, targetUp)
        } else if (inputLen > 0.05f) {
            projectOntoPlane(climbDir, renderNormal, targetUp)
        } else {
            projectOntoPlane(climbUp, renderNormal, targetUp)
        }
        if (targetUp.len2() > 1e-4f) {
            targetUp.nor()
            climbUp.lerp(targetUp, min(1f, 12f * dt))
            projectOntoPlane(climbUp, renderNormal, climbUp)
            if (climbUp.len2() > 1e-4f) climbUp.nor()
        }
    }

    private fun enterStanding(colossus: Colossus, hit: SurfaceHit) {
        state = PlayerState.STANDING
        velocity.setZero()
        onGround = true
        coyoteTimer = COYOTE_TIME
        val groundFloor = Terrain.height(hit.worldPoint.x, hit.worldPoint.z) + HALF_HEIGHT
        position.set(hit.worldPoint.x, max(groundFloor, hit.worldPoint.y + HALF_HEIGHT), hit.worldPoint.z)
        attachToHit(colossus, hit)
    }

    private fun enterClimbing(colossus: Colossus, hit: SurfaceHit) {
        state = PlayerState.CLIMBING
        velocity.setZero()
        onGround = false
        coyoteTimer = 0f
        position.set(hit.worldPoint).mulAdd(hit.worldNormal, CLIMB_OFFSET)
        val climbFloor = Terrain.height(position.x, position.z) + CLIMB_OFFSET
        if (position.y < climbFloor) position.y = climbFloor
        attachToHit(colossus, hit)
        renderNormal.set(worldNormal)
        projectOntoPlane(Vector3.Y, renderNormal, climbUp)
        if (climbUp.len2() < 1e-4f) {
            climbUp.set(MathUtils.sin(facingYaw), 0f, MathUtils.cos(facingYaw))
            projectOntoPlane(climbUp, renderNormal, climbUp)
        }
        climbUp.nor()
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

    private fun computeClimbDirection(camera: Camera, input: PlayerInput, out: Vector3) {
        camFwd.set(camera.direction).nor()
        camRight.set(camFwd).crs(Vector3.Y)
        if (camRight.len2() < 1e-5f) camRight.set(1f, 0f, 0f) else camRight.nor()
        camUp.set(camRight).crs(camFwd).nor()

        // On vertical walls W climbs UP (camUp); on flat tops W moves FORWARD (camFwd).
        val topBlend = MathUtils.clamp(worldNormal.y, 0f, 1f)
        targetUp.set(camUp).scl(1f - topBlend).mulAdd(camFwd, topBlend)
        projectOntoPlane(targetUp, worldNormal, upAxis)
        if (upAxis.len2() < 1e-4f) {
            projectOntoPlane(camFwd, worldNormal, upAxis)
            if (upAxis.len2() < 1e-4f) projectOntoPlane(Vector3.X, worldNormal, upAxis)
        }
        upAxis.nor()

        projectOntoPlane(camRight, worldNormal, rightAxis)
        if (rightAxis.len2() < 1e-4f) {
            rightAxis.set(upAxis).crs(worldNormal)
        }
        rightAxis.nor()

        out.set(rightAxis).scl(input.moveX).mulAdd(upAxis, input.moveY)
        if (out.len2() > 1f) out.nor()
    }

    private fun projectOntoPlane(v: Vector3, normal: Vector3, out: Vector3): Vector3 {
        val d = v.dot(normal)
        return out.set(v.x - normal.x * d, v.y - normal.y * d, v.z - normal.z * d)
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
        const val HEIGHT = 1.6f
        const val HALF_HEIGHT = HEIGHT * 0.5f
        const val RADIUS = 0.36f
        const val CLIMB_OFFSET = 0.40f
        const val GRAB_REACH = 1.15f

        const val RUN_SPEED = 9.5f
        const val STAND_WALK_SPEED = 6.5f
        const val STONE_CLIMB_SPEED = 4.4f
        const val BRONZE_CLIMB_SPEED = 6.2f

        const val GROUND_ACCEL = 60f
        const val AIR_ACCEL = 22f
        const val JUMP_SPEED = 12.2f
        const val GRAVITY = 26f

        const val COYOTE_TIME = 0.12f
        const val JUMP_BUFFER_TIME = 0.14f
        const val GRAB_COOLDOWN_TIME = 0.22f
    }
}
