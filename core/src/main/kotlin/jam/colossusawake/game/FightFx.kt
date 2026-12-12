package jam.colossusawake.game

import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import kotlin.math.PI
import kotlin.math.sin

class FightFx : Disposable {

    class Wave {
        val center = Vector3()
        var radius = 0f
        var alive = false
        var hitDone = false
        var passCue = false
        var dustTimer = 0f
    }

    private class Shard(val node: StandardNode, val mat: Int) {
        val vel = Vector3()
        val spin = Vector3()
        var age = 0f
        var life = 1f
        var size = 1f
        var alive = false
    }

    val root = SceneNode()
    private val meshes = ArrayList<Mesh>()

    private fun <T : Mesh> own(m: T): T {
        meshes.add(m)
        return m
    }

    private val tmp = Vector3()
    private val sphere = own(PolyhedronBuilder.createIcosahedronMesh(1f, 1))
    private val sphereFine = own(PolyhedronBuilder.createIcosahedronMesh(1f, 2))
    private val octa = own(PolyhedronBuilder.createOctahedronMesh(1f))
    private val ringMesh = own(PolyhedronBuilder.createRingMesh(0.9f, 1f, 64))
    private val beamMesh = own(PolyhedronBuilder.createCylinderMesh(1f, 1f, 1f, 10))
    private val shardMesh = own(PolyhedronBuilder.createBoxMesh(1f, 1f, 1f))

    private fun glow(hex: Int, intensity: Float, opacity: Float = 1f, doubleSided: Boolean = false): StandardMaterial {
        val c = Colors.hexToLinear(hex)
        return StandardMaterial(Vector3(c), Vector3(c), intensity, 0.3f, 0f, opacity, doubleSided)
    }

    private fun flat(hex: Int, opacity: Float): BasicMaterial = BasicMaterial(Colors.hexToLinear(hex), opacity, true)

    private fun setColor(mat: StandardMaterial, hex: Int) {
        val c = Colors.hexToLinear(hex)
        mat.colorLinear.set(c)
        mat.emissiveLinear.set(c)
    }

    private fun setColor(mat: BasicMaterial, hex: Int) {
        mat.colorLinear.set(Colors.hexToLinear(hex))
    }

    /** Soft billboards for every spark, wisp and dust puff; rendered by the app after the opaque scene. */
    val particles = SoftParticles()

    private val orbLight = LightNode(Colors.hexToLinear(ORB_ENEMY), 3.2f, 22f)
    private val orbCoreMat = glow(0xffd9a0, 6f)
    private val orbCore = StandardNode(sphereFine, orbCoreMat)
    private val orbRingMats = Array(2) { glow(ORB_ENEMY, 3f, 1f, doubleSided = true) }
    private val orbRings = Array(2) { StandardNode(ringMesh, orbRingMats[it]) }
    private var orbShown = false
    private val orbPrev = Vector3()
    private var sparkTimer = 0f
    private var clock = 0f

    /** Where the player is: wave dust is spawned mostly on the part of the front closest to it. */
    val focus = Vector3()

    private val shieldMat = glow(0x6fe6ff, 1.1f, 0.0f, doubleSided = true)
    private val shield = StandardNode(sphereFine, shieldMat)
    private var shieldFlash = 0f

    private val runeMats = Array(2) { glow(0xffd24a, 0.6f) }
    private val runeNodes = Array(2) { StandardNode(octa, runeMats[it]) }
    private val runeHaloMats = Array(2) { glow(0xffd24a, 1.6f, 0.0f) }
    private val runeHalos = Array(2) { StandardNode(sphereFine, runeHaloMats[it]) }

    private val stomp = FloatArray(4)
    private val wake = FloatArray(4)

    private val linkMesh = own(PolyhedronBuilder.createTorusMesh(1f, 0.21f, 4, 10))
    private val bronze = StandardMaterial(Colors.hexToLinear(0xad652b), Colors.hexToLinear(0xff7618), 0.36f, 0.32f, 0.7f)
    private val charged = glow(0xffbc42, 2f)
    private val links = Array(CHAIN_LINKS) { StandardNode(linkMesh, if (it % 4 == 0) charged else bronze).apply { useQuaternion = true } }
    private val linkTwist = Quaternion()
    private val tangent = Vector3()
    private val chainTip = StandardNode(octa, glow(0xfff0b0, 3.4f))

    private val beamMat = flat(0xffd24a, 0f)
    private val beam = BasicNode(beamMesh, beamMat)

    val waves = Array(MAX_WAVES) { Wave() }

