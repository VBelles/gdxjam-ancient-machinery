package jam.colossusawake.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.math.collision.BoundingBox
import com.badlogic.gdx.utils.Disposable
import jam.colossusawake.colossus.Colossus
import jam.colossusawake.colossus.Material
import jam.colossusawake.world.Terrain
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Draws the towering organic volcanic-obsidian colossus using cohesive instanced layers:
 * 1. Interlocking chiseled volcanic basalt crags (`jaggedBasaltMesh`) with smoothed macro anatomical
 *    normals so limbs, curved horns, ribs, and demon skull read as one monolithic living sculpture
 * 2. Forged blackened-bronze platforming terraces, glowing hellfire furnace/jaw embers & head weak point
 * 3. Recessed blackened-iron infernal clockwork gears glowing dimly inside joints & ribcage
 * 4. Piercing slanted demonic hellfire eye glare burning through the valley mist
 */
class ColossusRenderer(private val colossus: Colossus, displayOutput: Boolean = false) : Disposable {
    /** Scales the distance haze; below 1 keeps a far-off Colossus readable as a silhouette. */
    var fogAmount = 1f

    /** 0: fog to the scene fog colour; 1: fog to the sky's horizon haze, so far shapes vanish into the skyline. */
    var hazeMix = 0f

    /** Extra haze thickening toward the feet, so a far Colossus stands in the dust instead of hovering over it. */
    var baseMist = 0f

    /** Overall opacity (0 = invisible, 1 = solid); below 1 uses a depth pre-pass for a clean fade-in over the horizon. */
    var alpha = 1f
    private val rockMeshFull = jaggedBasaltMesh()
    private val rockMeshFar = jaggedBasaltMesh(subdivide = false)
    private val rockMesh get() = if (lowDetail) rockMeshFar else rockMeshFull

    /** Draws the rocks with the coarse mesh; for a Colossus far enough away that the facets can't be seen. */
    var lowDetail = false
    var coarse = false
        set(value) {
            if (field == value) return
            field = value
            ledgeMesh.dispose()
            ledgeMesh = weatheredStoneMesh(if (value) 1 else 2)
            ledgeData = FloatArray(0)
            rebuild()
        }
    private var ledgeMesh = weatheredStoneMesh()
    private val shader = shader(VERTEX, withDisplayOutput(FRAGMENT, displayOutput))

    private val gearMesh = gearMesh(12)
    private val gearShader = shader(GEAR_VERTEX, withDisplayOutput(GEAR_FRAGMENT, displayOutput))
    private var gearCount = 0

    private val eyeQuad = quadMesh()
    private val eyeShader = shader(EYE_VERTEX, withDisplayOutput(EYE_FRAGMENT, displayOutput))

    private val boneMatrices = FloatArray(MAX_BONES * 16)
    private val hitPosUniform = FloatArray(Colossus.MAX_HITS * 4)
    private val hitDirUniform = FloatArray(Colossus.MAX_HITS * 4)
    private var rockData = FloatArray(0)
    private var ledgeData = FloatArray(0)
    private var rockCount = 0
    private var ledgeCount = 0
    private var restingRocks = 0
    private var restingLedges = 0
    private var resting = false
    private val activeRocks get() = if (resting) restingRocks else rockCount
    private val activeLedges get() = if (resting) restingLedges else ledgeCount

    private val boneBoxes = Array(colossus.skeleton.bones.size) { BoundingBox() }
    private val boneBounds = DrawBounds()
    private var rockBones = 0
    private val rockCenter = Vector3()
    private val visibleRocks = RockSubset()

    private val eyePos0 = Vector3()
    private val eyePos1 = Vector3()
    private val eyeMid = Vector3()
    private val chestCore = Vector3()
    private val jawCore = Vector3()
    private val headFwd = Vector3()
    private val camRight = Vector3()
    private val camUp = Vector3()
    private val toCam = Vector3()

    init {
        check(colossus.skeleton.bones.size <= MAX_BONES) { "too many bones: ${colossus.skeleton.bones.size}" }
        buildJointGears()
        rebuild()
    }

    private fun enableInstances(mesh: Mesh, static: Boolean, capacity: Int) {
        mesh.enableInstancedRendering(
            static, capacity,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // localX, localY, localZ, bone
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // material, seed, voxelAO, rockMode
            VertexAttribute(Usage.Generic, 4, "a_inst2"), // macroNx, macroNy, macroNz, ridgeExposure
            VertexAttribute(Usage.Generic, 4, "a_sinFlow"),
            VertexAttribute(Usage.Generic, 4, "a_cosFlow"),
        )
    }

    /** Places recessed blackened-iron infernal gears deep inside the colossus' ribcage, spine & limb joints. */
    private fun buildJointGears() {
        val specs = arrayOf(
            // bone, lx, ly, lz, radius, speed, axisMode (0=Z face, 1=X side)
            floatArrayOf(1f, 0f, 4.4f, -3.5f, 3.4f, -0.22f, 0f),   // deep spine dorsal clockwork
            floatArrayOf(2f, 0f, 6.2f, 3.8f, 3.9f, 0.18f, 0f),     // glowing chest furnace inner cog
            floatArrayOf(2f, 0f, 6.4f, -5.6f, 3.8f, -0.17f, 0f),   // recessed upper-back drive gear
            floatArrayOf(4f, 0.8f, -0.3f, 0f, 3.1f, 0.30f, 1f),    // left shoulder joint gear
            floatArrayOf(9f, -0.8f, -0.3f, 0f, 3.1f, -0.30f, 1f),  // right shoulder joint gear
            floatArrayOf(5f, 0.7f, 0f, 0f, 2.3f, -0.42f, 1f),      // left elbow gear
            floatArrayOf(10f, -0.7f, 0f, 0f, 2.3f, 0.42f, 1f),     // right elbow gear
            floatArrayOf(7f, 0.9f, 0f, 0f, 2.7f, 0.36f, 1f),       // left knee gear
            floatArrayOf(12f, -0.9f, 0f, 0f, 2.7f, -0.36f, 1f),    // right knee gear
            floatArrayOf(8f, 0.7f, 0.3f, 0f, 2.1f, -0.48f, 1f),    // left ankle gear
            floatArrayOf(13f, -0.7f, 0.3f, 0f, 2.1f, 0.48f, 1f),   // right ankle gear
        )
        gearCount = specs.size
        gearMesh.enableInstancedRendering(
            true, specs.size,
            VertexAttribute(Usage.Generic, 4, "a_inst0"),
            VertexAttribute(Usage.Generic, 4, "a_inst1"),
        )
        val gData = FloatArray(specs.size * 8)
        for ((i, sp) in specs.withIndex()) {
            val o = i * 8
            gData[o] = sp[1]; gData[o + 1] = sp[2]; gData[o + 2] = sp[3]; gData[o + 3] = sp[0]
            gData[o + 4] = sp[4]; gData[o + 5] = sp[5]; gData[o + 6] = sp[6]; gData[o + 7] = i * 1.17f
        }
        gearMesh.setInstanceData(gData, 0, gData.size)
    }

