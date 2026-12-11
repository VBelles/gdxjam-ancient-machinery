package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.ancient.player.CloakPhysics
import jam.ancient.player.Player
import jam.ancient.player.PlayerState
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Mysterious, organic hooded rogue silhouette:
 * - Sculpted deep pointed cowl/hood completely shrouding the face in shadow
 * - Draped pleated traveling robe & enveloping shoulder mantle (no rigid doll torso)
 * - High-res 9x12 Verlet cloth travel cloak billowing in the valley wind
 */
class PlayerRenderer : Disposable {
    private val hood = buildRogueHoodMesh()
    private val robe = buildDrapedRobeMesh()
    private val blade = loadObjMesh("models/relic_sword.obj", smoothThresholdDeg = 0f)
    private val slashArc = buildSlashArcMesh()
    private val bladeGlowQuad = quadMesh()
    private val sphere = sphereMesh(10, 14)
    private val limbCapsule = capsuleMesh(10, 4)
    private val bodyShader = shader(BODY_VERTEX, BODY_FRAGMENT)
    private val slashShader = shader(SLASH_VERTEX, SLASH_FRAGMENT)
    private val bladeGlowShader = shader(BLADE_GLOW_VERTEX, BLADE_GLOW_FRAGMENT)

    private val cloak = CloakPhysics()
    private val cloakMesh = buildCloakMesh()
    private val cloakVerts = FloatArray(CloakPhysics.COUNT * 8)
    private val cloakShader = shader(CLOAK_VERTEX, CLOAK_FRAGMENT)

    private val bodyTransform = Matrix4()
    private val partTransform = Matrix4()
    private val bladeTransform = Matrix4()
    private val bladeBase = Vector3()
    private val bladeTip = Vector3()
    private val bladeMid = Vector3()
    private val bladeAxis = Vector3()
    private val bladeSide = Vector3()
    private val bladeView = Vector3()

    fun resetCloak(player: Player) {
        buildBodyMatrix(player)
        cloak.reset(bodyTransform)
    }

    fun update(dt: Float, player: Player, time: Float) {
        buildBodyMatrix(player)
        cloak.update(dt, bodyTransform, time)
    }

