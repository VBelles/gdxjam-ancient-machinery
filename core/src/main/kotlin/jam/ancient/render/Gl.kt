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
    /** Desaturated cool slate-mist horizon (moody dusk, not washed-out bright). */
    val fog = Color(0.145f, 0.165f, 0.185f, 1f)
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
    vec3 warmHaze = vec3(0.24, 0.16, 0.10) * pow(sunDot, 4.5) * (0.45 + 0.55 * fogAmount);
    vec3 lowMistTint = vec3(0.03, 0.04, 0.045) * heightFactor;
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

/**
 * Organically subdivided & eroded boulder mesh (1-level subdivided icosahedron = 80 faces)
 * with weathered rock displacement and smooth-chiseled normals — looks like real granite/basalt.
 */
fun facetedRockMesh(): Mesh {
    val t = (1f + kotlin.math.sqrt(5f)) * 0.5f
    val vertsList = mutableListOf(
        Vector3(-1f, t, 0f), Vector3(1f, t, 0f), Vector3(-1f, -t, 0f), Vector3(1f, -t, 0f),
        Vector3(0f, -1f, t), Vector3(0f, 1f, t), Vector3(0f, -1f, -t), Vector3(0f, 1f, -t),
        Vector3(t, 0f, -1f), Vector3(t, 0f, 1f), Vector3(-t, 0f, -1f), Vector3(-t, 0f, 1f),
    )
    for (p in vertsList) p.nor()

    val baseFaces = intArrayOf(
        0, 11, 5, 0, 5, 1, 0, 1, 7, 0, 7, 10, 0, 10, 11,
        1, 5, 9, 5, 11, 4, 11, 10, 2, 10, 7, 6, 7, 1, 8,
        3, 9, 4, 3, 4, 2, 3, 2, 6, 3, 6, 8, 3, 8, 9,
        4, 9, 5, 2, 4, 11, 6, 2, 10, 8, 6, 7, 9, 8, 1,
    )

    // Subdivide once (20 -> 80 triangles) so rock silhouettes are organic instead of sharp crystals.
    val midCache = HashMap<Long, Int>()
    fun midpoint(a: Int, b: Int): Int {
        val lo = minOf(a, b); val hi = maxOf(a, b)
        val key = (lo.toLong() shl 32) or hi.toLong()
        return midCache.getOrPut(key) {
            val m = Vector3(vertsList[a]).add(vertsList[b]).nor()
            vertsList.add(m)
            vertsList.size - 1
        }
    }

    val subFaces = IntArray(baseFaces.size * 4)
    var fi = 0
    for (f in 0 until baseFaces.size / 3) {
        val v0 = baseFaces[f * 3]
        val v1 = baseFaces[f * 3 + 1]
        val v2 = baseFaces[f * 3 + 2]
        val a = midpoint(v0, v1)
        val b = midpoint(v1, v2)
        val c = midpoint(v2, v0)
        subFaces[fi++] = v0; subFaces[fi++] = a; subFaces[fi++] = c
        subFaces[fi++] = v1; subFaces[fi++] = b; subFaces[fi++] = a
        subFaces[fi++] = v2; subFaces[fi++] = c; subFaces[fi++] = b
        subFaces[fi++] = a; subFaces[fi++] = b; subFaces[fi++] = c
    }

    // Apply multi-frequency organic rock erosion displacement.
    for (p in vertsList) {
        val lump = 0.80f +
            0.18f * kotlin.math.sin(p.x * 3.4f + p.y * 2.5f) +
            0.13f * kotlin.math.cos(p.z * 3.9f - p.x * 2.7f) +
            0.07f * kotlin.math.sin(p.y * 6.2f + p.z * 5.1f)
        p.scl(lump)
        if (p.y < -0.35f) p.y *= 0.70f // flatter underside
    }

    // Blend smooth averaged vertex normals with face normals (70% smooth, 30% chiseled).
    val smoothNormals = Array(vertsList.size) { Vector3() }
    val e1 = Vector3(); val e2 = Vector3(); val fn = Vector3()
    val triCount = subFaces.size / 3
    for (f in 0 until triCount) {
        val i0 = subFaces[f * 3]; val i1 = subFaces[f * 3 + 1]; val i2 = subFaces[f * 3 + 2]
        e1.set(vertsList[i1]).sub(vertsList[i0])
        e2.set(vertsList[i2]).sub(vertsList[i0])
        fn.set(e1).crs(e2)
        smoothNormals[i0].add(fn); smoothNormals[i1].add(fn); smoothNormals[i2].add(fn)
    }
    for (n in smoothNormals) n.nor()

    val verts = FloatArray(triCount * 3 * 6)
    val idx = ShortArray(triCount * 3)
    val mixedN = Vector3()
    var v = 0
    for (f in 0 until triCount) {
        val i0 = subFaces[f * 3]; val i1 = subFaces[f * 3 + 1]; val i2 = subFaces[f * 3 + 2]
        e1.set(vertsList[i1]).sub(vertsList[i0])
        e2.set(vertsList[i2]).sub(vertsList[i0])
        fn.set(e1).crs(e2).nor()
        for (vi in intArrayOf(i0, i1, i2)) {
            val p = vertsList[vi]
            mixedN.set(smoothNormals[vi]).scl(0.65f).mulAdd(fn, 0.35f).nor()
            verts[v++] = p.x; verts[v++] = p.y; verts[v++] = p.z
            verts[v++] = mixedN.x; verts[v++] = mixedN.y; verts[v++] = mixedN.z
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

/**
 * Fast 20-face organically displaced rock mesh with smooth-chiseled normals — turns colossus
 * voxels into living eroded stone crags instead of square cubes at less than half the triangles.
 */
fun organicRockMesh(): Mesh {
    val t = (1f + kotlin.math.sqrt(5f)) * 0.5f
    val pts = arrayOf(
        Vector3(-1f, t, 0f), Vector3(1f, t, 0f), Vector3(-1f, -t, 0f), Vector3(1f, -t, 0f),
        Vector3(0f, -1f, t), Vector3(0f, 1f, t), Vector3(0f, -1f, -t), Vector3(0f, 1f, -t),
        Vector3(t, 0f, -1f), Vector3(t, 0f, 1f), Vector3(-t, 0f, -1f), Vector3(-t, 0f, 1f),
    )
    for (p in pts) {
        p.nor()
        val lump = 0.62f + 0.09f * kotlin.math.sin(p.x * 3.8f + p.y * 2.6f) + 0.06f * kotlin.math.cos(p.z * 4.1f - p.x * 2.9f)
        p.scl(lump)
    }
    val faces = intArrayOf(
        0, 11, 5, 0, 5, 1, 0, 1, 7, 0, 7, 10, 0, 10, 11,
        1, 5, 9, 5, 11, 4, 11, 10, 2, 10, 7, 6, 7, 1, 8,
        3, 9, 4, 3, 4, 2, 3, 2, 6, 3, 6, 8, 3, 8, 9,
        4, 9, 5, 2, 4, 11, 6, 2, 10, 8, 6, 7, 9, 8, 1,
    )
    val smoothN = Array(pts.size) { Vector3() }
    val e1 = Vector3(); val e2 = Vector3(); val fn = Vector3()
    val triCount = faces.size / 3
    for (f in 0 until triCount) {
        val i0 = faces[f * 3]; val i1 = faces[f * 3 + 1]; val i2 = faces[f * 3 + 2]
        e1.set(pts[i1]).sub(pts[i0]); e2.set(pts[i2]).sub(pts[i0])
        fn.set(e1).crs(e2)
        smoothN[i0].add(fn); smoothN[i1].add(fn); smoothN[i2].add(fn)
    }
    for (n in smoothN) n.nor()

    val verts = FloatArray(triCount * 3 * 6)
    val idx = ShortArray(triCount * 3)
    val mixed = Vector3()
    var v = 0
    for (f in 0 until triCount) {
        val i0 = faces[f * 3]; val i1 = faces[f * 3 + 1]; val i2 = faces[f * 3 + 2]
        e1.set(pts[i1]).sub(pts[i0]); e2.set(pts[i2]).sub(pts[i0])
        fn.set(e1).crs(e2).nor()
        for (vi in intArrayOf(i0, i1, i2)) {
            val p = pts[vi]
            mixed.set(smoothN[vi]).scl(0.55f).mulAdd(fn, 0.45f).nor()
            verts[v++] = p.x; verts[v++] = p.y; verts[v++] = p.z
            verts[v++] = mixed.x; verts[v++] = mixed.y; verts[v++] = mixed.z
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

/**
 * Angular, chiseled volcanic basalt/obsidian crag mesh (1-level subdivided icosahedron = 80 tris)
 * with fractured planar ridges and sharp organic asymmetry — interlocks cleanly across voxels
 * into menacing volcanic carapace and sinewy rock plates rather than smooth round pebbles.
 */
fun jaggedBasaltMesh(): Mesh {
    val t = (1f + kotlin.math.sqrt(5f)) * 0.5f
    val vertsList = mutableListOf(
        Vector3(-1f, t, 0f), Vector3(1f, t, 0f), Vector3(-1f, -t, 0f), Vector3(1f, -t, 0f),
        Vector3(0f, -1f, t), Vector3(0f, 1f, t), Vector3(0f, -1f, -t), Vector3(0f, 1f, -t),
        Vector3(t, 0f, -1f), Vector3(t, 0f, 1f), Vector3(-t, 0f, -1f), Vector3(-t, 0f, 1f),
    )
    for (p in vertsList) p.nor()

    val baseFaces = intArrayOf(
        0, 11, 5, 0, 5, 1, 0, 1, 7, 0, 7, 10, 0, 10, 11,
        1, 5, 9, 5, 11, 4, 11, 10, 2, 10, 7, 6, 7, 1, 8,
        3, 9, 4, 3, 4, 2, 3, 2, 6, 3, 6, 8, 3, 8, 9,
        4, 9, 5, 2, 4, 11, 6, 2, 10, 8, 6, 7, 9, 8, 1,
    )

    val midCache = HashMap<Long, Int>()
    fun midpoint(a: Int, b: Int): Int {
        val lo = minOf(a, b); val hi = maxOf(a, b)
        val key = (lo.toLong() shl 32) or hi.toLong()
        return midCache.getOrPut(key) {
            val m = Vector3(vertsList[a]).add(vertsList[b]).nor()
            vertsList.add(m)
            vertsList.size - 1
        }
    }

    val subFaces = IntArray(baseFaces.size * 4)
    var fi = 0
    for (f in 0 until baseFaces.size / 3) {
        val v0 = baseFaces[f * 3]
        val v1 = baseFaces[f * 3 + 1]
        val v2 = baseFaces[f * 3 + 2]
        val a = midpoint(v0, v1)
        val b = midpoint(v1, v2)
        val c = midpoint(v2, v0)
        subFaces[fi++] = v0; subFaces[fi++] = a; subFaces[fi++] = c
        subFaces[fi++] = v1; subFaces[fi++] = b; subFaces[fi++] = a
        subFaces[fi++] = v2; subFaces[fi++] = c; subFaces[fi++] = b
        subFaces[fi++] = a; subFaces[fi++] = b; subFaces[fi++] = c
    }

    // Carve sharp fractured basalt ridges & jagged volcanic cleavage planes (no round marble balls!)
    for (p in vertsList) {
        val ridgeA = 1f - kotlin.math.abs(kotlin.math.sin(p.x * 3.1f + p.z * 2.4f - p.y * 1.6f))
        val ridgeB = 1f - kotlin.math.abs(kotlin.math.cos(p.y * 3.7f - p.x * 2.9f + p.z * 1.9f))
        val cleave = kotlin.math.sin(p.x * 5.2f - p.z * 4.7f) * 0.06f
        val r = 0.56f + 0.16f * (ridgeA * ridgeA) + 0.11f * (ridgeB * ridgeB) + cleave
        // Slight directional obsidian slab elongation along Y/X so interlocking voxels form sculpted plates
        p.set(p.x * r * 1.06f, p.y * r * 1.12f, p.z * r * 0.94f)
    }

    val smoothNormals = Array(vertsList.size) { Vector3() }
    val e1 = Vector3(); val e2 = Vector3(); val fn = Vector3()
    val triCount = subFaces.size / 3
    for (f in 0 until triCount) {
        val i0 = subFaces[f * 3]; val i1 = subFaces[f * 3 + 1]; val i2 = subFaces[f * 3 + 2]
        e1.set(vertsList[i1]).sub(vertsList[i0])
        e2.set(vertsList[i2]).sub(vertsList[i0])
        fn.set(e1).crs(e2)
        smoothNormals[i0].add(fn); smoothNormals[i1].add(fn); smoothNormals[i2].add(fn)
    }
    for (n in smoothNormals) n.nor()

    val verts = FloatArray(triCount * 3 * 6)
    val idx = ShortArray(triCount * 3)
    val mixedN = Vector3()
    var v = 0
    for (f in 0 until triCount) {
        val i0 = subFaces[f * 3]; val i1 = subFaces[f * 3 + 1]; val i2 = subFaces[f * 3 + 2]
        e1.set(vertsList[i1]).sub(vertsList[i0])
        e2.set(vertsList[i2]).sub(vertsList[i0])
        fn.set(e1).crs(e2).nor()
        for (vi in intArrayOf(i0, i1, i2)) {
            val p = vertsList[vi]
            // Crisp chiseled basalt cleavage (65% flat facet + 35% smooth)
            mixedN.set(smoothNormals[vi]).scl(0.35f).mulAdd(fn, 0.65f).nor()
            verts[v++] = p.x; verts[v++] = p.y; verts[v++] = p.z
            verts[v++] = mixedN.x; verts[v++] = mixedN.y; verts[v++] = mixedN.z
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

/**
 * Chamfered, slightly irregular weathered stone block (radius ~0.55) that breaks up rigid
 * 90-degree voxel staircases into organic ancient cyclopean stonework.
 */
fun weatheredStoneMesh(): Mesh {
    // Start from a 2x2 subdivided cube projected softly toward a rounded-beveled boulder block.
    val faces = arrayOf(
        floatArrayOf(1f, 0f, 0f), floatArrayOf(-1f, 0f, 0f),
        floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, -1f, 0f),
        floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, -1f),
    )
    val sub = 2
    val grid = sub + 1
    val vertsPerFace = grid * grid
    val trisPerFace = sub * sub * 2
    val verts = FloatArray(6 * vertsPerFace * 6)
    val idx = ShortArray(6 * trisPerFace * 3)
    var v = 0
    var ii = 0
    val pos = Vector3()
    val norm = Vector3()

    for ((f, n) in faces.withIndex()) {
        val u = if (n[1] == 0f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(1f, 0f, 0f)
        val w = floatArrayOf(n[1] * u[2] - n[2] * u[1], n[2] * u[0] - n[0] * u[2], n[0] * u[1] - n[1] * u[0])
        val base = (f * vertsPerFace).toShort()

        for (j in 0..sub) {
            val sw = -1f + 2f * j / sub
            for (i in 0..sub) {
                val su = -1f + 2f * i / sub
                val cx = n[0] + u[0] * su + w[0] * sw
                val cy = n[1] + u[1] * su + w[1] * sw
                val cz = n[2] + u[2] * su + w[2] * sw
                pos.set(cx, cy, cz)
                val sphereLen = pos.len()
                // Blend 90% cube + 10% sphere -> crisp cut masonry with gently beveled edges and subtle organic chip.
                val bx = cx * 0.90f + (cx / sphereLen) * 0.10f * 1.04f
                val by = cy * 0.90f + (cy / sphereLen) * 0.10f * 1.04f
                val bz = cz * 0.90f + (cz / sphereLen) * 0.10f * 1.04f
                val chip = 1.0f + 0.018f * kotlin.math.sin(bx * 5.2f + by * 3.7f) * kotlin.math.cos(bz * 4.5f)
                pos.set(bx, by, bz).scl(0.5f * chip)
                norm.set(n[0] * 0.86f + cx * 0.14f, n[1] * 0.86f + cy * 0.14f, n[2] * 0.86f + cz * 0.14f).nor()

                verts[v++] = pos.x; verts[v++] = pos.y; verts[v++] = pos.z
                verts[v++] = norm.x; verts[v++] = norm.y; verts[v++] = norm.z
            }
        }
        for (j in 0 until sub) {
            for (i in 0 until sub) {
                val a = (base + j * grid + i).toShort()
                val b = (a + 1).toShort()
                val c = (a + grid).toShort()
                val d = (c + 1).toShort()
                idx[ii++] = a; idx[ii++] = b; idx[ii++] = d
                idx[ii++] = a; idx[ii++] = d; idx[ii++] = c
            }
        }
    }
    return Mesh(true, 6 * vertsPerFace, idx.size, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
        setVertices(verts)
        setIndices(idx)
    }
}

/**
 * 3D extruded ancient bronze cogwheel mesh (lies in XY plane, axle along Z, outer radius ~1, thickness ~0.35).
 */
fun gearMesh(teeth: Int = 12): Mesh {
    val segs = teeth * 2
    val innerR = 0.78f
    val outerR = 1.02f
    val halfT = 0.18f
    // Each ring segment has outer rim quad + front/back pie triangles.
    val rimVerts = segs * 4
    val capVerts = (segs * 3) * 2
    val verts = FloatArray((rimVerts + capVerts) * 6)
    val idx = ShortArray(segs * 6 + segs * 6)
    var v = 0
    var ii = 0

    for (s in 0 until segs) {
        val r = if (s % 2 == 0) outerR else innerR
        val rNext = if ((s + 1) % 2 == 0) outerR else innerR
        val a0 = s * (com.badlogic.gdx.math.MathUtils.PI2 / segs)
        val a1 = (s + 1) * (com.badlogic.gdx.math.MathUtils.PI2 / segs)
        val x0 = kotlin.math.cos(a0) * r; val y0 = kotlin.math.sin(a0) * r
        val x1 = kotlin.math.cos(a1) * rNext; val y1 = kotlin.math.sin(a1) * rNext

        // Rim quad normal (perpendicular to edge in XY plane)
        val ex = x1 - x0; val ey = y1 - y0
        val len = kotlin.math.sqrt(ex * ex + ey * ey).coerceAtLeast(1e-4f)
        val nx = ey / len; val ny = -ex / len
        val base = (v / 6).toShort()
        verts[v++] = x0; verts[v++] = y0; verts[v++] = -halfT; verts[v++] = nx; verts[v++] = ny; verts[v++] = 0f
        verts[v++] = x1; verts[v++] = y1; verts[v++] = -halfT; verts[v++] = nx; verts[v++] = ny; verts[v++] = 0f
        verts[v++] = x1; verts[v++] = y1; verts[v++] = halfT; verts[v++] = nx; verts[v++] = ny; verts[v++] = 0f
        verts[v++] = x0; verts[v++] = y0; verts[v++] = halfT; verts[v++] = nx; verts[v++] = ny; verts[v++] = 0f
        idx[ii++] = base; idx[ii++] = (base + 1).toShort(); idx[ii++] = (base + 2).toShort()
        idx[ii++] = base; idx[ii++] = (base + 2).toShort(); idx[ii++] = (base + 3).toShort()

        // Front (+Z) & back (-Z) faces
        val fBase = (v / 6).toShort()
        verts[v++] = 0f; verts[v++] = 0f; verts[v++] = halfT; verts[v++] = 0f; verts[v++] = 0f; verts[v++] = 1f
        verts[v++] = x0; verts[v++] = y0; verts[v++] = halfT; verts[v++] = 0f; verts[v++] = 0f; verts[v++] = 1f
        verts[v++] = x1; verts[v++] = y1; verts[v++] = halfT; verts[v++] = 0f; verts[v++] = 0f; verts[v++] = 1f
        idx[ii++] = fBase; idx[ii++] = (fBase + 1).toShort(); idx[ii++] = (fBase + 2).toShort()

        val bBase = (v / 6).toShort()
        verts[v++] = 0f; verts[v++] = 0f; verts[v++] = -halfT; verts[v++] = 0f; verts[v++] = 0f; verts[v++] = -1f
        verts[v++] = x1; verts[v++] = y1; verts[v++] = -halfT; verts[v++] = 0f; verts[v++] = 0f; verts[v++] = -1f
        verts[v++] = x0; verts[v++] = y0; verts[v++] = -halfT; verts[v++] = 0f; verts[v++] = 0f; verts[v++] = -1f
        idx[ii++] = bBase; idx[ii++] = (bBase + 1).toShort(); idx[ii++] = (bBase + 2).toShort()
    }

    return Mesh(true, v / 6, ii, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
        setVertices(verts)
        setIndices(idx)
    }
}