    /** Call after changing any voxel part. Computes 3D voxel AO and smoothed macro anatomical normals. */
    fun rebuild() {
        // Instance buffers live on both the CPU and GPU. Count just the shell,
        // keeping separate capacities for the two meshes instead of the full volume.
        var rocks = 0
        var ledges = 0
        for (part in colossus.parts) {
            for (z in 0 until part.sz) for (y in 0 until part.sy) for (x in 0 until part.sx) {
                if (!part.isSurface(x, y, z)) continue
                if (part[x, y, z] == Material.STONE) rocks++ else ledges++
            }
        }
        if (rocks * FLOATS > rockData.size) {
            rockData = FloatArray(rocks * FLOATS)
            for (mesh in arrayOf(rockMeshFull, rockMeshFar)) {
                if (mesh.isInstanced) mesh.disableInstancedRendering()
                enableInstances(mesh, true, rocks)
            }
        }
        if (ledges * FLOATS > ledgeData.size) {
            ledgeData = FloatArray(ledges * FLOATS)
            if (ledgeMesh.isInstanced) ledgeMesh.disableInstancedRendering()
            enableInstances(ledgeMesh, true, ledges)
        }
        rockBones = 0
        visibleRocks.invalidate()
        for (box in boneBoxes) box.inf()
        var ro = 0
        var lo = 0
        val p = Vector3()
        for (part in colossus.parts) {
            // Merge nearby surface stones only. Keep ledges and weak points intact.
            val nx = (part.sx + 2) / 3
            val ny = (part.sy + 2) / 3
            val occupied = if (coarse) BooleanArray(nx * ny * ((part.sz + 2) / 3)) else null
            for (z in 0 until part.sz) for (y in 0 until part.sy) for (x in 0 until part.sx) {
                if (!part.isSurface(x, y, z)) continue
                if (occupied != null && part[x, y, z] == Material.STONE) {
                    val index = (z / 3 * ny + y / 3) * nx + x / 3
                    if (occupied[index]) continue
                    occupied[index] = true
                }
                part.center(x, y, z, p)
                val mat = part[x, y, z]
                val seed = ((x * 73856093) xor (y * 19349663) xor (z * 83492791) xor (part.bone * 2654435)).and(0xffff) / 65535f

                // Baked 3D voxel neighborhood ambient occlusion (26 neighbors) + smoothed 5x5x5 macro normal.
                var occ = 0
                var mnx = 0f
                var mny = 0f
                var mnz = 0f
                for (dz in -2..2) for (dy in -2..2) for (dx in -2..2) {
                    val d2 = dx * dx + dy * dy + dz * dz
                    if (d2 == 0) continue
                    val solid = part[x + dx, y + dy, z + dz] != Material.EMPTY
                    if (solid) {
                        if (dx in -1..1 && dy in -1..1 && dz in -1..1) occ++
                        val w = 1f / d2
                        mnx -= dx * w
                        mny -= dy * w
                        mnz -= dz * w
                    }
                }
                val ao = (1.16f - (occ / 26f) * 0.92f).coerceIn(0.20f, 1.0f)
                val ridge = (1f - occ / 26f).coerceIn(0f, 1f)
                val nLen = sqrt(mnx * mnx + mny * mny + mnz * mnz)
                if (nLen > 1e-4f) {
                    mnx /= nLen; mny /= nLen; mnz /= nLen
                } else {
                    mnx = 0f; mny = 1f; mnz = 0f
                }

                val rock = mat == Material.STONE
                if (rock) {
                    boneBoxes[part.bone].ext(p)
                    rockBones = rockBones or (1 shl part.bone)
                }
                val data = if (rock) rockData else ledgeData
                var offset = if (rock) ro else lo
                data[offset++] = p.x
                data[offset++] = p.y
                data[offset++] = p.z
                data[offset++] = part.bone.toFloat()
                data[offset++] = mat.toFloat()
                data[offset++] = seed
                data[offset++] = ao
                data[offset++] = if (!rock) 0f else if (coarse) 2.45f else 1f
                data[offset++] = mnx
                data[offset++] = mny
                data[offset++] = mnz
                data[offset++] = ridge

                // Local strata and rest rotations never change with the skeleton.
                val flowA = sin(p.x * 0.44f + p.y * 0.28f + p.z * 0.36f)
                val flowB = cos(p.z * 0.48f - p.y * 0.32f + p.x * 0.24f)
                val h1 = (seed * 13.71f) % 1f - 0.5f
                val h2 = (seed * 29.13f) % 1f - 0.5f
                val h3 = (seed * 47.37f) % 1f - 0.5f
                val rx = if (rock) flowA * 0.85f + h1 * 1.15f else h1 * 0.035f
                val ry = if (rock) flowB * 1.15f + h2 * 1.45f else h2 * 0.045f
                val rz = if (rock) (flowA - flowB) * 0.65f + h3 * 1.05f else h3 * 0.035f
                data[offset++] = sin(rx)
                data[offset++] = sin(ry)
                data[offset++] = sin(rz)
                data[offset++] = flowA
                data[offset++] = cos(rx)
                data[offset++] = cos(ry)
                data[offset++] = cos(rz)
                data[offset++] = flowB
                if (rock) ro = offset else lo = offset
            }
        }
        rockCount = ro / FLOATS
        ledgeCount = lo / FLOATS
        restingRocks = partitionResting(rockData, ro)
        restingLedges = partitionResting(ledgeData, lo)
        uploadInstances(colossus.assembly == 0f)
    }

    // Keep potentially visible rubble first. The same seed threshold drives the start of
    // assembly, so restoring the buried instances doesn't make any stones appear at once.
    private fun partitionResting(data: FloatArray, size: Int): Int {
        var next = 0
        for (i in 0 until size step FLOATS) {
            if (data[i + 5] >= REST_FRACTION) continue
            for (j in 0 until FLOATS) {
                val tmp = data[next + j]
                data[next + j] = data[i + j]
                data[i + j] = tmp
            }
            next += FLOATS
        }
        return next / FLOATS
    }

    private fun uploadInstances(dormant: Boolean) {
        resting = dormant
        if (activeRocks > 0) for (m in arrayOf(rockMeshFull, rockMeshFar)) m.setInstanceData(rockData, 0, activeRocks * FLOATS)
        if (activeLedges > 0) ledgeMesh.setInstanceData(ledgeData, 0, activeLedges * FLOATS)
    }

    /** Cull the assembled body by bone. During assembly the stones fly far
     * outside their bone bounds, so that pass must always use the complete mesh. */
    private fun colorRocks(camera: Camera): Mesh? {
        if (activeRocks == 0) return null
        if (colossus.assembly < 1f) return rockMesh

        // Conservative bounds for facet size, jitter, breathing and shader displacement.
        var padding = 2.5f * colossus.cell + 0.2f
        if (colossus.stepAge < 6.8f) padding += 2.8f * colossus.stepStrength
        for (i in 0 until Colossus.MAX_HITS) {
            if (colossus.hitAge[i] < 1.85f) padding += 2.45f * colossus.hitStrength[i]
        }
        var mask = 0
        for (i in boneBoxes.indices) {
            val bit = 1 shl i
            if (rockBones and bit == 0) continue
            boneBounds.update(boneBoxes[i], colossus.skeleton.bones[i].world)
            if (boneBounds.inView(camera, padding)) mask = mask or bit
        }
        if (mask == 0) return null
        // The coarse mesh is cheap enough to avoid rebuilding partial instance
        // buffers, but it can still be skipped entirely when looking away.
        if (lowDetail) return rockMeshFar
        return visibleRocks.select { i ->
            val bone = rockData[i + 3].toInt()
            mask and (1 shl bone) != 0 && camera.frustum.sphereInFrustum(centerOfRock(i), padding)
        }
    }

    private fun centerOfRock(i: Int): Vector3 {
        val bone = rockData[i + 3].toInt()
        return rockCenter.set(rockData[i], rockData[i + 1], rockData[i + 2])
            .mul(colossus.skeleton.bones[bone].world)
    }

