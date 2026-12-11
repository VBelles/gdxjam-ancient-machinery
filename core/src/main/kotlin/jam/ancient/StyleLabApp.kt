package jam.ancient

import com.badlogic.gdx.ApplicationAdapter
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.PixmapIO
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.graphics.glutils.FrameBuffer
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.RandomXS128
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.BufferUtils
import com.badlogic.gdx.utils.ScreenUtils
import jam.ancient.render.Atmosphere
import jam.ancient.render.ShadowMapper
import jam.ancient.render.SkyRenderer
import jam.ancient.render.facetedRockMesh
import jam.ancient.render.loadObjMesh
import jam.ancient.render.quadMesh
import jam.ancient.render.shader
import jam.ancient.render.weatheredStoneMesh
import kotlin.math.cos
import kotlin.math.sin

/**
 * Standalone Stylized Look-Dev Diorama (`--stylelab`) engineered to match the reference art style:
 * - Real half-res Screen-Space Ambient Occlusion (SSAO) for tight ground-contact pockets & deep architectural crevices
 * - Bright airy desert daylight (pale cream-ivory sunlit sand vs cool-neutral dusty-taupe shadows)
 * - Material-aware painterly stylized shading (mottled carved stone, directional wood grain, ribbed cactus, smooth desert rock)
 * - 45-degree bevel edge highlights, vertical dust gradients, soft 12-tap PCF shadows, FXAA, and warm fire point-lights
 */
class StyleLabApp(private val snapPath: String? = null) : ApplicationAdapter() {
    private lateinit var camera: PerspectiveCamera
    private lateinit var shadowMapper: ShadowMapper
    private lateinit var skyRenderer: SkyRenderer

    private var sceneFbo: FrameBuffer? = null
    private var depthFbo: FrameBuffer? = null
    private var ssaoA: FrameBuffer? = null
    private var ssaoB: FrameBuffer? = null
    private var fboW = 0
    private var fboH = 0

    private lateinit var fsQuad: Mesh
    private lateinit var shrineMesh: Mesh
    private lateinit var pillarMeshA: Mesh
    private lateinit var pillarMeshB: Mesh
    private lateinit var pillarMeshC: Mesh
    private lateinit var cactusMesh: Mesh
    private lateinit var barrelCactusMesh: Mesh
    private lateinit var crateMesh: Mesh
    private lateinit var crystalMesh: Mesh
    private lateinit var swordMesh: Mesh
    private lateinit var blockMesh: Mesh
    private lateinit var rockMesh: Mesh
    private lateinit var flareQuad: Mesh
    private lateinit var groundMesh: Mesh
    private lateinit var grassMesh: Mesh

    private lateinit var styleShader: ShaderProgram
    private lateinit var groundShader: ShaderProgram
    private lateinit var grassShader: ShaderProgram
    private lateinit var flareShader: ShaderProgram
    private lateinit var viewDepthShader: ShaderProgram
    private lateinit var ssaoShader: ShaderProgram
    private lateinit var ssaoBlurShader: ShaderProgram
    private lateinit var compositeShader: ShaderProgram

    private val model = Matrix4()
    private val camTarget = Vector3(0.0f, 1.35f, -1.0f)
    private var orbitYaw = 0.04f
    private var orbitPitch = 0.34f
    private var orbitDist = 17.5f
    private var time = 0f
    private var frames = 0
    private var snapped = false
    private var staticBaked = false

    private val firePos0 = Vector3(-4.2f, 0.95f, 1.4f)
    private val firePos1 = Vector3(4.5f, 1.85f, 3.2f)
    // Warm sunlit left-back angle -> iconic long soft diagonal shadows across the clearing toward bottom-right!
    private val lightDir = Vector3(-0.72f, 0.45f, -0.53f).nor()

