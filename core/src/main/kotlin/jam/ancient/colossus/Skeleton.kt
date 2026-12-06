package jam.ancient.colossus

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
    private val tmpLocal = Vector3()
    private val tmpPrev = Vector3()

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

    /** World-space velocity of a point attached to [boneIndex] over the last step [dt]. */
    fun pointVelocity(boneIndex: Int, worldPos: Vector3, dt: Float, out: Vector3): Vector3 {
        if (dt <= 1e-5f || boneIndex !in bones.indices) return out.setZero()
        val bone = bones[boneIndex]
        tmpLocal.set(worldPos).mul(bone.invWorld)
        tmpPrev.set(tmpLocal).mul(bone.prevWorld)
        return out.set(worldPos).sub(tmpPrev).scl(1f / dt)
    }
}
