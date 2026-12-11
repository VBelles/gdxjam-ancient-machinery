package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.utils.Disposable
import jam.ancient.combat.DebrisSystem
import jam.ancient.combat.Sentinel
import jam.ancient.combat.SentinelManager
import jam.ancient.combat.SentinelState
import kotlin.math.cos
import kotlin.math.sin

/**
 * Instanced combat VFX & enemy renderer:
 * 1. Multi-piece Clockwork Sentinels (20 orbiting stone/bronze shards + spinning bronze gear + glowing red eye core)
 * 2. Exploding tumbling debris shards & ember bursts ([DebrisSystem])
 * 3. Ocarina-of-Time style spinning crimson-gold Z-target lock-on reticle in 3D space
 */
class CombatRenderer : Disposable {
    private val shardMesh = organicRockMesh()
    private val gearMesh = loadObjMesh("models/temple_gear.obj", zUpToYUp = false)
    private val reticleQuad = quadMesh()

    private val shardShader = shader(SHARD_VERTEX, SHARD_FRAGMENT)
    private val shardDepthShader = shader(SHARD_DEPTH_VERTEX, ShadowMapper.DEPTH_FRAGMENT)
    private val gearShader = shader(GEAR_VERTEX, GEAR_FRAGMENT)
    private val gearDepthShader = shader(GEAR_DEPTH_VERTEX, ShadowMapper.DEPTH_FRAGMENT)
    private val reticleShader = shader(RETICLE_VERTEX, RETICLE_FRAGMENT)

    private val shardData = FloatArray(MAX_SHARDS * 12)
    private val gearData = FloatArray(MAX_SENTINELS * 8)
    private var packedShardFloats = 0
    private var packedGearFloats = 0

    private val camRight = Vector3()
    private val camUp = Vector3()

    init {
        shardMesh.enableInstancedRendering(
            false, MAX_SHARDS,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // x, y, z, scale
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // rotX, rotY, rotZ, material (0=stone,1=bronze,2=eye/ember)
            VertexAttribute(Usage.Generic, 4, "a_inst2"), // seed, glowBoost, 0, 0
        )
        gearMesh.enableInstancedRendering(
            false, MAX_SENTINELS,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // x, y, z, radius
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // spinAngle, hitFlash, 0, 0
        )
    }

