package jam.colossusawake.colossus

import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3

class Bone(val parent: Int, val offset: Vector3) {
    val rotation = Quaternion()
    val world = Matrix4()
    val prevWorld = Matrix4()
    val invWorld = Matrix4()
}

/** Bones are ordered parents first, so one pass computes every world transform. */
class Skeleton(val bones: List<Bone>) {
    private var initialized = false

    fun update(root: Matrix4) {
        for (bone in bones) {
            if (initialized) bone.prevWorld.set(bone.world)
            val parentWorld = if (bone.parent < 0) root else bones[bone.parent].world
            bone.world.set(parentWorld).translate(bone.offset).rotate(bone.rotation)
            if (!initialized) bone.prevWorld.set(bone.world)
            bone.invWorld.set(bone.world).inv()
        }
        initialized = true
    }
}