    private val laneMesh = own(PolyhedronBuilder.createChargeLaneMesh(outline = true))
    private val laneFill = own(PolyhedronBuilder.createChargeLaneMesh(outline = false))

    private inner class Lane {
        val origin = Vector3()
        val previous = Vector3()
        var reach = 0f
        var distanceLeft = 0f
        val frame = BasicNode(laneMesh, flat(0xffcd83, 0f))
        val fill = BasicNode(laneFill, flat(0xee9744, 0f))
    }

    private val lanes = Array(MAX_LANES) { Lane() }

    private val shardMats = arrayOf(
        StandardMaterial(Colors.hexToLinear(0x8a7964), roughness = 0.85f, metalness = 0.05f),
        StandardMaterial(Colors.hexToLinear(0x4a4038), roughness = 0.85f, metalness = 0.05f),
        StandardMaterial(Colors.hexToLinear(Colors.GOLD_HEX), roughness = 0.4f, metalness = 0.5f),
        glow(0xff5a22, 2.0f),
    )
    private val shards = Array(MAX_SHARDS) { Shard(StandardNode(shardMesh, shardMats[it % shardMats.size]), it % shardMats.size) }

    init {
        val all = ArrayList<SceneNode>()
        for (sh in shards) all.add(sh.node)
        all.add(orbLight)
        all.add(orbCore)
        all.addAll(orbRings)
        for (l in lanes) { all.add(l.frame); all.add(l.fill) }
        all.add(shield)
        all.addAll(runeNodes); all.addAll(runeHalos)
        all.addAll(links); all.add(chainTip)
        all.add(beam)
        for (n in all) {
            n.visible = false
            root.add(n)
        }
    }

    fun reset() {
        hideOrb()
        setShield(null, 0f, 0f)
        for (i in 0..1) {
            runeNodes[i].visible = false
            runeHalos[i].visible = false
        }
        setChain(null, null, 0f, 0f)
        setBeam(null, 0f, 0f)
        for (w in waves) {
            w.alive = false
        }
        for (sh in shards) {
            sh.alive = false
            sh.node.visible = false
        }
        for (i in lanes.indices) hideLane(i)
        stomp[3] = 0f
        wake[3] = 0f
        particles.reset()
    }

    private fun emit(
        kind: Int, pos: Vector3, vx: Float, vy: Float, vz: Float, life: Float,
        size0: Float, size1: Float, hex: Int, alpha: Float, gravity: Float = 0f, drag: Float = 0f, intensity: Float = 1f,
    ) = particles.emit(kind, pos, vx, vy, vz, life, size0, size1, hex, alpha, gravity, drag, intensity)

    private fun randomDir(out: Vector3): Vector3 {
        do {
            out.set(MathUtils.random(-1f, 1f), MathUtils.random(-1f, 1f), MathUtils.random(-1f, 1f))
        } while (out.len2() > 1f || out.len2() < 0.01f)
        return out.nor()
    }

    private val rnd = Vector3()