    override fun create() {
        camera = PerspectiveCamera(45f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat()).apply {
            near = 0.5f
            far = 180f
        }
        shadowMapper = ShadowMapper(mapSize = 2048, staticMapSize = 1024)
        skyRenderer = SkyRenderer()
        fsQuad = Mesh(true, 3, 3, VertexAttribute.Position()).apply {
            setVertices(floatArrayOf(-1f, -1f, 0f, 3f, -1f, 0f, -1f, 3f, 0f))
            setIndices(shortArrayOf(0, 1, 2))
        }

        shrineMesh = loadObjMesh("models/stylelab/shrine_stone.obj", smoothThresholdDeg = 52f)
        pillarMeshA = loadObjMesh("models/stylelab/ruin_pillar.obj", smoothThresholdDeg = 52f)
        pillarMeshB = loadObjMesh("models/stylelab/ruin_pillar_b.obj", smoothThresholdDeg = 52f)
        pillarMeshC = loadObjMesh("models/stylelab/ruin_pillar_c.obj", smoothThresholdDeg = 52f)
        cactusMesh = loadObjMesh("models/stylelab/ribbed_cactus.obj", smoothThresholdDeg = 68f)
        barrelCactusMesh = loadObjMesh("models/stylelab/barrel_cactus.obj", smoothThresholdDeg = 68f)
        crateMesh = loadObjMesh("models/stylelab/wooden_crate.obj", smoothThresholdDeg = 50f)
        crystalMesh = loadObjMesh("models/relay_crystal.obj", smoothThresholdDeg = 0f)
        swordMesh = loadObjMesh("models/relic_sword.obj", smoothThresholdDeg = 0f)
        blockMesh = weatheredStoneMesh()
        rockMesh = loadObjMesh("models/stylelab/desert_boulder.obj", smoothThresholdDeg = 180f)
        flareQuad = quadMesh()
        groundMesh = buildDioramaGroundMesh()
        grassMesh = buildClusteredGrassMesh()

        styleShader = shader(STYLE_VERTEX, STYLE_FRAGMENT)
        groundShader = shader(GROUND_VERTEX, GROUND_FRAGMENT)
        grassShader = shader(GRASS_VERTEX, GRASS_FRAGMENT)
        flareShader = shader(FLARE_VERTEX, FLARE_FRAGMENT)
        viewDepthShader = shader(VIEW_DEPTH_VERTEX, ShadowMapper.DEPTH_FRAGMENT)
        ssaoShader = shader(FS_VERTEX, SSAO_FRAGMENT)
        ssaoBlurShader = shader(FS_VERTEX, SSAO_BLUR_FRAGMENT)
        compositeShader = shader(FS_VERTEX, COMPOSITE_FRAGMENT)

        Atmosphere.lightDir.set(lightDir)

        Gdx.input.inputProcessor = object : InputAdapter() {
            private var lastX = 0; private var lastY = 0
            override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
                lastX = screenX; lastY = screenY; return true
            }
            override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
                orbitYaw -= (screenX - lastX) * 0.006f
                orbitPitch = MathUtils.clamp(orbitPitch + (screenY - lastY) * 0.005f, 0.12f, 1.25f)
                lastX = screenX; lastY = screenY; return true
            }
            override fun scrolled(amountX: Float, amountY: Float): Boolean {
                orbitDist = MathUtils.clamp(orbitDist + amountY * 1.4f, 6f, 45f); return true
            }
        }
    }

    private fun ensureFbos() {
        val w = Gdx.graphics.backBufferWidth.coerceAtLeast(1)
        val h = Gdx.graphics.backBufferHeight.coerceAtLeast(1)
        if (sceneFbo != null && w == fboW && h == fboH) return
        sceneFbo?.dispose(); depthFbo?.dispose(); ssaoA?.dispose(); ssaoB?.dispose()
        fboW = w; fboH = h
        val hw = (w / 2).coerceAtLeast(1)
        val hh = (h / 2).coerceAtLeast(1)
        fun mk(bw: Int, bh: Int, depth: Boolean, nearest: Boolean = false) =
            FrameBuffer(Pixmap.Format.RGBA8888, bw, bh, depth).apply {
                val f = if (nearest) Texture.TextureFilter.Nearest else Texture.TextureFilter.Linear
                colorBufferTexture.setFilter(f, f)
                colorBufferTexture.setWrap(Texture.TextureWrap.ClampToEdge, Texture.TextureWrap.ClampToEdge)
            }
        sceneFbo = mk(w, h, depth = true)
        depthFbo = mk(hw, hh, depth = true, nearest = true)
        ssaoA = mk(hw, hh, depth = false)
        ssaoB = mk(hw, hh, depth = false)
    }

    private fun groundH(x: Float, z: Float): Float {
        val distCenter = kotlin.math.sqrt(x * x + z * z)
        val clear = MathUtils.clamp((distCenter - 7.5f) / 14f, 0f, 1f)
        val rolling = (sin(x * 0.08f + z * 0.04f) * 1.35f + cos(z * 0.07f - x * 0.05f) * 1.05f) * clear
        val backHill = MathUtils.clamp((-z - 22f) * 0.11f, 0f, 7.5f) * (0.65f + 0.35f * sin(x * 0.055f))
        return rolling + backHill
    }

    override fun render() {
        ensureFbos()
        val scene = sceneFbo ?: return
        val depth = depthFbo ?: return
        val aoA = ssaoA ?: return
        val aoB = ssaoB ?: return

        val dt = Gdx.graphics.deltaTime.coerceAtMost(0.05f)
        time += dt
        frames++

        val cp = cos(orbitPitch)
        camera.position.set(
            camTarget.x + sin(orbitYaw) * cp * orbitDist,
            camTarget.y + sin(orbitPitch) * orbitDist,
            camTarget.z + cos(orbitYaw) * cp * orbitDist,
        )
        camera.lookAt(camTarget)
        camera.up.set(Vector3.Y)
        camera.update()

        // 1. Crisp 2048px soft-PCF shadow map (single clean frustum, zero distant-hill seam!)
        shadowMapper.begin(camTarget, halfExtent = 36f)
        drawSceneSolids(depthShader = shadowMapper.modelDepthShader, isShadowPass = true)
        shadowMapper.end()

        // 2. Half-res camera depth pre-pass for real Screen-Space Ambient Occlusion (SSAO)!
        depth.begin()
        Gdx.gl.glViewport(0, 0, depth.width, depth.height)
        Gdx.gl.glClearColor(1f, 1f, 1f, 1f)
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT or GL20.GL_DEPTH_BUFFER_BIT)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        viewDepthShader.bind()
        viewDepthShader.setUniformMatrix("u_projView", camera.combined)
        model.idt()
        viewDepthShader.setUniformMatrix("u_model", model)
        groundMesh.render(viewDepthShader, GL20.GL_TRIANGLES)
        drawSceneSolids(depthShader = viewDepthShader, isShadowPass = false)
        depth.end()

        // 3. Compute 16-tap rotated Screen-Space Ambient Occlusion + separable bilateral blur!
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        aoA.begin()
        depth.colorBufferTexture.bind(0)
        ssaoShader.bind()
        ssaoShader.setUniformi("u_depth", 0)
        ssaoShader.setUniformf("u_texel", 1f / depth.width, 1f / depth.height)
        ssaoShader.setUniformf("u_nearFar", camera.near, camera.far)
        fsQuad.render(ssaoShader, GL20.GL_TRIANGLES)
        aoA.end()

        // Horizontal + Vertical depth-aware bilateral blur for silky, noise-free contact AO
        aoB.begin()
        aoA.colorBufferTexture.bind(0)
        depth.colorBufferTexture.bind(1)
        ssaoBlurShader.bind()
        ssaoBlurShader.setUniformi("u_ao", 0)
        ssaoBlurShader.setUniformi("u_depth", 1)
        ssaoBlurShader.setUniformf("u_dir", 1.25f / aoA.width, 0f)
        ssaoBlurShader.setUniformf("u_nearFar", camera.near, camera.far)
        fsQuad.render(ssaoBlurShader, GL20.GL_TRIANGLES)
        aoB.end()

        aoA.begin()
        aoB.colorBufferTexture.bind(0)
        depth.colorBufferTexture.bind(1)
        ssaoBlurShader.bind()
        ssaoBlurShader.setUniformi("u_ao", 0)
        ssaoBlurShader.setUniformi("u_depth", 1)
        ssaoBlurShader.setUniformf("u_dir", 0f, 1.25f / aoA.height)
        ssaoBlurShader.setUniformf("u_nearFar", camera.near, camera.far)
        fsQuad.render(ssaoBlurShader, GL20.GL_TRIANGLES)
        aoA.end()

        // 4. Main Stylized Color Pass into sceneFbo
        scene.begin()
        Gdx.gl.glViewport(0, 0, scene.width, scene.height)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
        ScreenUtils.clear(0.95f, 0.87f, 0.72f, 1f, true)

        // 4a. Warm golden-cream sunlit desert dunes with silky ripples & organic compacted path
        groundShader.bind()
        groundShader.setUniformMatrix("u_projView", camera.combined)
        groundShader.setUniformf("u_camPos", camera.position)
        groundShader.setUniformf("u_lightDir", lightDir)
        groundShader.setUniformf("u_fog", 0.94f, 0.85f, 0.70f)
        groundShader.setUniformf("u_fire0", firePos0)
        groundShader.setUniformf("u_fire1", firePos1)
        groundShader.setUniformf("u_time", time)
        shadowMapper.bindToShader(groundShader)
        groundMesh.render(groundShader, GL20.GL_TRIANGLES)

        // 4b. All beveled stylized props & architecture
        styleShader.bind()
        styleShader.setUniformMatrix("u_projView", camera.combined)
        styleShader.setUniformf("u_camPos", camera.position)
        styleShader.setUniformf("u_lightDir", lightDir)
        styleShader.setUniformf("u_fog", 0.94f, 0.85f, 0.70f)
        styleShader.setUniformf("u_fire0", firePos0)
        styleShader.setUniformf("u_fire1", firePos1)
        styleShader.setUniformf("u_time", time)
        shadowMapper.bindToShader(styleShader)
        drawSceneSolids(depthShader = null, isShadowPass = false)

        // 4c. Clustered golden-wheat desert grass
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        grassShader.bind()
        grassShader.setUniformMatrix("u_projView", camera.combined)
        grassShader.setUniformf("u_camPos", camera.position)
        grassShader.setUniformf("u_lightDir", lightDir)
        grassShader.setUniformf("u_fog", 0.94f, 0.85f, 0.70f)
        grassShader.setUniformf("u_time", time)
        shadowMapper.bindToShader(grassShader)
        grassMesh.render(grassShader, GL20.GL_TRIANGLES)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)

        // 4d. Bright airy desert sky
        skyRenderer.render(camera, time)

        // 4e. Soft additive fire flames & turquoise crystal glow
        renderAdditiveFlares()
        scene.end()

        // 5. Final Composite: FXAA + Real SSAO contact/crevice multiply + crisp airy daylight tone mapping!
        Gdx.gl.glViewport(0, 0, Gdx.graphics.backBufferWidth, Gdx.graphics.backBufferHeight)
        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glDisable(GL20.GL_BLEND)
        scene.colorBufferTexture.bind(0)
        aoA.colorBufferTexture.bind(1)
        compositeShader.bind()
        compositeShader.setUniformi("u_scene", 0)
        compositeShader.setUniformi("u_ao", 1)
        compositeShader.setUniformf("u_texel", 1f / fboW, 1f / fboH)
        fsQuad.render(compositeShader, GL20.GL_TRIANGLES)

        Gdx.gl.glActiveTexture(GL20.GL_TEXTURE0)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)

        if (snapPath != null && !snapped && frames >= 6) {
            snapped = true
            captureScreenshot(snapPath)
            Gdx.app.exit()
        }
        if (Gdx.input.isKeyJustPressed(Input.Keys.ESCAPE)) Gdx.app.exit()
    }

    private fun drawObj(
        mesh: Mesh,
        x: Float, y: Float, z: Float,
        sx: Float, sy: Float, sz: Float,
        yaw: Float, tiltX: Float, tiltZ: Float,
        baseR: Float, baseG: Float, baseB: Float,
        topR: Float, topG: Float, topB: Float,
        gradHeight: Float,
        matType: Float = 0f, // 0=carved stone, 1=weathered wood, 2=ribbed cactus, 3=cloth/matte, 4=smooth rock
        emissive: Float = 0f,
        depthShader: ShaderProgram? = null,
    ) {
        model.idt().translate(x, y, z)
        if (yaw != 0f) model.rotateRad(Vector3.Y, yaw)
        if (tiltX != 0f) model.rotateRad(Vector3.X, tiltX)
        if (tiltZ != 0f) model.rotateRad(Vector3.Z, tiltZ)
        model.scale(sx, sy, sz)
        if (depthShader != null) {
            depthShader.setUniformMatrix("u_model", model)
            mesh.render(depthShader, GL20.GL_TRIANGLES)
            return
        }
        styleShader.setUniformMatrix("u_model", model)
        styleShader.setUniformf("u_baseCol", baseR, baseG, baseB)
        styleShader.setUniformf("u_topCol", topR, topG, topB)
        styleShader.setUniformf("u_gradH", gradHeight.coerceAtLeast(0.1f))
        styleShader.setUniformf("u_matType", matType)
        styleShader.setUniformf("u_emissive", emissive)
        mesh.render(styleShader, GL20.GL_TRIANGLES)
    }

    private fun drawSceneSolids(depthShader: ShaderProgram?, isShadowPass: Boolean) {
        // 1. Central Beveled & Chipped Rune Shrine Monolith
        val shY = groundH(0f, -2.0f)
        drawObj(shrineMesh, 0f, shY - 0.04f, -2.0f, 1.08f, 1.08f, 1.08f, 0.08f, 0f, 0f, 0.56f, 0.52f, 0.47f, 0.80f, 0.76f, 0.69f, 2.5f, 0f, 0f, depthShader)
        drawObj(blockMesh, 0.04f, shY + 1.42f, -1.67f, 0.80f, 1.12f, 0.08f, 0.08f, 0f, 0f, 0.22f, 0.25f, 0.29f, 0.34f, 0.37f, 0.42f, 1.1f, 0f, 0f, depthShader)
        drawObj(crystalMesh, 0.05f, shY + 1.44f, -1.61f, 0.22f, 0.40f, 0.07f, 0.08f, 0f, 0f, 2.2f, 1.15f, 0.22f, 2.8f, 1.95f, 0.45f, 0.5f, 3f, 0.94f, depthShader)

        // 2. Glowing Amber & Turquoise Crystal Outcrops
        drawCrystalCluster(1.9f, -1.2f, isTurquoise = true, depthShader = depthShader)
        drawCrystalCluster(1.25f, 0.15f, isTurquoise = false, depthShader = depthShader)
        drawCrystalCluster(7.2f, -2.4f, isTurquoise = false, depthShader = depthShader)

        // 3. Red-Cloaked Hooded Traveler
        val px = 0.0f; val pz = 2.4f; val py = groundH(px, pz)
        drawObj(blockMesh, px, py + 0.56f, pz, 0.50f, 1.12f, 0.44f, 0.25f, 0.06f, 0f, 0.52f, 0.10f, 0.10f, 0.78f, 0.16f, 0.14f, 1.1f, 3f, 0f, depthShader)
        drawObj(rockMesh, px, py + 1.24f, pz, 0.28f, 0.32f, 0.30f, 0.25f, 0f, 0f, 0.56f, 0.11f, 0.10f, 0.82f, 0.18f, 0.15f, 0.5f, 3f, 0f, depthShader)
        drawObj(swordMesh, px - 0.52f, py + 0.82f, pz - 0.15f, 0.95f, 0.95f, 0.95f, 0.35f, 0.15f, 1.12f, 0.56f, 0.58f, 0.62f, 0.90f, 0.92f, 0.95f, 1.2f, 3f, 0f, depthShader)

        // 4. Left Foreground: Stacked Modular Temple Pillar (Variant A) + Wall + Banners
        val lpX = -8.2f; val lpZ = -2.8f; val lpY = groundH(lpX, lpZ)
        drawObj(pillarMeshA, lpX, lpY - 0.08f, lpZ, 1.45f, 1.55f, 1.45f, 0.18f, 0f, 0f, 0.58f, 0.52f, 0.45f, 0.84f, 0.78f, 0.68f, 6.2f, 0f, 0f, depthShader)
        drawObj(blockMesh, lpX - 3.0f, lpY + 0.95f, lpZ + 0.5f, 4.6f, 1.9f, 1.5f, 0.18f, 0f, 0f, 0.58f, 0.52f, 0.46f, 0.82f, 0.76f, 0.66f, 2.0f, 0f, 0f, depthShader)
        drawObj(blockMesh, lpX - 3.0f, lpY + 1.38f, lpZ + 0.5f, 4.68f, 0.16f, 1.58f, 0.18f, 0f, 0f, 0.72f, 0.54f, 0.22f, 0.90f, 0.72f, 0.32f, 0.3f, 3f, 0f, depthShader)
        drawBannerLine(lpX + 0.6f, lpY + 4.4f, lpZ + 0.4f, lpX + 4.4f, lpY + 3.8f, lpZ - 1.2f, depthShader)

        // 5. Left-Front Campfire
        val cfX = firePos0.x; val cfZ = firePos0.z; val cfY = groundH(cfX, cfZ)
        for (i in 0 until 9) {
            val a = i * (MathUtils.PI2 / 9f)
            drawObj(rockMesh, cfX + cos(a) * 0.86f, cfY + 0.16f, cfZ + sin(a) * 0.86f, 0.32f, 0.22f, 0.28f, a, 0.1f, 0f, 0.36f, 0.33f, 0.31f, 0.58f, 0.54f, 0.49f, 0.4f, 4f, 0f, depthShader)
        }
        for (k in 0..2) {
            val a = k * 1.05f + 0.3f
            drawObj(blockMesh, cfX, cfY + 0.22f, cfZ, 1.25f, 0.18f, 0.18f, a, 0f, 0.18f, 0.24f, 0.15f, 0.10f, 0.38f, 0.24f, 0.15f, 0.3f, 1f, 0f, depthShader)
        }
        if (!isShadowPass) {
            val fl0 = 0.88f + 0.14f * sin(time * 11f)
            drawObj(crystalMesh, cfX, cfY + 0.58f, cfZ, 0.34f, 0.65f * fl0, 0.34f, time * 2.2f, 0f, 0f, 2.8f, 0.82f, 0.16f, 3.2f, 2.15f, 0.50f, 0.8f, 3f, 0.96f, depthShader)
        }

        // 6. Left Foreground Weathered Wooden Fence & Beveled Supply Crates
        drawWoodenFence(-8.6f, 5.2f, 0.48f, depthShader)
        drawObj(crateMesh, -8.8f, groundH(-8.8f, 3.1f) - 0.02f, 3.1f, 1.15f, 1.15f, 1.15f, 0.32f, 0f, 0f, 0.32f, 0.21f, 0.13f, 0.54f, 0.38f, 0.24f, 1.1f, 1f, 0f, depthShader)
        drawObj(crateMesh, -7.2f, groundH(-7.2f, -0.2f) - 0.02f, -0.2f, 0.88f, 0.88f, 0.88f, -0.45f, 0f, 0f, 0.30f, 0.19f, 0.12f, 0.50f, 0.35f, 0.22f, 0.9f, 1f, 0f, depthShader)

        // 7. Right Foreground: Stepped Ruin Corner (Variant B rotated 90 deg) + Stone Fire Brazier (Variant C rotated 180 deg) + Banners + Wooden Fence
        val rpX = 8.4f; val rpZ = 3.8f; val rpY = groundH(rpX, rpZ)
        drawObj(pillarMeshB, rpX, rpY - 0.08f, rpZ, 0.95f, 0.85f, 0.95f, 1.35f, 0f, 0f, 0.58f, 0.52f, 0.45f, 0.84f, 0.78f, 0.68f, 3.6f, 0f, 0f, depthShader)
        for (st in 0..3) {
            drawObj(blockMesh, rpX - 1.8f - st * 0.52f, rpY + 0.16f + st * 0.24f, rpZ + 1.8f - st * 0.30f, 2.4f, 0.28f, 0.62f, -0.48f, 0f, 0f, 0.58f, 0.53f, 0.47f, 0.82f, 0.77f, 0.68f, 1.2f, 0f, 0f, depthShader)
        }
        drawBannerLine(rpX + 0.2f, rpY + 2.9f, rpZ - 0.3f, rpX + 3.4f, rpY + 2.6f, rpZ + 1.4f, depthShader)
        val bzX = firePos1.x; val bzZ = firePos1.z; val bzY = groundH(bzX, bzZ)
        drawObj(pillarMeshC, bzX, bzY - 0.05f, bzZ, 0.48f, 0.34f, 0.48f, 3.26f, 0f, 0f, 0.56f, 0.51f, 0.45f, 0.80f, 0.75f, 0.66f, 1.5f, 0f, 0f, depthShader)
        if (!isShadowPass) {
            val fl0 = 0.88f + 0.14f * sin(time * 11f)
            drawObj(crystalMesh, bzX, bzY + 1.62f, bzZ, 0.28f, 0.50f * fl0, 0.28f, -time * 2.0f, 0f, 0f, 2.8f, 0.84f, 0.16f, 3.2f, 2.18f, 0.50f, 0.6f, 3f, 0.96f, depthShader)
        }
        drawWoodenFence(9.6f, -4.6f, -0.18f, depthShader)

        // 8. Sunken Weathered Flagstone Stepping Path
        val pathPts = arrayOf(
            -5.2f to 6.8f, -4.1f to 5.8f, -3.2f to 4.9f,
            3.2f to 0.4f, 3.8f to -0.9f, 4.3f to -2.2f, 4.6f to -3.5f, 4.4f to -4.8f,
        )
        for ((idx, pt) in pathPts.withIndex()) {
            val sx = pt.first; val sz = pt.second; val sy = groundH(sx, sz)
            drawObj(blockMesh, sx, sy - 0.01f, sz, 1.05f + (idx % 2) * 0.28f, 0.12f, 0.74f, 0.35f + idx * 0.42f, 0f, 0f, 0.56f, 0.52f, 0.47f, 0.74f, 0.70f, 0.63f, 0.2f, 4f, 0f, depthShader)
        }

        // 9. Branched Ribbed Saguaro Cacti + Barrel Cactus Cluster with desert bloom!
        val cacti = arrayOf(
            Triple(-10.5f, 4.2f, 1.05f), Triple(-1.8f, -2.5f, 0.78f), Triple(10.8f, 5.8f, 1.12f),
            Triple(8.4f, -8.5f, 0.92f), Triple(-11.2f, -6.5f, 0.85f),
        )
        val cactusYaws = floatArrayOf(0.28f, -0.32f, -0.25f, 0.35f, 0.18f)
        for ((idx, c) in cacti.withIndex()) {
            val cx = c.first; val cz = c.second; val sc = c.third; val cy = groundH(cx, cz)
            drawObj(rockMesh, cx + 0.36f * sc, cy + 0.08f, cz + 0.22f * sc, 0.38f * sc, 0.20f * sc, 0.32f * sc, idx * 1.1f, 0f, 0f, 0.62f, 0.54f, 0.44f, 0.85f, 0.76f, 0.62f, 0.3f, 4f, 0f, depthShader)
            drawObj(rockMesh, cx - 0.30f * sc, cy + 0.06f, cz - 0.26f * sc, 0.28f * sc, 0.16f * sc, 0.26f * sc, idx * 2.1f, 0f, 0f, 0.58f, 0.51f, 0.41f, 0.82f, 0.73f, 0.59f, 0.3f, 4f, 0f, depthShader)
            drawObj(cactusMesh, cx, cy - 0.05f, cz, sc, sc, sc, cactusYaws[idx], 0f, 0f, 0.20f, 0.42f, 0.18f, 0.48f, 0.70f, 0.26f, 2.7f * sc, 2f, 0f, depthShader)
        }
        // Foreground right-side barrel cactus cluster with vibrant pink desert flower
        val bcX = 3.8f; val bcZ = 5.4f; val bcY = groundH(bcX, bcZ)
        drawObj(barrelCactusMesh, bcX, bcY - 0.04f, bcZ, 1.05f, 1.05f, 1.05f, 0.4f, 0f, 0f, 0.20f, 0.42f, 0.18f, 0.46f, 0.68f, 0.26f, 0.9f, 2f, 0f, depthShader)
        drawObj(barrelCactusMesh, bcX - 0.56f, bcY - 0.05f, bcZ + 0.22f, 0.68f, 0.64f, 0.68f, 1.7f, 0f, 0f, 0.20f, 0.40f, 0.18f, 0.44f, 0.66f, 0.25f, 0.6f, 2f, 0f, depthShader)
        drawObj(crystalMesh, bcX, bcY + 0.90f, bcZ, 0.16f, 0.18f, 0.16f, 0.2f, 0f, 0f, 0.92f, 0.22f, 0.48f, 1.05f, 0.45f, 0.68f, 0.2f, 3f, 0.25f, depthShader)

        // 10. Distant Monumental Ruin Arch (Variants C & B rotated differently!) + Smooth Rounded Desert Boulders
        val archX = -7.5f; val archZ = -19.5f; val archY = groundH(archX, archZ)
        drawObj(pillarMeshC, archX - 2.6f, archY - 0.2f, archZ, 1.3f, 1.6f, 1.3f, 1.65f, 0f, 0f, 0.58f, 0.52f, 0.44f, 0.84f, 0.77f, 0.65f, 6.5f, 0f, 0f, depthShader)
        drawObj(pillarMeshB, archX + 2.6f, archY - 0.2f, archZ, 1.3f, 1.6f, 1.3f, 4.55f, 0f, 0f, 0.58f, 0.52f, 0.44f, 0.84f, 0.77f, 0.65f, 6.5f, 0f, 0f, depthShader)
        drawObj(blockMesh, archX, archY + 6.8f, archZ, 7.6f, 1.25f, 1.85f, 0.05f, 0f, 0f, 0.60f, 0.54f, 0.45f, 0.84f, 0.77f, 0.65f, 1.5f, 0f, 0f, depthShader)

        val boulders = arrayOf(
            Triple(-10.8f, 1.2f, 1.85f), Triple(-5.8f, -8.5f, 1.35f), Triple(6.8f, -12.5f, 1.65f),
            Triple(12.2f, -1.2f, 1.45f), Triple(-2.4f, -12.2f, 1.15f), Triple(2.4f, 5.2f, 0.62f),
        )
        for ((idx, b) in boulders.withIndex()) {
            val bx = b.first; val bz = b.second; val bs = b.third; val by = groundH(bx, bz)
            drawObj(rockMesh, bx, by + bs * 0.28f, bz, bs * 1.15f, bs * 0.72f, bs * 0.95f, idx * 1.4f, 0.1f, 0f, 0.62f, 0.54f, 0.44f, 0.86f, 0.77f, 0.63f, bs, 4f, 0f, depthShader)
        }
    }

    private fun drawCrystalCluster(x: Float, z: Float, isTurquoise: Boolean, depthShader: ShaderProgram?) {
        val y = groundH(x, z)
        drawObj(rockMesh, x, y + 0.16f, z, 0.68f, 0.34f, 0.60f, x, 0f, 0f, 0.24f, 0.25f, 0.28f, 0.40f, 0.40f, 0.44f, 0.5f, 4f, 0f, depthShader)
        val br = if (isTurquoise) 0.16f else 2.2f
        val bg = if (isTurquoise) 1.40f else 0.72f
        val bb = if (isTurquoise) 2.25f else 0.14f
        val tr = if (isTurquoise) 0.72f else 3.0f
        val tg = if (isTurquoise) 2.60f else 1.85f
        val tb = if (isTurquoise) 3.15f else 0.44f
        drawObj(crystalMesh, x, y + 0.58f, z, 0.28f, 0.62f, 0.28f, 0.3f, 0.10f, -0.08f, br, bg, bb, tr, tg, tb, 0.8f, 3f, 0.92f, depthShader)
        drawObj(crystalMesh, x + 0.28f, y + 0.42f, z + 0.14f, 0.20f, 0.42f, 0.20f, 1.1f, 0.28f, -0.24f, br, bg, bb, tr, tg, tb, 0.6f, 3f, 0.90f, depthShader)
        drawObj(crystalMesh, x - 0.24f, y + 0.38f, z - 0.18f, 0.18f, 0.38f, 0.18f, -0.8f, -0.25f, 0.22f, br, bg, bb, tr, tg, tb, 0.6f, 3f, 0.90f, depthShader)
    }

    private fun drawWoodenFence(cx: Float, cz: Float, yaw: Float, depthShader: ShaderProgram?) {
        val cosY = cos(yaw); val sinY = sin(yaw)
        for (k in -1..1) {
            val px = cx + cosY * k * 1.85f
            val pz = cz - sinY * k * 1.85f
            val py = groundH(px, pz)
            drawObj(blockMesh, px, py + 0.60f, pz, 0.16f, 1.24f, 0.16f, yaw, 0f, 0f, 0.26f, 0.17f, 0.11f, 0.46f, 0.32f, 0.21f, 1.2f, 1f, 0f, depthShader)
        }
        val ry = groundH(cx, cz)
        drawObj(blockMesh, cx, ry + 0.90f, cz, 4.1f, 0.14f, 0.09f, yaw, 0f, 0f, 0.28f, 0.18f, 0.12f, 0.48f, 0.34f, 0.22f, 0.3f, 1f, 0f, depthShader)
        drawObj(blockMesh, cx, ry + 0.48f, cz, 4.1f, 0.14f, 0.09f, yaw, 0f, 0f, 0.28f, 0.18f, 0.12f, 0.48f, 0.34f, 0.22f, 0.3f, 1f, 0f, depthShader)
    }

    private fun drawBannerLine(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, depthShader: ShaderProgram?) {
        val dx = x1 - x0; val dz = z1 - z0
        val len = kotlin.math.hypot(dx.toDouble(), dz.toDouble()).toFloat()
        val yaw = kotlin.math.atan2(dx, dz)
        drawObj(blockMesh, (x0 + x1) * 0.5f, (y0 + y1) * 0.5f, (z0 + z1) * 0.5f, 0.05f, 0.05f, len, yaw, 0f, 0f, 0.24f, 0.16f, 0.11f, 0.36f, 0.26f, 0.18f, 0.1f, 1f, 0f, depthShader)
        for (k in 0..3) {
            val f = (k + 0.5f) / 4f
            val sag = sin(f * MathUtils.PI) * 0.28f
            val bx = MathUtils.lerp(x0, x1, f)
            val by = MathUtils.lerp(y0, y1, f) - sag - 0.38f
            val bz = MathUtils.lerp(z0, z1, f)
            val sway = sin(time * 3.5f + k * 0.9f) * 0.18f
            val isRed = (k % 2 == 0)
            drawObj(
                blockMesh, bx, by, bz, 0.06f, 0.72f, 0.52f, yaw, 0f, sway,
                if (isRed) 0.56f else 0.74f, if (isRed) 0.15f else 0.48f, if (isRed) 0.11f else 0.14f,
                if (isRed) 0.82f else 0.92f, if (isRed) 0.26f else 0.68f, if (isRed) 0.18f else 0.24f,
                0.75f, 3f, 0f, depthShader,
            )
        }
    }

    private fun renderAdditiveFlares() {
        val camRight = Vector3(camera.direction).crs(camera.up).nor()
        val camUp = Vector3(camRight).crs(camera.direction).nor()
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE)

        flareShader.bind()
        flareShader.setUniformMatrix("u_projView", camera.combined)
        flareShader.setUniformf("u_camRight", camRight)
        flareShader.setUniformf("u_camUp", camUp)

        val fl = 0.88f + 0.12f * sin(time * 10f)
        flareShader.setUniformf("u_center", firePos0.x, firePos0.y + 0.10f, firePos0.z)
        flareShader.setUniformf("u_size", 2.2f * fl)
        flareShader.setUniformf("u_color", 1.5f, 0.76f, 0.22f)
        flareShader.setUniformf("u_intensity", 0.78f * fl)
        flareQuad.render(flareShader, GL20.GL_TRIANGLES)

        flareShader.setUniformf("u_center", firePos1.x, firePos1.y + 0.05f, firePos1.z)
        flareShader.setUniformf("u_size", 1.7f * fl)
        flareShader.setUniformf("u_color", 1.5f, 0.80f, 0.24f)
        flareShader.setUniformf("u_intensity", 0.72f * fl)
        flareQuad.render(flareShader, GL20.GL_TRIANGLES)

        flareShader.setUniformf("u_center", 1.9f, groundH(1.9f, -1.2f) + 0.65f, -1.2f)
        flareShader.setUniformf("u_size", 1.5f)
        flareShader.setUniformf("u_color", 0.35f, 1.30f, 1.70f)
        flareShader.setUniformf("u_intensity", 0.68f)
        flareQuad.render(flareShader, GL20.GL_TRIANGLES)

        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    private fun buildDioramaGroundMesh(): Mesh {
        val n = 96; val size = 120f; val half = size * 0.5f; val step = size / n
        val verts = FloatArray((n + 1) * (n + 1) * 6)
        val idx = ShortArray(n * n * 6)
        var v = 0
        for (j in 0..n) {
            val z = -half + j * step
            for (i in 0..n) {
                val x = -half + i * step
                val y = groundH(x, z)
                val hx = (groundH(x + 0.5f, z) - groundH(x - 0.5f, z))
                val hz = (groundH(x, z + 0.5f) - groundH(x, z - 0.5f))
                val nx = -hx; val ny = 1f; val nz = -hz
                val inv = 1f / kotlin.math.sqrt(nx * nx + ny * ny + nz * nz)
                verts[v++] = x; verts[v++] = y; verts[v++] = z
                verts[v++] = nx * inv; verts[v++] = ny * inv; verts[v++] = nz * inv
            }
        }
        var ii = 0
        for (j in 0 until n) {
            for (i in 0 until n) {
                val a = (j * (n + 1) + i).toShort(); val b = (a + 1).toShort()
                val c = (a + n + 1).toShort(); val d = (c + 1).toShort()
                idx[ii++] = a; idx[ii++] = c; idx[ii++] = b
                idx[ii++] = b; idx[ii++] = c; idx[ii++] = d
            }
        }
        return Mesh(true, (n + 1) * (n + 1), idx.size, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
            setVertices(verts); setIndices(idx)
        }
    }

    private fun buildClusteredGrassMesh(): Mesh {
        val blades = 6
        val verts = FloatArray(blades * 5 * 7)
        val idx = ShortArray(blades * 9)
        var v = 0; var ii = 0
        val rnd = RandomXS128(42L)
        for (b in 0 until blades) {
            val baseV = (b * 5).toShort()
            val ang = b * (MathUtils.PI2 / blades) + (rnd.nextFloat() - 0.5f) * 0.4f
            val ca = cos(ang); val sa = sin(ang)
            val rx = -sa; val rz = ca
            val h = 0.55f + rnd.nextFloat() * 0.34f
            val lean = 0.22f + rnd.nextFloat() * 0.24f
            val w0 = 0.052f; val w1 = 0.030f
            verts[v++] = -rx * w0; verts[v++] = 0f; verts[v++] = -rz * w0; verts[v++] = ca * 0.3f; verts[v++] = 0.95f; verts[v++] = sa * 0.3f; verts[v++] = 0f
            verts[v++] = rx * w0; verts[v++] = 0f; verts[v++] = rz * w0; verts[v++] = ca * 0.3f; verts[v++] = 0.95f; verts[v++] = sa * 0.3f; verts[v++] = 0f
            val mx = ca * lean * 0.35f; val mz = sa * lean * 0.35f
            verts[v++] = mx - rx * w1; verts[v++] = h * 0.55f; verts[v++] = mz - rz * w1; verts[v++] = ca * 0.3f; verts[v++] = 0.95f; verts[v++] = sa * 0.3f; verts[v++] = 0.55f
            verts[v++] = mx + rx * w1; verts[v++] = h * 0.55f; verts[v++] = mz + rz * w1; verts[v++] = ca * 0.3f; verts[v++] = 0.95f; verts[v++] = sa * 0.3f; verts[v++] = 0.55f
            verts[v++] = ca * lean; verts[v++] = h; verts[v++] = sa * lean; verts[v++] = ca * 0.25f; verts[v++] = 0.97f; verts[v++] = sa * 0.25f; verts[v++] = 1f
            idx[ii++] = baseV; idx[ii++] = (baseV + 1).toShort(); idx[ii++] = (baseV + 2).toShort()
            idx[ii++] = (baseV + 1).toShort(); idx[ii++] = (baseV + 3).toShort(); idx[ii++] = (baseV + 2).toShort()
            idx[ii++] = (baseV + 2).toShort(); idx[ii++] = (baseV + 3).toShort(); idx[ii++] = (baseV + 4).toShort()
        }
        val m = Mesh(true, blades * 5, idx.size, VertexAttribute.Position(), VertexAttribute.Normal(), VertexAttribute(Usage.Generic, 1, "a_tip")).apply {
            setVertices(verts); setIndices(idx)
        }
        val count = 420
        m.enableInstancedRendering(true, count, VertexAttribute(Usage.Generic, 4, "a_inst0"), VertexAttribute(Usage.Generic, 4, "a_inst1"))
        val data = FloatArray(count * 8)
        val clusters = arrayOf(
            -8.2f to 4.8f, -10.2f to 3.8f, -5.8f to 4.4f, -1.5f to 5.8f, 1.8f to 5.6f,
            4.8f to 5.2f, 9.6f to 5.4f, 8.2f to 1.6f, -6.2f to -1.8f, 6.2f to -4.2f,
            -2.4f to -5.4f, 2.2f to -6.2f, -9.8f to -5.8f, 10.4f to -3.6f,
        )
        for (i in 0 until count) {
            val c = clusters[i % clusters.size]
            val r = rnd.nextFloat() * rnd.nextFloat() * 3.4f
            val a = rnd.nextFloat() * MathUtils.PI2
            val gx = c.first + cos(a) * r
            val gz = c.second + sin(a) * r
            val gy = groundH(gx, gz)
            val o = i * 8
            data[o] = gx; data[o + 1] = gy - 0.03f; data[o + 2] = gz; data[o + 3] = 0.65f + rnd.nextFloat() * 0.72f
            data[o + 4] = rnd.nextFloat() * MathUtils.PI2; data[o + 5] = rnd.nextFloat(); data[o + 6] = rnd.nextFloat() * 6.28f; data[o + 7] = 0f
        }
        m.setInstanceData(data, 0, data.size)
        return m
    }

    private fun captureScreenshot(path: String) {
        val w = Gdx.graphics.backBufferWidth
        val h = Gdx.graphics.backBufferHeight
        val buf = BufferUtils.newByteBuffer(w * h * 4)
        Gdx.gl.glPixelStorei(GL20.GL_PACK_ALIGNMENT, 1)
        Gdx.gl.glReadPixels(0, 0, w, h, GL20.GL_RGBA, GL20.GL_UNSIGNED_BYTE, buf)
        val pm = Pixmap(w, h, Pixmap.Format.RGBA8888)
        val dst = pm.pixels
        val row = ByteArray(w * 4)
        for (y in 0 until h) {
            buf.position((h - 1 - y) * w * 4)
            buf.get(row)
            dst.position(y * w * 4)
            dst.put(row)
        }
        dst.position(0)
        PixmapIO.writePNG(Gdx.files.absolute(path), pm)
        pm.dispose()
    }

    override fun resize(width: Int, height: Int) {
        camera.viewportWidth = width.toFloat()
        camera.viewportHeight = height.toFloat()
        camera.update()
    }

    override fun dispose() {
        sceneFbo?.dispose(); depthFbo?.dispose(); ssaoA?.dispose(); ssaoB?.dispose()
        shadowMapper.dispose(); skyRenderer.dispose(); fsQuad.dispose()
        shrineMesh.dispose(); pillarMeshA.dispose(); pillarMeshB.dispose(); pillarMeshC.dispose()
        cactusMesh.dispose(); barrelCactusMesh.dispose(); crateMesh.dispose()
        crystalMesh.dispose(); swordMesh.dispose(); blockMesh.dispose(); rockMesh.dispose()
        flareQuad.dispose(); groundMesh.dispose(); grassMesh.dispose()
        styleShader.dispose(); groundShader.dispose(); grassShader.dispose(); flareShader.dispose()
        viewDepthShader.dispose(); ssaoShader.dispose(); ssaoBlurShader.dispose(); compositeShader.dispose()
    }

    private companion object {
        const val FS_VERTEX = """
in vec3 a_position;
out vec2 v_uv;
void main() {
    v_uv = a_position.xy * 0.5 + 0.5;
    gl_Position = vec4(a_position.xy, 0.0, 1.0);
}
"""

        const val VIEW_DEPTH_VERTEX = """
in vec3 a_position;
uniform mat4 u_projView;
uniform mat4 u_model;
void main() {
    gl_Position = u_projView * (u_model * vec4(a_position, 1.0));
}
"""

        // 16-tap rotated Screen-Space Ambient Occlusion (SSAO) from 24-bit packed camera depth!
        const val SSAO_FRAGMENT = """
in vec2 v_uv;
uniform sampler2D u_depth;
uniform vec2 u_texel;
uniform vec2 u_nearFar;
out vec4 fragColor;

float unpackD(vec3 rgb) { return dot(rgb, vec3(1.0, 1.0 / 255.0, 1.0 / 65025.0)); }
float linearize(float z) {
    float n = u_nearFar.x, f = u_nearFar.y;
    return (2.0 * n * f) / (f + n - (z * 2.0 - 1.0) * (f - n));
}

void main() {
    float d0 = unpackD(texture(u_depth, v_uv).rgb);
    if (d0 >= 0.999) { fragColor = vec4(1.0); return; }
    float z0 = linearize(d0);

    // Interleaved-gradient rotation angle per pixel -> zero banding
    float ang = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) * 6.2831853;
    float ca = cos(ang), sa = sin(ang);
    mat2 rot = mat2(ca, -sa, sa, ca);

    // Radius in pixels scales inversely with linear depth so world-space AO radius stays ~1.1m!
    float radPx = clamp(24.0 / max(z0 * 0.075, 0.8), 3.0, 22.0);
    float occ = 0.0;
    const int TAPS = 16;
    for (int i = 0; i < TAPS; i++) {
        float fi = (float(i) + 0.5) / float(TAPS);
        float r = sqrt(fi) * radPx;
        float theta = float(i) * 2.3999632; // Golden angle Vogel spiral
        vec2 off = rot * vec2(cos(theta), sin(theta)) * r * u_texel;
        float ds = unpackD(texture(u_depth, clamp(v_uv + off, vec2(0.001), vec2(0.999))).rgb);
        float zs = linearize(ds);
        float diff = z0 - zs;
        // Occlude when neighbor is closer than us within 1.45m (contact & crevice AO, zero far halo!)
        float range = 1.0 - smoothstep(0.06, 1.55, abs(diff));
        occ += smoothstep(0.02, 0.32, diff) * range;
    }
    float ao = 1.0 - clamp((occ / float(TAPS)) * 1.65, 0.0, 0.78);
    fragColor = vec4(ao, ao, ao, 1.0);
}
"""

        const val SSAO_BLUR_FRAGMENT = """
in vec2 v_uv;
uniform sampler2D u_ao;
uniform sampler2D u_depth;
uniform vec2 u_dir;
uniform vec2 u_nearFar;
out vec4 fragColor;

float unpackD(vec3 rgb) { return dot(rgb, vec3(1.0, 1.0 / 255.0, 1.0 / 65025.0)); }
float linearize(float z) {
    float n = u_nearFar.x, f = u_nearFar.y;
    return (2.0 * n * f) / (f + n - (z * 2.0 - 1.0) * (f - n));
}

void main() {
    float z0 = linearize(unpackD(texture(u_depth, v_uv).rgb));
    float sum = texture(u_ao, v_uv).r * 0.28;
    float wSum = 0.28;
    for (int i = -2; i <= 2; i++) {
        if (i == 0) continue;
        vec2 uv = clamp(v_uv + u_dir * float(i), vec2(0.001), vec2(0.999));
        float zs = linearize(unpackD(texture(u_depth, uv).rgb));
        float w = (abs(i) == 1 ? 0.24 : 0.12) * exp(-abs(z0 - zs) * 2.2);
        sum += texture(u_ao, uv).r * w;
        wSum += w;
    }
    float ao = sum / max(wSum, 0.001);
    fragColor = vec4(ao, ao, ao, 1.0);
}
"""

        const val STYLE_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
uniform mat4 u_projView;
uniform mat4 u_model;
out vec3 v_normal;
out vec3 v_world;
out vec3 v_local;

void main() {
    vec4 world = u_model * vec4(a_position, 1.0);
    v_world = world.xyz;
    vec3 modelScale = max(vec3(length(u_model[0].xyz), length(u_model[1].xyz), length(u_model[2].xyz)), vec3(0.0001));
    mat3 rotOnly = mat3(u_model[0].xyz / modelScale.x, u_model[1].xyz / modelScale.y, u_model[2].xyz / modelScale.z);
    v_normal = normalize(rotOnly * normalize(a_normal / modelScale));
    v_local = a_position * modelScale;
    gl_Position = u_projView * world;
}
"""

        // Velvety 12-tap rotated Vogel-disk soft-penumbra PCF shadow sampler (zero distant-hill seams or acne!)
        const val SOFT_SHADOW_GLSL = """
uniform sampler2D u_shadowMap;
uniform mat4 u_lightProjView;
uniform float u_shadowTexel;

float unpackShD(vec3 rgb) { return dot(rgb, vec3(1.0, 1.0 / 255.0, 1.0 / 65025.0)); }

float sampleSoftShadow(vec3 worldPos, vec3 normal, vec3 lightDir) {
    float ndl = max(dot(normal, lightDir), 0.0);
    // Clean normal-offset bias prevents self-shadow acne & corner shadow-bleed on beveled pillars and rocks
    vec3 biasedPos = worldPos + normal * mix(0.085, 0.022, ndl) + lightDir * 0.025;
    vec4 ls = u_lightProjView * vec4(biasedPos, 1.0);
    vec3 proj = ls.xyz / ls.w * 0.5 + 0.5;
    if (proj.x <= 0.01 || proj.x >= 0.99 || proj.y <= 0.01 || proj.y >= 0.99 || proj.z >= 0.999) return 1.0;

    // Smooth fade near shadow frustum edges so distant dunes never show a cut-off line
    float edgeDist = min(min(proj.x, 1.0 - proj.x), min(proj.y, 1.0 - proj.y));
    float edgeFade = smoothstep(0.01, 0.12, edgeDist);

    float bias = mix(0.0028, 0.0006, ndl);
    float ang = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) * 6.2831853;
    float ca = cos(ang), sa = sin(ang);
    mat2 rot = mat2(ca, -sa, sa, ca);

    float lit = 0.0;
    float spread = u_shadowTexel * 2.35;
    const int TAPS = 12;
    for (int i = 0; i < TAPS; i++) {
        float r = sqrt((float(i) + 0.5) / float(TAPS)) * spread;
        float theta = float(i) * 2.3999632;
        vec2 off = rot * vec2(cos(theta), sin(theta)) * r;
        float mapD = unpackShD(texture(u_shadowMap, proj.xy + off).rgb);
        lit += (proj.z - bias <= mapD) ? 1.0 : 0.0;
    }
    return mix(1.0, lit / float(TAPS), edgeFade);
}
"""

        val STYLE_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in vec3 v_local;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform vec3 u_fire0;
uniform vec3 u_fire1;
uniform float u_time;
uniform vec3 u_baseCol;
uniform vec3 u_topCol;
uniform float u_gradH;
uniform float u_matType;
uniform float u_emissive;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}
${Atmosphere.GLSL_PBR}
$SOFT_SHADOW_GLSL

float h21(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float sN(vec2 p) {
    vec2 i = floor(p); vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(h21(i), h21(i + vec2(1.0, 0.0)), f.x),
               mix(h21(i + vec2(0.0, 1.0)), h21(i + vec2(1.0, 1.0)), f.x), f.y);
}
float fbm2(vec2 p) { return sN(p) * 0.65 + sN(p * 2.3 + vec2(4.1, -2.7)) * 0.35; }

void main() {
    vec3 geomN = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);

    // 1. Vertical Color Gradient (warmer dusty base -> sun-bleached top)
    float gradT = clamp(v_local.y / u_gradH, 0.0, 1.0);
    vec3 albedo = mix(u_baseCol, u_topCol, smoothstep(0.0, 1.0, gradT));

    // 2. Material-Aware Subtle Painterly Surface Texture (soft hand-painted wash, never harsh grid!)
    vec2 triUv = abs(geomN.y) > 0.65 ? v_local.xz : vec2(v_local.x + v_local.z, v_local.y);
    float mottle = fbm2(triUv * 1.15);
    float warmWash = sN(triUv * 0.55 + vec2(3.2, -1.9));
    float fine = sN(triUv * 5.2);
    float bumpH = mottle * 0.6 + fine * 0.4;
    float bumpStr = 0.05;

    if (u_matType < 0.5) {
        // Carved stylized sandstone: organic wobbled stone courses + warm/cool painterly mottle + sandy top dust
        vec2 wobble = vec2(sN(triUv * 2.2) - 0.5, sN(triUv * 2.2 + vec2(5.1, 2.3)) - 0.5) * 0.06;
        vec2 buv = vec2(triUv.x * 0.48, triUv.y * 0.72) + wobble;
        buv.x += mod(floor(buv.y), 2.0) * 0.5;
        vec2 bf = fract(buv);
        float seam = smoothstep(0.012, 0.052, min(min(bf.x, 1.0 - bf.x), min(bf.y, 1.0 - bf.y)));
        float blockVar = 0.95 + 0.10 * h21(floor(buv));
        albedo *= blockVar * (0.92 + 0.15 * mottle) * (0.91 + 0.09 * seam);
        albedo = mix(albedo, albedo * vec3(1.06, 1.01, 0.92), warmWash * 0.35);
        // Warm sunlit desert sand dust settled on top ledges
        albedo = mix(albedo, vec3(0.90, 0.81, 0.66), smoothstep(0.62, 0.96, geomN.y) * 0.28);
        bumpH = seam * 0.45 + mottle * 0.55;
        bumpStr = 0.09;
    } else if (u_matType < 1.5) {
        // Weathered timber wood: warm directional plank grain + soft worn grooves
        float grain = fbm2(vec2(triUv.x * 1.1, triUv.y * 6.5));
        albedo *= (0.84 + 0.30 * grain);
        bumpH = grain;
        bumpStr = 0.08;
    } else if (u_matType < 2.5) {
        // Stylized ribbed saguaro & barrel cactus: warm-lime sunlit rib crests, deeper cool-teal valleys, subtle spine flecks!
        float ribCurv = clamp(length(fwidth(geomN)) * 1.4, 0.0, 1.0);
        vec2 radial = length(v_local.xz) > 0.01 ? normalize(v_local.xz) : vec2(1.0, 0.0);
        float ridge = smoothstep(0.55, 0.96, abs(dot(radial, normalize(geomN.xz + vec2(0.0001)))));
        vec3 valleyCol = albedo * vec3(0.56, 0.70, 0.64);
        vec3 ridgeCol = albedo * vec3(1.16, 1.14, 0.92);
        albedo = mix(valleyCol, ridgeCol, ridge * 0.78 + 0.22);
        // Subtle warm-cream areole / spine dots spaced along rib crests
        float spineBand = smoothstep(0.84, 0.98, sin(v_local.y * 34.0) * 0.5 + 0.5) * smoothstep(0.75, 0.95, ridge);
        albedo = mix(albedo, vec3(0.90, 0.86, 0.68), spineBand * 0.32 * (1.0 - ribCurv * 0.5));
        albedo *= (0.93 + 0.14 * mottle);
        bumpStr = 0.035;
    } else if (u_matType > 3.5) {
        // Smooth stylized desert rock & flagstones: warm sandstone wash + pale sand dust on top, ZERO hard edge seams!
        albedo *= (0.91 + 0.16 * mottle);
        albedo = mix(albedo, vec3(0.89, 0.80, 0.65), smoothstep(0.52, 0.92, geomN.y) * 0.34);
        bumpStr = 0.045;
    }

    vec3 n = perturbNormal(v_world, geomN, bumpH, bumpStr);

    // 3. Clean Sunlit Lighting (no harsh screen-space fwidth white outlines on rocks or shadowed edges!)
    float shadow = sampleSoftShadow(v_world, geomN, u_lightDir);
    float ndlGeom = max(dot(geomN, u_lightDir), 0.0);

    // Subtle sunlit-only bevel catchlight strictly on carved stone & wood (never in shadow, never on smooth rocks!)
    if (u_matType < 1.5) {
        float curv = clamp(length(fwidth(geomN)) * 0.85, 0.0, 1.0);
        float edgeCatch = smoothstep(0.18, 0.58, curv) * ndlGeom * shadow;
        albedo = mix(albedo, min(albedo * 1.18 + vec3(0.05, 0.04, 0.025), vec3(1.0)), edgeCatch * 0.32);
    }

    // 4. Warm Golden Desert Sunlight vs Cool Dusty-Taupe/Mauve Shadows!
    float baseAO = mix(0.78, 1.0, smoothstep(0.0, 0.45, v_local.y));
    float underAO = mix(0.78, 1.0, smoothstep(-0.35, 0.25, geomN.y));
    float ao = baseAO * underAO;

    float wrapDiff = clamp((dot(n, u_lightDir) + 0.12) / 1.12, 0.0, 1.0);
    vec3 sunCol = vec3(1.26, 1.10, 0.84);
    vec3 skyFill = mix(vec3(0.42, 0.42, 0.48), vec3(0.39, 0.44, 0.56), 0.5 + 0.5 * n.y);
    vec3 halfVec = normalize(u_lightDir + viewDir);
    float specPow = (u_matType > 3.5) ? 14.0 : 24.0;
    float specAmt = (u_matType > 3.5) ? 0.05 : 0.11;
    float spec = pow(max(dot(n, halfVec), 0.0), specPow) * specAmt * shadow * smoothstep(0.0, 0.25, ndlGeom);
    // Gentle sun-gated rim light (never creates glowing white borders on shadowed silhouettes!)
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 3.6) * 0.08 * shadow * smoothstep(0.05, 0.45, ndlGeom);

    vec3 lit = albedo * (skyFill * ao + sunCol * wrapDiff * shadow * 0.92) + vec3(1.12, 0.99, 0.80) * (spec + rim);

    // Focused warm flickering campfire & brazier point-light bounce (smooth finite falloff so clearing shadows stay cool-taupe!)
    float flick = 0.90 + 0.10 * sin(u_time * 10.5);
    vec3 toF0 = u_fire0 - v_world; float d0 = length(toF0);
    float f0Att = pow(clamp(1.0 - d0 / 4.2, 0.0, 1.0), 2.2);
    lit += albedo * vec3(2.20, 0.92, 0.24) * max(dot(n, toF0 / max(d0, 0.01)), 0.0) * f0Att * 1.15 * flick;
    vec3 toF1 = u_fire1 - v_world; float d1 = length(toF1);
    float f1Att = pow(clamp(1.0 - d1 / 3.8, 0.0, 1.0), 2.2);
    lit += albedo * vec3(2.10, 0.90, 0.24) * max(dot(n, toF1 / max(d1, 0.01)), 0.0) * f1Att * 1.05 * flick;

    float em = clamp(u_emissive, 0.0, 1.0);
    vec3 emCol = albedo * (0.68 + 0.42 * max(dot(n, u_lightDir), 0.0) + pow(1.0 - max(dot(n, viewDir), 0.0), 2.0) * 0.45);
    vec3 color = mix(lit, emCol, em);

    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, mix(0.58, 0.04, em));
    fragColor = vec4(color, 1.0);
}
"""

        const val GROUND_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
