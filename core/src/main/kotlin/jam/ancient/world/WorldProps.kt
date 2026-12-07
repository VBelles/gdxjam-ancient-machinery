package jam.ancient.world

import com.badlogic.gdx.math.MathUtils
import com.badlogic.gdx.math.Vector3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/** Visual block/box primitive belonging to an ancient ruin or buried mechanism. */
class PropBox(
    val cx: Float, val cy: Float, val cz: Float,
    val sx: Float, val sy: Float, val sz: Float,
    val yaw: Float, val tiltX: Float, val tiltZ: Float,
    val material: Int, // 0 = dark stone, 1 = bronze/verdigris, 2 = glowing rune
    val seed: Float,
)

/** Visual fluted column / drum primitive. */
class PropCylinder(
    val cx: Float, val cy: Float, val cz: Float,
    val radius: Float, val height: Float,
    val yaw: Float, val tiltX: Float, val tiltZ: Float,
    val material: Int, // 0 = stone column, 1 = bronze axle/ring
    val seed: Float,
)

/** Solid sculpted boulder primitive (both rendered and collided against). */
class PropBoulder(
    val cx: Float, val cy: Float, val cz: Float,
    val rx: Float, val ry: Float, val rz: Float,
    val yaw: Float, val tilt: Float,
    val seed: Float,
)

/** Solid gnarled dead tree primitive (rendered & trunk-collided). */
class PropTree(
    val x: Float, val y: Float, val z: Float,
    val scale: Float, val yaw: Float, val tilt: Float,
    val seed: Float,
)

/** Collision OBB (vertical yaw) used for solid architectural walls, plinths, and columns. */
class SolidBox(
    val cx: Float, val cy: Float, val cz: Float,
    val hx: Float, val hy: Float, val hz: Float,
    val yaw: Float,
)

/** Cached procedural structures & rock formations inside one infinite grid cell. */
class WorldCell(val gx: Int, val gz: Int) {
    val boxes = mutableListOf<PropBox>()
    val cylinders = mutableListOf<PropCylinder>()
    val boulders = mutableListOf<PropBoulder>()
    val trees = mutableListOf<PropTree>()
    val solidBoxes = mutableListOf<SolidBox>()
}

class PropHit {
    var penetration = 0f
    val normal = Vector3()
}

/**
 * Deterministic infinite spatial-grid generator for solid rock formations, broken temple
 * colonnades, ruined sanctuaries, and half-buried giant ancient gears.
 * Shared identically between rendering and player physics so every large rock and ruin is solid.
 */
class WorldProps {
    private val cache = HashMap<Long, WorldCell>()
    private val tmpHitNormal = Vector3()

    fun getCell(gx: Int, gz: Int): WorldCell {
        val key = (gx.toLong() shl 32) xor (gz.toLong() and 0xffffffffL)
        return cache.getOrPut(key) { generateCell(gx, gz) }
    }

    /** Evicts far-away cached cells so memory stays tiny during infinite exploration. */
    fun pruneFarFrom(wx: Float, wz: Float, keepRadiusCells: Int = 8) {
        val cgx = floor(wx / CELL_SIZE).toInt()
        val cgz = floor(wz / CELL_SIZE).toInt()
        val it = cache.entries.iterator()
        while (it.hasNext()) {
            val cell = it.next().value
            if (abs(cell.gx - cgx) > keepRadiusCells || abs(cell.gz - cgz) > keepRadiusCells) {
                it.remove()
            }
        }
    }