    /**
     * The orb is a swirling plasma sprite that sheds glowing wisps: they trail behind it, drift off and
     * erode away, so the ball reads as energy coming apart rather than a solid sphere.
     */
    fun showOrb(pos: Vector3, gameRadius: Float, friendly: Boolean, dt: Float, strike: Float = 0f) {
        val radius = gameRadius * ORB_VISUAL_SCALE
        val hex = if (friendly) ORB_FRIENDLY else ORB_ENEMY
        val hot = if (friendly) 0xd8fbff else 0xffd9a0
        orbLight.colorLinear.set(Colors.hexToLinear(hex))
        orbLight.visible = true
        orbLight.position.set(pos)
        orbLight.intensity = (4.5f + 0.8f * sin(clock * 23f)) * (1f + strike)
        if (!orbShown) orbPrev.set(pos)
        orbShown = true
        val flicker = 1f + 0.06f * sin(clock * 31f) + 0.04f * sin(clock * 17f + 1.3f)
        val beat = 0.5f + 0.5f * sin(clock * 18f)
        particles.sprite(SoftParticles.GLOW_SPRITE, pos, radius * (2.3f + 0.8f * strike * beat), hex, 0.3f + 0.3f * strike, 0f)
        particles.sprite(SoftParticles.PLASMA, pos, radius * 1.55f * flicker, hex, 0.95f, 3f, 1.1f)
        particles.sprite(SoftParticles.PLASMA, pos, radius * 0.75f, hot, 0.7f, 11f, 1.15f)

        setColor(orbCoreMat, hot)
        orbCoreMat.emissiveIntensity = 6f + 6f * strike * beat
        orbCore.visible = true
        orbCore.position.set(pos)
        val core = radius * 0.4f * (1f + 0.08f * sin(clock * 9f))
        orbCore.scale.set(core, core, core)
        for (i in 0..1) {
            val ring = orbRings[i]
            setColor(orbRingMats[i], if (strike > 0.5f && beat > 0.5f) 0xffffff else hex)
            orbRingMats[i].emissiveIntensity = 2.5f + 5f * strike
            ring.visible = true
            ring.position.set(pos)
            val rs = radius * (1.05f + 0.35f * strike * beat + 0.12f * i)
            ring.scale.set(rs, rs, rs)
            val dir = if (i == 0) 1f else -1.3f
            ring.rotX = clock * 2.1f * dir + i * 1.2f
            ring.rotY = clock * 1.3f * dir
            ring.rotZ = clock * 0.7f + i * 0.8f
        }
        if (!friendly && MathUtils.randomBoolean((dt * 40f).coerceAtMost(1f))) {
            randomDir(rnd)
            tmp.set(pos).mulAdd(rnd, radius * 0.9f)
            emit(SoftParticles.SMOKE, tmp, rnd.x * 0.8f, rnd.y * 0.8f + 0.4f, rnd.z * 0.8f, MathUtils.random(0.5f, 0.9f), radius * 0.5f, radius * 1.3f, ORB_SMOKE, 0.38f, -0.3f, 1.5f)
        }
        val mvx = (pos.x - orbPrev.x) / dt.coerceAtLeast(1e-3f)
        val mvy = (pos.y - orbPrev.y) / dt.coerceAtLeast(1e-3f)
        val mvz = (pos.z - orbPrev.z) / dt.coerceAtLeast(1e-3f)
        sparkTimer += dt
        val step = 0.009f
        var k = 0
        while (sparkTimer > step) {
            sparkTimer -= step
            val f = (k++ * step) / dt.coerceAtLeast(step)
            randomDir(rnd)
            tmp.set(pos).add(rnd.x * radius * 0.6f - mvx * dt * f, rnd.y * radius * 0.6f - mvy * dt * f, rnd.z * radius * 0.6f - mvz * dt * f)
            val sp = MathUtils.random(0.6f, 2.2f) * radius
            emit(
                SoftParticles.GLOW, tmp, rnd.x * sp, rnd.y * sp + 0.6f, rnd.z * sp, MathUtils.random(0.18f, 0.4f),
                radius * MathUtils.random(0.3f, 0.5f), radius * 0.05f, if (MathUtils.randomBoolean(0.25f)) hot else hex, 0.38f, -1.5f, 1.2f, 1.1f,
            )
            if (MathUtils.randomBoolean(0.3f)) {
                val ss = MathUtils.random(3f, 7f)
                emit(
                    SoftParticles.SPARK, tmp, rnd.x * ss, rnd.y * ss + 1f, rnd.z * ss, MathUtils.random(0.25f, 0.55f),
                    radius * 0.07f, radius * 0.02f, hot, 1f, 5f, 2.2f, 1.3f,
                )
            }
        }
        orbPrev.set(pos)
    }

    fun hideOrb() {
        orbLight.visible = false
        orbCore.visible = false
        for (r in orbRings) r.visible = false
        orbShown = false
    }

    /** Hot sparks and a flash where a blade connects; [dir] is the push direction of the hit. */
    fun impact(pos: Vector3, dir: Vector3, hex: Int, strength: Float) {
        val n = (10 + strength * 14).toInt()
        for (i in 0 until n) {
            randomDir(rnd).add(dir.x * 1.3f, dir.y * 1.3f + 0.4f, dir.z * 1.3f).nor()
            val sp = MathUtils.random(4f, 11f) * (0.6f + strength * 0.5f)
            emit(SoftParticles.SPARK, pos, rnd.x * sp, rnd.y * sp, rnd.z * sp, MathUtils.random(0.2f, 0.5f), 0.07f + 0.03f * strength, 0.02f, if (i % 3 == 0) 0xffffff else hex, 1f, 16f, 1.6f, 1.4f)
        }
        emit(SoftParticles.GLOW, pos, 0f, 0f, 0f, 0.16f, 0.5f + strength * 0.5f, 1.2f + strength * 1.1f, 0xfff4dc, 0.9f, 0f, 0f, 1.3f)
        for (i in 0 until 4 + (strength * 4).toInt()) {
            randomDir(rnd)
            emit(SoftParticles.GLOW, pos, rnd.x * 2.2f + dir.x * 2f, rnd.y * 2.2f + 0.8f, rnd.z * 2.2f + dir.z * 2f, MathUtils.random(0.3f, 0.6f), 0.35f, 0.08f, hex, 0.6f, -0.8f, 2f)
        }
    }