    private inner class RockSubset : Disposable {
        private var visibleIndices = IntArray(0)
        private var cachedCount = 0
        private var visibleMesh: Mesh? = null
        private var visibleData = FloatArray(0)

        fun invalidate() { cachedCount = 0 }

        override fun dispose() { visibleMesh?.dispose() }

        inline fun select(include: (Int) -> Boolean): Mesh? {
            if (visibleIndices.size < rockCount) visibleIndices = IntArray(rockCount)
            var count = 0
            var changed = false
            for (i in 0 until rockCount * FLOATS step FLOATS) {
                if (!include(i)) continue
                if (visibleIndices[count] != i) changed = true
                visibleIndices[count++] = i
            }
            if (count == 0 || count == rockCount) {
                cachedCount = 0
                return if (count == 0) null else rockMeshFull
            }
            if (!changed && count == cachedCount) return visibleMesh

            if (visibleData.size < rockCount * FLOATS) {
                visibleMesh?.dispose()
                visibleMesh = jaggedBasaltMesh().also { enableInstances(it, false, rockCount) }
                visibleData = FloatArray(rockCount * FLOATS)
            }
            val mesh = checkNotNull(visibleMesh)
            var size = 0
            for (k in 0 until count) {
                val i = visibleIndices[k]
                for (j in 0 until FLOATS) visibleData[size++] = rockData[i + j]
            }
            mesh.setInstanceData(visibleData, 0, size)
            cachedCount = count
            return mesh
        }
    }

    /** Draws an instanced [mesh]. Its vertex array keeps the divisors of whichever shader drew it last, and the depth and
     *  colour shaders put per-vertex and per-instance attributes on different slots; WebGL then reads normals once per
     *  instance and rejects the draw. So reset the per-vertex slots after binding. */
    private fun draw(mesh: Mesh, s: ShaderProgram) {
        mesh.bind(s)
        Gdx.gl30?.let { gl ->
            for (name in PER_VERTEX) {
                val loc = s.getAttributeLocation(name)
                if (loc >= 0) gl.glVertexAttribDivisor(loc, 0)
            }
        }
        mesh.render(s, GL20.GL_TRIANGLES, 0, mesh.numIndices, false)
        mesh.unbind(s)
    }

    // The ending reuses the living skeleton for every member of the horde.
    // Keep the launch transforms immutable from the first fracture to the credits.
    private val collapseBones = FloatArray(MAX_BONES * 16)
    private val collapseOrigin = Vector3()

    private fun copyBones(out: FloatArray) {
        for ((i, bone) in colossus.skeleton.bones.withIndex()) System.arraycopy(bone.world.`val`, 0, out, i * 16, 16)
    }

    fun captureCollapsePose() {
        copyBones(collapseBones)
        collapseOrigin.set(colossus.position)
    }

    fun render(
        camera: Camera, time: Float, sanctuaryX: Float = 0f, sanctuaryZ: Float = 92f,
        collapseTime: Float = 0f, assembly: Float = colossus.assembly,
    ) {
        if (alpha <= 0.005f) return
        val dormant = assembly == 0f
        if (resting != dormant) uploadInstances(dormant)
        val collapsing = collapseTime > 0f
        val rocks = if (collapsing) rockMesh else colorRocks(camera)
        val fading = alpha < 0.999f
        val bones = colossus.skeleton.bones
        if (!collapsing) copyBones(boneMatrices)
        val transforms = if (collapsing) collapseBones else boneMatrices

        colossus.eyeWorldPos(0, eyePos0)
        colossus.eyeWorldPos(1, eyePos1)
        eyeMid.set(eyePos0).add(eyePos1).scl(0.5f)
        colossus.chestCoreWorldPos(chestCore)
        colossus.jawCoreWorldPos(jawCore)

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)

        for (i in 0 until Colossus.MAX_HITS) {
            val o = i * 4
            hitPosUniform[o] = colossus.hitPos[i].x
            hitPosUniform[o + 1] = colossus.hitPos[i].y
            hitPosUniform[o + 2] = colossus.hitPos[i].z
            hitPosUniform[o + 3] = colossus.hitAge[i]
            hitDirUniform[o] = colossus.hitDir[i].x
            hitDirUniform[o + 1] = colossus.hitDir[i].y
            hitDirUniform[o + 2] = colossus.hitDir[i].z
            hitDirUniform[o + 3] = colossus.hitStrength[i]
        }

        // 1. Interlocking volcanic basalt anatomy + forged-bronze ledges, hellfire furnace & weak point
        fun drawParts() {
            shader.bind()
            shader.setUniformMatrix("u_projView", camera.combined)
            shader.setUniformMatrix4fv("u_bones[0]", transforms, 0, bones.size * 16)
            shader.setUniformf("u_cell", colossus.cell)
            shader.setUniformf("u_time", time)
            shader.setUniformf("u_gaitPhase", colossus.gaitPhase)
            shader.setUniformf("u_stepInfo", colossus.stepOrigin.x, colossus.stepOrigin.y, colossus.stepOrigin.z, colossus.stepAge)
            shader.setUniformf("u_stepStrength", colossus.stepStrength)
            shader.setUniform4fv("u_hitPos[0]", hitPosUniform, 0, hitPosUniform.size)
            shader.setUniform4fv("u_hitDir[0]", hitDirUniform, 0, hitDirUniform.size)
            shader.setUniformi("u_coarse", if (coarse) 1 else 0)
            shader.setUniformf("u_collapseTime", collapseTime)
            shader.setUniformf("u_assembly", assembly)
            shader.setUniformf("u_eyeGlow", if (dormant) 0f else colossus.eyeGlow)
            shader.setUniformf("u_crownExposed", if (colossus.isCrownVulnerable) 1.0f else if (colossus.isTethered) 0.55f else 0.16f)
            shader.setUniformf("u_colossusOrigin", if (collapsing) collapseOrigin else colossus.position)
            shader.setUniformf("u_corePos", colossus.corePos)
            shader.setUniformf("u_sanctuaryXZ", sanctuaryX, sanctuaryZ)
            shader.setUniformf("u_camPos", camera.position)
            shader.setUniformf("u_lightDir", Atmosphere.lightDir)
            shader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
            shader.setUniformf("u_fogAmount", fogAmount)
            shader.setUniformf("u_hazeMix", hazeMix)
            shader.setUniformf("u_baseMist", baseMist, colossus.position.y)
            shader.setUniformf("u_alpha", alpha)
            shader.setUniformf("u_hazeLight", Atmosphere.lightDir)
            shader.setUniformf("u_eyeMid", eyeMid)
            shader.setUniformf("u_chestCore", chestCore)
            shader.setUniformf("u_jawCore", jawCore)
            if (rocks != null) draw(rocks, shader)
            if (activeLedges > 0) draw(ledgeMesh, shader)

            // 2. Recessed blackened-iron infernal clockwork gears inside ribcage & joints
            if (gearCount > 0 && assembly > 0.60f) {
                val gearScale = ((assembly - 0.60f) / 0.36f).coerceIn(0f, 1f)
                gearShader.bind()
                gearShader.setUniformMatrix("u_projView", camera.combined)
                gearShader.setUniformMatrix4fv("u_bones[0]", transforms, 0, bones.size * 16)
                gearShader.setUniformf("u_time", time)
                gearShader.setUniformf("u_gearScale", gearScale)
                gearShader.setUniformf("u_eyeGlow", if (dormant) 0f else colossus.eyeGlow)
                gearShader.setUniformf("u_stepInfo", colossus.stepOrigin.x, colossus.stepOrigin.y, colossus.stepOrigin.z, colossus.stepAge)
                gearShader.setUniformf("u_stepStrength", colossus.stepStrength)
                gearShader.setUniformf("u_camPos", camera.position)
                gearShader.setUniformf("u_lightDir", Atmosphere.lightDir)
                gearShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
                gearShader.setUniformf("u_fogAmount", fogAmount)
                gearShader.setUniformf("u_hazeMix", hazeMix)
                gearShader.setUniformf("u_baseMist", baseMist, colossus.position.y)
                gearShader.setUniformf("u_alpha", alpha)
                gearShader.setUniformf("u_hazeLight", Atmosphere.lightDir)
                draw(gearMesh, gearShader)
            }
        }

