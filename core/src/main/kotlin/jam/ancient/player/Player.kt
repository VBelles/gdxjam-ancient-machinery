package jam.ancient.player

import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import jam.ancient.colossus.Colossus
import jam.ancient.colossus.Material
import jam.ancient.colossus.SurfaceHit
import jam.ancient.combat.Sentinel
import jam.ancient.combat.SentinelManager
import jam.ancient.world.ArenaMovingPlatform
import jam.ancient.world.ColossusArena
import jam.ancient.world.FloatingPlatform
import jam.ancient.world.FloatingPlatforms
import jam.ancient.world.FoldOutIsland
import jam.ancient.world.IntroSanctuary
import jam.ancient.world.SanctuaryPlatform
import jam.ancient.world.Terrain
import jam.ancient.world.WorldProps
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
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
    var attackJustPressed = false
}

/**
 * Third-person platforming + Ocarina-style sword combat controller:
 * - Runs & sprints across the infinite valley, boulders, ruins, floating spires, and colossus ledges
 * - Supports Z-target strafing around locked enemies, 2-hit ground sword combo, and airborne jump cleave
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
    /** 0..1 directional resonance when facing or moving toward the awakened Colossus from afar. */
    var colossusResonance = 0f
        private set
    var hasWeapon = true
    /** -1 = inactive; 0..1 drives the cinematic two-handed Relic Blade pull & heroic overhead raise. */
    var pullAnim = -1f
    var isDraggingBlock = false
        private set

    // Combat state
    var attackTimer = 0f
        private set
    var attackDuration = 0.26f
        private set
    var attackStep = 0 // 0 = R->L horizontal, 1 = L->R reverse, 2 = airborne downward cleave
        private set
    val isAttacking: Boolean get() = attackTimer > 0f
    val attackProgress: Float get() = if (attackDuration > 0f) (1f - attackTimer / attackDuration).coerceIn(0f, 1f) else 0f
    var hurtTimer = 0f
        private set
    var justJumpedThisFrame = false
        private set
    var justSlashedThisFrame = false
        private set
    var justLandedAirTime = 0f
        private set
    var justMantledThisFrame = false
        private set
    var justSteppedFoot = false
        private set
    val onStoneSurface: Boolean
        get() = state == PlayerState.STANDING ||
            attachedPlatform != null ||
            attachedSanctuaryPlat != null ||
            attachedArenaPlat != null ||
            attachedIsland != null ||
            (position.y - (Terrain.height(position.x, position.z) + HALF_HEIGHT) > 0.32f)
    private var prevStepBucket = 0
    private var comboWindow = 0f
    private var attackCooldown = 0f
    private val hitSentinels = HashSet<Int>()

    var attachedBone = -1
        private set
    var attachedPlatform: FloatingPlatform? = null
        private set
    var attachedSanctuaryPlat: SanctuaryPlatform? = null
        private set
    var attachedArenaPlat: ArenaMovingPlatform? = null
        private set
    var attachedIsland: FoldOutIsland? = null
        private set
    private var launchGlideTimer = 0f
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
    private val forwardVec = Vector3()
    private val boneVel = Vector3()
    private val relVel = Vector3()
    private val queryPos = Vector3()
    private val propNormal = Vector3()
    private val platNormal = Vector3()
    private val stepUpTop = Vector3()
    private val platCarry = Vector3()
    private val lastPlatVel = Vector3()
    private val weakPos = Vector3()
    private val slashProbe = Vector3()
    private val hit = SurfaceHit()
    private val topHit = SurfaceHit()
    private val wallHit = SurfaceHit()
    private val slashHit = SurfaceHit()
    private var hitColossusThisSlash = false

    fun clearAttachments() {
        state = PlayerState.FREE
        attachedBone = -1
        attachedPlatform = null
        attachedSanctuaryPlat = null
        attachedArenaPlat = null
        attachedIsland = null
        surfaceMaterial = Material.EMPTY
        lastPlatVel.setZero()
        launchGlideTimer = 0f
    }

    /** Launches the rogue smoothly along an exact ballistic arc landing directly on [target] (used by Aether Launch Pads & crown recoil!). */
    fun launchToward(target: Vector3, flightTime: Float, extraApex: Float = 2.4f) {
        clearAttachments()
        val apexY = max(position.y, target.y) + extraApex.coerceAtLeast(1.2f)
        val riseH = (apexY - position.y).coerceAtLeast(0.25f)
        val fallH = (apexY - target.y).coerceAtLeast(0.25f)
        val vy = sqrt(2f * GRAVITY * riseH)
        val tUp = vy / GRAVITY
        val tDown = sqrt(2f * fallH / GRAVITY)
        val t = (tUp + tDown).coerceIn(0.55f, 2.25f)
        val vx = (target.x - position.x) / t
        val vz = (target.z - position.z) / t
        velocity.set(vx, vy, vz)
        onGround = false
        coyoteTimer = 0f
        jumpBuffer = 0f
        launchGlideTimer = t * 0.92f
        val hLen2 = vx * vx + vz * vz
        if (hLen2 > 0.5f) {
            facingYaw = atan2(vx, vz)
        }
    }

    /** Resets transient movement/combat timers on full restart. */
    fun resetTransientTimers() {
        airTime = 0f
        onGround = true
        hurtTimer = 0f
        attackTimer = 0f
        attackCooldown = 0f
        nearWeakPoint = false
        coyoteTimer = 0f
        jumpBuffer = 0f
        justJumpedThisFrame = false
        justSlashedThisFrame = false
        justLandedAirTime = 0f
        justMantledThisFrame = false
        justSteppedFoot = false
    }

    fun faceDirection(yaw: Float) {
        facingYaw = yaw
    }

    fun resetResonance() {
        colossusResonance = 0f
    }

    fun resetInFrontOf(colossus: Colossus) {
        clearAttachments()
        velocity.setZero()
        onGround = true
        airTime = 0f
        sprinting = false
        nearWeakPoint = false
        colossusResonance = 0f
        attackTimer = 0f
        attackCooldown = 0f
        comboWindow = 0f
        hurtTimer = 0f
        coyoteTimer = 0f
        jumpBuffer = 0f
        val sinH = MathUtils.sin(colossus.heading)
        val cosH = MathUtils.cos(colossus.heading)
        val px = colossus.position.x + sinH * 46f + cosH * 6f
        val pz = colossus.position.z + cosH * 46f - sinH * 6f
        position.set(px, Terrain.height(px, pz) + HALF_HEIGHT, pz)
        facingYaw = atan2(colossus.position.x - position.x, colossus.position.z - position.z)
        worldNormal.set(Vector3.Y)
    }

    fun applyKnockback(dir: Vector3) {
        if (hurtTimer > 0f) return
        hurtTimer = 0.65f
        if (state == PlayerState.STANDING) detachToFree()
        attachedPlatform = null
        attachedArenaPlat = null
        attachedIsland = null
        launchGlideTimer = 0f
        velocity.set(dir.x * 11f, 5.5f, dir.z * 11f)
        onGround = false
    }

    fun update(
        dt: Float,
        colossus: Colossus,
        worldProps: WorldProps,
        sanctuary: IntroSanctuary,
        arena: ColossusArena,
        platforms: FloatingPlatforms,
        sentinels: SentinelManager,
        lockedTarget: Sentinel?,
        camera: Camera,
        input: PlayerInput,
        onColossusDeflect: ((Vector3, Vector3) -> Unit)? = null,
        onWeakPointStrike: ((Vector3) -> Unit)? = null,
        onSentinelHit: ((killed: Boolean) -> Unit)? = null,
    ) {
        justJumpedThisFrame = false
        justSlashedThisFrame = false
        justLandedAirTime = 0f
        justMantledThisFrame = false
        justSteppedFoot = false
        val prevAirTime = airTime
        val prevGrounded = onGround || state == PlayerState.STANDING
        if (input.jumpJustPressed) jumpBuffer = JUMP_BUFFER_TIME
        else jumpBuffer = max(0f, jumpBuffer - dt)
        coyoteTimer = max(0f, coyoteTimer - dt)
        hurtTimer = max(0f, hurtTimer - dt)
        attackCooldown = max(0f, attackCooldown - dt)
        comboWindow = max(0f, comboWindow - dt)
        launchGlideTimer = max(0f, launchGlideTimer - dt)
        isDraggingBlock = sanctuary.grabbedBlock != null || arena.grabbedBlock != null
        sprinting = input.sprintHeld && !isAttacking && !isDraggingBlock
        if (isDraggingBlock && input.jumpJustPressed) {
            sanctuary.releaseGrabbedBlock()
            arena.releaseGrabbedBlock()
            isDraggingBlock = false
        }

        // Trigger sword slash combo or airborne jump-cleave!
        if (hasWeapon && !isDraggingBlock && input.attackJustPressed && attackCooldown <= 0f) {
            val inAir = state == PlayerState.FREE && !onGround && airTime > 0.08f
            attackStep = when {
                inAir -> 2
                comboWindow > 0f && attackStep == 0 -> 1
                else -> 0
            }
            attackDuration = if (inAir) 0.30f else 0.25f
            attackTimer = attackDuration
            attackCooldown = attackDuration * 0.78f
            comboWindow = attackDuration + 0.38f
            hitSentinels.clear()
            hitColossusThisSlash = false
            justSlashedThisFrame = true

            if (lockedTarget != null && lockedTarget.alive) {
                facingYaw = atan2(lockedTarget.pos.x - position.x, lockedTarget.pos.z - position.z)
            }
            if (state == PlayerState.FREE) {
                val lunge = if (inAir) 4.5f else 7.2f
                velocity.x += sin(facingYaw) * lunge
                velocity.z += cos(facingYaw) * lunge
            }
        }

        when (state) {
            PlayerState.FREE -> updateFree(dt, colossus, worldProps, sanctuary, arena, platforms, lockedTarget, camera, input)
            PlayerState.STANDING -> updateStanding(dt, colossus, lockedTarget, camera, input)
        }

        val nowGrounded = onGround || state == PlayerState.STANDING
        if (!prevGrounded && nowGrounded && prevAirTime > 0.22f) {
            justLandedAirTime = prevAirTime
        }
        val stepBucket = kotlin.math.floor((animPhase / MathUtils.PI).toDouble()).toInt()
        if (nowGrounded && moveRatio > 0.18f && stepBucket != prevStepBucket) {
            justSteppedFoot = true
        }
        prevStepBucket = stepBucket

        // Advance active sword slash & evaluate hitbox against Clockwork Sentinels + colossus body deflection!
        if (attackTimer > 0f) {
            attackTimer = max(0f, attackTimer - dt)
            val prog = attackProgress
            if (prog in 0.10f..0.75f) {
                forwardVec.set(sin(facingYaw), 0f, cos(facingYaw))
                val dmg = if (attackStep == 2) 2 else 1
                sentinels.applyPlayerSlash(position, forwardVec, SLASH_REACH, dmg, hitSentinels, onSentinelHit)

                if (!hitColossusThisSlash) {
                    if (nearWeakPoint && colossus.isCrownVulnerable) {
                        hitColossusThisSlash = true
                        colossus.weakPointWorldPos(weakPos)
                        onWeakPointStrike?.invoke(weakPos)
                    } else {
                        slashProbe.set(position).mulAdd(forwardVec, 1.85f)
                        slashProbe.y += 0.35f
                        if (colossus.findClosestSurface(slashProbe, maxDist = 2.25f, out = slashHit)) {
                            hitColossusThisSlash = true
                            if (slashHit.material == Material.CORE && colossus.isCrownVulnerable) {
                                onWeakPointStrike?.invoke(slashHit.worldPoint)
                            } else {
                                val intensity = if (attackStep == 2) 1.25f else 1.0f
                                colossus.triggerHitRipple(slashHit.worldPoint, slashHit.worldNormal, intensity)
                                if (state == PlayerState.FREE) {
                                    velocity.x += slashHit.worldNormal.x * 3.8f
                                    velocity.z += slashHit.worldNormal.z * 3.8f
                                }
                                onColossusDeflect?.invoke(slashHit.worldPoint, slashHit.worldNormal)
                            }
                        }
                    }
                }
            }
        }

        colossus.weakPointWorldPos(weakPos)
        val wpReach = if (colossus.isCrownVulnerable) 5.2f else 4.0f
        nearWeakPoint = colossus.isCrownVulnerable && position.dst2(weakPos) < wpReach * wpReach

        // Subtle directional compass resonance: glows & hums softly when facing/moving toward the awakened Colossus.
        val targetResonance = if (hasWeapon && colossus.isAssembled && state != PlayerState.STANDING) {
            val dx = colossus.position.x - position.x
            val dz = colossus.position.z - position.z
            val horizDist = sqrt(dx * dx + dz * dz)
            val distFactor = smoothstep(22f, 44f, horizDist)
            if (distFactor > 0.001f && horizDist > 1e-3f) {
                val invDist = 1f / horizDist
                val tx = dx * invDist
                val tz = dz * invDist
                val facingDot = sin(facingYaw) * tx + cos(facingYaw) * tz
                val faceAlign = smoothstep(0.45f, 0.96f, facingDot)
                val horizSpeed = sqrt(velocity.x * velocity.x + velocity.z * velocity.z)
                val velToward = velocity.x * tx + velocity.z * tz
                val moveFactor = (velToward / (RUN_SPEED * 0.55f)).coerceIn(0f, 1f)
                val headingSignal = faceAlign * (0.38f + 0.62f * moveFactor)
                val moveSignal = if (horizSpeed > 0.5f) {
                    smoothstep(0.45f, 0.94f, velToward / horizSpeed) * moveFactor
                } else {
                    0f
                }
                max(headingSignal, moveSignal * 0.92f) * distFactor
            } else {
                0f
            }
        } else {
            0f
        }
        val resRate = if (targetResonance > colossusResonance) 3.4f else 2.6f
        colossusResonance += (targetResonance - colossusResonance) * min(1f, resRate * dt)
        if (colossusResonance < 0.002f && targetResonance == 0f) colossusResonance = 0f
    }

    private fun updateFree(
        dt: Float,
        colossus: Colossus,
        worldProps: WorldProps,
        sanctuary: IntroSanctuary,
        arena: ColossusArena,
        platforms: FloatingPlatforms,
        lockedTarget: Sentinel?,
        camera: Camera,
        input: PlayerInput,
    ) {
        // Carry player FIRST by any attached moving/orbiting platform's exact 3D delta so lifts & bridges never slip!
        val ridePlat = attachedPlatform
        if (ridePlat != null) {
            position.add(ridePlat.dx, ridePlat.dy, ridePlat.dz)
            if (dt > 1e-4f) lastPlatVel.set(ridePlat.dx / dt, 0f, ridePlat.dz / dt)
            onGround = true
            coyoteTimer = COYOTE_TIME
        }
        val rideSanct = attachedSanctuaryPlat
        if (rideSanct != null) {
            if (!rideSanct.isSolid) {
                attachedSanctuaryPlat = null
            } else {
                position.y += rideSanct.dy
                onGround = true
                coyoteTimer = COYOTE_TIME
            }
        }
        val rideArena = attachedArenaPlat
        if (rideArena != null) {
            if (!rideArena.isSolid) {
                attachedArenaPlat = null
            } else {
                position.add(rideArena.dx, rideArena.dy, rideArena.dz)
                if (dt > 1e-4f) lastPlatVel.set(rideArena.dx / dt, 0f, rideArena.dz / dt)
                onGround = true
                coyoteTimer = COYOTE_TIME
            }
        }
        val rideIsland = attachedIsland
        if (rideIsland != null) {
            if (!rideIsland.isSolid || !arena.active) {
                attachedIsland = null
            } else {
                position.add(rideIsland.dx, rideIsland.dy, rideIsland.dz)
                if (dt > 1e-4f) lastPlatVel.set(rideIsland.dx / dt, 0f, rideIsland.dz / dt)
                onGround = true
                coyoteTimer = COYOTE_TIME
            }
        }

        computeHorizontalWish(camera, input, wishDir)
        val topSpeed = when {
            isDraggingBlock -> 5.2f
            sprinting -> SPRINT_SPEED
            else -> RUN_SPEED
        }
        val controlScale = if (isAttacking) 0.45f else 1f
        val hasInput = wishDir.len2() > 0.01f
        if (launchGlideTimer > 0f && !onGround) {
            // Preserve deterministic Aether Launch Pad arc with gentle optional air-nudge!
            if (hasInput) {
                velocity.x += wishDir.x * 11f * dt
                velocity.z += wishDir.z * 11f * dt
            }
        } else {
            val reversing = hasInput && (velocity.x * wishDir.x + velocity.z * wishDir.z < 0f)
            val accel = when {
                !onGround -> AIR_ACCEL
                !hasInput || reversing -> GROUND_STOP_DECEL
                else -> GROUND_ACCEL
            }
            velocity.x = approach(velocity.x, wishDir.x * topSpeed * controlScale, accel * dt)
            velocity.z = approach(velocity.z, wishDir.z * topSpeed * controlScale, accel * dt)
        }

        // When Z-targeting a sentinel, always face the locked enemy (Ocarina-of-Time strafing!).
        if (lockedTarget != null && lockedTarget.alive) {
            val targetYaw = atan2(lockedTarget.pos.x - position.x, lockedTarget.pos.z - position.z)
            facingYaw = lerpAngle(facingYaw, targetYaw, min(1f, 16f * dt))
        } else if (hasInput && !isAttacking) {
            facingYaw = lerpAngle(facingYaw, atan2(wishDir.x, wishDir.z), min(1f, 12f * dt))
        }

        val wasGrounded = onGround
        var justJumped = false
        if ((onGround || coyoteTimer > 0f) && jumpBuffer > 0f) {
            velocity.y = JUMP_SPEED
            // Inherit horizontal platform velocity when jumping off a moving slab/island so jumps stay aligned with the Colossus!
            if (attachedPlatform != null || attachedArenaPlat != null || attachedIsland != null || lastPlatVel.len2() > 0.01f) {
                velocity.x += lastPlatVel.x * 0.92f
                velocity.z += lastPlatVel.z * 0.92f
            }
            attachedPlatform = null
            attachedSanctuaryPlat = null
            attachedArenaPlat = null
            attachedIsland = null
            launchGlideTimer = 0f
            onGround = false
            justJumped = true
            justJumpedThisFrame = true
            coyoteTimer = 0f
            jumpBuffer = 0f
        }

        if (launchGlideTimer <= 0f && !input.jumpHeld && velocity.y > 5.5f) {
            velocity.y -= GRAVITY * 1.15f * dt
        }

        if (attachedPlatform == null && attachedSanctuaryPlat == null && attachedArenaPlat == null && attachedIsland == null) {
            velocity.y -= GRAVITY * dt
        } else {
            velocity.y = 0f
        }
        position.mulAdd(velocity, dt)

        val groundY = Terrain.height(position.x, position.z) + HALF_HEIGHT
        val snapMargin = if (wasGrounded && attachedPlatform == null && attachedSanctuaryPlat == null && attachedArenaPlat == null && attachedIsland == null && !justJumped && velocity.y <= 0f) GROUND_SNAP else 0f
        if (position.y <= groundY + snapMargin) {
            position.y = groundY
            if (velocity.y < 0f) velocity.y = 0f
            onGround = true
            launchGlideTimer = 0f
            coyoteTimer = COYOTE_TIME
            if (attachedPlatform != null && position.y > attachedPlatform!!.topY + HALF_HEIGHT + 0.3f) {
                attachedPlatform = null
            }
        } else {
            onGround = false
        }

        // 1. Solid world props (boulders, temple plinths, arches, dead tree trunks) + Sanctuary masonry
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
                    launchGlideTimer = 0f
                    coyoteTimer = COYOTE_TIME
                }
            }
            queryPos.set(position.x, position.y + yOff, position.z)
            if (sanctuary.resolveSolids(queryPos, RADIUS, propNormal)) {
                position.set(queryPos.x, queryPos.y - yOff, queryPos.z)
                val vn = velocity.dot(propNormal)
                if (vn < 0f) velocity.mulAdd(propNormal, -vn)
                if (isFeet && propNormal.y > 0.52f) {
                    onGround = true
                    launchGlideTimer = 0f
                    coyoteTimer = COYOTE_TIME
                }
            }
        }

        // 1b-island. Fold-Out Floating Puzzle Islands moving WITH the marching Colossus!
        val curIsl = attachedIsland
        if (curIsl != null && !justJumped) {
            val feetY = position.y - HALF_HEIGHT
            if (curIsl.isSolid &&
                curIsl.containsHoriz(position.x, position.z, margin = RADIUS * 0.55f) &&
                feetY <= curIsl.topY + GROUND_SNAP &&
                feetY >= curIsl.topY - 1.55f
            ) {
                position.y = max(groundY, curIsl.topY + HALF_HEIGHT)
                velocity.y = 0f
                onGround = true
                launchGlideTimer = 0f
                coyoteTimer = COYOTE_TIME
            } else {
                attachedIsland = null
                coyoteTimer = COYOTE_TIME
            }
        }
        if (attachedIsland == null && !justJumped && velocity.y <= 1.8f) {
            queryPos.set(position.x, position.y - HALF_HEIGHT, position.z)
            val landIsl = arena.findIslandTopSupport(queryPos, margin = RADIUS * 0.45f, maxUp = 0.70f, maxDown = 0.45f)
            if (landIsl != null) {
                attachedIsland = landIsl
                attachedArenaPlat = null
                position.y = max(groundY, landIsl.topY + HALF_HEIGHT)
                velocity.y = 0f
                onGround = true
                launchGlideTimer = 0f
                coyoteTimer = COYOTE_TIME
                if (dt > 1e-4f) lastPlatVel.set(landIsl.dx / dt, 0f, landIsl.dz / dt)
            }
        }
        // Solid underside & Rune Cube resolution on Fold-Out Islands + forgiving auto-mantle onto island rims!
        for (pass in 0..1) {
            val isFeet = pass == 0
            val yOff = if (isFeet) -feetOffset else feetOffset
            queryPos.set(position.x, position.y + yOff, position.z)
            if (arena.resolveIslandSolids(queryPos, RADIUS, propNormal)) {
                position.set(queryPos.x, queryPos.y - yOff, queryPos.z)
                val vn = velocity.dot(propNormal)
                if (vn < 0f) velocity.mulAdd(propNormal, -vn)
                val islSup = arena.lastIslandSupport
                if (isFeet && islSup != null && propNormal.y > 0.55f && !justJumped && velocity.y <= 1.8f) {
                    attachedIsland = islSup
                    position.y = max(groundY, islSup.topY + HALF_HEIGHT)
                    velocity.y = 0f
                    onGround = true
                    launchGlideTimer = 0f
                    coyoteTimer = COYOTE_TIME
                    if (dt > 1e-4f) lastPlatVel.set(islSup.dx / dt, 0f, islSup.dz / dt)
                }
            }
        }
        if (attachedIsland == null && !onGround && velocity.y > -6.5f && hasInput) {
            queryPos.set(position.x, position.y - HALF_HEIGHT, position.z)
            val steppedIsl = arena.findIslandStepUpTop(queryPos, maxStepUp = 1.25f, outTopPos = stepUpTop)
            if (steppedIsl != null) {
                attachedIsland = steppedIsl
                attachedArenaPlat = null
                position.set(stepUpTop.x, stepUpTop.y + HALF_HEIGHT, stepUpTop.z)
                velocity.y = 0f
                onGround = true
                launchGlideTimer = 0f
                coyoteTimer = COYOTE_TIME
                justMantledThisFrame = true
                if (dt > 1e-4f) lastPlatVel.set(steppedIsl.dx / dt, 0f, steppedIsl.dz / dt)
            }
        }

        // 1c. Monumental Arena moving platforms (Gear-Lift, Oscillating Piston Bridge, Awakening Slabs, Dynamic Sky-Bridge!)
        val curArena = attachedArenaPlat
        if (curArena != null && !justJumped) {
            val feetY = position.y - HALF_HEIGHT
            if (curArena.isSolid &&
                curArena.containsHoriz(position.x, position.z, margin = RADIUS * 0.48f) &&
                feetY <= curArena.topY + GROUND_SNAP &&
                feetY >= curArena.topY - 1.45f
            ) {
                position.y = max(groundY, curArena.topY + HALF_HEIGHT)
                velocity.y = 0f
                onGround = true
                launchGlideTimer = 0f
                coyoteTimer = COYOTE_TIME
            } else {
                attachedArenaPlat = null
                coyoteTimer = COYOTE_TIME
            }
        }
        if (attachedArenaPlat == null && attachedIsland == null && !justJumped && velocity.y <= 1.6f) {
            queryPos.set(position.x, position.y - HALF_HEIGHT, position.z)
            val landArena = arena.findTopSupport(queryPos, margin = RADIUS * 0.40f, maxUp = 0.65f, maxDown = 0.42f)
            if (landArena != null) {
                attachedArenaPlat = landArena
                attachedIsland = null
                position.y = max(groundY, landArena.topY + HALF_HEIGHT)
                velocity.y = 0f
                onGround = true
                launchGlideTimer = 0f
                coyoteTimer = COYOTE_TIME
                if (dt > 1e-4f) lastPlatVel.set(landArena.dx / dt, 0f, landArena.dz / dt)
            }
        }
        var hitArenaPlatSide = false
        if (attachedArenaPlat == null) {
            for (pass in 0..1) {
                val isFeet = pass == 0
                val yOff = if (isFeet) -feetOffset else feetOffset
                queryPos.set(position.x, position.y + yOff, position.z)
                if (arena.resolvePlatforms(queryPos, RADIUS, platNormal)) {
                    position.set(queryPos.x, queryPos.y - yOff, queryPos.z)
                    val vn = velocity.dot(platNormal)
                    if (vn < 0f) velocity.mulAdd(platNormal, -vn)
                    val sup = arena.lastSupport
                    if (isFeet && sup != null && attachedIsland == null && platNormal.y > 0.55f && !justJumped && velocity.y <= 1.6f) {
                        attachedArenaPlat = sup
                        attachedIsland = null
                        position.y = max(groundY, sup.topY + HALF_HEIGHT)
                        velocity.y = 0f
                        onGround = true
                        launchGlideTimer = 0f
                        coyoteTimer = COYOTE_TIME
                        if (dt > 1e-4f) lastPlatVel.set(sup.dx / dt, 0f, sup.dz / dt)
                        break
                    } else if (platNormal.y <= 0.45f) {
                        hitArenaPlatSide = true
                    }
                }
            }
        }
        if (hitArenaPlatSide && !onGround && attachedIsland == null && velocity.y > -6.5f && hasInput) {
            queryPos.set(position.x, position.y - HALF_HEIGHT, position.z)
            val steppedArena = arena.findStepUpTop(queryPos, maxStepUp = 1.25f, outTopPos = stepUpTop)
            if (steppedArena != null) {
                attachedArenaPlat = steppedArena
                attachedIsland = null
                position.set(stepUpTop.x, stepUpTop.y + HALF_HEIGHT, stepUpTop.z)
                velocity.y = 0f
                onGround = true
                launchGlideTimer = 0f
                coyoteTimer = COYOTE_TIME
                justMantledThisFrame = true
                if (dt > 1e-4f) lastPlatVel.set(steppedArena.dx / dt, 0f, steppedArena.dz / dt)
            }
        }

        // 1d. Aether Launch Pads: stepping on an active glowing launch pad vaults cleanly to its target!
        if (onGround && !isDraggingBlock) {
            queryPos.set(position.x, position.y - HALF_HEIGHT, position.z)
            val pad = arena.checkLaunchPadTrigger(queryPos)
            if (pad != null) {
                launchToward(pad.target, pad.flightTime, pad.extraApex)
                return
            }
        }

        // 1b. Intro Sanctuary awakening levitating stone slabs
        val curSanct = attachedSanctuaryPlat
        if (curSanct != null && !justJumped) {
            val feetY = position.y - HALF_HEIGHT
            if (curSanct.isSolid &&
                curSanct.containsHoriz(position.x, position.z, margin = RADIUS * 0.45f) &&
                feetY <= curSanct.topY + GROUND_SNAP &&
                feetY >= curSanct.topY - 1.35f
            ) {
                position.y = max(groundY, curSanct.topY + HALF_HEIGHT)
                velocity.y = 0f
                onGround = true
                coyoteTimer = COYOTE_TIME
            } else {
                attachedSanctuaryPlat = null
                coyoteTimer = COYOTE_TIME
            }
        }
        if (attachedSanctuaryPlat == null && !justJumped && velocity.y <= 1.2f) {
            queryPos.set(position.x, position.y - HALF_HEIGHT, position.z)
            val landSanct = sanctuary.findTopSupport(queryPos, margin = RADIUS * 0.35f, maxUp = 0.55f, maxDown = 0.35f)
            if (landSanct != null) {
                attachedSanctuaryPlat = landSanct
                position.y = max(groundY, landSanct.topY + HALF_HEIGHT)
                velocity.y = 0f
                onGround = true
                coyoteTimer = COYOTE_TIME
            }
        }
        var hitSanctSide = false
        if (attachedSanctuaryPlat == null) {
            for (pass in 0..1) {
                val isFeet = pass == 0
                val yOff = if (isFeet) -feetOffset else feetOffset
                queryPos.set(position.x, position.y + yOff, position.z)
                if (sanctuary.resolvePlatforms(queryPos, RADIUS, platNormal)) {
                    position.set(queryPos.x, queryPos.y - yOff, queryPos.z)
                    val vn = velocity.dot(platNormal)
                    if (vn < 0f) velocity.mulAdd(platNormal, -vn)
                    val sup = sanctuary.lastSupport
                    if (isFeet && sup != null && platNormal.y > 0.55f && !justJumped && velocity.y <= 1.2f) {
                        attachedSanctuaryPlat = sup
                        position.y = max(groundY, sup.topY + HALF_HEIGHT)
                        velocity.y = 0f
                        onGround = true
                        coyoteTimer = COYOTE_TIME
                        break
                    } else if (platNormal.y <= 0.45f) {
                        hitSanctSide = true
                    }
                }
            }
        }
        if (hitSanctSide && !onGround && velocity.y > -6f && hasInput) {
            queryPos.set(position.x, position.y - HALF_HEIGHT, position.z)
            val stepped = sanctuary.findStepUpTop(queryPos, maxStepUp = 1.15f, outTopPos = stepUpTop)
            if (stepped != null) {
                attachedSanctuaryPlat = stepped
                position.set(stepUpTop.x, stepUpTop.y + HALF_HEIGHT, stepUpTop.z)
                velocity.y = 0f
                onGround = true
                coyoteTimer = COYOTE_TIME
                justMantledThisFrame = true
            }
        }

        // 2. Orbiting ancient monolith platforms following the colossus (locked attachment, zero sliding!)
        val curPlat = attachedPlatform
        if (curPlat != null && !justJumped) {
            val feetY = position.y - HALF_HEIGHT
            if (curPlat.containsHoriz(position.x, position.z, margin = RADIUS * 0.45f) &&
                feetY <= curPlat.topY + GROUND_SNAP &&
                feetY >= curPlat.topY - 1.35f
            ) {
                position.y = max(groundY, curPlat.topY + HALF_HEIGHT)
                velocity.y = 0f
                onGround = true
                coyoteTimer = COYOTE_TIME
            } else {
                // Walked cleanly off the platform rim
                attachedPlatform = null
                coyoteTimer = COYOTE_TIME
            }
        }

        if (attachedPlatform == null) {
            // Crisp vertical snap-landing onto a platform top when descending
            if (!justJumped && velocity.y <= 1.2f) {
                queryPos.set(position.x, position.y - HALF_HEIGHT, position.z)
                val landPlat = platforms.findTopSupport(queryPos, margin = RADIUS * 0.35f, maxUp = 0.55f, maxDown = 0.35f)
                if (landPlat != null) {
                    attachedPlatform = landPlat
                    position.y = max(groundY, landPlat.topY + HALF_HEIGHT)
                    velocity.y = 0f
                    if (!hasInput) {
                        velocity.x *= 0.2f
                        velocity.z *= 0.2f
                    }
                    onGround = true
                    coyoteTimer = COYOTE_TIME
                    if (dt > 1e-4f) lastPlatVel.set(landPlat.dx / dt, 0f, landPlat.dz / dt)
                }
            }
        }

        // Side / underside sphere resolution for platforms (skipping the top of our already-attached platform)
        var hitPlatformSide = false
        if (attachedPlatform == null) {
            for (pass in 0..1) {
                val isFeet = pass == 0
                val yOff = if (isFeet) -feetOffset else feetOffset
                queryPos.set(position.x, position.y + yOff, position.z)
                if (platforms.resolveSphere(queryPos, RADIUS, platNormal, platCarry)) {
                    position.set(queryPos.x, queryPos.y - yOff, queryPos.z)
                    val vn = velocity.dot(platNormal)
                    if (vn < 0f) velocity.mulAdd(platNormal, -vn)
                    val sup = platforms.lastSupport
                    if (isFeet && sup != null && platNormal.y > 0.55f && !justJumped && velocity.y <= 1.2f) {
                        attachedPlatform = sup
                        position.y = max(groundY, sup.topY + HALF_HEIGHT)
                        velocity.y = 0f
                        if (!hasInput) {
                            velocity.x *= 0.2f
                            velocity.z *= 0.2f
                        }
                        onGround = true
                        coyoteTimer = COYOTE_TIME
                        if (dt > 1e-4f) lastPlatVel.set(sup.dx / dt, 0f, sup.dz / dt)
                        break
                    } else if (platNormal.y <= 0.45f) {
                        hitPlatformSide = true
                    }
                }
            }
        }
        if (attachedPlatform == null && attachedArenaPlat == null && attachedIsland == null && onGround) lastPlatVel.setZero()

        // Forgiving auto step-up onto an orbiting platform lip when jumping right to its edge!
        if (hitPlatformSide && !onGround && velocity.y > -6f && hasInput) {
            queryPos.set(position.x, position.y - HALF_HEIGHT, position.z)
            val steppedPlat = platforms.findStepUpTop(queryPos, maxStepUp = 1.10f, outTopPos = stepUpTop)
            if (steppedPlat != null) {
                attachedPlatform = steppedPlat
                position.set(stepUpTop.x, stepUpTop.y + HALF_HEIGHT, stepUpTop.z)
                velocity.y = 0f
                onGround = true
                coyoteTimer = COYOTE_TIME
                justMantledThisFrame = true
                if (dt > 1e-4f) lastPlatVel.set(steppedPlat.dx / dt, 0f, steppedPlat.dz / dt)
            }
        }

        // 3. Colossus vertical landing probe (sticks solidly onto feet, ledges, shoulders & head without corner-sliding!)
        if (!justJumped && velocity.y <= 2.5f && attachedPlatform == null && attachedArenaPlat == null && attachedIsland == null) {
            queryPos.set(position.x, position.y - HALF_HEIGHT, position.z)
            if (colossus.findFloorAt(queryPos, maxUp = 0.75f, maxDown = 0.55f, preferredBone = -1, out = hit)) {
                colossus.skeleton.pointVelocity(hit.bone, hit.worldPoint, dt, boneVel)
                if (velocity.y - boneVel.y <= 3.0f) {
                    enterStanding(colossus, hit)
                    return
                }
            }
        }

        // 4. Colossus solid wall collision + forgiving auto-mantle onto waist-high ledge lips!
        for (pass in 0..1) {
            val isFeet = pass == 0
            queryPos.set(position.x, position.y + if (isFeet) -feetOffset else feetOffset, position.z)
            if (!colossus.findClosestSurface(queryPos, RADIUS + 0.08f, -1, hit)) continue
            if (hit.distance >= RADIUS) continue

            colossus.skeleton.pointVelocity(hit.bone, hit.worldPoint, dt, boneVel)
            relVel.set(velocity).sub(boneVel)

            if (isFeet && hit.worldNormal.y > 0.45f && relVel.dot(hit.worldNormal) <= 2.2f && !justJumped) {
                enterStanding(colossus, hit)
                return
            }

            if (hit.worldNormal.y <= 0.45f && velocity.y > -5.5f && hasInput) {
                val probeX = hit.worldPoint.x - hit.worldNormal.x * 0.55f
                val probeZ = hit.worldPoint.z - hit.worldNormal.z * 0.55f
                queryPos.set(probeX, position.y - HALF_HEIGHT, probeZ)
                if (colossus.findFloorAt(queryPos, maxUp = 1.35f, maxDown = 0.25f, preferredBone = hit.bone, out = topHit)) {
                    position.x = probeX
                    position.z = probeZ
                    justMantledThisFrame = true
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

    private fun updateStanding(
        dt: Float,
        colossus: Colossus,
        lockedTarget: Sentinel?,
        camera: Camera,
        input: PlayerInput,
    ) {
        val bone = colossus.skeleton.bones[attachedBone]
        position.set(localPos).mul(bone.world)
        worldNormal.set(localNormal).rot(bone.world).nor()
        colossus.skeleton.pointVelocity(attachedBone, position, dt, boneVel)

        val groundFloor = Terrain.height(position.x, position.z) + HALF_HEIGHT
        if (position.y < groundFloor) position.y = groundFloor

        computeHorizontalWish(camera, input, wishDir)
        val hasInput = wishDir.len2() > 0.01f

        if (jumpBuffer > 0f) {
            jumpBuffer = 0f
            val boost = if (input.sprintHeld) 6.5f else 4.5f
            velocity.set(boneVel)
            velocity.x += wishDir.x * boost
            velocity.z += wishDir.z * boost
            velocity.y = max(boneVel.y, 0f) + JUMP_SPEED
            justJumpedThisFrame = true
            detachToFree()
            return
        }

        if (worldNormal.y < 0.34f) {
            velocity.set(boneVel).mulAdd(worldNormal, 2.2f)
            detachToFree()
            return
        }

        if (lockedTarget != null && lockedTarget.alive) {
            val targetYaw = atan2(lockedTarget.pos.x - position.x, lockedTarget.pos.z - position.z)
            facingYaw = lerpAngle(facingYaw, targetYaw, min(1f, 16f * dt))
        } else if (hasInput && !isAttacking) {
            facingYaw = lerpAngle(facingYaw, atan2(wishDir.x, wishDir.z), min(1f, 12f * dt))
        }

        // When standing still on the colossus, stay 100% rigidly locked to localPos on the moving bone (ZERO downhill slide!).
        if (!hasInput) {
            onGround = true
            airTime = 0f
            coyoteTimer = COYOTE_TIME
            moveRatio = 0f
            return
        }

        // Walking across the colossus: move strictly along input, push out of walls, and snap vertically to floor below!
        val walkSpeed = if (sprinting) STAND_SPRINT_SPEED else STAND_WALK_SPEED
        position.mulAdd(wishDir, walkSpeed * dt)

        if (colossus.findClosestSurface(position, RADIUS, -1, wallHit) &&
            wallHit.distance < RADIUS && wallHit.worldNormal.y < 0.45f
        ) {
            val pen = RADIUS - wallHit.distance
            position.x += wallHit.worldNormal.x * pen
            position.z += wallHit.worldNormal.z * pen
        }

        queryPos.set(position.x, position.y - HALF_HEIGHT, position.z)
        if (colossus.findFloorAt(queryPos, maxUp = 1.25f, maxDown = 1.45f, preferredBone = attachedBone, out = hit)) {
            val floor = Terrain.height(position.x, position.z) + HALF_HEIGHT
            position.y = max(floor, hit.worldPoint.y + HALF_HEIGHT)
            attachToHit(colossus, hit)
            onGround = true
            airTime = 0f
            coyoteTimer = COYOTE_TIME
        } else {
            velocity.set(boneVel).mulAdd(wishDir, walkSpeed)
            coyoteTimer = COYOTE_TIME
            detachToFree()
            return
        }

        moveRatio = wishDir.len() * (if (sprinting) 1.35f else 1f)
        animPhase += moveRatio * dt * 9.5f
    }

    private fun enterStanding(colossus: Colossus, hit: SurfaceHit) {
        state = PlayerState.STANDING
        attachedPlatform = null
        attachedArenaPlat = null
        attachedIsland = null
        launchGlideTimer = 0f
        lastPlatVel.setZero()
        velocity.setZero()
        onGround = true
        airTime = 0f
        coyoteTimer = COYOTE_TIME
        val floor = Terrain.height(position.x, position.z) + HALF_HEIGHT
        position.y = max(floor, hit.worldPoint.y + HALF_HEIGHT)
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

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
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

        const val GROUND_ACCEL = 78f
        const val GROUND_STOP_DECEL = 115f
        const val AIR_ACCEL = 38f
        const val JUMP_SPEED = 15.0f
        const val GRAVITY = 28f

        const val COYOTE_TIME = 0.16f
        const val JUMP_BUFFER_TIME = 0.16f
        const val GROUND_SNAP = 0.55f
        const val SLASH_REACH = 3.5f
    }
}