    /** Steel-on-ward deflection: cold white sparks fanning back toward the attacker. */
    fun clang(pos: Vector3, back: Vector3) {
        for (i in 0 until 16) {
            randomDir(rnd).add(back.x * 1.6f, 0.5f, back.z * 1.6f).nor()
            val sp = MathUtils.random(5f, 12f)
            emit(SoftParticles.SPARK, pos, rnd.x * sp, rnd.y * sp, rnd.z * sp, MathUtils.random(0.15f, 0.4f), 0.06f, 0.015f, if (i % 2 == 0) 0xffffff else WARD_HEX, 1f, 14f, 2f, 1.3f)
        }
        emit(SoftParticles.GLOW, pos, 0f, 0f, 0f, 0.12f, 0.6f, 1.3f, 0xe0f6ff, 0.8f, 0f, 0f, 1.2f)
    }

    /** Embers spiralling into [center] while something charges; [u] is the charge progress 0..1. */
    fun chargeIn(center: Vector3, radius: Float, hex: Int, u: Float, dt: Float) {
        val rate = 30f + 90f * u
        var n = rate * dt + MathUtils.random()
        while (n >= 1f) {
            n -= 1f
            randomDir(rnd)
            val r = radius * MathUtils.random(0.8f, 1.2f)
            tmp.set(center).mulAdd(rnd, r)
            val life = MathUtils.random(0.25f, 0.4f)
            val sp = r / life
            emit(SoftParticles.SPARK, tmp, -rnd.x * sp - rnd.z * 2f, -rnd.y * sp, -rnd.z * sp + rnd.x * 2f, life, 0.06f + 0.04f * u, 0.03f, if (MathUtils.randomBoolean(0.3f)) 0xfff2c0 else hex, 0.9f, 0f, 0f, 1.25f)
        }
        if (MathUtils.randomBoolean(dt * 20f)) emit(SoftParticles.GLOW, center, 0f, 0.4f, 0f, 0.3f, 0.35f + u * 0.5f, 0.1f, hex, 0.5f + 0.4f * u, 0f, 0f, 1.2f)
    }

    /** Sand kicked up at [pos] (on the ground) by something moving with horizontal velocity (vx, vz). */
    fun kickDust(pos: Vector3, vx: Float, vz: Float, amount: Float) {
        tmp.set(pos.x + MathUtils.random(-0.4f, 0.4f), pos.y + 0.25f, pos.z + MathUtils.random(-0.4f, 0.4f))
        emit(
            SoftParticles.SMOKE, tmp, -vx * 0.15f + MathUtils.random(-0.6f, 0.6f), MathUtils.random(0.5f, 1.4f) * amount, -vz * 0.15f + MathUtils.random(-0.6f, 0.6f),
            MathUtils.random(0.7f, 1.2f), 0.35f * amount, 1.1f * amount, DUST_HEX, 0.3f, -0.2f, 1.6f,
        )
    }

    /** Hot exhaust puffing out of a spent sentinel. */
    fun vent(pos: Vector3) {
        emit(SoftParticles.SMOKE, pos, MathUtils.random(-0.4f, 0.4f), MathUtils.random(1.2f, 2.2f), MathUtils.random(-0.4f, 0.4f), MathUtils.random(0.7f, 1.1f), 0.2f, 0.7f, 0x9a8a7a, 0.35f, -0.5f, 1.5f)
        if (MathUtils.randomBoolean(0.5f)) emit(SoftParticles.GLOW, pos, 0f, 1.2f, 0f, 0.3f, 0.18f, 0.05f, 0xff7a30, 0.6f, 0f, 1f)
    }

    /** Hit taken by the player: red-orange flash, sparks scattered along the knockback and a dust kick at the feet. */
    fun hurt(center: Vector3, dir: Vector3) {
        impact(center, dir, 0xff4a2a, 1.4f)
        for (i in 0 until 10) {
            randomDir(rnd)
            tmp.set(center.x, center.y - 0.9f, center.z)
            emit(SoftParticles.SMOKE, tmp, rnd.x * 3f + dir.x * 2f, MathUtils.random(0.6f, 2f), rnd.z * 3f + dir.z * 2f, MathUtils.random(0.8f, 1.3f), 0.4f, 1.4f, DUST_HEX, 0.4f, -0.3f, 2f)
        }
    }

