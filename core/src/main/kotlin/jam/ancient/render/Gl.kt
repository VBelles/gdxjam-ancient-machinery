package jam.ancient.render

import com.badlogic.gdx.Application
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Mesh
import com.badlogic.gdx.graphics.VertexAttribute
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.Vector3

/** Shared moody Shadow-of-the-Colossus overcast-dusk atmosphere & volumetric fog constants/GLSL. */
object Atmosphere {
    /** Desaturated cool slate-mist horizon (dark & moody, not pitch-black night). */
    val fog = Color(0.19f, 0.215f, 0.235f, 1f)
    /** Warm muted amber-ochre break through overcast storm clouds. */
    val lightColor = Color(0.95f, 0.80f, 0.62f, 1f)
    /** Cool steel-blue overcast sky fill for strong warm/cool contrast. */
    val skyColor = Color(0.28f, 0.34f, 0.42f, 1f)
    /** Low dramatic key light angle for long silhouettes and warm rim edges. */
    val lightDir: Vector3 = Vector3(-0.48f, 0.34f, -0.81f).nor()
    /** Prevailing valley wind direction for mist wisps, grass sway, ash, and cloak physics. */
    val windDir: Vector3 = Vector3(0.85f, 0.05f, 0.52f).nor()

    /**
     * Reusable GLSL volumetric fog helper: fast analytical 3D swirling valley height fog,
     * warm smoky-amber Mie scattering, and a smooth 100% horizon dissolve between 165m..235m
     * so distant terrain and structures emerge smoothly out of the mist with zero pop-in.
     */
    const val GLSL_FOG = """
vec3 applyVolumetricFog(vec3 color, vec3 worldPos, vec3 camPos, vec3 lightDir, vec3 fogBase, float time, float fogScale) {
    vec3 toFrag = worldPos - camPos;
    float dist = length(toFrag);
    vec3 viewDir = toFrag / max(dist, 0.0001);

    // Fast smooth 3D swirling valley mist (replaces expensive 8-tap 3D value noise per pixel).
    float midY = 0.5 * (camPos.y + worldPos.y);
    float heightFactor = exp(-max(midY + 2.0, 0.0) * 0.052);
    vec3 mp = worldPos * 0.032 + vec3(time * 0.18, time * 0.03, time * 0.11);
    float swirl = 0.78 + 0.22 * sin(mp.x + sin(mp.z * 0.75)) + 0.18 * cos(mp.z - mp.y * 0.8 + sin(mp.x * 0.6));

    float density = (0.0062 + 0.0125 * heightFactor * swirl) * fogScale;
    float fogAmount = 1.0 - exp(-dist * density);

    // Smoothly guarantee 100% fog extinction before the 235m cull boundary so nothing ever pops in/out.
    float horizonFade = smoothstep(165.0, 232.0, dist);
    fogAmount = mix(fogAmount, 1.0, horizonFade * clamp(fogScale, 0.25, 1.0));
    fogAmount = clamp(fogAmount, 0.0, 1.0);

    // Warm bruised-amber haze toward the overcast sun vs cool slate-teal mist away from it.
    float sunDot = max(dot(viewDir, lightDir), 0.0);
    vec3 warmHaze = vec3(0.32, 0.22, 0.14) * pow(sunDot, 4.0) * (0.45 + 0.55 * fogAmount);
    vec3 lowMistTint = vec3(0.04, 0.055, 0.06) * heightFactor;
    vec3 fogColor = fogBase + warmHaze + lowMistTint;

    return mix(color, fogColor, fogAmount);
}
"""
}

fun shader(vertex: String, fragment: String): ShaderProgram {
    val header = if (Gdx.app.type == Application.ApplicationType.WebGL) "#version 300 es\nprecision highp float;\n" else "#version 150\n"
    return ShaderProgram(header + vertex, header + fragment).also { check(it.isCompiled) { it.log } }
}