    /**
     * Resolves a player sphere at [pos] with [radius] against all solid boulders and structures
     * in neighboring cells. Returns true if any collision occurred, and sets [outNormal] to
     * the most upward-pointing contact normal (for standing/landing detection).
     */
    fun resolveSphere(pos: Vector3, radius: Float, outNormal: Vector3): Boolean {
        val cgx = floor(pos.x / CELL_SIZE).toInt()
        val cgz = floor(pos.z / CELL_SIZE).toInt()
        var hitAny = false
        outNormal.setZero()
        var bestUpY = -2f

        for (dz in -1..1) for (dx in -1..1) {
            val cell = getCell(cgx + dx, cgz + dz)

            // 1. Solid boulders (ellipsoid approximation matching the sculpted boulder mesh)
            for (b in cell.boulders) {
                val relX = pos.x - b.cx
                val relY = pos.y - b.cy
                val relZ = pos.z - b.cz
                val maxR = maxOf(b.rx, b.ry, b.rz) + radius
                if (relX * relX + relY * relY + relZ * relZ > maxR * maxR) continue

                val cy = cos(-b.yaw)
                val sy = sin(-b.yaw)
                val lx = relX * cy - relZ * sy
                val lz = relX * sy + relZ * cy
                val ly = relY

                // Normalized ellipsoid space with rock-surface margin (0.86 matches average boulder radius)
                val ex = b.rx * 0.86f + radius
                val ey = b.ry * 0.86f + radius
                val ez = b.rz * 0.86f + radius
                val nx = lx / ex
                val ny = ly / ey
                val nz = lz / ez
                val d2 = nx * nx + ny * ny + nz * nz
                if (d2 >= 1f || d2 < 1e-6f) continue

                val d = sqrt(d2)
                // Push out along surface gradient
                val gxL = nx / ex
                val gyL = ny / ey
                val gzL = nz / ez
                val gLen = sqrt(gxL * gxL + gyL * gyL + gzL * gzL).coerceAtLeast(1e-5f)
                val nLocalX = gxL / gLen
                val nLocalY = gyL / gLen
                val nLocalZ = gzL / gLen

                // Approximate penetration depth along normal
                val pen = (1f - d) / gLen
                val cyW = cos(b.yaw)
                val syW = sin(b.yaw)
                val wnX = nLocalX * cyW - nLocalZ * syW
                val wnZ = nLocalX * syW + nLocalZ * cyW
                val wnY = nLocalY

                pos.x += wnX * pen
                pos.y += wnY * pen
                pos.z += wnZ * pen
                hitAny = true
                if (wnY > bestUpY) {
                    bestUpY = wnY
                    outNormal.set(wnX, wnY, wnZ).nor()
                }
            }

            // 2. Solid architectural OBBs (plinths, walls, pillars, arches, gear housings)
            for (s in cell.solidBoxes) {
                val relX = pos.x - s.cx
                val relY = pos.y - s.cy
                val relZ = pos.z - s.cz
                val maxR = s.hx + s.hy + s.hz + radius
                if (abs(relX) > maxR || abs(relY) > maxR || abs(relZ) > maxR) continue

                val cy = cos(-s.yaw)
                val sy = sin(-s.yaw)
                val lx = relX * cy - relZ * sy
                val lz = relX * sy + relZ * cy
                val ly = relY

                val qx = MathUtils.clamp(lx, -s.hx, s.hx)
                val qy = MathUtils.clamp(ly, -s.hy, s.hy)
                val qz = MathUtils.clamp(lz, -s.hz, s.hz)

                val dxL = lx - qx
                val dyL = ly - qy
                val dzL = lz - qz
                val d2 = dxL * dxL + dyL * dyL + dzL * dzL
                if (d2 >= radius * radius) continue

                val pen: Float
                val nLocalX: Float
                val nLocalY: Float
                val nLocalZ: Float
                if (d2 > 1e-7f) {
                    val d = sqrt(d2)
                    pen = radius - d
                    nLocalX = dxL / d
                    nLocalY = dyL / d
                    nLocalZ = dzL / d
                } else {
                    // Sphere center inside box: push out through nearest face
                    val px = s.hx - abs(lx)
                    val py = s.hy - abs(ly)
                    val pz = s.hz - abs(lz)
                    when {
                        py <= px && py <= pz -> {
                            pen = py + radius
                            nLocalX = 0f; nLocalY = if (ly >= 0f) 1f else -1f; nLocalZ = 0f
                        }
                        px <= pz -> {
                            pen = px + radius
                            nLocalX = if (lx >= 0f) 1f else -1f; nLocalY = 0f; nLocalZ = 0f
                        }
                        else -> {
                            pen = pz + radius
                            nLocalX = 0f; nLocalY = 0f; nLocalZ = if (lz >= 0f) 1f else -1f
                        }
                    }
                }

                val cyW = cos(s.yaw)
                val syW = sin(s.yaw)
                val wnX = nLocalX * cyW - nLocalZ * syW
                val wnZ = nLocalX * syW + nLocalZ * cyW
                val wnY = nLocalY

                pos.x += wnX * pen
                pos.y += wnY * pen
                pos.z += wnZ * pen
                hitAny = true
                if (wnY > bestUpY) {
                    bestUpY = wnY
                    outNormal.set(wnX, wnY, wnZ).nor()
                }
            }
        }

        return hitAny
    }