    fun flashShield() {
        shieldFlash = 1f
    }

    fun setShield(center: Vector3?, radius: Float, baseAlpha: Float) {
        if (center == null) {
            shield.visible = false
            return
        }
        shield.visible = true
        shield.position.set(center)
        shield.scale.set(radius, radius, radius)
        shieldMat.opacity = (baseAlpha + shieldFlash * 0.45f).coerceAtMost(0.8f)
        shieldMat.emissiveIntensity = 1.1f + shieldFlash * 2.5f
    }

    fun warnStomp(center: Vector3, radius: Float, progress: Float, dt: Float) {
        stomp[0] = center.x
        stomp[1] = center.z
        stomp[2] = radius
        stomp[3] = 0.3f + 0.7f * progress
        if (MathUtils.randomBoolean(dt * (10f + 30f * progress))) {
            val a = MathUtils.random(MathUtils.PI2)
            val r = radius * MathUtils.random(0.55f, 1f)
            tmp.set(center.x + r * MathUtils.cos(a), 0.12f, center.z + r * MathUtils.sin(a))
            emit(SoftParticles.SPARK, tmp, 0f, 2f + 3f * progress, 0f, 0.55f, 0.32f, 0.06f, 0xff5810, 1f, 6f, intensity = 2f)
        }
    }

    fun clearStomp() { stomp[3] = 0f }

    fun hideLane(index: Int) {
        val lane = lanes[index]
        lane.frame.visible = false
        lane.fill.visible = false
        lane.reach = 0f
    }

    /** Lock the projection at launch. Only the actual path sheds embers, even against a wall. */
    fun updateLane(index: Int, enemy: PracticeEnemy, reach: Float = enemy.lungeReach) {
        val lane = lanes[index]
        val dir = enemy.lungeDir
        val charging = enemy.state == PracticeEnemy.State.TELEGRAPH
        if (charging) {
            lane.origin.set(enemy.pos)
            lane.previous.set(enemy.pos)
            lane.distanceLeft = 0f
            lane.reach = reach
        } else {
            if (lane.reach > 0f) trail(lane, enemy.pos)
            if (enemy.state != PracticeEnemy.State.LUNGE) {
                hideLane(index)
                return
            }
        }
        if (lane.reach < 0.1f) { hideLane(index); return }
        // Only one sentinel can lunge at a time. Let the depression settle after it passes.
        if (!charging) {
            wake[0] = enemy.pos.x
            wake[1] = enemy.pos.z
            wake[2] = 2.4f
            wake[3] = 0.16f
        }
        val alpha = if (charging) 1f else 1f - enemy.lungeU
        val charge = enemy.charge
        val length = lane.reach
        val origin = lane.origin
        val yaw = kotlin.math.atan2(dir.x, dir.z)
        val y = origin.y + 0.08f
        lane.frame.apply {
            visible = true
            rotY = yaw
            position.set(origin.x + dir.x * length * 0.5f, y + 0.025f, origin.z + dir.z * length * 0.5f)
            scale.set(LANE_W, 1f, length)
            mat.opacity = alpha * (0.36f + charge * 0.27f)
        }
        lane.fill.apply {
            visible = true
            rotY = yaw
            position.set(lane.frame.position)
            scale.set(lane.frame.scale)
            mat.opacity = alpha * (0.09f + 0.10f * charge)
        }
    }

    // Space embers by metres travelled so low frame rates don't leave holes.
    private fun trail(lane: Lane, pos: Vector3) {
        val distance = lane.previous.dst(pos)
        if (distance <= 0f) return
        while (lane.distanceLeft < distance) {
            tmp.set(lane.previous).lerp(pos, lane.distanceLeft / distance)
            tmp.add(MathUtils.random(-0.4f, 0.4f), 0.12f, MathUtils.random(-0.4f, 0.4f))
            emit(SoftParticles.GLOW, tmp, 0f, 0.04f, 0f, MathUtils.random(2.4f, 3.6f),
                0.32f, 0.09f, 0xff5018, 0.88f, intensity = 1.6f)
            emit(SoftParticles.SPARK, tmp, MathUtils.random(-0.2f, 0.2f), MathUtils.random(0.15f, 0.55f),
                MathUtils.random(-0.2f, 0.2f), MathUtils.random(1.6f, 3f), 0.095f, 0.02f, 0xff9a34, 1f, drag = 0.45f)
            lane.distanceLeft += 0.18f
        }
        lane.distanceLeft -= distance
        lane.previous.set(pos)
    }