uniform mat4 u_projView;
out vec3 v_normal;
out vec3 v_world;
void main() {
    v_world = a_position;
    v_normal = normalize(a_normal);
    gl_Position = u_projView * vec4(a_position, 1.0);
}
"""

        val GROUND_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform vec3 u_fire0;
uniform vec3 u_fire1;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}
${Atmosphere.GLSL_PBR}
$SOFT_SHADOW_GLSL

float gHash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float gNoise(vec2 p) {
    vec2 i = floor(p); vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(gHash(i), gHash(i + vec2(1.0, 0.0)), f.x),
               mix(gHash(i + vec2(0.0, 1.0)), gHash(i + vec2(1.0, 1.0)), f.x), f.y);
}

void main() {
    vec3 n = normalize(v_normal);

    // Silky warm golden-cream sunlit desert sand with broad, soft wind-sculpted ripples (never noisy!)
    float warp = gNoise(v_world.xz * 0.14) * 2.8 + gNoise(v_world.xz * 0.32) * 0.9;
    float ripple = sin(v_world.x * 1.45 + v_world.z * 0.85 + warp) * 0.5 + 0.5;
    float broad = gNoise(v_world.xz * 0.07) * 0.65 + gNoise(v_world.xz * 0.18 + vec2(2.3, -1.7)) * 0.35;
    float fine = gNoise(v_world.xz * 2.4);
    vec3 sand = mix(vec3(0.87, 0.77, 0.61), vec3(0.95, 0.87, 0.71), broad * 0.65 + ripple * 0.22 + fine * 0.13);

    // Soft organic worn desert trail (subtle dusty taupe compaction, no hard stripes!)
    float pathCurve = sin(v_world.z * 0.15) * 2.6 + 1.2 + (gNoise(v_world.xz * 0.22) - 0.5) * 1.4;
    float pathDist = abs(v_world.x - pathCurve);
    float pathMask = (1.0 - smoothstep(1.2, 4.2, pathDist)) * (0.65 + 0.35 * gNoise(v_world.xz * 0.45));
    float rut = exp(-pow(abs(pathDist - 0.90) * 1.6, 2.0)) * 0.55;
    sand = mix(sand, vec3(0.76, 0.68, 0.57), pathMask * 0.26 + rut * 0.14);

    // Subtle silky normal perturbation so sand feels smooth & velvety like the reference!
    vec3 surfN = perturbNormal(v_world, n, ripple * 0.65 + fine * 0.35 - rut * 0.18, 0.055);
    float shadow = sampleSoftShadow(v_world, n, u_lightDir);
    float wrapDiff = clamp((dot(surfN, u_lightDir) + 0.08) / 1.08, 0.0, 1.0);
    // Warm golden sunlight vs genuine cool dusty slate-taupe shadow fill (never orange-peachy shadows!)
    vec3 sunCol = vec3(1.28, 1.12, 0.85);
    vec3 skyFill = vec3(0.39, 0.43, 0.55);
    vec3 color = sand * (skyFill + sunCol * wrapDiff * shadow * 0.92);

    // Focused warm glowing pools right around campfire & brazier (finite radius keeps diagonal shadow pure cool-taupe!)
    float flick = 0.90 + 0.10 * sin(u_time * 10.5);
    float d0 = length(v_world - u_fire0);
    float f0Att = pow(clamp(1.0 - d0 / 3.8, 0.0, 1.0), 2.2);
    color += sand * vec3(2.20, 0.90, 0.22) * f0Att * 1.10 * flick;
    float d1 = length(v_world - u_fire1);
    float f1Att = pow(clamp(1.0 - d1 / 3.4, 0.0, 1.0), 2.2);
    color += sand * vec3(2.10, 0.88, 0.24) * f1Att * 0.95 * flick;

    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 0.58);
    fragColor = vec4(color, 1.0);
}
"""

        const val GRASS_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in float a_tip;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform float u_time;