    private fun generateCell(gx: Int, gz: Int): WorldCell {
        val cell = WorldCell(gx, gz)
        val rng = CellRng(gx, gz)

        val baseX = gx * CELL_SIZE
        val baseZ = gz * CELL_SIZE

        val sanctX = Terrain.valleyCenterX(IntroSanctuary.SANCTUARY_Z) + 6f
        val sanctZ = IntroSanctuary.SANCTUARY_Z
        val sanctClear2 = IntroSanctuary.CLEAR_RADIUS * IntroSanctuary.CLEAR_RADIUS

        // 1. Solid boulder outcrops (1–2 natural rock formations per cell across valley & slopes)
        val rockClusters = 1 + if (rng.nextFloat() < 0.65f) 1 else 0
        for (k in 0 until rockClusters) {
            val rx = baseX + (0.15f + rng.nextFloat() * 0.7f) * CELL_SIZE
            val rz = baseZ + (0.15f + rng.nextFloat() * 0.7f) * CELL_SIZE
            // Keep intro sanctuary courtyard & spawn completely clear of random boulders
            val sdx = rx - sanctX
            val sdz = rz - sanctZ
            if (sdx * sdx + sdz * sdz < sanctClear2) continue
            addBoulderCluster(cell, rx, rz, rng)
        }

        // 2. Architectural ancient ruins & buried machinery structures (placed outside central colossus walk lane)
        val sx = baseX + (0.22f + rng.nextFloat() * 0.56f) * CELL_SIZE
        val sz = baseZ + (0.22f + rng.nextFloat() * 0.56f) * CELL_SIZE
        val valleyDist = abs(sx - Terrain.valleyCenterX(sz))
        val inSanctuary = (sx - sanctX) * (sx - sanctX) + (sz - sanctZ) * (sz - sanctZ) < sanctClear2

        if (!inSanctuary && valleyDist > 31f && rng.nextFloat() < 0.72f) {
            val yaw = rng.nextFloat() * MathUtils.PI2
            val roll = rng.nextFloat()
            when {
                roll < 0.34f -> addColonnadeArch(cell, sx, sz, yaw, rng)
                roll < 0.62f -> addBuriedGiantGear(cell, sx, sz, yaw, rng)
                roll < 0.85f -> addRuinedSanctuaryWall(cell, sx, sz, yaw, rng)
                else -> addBrokenObeliskPlinth(cell, sx, sz, yaw, rng)
            }
        } else if (!inSanctuary && valleyDist in 22f..31f && rng.nextFloat() < 0.35f) {
            // Smaller ancient waystones / fallen column drums near the valley path
            addFallenWaystone(cell, sx, sz, rng.nextFloat() * MathUtils.PI2, rng)
        }

        // 3. Gnarled ancient dead trees framing the valley edges & rocky outcrops (solid trunks!)
        val treeAttempts = 2
        for (t in 0 until treeAttempts) {
            if (rng.nextFloat() > 0.58f) continue
            val tx = baseX + (0.12f + rng.nextFloat() * 0.76f) * CELL_SIZE
            val tz = baseZ + (0.12f + rng.nextFloat() * 0.76f) * CELL_SIZE
            if ((tx - sanctX) * (tx - sanctX) + (tz - sanctZ) * (tz - sanctZ) < sanctClear2) continue
            val tDist = abs(tx - Terrain.valleyCenterX(tz))
            if (tDist < 31f) continue
            val ty = Terrain.height(tx, tz) - 0.12f
            val scale = 0.85f + rng.nextFloat() * 1.15f
            val yaw = rng.nextFloat() * MathUtils.PI2
            val tilt = (rng.nextFloat() - 0.5f) * 0.22f
            cell.trees += PropTree(tx, ty, tz, scale, yaw, tilt, rng.nextFloat())
            cell.solidBoxes += SolidBox(tx, ty + scale * 1.8f, tz, 0.35f * scale, scale * 1.8f, 0.35f * scale, yaw)
        }

        return cell
    }

