package jam.ancient.render

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.graphics.GL20
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.VertexAttributes.Usage
import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.RandomXS128
import com.badlogic.gdx.utils.Disposable
import jam.ancient.colossus.Colossus
import jam.ancient.world.FloatingPlatforms

/**
 * Instanced renderer for the colossus' levitating ancient monolith platforms AND its
 * surrounding mystical floating stone/obelisk/mote aura field so the platforms read
 * seamlessly as part of the giant's own ancient gravitational body.
 */
class FloatingPlatformRenderer(displayOutput: Boolean = false) : Disposable {
    private val slabMesh = cylinderMesh(12)
    private val gearMesh = gearMesh(12)
    private val coreMesh = organicRockMesh()
    private val auraMesh = organicRockMesh()

    private val slabShader = shader(SLAB_VERTEX, SLAB_FRAGMENT)
    private val gearShader = shader(GEAR_VERTEX, GEAR_FRAGMENT)
    private val coreShader = shader(CORE_VERTEX, CORE_FRAGMENT)
    private val auraShader = shader(
        AURA_VERTEX,
        ColossusRenderer.withDisplayOutput(
            if (displayOutput) AURA_FRAGMENT.replace("col = applyVolumetricFog(col, v_world, u_camPos, u_lightDir, u_fog, u_time, 0.24);", "col = kitFog(col * 0.8, v_world, u_camPos, u_fog, 0.24);") else AURA_FRAGMENT,
            displayOutput,
        ),
    )

    private val instData = FloatArray(MAX_PLATFORMS * 8)
    private var count = 0

    init {
        for (m in arrayOf(slabMesh, gearMesh, coreMesh)) {
            m.enableInstancedRendering(
                false, MAX_PLATFORMS,
                VertexAttribute(Usage.Generic, 4, "a_inst0"), // x, y, z, radius
                VertexAttribute(Usage.Generic, 4, "a_inst1"), // thickness, yaw, spinSpeed, phase
            )
        }
        buildMysticalAuraField()
    }

    /** Generates ~220 orbiting stone fragments, vertical monolith shards & faint arcane motes around the 64m titan. */
    private fun buildMysticalAuraField() {
        auraMesh.enableInstancedRendering(
            true, AURA_COUNT,
            VertexAttribute(Usage.Generic, 4, "a_inst0"), // baseAngle, orbitRadius, heightOffset, scaleXZ
            VertexAttribute(Usage.Generic, 4, "a_inst1"), // scaleY, orbitSpeed, seed, kind (0=rock, 1=monolith, 2=mote)
        )
        val rnd = RandomXS128(90125L)
        val data = FloatArray(AURA_COUNT * 8)
        var o = 0
        for (i in 0 until AURA_COUNT) {
            val roll = rnd.nextFloat()
            val kind = when {
                roll < 0.62f -> 0f // orbiting stone fragment
                roll < 0.86f -> 1f // slender floating upright rune monolith shard
                else -> 2f         // tiny rising glowing ember/arcane mote
            }
            val heightFrac = rnd.nextFloat()
            val heightOffset = when (kind) {
                0f -> 2.5f + heightFrac * 62f
                1f -> 14f + heightFrac * 52f // monoliths cluster around torso, shoulders & crown
                else -> 3f + heightFrac * 66f
            }
            val bodyCurve = kotlin.math.sin(heightFrac * MathUtils.PI)
            val orbitR = when (kind) {
                0f -> 18.0f + bodyCurve * 7.5f + rnd.nextFloat() * 11.5f
                1f -> 19.5f + bodyCurve * 6.5f + rnd.nextFloat() * 12.5f
                else -> 16.0f + bodyCurve * 6.5f + rnd.nextFloat() * 14.0f
            }
            val scaleXZ = when (kind) {
                0f -> 0.55f + rnd.nextFloat() * 1.45f
                1f -> 0.36f + rnd.nextFloat() * 0.52f
                else -> 0.16f + rnd.nextFloat() * 0.18f
            }
            val scaleY = when (kind) {
                0f -> scaleXZ * (0.65f + rnd.nextFloat() * 0.70f)
                1f -> 2.6f + rnd.nextFloat() * 3.8f
                else -> scaleXZ * 1.25f
            }
            val baseAngle = rnd.nextFloat() * MathUtils.PI2
            val orbitSpeed = (if (i % 3 == 0) -1f else 1f) * when (kind) {
                0f -> 0.032f + rnd.nextFloat() * 0.045f
                1f -> 0.022f + rnd.nextFloat() * 0.028f
                else -> 0.055f + rnd.nextFloat() * 0.065f
            }
            data[o++] = baseAngle
            data[o++] = orbitR
            data[o++] = heightOffset
            data[o++] = scaleXZ
            data[o++] = scaleY
            data[o++] = orbitSpeed
            data[o++] = rnd.nextFloat()
            data[o++] = kind
        }
        auraMesh.setInstanceData(data, 0, o)
    }

