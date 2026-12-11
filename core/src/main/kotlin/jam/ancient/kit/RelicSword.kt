package jam.ancient.kit

import com.badlogic.gdx.graphics.Mesh

/** The relic sword shared by the altar and the Rogue. Built blade-down: grip centre at y = 1.72. */
class RelicSword(val bladeMat: KitStandardMat, val glowMat: KitStandardMat) {
    companion object {
        const val GRIP_Y = 1.72f
        const val TIP_Y = -0.08f
        const val GUARD_Y = 1.44f

        fun build(parent: KitNode, trackMesh: (Mesh) -> Mesh, trackGeo: (CarvedGeometry) -> CarvedGeometry): RelicSword {
            val bladeMat = KitStandardMat(
                colorLinear = KitColors.hexToLinear(0xe6f6ff),
                emissiveLinear = KitColors.hexToLinear(0x36c9ff),
                emissiveIntensity = 0.55f,
                roughness = 0.22f,
                metalness = 0.75f,
            )
            val c = KitColors.hexToLinear(0x7cf4ff)
            val glowMat = KitStandardMat(
                colorLinear = com.badlogic.gdx.math.Vector3(c),
                emissiveLinear = com.badlogic.gdx.math.Vector3(c),
                emissiveIntensity = 2.2f,
                roughness = 0.25f,
                metalness = 0.1f,
            )
            val goldMat = KitStandardMat(KitColors.hexToLinear(KitColors.GOLD_HEX), roughness = 0.35f, metalness = 0.52f)
            val gripMat = KitStandardMat(KitColors.hexToLinear(0x4b3428), roughness = 0.85f, metalness = 0.0f)

            val tipLen = 0.3f
            val tipHalfW = 0.1f
            val tipNorm = kotlin.math.hypot(tipLen, tipHalfW)
            val tipD = tipHalfW * 0.74f / tipNorm
            val tipCuts = listOf(
                PlaneSpec(com.badlogic.gdx.math.Vector3(tipLen / tipNorm, -tipHalfW / tipNorm, 0f), tipD),
                PlaneSpec(com.badlogic.gdx.math.Vector3(-tipLen / tipNorm, -tipHalfW / tipNorm, 0f), tipD),
            )
            val bladeGeo = trackGeo(PolyhedronBuilder.createCarvedBlockGeo(w = 0.22f, d = 0.07f, h = 1.48f, taperX = 0.14f, bevelV = 0.025f, bevelTop = 0.01f, bevelBot = 0.0f, chips = tipCuts))
            parent.add(KitStandardNode(bladeGeo.mesh, bladeMat, castShadow = true).apply { position.y = 0.66f })

            val fullerMesh = trackMesh(PolyhedronBuilder.createBoxMesh(0.045f, 1.18f, 0.082f))
            parent.add(KitStandardNode(fullerMesh, glowMat).apply { position.y = 0.72f })

            val guardGeo = trackGeo(PolyhedronBuilder.createCarvedBlockGeo(w = 0.84f, d = 0.18f, h = 0.16f, taperX = -0.15f, bevelV = 0.03f, bevelTop = 0.03f, bevelBot = 0.02f))
            parent.add(KitStandardNode(guardGeo.mesh, goldMat, castShadow = true).apply { position.y = GUARD_Y })

            val gripMesh = trackMesh(PolyhedronBuilder.createCylinderMesh(0.055f, 0.065f, 0.44f, 6))
            parent.add(KitStandardNode(gripMesh, gripMat, castShadow = true).apply { position.y = GRIP_Y })

            val pommelMesh = trackMesh(PolyhedronBuilder.createOctahedronMesh(0.11f))
            parent.add(KitStandardNode(pommelMesh, glowMat).apply { position.y = 1.98f })

            return RelicSword(bladeMat, glowMat)
        }
    }
}