        if (fading) {
            Gdx.gl.glColorMask(false, false, false, false)
            Gdx.gl.glDepthMask(true)
            Gdx.gl.glDepthFunc(GL20.GL_LESS)
            Gdx.gl.glDisable(GL20.GL_BLEND)
            drawParts()
            Gdx.gl.glColorMask(true, true, true, true)
            Gdx.gl.glDepthMask(false)
            Gdx.gl.glDepthFunc(GL20.GL_LEQUAL)
            Gdx.gl.glEnable(GL20.GL_BLEND)
            Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA)
            drawParts()
            Gdx.gl.glDisable(GL20.GL_BLEND)
            Gdx.gl.glDepthMask(true)
            Gdx.gl.glDepthFunc(GL20.GL_LESS)
        } else {
            drawParts()
        }
    }

    /** Additive slanted demonic hellfire eye glares that pierce menacingly through the valley fog. */
    fun renderEyeGlow(camera: Camera, time: Float) {
        if (colossus.eyeGlow <= 0.01f || alpha <= 0.01f) return
        colossus.eyeWorldPos(0, eyePos0)
        colossus.eyeWorldPos(1, eyePos1)
        colossus.headForward(headFwd)

        toCam.set(camera.position).sub(eyePos0).nor()
        val facing = ((headFwd.dot(toCam) + 0.18f) / 0.52f).coerceIn(0f, 1f) * colossus.eyeGlow * alpha
        if (facing <= 0.01f) return

        camRight.set(camera.direction).crs(camera.up).nor()
        camUp.set(camRight).crs(camera.direction).nor()

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE)

        eyeShader.bind()
        eyeShader.setUniformMatrix("u_projView", camera.combined)
        eyeShader.setUniformf("u_camRight", camRight)
        eyeShader.setUniformf("u_camUp", camUp)
        eyeShader.setUniformf("u_time", time)
        eyeShader.setUniformf("u_facing", facing)

        for (i in 0..1) {
            val pos = if (i == 0) eyePos0 else eyePos1
            val dist = camera.position.dst(pos)
            val size = 3.2f + (dist * 0.032f).coerceIn(0f, 4.8f)
            eyeShader.setUniformf("u_center", pos.x + headFwd.x * 1.15f, pos.y + headFwd.y * 1.15f, pos.z + headFwd.z * 1.15f)
            eyeShader.setUniformf("u_size", size)
            // Eyes tilt inward into a V-shaped scowl.
            eyeShader.setUniformf("u_eyeSide", if (i == 0) -1f else 1f)
            eyeQuad.render(eyeShader, GL20.GL_TRIANGLES)
        }

        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    override fun dispose() {
        visibleRocks.dispose()
        rockMeshFull.dispose()
        rockMeshFar.dispose()
        ledgeMesh.dispose()
        shader.dispose()
        gearMesh.dispose()
        gearShader.dispose()
        eyeQuad.dispose()
        eyeShader.dispose()
    }

    companion object {
        const val MAX_BONES = 32
        const val FLOATS = 20
        private const val REST_FRACTION = 0.30f

        const val DISPLAY_GLSL = """
vec3 displayEncode(vec3 x) {
    x *= 1.04;
    vec3 c = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
    c = mix(vec3(luma), c, 1.14);
    c = mix(c, c * c * (3.0 - 2.0 * c), 0.16);
    return c * mix(vec3(1.00, 0.96, 0.96), vec3(1.04, 1.00, 0.92), smoothstep(0.18, 0.78, luma));
}

vec3 sceneFog(vec3 color, vec3 worldPos, vec3 camPos, vec3 fogCol, float fogScale) {
    float d = length(camPos - worldPos);
    float f = 1.0 - exp(-0.00005 * d * d);
    return mix(color, fogCol, clamp(f * fogScale, 0.0, 1.0));
}
"""

        private val PER_VERTEX = arrayOf("a_position", "a_normal")

        private const val HORIZON_FOG_GLSL = """
uniform float u_fogAmount;
uniform float u_hazeMix;
uniform vec3 u_hazeLight;
uniform vec2 u_baseMist;
uniform float u_alpha;
float mistAmount(vec3 p) {
    return u_fogAmount * (1.0 + u_baseMist.x * exp(-max(p.y - u_baseMist.y, 0.0) / 15.0));
}
vec3 horizonFog(vec3 worldPos, vec3 camPos, vec3 fog) {
    vec3 t = worldPos - camPos;
    return mix(fog, displayEncode(horizonHaze(normalize(vec3(t.x, 0.0, t.z)), u_hazeLight, fog)), u_hazeMix);
}
"""

        fun withDisplayOutput(src: String, enabled: Boolean): String {
            if (!enabled) return src
            return src
                .replace("void main()", DISPLAY_GLSL + Atmosphere.HORIZON_GLSL + HORIZON_FOG_GLSL + "\nvoid main()")
                .replace("color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, fogScale);", "color = sceneFog(displayEncode(color), v_world, u_camPos, horizonFog(v_world, u_camPos, u_fog), fogScale * mistAmount(v_world));")
                .replace("color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);", "color = sceneFog(displayEncode(color), v_world, u_camPos, horizonFog(v_world, u_camPos, u_fog), mistAmount(v_world));")
                .replace("fragColor = vec4(color, 1.0);", "fragColor = vec4(color, u_alpha);")
        }

        val VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
in vec4 a_inst2;
in vec4 a_sinFlow;
in vec4 a_cosFlow;
uniform mat4 u_projView;
uniform mat4 u_bones[$MAX_BONES];
uniform float u_cell;
uniform float u_time;
uniform float u_gaitPhase;
uniform vec4 u_stepInfo;
uniform float u_stepStrength;
uniform vec4 u_hitPos[${Colossus.MAX_HITS}];
uniform vec4 u_hitDir[${Colossus.MAX_HITS}];
uniform float u_assembly;
uniform float u_collapseTime;
uniform vec3 u_colossusOrigin;
uniform vec3 u_corePos;
uniform vec2 u_sanctuaryXZ;
uniform vec3 u_camPos;
out vec3 v_normal;
out vec3 v_macroN;
out vec3 v_world;
out vec3 v_bonePos;
out vec3 v_local;
out float v_energy;
out float v_ridge;
out float v_buried;
flat out vec4 v_mat;
out vec3 v_facetPos;

${Terrain.GLSL_HEIGHT}

mat3 rotation(vec3 s, vec3 c) {
    float sx = s.x, sy = s.y, sz = s.z;
    float cx = c.x, cy = c.y, cz = c.z;
    return mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy) *
           mat3(1.0, 0.0, 0.0, 0.0, cx, -sx, 0.0, sx, cx) *
           mat3(cz, -sz, 0.0, sz, cz, 0.0, 0.0, 0.0, 1.0);
}

mat3 smallRot(float rx, float ry, float rz) {
    vec3 angles = vec3(rx, ry, rz);
    return rotation(sin(angles), cos(angles));
}