    private fun packInstances(sentinels: SentinelManager, debris: DebrisSystem) {
        var so = 0
        var go = 0

        // 1. Pack every living Clockwork Sentinel into 1 core + up to 20 orbiting stone/bronze shell pieces + 1 spinning gear!
        for (s in sentinels.sentinels) {
            if (!s.alive) continue
            val telegraph = if (s.state == SentinelState.TELEGRAPH || s.state == SentinelState.LUNGE) 1f else 0f
            val flash = (s.hitFlash + telegraph * 0.65f).coerceIn(0f, 1.5f)

            // Central glowing crimson eye core
            if (so + 12 <= shardData.size) {
                shardData[so++] = s.pos.x; shardData[so++] = s.pos.y; shardData[so++] = s.pos.z
                shardData[so++] = 0.62f + telegraph * 0.14f
                shardData[so++] = s.spinPhase * 0.4f; shardData[so++] = s.spinPhase; shardData[so++] = 0f
                shardData[so++] = 2f // glowing crimson eye core
                shardData[so++] = s.seed; shardData[so++] = 1.0f + flash * 0.9f; shardData[so++] = 0f; shardData[so++] = 0f
            }

            // Orbiting fractured stone/bronze armor shards that visibly crack off as HP drops!
            val pieceCount = s.intactPieces
            val expand = if (s.state == SentinelState.TELEGRAPH) 0.78f else 1.0f
            for (k in 0 until pieceCount) {
                if (so + 12 > shardData.size) break
                val ring = if (k < 12) 0 else 1
                val idxInRing = if (ring == 0) k else k - 12
                val ringTotal = if (ring == 0) 12 else 8
                val ang = idxInRing * (MathUtils.PI2 / ringTotal) + s.spinPhase * (if (ring == 0) 1f else -1.4f)
                val elev = if (ring == 0) sin(idxInRing * 1.7f + s.spinPhase * 0.8f) * 0.55f else (if (idxInRing % 2 == 0) 0.72f else -0.72f)
                val orbitR = (if (ring == 0) 1.02f else 0.72f) * expand
                val cosE = cos(elev)
                val ox = cos(ang) * cosE * orbitR
                val oy = sin(elev) * orbitR
                val oz = sin(ang) * cosE * orbitR

                shardData[so++] = s.pos.x + ox
                shardData[so++] = s.pos.y + oy
                shardData[so++] = s.pos.z + oz
                shardData[so++] = if (ring == 0) 0.34f + (k % 3) * 0.06f else 0.28f
                shardData[so++] = ang; shardData[so++] = s.spinPhase + k; shardData[so++] = elev
                shardData[so++] = if (k % 3 == 0) 1f else 0f // mix of weathered stone & bronze plates
                shardData[so++] = (s.seed + k * 0.137f) % 1f
                shardData[so++] = flash
                shardData[so++] = 0f; shardData[so++] = 0f
            }

            // Spinning bronze halo gear around sentinel waist
            if (go + 8 <= gearData.size) {
                gearData[go++] = s.pos.x; gearData[go++] = s.pos.y; gearData[go++] = s.pos.z
                gearData[go++] = 1.25f * expand
                gearData[go++] = s.spinPhase * 1.6f; gearData[go++] = flash; gearData[go++] = 0f; gearData[go++] = 0f
            }
        }

        // 2. Pack all exploding dynamic debris shards into the exact same instanced draw call!
        for (i in 0 until debris.activeCount) {
            if (so + 12 > shardData.size) break
            val lifeFrac = (debris.age[i] / debris.life[i]).coerceIn(0f, 1f)
            val shrink = 1f - ((lifeFrac - 0.65f) / 0.35f).coerceIn(0f, 1f)
            shardData[so++] = debris.px[i]
            shardData[so++] = debris.py[i]
            shardData[so++] = debris.pz[i]
            shardData[so++] = debris.size[i] * shrink
            shardData[so++] = debris.rot[i]; shardData[so++] = debris.rot[i] * 1.3f; shardData[so++] = debris.rot[i] * 0.7f
            shardData[so++] = debris.mat[i]
            shardData[so++] = debris.seed[i]
            shardData[so++] = if (debris.mat[i] > 1.5f) (1f - lifeFrac) * 1.5f else 0f
            shardData[so++] = 0f; shardData[so++] = 0f
        }

        packedShardFloats = so
        packedGearFloats = go
        if (so > 0) shardMesh.setInstanceData(shardData, 0, so)
        if (go > 0) gearMesh.setInstanceData(gearData, 0, go)
    }

    fun renderShadow(shadow: ShadowMapper, sentinels: SentinelManager, debris: DebrisSystem) {
        packInstances(sentinels, debris)
        if (packedShardFloats > 0) {
            shardDepthShader.bind()
            shardDepthShader.setUniformMatrix("u_lightProjView", shadow.lightProjView)
            shardMesh.render(shardDepthShader, GL20.GL_TRIANGLES)
        }
        if (packedGearFloats > 0) {
            gearDepthShader.bind()
            gearDepthShader.setUniformMatrix("u_lightProjView", shadow.lightProjView)
            gearMesh.render(gearDepthShader, GL20.GL_TRIANGLES)
        }
    }

    fun render(camera: Camera, sentinels: SentinelManager, debris: DebrisSystem, time: Float) {
        if (packedShardFloats == 0 && packedGearFloats == 0 && (sentinels.sentinels.any { it.alive } || debris.activeCount > 0)) {
            packInstances(sentinels, debris)
        }

        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)

        if (packedShardFloats > 0) {
            shardShader.bind()
            shardShader.setUniformMatrix("u_projView", camera.combined)
            shardShader.setUniformf("u_camPos", camera.position)
            shardShader.setUniformf("u_lightDir", Atmosphere.lightDir)
            shardShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
            shardShader.setUniformf("u_time", time)
            shardMesh.render(shardShader, GL20.GL_TRIANGLES)
        }