    fun setChain(from: Vector3?, to: Vector3?, progress: Float, time: Float, start: Float = 0f) {
        if (from == null || to == null || progress <= 0.001f || start >= 0.999f) {
            for (b in links) b.visible = false
            chainTip.visible = false
            return
        }
        val end = progress.coerceIn(0f, 1f)
        charged.emissiveIntensity = 1.65f + 0.75f * sin(time * 7f)
        for (i in links.indices) {
            val lo = maxOf(start, i.toFloat() / CHAIN_LINKS)
            val hi = minOf(end, (i + 1f) / CHAIN_LINKS)
            val link = links[i]
            link.visible = hi - lo > 0.0001f
            if (!link.visible) continue

            val u = (lo + hi) * 0.5f
            chainPoint(from, to, u, link.position)
            // The curve derivative gives both the orientation and the local link spacing.
            tangent.set(to).sub(from)
            tangent.y -= ColossusFight.CHAIN_SAG * 4f * (1f - 2f * u)
            val pitch = tangent.len() * (hi - lo)
            val twist = (i % 2) * MathUtils.PI * 0.5f + 0.35f + 0.15f * sin(time * 4f - u * 8f)
            linkTwist.setFromAxisRad(Vector3.Y, twist)
            link.quaternion.setFromCross(Vector3.Y, tangent.nor()).mul(linkTwist)
            link.scale.set(pitch * 0.32f, pitch * 0.66f, pitch * 0.46f)
        }
        chainTip.visible = end > start
        chainPoint(from, to, end, chainTip.position)
        chainTip.rotY = time * 4f
        chainTip.scale.set(0.39f, 0.6f, 0.39f)
    }

    fun setBeam(base: Vector3?, height: Float, alpha: Float) {
        if (base == null || alpha <= 0.01f) {
            beam.visible = false
            return
        }
        beam.visible = true
        beam.position.set(base.x, height * 0.5f, base.z)
        beam.scale.set(0.55f, height, 0.55f)
        beamMat.opacity = alpha
    }

    fun spawnWave(center: Vector3) {
        val w = waves.firstOrNull { !it.alive } ?: waves.first()
        w.alive = true
        w.hitDone = false
        w.passCue = false
        w.radius = 4.2f
        w.center.set(center.x, 0f, center.z)
        w.dustTimer = 0f
        repeat(54) {
            val a = MathUtils.random(MathUtils.PI2)
            val x = MathUtils.cos(a)
            val z = MathUtils.sin(a)
            tmp.set(center.x + x * 4f, 0.3f, center.z + z * 4f)
            emit(SoftParticles.SPARK, tmp, x * 9f, MathUtils.random(3f, 12f), z * 9f,
                0.85f, 0.34f, 0.06f, 0xff5814, 1f, 18f, 0.7f, 2.5f)
        }
        for (i in 0 until 60) {
            val a = MathUtils.random(MathUtils.PI2)
            val sp = MathUtils.random(4f, 14f)
            tmp.set(center.x + MathUtils.cos(a) * 3.5f, 0.6f, center.z + MathUtils.sin(a) * 3.5f)
            emit(SoftParticles.SMOKE, tmp, MathUtils.cos(a) * sp, MathUtils.random(1.5f, 6f), MathUtils.sin(a) * sp, MathUtils.random(1.6f, 2.8f), 1.2f, 3.6f, DUST_HEX, 0.42f, -0.2f, 1.3f)
        }
        for (i in 0 until 30) {
            val a = MathUtils.random(MathUtils.PI2)
            val sp = MathUtils.random(5f, 12f)
            tmp.set(center.x + MathUtils.cos(a) * 3f, 0.6f, center.z + MathUtils.sin(a) * 3f)
            emit(SoftParticles.SMOKE, tmp, MathUtils.cos(a) * sp, MathUtils.random(7f, 14f), MathUtils.sin(a) * sp, MathUtils.random(1.0f, 1.6f), 0.16f, 0.12f, CHIP_HEX, 1f, 22f, 0.3f)
        }
    }

    /** Ground ripple for the terrain shader: (x, z, radius, amplitude) per wave. */
    fun updateGround(ground: InfiniteGround) {
        stomp.copyInto(ground.stomp)
        wake.copyInto(ground.wake)
        val out = ground.ripples
        for (i in 0 until MAX_WAVES) {
            val w = waves[i]
            val amp = if (w.alive) waveAmp(w) else 0f
            out[i * 4] = w.center.x
            out[i * 4 + 1] = w.center.z
            out[i * 4 + 2] = w.radius
            out[i * 4 + 3] = amp
        }
    }