    private fun addBoulderCluster(cell: WorldCell, x: Float, z: Float, rng: CellRng) {
        val valleyDist = abs(x - Terrain.valleyCenterX(z))
        // Larger craggy outcrops up the valley flanks, medium standable boulders on the valley floor.
        val slopeBoost = if (valleyDist > 36f) 1.55f else 1.0f
        val mainR = (0.95f + rng.nextFloat() * 1.45f) * slopeBoost
        val mainH = mainR * (0.62f + rng.nextFloat() * 0.55f)
        val y = Terrain.height(x, z) + mainH * 0.32f
        val yaw = rng.nextFloat() * MathUtils.PI2
        cell.boulders += PropBoulder(
            x, y, z,
            mainR * (0.85f + rng.nextFloat() * 0.35f),
            mainH,
            mainR * (0.85f + rng.nextFloat() * 0.35f),
            yaw, (rng.nextFloat() - 0.5f) * 0.35f, rng.nextFloat(),
        )

        // 1–2 flanking medium stones nestled against the main boulder
        val extras = 1 + if (rng.nextFloat() < 0.55f) 1 else 0
        for (i in 0 until extras) {
            val ang = yaw + i * 2.3f + rng.nextFloat() * 1.2f
            val dist = mainR * (0.85f + rng.nextFloat() * 0.55f)
            val ex = x + cos(ang) * dist
            val ez = z + sin(ang) * dist
            val er = mainR * (0.38f + rng.nextFloat() * 0.34f)
            val eh = er * (0.55f + rng.nextFloat() * 0.5f)
            val ey = Terrain.height(ex, ez) + eh * 0.28f
            cell.boulders += PropBoulder(
                ex, ey, ez,
                er * (0.85f + rng.nextFloat() * 0.35f),
                eh,
                er * (0.85f + rng.nextFloat() * 0.35f),
                rng.nextFloat() * MathUtils.PI2,
                (rng.nextFloat() - 0.5f) * 0.4f,
                rng.nextFloat(),
            )
        }
    }