    fun renderShadow(shadow: ShadowMapper, player: Player) {
        buildBodyMatrix(player)
        val airborne = player.state == PlayerState.FREE && (player.velocity.y > 1.5f || player.airTime > 0.12f)
        val bob = if (!airborne) kotlin.math.abs(sin(player.animPhase)) * 0.045f * player.moveRatio else 0f
        val swing = sin(player.animPhase) * 0.62f * player.moveRatio
        val sh = shadow.modelDepthShader
        sh.bind()
        sh.setUniformMatrix("u_lightProjView", shadow.lightProjView)

        // Render player shadow double-sided (including boots & foot contact base) so the shadow anchors
        // directly to the character's feet with zero Peter-Panning / floating gap!
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        partTransform.set(bodyTransform).translate(0f, -0.02f + bob, 0f)
        sh.setUniformMatrix("u_model", partTransform)
        robe.render(sh, GL20.GL_TRIANGLES)

        partTransform.set(bodyTransform).translate(0f, 0.36f + bob, -0.01f).scale(0.34f, 0.19f, 0.27f)
        sh.setUniformMatrix("u_model", partTransform)
        sphere.render(sh, GL20.GL_TRIANGLES)

        partTransform.set(bodyTransform).translate(0f, 0.44f + bob, 0.02f)
        sh.setUniformMatrix("u_model", partTransform)
        hood.render(sh, GL20.GL_TRIANGLES)

        // Striding legs/boots + grounded foot contact shadow anchor
        val leftLegPitch = if (airborne) -0.45f else swing * 0.85f
        val rightLegPitch = if (airborne) 0.25f else -swing * 0.85f
        partTransform.set(bodyTransform).translate(-0.11f, -0.26f + bob, 0f).rotateRad(Vector3.X, leftLegPitch).translate(0f, -0.28f, 0f).scale(0.11f, 0.58f, 0.11f)
        sh.setUniformMatrix("u_model", partTransform)
        limbCapsule.render(sh, GL20.GL_TRIANGLES)

        partTransform.set(bodyTransform).translate(0.11f, -0.26f + bob, 0f).rotateRad(Vector3.X, rightLegPitch).translate(0f, -0.28f, 0f).scale(0.11f, 0.58f, 0.11f)
        sh.setUniformMatrix("u_model", partTransform)
        limbCapsule.render(sh, GL20.GL_TRIANGLES)

        if (!airborne) {
            partTransform.set(bodyTransform).translate(0f, -0.78f, 0f).scale(0.34f, 0.16f, 0.34f)
            sh.setUniformMatrix("u_model", partTransform)
            sphere.render(sh, GL20.GL_TRIANGLES)
        }
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    fun render(camera: Camera, player: Player, time: Float, shadow: ShadowMapper? = null) {
        buildBodyMatrix(player)

        // 1. Mysterious hooded rogue figure
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        bodyShader.bind()
        bodyShader.setUniformMatrix("u_projView", camera.combined)
        bodyShader.setUniformf("u_camPos", camera.position)
        bodyShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        bodyShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        bodyShader.setUniformf("u_time", time)
        bodyShader.setUniformf("u_emissive", 0f)
        bodyShader.setUniformf("u_emissiveColor", 1.24f, 0.68f, 0.22f)
        shadow?.bindToShader(bodyShader)

        val swing = sin(player.animPhase) * 0.62f * player.moveRatio
        val airborne = player.state == PlayerState.FREE && (player.velocity.y > 1.5f || player.airTime > 0.12f)
        val bob = if (!airborne) kotlin.math.abs(sin(player.animPhase)) * 0.045f * player.moveRatio else 0f

        // Iconic Journey-inspired rich crimson-scarlet traveler's robe & hood with gold trim
        drawPart(robe, 0f, -0.02f + bob, 0f, 1f, 1f, 1f, 0f, 0.52f, 0.12f, 0.11f)
        drawPart(sphere, 0f, 0.36f + bob, -0.01f, 0.34f, 0.19f, 0.27f, 0f, 0.68f, 0.14f, 0.12f)

        // Deep pointed rogue hood shrouding the entire head & face!
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        drawPart(hood, 0f, 0.44f + bob, 0.02f, 1f, 1f, 1f, 0f, 0.72f, 0.15f, 0.12f)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)

        // Shadowed void hidden deep inside the hood opening (mysterious faceless silhouette)
        drawPart(sphere, 0f, 0.57f + bob, 0.02f, 0.135f, 0.155f, 0.14f, 0f, 0.015f, 0.015f, 0.02f)

        // Subtle cloaked sleeves tucked near the silhouette (both arms animate reaching & hoisting during blade pull!)
        val pull = player.pullAnim
        val leftArmPitch: Float
        val rightArmPitch: Float
        if (pull >= 0f) {
            // 0..0.32 reach forward to hilt (-1.35 rad), 0.32..0.72 strain upward (-2.15 rad), 0.72..1.0 hoist overhead (-2.85 rad)!
            val p = when {
                pull < 0.32f -> MathUtils.lerp(-0.2f, -1.35f, pull / 0.32f)
                pull < 0.72f -> MathUtils.lerp(-1.35f, -2.18f, (pull - 0.32f) / 0.40f)
                else -> MathUtils.lerp(-2.18f, -2.88f, ((pull - 0.72f) / 0.28f).coerceIn(0f, 1f))
            }
            leftArmPitch = p
            rightArmPitch = p
        } else if (player.isDraggingBlock) {
            // Both arms reached forward gripping the heavy stone Rune Cube!
            leftArmPitch = -1.32f
            rightArmPitch = -1.32f
        } else {
            leftArmPitch = if (airborne) -1.1f else -swing * 0.65f
            rightArmPitch = when {
                player.isAttacking -> -1.45f
                airborne -> -1.1f
                else -> swing * 0.65f
            }
        }
        drawLimb(-0.22f, 0.30f + bob, 0.02f, 0.068f, 0.25f, leftArmPitch, 0.13f, 0.12f, 0.125f)
        drawLimb(0.22f, 0.30f + bob, 0.02f, 0.068f, 0.25f, rightArmPitch, 0.13f, 0.12f, 0.125f)

        // Ancient Relic Blade (held low at right side, or whipped dramatically through a 140-deg arc on slash!)
        if (player.hasWeapon) {
            drawBlade(player, bob)
        }

        // Dark boots striding beneath the swaying robe hem
        val leftLegPitch = if (airborne) -0.45f else swing * 0.85f
        val rightLegPitch = if (airborne) 0.25f else -swing * 0.85f
        drawLimb(-0.11f, -0.26f + bob, 0f, 0.072f, 0.28f, leftLegPitch, 0.08f, 0.08f, 0.085f)
        drawLimb(0.11f, -0.26f + bob, 0f, 0.072f, 0.28f, rightLegPitch, 0.08f, 0.08f, 0.085f)

        // 2. Dynamic Verlet physics travel cloak (double-sided woven cloth with tattered hem)
        uploadCloakVertices()
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        cloakShader.bind()
        cloakShader.setUniformMatrix("u_projView", camera.combined)
        cloakShader.setUniformf("u_camPos", camera.position)
        cloakShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        cloakShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        cloakShader.setUniformf("u_time", time)
        shadow?.bindToShader(cloakShader)
        cloakMesh.render(cloakShader, GL20.GL_TRIANGLES)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    /** Additive blade compass glow & sword slash arc trail (called after SkyRenderer so sky never erases them!). */
    fun renderTransparent(camera: Camera, player: Player, time: Float) {
        if (!player.hasWeapon) return
        val airborne = player.state == PlayerState.FREE && (player.velocity.y > 1.5f || player.airTime > 0.12f)
        val bob = if (!airborne) kotlin.math.abs(sin(player.animPhase)) * 0.045f * player.moveRatio else 0f
        if (player.pullAnim < 0.70f && player.colossusResonance > 0.01f) {
            renderBladeGlow(camera, player, time)
        }
        if (player.isAttacking) {
            renderSlashArc(camera, player, bob)
        }
    }

    private fun drawBlade(player: Player, bob: Float) {
        val pull = player.pullAnim
        if (pull >= 0.70f) {
            // Heroic two-handed overhead raise right as the rogue wrenches the Relic Blade free from the stone!
            val hoist = ((pull - 0.70f) / 0.30f).coerceIn(0f, 1f)
            val ease = hoist * hoist * (3f - 2f * hoist)
            partTransform.set(bodyTransform)
                .translate(0f, 0.72f + ease * 0.36f, 0.36f - ease * 0.14f)
                .rotateRad(Vector3.X, MathUtils.lerp(0.25f, -0.08f, ease))
            bladeTransform.set(partTransform)
            bodyShader.setUniformMatrix("u_model", partTransform)
            // Blazing forged-gold & ember glow as the blade awakens in the rogue's hands!
            bodyShader.setUniformf("u_color", 1.85f, 0.92f, 0.42f)
            blade.render(bodyShader, GL20.GL_TRIANGLES)
            return
        }
        if (player.isAttacking) {
            val p = player.attackProgress
            val ease = 1f - (1f - p) * (1f - p)
            when (player.attackStep) {
                0 -> { // Wide horizontal right -> left cleave
                    val yaw = MathUtils.lerp(-1.55f, 1.45f, ease)
                    partTransform.set(bodyTransform)
                        .translate(0f, 0.18f + bob, 0.15f)
                        .rotateRad(Vector3.Y, yaw)
                        .rotateRad(Vector3.X, MathUtils.HALF_PI - 0.18f)
                        .translate(0f, 0.45f, 0f)
                }
                1 -> { // Reverse left -> right sweep
                    val yaw = MathUtils.lerp(1.45f, -1.55f, ease)
                    partTransform.set(bodyTransform)
                        .translate(0f, 0.22f + bob, 0.15f)
                        .rotateRad(Vector3.Y, yaw)
                        .rotateRad(Vector3.X, MathUtils.HALF_PI + 0.12f)
                        .translate(0f, 0.45f, 0f)
                }
                else -> { // Airborne overhead downward jump cleave!
                    val pitch = MathUtils.lerp(-1.1f, 2.25f, ease)
                    partTransform.set(bodyTransform)
                        .translate(0.18f, 0.36f + bob, 0.12f)
                        .rotateRad(Vector3.X, pitch)
                        .translate(0f, 0.48f, 0f)
                }
            }
        } else {
            // Held low at the rogue's right side ready to strike
            partTransform.set(bodyTransform)
                .translate(0.28f, -0.04f + bob, 0.18f)
                .rotateRad(Vector3.X, 0.92f)
                .rotateRad(Vector3.Z, -0.18f)
        }
        bladeTransform.set(partTransform)
        val res = player.colossusResonance
        bodyShader.setUniformMatrix("u_model", partTransform)
        // Gleaming antique bronze-steel that warms into a soft golden-amber glow when heading toward the Colossus!
        bodyShader.setUniformf(
            "u_color",
            MathUtils.lerp(0.62f, 0.96f, res),
            MathUtils.lerp(0.50f, 0.66f, res),
            MathUtils.lerp(0.36f, 0.28f, res),
        )
        bodyShader.setUniformf("u_emissive", res * 0.72f)
        blade.render(bodyShader, GL20.GL_TRIANGLES)
        bodyShader.setUniformf("u_emissive", 0f)
    }

    private fun renderBladeGlow(camera: Camera, player: Player, time: Float) {
        val res = player.colossusResonance
        bladeBase.set(0f, 0.04f, 0f).mul(bladeTransform)
        bladeTip.set(0f, 1.76f, 0f).mul(bladeTransform)
        bladeMid.set(bladeBase).add(bladeTip).scl(0.5f)
        bladeAxis.set(bladeTip).sub(bladeBase)
        if (bladeAxis.len2() < 1e-4f) return
        bladeAxis.nor()
        bladeView.set(bladeMid).sub(camera.position)
        bladeSide.set(bladeAxis).crs(bladeView)
        if (bladeSide.len2() < 1e-5f) {
            bladeSide.set(camera.direction).crs(camera.up)
        }
        bladeSide.nor()

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE)

        bladeGlowShader.bind()
        bladeGlowShader.setUniformMatrix("u_projView", camera.combined)
        bladeGlowShader.setUniformf("u_base", bladeBase)
        bladeGlowShader.setUniformf("u_tip", bladeTip)
        bladeGlowShader.setUniformf("u_side", bladeSide)
        bladeGlowShader.setUniformf("u_halfWidth", 0.18f + 0.14f * res)
        bladeGlowShader.setUniformf("u_time", time)
        bladeGlowShader.setUniformf("u_intensity", res * 0.48f)
        bladeGlowQuad.render(bladeGlowShader, GL20.GL_TRIANGLES)

        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    private fun renderSlashArc(camera: Camera, player: Player, bob: Float) {
        val p = player.attackProgress
        val alpha = sin(p * MathUtils.PI)
        if (alpha <= 0.02f) return

        partTransform.set(bodyTransform).translate(0f, 0.18f + bob, 0.18f)
        when (player.attackStep) {
            0 -> partTransform.rotateRad(Vector3.Z, 0.14f)
            1 -> partTransform.rotateRad(Vector3.Z, -0.14f).scale(-1f, 1f, 1f)
            else -> partTransform.rotateRad(Vector3.Z, MathUtils.HALF_PI)
        }

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE)

        slashShader.bind()
        slashShader.setUniformMatrix("u_projView", camera.combined)
        slashShader.setUniformMatrix("u_model", partTransform)
        slashShader.setUniformf("u_progress", p)
        slashShader.setUniformf("u_alpha", alpha)
        slashArc.render(slashShader, GL20.GL_TRIANGLES)

        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    private fun uploadCloakVertices() {
        var o = 0
        for (r in 0 until CloakPhysics.ROWS) {
            val v = r.toFloat() / (CloakPhysics.ROWS - 1)
            for (c in 0 until CloakPhysics.COLS) {
                val idx = r * CloakPhysics.COLS + c
                val u = c.toFloat() / (CloakPhysics.COLS - 1)
                val p = cloak.pos[idx]
                val n = cloak.normals[idx]
                cloakVerts[o++] = p.x; cloakVerts[o++] = p.y; cloakVerts[o++] = p.z
                cloakVerts[o++] = n.x; cloakVerts[o++] = n.y; cloakVerts[o++] = n.z
                cloakVerts[o++] = u; cloakVerts[o++] = v
            }
        }
        cloakMesh.setVertices(cloakVerts)
    }

    private fun buildBodyMatrix(player: Player) {
        // Lean organically forward into runs and sprints!
        val forwardLean = (player.moveRatio * 0.16f).coerceIn(0f, 0.24f)
        bodyTransform.setToTranslation(player.position)
            .rotateRad(Vector3.Y, player.facingYaw)
            .rotateRad(Vector3.X, forwardLean)
    }

    private fun drawPart(
        mesh: Mesh,
        ox: Float, oy: Float, oz: Float,
        sx: Float, sy: Float, sz: Float,
        pitchRad: Float,
        r: Float, g: Float, b: Float,
    ) {
        partTransform.set(bodyTransform).translate(ox, oy, oz).rotateRad(Vector3.X, pitchRad).scale(sx, sy, sz)
        bodyShader.setUniformMatrix("u_model", partTransform)
        bodyShader.setUniformf("u_color", r, g, b)
        mesh.render(bodyShader, GL20.GL_TRIANGLES)
    }

    private fun drawLimb(
        pivotX: Float, pivotY: Float, pivotZ: Float,
        radius: Float, halfLen: Float,
        pitchRad: Float,
        r: Float, g: Float, b: Float,
    ) {
        partTransform.set(bodyTransform)
            .translate(pivotX, pivotY, pivotZ)
            .rotateRad(Vector3.X, pitchRad)
            .translate(0f, -halfLen, 0f)
            .scale(radius, halfLen, radius)
        bodyShader.setUniformMatrix("u_model", partTransform)
        bodyShader.setUniformf("u_color", r, g, b)
        limbCapsule.render(bodyShader, GL20.GL_TRIANGLES)
    }

    override fun dispose() {
        hood.dispose()
        robe.dispose()
        blade.dispose()
        slashArc.dispose()
        bladeGlowQuad.dispose()
        sphere.dispose()
        limbCapsule.dispose()
        bodyShader.dispose()
        slashShader.dispose()
        bladeGlowShader.dispose()
        cloakMesh.dispose()
        cloakShader.dispose()
    }

    private companion object {
        /**
         * Sculpted draped rogue hood: pulls forward over the brow to conceal the face,
         * tapers backward into a mysterious pointed cowl tail, and flares down onto the shoulders.
         */
        /** Ancient tapered broadsword (pommel at Y=-0.35, crossguard at Y=0, tip at Y=+1.65). */
        fun buildAncientBladeMesh(): Mesh {
            val verts = ArrayList<Float>(512)
            val idx = ArrayList<Short>(256)

            fun addBox(cx: Float, cy: Float, cz: Float, hx: Float, hy: Float, hz: Float, tipTaper: Float = 1f) {
                val base = (verts.size / 6).toShort()
                val tx = hx * tipTaper
                val tz = hz * tipTaper
                val p = arrayOf(
                    Vector3(cx - hx, cy - hy, cz - hz), Vector3(cx + hx, cy - hy, cz - hz),
                    Vector3(cx + hx, cy - hy, cz + hz), Vector3(cx - hx, cy - hy, cz + hz),
                    Vector3(cx - tx, cy + hy, cz - tz), Vector3(cx + tx, cy + hy, cz - tz),
                    Vector3(cx + tx, cy + hy, cz + tz), Vector3(cx - tx, cy + hy, cz + tz),
                )
                val faces = arrayOf(
                    intArrayOf(0, 1, 5, 4), intArrayOf(1, 2, 6, 5),
                    intArrayOf(2, 3, 7, 6), intArrayOf(3, 0, 4, 7),
                    intArrayOf(4, 5, 6, 7), intArrayOf(3, 2, 1, 0),
                )
                val e1 = Vector3(); val e2 = Vector3(); val n = Vector3()
                for (f in faces) {
                    val b = (verts.size / 6).toShort()
                    e1.set(p[f[1]]).sub(p[f[0]]); e2.set(p[f[2]]).sub(p[f[0]])
                    n.set(e1).crs(e2).nor()
                    for (vi in f) {
                        verts.add(p[vi].x); verts.add(p[vi].y); verts.add(p[vi].z)
                        verts.add(n.x); verts.add(n.y); verts.add(n.z)
                    }
                    idx.add(b); idx.add((b + 1).toShort()); idx.add((b + 2).toShort())
                    idx.add(b); idx.add((b + 2).toShort()); idx.add((b + 3).toShort())
                }
            }

            // Hilt, ornate crossguard, full blade body, and sharp tapered point
            addBox(0f, -0.18f, 0f, 0.032f, 0.18f, 0.032f)
            addBox(0f, 0.0f, 0f, 0.22f, 0.045f, 0.055f)
            addBox(0f, 0.72f, 0f, 0.068f, 0.70f, 0.022f, tipTaper = 0.72f)
            addBox(0f, 1.56f, 0f, 0.049f, 0.16f, 0.016f, tipTaper = 0.05f)

            return Mesh(true, verts.size / 6, idx.size, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
                setVertices(FloatArray(verts.size) { verts[it] })
                setIndices(ShortArray(idx.size) { idx[it] })
            }
        }

        /** Wide curved energy crescent ribbon in XZ plane for sword slash trails (pos3, uv2). */
        fun buildSlashArcMesh(): Mesh {
            val segs = 20
            val verts = FloatArray((segs + 1) * 2 * 5)
            val idx = ShortArray(segs * 6)
            var v = 0
            var ii = 0
            val rInner = 0.75f
            val rOuter = 2.65f
            for (i in 0..segs) {
                val u = i.toFloat() / segs // 0 = right start, 1 = left end
                val ang = MathUtils.lerp(-1.45f, 1.45f, u)
                val sx = sin(ang); val cz = cos(ang)
                verts[v++] = sx * rInner; verts[v++] = 0f; verts[v++] = cz * rInner; verts[v++] = u; verts[v++] = 0f
                verts[v++] = sx * rOuter; verts[v++] = 0f; verts[v++] = cz * rOuter; verts[v++] = u; verts[v++] = 1f
            }
            for (i in 0 until segs) {
                val a = (i * 2).toShort()
                val b = (a + 1).toShort()
                val c = (a + 2).toShort()
                val d = (a + 3).toShort()
                idx[ii++] = a; idx[ii++] = b; idx[ii++] = c
                idx[ii++] = b; idx[ii++] = d; idx[ii++] = c
            }
            return Mesh(
                true, (segs + 1) * 2, idx.size,
                VertexAttribute.Position(),
                VertexAttribute(Usage.TextureCoordinates, 2, "a_uv"),
            ).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        val SLASH_VERTEX = """
in vec3 a_position;
in vec2 a_uv;
uniform mat4 u_projView;
uniform mat4 u_model;
out vec2 v_uv;
void main() {
    v_uv = a_uv;
    gl_Position = u_projView * u_model * vec4(a_position, 1.0);
}
"""

        val SLASH_FRAGMENT = """
in vec2 v_uv;
uniform float u_progress;
uniform float u_alpha;
out vec4 fragColor;

void main() {
    // Leading bright golden-white blade edge trailing into crimson embers!
    float head = u_progress * 1.15;
    float behind = head - v_uv.x;
    if (behind < 0.0 || behind > 0.65) discard;
    float trail = (1.0 - behind / 0.65);
    trail = trail * trail;
    float radial = smoothstep(0.0, 0.35, v_uv.y) * (1.0 - smoothstep(0.65, 1.0, v_uv.y));
    float edgeGlow = smoothstep(0.55, 0.95, v_uv.y) * 1.3;
    float a = trail * (radial + edgeGlow * 0.45) * u_alpha;
    vec3 col = mix(vec3(1.1, 0.16, 0.05), vec3(1.4, 0.95, 0.55), trail * smoothstep(0.3, 0.9, v_uv.y));
    fragColor = vec4(col, clamp(a, 0.0, 1.0));
}
"""

        fun buildRogueHoodMesh(): Mesh {
            val rings = 10
            val slices = 16
            val vCount = (rings + 1) * (slices + 1)
            val verts = FloatArray(vCount * 6)
            val idx = ShortArray(rings * slices * 6)
            val pts = Array(rings + 1) { Array(slices + 1) { Vector3() } }

            // Profile from collar base (r=0) up over crown (r=6) back to pointed cowl tip (r=10)
            for (r in 0..rings) {
                val t = r.toFloat() / rings
                // Spine path of the hood: rises from neck, arches forward over brow, tapers to pointed tip behind head
                val cy = when {
                    t < 0.55f -> t / 0.55f * 0.30f
                    else -> 0.30f + (t - 0.55f) / 0.45f * 0.08f
                }
                val cz = when {
                    t < 0.45f -> 0.01f + sin(t / 0.45f * MathUtils.PI) * 0.04f
                    else -> 0.01f - ((t - 0.45f) / 0.55f) * 0.30f
                }
                val radX = when {
                    t < 0.25f -> MathUtils.lerp(0.26f, 0.22f, t / 0.25f)
                    t < 0.65f -> MathUtils.lerp(0.22f, 0.16f, (t - 0.25f) / 0.40f)
                    else -> MathUtils.lerp(0.16f, 0.015f, (t - 0.65f) / 0.35f)
                }
                val radZ = when {
                    t < 0.25f -> MathUtils.lerp(0.24f, 0.25f, t / 0.25f)
                    t < 0.65f -> MathUtils.lerp(0.25f, 0.20f, (t - 0.25f) / 0.40f)
                    else -> MathUtils.lerp(0.20f, 0.02f, (t - 0.65f) / 0.35f)
                }

                for (s in 0..slices) {
                    val theta = MathUtils.PI2 * s / slices // theta=0 is +X, pi/2 is +Z (front face)
                    val cx = cos(theta) * radX
                    var zz = sin(theta) * radZ
                    var yy = cy
                    // Pull the front brow lip forward & slightly down so it completely shrouds the face!
                    val frontFactor = kotlin.math.max(0f, sin(theta))
                    if (t in 0.15f..0.72f) {
                        val brow = sin(((t - 0.15f) / 0.57f) * MathUtils.PI)
                        zz += frontFactor * brow * 0.075f
                        yy -= frontFactor * brow * 0.045f
                    }
                    // Organic fabric folds along the hood sides
                    val fold = 1f + 0.05f * sin(theta * 5f + t * 4f)
                    pts[r][s].set(cx * fold, yy, cz + zz * fold)
                }
            }

            // Compute smooth normals & pack mesh
            val e1 = Vector3(); val e2 = Vector3(); val n = Vector3()
            var v = 0
            for (r in 0..rings) {
                for (s in 0..slices) {
                    val p = pts[r][s]
                    val rPrev = (r - 1).coerceAtLeast(0)
                    val rNext = (r + 1).coerceAtMost(rings)
                    val sPrev = (s - 1 + slices) % slices
                    val sNext = (s + 1) % slices
                    e1.set(pts[r][sNext]).sub(pts[r][sPrev])
                    e2.set(pts[rNext][s]).sub(pts[rPrev][s])
                    n.set(e2).crs(e1)
                    if (n.len2() < 1e-6f) n.set(0f, 1f, 0f) else n.nor()
                    verts[v++] = p.x; verts[v++] = p.y; verts[v++] = p.z
                    verts[v++] = n.x; verts[v++] = n.y; verts[v++] = n.z
                }
            }

            var ii = 0
            val stride = slices + 1
            for (r in 0 until rings) {
                for (s in 0 until slices) {
                    val a = (r * stride + s).toShort()
                    val b = (a + 1).toShort()
                    val c = ((r + 1) * stride + s).toShort()
                    val d = (c + 1).toShort()
                    idx[ii++] = a; idx[ii++] = c; idx[ii++] = b
                    idx[ii++] = b; idx[ii++] = c; idx[ii++] = d
                }
            }
            return Mesh(true, vCount, idx.size, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        /** Draped conical traveling robe with subtle vertical cloth pleats (Y from -0.58 to +0.42). */
        fun buildDrapedRobeMesh(): Mesh {
            val rings = 8
            val slices = 16
            val vCount = (rings + 1) * (slices + 1)
            val verts = FloatArray(vCount * 6)
            val idx = ShortArray(rings * slices * 6)
            val pts = Array(rings + 1) { Array(slices + 1) { Vector3() } }

            for (r in 0..rings) {
                val t = r.toFloat() / rings // 0 = hem, 1 = shoulders
                val y = MathUtils.lerp(-0.74f, 0.42f, t)
                val radX = MathUtils.lerp(0.35f, 0.23f, t) * (1f + 0.07f * sin(t * MathUtils.PI))
                val radZ = MathUtils.lerp(0.31f, 0.19f, t) * (1f + 0.07f * sin(t * MathUtils.PI))
                for (s in 0..slices) {
                    val theta = MathUtils.PI2 * s / slices
                    val pleat = 1f + (1f - t) * 0.10f * sin(theta * 7f)
                    pts[r][s].set(cos(theta) * radX * pleat, y, sin(theta) * radZ * pleat)
                }
            }

            val e1 = Vector3(); val e2 = Vector3(); val n = Vector3()
            var v = 0
            for (r in 0..rings) {
                for (s in 0..slices) {
                    val p = pts[r][s]
                    val rPrev = (r - 1).coerceAtLeast(0)
                    val rNext = (r + 1).coerceAtMost(rings)
                    val sPrev = (s - 1 + slices) % slices
                    val sNext = (s + 1) % slices
                    e1.set(pts[r][sNext]).sub(pts[r][sPrev])
                    e2.set(pts[rNext][s]).sub(pts[rPrev][s])
                    n.set(e2).crs(e1)
                    if (n.len2() < 1e-6f) n.set(0f, 1f, 0f) else n.nor()
                    verts[v++] = p.x; verts[v++] = p.y; verts[v++] = p.z
                    verts[v++] = n.x; verts[v++] = n.y; verts[v++] = n.z
                }
            }

            var ii = 0
            val stride = slices + 1
            for (r in 0 until rings) {
                for (s in 0 until slices) {
                    val a = (r * stride + s).toShort()
                    val b = (a + 1).toShort()
                    val c = ((r + 1) * stride + s).toShort()
                    val d = (c + 1).toShort()
                    idx[ii++] = a; idx[ii++] = c; idx[ii++] = b
                    idx[ii++] = b; idx[ii++] = c; idx[ii++] = d
                }
            }
            return Mesh(true, vCount, idx.size, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        fun buildCloakMesh(): Mesh {
            val cols = CloakPhysics.COLS
            val rows = CloakPhysics.ROWS
            val idx = ShortArray((cols - 1) * (rows - 1) * 6)
            var i = 0
            for (r in 0 until rows - 1) {
                for (c in 0 until cols - 1) {
                    val a = (r * cols + c).toShort()
                    val b = (a + 1).toShort()
                    val d = ((r + 1) * cols + c).toShort()
                    val e = (d + 1).toShort()
                    idx[i++] = a; idx[i++] = d; idx[i++] = b
                    idx[i++] = b; idx[i++] = d; idx[i++] = e
                }
            }
            return Mesh(
                false, CloakPhysics.COUNT, idx.size,
                VertexAttribute.Position(),
                VertexAttribute.Normal(),
                VertexAttribute(Usage.TextureCoordinates, 2, "a_uv"),
            ).apply {
                setIndices(idx)
            }
        }

        fun sphereMesh(rings: Int, slices: Int): Mesh {
            val vCount = (rings + 1) * (slices + 1)
            val verts = FloatArray(vCount * 6)
            var v = 0
            for (r in 0..rings) {
                val phi = MathUtils.PI * r / rings
                val sinPhi = sin(phi)
                val cosPhi = cos(phi)
                for (s in 0..slices) {
                    val theta = MathUtils.PI2 * s / slices
                    val x = sinPhi * cos(theta)
                    val y = cosPhi
                    val z = sinPhi * sin(theta)
                    verts[v++] = x; verts[v++] = y; verts[v++] = z
                    verts[v++] = x; verts[v++] = y; verts[v++] = z
                }
            }
            val idx = ShortArray(rings * slices * 6)
            var i = 0
            val stride = slices + 1
            for (r in 0 until rings) {
                for (s in 0 until slices) {
                    val a = (r * stride + s).toShort()
                    val b = (a + 1).toShort()
                    val c = ((r + 1) * stride + s).toShort()
                    val d = (c + 1).toShort()
                    idx[i++] = a; idx[i++] = b; idx[i++] = c
                    idx[i++] = b; idx[i++] = d; idx[i++] = c
                }
            }
            return Mesh(true, vCount, idx.size, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        fun capsuleMesh(slices: Int, capRings: Int): Mesh {
            val totalRings = capRings * 2 + 1
            val vCount = (totalRings + 1) * (slices + 1)
            val verts = FloatArray(vCount * 6)
            var v = 0
            for (r in 0..totalRings) {
                val (y, rad, ny) = when {
                    r <= capRings -> {
                        val phi = (MathUtils.PI * 0.5f) * r / capRings
                        Triple(0.55f + 0.45f * cos(phi), sin(phi), cos(phi))
                    }
                    else -> {
                        val rr = r - capRings - 1
                        val phi = (MathUtils.PI * 0.5f) * (1f + rr.toFloat() / capRings)
                        Triple(-0.55f + 0.45f * cos(phi), sin(phi), cos(phi))
                    }
                }
                for (s in 0..slices) {
                    val theta = MathUtils.PI2 * s / slices
                    val cx = cos(theta); val cz = sin(theta)
                    verts[v++] = rad * cx; verts[v++] = y; verts[v++] = rad * cz
                    val nLen = sqrt(rad * rad + ny * ny).coerceAtLeast(1e-4f)
                    verts[v++] = (rad * cx) / nLen; verts[v++] = ny / nLen; verts[v++] = (rad * cz) / nLen
                }
            }
            val idx = ShortArray(totalRings * slices * 6)
            var i = 0
            val stride = slices + 1
            for (r in 0 until totalRings) {
                for (s in 0 until slices) {
                    val a = (r * stride + s).toShort()
                    val b = (a + 1).toShort()
                    val c = ((r + 1) * stride + s).toShort()
                    val d = (c + 1).toShort()
                    idx[i++] = a; idx[i++] = b; idx[i++] = c
                    idx[i++] = b; idx[i++] = d; idx[i++] = c
                }
            }
            return Mesh(true, vCount, idx.size, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
                setVertices(verts)
                setIndices(idx)
            }
        }

        val BLADE_GLOW_VERTEX = """
in vec3 a_position;
uniform mat4 u_projView;
uniform vec3 u_base;
uniform vec3 u_tip;
uniform vec3 u_side;
uniform float u_halfWidth;
out vec2 v_uv;

void main() {
    float v = a_position.y + 0.5;
    float u = a_position.x * 2.0;
    vec3 spine = mix(u_base, u_tip, v);
    vec3 world = spine + u_side * (u * u_halfWidth);
    v_uv = vec2(u, v);
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val BLADE_GLOW_FRAGMENT = """
in vec2 v_uv;
uniform float u_time;
uniform float u_intensity;
out vec4 fragColor;

void main() {
    float across = abs(v_uv.x);
    float along = smoothstep(0.0, 0.20, v_uv.y) * (1.0 - smoothstep(0.68, 1.0, v_uv.y));
    float core = exp(-across * across * 18.0);
    float halo = exp(-across * across * 4.2) * 0.55;
    float shimmer = 0.86 + 0.14 * sin(v_uv.y * 9.0 - u_time * 4.4);
    float a = (core * 0.62 + halo * 0.45) * along * shimmer * u_intensity;
    if (a < 0.005) discard;
    vec3 col = mix(vec3(1.05, 0.42, 0.10), vec3(1.38, 0.96, 0.48), clamp(core * 1.15, 0.0, 1.0));
    fragColor = vec4(col, clamp(a, 0.0, 0.85));
}
"""

        val BODY_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
uniform mat4 u_projView;
uniform mat4 u_model;
out vec3 v_normal;
out vec3 v_world;
out float v_localY;
void main() {
    vec4 world = u_model * vec4(a_position, 1.0);
    vec3 modelScale = max(vec3(length(u_model[0].xyz), length(u_model[1].xyz), length(u_model[2].xyz)), vec3(0.0001));
    mat3 rotOnly = mat3(u_model[0].xyz / modelScale.x, u_model[1].xyz / modelScale.y, u_model[2].xyz / modelScale.z);
    v_normal = normalize(rotOnly * normalize(a_normal / modelScale));
    v_world = world.xyz;
    v_localY = a_position.y;
    gl_Position = u_projView * world;
}
"""

        val BODY_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in float v_localY;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform vec3 u_color;
uniform float u_time;
uniform float u_emissive;
uniform vec3 u_emissiveColor;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}
${ShadowMapper.GLSL_SHADOW_SAMPLE}

void main() {
    vec3 n = normalize(gl_FrontFacing ? v_normal : -v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    float diff = max(dot(n, u_lightDir), 0.0);
    float shadow = sampleShadow(v_world, n, u_lightDir);
    float sky = 0.5 + 0.5 * n.y;
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 2.6);
    vec3 color = u_color * (diff * shadow * vec3(1.10, 0.94, 0.76) + sky * vec3(0.34, 0.40, 0.48));
    color += vec3(0.22, 0.22, 0.25) * rim * (0.4 + 0.6 * shadow) * step(0.05, dot(u_color, vec3(1.0)));
    if (u_emissive > 0.001) {
        float bladeMask = smoothstep(-0.02, 0.24, v_localY);
        float pulse = 0.86 + 0.14 * sin(u_time * 4.2 - v_localY * 2.4);
        float glow = u_emissive * bladeMask * pulse;
        color = mix(color, u_emissiveColor * (0.85 + 0.35 * rim), clamp(glow, 0.0, 1.0));
    }
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 0.9);
    fragColor = vec4(color, 1.0);
}
"""

        val CLOAK_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec2 a_uv;
uniform mat4 u_projView;
out vec3 v_normal;
out vec3 v_world;
out vec2 v_uv;
void main() {
    v_world = a_position;
    v_normal = a_normal;
    v_uv = a_uv;
    gl_Position = u_projView * vec4(a_position, 1.0);
}
"""

        val CLOAK_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in vec2 v_uv;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}
${ShadowMapper.GLSL_SHADOW_SAMPLE}

void main() {
    // Tattered wind-worn hem cutout along the bottom edge of the rogue's cloak.
    float tear = 0.88 + 0.08 * sin(v_uv.x * 23.0 + 0.7) * cos(v_uv.x * 11.0 - 0.4) + 0.04 * sin(v_uv.x * 47.0);
    if (v_uv.y > tear) discard;

    vec3 n = normalize(gl_FrontFacing ? v_normal : -v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);

    // Vibrant Journey-inspired scarlet traveler cloak with woven gold embroidery along the hem!
    vec3 upperCloth = vec3(0.74, 0.16, 0.12);
    vec3 hemDust = vec3(0.46, 0.16, 0.12);
    vec3 base = mix(upperCloth, hemDust, smoothstep(0.55, 0.95, v_uv.y));

    float trimBand = (1.0 - smoothstep(0.0, 0.032, abs(v_uv.y - 0.78))) * (0.65 + 0.35 * sin(v_uv.x * 48.0));
    base = mix(base, vec3(0.95, 0.78, 0.34), trimBand * 0.85);

    float weave = 0.92 + 0.08 * sin(v_uv.x * 90.0) * sin(v_uv.y * 120.0);
    base *= weave;

    float diff = max(dot(n, u_lightDir) * 0.7 + 0.3, 0.0);
    float shadow = mix(0.35, 1.0, sampleShadow(v_world, n, u_lightDir));
    float sky = 0.5 + 0.5 * n.y;
    float sheen = pow(1.0 - max(dot(n, viewDir), 0.0), 2.3);

    vec3 color = base * (diff * shadow * vec3(1.08, 0.92, 0.76) + sky * vec3(0.34, 0.40, 0.48));
    color += vec3(0.22, 0.16, 0.15) * sheen * shadow;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 0.9);
    fragColor = vec4(color, 1.0);
}
"""
    }
}
