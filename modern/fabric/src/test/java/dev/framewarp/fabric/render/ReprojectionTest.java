package dev.framewarp.fabric.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

class ReprojectionTest {
	private static final float EPS = 1.0E-4F;

	/** Reverse-Z, zero-to-one perspective like Minecraft 26.x (near and far swapped). */
	private static Matrix4f projection(float fovDegrees) {
		return new Matrix4f().setPerspective((float) Math.toRadians(fovDegrees), 16.0F / 9.0F, 1000.0F, 0.05F, true);
	}

	private static Matrix4f view(float pitchDegrees, float yawDegrees) {
		return new Matrix4f().rotateX((float) Math.toRadians(pitchDegrees)).rotateY((float) Math.toRadians(yawDegrees));
	}

	private static Vector4f clip(Matrix4f proj, Matrix4f view, Vector3d world, Vector3d camera) {
		Vector4f rel = new Vector4f((float) (world.x - camera.x), (float) (world.y - camera.y), (float) (world.z - camera.z), 1.0F);
		return new Matrix4f(proj).mul(view).transform(rel);
	}

	private static void assertSameNdc(Vector4f expected, Vector4f actual) {
		assertEquals(expected.x / expected.w, actual.x / actual.w, EPS, "x");
		assertEquals(expected.y / expected.w, actual.y / actual.w, EPS, "y");
		assertEquals(expected.z / expected.w, actual.z / actual.w, EPS, "z");
	}

	@Test
	void movesAPointToWhereTheNewCameraSeesIt() {
		Matrix4f proj = projection(70.0F);
		Matrix4f oldView = view(10.0F, 20.0F);
		Matrix4f newView = view(12.0F, 25.0F);
		Vector3d oldCam = new Vector3d(100.0, 64.0, -30.0);
		Vector3d newCam = new Vector3d(100.4, 64.1, -29.7);
		Vector3d point = new Vector3d(97.0, 65.0, -36.0);

		Matrix4f m = Reprojection.oldToNew(
			proj, oldView, proj, newView,
			(float) (oldCam.x - newCam.x), (float) (oldCam.y - newCam.y), (float) (oldCam.z - newCam.z),
			new Matrix4f()
		);

		Vector4f oldClip = clip(proj, oldView, point, oldCam);
		Vector4f oldNdc = new Vector4f(oldClip.x / oldClip.w, oldClip.y / oldClip.w, oldClip.z / oldClip.w, 1.0F);
		assertSameNdc(clip(proj, newView, point, newCam), m.transform(oldNdc));
	}

	@Test
	void viewRotationLooksWhereMinecraftFaces() {
		// Yaw 0 faces south (+Z), yaw 90 faces west (-X), pitch 90 faces straight down. The camera looks down -Z in view space.
		assertForward(0.0F, 0.0F, new Vector4f(0.0F, 0.0F, 1.0F, 0.0F));
		assertForward(90.0F, 0.0F, new Vector4f(-1.0F, 0.0F, 0.0F, 0.0F));
		assertForward(0.0F, 90.0F, new Vector4f(0.0F, -1.0F, 0.0F, 0.0F));
	}

	private static void assertForward(float yRot, float xRot, Vector4f worldDirection) {
		Vector4f view = Reprojection.viewRotation(yRot, xRot, new Matrix4f()).transform(worldDirection);
		assertEquals(0.0F, view.x, EPS, "x");
		assertEquals(0.0F, view.y, EPS, "y");
		assertEquals(-1.0F, view.z, EPS, "z");
	}

	@Test
	void sameCameraIsIdentity() {
		Matrix4f proj = projection(90.0F);
		Matrix4f v = view(-30.0F, 140.0F);
		Matrix4f m = Reprojection.oldToNew(proj, v, proj, v, 0.0F, 0.0F, 0.0F, new Matrix4f());

		Vector4f p = new Vector4f(0.3F, -0.6F, 0.2F, 1.0F);
		assertSameNdc(p, m.transform(new Vector4f(p)));
	}

	@Test
	void farGeometryOnlyRotates() {
		// A far-away point should not shift when the camera only moves a little.
		Matrix4f proj = projection(70.0F);
		Matrix4f v = view(0.0F, 0.0F);
		Vector3d point = new Vector3d(0.0, 0.0, -900.0);
		Vector3d oldCam = new Vector3d(0.0, 0.0, 0.0);
		Vector3d newCam = new Vector3d(0.1, 0.0, 0.0);

		Matrix4f m = Reprojection.oldToNew(proj, v, proj, v, -0.1F, 0.0F, 0.0F, new Matrix4f());
		Vector4f oldClip = clip(proj, v, point, oldCam);
		Vector4f moved = m.transform(new Vector4f(oldClip.x / oldClip.w, oldClip.y / oldClip.w, oldClip.z / oldClip.w, 1.0F));
		assertEquals(oldClip.x / oldClip.w, moved.x / moved.w, 1.0E-3F);
		assertSameNdc(clip(proj, v, point, newCam), moved);
	}
}