        if (packedGearFloats > 0) {
            gearShader.bind()
            gearShader.setUniformMatrix("u_projView", camera.combined)
            gearShader.setUniformf("u_camPos", camera.position)
            gearShader.setUniformf("u_lightDir", Atmosphere.lightDir)
            gearShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
            gearShader.setUniformf("u_time", time)
            gearMesh.render(gearShader, GL20.GL_TRIANGLES)
        }
    }

    /** Ocarina-of-Time style Z-target lock-on diamond reticle (called after SkyRenderer!). */
    fun renderReticlePass(camera: Camera, lockedTarget: Sentinel?, time: Float) {
        if (lockedTarget != null && lockedTarget.alive) {
            renderReticle(camera, lockedTarget.pos, time)
        }
    }

    private fun renderReticle(camera: Camera, targetPos: Vector3, time: Float) {
        camRight.set(camera.direction).crs(camera.up).nor()
        camUp.set(camRight).crs(camera.direction).nor()

        Gdx.gl.glDisable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glDepthMask(false)
        Gdx.gl.glDisable(GL20.GL_CULL_FACE)
        Gdx.gl.glEnable(GL20.GL_BLEND)
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE)

        reticleShader.bind()
        reticleShader.setUniformMatrix("u_projView", camera.combined)
        reticleShader.setUniformf("u_center", targetPos)
        reticleShader.setUniformf("u_camRight", camRight)
        reticleShader.setUniformf("u_camUp", camUp)
        reticleShader.setUniformf("u_size", 2.3f + 0.18f * sin(time * 7f))
        reticleShader.setUniformf("u_time", time)
        reticleQuad.render(reticleShader, GL20.GL_TRIANGLES)

        Gdx.gl.glDisable(GL20.GL_BLEND)
        Gdx.gl.glDepthMask(true)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)
    }

    override fun dispose() {
        shardMesh.dispose()
        gearMesh.dispose()
        reticleQuad.dispose()
        shardShader.dispose()
        shardDepthShader.dispose()
        gearShader.dispose()
        gearDepthShader.dispose()
        reticleShader.dispose()
    }

    private companion object {
        const val MAX_SENTINELS = 48
        const val MAX_SHARDS = 2200

        const val SHARD_DEPTH_VERTEX = """
in vec3 a_position;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_lightProjView;

mat3 eulerRot(float rx, float ry, float rz) {
    float cx = cos(rx), sx = sin(rx);
    float cy = cos(ry), sy = sin(ry);
    float cz = cos(rz), sz = sin(rz);
    return mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy) *
           mat3(1.0, 0.0, 0.0, 0.0, cx, -sx, 0.0, sx, cx) *
           mat3(cz, -sz, 0.0, sz, cz, 0.0, 0.0, 0.0, 1.0);
}

void main() {
    mat3 rot = eulerRot(a_inst1.x, a_inst1.y, a_inst1.z);
    vec3 world = a_inst0.xyz + rot * (a_position * a_inst0.w);
    gl_Position = u_lightProjView * vec4(world, 1.0);
}
"""

        const val GEAR_DEPTH_VERTEX = """
in vec3 a_position;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_lightProjView;

void main() {
    float ang = a_inst1.x;
    float ca = cos(ang), sa = sin(ang);
    vec3 pFlat = vec3(a_position.x, a_position.z, -a_position.y);
    vec3 pRot = vec3(pFlat.x * ca - pFlat.z * sa, pFlat.y, pFlat.x * sa + pFlat.z * ca);
    vec3 world = a_inst0.xyz + pRot * vec3(a_inst0.w, 0.55, a_inst0.w);
    gl_Position = u_lightProjView * vec4(world, 1.0);
}
"""

        val SHARD_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
in vec4 a_inst2;
uniform mat4 u_projView;
out vec3 v_normal;
out vec3 v_world;
flat out vec3 v_info;

mat3 eulerRot(float rx, float ry, float rz) {
    float cx = cos(rx), sx = sin(rx);
    float cy = cos(ry), sy = sin(ry);
    float cz = cos(rz), sz = sin(rz);
    return mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy) *
           mat3(1.0, 0.0, 0.0, 0.0, cx, -sx, 0.0, sx, cx) *
           mat3(cz, -sz, 0.0, sz, cz, 0.0, 0.0, 0.0, 1.0);
}