    private fun waveAmp(w: Wave): Float {
        val fade = (1f - w.radius / WAVE_MAX).coerceIn(0f, 1f)
        return WAVE_RIPPLE * fade * (w.radius / 9f).coerceIn(0f, 1f)
    }

    private fun waveDust(w: Wave, dt: Float, fade: Float) {
        w.dustTimer += dt
        val toFocus = kotlin.math.atan2(focus.z - w.center.z, focus.x - w.center.x)
        while (w.dustTimer > 0.016f) {
            w.dustTimer -= 0.016f
            val crest = waveAmp(w)
            repeat(3) { k ->
                val a = if (k < 2) toFocus + MathUtils.random(-0.5f, 0.5f) * (12f / w.radius.coerceAtLeast(12f)) * 2f else MathUtils.random(MathUtils.PI2)
                val ca = MathUtils.cos(a)
                val sa = MathUtils.sin(a)
                tmp.set(w.center.x + ca * w.radius, crest + 0.3f, w.center.z + sa * w.radius)
                emit(SoftParticles.SMOKE, tmp, ca * WAVE_SPEED * 0.5f, MathUtils.random(1.5f, 4f), sa * WAVE_SPEED * 0.5f, MathUtils.random(0.8f, 1.4f), 0.8f, 2.4f * (0.5f + fade), DUST_HEX, 0.34f * (0.4f + 0.6f * fade), -0.2f, 1.9f)
                emit(SoftParticles.SPARK, tmp, ca * WAVE_SPEED, MathUtils.random(2f, 6f), sa * WAVE_SPEED,
                    0.42f, 0.34f, 0.08f, if (k == 0) 0xffb32a else 0xff4010, 1f, 14f, 0.6f, 2.4f)
                if (k == 0) emit(SoftParticles.SMOKE, tmp, ca * WAVE_SPEED * 0.6f, MathUtils.random(5f, 9f), sa * WAVE_SPEED * 0.6f, MathUtils.random(0.6f, 1.0f), 0.12f, 0.1f, CHIP_HEX, 1f, 22f, 0.2f)
            }
        }
    }

    /** Breaks something into tumbling pieces. [palette] picks from the SHARD_* material indices. */
    fun shatter(pos: Vector3, count: Int, palette: IntArray, speed: Float, size: Float) {
        var spawned = 0
        for (s in shards) {
            if (spawned >= count) break
            if (s.alive || s.mat !in palette) continue
            val n = s.node
            s.alive = true
            s.age = 0f
            s.life = MathUtils.random(2.4f, 3.6f)
            s.size = size * MathUtils.random(0.55f, 1.25f)
            val ang = MathUtils.random(MathUtils.PI2)
            val sp = speed * MathUtils.random(0.5f, 1.2f)
            s.vel.set(MathUtils.cos(ang) * sp, speed * MathUtils.random(0.6f, 1.5f), MathUtils.sin(ang) * sp)
            s.spin.set(MathUtils.random(-9f, 9f), MathUtils.random(-9f, 9f), MathUtils.random(-9f, 9f))
            n.position.set(pos).add(MathUtils.random(-0.4f, 0.4f), MathUtils.random(-0.5f, 0.5f), MathUtils.random(-0.4f, 0.4f))
            n.rotX = MathUtils.random(MathUtils.PI2)
            n.rotY = MathUtils.random(MathUtils.PI2)
            n.rotZ = 0f
            n.visible = true
            val k = s.size
            n.scale.set(k, k * MathUtils.random(0.45f, 1f), k * MathUtils.random(0.8f, 1.6f))
            spawned++
        }
    }