    /** Multi-part ancient temple colonnade: stepped plinth, twin columns with capitals, and lintel arch. */
    private fun addColonnadeArch(cell: WorldCell, x: Float, z: Float, yaw: Float, rng: CellRng) {
        val baseY = Terrain.height(x, z)
        val span = 5.4f + rng.nextFloat() * 2.2f
        val colH = 5.5f + rng.nextFloat() * 4.5f
        val colR = 0.62f + rng.nextFloat() * 0.22f
        val cosY = cos(yaw)
        val sinY = sin(yaw)

        // Stepped stone foundation plinth (2 climbable/jumpable tiers)
        addBox(cell, x, baseY + 0.35f, z, span + 3.4f, 1.4f, 3.6f, yaw, 0f, 0f, MAT_STONE, rng.nextFloat(), solid = true)
        addBox(cell, x, baseY + 1.15f, z, span + 2.2f, 0.7f, 2.6f, yaw, 0f, 0f, MAT_STONE, rng.nextFloat(), solid = true)

        val topPlinthY = baseY + 1.5f
        val brokenRight = rng.nextFloat() < 0.42f

        for (side in -1..1 step 2) {
            val ox = side * span * 0.5f
            val px = x + ox * cosY
            val pz = z + ox * sinY
            val h = if (side > 0 && brokenRight) colH * (0.45f + rng.nextFloat() * 0.3f) else colH

            // Column base block + fluted stone shaft + bronze ring band + wide capital slab
            addBox(cell, px, topPlinthY + 0.3f, pz, colR * 2.5f, 0.6f, colR * 2.5f, yaw, 0f, 0f, MAT_STONE, rng.nextFloat(), solid = true)
            cell.cylinders += PropCylinder(px, topPlinthY + 0.6f + h * 0.5f, pz, colR, h, yaw, 0f, 0f, MAT_STONE, rng.nextFloat())
            cell.solidBoxes += SolidBox(px, topPlinthY + 0.6f + h * 0.5f, pz, colR, h * 0.5f, colR, yaw)
            // Oxidized bronze collar halfway up the column
            cell.cylinders += PropCylinder(px, topPlinthY + 0.6f + h * 0.55f, pz, colR * 1.12f, 0.38f, yaw, 0f, 0f, MAT_BRONZE, rng.nextFloat())

            if (!(side > 0 && brokenRight)) {
                addBox(cell, px, topPlinthY + 0.6f + h + 0.32f, pz, colR * 2.8f, 0.65f, colR * 2.8f, yaw, 0f, 0f, MAT_STONE, rng.nextFloat(), solid = true)
            }
        }

        if (!brokenRight) {
            // Curved ancient stone arch composed of 5 voussoirs with distinct depths (zero Z-fighting!)
            val archBaseY = topPlinthY + 0.6f + colH + 0.65f
            val archR = span * 0.5f
            val segs = 5
            for (k in 0 until segs) {
                val frac = (k + 0.5f) / segs
                val ang = MathUtils.PI * (1f - frac) // pi -> 0 across the arch
                val ox = cos(ang) * archR
                val oy = sin(ang) * (archR * 0.58f)
                val px = x + ox * cosY
                val pz = z + ox * sinY
                val tiltZ = ang - MathUtils.HALF_PI
                val isKeystone = k == segs / 2
                val mat = if (isKeystone) MAT_BRONZE else MAT_STONE
                // Stagger depth slightly per voussoir so overlapping stones never share a coplanar face.
                val depth = when {
                    isKeystone -> 2.15f
                    k % 2 == 0 -> 1.62f
                    else -> 1.88f
                }
                addBox(
                    cell, px, archBaseY + oy, pz,
                    span * 0.27f, if (isKeystone) 1.32f else 1.02f, depth,
                    yaw, 0f, tiltZ, mat, rng.nextFloat(), solid = true,
                )
            }
        } else {
            // Fallen broken column drum resting beside the ruin on the desert floor
            val fx = x + (span * 0.7f) * cosY - 2.6f * sinY
            val fz = z + (span * 0.7f) * sinY + 2.6f * cosY
            val fy = Terrain.height(fx, fz) + colR * 0.7f
            cell.cylinders += PropCylinder(fx, fy, fz, colR, 2.8f, yaw + 0.5f, MathUtils.HALF_PI, 0.12f, MAT_STONE, rng.nextFloat())
            cell.solidBoxes += SolidBox(fx, fy, fz, 1.4f, colR * 0.9f, colR * 0.9f, yaw + 0.5f)
        }
    }