out vec3 v_normal;
out vec3 v_world;
out float v_tip;
out float v_var;
void main() {
    float yaw = a_inst1.x;
    float cy = cos(yaw), sy = sin(yaw);
    mat3 rotY = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy);
    vec3 world = a_inst0.xyz + rotY * (a_position * a_inst0.w);
    float wave = sin(u_time * 2.1 + a_inst1.z + a_inst0.x * 0.3);
    world.xz += vec2(0.08, 0.05) * a_tip * a_tip * a_inst0.w * (0.6 + 0.4 * wave);
    v_world = world;
    v_normal = normalize(rotY * a_normal);
    v_tip = a_tip;
    v_var = a_inst1.y;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val GRASS_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in float v_tip;
in float v_var;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}
$SOFT_SHADOW_GLSL

void main() {
    // Warm golden-amber dried desert wheat tufts with grounded darker roots
    vec3 base = mix(vec3(0.68, 0.54, 0.28), vec3(0.86, 0.72, 0.40), v_var);
    base *= mix(0.36, 1.15, smoothstep(0.0, 0.9, v_tip));
    vec3 n = normalize(gl_FrontFacing ? v_normal : -v_normal);
    float shadow = sampleSoftShadow(v_world, vec3(0.0, 1.0, 0.0), u_lightDir);
    float diff = max(dot(n, u_lightDir) * 0.65 + 0.35, 0.0);
    vec3 color = base * (vec3(0.39, 0.42, 0.52) + vec3(1.26, 1.10, 0.84) * diff * shadow * 0.92);
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 0.58);
    fragColor = vec4(color, 1.0);
}
"""

        const val FLARE_VERTEX = """
