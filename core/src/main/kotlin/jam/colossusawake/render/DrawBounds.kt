package jam.colossusawake.render

import com.badlogic.gdx.graphics.Camera
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.math.collision.BoundingBox
import kotlin.math.abs

/** Transform a local box once per frame. Project its half extents onto the camera
 * planes instead of transforming and testing all eight corners for each pass. */
internal class DrawBounds {
    private val center = Vector3()
    private var x = 0f
    private var y = 0f
    private var z = 0f

    fun update(local: BoundingBox, matrix: Matrix4) {
        local.getCenter(center).mul(matrix)
        val m = matrix.values
        val hx = local.width * 0.5f
        val hy = local.height * 0.5f
        val hz = local.depth * 0.5f
        x = abs(m[Matrix4.M00]) * hx + abs(m[Matrix4.M01]) * hy + abs(m[Matrix4.M02]) * hz
        y = abs(m[Matrix4.M10]) * hx + abs(m[Matrix4.M11]) * hy + abs(m[Matrix4.M12]) * hz
        z = abs(m[Matrix4.M20]) * hx + abs(m[Matrix4.M21]) * hy + abs(m[Matrix4.M22]) * hz
    }

    fun inView(camera: Camera, padding: Float = 0f): Boolean {
        for (plane in camera.frustum.planes) {
            val n = plane.normal
            val radius = abs(n.x) * x + abs(n.y) * y + abs(n.z) * z
            if (plane.distance(center) < -radius - padding - 0.001f) return false
        }
        return true
    }
}