    /** Half-buried giant ancient stone & bronze cogwheel jutting from the valley floor. */
    private fun addBuriedGiantGear(cell: WorldCell, x: Float, z: Float, yaw: Float, rng: CellRng) {
        val baseY = Terrain.height(x, z)
        val radius = 3.2f + rng.nextFloat() * 2.6f
        val thickness = 0.95f + rng.nextFloat() * 0.4f
        val teeth = 12
        val tiltX = 0.95f + rng.nextFloat() * 0.45f // emerging sharply out of the ground
        val centerY = baseY + radius * 0.25f

        val cosY = cos(yaw)
        val sinY = sin(yaw)
        val cosT = cos(tiltX)
        val sinT = sin(tiltX)

        // Central bronze hub + outer stone wheel cylinder
        cell.cylinders += PropCylinder(x, centerY, z, radius * 0.88f, thickness, yaw, tiltX, 0f, MAT_STONE, rng.nextFloat())
        cell.cylinders += PropCylinder(x, centerY, z, radius * 0.36f, thickness * 1.45f, yaw, tiltX, 0f, MAT_BRONZE, rng.nextFloat())

        // Radiating cogwheel teeth clearly proud of the wheel rim (no Z-fighting)
        for (i in 0 until teeth) {
            val a = i * (MathUtils.PI2 / teeth)
            val lx = cos(a) * (radius * 0.98f)
            val lz0 = sin(a) * (radius * 0.98f)
            // Rotate local (lx, 0, lz0) by tiltX around X, then yaw around Y (matching GPU mat3 rotY).
            val ty = -lz0 * sinT
            val tz = lz0 * cosT
            val wx = x + lx * cosY - tz * sinY
            val wy = centerY + ty
            val wz = z + lx * sinY + tz * cosY
            if (wy < baseY - 1.5f) continue
            addBox(cell, wx, wy, wz, radius * 0.24f, thickness * 1.18f, radius * 0.24f, yaw, tiltX, a, MAT_BRONZE, rng.nextFloat(), solid = false)
        }

        // Flanking stone axle housing / cradle buttresses (solid!)
        val buttOff = radius * 0.72f
        val bx = x + buttOff * cosY
        val bz = z + buttOff * sinY
        val by = Terrain.height(bx, bz)
        addBox(cell, bx, by + 1.4f, bz, 2.1f, 3.6f, 2.4f, yaw, 0f, 0f, MAT_STONE, rng.nextFloat(), solid = true)
        addBox(cell, bx, by + 3.45f, bz, 2.55f, 0.48f, 2.85f, yaw, 0f, 0f, MAT_BRONZE, rng.nextFloat(), solid = false)

        // Solid core collider for the protruding wheel body
        cell.solidBoxes += SolidBox(x, centerY + radius * 0.15f, z, radius * 0.85f, radius * 0.65f, thickness * 1.1f, yaw)
    }

    /** Stepped ruined sanctuary wall with broken masonry battlements, bronze inlay & glowing rune slit. */
    private fun addRuinedSanctuaryWall(cell: WorldCell, x: Float, z: Float, yaw: Float, rng: CellRng) {
        val baseY = Terrain.height(x, z)
        val wallLen = 7.5f + rng.nextFloat() * 4.5f
        val wallH = 3.2f + rng.nextFloat() * 3.0f
        val cosY = cos(yaw)
        val sinY = sin(yaw)

        // Low stepped foundation apron
        addBox(cell, x, baseY + 0.25f, z, wallLen + 2.2f, 1.3f, 3.4f, yaw, 0f, 0f, MAT_STONE, rng.nextFloat(), solid = true)
        // Main weathered masonry wall
        addBox(cell, x, baseY + 0.9f + wallH * 0.5f, z, wallLen, wallH, 1.55f, yaw, 0f, 0f, MAT_STONE, rng.nextFloat(), solid = true)
        // Horizontal oxidized bronze band clearly proud of the stone face (no Z-fighting)
        addBox(cell, x, baseY + 0.9f + wallH * 0.62f, z, wallLen + 0.35f, 0.38f, 1.98f, yaw, 0f, 0f, MAT_BRONZE, rng.nextFloat(), solid = false)

        // Broken crenellations / jagged masonry towers on each end
        for (side in -1..1 step 2) {
            val ox = side * wallLen * 0.46f
            val px = x + ox * cosY
            val pz = z + ox * sinY
            val towerH = wallH + 1.2f + rng.nextFloat() * 2.4f
            addBox(cell, px, baseY + 0.9f + towerH * 0.5f, pz, 2.35f, towerH, 2.35f, yaw, 0f, 0f, MAT_STONE, rng.nextFloat(), solid = true)
        }
    }

