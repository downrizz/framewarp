package dev.framewarp.fabric.render;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;

/**
 * Builds the matrix that moves a pixel from the captured (old) frame to where it appears from a new camera.
 *
 * <p>Minecraft renders camera-relative: {@code clip = projection * viewRotation * (worldPos - cameraPos)}.
 * So old clip to new clip is {@code projNew * viewNew * translate(oldPos - newPos) * inverse(projOld * viewOld)}.
 * It stays in homogeneous space, so far geometry (w near 0) still rotates correctly.
 */
public final class Reprojection {
	private Reprojection() {
	}

	/** Same view rotation Minecraft's Camera builds from yaw/pitch in degrees (Camera.setRotation + getViewRotationMatrix). */
	public static Matrix4f viewRotation(float yRotDegrees, float xRotDegrees, Matrix4f dest) {
		Quaternionf rotation = new Quaternionf().rotationYXZ(
			(float) Math.PI - yRotDegrees * (float) (Math.PI / 180.0), -xRotDegrees * (float) (Math.PI / 180.0), 0.0F
		);
		return dest.rotation(rotation.conjugate());
	}

	public static Matrix4f oldToNew(
		Matrix4fc projOld, Matrix4fc viewOld, Matrix4fc projNew, Matrix4fc viewNew, float dx, float dy, float dz, Matrix4f dest
	) {
		Matrix4f inverseOld = new Matrix4f(projOld).mul(viewOld).invert();
		return dest.set(projNew).mul(viewNew).translate(dx, dy, dz).mul(inverseOld);
	}
}