void main() {
    mat4 bone = u_bones[int(a_inst0.w + 0.5)];
    mat3 boneRot = mat3(bone);
    float seed = a_inst1.y;
    bool isRock = a_inst1.w > 0.5;

    float h1 = fract(seed * 13.71);
    float h2 = fract(seed * 29.13);
    float h3 = fract(seed * 47.37);

    // Shared strata field so neighbouring crags line up instead of looking like loose gravel.
    vec3 bp = a_inst0.xyz;
    float flowA = a_sinFlow.w;
    float flowB = a_cosFlow.w;
    float ridge = a_inst2.w;
    mat3 rot = rotation(a_sinFlow.xyz, a_cosFlow.xyz);

    // Generous interlocking basalt crag scale: tightens slightly on sharp horn tips (high ridge) to preserve silhouettes
    float tipTaper = mix(1.0, 0.80, smoothstep(0.55, 0.92, ridge));
    vec3 rockScale = u_cell * tipTaper * vec3(
        1.42 + 0.22 * flowA + 0.14 * h1,
        1.54 + 0.24 * flowB + 0.14 * h2,
        1.40 - 0.18 * flowA + 0.14 * h3
    );
    vec3 scale = isRock ? rockScale * a_inst1.w : vec3(u_cell * 1.04, u_cell * 0.99, u_cell * 1.04);
    vec3 jitter = isRock
        ? (vec3(h1, h2, h3) - 0.5) * (u_cell * 0.14) - a_inst2.xyz * (u_cell * 0.10)
        : vec3(0.0);

    vec3 worldCenter = (bone * vec4(a_inst0.xyz, 1.0)).xyz;
    vec3 worldMacroN = normalize(boneRot * a_inst2.xyz + vec3(0.0001, 0.0001, 0.0));
    vec3 randDir = normalize(vec3(h1 - 0.5, h2 - 0.42, h3 - 0.5) + vec3(0.001));
    vec3 spreadDir = normalize(mix(worldMacroN, randDir, isRock ? 0.24 : 0.08));

    // 1. Slow monumental gait-synced volcanic breathing: stone plates heave as the giant draws breath
    float strideBreath = 0.5 + 0.5 * sin(u_gaitPhase * 2.0 - worldCenter.y * 0.065);
    float slowDrift = sin(u_time * 0.85 + worldCenter.y * 0.11 + worldCenter.x * 0.07 + flowA * 1.6);
    float baseSwell = (0.095 * strideBreath + 0.045 * slowDrift) * (isRock ? 1.0 : 0.72);
    vec3 disp = spreadDir * baseSwell;
    float energy = 0.0;
    float tumble = 0.0;

    // 2. Magnificent, heavy, slow tectonic footstep quake rising from the planted foot up to the horns:
    // no red glow, no sudden snap: the stone clusters slowly heave, drop and settle.
    float stepAge = u_stepInfo.w;
    if (stepAge < 6.8 && u_stepStrength > 0.001) {
        float dStep = length(worldCenter - u_stepInfo.xyz);
        float localT = stepAge - dStep * 0.052;
        if (localT > 0.0 && localT < 3.1) {
            float env = smoothstep(0.0, 0.30, localT) * exp(-localT * 0.92) * (1.0 - smoothstep(2.1, 3.1, localT));
            float weightScale = 0.72 + 0.45 / (1.0 + dStep * 0.028);
            float clusterPhase = flowA * 2.1 + flowB * 1.6 + seed * 0.85;
            float amp = env * weightScale * u_stepStrength;

            float outwardHeave = (0.48 + 0.52 * sin(localT * 4.0 + clusterPhase * 0.55)) * (isRock ? 1.18 : 0.34);
            float verticalQuake = -sin(localT * 3.5 + clusterPhase * 0.30) * (isRock ? 0.68 : 0.24);
            vec3 tangDir = normalize(cross(spreadDir, vec3(0.0, 1.0, 0.05)) + vec3(0.001));
            float grindShift = sin(localT * 3.1 - clusterPhase) * (isRock ? 0.46 : 0.10);

            disp += spreadDir * (outwardHeave * amp) + tangDir * (grindShift * amp);
            disp.y += verticalQuake * amp;
            tumble += amp * (0.55 + 0.45 * abs(sin(localT * 3.8 + clusterPhase))) * (isRock ? 0.56 : 0.07);
        }
    }

    // 3. Invulnerable blade-deflection ripples parting volcanic plates before pulling them back
    for (int k = 0; k < ${Colossus.MAX_HITS}; k++) {
        float hAge = u_hitPos[k].w;
        float hStr = u_hitDir[k].w;
        if (hAge < 1.85 && hStr > 0.001) {
            vec3 fromHit = worldCenter - u_hitPos[k].xyz;
            float hDist = length(fromHit);
            float falloff = exp(-hDist * hDist / 56.0);
            float localT = max(0.0, hAge - hDist * 0.022);
            float burst = 1.0 - exp(-localT * 14.0);
            float reform = exp(-localT * 1.95) * (0.92 + 0.08 * cos(localT * 7.5));
            float hitAmp = burst * reform * falloff * hStr * (isRock ? 2.45 : 1.35);
            vec3 radialOut = normalize(fromHit + randDir * (isRock ? 0.70 : 0.22) + u_hitDir[k].xyz * 0.65);
            vec3 hitDir = normalize(mix(radialOut, u_hitDir[k].xyz, 0.40));
            disp += hitDir * hitAmp;
            energy += clamp(hitAmp * 0.34, 0.0, 0.72);
            tumble += hitAmp * (isRock ? 0.72 : 0.15);
        }
    }

    if (tumble > 0.002 && u_collapseTime <= 0.0) {
        float tc = min(tumble, 1.45);
        rot = smallRot(tc * (h1 - 0.5) * 1.5, tc * (h2 - 0.5) * 1.5, tc * (h3 - 0.5) * 1.5) * rot;
    }

    vec3 localPos = a_inst0.xyz + jitter + rot * (a_position * scale);
    vec4 world = bone * vec4(localPos, 1.0);
    vec3 worldFacetN = normalize(boneRot * (rot * a_normal));
    // Use the unscaled offset so the face normal follows the original rotation
    // even on stretched rocks. Local coordinates avoid cancellation far from the origin.
    v_facetPos = boneRot * (rot * a_position);
    float buriedFactor = 0.0;

    if (u_collapseTime > 0.0) {
        // A fracture wave travels down the body. Each instance follows one ballistic arc.
        vec3 rel = worldCenter - u_colossusOrigin;
        float age = max(0.0, u_collapseTime - 0.45 * h1 - 0.55 * clamp(1.0 - rel.y / 44.0, 0.0, 1.0));
        vec2 dir = normalize(rel.xz + 9.0 * (vec2(h2, h3) - 0.5) + vec2(0.001));
        float vy = 2.0 + 13.0 * h2;
        float g = 27.0;
        float hit = (vy + sqrt(vy * vy + 2.0 * g * max(0.0, rel.y))) / g;
        float flight = min(age, hit);
        float bounce = clamp(age - hit, 0.0, 0.42);
        vec2 travel = dir * (2.5 + 13.0 * h3 * h3) * (flight + 0.32 * bounce);
        // Leave the hero's landing spot clear of debris.
        travel *= min(1.0, max(0.0, 46.0 - length(rel.xz)) / max(0.001, length(travel) + 2.0));
        float y = worldCenter.y + flight * (vy - 0.5 * g * flight);
        y += bounce * (0.42 - bounce) * (6.0 + 10.0 * h1);
        float settle = smoothstep(hit, hit + 0.48, age);
        float spin = flight + 0.48 * bounce;
        mat3 tumbleRot = smallRot((h3 - 0.5) * 7.0 * spin, (h1 - 0.5) * 5.0 * spin, (h2 - 0.5) * 6.0 * spin);
        // Keep only the pre-partitioned resting instances after the dust settles.
        float size = mix(1.0, seed < $REST_FRACTION ? 0.85 : 0.0, settle);
        vec3 center = vec3(worldCenter.x + travel.x, y - settle * u_cell * 0.18, worldCenter.z + travel.y);
        world.xyz = center + tumbleRot * (world.xyz - worldCenter) * size + disp * (1.0 - smoothstep(0.0, 0.25, age));
        worldFacetN = tumbleRot * worldFacetN;
        worldMacroN = tumbleRot * worldMacroN;
        v_facetPos = tumbleRot * v_facetPos;
        buriedFactor = smoothstep(0.15, 1.4, age);
    } else if (u_assembly < 0.999) {
        float boneId = a_inst0.w;
        float h4 = fract(sin(seed * 91.7 + boneId * 17.3 + bp.x * 1.13 + bp.z * 0.77) * 43758.5453);
        float h5 = fract(sin(seed * 173.3 + boneId * 31.7 + bp.y * 1.41) * 29712.1507);
        float h6 = fract(sin(seed * 251.9 + bp.x * 2.1 - bp.y * 1.3 + bp.z * 1.7) * 19371.431);
        float h7 = fract(sin(seed * 389.1 + boneId * 43.1 + bp.x * 0.61 - bp.z * 1.29) * 31415.926);

        // Spread the pieces across the valley.
        float scAng = h4 * 6.2831853;
        float scDist = 30.0 + sqrt(h5) * 230.0;
        vec2 scXZ = u_colossusOrigin.xz + vec2(cos(scAng) * scDist * 1.05, sin(scAng) * scDist + 32.0);
        // Natural rubble: pieces gather in loose outcrops, densest at the heart of each, a few strays between.
        bool stray = fract(h6 * 61.0) < 0.12;
        if (!stray) {
            float cl = floor(h4 * 42.0);
            float ca = fract(sin(cl * 12.9898 + seed * 3.1) * 43758.5453) * 6.2831853;
            float cd = 30.0 + sqrt(fract(sin(cl * 78.233 + seed) * 43758.5453)) * 190.0;
            float cr = 3.0 + fract(sin(cl * 39.346 + seed * 1.7) * 43758.5453) * 6.5;
            float rr = cr * sqrt(h5);
            float ra = h7 * 6.2831853;
            scXZ = u_colossusOrigin.xz + vec2(cos(ca) * cd * 1.05, sin(ca) * cd + 32.0) + vec2(cos(ra), sin(ra)) * rr;
        }
        // Keep all 4 sanctuary precincts (Hub + East + West + North) clean of stray dormant colossus rocks
        vec2 c0 = u_sanctuaryXZ;
        vec2 c1 = u_sanctuaryXZ + vec2(60.0, 0.0);
        vec2 c2 = u_sanctuaryXZ + vec2(-60.0, 0.0);
        vec2 c3 = u_sanctuaryXZ + vec2(0.0, -58.0);
        for (int ci = 0; ci < 4; ci++) {
            vec2 ctr = ci == 0 ? c0 : (ci == 1 ? c1 : (ci == 2 ? c2 : c3));
            vec2 fromC = scXZ - ctr;
            float cd = length(fromC);
            if (cd < 32.0) {
                scXZ += (fromC / max(cd, 0.001)) * (34.0 - cd + h7 * 36.0);
            }
        }

        // Most pieces stay buried until the awakening.
        // Seat each stone on the lowest sand around it so no edge hangs over a slope, just sunk in a little.
        float buryDepth = -0.2 - h6 * 0.4;
        float hLow = min(
            min(terrainHeight(scXZ + vec2(1.3, 0.0)), terrainHeight(scXZ - vec2(1.3, 0.0))),
            min(terrainHeight(scXZ + vec2(0.0, 1.3)), terrainHeight(scXZ - vec2(0.0, 1.3)))
        );
        float scY = min(terrainHeight(scXZ), hLow) + buryDepth;
        vec3 scatterCenter = vec3(scXZ.x, scY, scXZ.y);

        // Bottom-to-top with a random stagger so pieces rise in a wave.
        float heightNorm = clamp((worldCenter.y - u_colossusOrigin.y) / 66.0, 0.0, 1.0);
        float stagger = clamp(heightNorm * 0.24 + h6 * 0.36, 0.0, 0.56);
        float localT = clamp((u_assembly - stagger * 0.68) / (1.0 - stagger * 0.68), 0.0, 1.0);
        float ease = localT * localT * (3.0 - 2.0 * localT);
        float mid = sin(ease * 3.14159265);

        // Seismic tremor right before bursting out of the sand
        float tremble = smoothstep(0.01, 0.14, u_assembly) * (1.0 - ease);
        vec3 shakeOff = vec3(sin(u_time * 28.0 + h4 * 30.0), abs(cos(u_time * 22.0 + h5 * 20.0)) * 0.6, cos(u_time * 25.0 + h6 * 30.0)) * (tremble * 0.45);

        // Swirling gravitational vortex lifting pieces across the desert toward the levitating Weak-Point Core
        vec3 curCenter = mix(scatterCenter, worldCenter, ease) + shakeOff;
        vec3 toCore = u_corePos - curCenter;
        vec3 tangent = normalize(vec3(-toCore.z, 0.0, toCore.x) + vec3(0.001, 0.0, 0.0));
        float swirlSign = h4 > 0.5 ? 1.0 : -1.0;
        curCenter += tangent * (mid * swirlSign * (8.0 + 18.0 * h5));
        curCenter.y += mid * (12.0 + 24.0 * h6);

        // Smaller while buried, full size once they rise.
        float restAmt = 1.0 - ease;
        float restShown = seed < (stray ? 0.1 : $REST_FRACTION) ? (0.45 + 0.45 * h6) : 0.0;
        // Far resting stones would only read as specks in the haze.
        restShown *= 1.0 - smoothstep(120.0, 170.0, length(scXZ - u_camPos.xz));
        float restScale = mix(restShown, 1.0, smoothstep(0.0, 0.22, localT));
        mat3 scatterRot = smallRot(
            (h4 - 0.5) * 0.3 * restAmt + mid * (h5 - 0.5) * 6.0,
            (h5 - 0.5) * 6.28 * restAmt + mid * swirlSign * 4.5,
            (h6 - 0.5) * 0.3 * restAmt + mid * (h4 - 0.5) * 5.0
        );
        vec3 pieceOffset = boneRot * (jitter + rot * (a_position * scale * restScale));
        world.xyz = curCenter + scatterRot * pieceOffset + disp * ease;
        worldFacetN = normalize(scatterRot * worldFacetN);
        v_facetPos = scatterRot * v_facetPos;
        // Keep flying desert stones natural weathered rock (no red magma glow during assembly).
        buriedFactor = restAmt;
    } else {
        world.xyz += disp;
    }

    v_normal = worldFacetN;
    v_macroN = worldMacroN;
    v_world = world.xyz;
    v_bonePos = a_inst0.xyz + a_position * u_cell * 0.45;
    v_local = a_position;
    v_energy = energy;
    v_ridge = ridge;
    v_buried = buriedFactor;
    v_mat = a_inst1;
    gl_Position = u_projView * world;
}
"""

        val FRAGMENT = """