/** Unit cube centered on the origin, positions in [-0.5, 0.5], flat normals. */
fun cubeMesh(): Mesh {
    val faces = arrayOf(
        floatArrayOf(1f, 0f, 0f), floatArrayOf(-1f, 0f, 0f),
        floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, -1f, 0f),
        floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, -1f),
    )
    val verts = FloatArray(24 * 6)
    val idx = ShortArray(36)
    var v = 0
    for ((f, n) in faces.withIndex()) {
        val u = if (n[1] == 0f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(1f, 0f, 0f)
        val w = floatArrayOf(n[1] * u[2] - n[2] * u[1], n[2] * u[0] - n[0] * u[2], n[0] * u[1] - n[1] * u[0])
        for ((su, sw) in listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)) {
            for (k in 0..2) verts[v++] = (n[k] + u[k] * su + w[k] * sw) * 0.5f
            for (k in 0..2) verts[v++] = n[k]
        }
        val b = (f * 4).toShort()
        listOf(0, 1, 2, 2, 3, 0).forEachIndexed { j, o -> idx[f * 6 + j] = (b + o).toShort() }
    }
    return Mesh(true, 24, 36, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
        setVertices(verts)
        setIndices(idx)
    }
}

/** Unit quad in XY plane [-0.5, 0.5] for billboards (fog wisps, ash, eye glow). */
fun quadMesh(): Mesh = Mesh(true, 4, 6, VertexAttribute.Position()).apply {
    setVertices(
        floatArrayOf(
            -0.5f, -0.5f, 0f,
            0.5f, -0.5f, 0f,
            0.5f, 0.5f, 0f,
            -0.5f, 0.5f, 0f,
        ),
    )
    setIndices(shortArrayOf(0, 1, 2, 2, 3, 0))
}

/** Unit cylinder (radius 1, height 1 spanning Y in [-0.5, 0.5]) with crisp fluted faces & caps. */
fun cylinderMesh(sides: Int = 12): Mesh {
    val sideVerts = sides * 4
    val capVerts = sides * 2 + 2
    val verts = FloatArray((sideVerts + capVerts) * 6)
    val idx = ShortArray(sides * 6 + sides * 6)
    var v = 0
    var ii = 0

    // Side quads with flat-faceted fluted normals
    for (s in 0 until sides) {
        val a0 = s * (com.badlogic.gdx.math.MathUtils.PI2 / sides)
        val a1 = (s + 1) * (com.badlogic.gdx.math.MathUtils.PI2 / sides)
        val am = 0.5f * (a0 + a1)
        val c0 = kotlin.math.cos(a0); val s0 = kotlin.math.sin(a0)
        val c1 = kotlin.math.cos(a1); val s1 = kotlin.math.sin(a1)
        val nx = kotlin.math.cos(am); val nz = kotlin.math.sin(am)
        val base = (v / 6).toShort()

        verts[v++] = c0; verts[v++] = -0.5f; verts[v++] = s0; verts[v++] = nx; verts[v++] = 0f; verts[v++] = nz
        verts[v++] = c1; verts[v++] = -0.5f; verts[v++] = s1; verts[v++] = nx; verts[v++] = 0f; verts[v++] = nz
        verts[v++] = c1; verts[v++] = 0.5f; verts[v++] = s1; verts[v++] = nx; verts[v++] = 0f; verts[v++] = nz
        verts[v++] = c0; verts[v++] = 0.5f; verts[v++] = s0; verts[v++] = nx; verts[v++] = 0f; verts[v++] = nz

        idx[ii++] = base; idx[ii++] = (base + 2).toShort(); idx[ii++] = (base + 1).toShort()
        idx[ii++] = base; idx[ii++] = (base + 3).toShort(); idx[ii++] = (base + 2).toShort()
    }

    // Top & bottom caps
    for (cap in 0..1) {
        val y = if (cap == 0) 0.5f else -0.5f
        val ny = if (cap == 0) 1f else -1f
        val center = (v / 6).toShort()
        verts[v++] = 0f; verts[v++] = y; verts[v++] = 0f; verts[v++] = 0f; verts[v++] = ny; verts[v++] = 0f
        val ringStart = (v / 6).toShort()
        for (s in 0 until sides) {
            val a = s * (com.badlogic.gdx.math.MathUtils.PI2 / sides)
            verts[v++] = kotlin.math.cos(a); verts[v++] = y; verts[v++] = kotlin.math.sin(a)
            verts[v++] = 0f; verts[v++] = ny; verts[v++] = 0f
        }
        for (s in 0 until sides) {
            val cur = (ringStart + s).toShort()
            val nxt = (ringStart + ((s + 1) % sides)).toShort()
            if (cap == 0) {
                idx[ii++] = center; idx[ii++] = nxt; idx[ii++] = cur
            } else {
                idx[ii++] = center; idx[ii++] = cur; idx[ii++] = nxt
            }
        }
    }

    return Mesh(true, v / 6, ii, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
        setVertices(verts)
        setIndices(idx)
    }
}

