package jam.colossusawake.game

import com.badlogic.gdx.math.Vector3
import kotlin.math.sin

/** The seal closes around the blade, gathers above the hilt, then becomes the summoning core. */
internal class AltarSpirit(private val structures: Structures) : SceneNode() {
    private val amber = Colors.hexToLinear(0xff7926)
    private val film = StandardMaterial(amber, amber, 0.85f, opacity = 0.16f)
    private val shell = StandardNode(structures.track(PolyhedronBuilder.createIcosahedronMesh(1f, 1)), film)
    private val heart = StandardNode(structures.track(PolyhedronBuilder.createOctahedronMesh(0.46f)),
        StandardMaterial(Colors.hexToLinear(0xffd29a), amber, 3.2f))
    private val light = LightNode(amber, 1f, 8f)

    private fun strands(hand: Float, color: Int) = StandardNode(
        structures.track(PolyhedronBuilder.createSealStrands(hand)),
        StandardMaterial(Colors.hexToLinear(color), Colors.hexToLinear(color), 2.1f, opacity = 0.84f, doubleSided = true),
    )

    private val outer = strands(1f, 0xff762e)
    private val inner = strands(-1f, 0xffcb71)

    init {
        add(shell)
        add(outer)
        add(inner)
        add(heart)
        add(light)
        visible = false
        setCollidableSubtree(false)
    }

    fun animate(center: Vector3, time: Float, size: Float, lock: Float) {
        visible = size > 0.02f
        if (!visible) return
        val pulse = sin(time * 3.6f)
        val breath = sin(time * 2.1f)
        position.set(center)
        scale.set(size, size * (1f + 0.22f * lock), size)
        val r = 0.91f + 0.06f * breath
        shell.scale.set(r, 1.04f - pulse * 0.04f, r)
        shell.rotY = time * 0.43f
        film.opacity = 0.16f + 0.035f * pulse
        outer.scale.set(r + 0.12f, 1f - 0.05f * breath, r + 0.12f)
        outer.rotY = time * 0.84f
        outer.rotZ = 0.12f * breath
        inner.scale.set(0.85f, 0.94f + 0.1f * breath, 0.85f)
        inner.rotY = -time * 1.1f
        inner.rotX = 0.16f * pulse
        heart.visible = lock < 0.99f
        val k = (1f - lock) * (1f + 0.13f * pulse)
        heart.scale.set(k, k * 1.24f, k)
        heart.rotY = time * 1.6f
        light.intensity = (1.45f + 0.2f * pulse) * size
    }
}