    fun render(camera: Camera, platforms: FloatingPlatforms, colossus: Colossus, time: Float, reveal: Float = 1f) {
        if (reveal <= 0.005f) return
        val ease = reveal * reveal * (3f - 2f * reveal)
        Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
        Gdx.gl.glEnable(GL20.GL_CULL_FACE)

        // 0. Mystical floating stone, monolith & arcane mote aura enveloping the colossus
        auraShader.bind()
        auraShader.setUniformMatrix("u_projView", camera.combined)
        auraShader.setUniformf("u_colossusPos", colossus.position)
        auraShader.setUniformf("u_colossusHeading", colossus.heading)
        auraShader.setUniformf("u_stepInfo", colossus.stepOrigin.x, colossus.stepOrigin.y, colossus.stepOrigin.z, colossus.stepAge)
        auraShader.setUniformf("u_stepStrength", colossus.stepStrength)
        auraShader.setUniformf("u_reveal", ease)
        auraShader.setUniformf("u_camPos", camera.position)
        auraShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        auraShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        auraShader.setUniformf("u_time", time)
        auraMesh.render(auraShader, GL20.GL_TRIANGLES)

        val list = platforms.active
        count = list.size.coerceAtMost(MAX_PLATFORMS)
        if (count == 0) return

        var o = 0
        for (i in 0 until count) {
            val p = list[i]
            val localRev = ((ease * 1.45f) - (i.toFloat() / count) * 0.45f).coerceIn(0f, 1f)
            val s = localRev * localRev * (3f - 2f * localRev)
            instData[o++] = p.x
            instData[o++] = p.y - (1f - s) * 14f
            instData[o++] = p.z
            instData[o++] = p.radius * (0.05f + 0.95f * s)
            instData[o++] = p.thickness * (0.05f + 0.95f * s)
            instData[o++] = p.yaw
            instData[o++] = p.spinSpeed
            instData[o++] = p.phase
        }
        slabMesh.setInstanceData(instData, 0, o)
        gearMesh.setInstanceData(instData, 0, o)
        coreMesh.setInstanceData(instData, 0, o)

        // 1. Floating weathered monolith stone & bronze platform slabs
        slabShader.bind()
        slabShader.setUniformMatrix("u_projView", camera.combined)
        slabShader.setUniformf("u_camPos", camera.position)
        slabShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        slabShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        slabShader.setUniformf("u_time", time)
        slabMesh.render(slabShader, GL20.GL_TRIANGLES)

        // 2. Slowly turning tarnished bronze gear ring beneath every slab
        gearShader.bind()
        gearShader.setUniformMatrix("u_projView", camera.combined)
        gearShader.setUniformf("u_camPos", camera.position)
        gearShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        gearShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        gearShader.setUniformf("u_time", time)
        gearMesh.render(gearShader, GL20.GL_TRIANGLES)

        // 3. Subtle levitating ancient ember crystal suspended under each slab
        coreShader.bind()
        coreShader.setUniformMatrix("u_projView", camera.combined)
        coreShader.setUniformf("u_camPos", camera.position)
        coreShader.setUniformf("u_lightDir", Atmosphere.lightDir)
        coreShader.setUniformf("u_fog", Atmosphere.fog.r, Atmosphere.fog.g, Atmosphere.fog.b)
        coreShader.setUniformf("u_time", time)
        coreMesh.render(coreShader, GL20.GL_TRIANGLES)
    }