/** Organically sculpted faceted boulder mesh (radius ~1) shared by small rocks & solid outcrops. */
fun facetedRockMesh(): Mesh {
    val t = (1f + kotlin.math.sqrt(5f)) * 0.5f
    val basePts = arrayOf(
        Vector3(-1f, t, 0f), Vector3(1f, t, 0f), Vector3(-1f, -t, 0f), Vector3(1f, -t, 0f),
        Vector3(0f, -1f, t), Vector3(0f, 1f, t), Vector3(0f, -1f, -t), Vector3(0f, 1f, -t),
        Vector3(t, 0f, -1f), Vector3(t, 0f, 1f), Vector3(-t, 0f, -1f), Vector3(-t, 0f, 1f),
    )
    for (p in basePts) {
        p.nor()
        val lump = 0.78f + 0.26f * kotlin.math.sin(p.x * 3.7f + p.y * 2.3f) + 0.16f * kotlin.math.cos(p.z * 4.1f - p.x * 2.9f)
        p.scl(lump)
        if (p.y < -0.4f) p.y *= 0.65f
    }
    val faces = intArrayOf(
        0, 11, 5, 0, 5, 1, 0, 1, 7, 0, 7, 10, 0, 10, 11,
        1, 5, 9, 5, 11, 4, 11, 10, 2, 10, 7, 6, 7, 1, 8,
        3, 9, 4, 3, 4, 2, 3, 2, 6, 3, 6, 8, 3, 8, 9,
        4, 9, 5, 2, 4, 11, 6, 2, 10, 8, 6, 7, 9, 8, 1,
    )
    val triCount = faces.size / 3
    val verts = FloatArray(triCount * 3 * 6)
    val idx = ShortArray(triCount * 3)
    val e1 = Vector3()
    val e2 = Vector3()
    val n = Vector3()
    var v = 0
    for (f in 0 until triCount) {
        val p0 = basePts[faces[f * 3]]
        val p1 = basePts[faces[f * 3 + 1]]
        val p2 = basePts[faces[f * 3 + 2]]
        e1.set(p1).sub(p0)
        e2.set(p2).sub(p0)
        n.set(e1).crs(e2).nor()
        for (p in arrayOf(p0, p1, p2)) {
            verts[v++] = p.x; verts[v++] = p.y; verts[v++] = p.z
            verts[v++] = n.x; verts[v++] = n.y; verts[v++] = n.z
        }
        idx[f * 3] = (f * 3).toShort()
        idx[f * 3 + 1] = (f * 3 + 1).toShort()
        idx[f * 3 + 2] = (f * 3 + 2).toShort()
    }
    return Mesh(true, triCount * 3, idx.size, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
        setVertices(verts)
        setIndices(idx)
    }
}