    /** Tall ancient monolith rising from a stepped octagonal-ish pedestal with bronze trim. */
    private fun addBrokenObeliskPlinth(cell: WorldCell, x: Float, z: Float, yaw: Float, rng: CellRng) {
        val baseY = Terrain.height(x, z)
        val h = 9f + rng.nextFloat() * 11f
        val w = 2.0f + rng.nextFloat() * 1.1f
        val tiltX = (rng.nextFloat() - 0.5f) * 0.18f

        addBox(cell, x, baseY + 0.4f, z, w * 2.5f, 1.6f, w * 2.5f, yaw, 0f, 0f, MAT_STONE, rng.nextFloat(), solid = true)
        addBox(cell, x, baseY + 1.4f, z, w * 1.85f, 0.85f, w * 1.85f, yaw, 0f, 0f, MAT_BRONZE, rng.nextFloat(), solid = true)
        addBox(cell, x, baseY + 1.8f + h * 0.5f, z, w, h, w * 0.92f, yaw, tiltX, 0f, MAT_STONE, rng.nextFloat(), solid = true)
        // Bronze ring bands clearly proud of the monolith shaft (zero Z-fighting)
        addBox(cell, x, baseY + 1.8f + h * 0.35f, z, w * 1.24f, 0.46f, w * 1.18f, yaw, tiltX, 0f, MAT_BRONZE, rng.nextFloat(), solid = false)
        addBox(cell, x, baseY + 1.8f + h * 0.72f, z, w * 1.20f, 0.40f, w * 1.14f, yaw, tiltX, 0f, MAT_BRONZE, rng.nextFloat(), solid = false)
    }

    /** Smaller solid ancient marker / fallen column drum near the valley floor. */
    private fun addFallenWaystone(cell: WorldCell, x: Float, z: Float, yaw: Float, rng: CellRng) {
        val baseY = Terrain.height(x, z)
        addBox(cell, x, baseY + 0.3f, z, 2.2f, 1.1f, 2.2f, yaw, 0f, 0f, MAT_STONE, rng.nextFloat(), solid = true)
        addBox(cell, x, baseY + 1.45f, z, 1.1f, 1.9f, 0.85f, yaw, 0.12f, 0f, MAT_STONE, rng.nextFloat(), solid = true)
        addBox(cell, x, baseY + 1.8f, z, 1.32f, 0.30f, 1.08f, yaw, 0.12f, 0f, MAT_BRONZE, rng.nextFloat(), solid = false)
    }

    private fun addBox(
        cell: WorldCell,
        cx: Float, cy: Float, cz: Float,
        sx: Float, sy: Float, sz: Float,
        yaw: Float, tiltX: Float, tiltZ: Float,
        material: Int, seed: Float,
        solid: Boolean,
    ) {
        cell.boxes += PropBox(cx, cy, cz, sx, sy, sz, yaw, tiltX, tiltZ, material, seed)
        if (solid) {
            cell.solidBoxes += SolidBox(cx, cy, cz, sx * 0.5f, sy * 0.5f, sz * 0.5f, yaw)
        }
    }

    /** Fast deterministic per-cell PRNG (works identically on JVM & TeaVM). */
    private class CellRng(gx: Int, gz: Int) {
        private var state = (gx * 374761393) xor (gz * 668265263) xor 0x5bf03635

        fun nextInt(): Int {
            var x = state
            x = x xor (x shl 13)
            x = x xor (x ushr 17)
            x = x xor (x shl 5)
            state = x
            return x
        }

        fun nextFloat(): Float = (nextInt().ushr(8) and 0xffffff) / 16777216f
    }

    companion object {
        const val CELL_SIZE = 28f
        const val MAT_STONE = 0
        const val MAT_BRONZE = 1
        const val MAT_RUNE = 2
    }
}