in vec3 v_normal;
in vec3 v_macroN;
in vec3 v_world;
in vec3 v_bonePos;
in vec3 v_local;
in float v_energy;
in float v_ridge;
in float v_buried;
uniform bool u_coarse;
flat in vec4 v_mat;
in vec3 v_facetPos;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform vec3 u_eyeMid;
uniform vec3 u_chestCore;
uniform vec3 u_jawCore;
uniform float u_time;
uniform float u_gaitPhase;
uniform float u_eyeGlow;
uniform float u_crownExposed;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}
${Atmosphere.GLSL_PBR}

float hash(float n) { return fract(sin(n * 91.345) * 43758.5453); }
float hash21(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

float snoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash21(i), hash21(i + vec2(1.0, 0.0)), f.x),
        mix(hash21(i + vec2(0.0, 1.0)), hash21(i + vec2(1.0, 1.0)), f.x),
        f.y
    );
}

void main() {
    vec3 facet = cross(dFdx(v_facetPos), dFdy(v_facetPos));
    vec3 n = normalize(v_normal);
    bool rock = v_mat.w > 0.5;
    if (rock && dot(facet, facet) > 0.0) {
        n = normalize(mix(n, normalize(facet), 0.65));
    }
    vec3 macroN = normalize(mix(v_macroN, n, v_buried));
    n = normalize(mix(n, macroN, rock ? 0.58 : 0.14));
    vec3 toCam = u_camPos - v_world;
    float camDist = length(toCam);
    vec3 viewDir = toCam / max(camDist, 0.0001);
    float detailFade = 1.0 - smoothstep(26.0, 110.0, camDist);
    float material = v_mat.x;
    float seed = v_mat.y;
    float voxelAO = v_mat.z;

    // Bone-space strata plus fine grain, so the voxels do not checkerboard.
    float strata = u_coarse ? seed : snoise(v_bonePos.xy * 0.34 + vec2(0.0, v_bonePos.z * 0.22)) * 0.62 +
                   snoise(v_bonePos.zy * 0.72 + vec2(3.1, -1.7)) * 0.38;
    float grain = u_coarse ? 0.5 : 0.5 * (snoise(v_bonePos.xy * 2.1 + v_local.xy * 1.4) + snoise(v_bonePos.zy * 2.1 + v_local.zy * 1.4));
    float fineMod = mix(1.0, 0.80 + 0.38 * grain, detailFade);

    // Dark bronze-basalt body with warm sandstone, reads well against the sky.
    vec3 obsidianDark = vec3(0.18, 0.16, 0.15);
    vec3 obsidianWarm = vec3(0.36, 0.30, 0.24);
    vec3 stone = mix(obsidianDark, obsidianWarm, smoothstep(0.24, 0.78, strata)) * (0.90 + 0.16 * hash(seed)) * fineMod;
    // Sunlit desert sand dust settling on upward-facing shoulders & ridges
    float ashDust = smoothstep(0.58, 0.92, macroN.y) * smoothstep(0.35, 0.82, strata * 0.6 + grain * 0.4);
    stone = mix(stone, vec3(0.68, 0.56, 0.40), ashDust * 0.36);
    stone = mix(stone, vec3(0.14, 0.12, 0.12), smoothstep(0.58, 0.90, v_ridge) * 0.40);

    // Gold-bronze and verdigris patina on the terraces.
    float patinaMask = smoothstep(0.32, 0.80, strata * 0.55 + grain * 0.45);
    vec3 bronze = mix(vec3(0.64, 0.46, 0.22), vec3(0.22, 0.54, 0.50), patinaMask) * fineMod;
    bool isBronze = material >= ${Material.BRONZE - 0.5f} && material < ${Material.CORE - 0.5f};
    vec3 base = material < ${Material.BRONZE - 0.5f} ? stone : bronze;
    if (v_buried > 0.01) {
        vec3 desertDust = vec3(0.72, 0.56, 0.38);
        base = mix(base, desertDust, v_buried * 0.68);
    }

    // Organic volcanic basalt normal map + Cook-Torrance GGX PBR (obsidian stone vs forged blackened bronze)
    vec3 surfN = u_coarse ? n : perturbNormal(v_world, n, strata * 0.55 + grain * 0.45, (isBronze ? 0.16 : 0.30) * detailFade);
    // Smooth terminator across the limb, with less direct light in enclosed cracks.
    float facing = smoothstep(-0.09, 0.18, dot(macroN, u_lightDir));
    float shadow = mix(0.25, 1.0, facing * smoothstep(0.22, 0.75, voxelAO));
    float sky = 0.5 + 0.5 * surfN.y;
    float rim = pow(1.0 - max(dot(surfN, viewDir), 0.0), 3.6);

    float roughness = isBronze ? mix(0.26, 0.68, patinaMask) : mix(0.76, 0.46, v_ridge * 0.5 + grain * 0.5);
    float metallic = isBronze ? (0.82 * (1.0 - patinaMask * 0.6)) : 0.0;
    vec3 color = evalPBR(base, surfN, viewDir, u_lightDir, roughness, metallic, 0.34 + 0.66 * voxelAO, shadow);
    // Clean, subtle dark-dusk grazing rim (never white/frosty silhouette blobs)
    color += vec3(0.14, 0.155, 0.19) * rim * (0.35 + 0.65 * sky) * (0.45 + 0.55 * voxelAO);

    // Focused hellfire bounce light strictly near the eyes, fanged jaw maw, and inner chest ribs
    // (keeps the body dark instead of washing it red)
    float glowAmt = clamp(u_eyeGlow, 0.0, 1.0);
    vec3 toEye = u_eyeMid - v_world;
    float eyeDist = length(toEye);
    float eyeAtten = 1.0 / (1.0 + eyeDist * eyeDist * 0.22);
    float eyeDot = max(dot(n, toEye / max(eyeDist, 0.001)), 0.0);
    color += vec3(1.45, 0.08, 0.025) * eyeAtten * (0.28 + 0.72 * eyeDot) * glowAmt;

    vec3 toJaw = u_jawCore - v_world;
    float jawDist = length(toJaw);
    float jawAtten = 1.0 / (1.0 + jawDist * jawDist * 0.28);
    float jawDot = max(dot(n, toJaw / max(jawDist, 0.001)), 0.0);
    color += vec3(1.25, 0.18, 0.03) * jawAtten * (0.22 + 0.78 * jawDot) * glowAmt;

    vec3 toCore = u_chestCore - v_world;
    float coreDist = length(toCore);
    float coreAtten = 1.0 / (1.0 + coreDist * coreDist * 0.095);
    float coreDot = max(dot(n, toCore / max(coreDist, 0.001)), 0.0);
    float corePulse = 0.84 + 0.16 * sin(u_time * 1.9 + u_gaitPhase * 1.5);
    color += vec3(1.35, 0.20, 0.035) * coreAtten * (0.20 + 0.80 * coreDot) * corePulse * glowAmt;

    // Razor-thin smoldering volcanic fissures burning strictly in the deepest cavities & joints
    float veinField = u_coarse ? seed : snoise(v_bonePos.xy * 0.62 + vec2(u_time * 0.05, -u_time * 0.07)) *
                      snoise(v_bonePos.zy * 0.72 - vec2(u_time * 0.04, v_bonePos.x * 0.28));
    float veinMask = smoothstep(0.46, 0.74, veinField);
    float deepCrevice = 1.0 - smoothstep(0.18, 0.42, voxelAO);
    float breathPulse = 0.66 + 0.34 * sin(u_gaitPhase * 2.0 - v_world.y * 0.08 + u_time * 0.7);
    vec3 magmaCol = mix(vec3(0.95, 0.07, 0.015), vec3(2.1, 0.40, 0.04), veinMask);
    color += magmaCol * deepCrevice * veinMask * 0.62 * breathPulse * max(glowAmt, clamp(v_energy, 0.0, 1.0));

    // Ember flare in the seams when the colossus assembles, stomps or deflects a slash.
    if (v_energy > 0.01) {
        float seamMask = 0.20 + 0.65 * rim * rim + 0.55 * (1.0 - voxelAO);
        color += vec3(1.35, 0.28, 0.05) * v_energy * seamMask * 0.72;
    }

    float fogScale = 1.0;
    if (material > ${Material.EMBER - 0.5f}) {
        // Chest furnace and jaw.
        float swirl = snoise(v_bonePos.xy * 0.85 + vec2(u_time * 0.35, -u_time * 0.55));
        float flare = (0.78 + 0.32 * sin(u_time * 2.6 + swirl * 5.0)) * (0.75 + 0.25 * corePulse);
        vec3 litEmber = mix(vec3(1.35, 0.08, 0.015), vec3(3.1, 0.56, 0.08), smoothstep(0.22, 0.82, swirl)) * flare;
        color = mix(color, litEmber, glowAmt);
        fogScale = mix(1.0, 0.10, glowAmt);
    } else if (material > ${Material.EYE - 0.5f}) {
        // Searing hellfire demonic eyes
        float pulse = 0.90 + 0.22 * sin(u_time * 2.3 + seed * 3.14);
        color = mix(color, vec3(3.4, 0.22, 0.04) * pulse, glowAmt);
        fogScale = mix(1.0, 0.04, glowAmt);
    } else if (material > ${Material.CORE - 0.5f}) {
        // Head weak point: dim while standing, bright crimson when tethered and kneeling.
        float pulse = 0.85 + 0.35 * sin(u_time * (2.4 + u_crownExposed * 4.5) + seed * 6.28);
        vec3 dimSeal = vec3(0.42, 0.12, 0.06);
        vec3 blazingCore = vec3(3.1, 0.68, 0.14) * pulse;
        vec3 coreCol = mix(dimSeal, blazingCore, clamp(u_crownExposed, 0.0, 1.0));
        color = mix(color, coreCol, glowAmt);
        fogScale = mix(1.0, mix(0.65, 0.08, u_crownExposed), glowAmt);
    }

    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, fogScale);
    fragColor = vec4(color, 1.0);
}
"""

        val GEAR_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform mat4 u_bones[$MAX_BONES];
uniform float u_time;
uniform float u_gearScale;
uniform vec4 u_stepInfo;
uniform float u_stepStrength;
out vec3 v_normal;
out vec3 v_world;
out float v_rad;
out float v_phase;

void main() {
    mat4 bone = u_bones[int(a_inst0.w + 0.5)];
    float rad = a_inst1.x * u_gearScale;
    float ang = u_time * a_inst1.y + a_inst1.w;
    float ca = cos(ang), sa = sin(ang);
    vec3 p = vec3(a_position.x * ca - a_position.y * sa, a_position.x * sa + a_position.y * ca, a_position.z);
    vec3 n = vec3(a_normal.x * ca - a_normal.y * sa, a_normal.x * sa + a_normal.y * ca, a_normal.z);
    if (a_inst1.z > 0.5) {
        p = vec3(p.z, p.y, -p.x);
        n = vec3(n.z, n.y, -n.x);
    }
    vec4 world = bone * vec4(a_inst0.xyz + p * rad, 1.0);
    float stepAge = u_stepInfo.w;
    if (stepAge < 6.8 && u_stepStrength > 0.001) {
        float dStep = length(world.xyz - u_stepInfo.xyz);
        float localT = stepAge - dStep * 0.052;
        if (localT > 0.0 && localT < 3.1) {
            float env = smoothstep(0.0, 0.30, localT) * exp(-localT * 0.92) * (1.0 - smoothstep(2.1, 3.1, localT)) * u_stepStrength;
            vec3 outDir = normalize(mat3(bone) * vec3(a_inst0.x, 0.05, a_inst0.z) + vec3(0.001, 0.01, 0.0));
            world.xyz += outDir * (env * 0.38) + vec3(0.0, -sin(localT * 3.5) * env * 0.30, 0.0);
        }
    }
    v_world = world.xyz;
    v_normal = normalize(mat3(bone) * n);
    v_rad = length(a_position.xy);
    v_phase = a_inst1.w;
    gl_Position = u_projView * world;
}
"""

        val GEAR_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in float v_rad;