void main() {
    mat3 rot = eulerRot(a_inst1.x, a_inst1.y, a_inst1.z);
    vec3 world = a_inst0.xyz + rot * (a_position * a_inst0.w);
    v_world = world;
    v_normal = normalize(rot * a_normal);
    v_info = vec3(a_inst1.w, a_inst2.x, a_inst2.y);
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val SHARD_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
flat in vec3 v_info;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    vec3 n = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    float mat = v_info.x;
    float seed = v_info.y;
    float boost = v_info.z;

    if (mat > 1.5) {
        // Burning dark-red sentinel eye / glowing explosion ember shard!
        float pulse = 0.90 + 0.18 * sin(u_time * 4.5 + seed * 6.28);
        vec3 col = vec3(2.4, 0.14, 0.05) * pulse * max(boost, 0.85);
        col = applyVolumetricFog(col, v_world, u_camPos, u_lightDir, u_fog, u_time, 0.12);
        fragColor = vec4(col, 1.0);
        return;
    }

    vec3 stone = vec3(0.18, 0.185, 0.195) * (0.82 + 0.30 * seed);
    vec3 bronze = mix(vec3(0.32, 0.23, 0.145), vec3(0.17, 0.24, 0.21), seed);
    vec3 base = mat < 0.5 ? stone : bronze;

    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 2.5);
    vec3 color = base * (diff * vec3(1.08, 0.90, 0.74) + sky * vec3(0.32, 0.38, 0.45));
    color += vec3(0.24, 0.24, 0.28) * rim;
    // Crimson telegraph / hit flash glow across the sentinel's fractured armor shell.
    color += vec3(1.15, 0.10, 0.04) * boost * 0.55;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""

        val GEAR_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
out vec3 v_normal;
out vec3 v_world;
flat out float v_flash;

void main() {
    float ang = a_inst1.x;
    float ca = cos(ang), sa = sin(ang);
    vec3 pFlat = vec3(a_position.x, a_position.z, -a_position.y);
    vec3 nFlat = vec3(a_normal.x, a_normal.z, -a_normal.y);
    vec3 pRot = vec3(pFlat.x * ca - pFlat.z * sa, pFlat.y, pFlat.x * sa + pFlat.z * ca);
    vec3 nRot = vec3(nFlat.x * ca - nFlat.z * sa, nFlat.y, nFlat.x * sa + nFlat.z * ca);

    vec3 world = a_inst0.xyz + pRot * vec3(a_inst0.w, 0.55, a_inst0.w);
    v_world = world;
    v_normal = normalize(nRot);
    v_flash = a_inst1.y;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val GEAR_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
flat in float v_flash;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    vec3 n = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    vec3 bronze = vec3(0.32, 0.23, 0.14);
    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    vec3 halfVec = normalize(u_lightDir + viewDir);
    float spec = pow(max(dot(n, halfVec), 0.0), 22.0) * 0.45;
    vec3 color = bronze * (diff * vec3(1.06, 0.90, 0.74) + sky * vec3(0.32, 0.37, 0.44)) + vec3(0.90, 0.76, 0.56) * spec;
    color += vec3(1.1, 0.12, 0.04) * v_flash * 0.45;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""

        const val RETICLE_VERTEX = """
in vec3 a_position;
uniform mat4 u_projView;
uniform vec3 u_center;
uniform vec3 u_camRight;
uniform vec3 u_camUp;
uniform float u_size;
uniform float u_time;
out vec2 v_uv;

void main() {
    float ang = u_time * 1.8;
    float ca = cos(ang), sa = sin(ang);
    vec2 rp = vec2(a_position.x * ca - a_position.y * sa, a_position.x * sa + a_position.y * ca);
    vec3 world = u_center + u_camRight * (rp.x * u_size) + u_camUp * (rp.y * u_size);
    v_uv = a_position.xy * 2.0;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        const val RETICLE_FRAGMENT = """
in vec2 v_uv;
uniform float u_time;
out vec4 fragColor;

void main() {
    // Crisp rotating Ocarina-style lock-on diamond with glowing corner brackets.
    float d = abs(v_uv.x) + abs(v_uv.y);
    float ring = 1.0 - smoothstep(0.0, 0.08, abs(d - 0.88));
    float inner = (1.0 - smoothstep(0.0, 0.05, abs(d - 0.48))) * 0.5;
    float gap = smoothstep(0.18, 0.28, abs(v_uv.x)) * smoothstep(0.18, 0.28, abs(v_uv.y));
    float alpha = ring * (0.35 + 0.65 * (1.0 - gap)) + inner;
    if (alpha < 0.02) discard;
    vec3 col = mix(vec3(1.0, 0.24, 0.08), vec3(1.0, 0.78, 0.35), 0.5 + 0.5 * sin(u_time * 6.0));
    fragColor = vec4(col, clamp(alpha, 0.0, 0.95));
}
"""
    }
}
