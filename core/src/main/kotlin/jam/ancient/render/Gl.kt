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
    /** Luminous sunlit golden-cream horizon haze (warm painterly aerial perspective). */
    val fog = Color(0.84f, 0.76f, 0.64f, 1f)
    /** Rich golden-hour sunlight. */
    val lightColor = Color(1.00f, 0.90f, 0.72f, 1f)
    /** Soft warm-tinted sky fill for luminous, non-muddy desert shadows. */
    val skyColor = Color(0.56f, 0.54f, 0.58f, 1f)
    /** Dramatic golden-hour sun angle for long sweeping shadows and sunlit dune crests. */
    val lightDir: Vector3 = Vector3(-0.48f, 0.38f, -0.79f).nor()
    /** Prevailing desert wind direction for drifting sand, grass sway, and cloak physics. */
    val windDir: Vector3 = Vector3(0.85f, 0.05f, 0.52f).nor()

    /**
     * Cohesive aerial perspective fog: cool cerulean-apricot atmospheric scatter
     * with warm golden Mie glow toward the sun and clean horizon dissolve.
     */
    const val GLSL_FOG = """
vec3 applyVolumetricFog(vec3 color, vec3 worldPos, vec3 camPos, vec3 lightDir, vec3 fogBase, float time, float fogScale) {
    vec3 toFrag = worldPos - camPos;
    float dist = length(toFrag);
    vec3 viewDir = toFrag / max(dist, 0.0001);

    float midY = 0.5 * (camPos.y + worldPos.y);
    float heightFactor = exp(-max(midY + 4.0, 0.0) * 0.038);

    // Crystal-clear foreground & midground (0..32m zero fog), warm golden-peach aerial haze in the far distance!
    float fogDist = max(dist - 30.0, 0.0);
    float density = (0.0020 + 0.0020 * heightFactor) * fogScale;
    float fogAmount = 1.0 - exp(-fogDist * density);

    // Smoothly dissolve distant geometry into the horizon before the 235m cull boundary.
    float horizonFade = smoothstep(160.0, 232.0, dist);
    fogAmount = mix(fogAmount, 1.0, horizonFade * clamp(fogScale, 0.25, 1.0));
    fogAmount = clamp(fogAmount, 0.0, 1.0);

    // Creamy golden-peach haze toward the sun vs soft warm sand-lavender distance haze away from it.
    float sunDot = max(dot(viewDir, lightDir), 0.0);
    vec3 coolHaze = vec3(0.76, 0.72, 0.66);
    vec3 warmHaze = vec3(0.96, 0.84, 0.66);
    vec3 fogColor = mix(coolHaze, fogBase, 0.52 + 0.32 * heightFactor);
    fogColor = mix(fogColor, warmHaze, pow(sunDot, 2.8) * 0.58);

    return mix(color, fogColor, fogAmount);
}
"""

    /**
     * Shared procedural normal-mapping (`dFdx`/`dFdy` bump perturbation, zero tangent attributes needed)
     * and Cook-Torrance GGX PBR lighting with warm golden sunlight & cool cerulean-violet sky IBL.
     */
    const val GLSL_PBR = """
vec3 perturbNormal(vec3 worldPos, vec3 N, float height, float strength) {
    vec3 dPosX = dFdx(worldPos);
    vec3 dPosY = dFdy(worldPos);
    float dHdx = dFdx(height);
    float dHdy = dFdy(height);
    vec3 r1 = cross(dPosY, N);
    vec3 r2 = cross(N, dPosX);
    float det = dot(dPosX, r1);
    if (abs(det) < 1e-6) return N;
    vec3 surfGrad = sign(det) * (dHdx * r1 + dHdy * r2);
    return normalize(abs(det) * N - surfGrad * strength);
}

vec3 evalPBR(
    vec3 albedo,
    vec3 N,
    vec3 V,
    vec3 L,
    float roughness,
    float metallic,
    float ao,
    float shadow
) {
    float r = clamp(roughness, 0.08, 0.98);
    float a = r * r;
    float a2 = a * a;

    float NdotV = max(dot(N, V), 0.001);
    float NdotL = max(dot(N, L), 0.0);
    vec3 H = normalize(L + V);
    float NdotH = max(dot(N, H), 0.0);
    float VdotH = max(dot(V, H), 0.0);

    vec3 F0 = mix(vec3(0.04), albedo, metallic);
    vec3 F = F0 + (1.0 - F0) * pow(1.0 - VdotH, 5.0);

    float denom = NdotH * NdotH * (a2 - 1.0) + 1.0;
    float D = a2 / max(3.14159265 * denom * denom, 0.0001);

    float k = (r + 1.0) * (r + 1.0) * 0.125;
    float G = (NdotV / (NdotV * (1.0 - k) + k)) * (NdotL / (NdotL * (1.0 - k) + k));

    vec3 spec = (D * G * F) / max(4.0 * NdotV * NdotL, 0.001);
    vec3 kD = (1.0 - F) * (1.0 - metallic);

    // Crisp golden-hour sunlight with rich, sculpted warm-umber bounce shadows (bold 3D form, never flat or muddy!).
    vec3 sunRadiance = vec3(3.12, 2.68, 2.02);
    vec3 direct = (kD * albedo * 0.31831 + spec) * sunRadiance * NdotL * shadow;

    // Warm desert hemisphere IBL: warm ochre sand bounce below, deeper dusty-taupe sky fill above for crisp shadow depth.
    float skyFactor = 0.5 + 0.5 * N.y;
    vec3 sandBounce = vec3(0.36, 0.26, 0.19);
    vec3 skyFill = vec3(0.32, 0.30, 0.33);
    vec3 skyIrradiance = mix(sandBounce, skyFill, skyFactor);
    vec3 diffuseIBL = kD * albedo * skyIrradiance * ao;

    // Soft warm-gold specular environment reflection
    vec3 R = reflect(-V, N);
    float rSky = smoothstep(-0.20, 0.60, R.y);
    float sunRefl = pow(max(dot(R, L), 0.0), mix(24.0, 3.0, r)) * (1.0 - r * 0.60) * shadow;
    vec3 envCol = mix(vec3(0.66, 0.52, 0.38), vec3(0.62, 0.66, 0.76), rSky) + vec3(1.15, 0.96, 0.68) * sunRefl * 0.55;
    vec3 F_env = F0 + (max(vec3(1.0 - r), F0) - F0) * pow(1.0 - NdotV, 5.0);
    vec3 specIBL = F_env * envCol * mix(0.72, 0.10, r) * ao;

    return direct + diffuseIBL + specIBL;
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
        val lump = 0.84f +
            0.14f * kotlin.math.sin(p.x * 2.6f + p.y * 2.1f) +
            0.10f * kotlin.math.cos(p.z * 3.1f - p.x * 2.3f)
        p.scl(lump)
        if (p.y < -0.35f) p.y *= 0.68f // flatter underside so rocks sit naturally in sand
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
            mixedN.set(smoothNormals[vi]).scl(0.94f).mulAdd(fn, 0.06f).nor()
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
                // Blend 86% cube + 14% sphere -> sun-worn masonry with soft beveled corners.
                val bx = cx * 0.86f + (cx / sphereLen) * 0.14f * 1.05f
                val by = cy * 0.86f + (cy / sphereLen) * 0.14f * 1.05f
                val bz = cz * 0.86f + (cz / sphereLen) * 0.14f * 1.05f
                val chip = 1.0f + 0.012f * kotlin.math.sin(bx * 4.5f + by * 3.2f) * kotlin.math.cos(bz * 4.0f)
                pos.set(bx, by, bz).scl(0.5f * chip)
                norm.set(n[0] * 0.78f + cx * 0.22f, n[1] * 0.78f + cy * 0.22f, n[2] * 0.78f + cz * 0.22f).nor()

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

/**
 * Lightweight, 100% TeaVM/WebGL2-safe Wavefront OBJ loader for sculpted 3D assets.
 * Converts Z-up coordinates to libGDX Y-up `(x, z, -y)` and computes crease-aware
 * smooth/hard vertex normals so curved flutes/rings shade smoothly while architectural bevels stay crisp.
 */
fun loadObjMesh(
    path: String,
    zUpToYUp: Boolean = true,
    smoothThresholdDeg: Float = 36f,
): Mesh {
    val text = Gdx.files.internal(path).readString("UTF-8")
    val px = ArrayList<Float>(256)
    val py = ArrayList<Float>(256)
    val pz = ArrayList<Float>(256)
    val triA = ArrayList<Int>(512)
    val triB = ArrayList<Int>(512)
    val triC = ArrayList<Int>(512)

    for (rawLine in text.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line[0] == '#') continue
        if (line.startsWith("v ")) {
            val parts = line.split(' ').filter { it.isNotEmpty() }
            if (parts.size >= 4) {
                val x = parts[1].toFloat()
                val y = parts[2].toFloat()
                val z = parts[3].toFloat()
                if (zUpToYUp) {
                    px.add(x); py.add(z); pz.add(-y)
                } else {
                    px.add(x); py.add(y); pz.add(z)
                }
            }
        } else if (line.startsWith("f ")) {
            val parts = line.split(' ').filter { it.isNotEmpty() }
            val nVerts = parts.size - 1
            if (nVerts >= 3) {
                val faceIdx = IntArray(nVerts) { k ->
                    val token = parts[k + 1]
                    val slash = token.indexOf('/')
                    val raw = (if (slash >= 0) token.substring(0, slash) else token).toInt()
                    if (raw > 0) raw - 1 else px.size + raw
                }
                for (k in 1 until nVerts - 1) {
                    triA.add(faceIdx[0])
                    triB.add(faceIdx[k])
                    triC.add(faceIdx[k + 1])
                }
            }
        }
    }

    val triCount = triA.size
    val fNx = FloatArray(triCount)
    val fNy = FloatArray(triCount)
    val fNz = FloatArray(triCount)
    // Adjacency list: which triangles touch each position index (for crease-aware normal smoothing)
    val adj = Array(px.size) { ArrayList<Int>(6) }

    for (t in 0 until triCount) {
        val a = triA[t]; val b = triB[t]; val c = triC[t]
        val e1x = px[b] - px[a]; val e1y = py[b] - py[a]; val e1z = pz[b] - pz[a]
        val e2x = px[c] - px[a]; val e2y = py[c] - py[a]; val e2z = pz[c] - pz[a]
        val nx = e1y * e2z - e1z * e2y
        val ny = e1z * e2x - e1x * e2z
        val nz = e1x * e2y - e1y * e2x
        val len = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
        fNx[t] = nx / len; fNy[t] = ny / len; fNz[t] = nz / len
        adj[a].add(t); adj[b].add(t); adj[c].add(t)
    }

    val cosThresh = kotlin.math.cos(smoothThresholdDeg * com.badlogic.gdx.math.MathUtils.degRad)
    val verts = FloatArray(triCount * 3 * 6)
    val idx = ShortArray(triCount * 3)
    var vo = 0
    var io = 0

    for (t in 0 until triCount) {
        val fnx = fNx[t]; val fny = fNy[t]; val fnz = fNz[t]
        val corners = intArrayOf(triA[t], triB[t], triC[t])
        for (vi in corners) {
            var sx = fnx; var sy = fny; var sz = fnz
            if (smoothThresholdDeg > 0.1f) {
                val neighbors = adj[vi]
                for (k in 0 until neighbors.size) {
                    val nt = neighbors[k]
                    if (nt == t) continue
                    val dot = fnx * fNx[nt] + fny * fNy[nt] + fnz * fNz[nt]
                    if (dot >= cosThresh) {
                        sx += fNx[nt]; sy += fNy[nt]; sz += fNz[nt]
                    }
                }
            }
            val slen = kotlin.math.sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-6f)
            verts[vo++] = px[vi]; verts[vo++] = py[vi]; verts[vo++] = pz[vi]
            verts[vo++] = sx / slen; verts[vo++] = sy / slen; verts[vo++] = sz / slen
            idx[io] = io.toShort()
            io++
        }
    }

    return Mesh(true, triCount * 3, idx.size, VertexAttribute.Position(), VertexAttribute.Normal()).apply {
        setVertices(verts)
        setIndices(idx)
    }
}