in float v_phase;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
uniform float u_eyeGlow;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    vec3 n = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    // Blackened iron and bronze clockwork around a glowing axle.
    vec3 ironBronze = mix(vec3(0.11, 0.095, 0.09), vec3(0.19, 0.13, 0.09), 0.35 + 0.25 * sin(v_world.y * 1.4 + v_phase));
    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    vec3 halfVec = normalize(u_lightDir + viewDir);
    float spec = pow(max(dot(n, halfVec), 0.0), 30.0) * 0.42;

    vec3 color = ironBronze * (diff * vec3(1.04, 0.86, 0.68) + sky * vec3(0.24, 0.28, 0.35)) + vec3(0.86, 0.64, 0.44) * spec;
    // Molten crimson-orange heat radiating from the inner axle hub of each infernal cog
    float hubHeat = (1.0 - smoothstep(0.08, 0.58, v_rad)) * (0.75 + 0.25 * sin(u_time * 2.1 + v_phase));
    color += vec3(1.45, 0.22, 0.04) * hubHeat * 0.85 * clamp(u_eyeGlow, 0.0, 1.0);

    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""

        const val EYE_VERTEX = """
in vec3 a_position;
uniform mat4 u_projView;
uniform vec3 u_center;
uniform vec3 u_camRight;
uniform vec3 u_camUp;
uniform float u_size;
out vec2 v_uv;

void main() {
    v_uv = a_position.xy * 2.0;
    vec3 world = u_center + u_camRight * (a_position.x * u_size * 1.65) + u_camUp * (a_position.y * u_size * 1.15);
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        const val EYE_FRAGMENT = """
in vec2 v_uv;
uniform float u_time;
uniform float u_facing;
uniform float u_eyeSide;
out vec4 fragColor;