    override fun dispose() {
        slabMesh.dispose()
        gearMesh.dispose()
        coreMesh.dispose()
        auraMesh.dispose()
        slabShader.dispose()
        gearShader.dispose()
        coreShader.dispose()
        auraShader.dispose()
    }

    private companion object {
        const val MAX_PLATFORMS = 160
        const val AURA_COUNT = 220

        val AURA_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform vec3 u_colossusPos;
uniform float u_colossusHeading;
uniform vec4 u_stepInfo;
uniform float u_stepStrength;
uniform float u_reveal;
uniform float u_time;
out vec3 v_normal;
out vec3 v_world;
out float v_seed;
out float v_kind;
out float v_swell;

mat3 rotEuler(float rx, float ry, float rz) {
    float cx = cos(rx), sx = sin(rx);
    float cy = cos(ry), sy = sin(ry);
    float cz = cos(rz), sz = sin(rz);
    return mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy) *
           mat3(1.0, 0.0, 0.0, 0.0, cx, -sx, 0.0, sx, cx) *
           mat3(cz, -sz, 0.0, sz, cz, 0.0, 0.0, 0.0, 1.0);
}

void main() {
    float baseAngle = a_inst0.x;
    float orbitR = a_inst0.y;
    float heightOff = a_inst0.z;
    float sXZ = a_inst0.w;
    float sY = a_inst1.x;
    float speed = a_inst1.y;
    float seed = a_inst1.z;
    float kind = a_inst1.w;

    float ang = u_colossusHeading + baseAngle + u_time * speed;
    float bob = sin(u_time * (0.45 + seed * 0.45) + seed * 6.283) * (kind > 1.5 ? 1.8 : 0.85);
    float rise = kind > 1.5 ? mod(u_time * (1.2 + seed * 1.4) + heightOff, 64.0) + 2.5 : (heightOff + bob);

    // Natural vertical seismic bob synced to the colossus' footsteps (no radial hitch or red flash!)
    float stepAge = u_stepInfo.w;
    float stepBob = 0.0;
    if (stepAge < 5.5 && u_stepStrength > 0.001) {
        float localT = stepAge - rise * 0.022;
        if (localT > 0.0 && localT < 3.6) {
            float attack = 1.0 - exp(-localT * 8.0);
            float tail = 1.0 - smoothstep(2.7, 3.6, localT);
            float env = attack * exp(-localT * 1.05) * tail * u_stepStrength;
            stepBob = -sin(localT * 3.8 + seed * 1.4) * env * (kind > 1.5 ? 1.15 : 0.72);
        }
    }

    float r = orbitR * (0.45 + 0.55 * u_reveal);
    vec3 center = u_colossusPos + vec3(sin(ang) * r, (rise + stepBob) * u_reveal, cos(ang) * r);

    // Monoliths hover mostly upright with stately lean; rocks slowly tumble; motes spin gently.
    mat3 rot = (kind > 0.5 && kind < 1.5)
        ? rotEuler(sin(u_time * 0.25 + seed * 6.0) * 0.14, ang + u_time * 0.18 + seed * 6.28, cos(u_time * 0.22 + seed * 4.0) * 0.12)
        : rotEuler(u_time * (0.14 + seed * 0.20) + seed * 6.28, u_time * (0.18 + seed * 0.16) + seed * 3.1, seed * 6.28);

    vec3 scaleVec = vec3(sXZ, sY, sXZ);
    vec3 world = center + rot * (a_position * scaleVec * u_reveal);
    v_world = world;
    v_normal = normalize(rot * normalize(a_normal / max(scaleVec, vec3(0.0001))));
    v_seed = seed;
    v_kind = kind;
    v_swell = 0.0;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val AURA_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in float v_seed;
in float v_kind;
in float v_swell;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    if (v_kind > 1.5) {
        // Subtle mystical glowing ember/arcane dust motes drifting in the colossus' aura
        float pulse = 0.65 + 0.35 * sin(u_time * 2.2 + v_seed * 12.56);
        vec3 col = mix(vec3(1.15, 0.36, 0.10), vec3(1.55, 0.18, 0.07), v_seed) * pulse;
        col = applyVolumetricFog(col, v_world, u_camPos, u_lightDir, u_fog, u_time, 0.24);
        fragColor = vec4(col, 1.0);
        return;
    }

    vec3 n = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    vec3 stone = mix(vec3(0.175, 0.18, 0.19), vec3(0.21, 0.19, 0.165), v_seed);
    // Upright monolith shards carry faint tarnished bronze bands & dark moss
    if (v_kind > 0.5) {
        float band = smoothstep(0.65, 0.92, sin(v_world.y * 1.4 + v_seed * 10.0));
        stone = mix(stone, vec3(0.24, 0.185, 0.135), band * 0.45);
    }
    float moss = smoothstep(0.50, 0.90, n.y) * 0.45;
    stone = mix(stone, vec3(0.13, 0.165, 0.115), moss);

    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    float rim = pow(1.0 - max(dot(n, viewDir), 0.0), 2.8);

    vec3 color = stone * (diff * vec3(1.04, 0.88, 0.72) + sky * vec3(0.30, 0.36, 0.44));
    color += vec3(0.22, 0.24, 0.28) * rim * 0.65;
    // Subtle dark volcanic rim sheen (no red flash on footsteps)
    color += vec3(0.32, 0.14, 0.08) * rim * 0.08;

    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""

        val SLAB_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
out vec3 v_normal;
out vec3 v_world;
out vec3 v_local;
out float v_phase;

void main() {
    float yaw = a_inst1.y;
    float cy = cos(yaw), sy = sin(yaw);
    mat3 rotY = mat3(cy, 0.0, sy, 0.0, 1.0, 0.0, -sy, 0.0, cy);
    // Solid carved ancient stone altar slab with gentle organic taper & chiseled stone edge.
    float topMask = smoothstep(-0.45, 0.45, a_position.y);
    float radLen = length(a_position.xz);
    float ang = radLen > 0.001 ? atan(a_position.z, a_position.x) : 0.0;
    float crag = 1.0 + 0.05 * sin(ang * 5.0 + a_inst1.w * 2.1) + 0.03 * cos(ang * 3.0 - a_inst1.w);
    float taper = mix(0.74, 1.0, topMask) * crag;
    vec3 p = vec3(a_position.x * a_inst0.w * taper, a_position.y * a_inst1.x, a_position.z * a_inst0.w * taper);
    vec3 world = a_inst0.xyz + rotY * p;
    v_world = world;
    v_normal = normalize(rotY * a_normal);
    v_local = a_position;
    v_phase = a_inst1.w;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val SLAB_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
in vec3 v_local;
in float v_phase;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    vec3 n = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    float r = length(v_local.xz);
    // Weathered dark colossus stone with subtle tarnished bronze rim & faint ancient rune ring.
    vec3 stone = vec3(0.18, 0.18, 0.185) * (0.86 + 0.18 * sin(r * 10.0 + v_phase) * cos(v_local.x * 7.0));
    vec3 bronze = vec3(0.245, 0.19, 0.135);
    float topMask = smoothstep(0.45, 0.90, n.y);
    float rimRing = smoothstep(0.76, 0.86, r) * topMask;
    float runeRing = (1.0 - smoothstep(0.0, 0.05, abs(r - 0.48))) * topMask;
    vec3 base = mix(stone, bronze, clamp(rimRing * 0.78 + runeRing * 0.45, 0.0, 1.0));
    base = mix(base, vec3(0.135, 0.17, 0.12), topMask * (1.0 - rimRing) * 0.34);

    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    vec3 halfVec = normalize(u_lightDir + viewDir);
    float spec = pow(max(dot(n, halfVec), 0.0), 18.0) * (0.06 + 0.24 * rimRing);
    float fresnel = pow(1.0 - max(dot(n, viewDir), 0.0), 3.0) * 0.20;
    float runeGlow = runeRing * (0.24 + 0.10 * sin(u_time * 1.6 + v_phase));

    vec3 color = base * (diff * vec3(1.04, 0.88, 0.72) + sky * vec3(0.30, 0.36, 0.44));
    color += vec3(0.84, 0.70, 0.54) * spec + vec3(0.20, 0.21, 0.24) * fresnel;
    color += vec3(0.85, 0.26, 0.09) * runeGlow;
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
uniform float u_time;
out vec3 v_normal;
out vec3 v_world;

void main() {
    // Rotate gearMesh (originally in XY) into horizontal XZ plane and spin smoothly around Y!
    float ang = u_time * a_inst1.z + a_inst1.w;
    float ca = cos(ang), sa = sin(ang);
    vec3 pFlat = vec3(a_position.x, a_position.z, -a_position.y);
    vec3 nFlat = vec3(a_normal.x, a_normal.z, -a_normal.y);
    vec3 pRot = vec3(pFlat.x * ca - pFlat.z * sa, pFlat.y, pFlat.x * sa + pFlat.z * ca);
    vec3 nRot = vec3(nFlat.x * ca - nFlat.z * sa, nFlat.y, nFlat.x * sa + nFlat.z * ca);

    float rad = a_inst0.w * 0.72;
    vec3 world = a_inst0.xyz + vec3(0.0, -a_inst1.x * 0.68, 0.0) + pRot * vec3(rad, 0.95, rad);
    v_world = world;
    v_normal = normalize(nRot);
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val GEAR_FRAGMENT = """
in vec3 v_normal;
in vec3 v_world;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    vec3 n = normalize(v_normal);
    vec3 viewDir = normalize(u_camPos - v_world);
    vec3 bronze = mix(vec3(0.25, 0.19, 0.13), vec3(0.15, 0.20, 0.185), 0.35);
    float diff = max(dot(n, u_lightDir), 0.0);
    float sky = 0.5 + 0.5 * n.y;
    vec3 halfVec = normalize(u_lightDir + viewDir);
    float spec = pow(max(dot(n, halfVec), 0.0), 22.0) * 0.34;

    vec3 color = bronze * (diff * vec3(1.04, 0.88, 0.72) + sky * vec3(0.30, 0.36, 0.44)) + vec3(0.84, 0.70, 0.54) * spec;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 1.0);
    fragColor = vec4(color, 1.0);
}
"""

        val CORE_VERTEX = """
in vec3 a_position;
in vec3 a_normal;
in vec4 a_inst0;
in vec4 a_inst1;
uniform mat4 u_projView;
uniform float u_time;
out vec3 v_world;
out float v_phase;

void main() {
    float ang = u_time * 0.9 + a_inst1.w;
    float ca = cos(ang), sa = sin(ang);
    vec3 p = vec3(a_position.x * ca - a_position.z * sa, a_position.y, a_position.x * sa + a_position.z * ca);
    vec3 world = a_inst0.xyz + vec3(0.0, -a_inst1.x * 1.10, 0.0) + p * 0.82;
    v_world = world;
    v_phase = a_inst1.w;
    gl_Position = u_projView * vec4(world, 1.0);
}
"""

        val CORE_FRAGMENT = """
in vec3 v_world;
in float v_phase;
uniform vec3 u_camPos;
uniform vec3 u_lightDir;
uniform vec3 u_fog;
uniform float u_time;
out vec4 fragColor;

${Atmosphere.GLSL_FOG}

void main() {
    float pulse = 0.80 + 0.22 * sin(u_time * 1.6 + v_phase);
    // Deep ancient crimson-amber levitation heart matching the colossus' mystical energy.
    vec3 color = vec3(1.25, 0.34, 0.10) * pulse;
    color = applyVolumetricFog(color, v_world, u_camPos, u_lightDir, u_fog, u_time, 0.30);
    fragColor = vec4(color, 1.0);
}
"""
    }
}