    fun burst(pos: Vector3, maxR: Float, life: Float, hex: Int = 0xffa040) {
        val sandy = hex == SAND_HEX
        if (sandy) {
            for (i in 0 until (8 + maxR * 4).toInt().coerceAtMost(40)) {
                val a = MathUtils.random(MathUtils.PI2)
                val sp = maxR * MathUtils.random(0.8f, 2.2f)
                emit(SoftParticles.SMOKE, pos, MathUtils.cos(a) * sp, MathUtils.random(0.8f, 2.5f), MathUtils.sin(a) * sp, MathUtils.random(0.9f, 1.6f), maxR * 0.18f, maxR * 0.5f, DUST_HEX, 0.42f, -0.2f, 2.2f)
            }
            return
        }
        emit(SoftParticles.GLOW, pos, 0f, 0f, 0f, life * 0.45f, maxR * 0.35f, maxR * 0.95f, hex, 0.85f, 0f, 0f, 1.3f)
        emit(SoftParticles.GLOW, pos, 0f, 0f, 0f, life * 0.25f, maxR * 0.2f, maxR * 0.5f, 0xfff4e0, 0.8f, 0f, 0f, 1.3f)
        for (i in 0 until (10 + maxR * 4).toInt().coerceAtMost(60)) {
            randomDir(rnd)
            val sp = maxR * MathUtils.random(1.6f, 4f)
            emit(SoftParticles.SPARK, pos, rnd.x * sp, rnd.y * sp + 1f, rnd.z * sp, life * MathUtils.random(0.6f, 1.2f), 0.06f + maxR * 0.012f, 0.02f, if (i % 3 == 0) 0xfff4dc else hex, 1f, 9f, 1.8f, 1.3f)
        }
        for (i in 0 until (5 + maxR * 1.5f).toInt().coerceAtMost(24)) {
            randomDir(rnd)
            val sp = maxR * MathUtils.random(0.5f, 1.3f)
            emit(SoftParticles.GLOW, pos, rnd.x * sp, rnd.y * sp + 0.5f, rnd.z * sp, life * MathUtils.random(0.9f, 1.6f), maxR * 0.16f, maxR * 0.05f, hex, 0.55f, -0.6f, 2.4f, 1.1f)
        }
    }

    private fun updateShards(dt: Float) {
        for (s in shards) {
            if (!s.alive) continue
            s.age += dt
            if (s.age >= s.life) {
                s.alive = false
                s.node.visible = false
                continue
            }
            val n = s.node
            s.vel.y -= SHARD_GRAVITY * dt
            n.position.mulAdd(s.vel, dt)
            n.rotX += s.spin.x * dt
            n.rotY += s.spin.y * dt
            n.rotZ += s.spin.z * dt
            val floor = s.size * 0.25f
            if (n.position.y < floor) {
                n.position.y = floor
                if (s.vel.y < -1.2f) s.vel.y = -s.vel.y * 0.35f else s.vel.y = 0f
                s.vel.x *= 0.7f
                s.vel.z *= 0.7f
                s.spin.scl(0.6f)
            }
            val left = s.life - s.age
            if (left < 0.6f) {
                val k = left / 0.6f
                n.scale.set(s.size * k, s.size * 0.6f * k, s.size * 1.2f * k)
            }
        }
    }

    fun update(dt: Float) {
        wake[3] = (wake[3] - dt * 0.42f).coerceAtLeast(0f)
        clock += dt
        updateShards(dt)
        particles.update(dt)
        shieldFlash = (shieldFlash - dt * 2.2f).coerceAtLeast(0f)
        for (w in waves) {
            if (!w.alive) continue
            w.radius += WAVE_SPEED * dt
            if (w.radius > WAVE_MAX) {
                w.alive = false
                continue
            }
            val fade = (1f - (w.radius / WAVE_MAX)).coerceIn(0f, 1f)
            waveDust(w, dt, fade)
        }
    }

    override fun dispose() {
        for (m in meshes) m.dispose()
        particles.dispose()
    }

    companion object {
        const val ORB_ENEMY = 0xff6a1a
        const val ORB_SMOKE = 0x2a0c06
        const val ORB_VISUAL_SCALE = 1.7f
        const val ORB_FRIENDLY = 0x6cf0ff
        const val WAVE_SPEED = 19f
        const val WAVE_MAX = 150f
        const val WAVE_RIPPLE = 1.05f
        const val MAX_WAVES = 4
        const val MAX_LANES = 6
        private const val LANE_W = 1.5f
        private const val SAND_HEX = 0xd9b078
        private const val WARD_HEX = 0x9fe4ff
        private const val DUST_HEX = 0xb08a5e
        private const val CHIP_HEX = 0x5a4632
        private const val CHAIN_LINKS = 48

        fun chainPoint(from: Vector3, to: Vector3, u: Float, out: Vector3): Vector3 =
            out.set(from).lerp(to, u).also { it.y -= ColossusFight.CHAIN_SAG * 4f * u * (1f - u) }
        private const val MAX_SHARDS = 140
        private const val SHARD_GRAVITY = 20f
        const val SHARD_STONE = 0
        const val SHARD_DARK = 1
        const val SHARD_GOLD = 2
        const val SHARD_EMBER = 3
    }
}