void main() {
    float r = length(v_uv);
    if (r > 1.0) discard;

    // Tilt each eye inward by ~18 deg.
    float ang = u_eyeSide * 0.31;
    float ca = cos(ang), sa = sin(ang);
    vec2 p = vec2(v_uv.x * ca - v_uv.y * sa, v_uv.x * sa + v_uv.y * ca);

    float pulse = 0.88 + 0.16 * sin(u_time * 2.6);

    // Sharp predatory almond/slit core + furious overhanging brow cut + searing horizontal flare
    float slit = exp(-(p.x * p.x * 16.0 + p.y * p.y * 85.0));
    float browCut = 1.0 - smoothstep(-0.02, 0.16, p.y);
    float innerCore = slit * (0.35 + 0.65 * browCut);
    float halo = exp(-r * r * 6.8) * 0.56;
    float streak = exp(-abs(p.y) * 20.0) * exp(-abs(p.x) * 3.0) * 0.44;

    float intensity = (innerCore * 1.35 + halo + streak) * pulse * u_facing;
    vec3 col = mix(vec3(0.62, 0.015, 0.008), vec3(1.0, 0.38, 0.07), clamp(innerCore * 1.15, 0.0, 1.0));
    fragColor = vec4(col, clamp(intensity, 0.0, 1.0));
}
"""
    }
}