in vec3 a_position;
uniform mat4 u_projView;
uniform vec3 u_center;
uniform vec3 u_camRight;
uniform vec3 u_camUp;
uniform float u_size;
out vec2 v_uv;
void main() {
    v_uv = a_position.xy * 2.0;
    vec3 world = u_center + u_camRight * (a_position.x * u_size) + u_camUp * (a_position.y * u_size);
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        const val FLARE_FRAGMENT = """
in vec2 v_uv;
uniform float u_intensity;
uniform vec3 u_color;
out vec4 fragColor;
void main() {
    float r = length(v_uv);
    if (r > 1.0) discard;
    float core = exp(-r * r * 12.0);
    float halo = exp(-r * r * 3.2) * 0.55;
    float a = clamp((core * 1.2 + halo) * u_intensity, 0.0, 1.0);
    fragColor = vec4(u_color * (0.65 + 0.85 * core), a);
}
"""

        // Clean FXAA + Real SSAO contact/crevice multiply + airy balanced ACES daylight grade!
        const val COMPOSITE_FRAGMENT = """
in vec2 v_uv;
uniform sampler2D u_scene;
uniform sampler2D u_ao;
uniform vec2 u_texel;
out vec4 fragColor;

vec3 aces(vec3 x) {
    return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
}

vec3 sampleFxaa(sampler2D tex, vec2 uv, vec2 invRes) {
    vec3 nw = texture(tex, uv + vec2(-1.0, -1.0) * invRes).rgb;
    vec3 ne = texture(tex, uv + vec2( 1.0, -1.0) * invRes).rgb;
    vec3 sw = texture(tex, uv + vec2(-1.0,  1.0) * invRes).rgb;
    vec3 se = texture(tex, uv + vec2( 1.0,  1.0) * invRes).rgb;
    vec3 m  = texture(tex, uv).rgb;
    vec3 lw = vec3(0.299, 0.587, 0.114);
    float lnw = dot(nw, lw), lne = dot(ne, lw), lsw = dot(sw, lw), lse = dot(se, lw), lm = dot(m, lw);
    float lmin = min(lm, min(min(lnw, lne), min(lsw, lse)));
    float lmax = max(lm, max(max(lnw, lne), max(lsw, lse)));
    if (lmax - lmin < max(0.04, lmax * 0.10)) return m;
    vec2 d = vec2(-((lnw + lne) - (lsw + lse)), ((lnw + lsw) - (lne + lse)));
    float dr = max((lnw + lne + lsw + lse) * 0.03125, 0.0078125);
    d = clamp(d / (min(abs(d.x), abs(d.y)) + dr), vec2(-5.0), vec2(5.0)) * invRes;
    vec3 a = 0.5 * (texture(tex, uv + d * (1.0 / 3.0 - 0.5)).rgb + texture(tex, uv + d * (2.0 / 3.0 - 0.5)).rgb);
    vec3 b = a * 0.5 + 0.25 * (texture(tex, uv - d * 0.5).rgb + texture(tex, uv + d * 0.5).rgb);
    float lb = dot(b, lw);
    return (lb < lmin || lb > lmax) ? a : b;
}

void main() {
    vec3 col = sampleFxaa(u_scene, v_uv, u_texel);
    float ao = texture(u_ao, v_uv).r;
    // Tint SSAO softly warm-taupe/mauve so contact pockets & crevices feel lush and painterly, never black soot!
    vec3 aoTint = mix(vec3(0.42, 0.38, 0.43), vec3(1.0), ao);
    col *= aoTint;
    col = aces(col * 1.08);
    float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));
    col = mix(vec3(luma), col, 1.08);
    vec2 centered = v_uv * 2.0 - 1.0;
    col *= clamp(1.0 - dot(centered, centered) * 0.05, 0.85, 1.0);
    fragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
"""
    }
}
