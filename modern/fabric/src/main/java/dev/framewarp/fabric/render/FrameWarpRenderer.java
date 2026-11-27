package dev.framewarp.fabric.render;

import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.VideoMode;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuSurface;
import com.mojang.renderpearl.api.device.SurfaceException;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import dev.framewarp.core.FrameGenMode;
import dev.framewarp.fabric.FrameWarpFabric;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.sdl.SDLMouse;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Splits each real frame into a world layer and an overlay layer (hand, HUD, GUI). While the frame limiter
 * waits for the next real frame, it presents an extra frame halfway through the wait: the world layer warped
 * to the camera rotation from the newest mouse input, with the overlay on top.
 *
 * <p>All drawing goes through renderpearl, so it runs on both the OpenGL and the Vulkan backend.
 */
public final class FrameWarpRenderer {
	public static final FrameWarpRenderer INSTANCE = new FrameWarpRenderer();
	private static final Logger LOGGER = LoggerFactory.getLogger("FrameWarp");

	private static final String WORLD_COLOR = "WorldColorSampler";
	private static final String WORLD_DEPTH = "WorldDepthSampler";
	private static final String OVERLAY = "OverlaySampler";
	private static final String REPROJECT_UBO = "Reproject";
	private static final int REPROJECT_UBO_SIZE = 2 * 64;
	/** Below this much spare time before the next real frame, a generated frame would land on top of it, so skip it. */
	private static final long MIN_SLACK_NS = 1_000_000L;
	private static final long SPIN_NS = 500_000L;
	/** Extra image rendered on each side, as a fraction of the screen size. */
	// shortcut: fixed 10% margin; make it a setting (0-20%) once the settings screen exists.
	public static final float OVERSCAN = 0.10F;
	private static final String CROP_UBO = "Crop";
	private static final int CROP_UBO_SIZE = 16;

	private static final RenderPipeline REPROJECT = RenderPipeline.builder()
		.withLocation(id("pipeline/reproject"))
		.withVertexShader("core/screenquad")
		.withFragmentShader(id("core/reproject"))
		.withBindGroupLayout(
			BindGroupLayout.builder()
				.withUniform(WORLD_COLOR, UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform(WORLD_DEPTH, UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform(OVERLAY, UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform(REPROJECT_UBO, UniformType.UNIFORM_BUFFER)
				.withUniform(CROP_UBO, UniformType.UNIFORM_BUFFER)
				.build()
		)
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(ColorTargetState.DEFAULT)
		.build();

	private static final RenderPipeline COMPOSITE = RenderPipeline.builder()
		.withLocation(id("pipeline/composite"))
		.withVertexShader("core/screenquad")
		.withFragmentShader(id("core/composite"))
		.withBindGroupLayout(
			BindGroupLayout.builder()
				.withUniform(WORLD_COLOR, UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform(OVERLAY, UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform(CROP_UBO, UniformType.UNIFORM_BUFFER)
				.build()
		)
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(ColorTargetState.DEFAULT)
		.build();

	/**
	 * Glowing-entity outlines are drawn with the widened projection into Minecraft's screen-sized outline target, so that
	 * texture covers the wide view. Blit it back with the same crop as the world, with alpha written so the overlay stays premultiplied.
	 */
	private static final RenderPipeline OUTLINE_BLIT = RenderPipeline.builder()
		.withLocation(id("pipeline/outline_blit"))
		.withVertexShader("core/screenquad")
		.withFragmentShader(id("core/outline_blit"))
		.withBindGroupLayout(
			BindGroupLayout.builder()
				.withUniform("InSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.withUniform(CROP_UBO, UniformType.UNIFORM_BUFFER)
				.build()
		)
		.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
		.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
		.build();

	/** World layer rendered with an overscan margin on every side, so generated frames have image to turn into. */
	private TextureTarget wideTarget;
	private TextureTarget overlayTarget;
	private TextureTarget generatedTarget;
	private GpuBuffer reprojectUbo;
	private GpuBuffer cropUbo;
	private int screenWidth;
	private int screenHeight;
	/** Screen size divided by wide-target size, per axis. Also the projection scale that keeps pixels 1:1. */
	private float cropScaleX = 1.0F;
	private float cropScaleY = 1.0F;
	/** True while the level renderer draws, so the main target getter hands out the wide target. */
	private boolean worldPass;

	/** True from world capture until the end of GameRenderer.render() on a frame that is being split. */
	private boolean splitThisFrame;
	/** True when the last real frame left a usable world + overlay pair. */
	private boolean hasCapture;

	private final Matrix4f capturedProjection = new Matrix4f();
	private final Matrix4f capturedView = new Matrix4f();
	private float capturedYRot;
	private float capturedXRot;
	private boolean capturedFirstPerson;
	private double capturedX;
	private double capturedY;
	private double capturedZ;
	private boolean hasCapturedPosition;
	/** Camera velocity in blocks per second, from the last two real frames. */
	private double velocityX;
	private double velocityY;
	private double velocityZ;

	private final Matrix4f newView = new Matrix4f();
	private final Matrix4f oldToNew = new Matrix4f();
	private final Matrix4f newToOld = new Matrix4f();

	// Diagnostics: does the predicted turn match the turn the next real frame actually made?
	private long capturedNs;
	private float predictedYRot;
	private long predictedNs;
	private boolean hasPrediction;
	private double predictionRatioSum;
	private double timeRatioSum;
	private int predictionSamples;
	private double predictedX;
	private double predictedY;
	private double predictedZ;
	private long movePredictedNs;
	private boolean hasMovePrediction;
	private double moveRatioSum;
	private double moveTimeRatioSum;
	private int moveSamples;

	private long statsWindowStart;
	private int realFrames;
	private int generatedFrames;
	private int skippedFrames;

	// Live counters for the F3 line, refreshed every second.
	private long liveWindowStart;
	private int liveReal;
	private int liveGenerated;
	private int realFps;
	private int generatedFps;
	private boolean warnedMultiplier;
	private boolean warnedNoLimit;
	private boolean dumpRequested;

	private FrameWarpRenderer() {
	}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath("framewarp", path);
	}

	private static boolean enabled() {
		return FrameWarpFabric.config().mode != FrameGenMode.OFF;
	}

	// ---- GameRenderer.render() hooks ----

	/** Start of GameRenderer.render(): decide if this frame gets split into world + overlay. */
	public void beginRealFrame(Minecraft minecraft, boolean shouldRenderLevel, boolean worldScreenshotPending, boolean postEffectsActive) {
		// Post effects and the world-icon screenshot read the main target mid-frame, so they need the unsplit image.
		splitThisFrame = enabled()
			&& shouldRenderLevel
			&& minecraft.gui.screen() == null
			&& !worldScreenshotPending
			&& !postEffectsActive;
		if (!splitThisFrame) {
			hasCapture = false;
		}
	}

	/** In renderLevel(), before the projection is uploaded: widen it to cover the overscan margin at the same pixel density. */
	public void widenProjection(RenderTarget main, Matrix4f projection) {
		if (!splitThisFrame) {
			return;
		}
		ensureTargets(main.width, main.height);
		projection.scaleLocal(cropScaleX, cropScaleY, 1.0F);
	}

	/** Right before LevelRenderer.render(): from here the world draws into the wide target. */
	public void beginWorldPass() {
		if (!splitThisFrame) {
			return;
		}
		RenderSystem.getDevice()
			.createCommandEncoder()
			.clearColorAndDepthTextures(wideTarget.getColorTexture(), new Vector4f(0.0F, 0.0F, 0.0F, 1.0F), wideTarget.getDepthTexture(), 0.0);
		worldPass = true;
	}

	/**
	 * Replaces LevelRenderer.blitEntityOutline()'s blit on frames rendered with overscan.
	 *
	 * @return true if handled, false to let vanilla blit
	 */
	public boolean blitEntityOutline(RenderTarget outline, RenderTarget main) {
		if (!splitThisFrame || outline.getColorTextureView() == null) {
			return false;
		}
		try (RenderPass pass = RenderSystem.getDevice()
			.createCommandEncoder()
			.createRenderPass(() -> "FrameWarp entity outline", main.getColorTextureView(), Optional.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(OUTLINE_BLIT));
			pass.setUniform("InSampler", outline.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			pass.setUniform(CROP_UBO, cropUbo);
			pass.draw(3, 1, 0, 0);
		}
		return true;
	}

	/** While the world draws, Minecraft's main-target getter returns this instead. Null means "use the real one". */
	public RenderTarget worldPassTarget() {
		return worldPass ? wideTarget : null;
	}

	/** Inside renderLevel(), after the world and before the hand: end the wide pass, then clear the main color for the overlay. */
	public void captureWorld(RenderTarget main, CameraRenderState camera, Matrix4fc bobbedProjection) {
		worldPass = false;
		if (!splitThisFrame) {
			return;
		}

		long now = System.nanoTime();
		double x = camera.pos.x;
		double y = camera.pos.y;
		double z = camera.pos.z;
		recordPrediction(camera.yRot, now);
		recordMovePrediction(x, y, z, now);
		updateVelocity(x, y, z, now);
		capturedNs = now;
		capturedX = x;
		capturedY = y;
		capturedZ = z;
		hasCapturedPosition = true;

		capturedProjection.set(bobbedProjection);
		capturedView.set(camera.viewRotationMatrix);
		capturedYRot = camera.yRot;
		capturedXRot = camera.xRot;
		capturedFirstPerson = camera.isFirstPerson;
		// Start counting mouse movement from this frame's camera.
		readMouseDelta(null);

		RenderSystem.getDevice().createCommandEncoder().clearColorTexture(main.getColorTexture(), new Vector4f(0.0F, 0.0F, 0.0F, 0.0F));
	}

	/** End of GameRenderer.render(): save the overlay and rebuild the real frame as world + overlay. */
	public void endRealFrame(RenderTarget main) {
		if (!splitThisFrame) {
			return;
		}
		splitThisFrame = false;
		overlayTarget.copyColorFrom(main);

		CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
		GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		try (RenderPass pass = encoder.createRenderPass(() -> "FrameWarp composite", main.getColorTextureView(), Optional.empty())) {
			pass.setPipeline(RenderSystem.getCompiledPipeline(COMPOSITE));
			pass.setUniform(WORLD_COLOR, wideTarget.getColorTextureView(), nearest);
			pass.setUniform(OVERLAY, overlayTarget.getColorTextureView(), nearest);
			pass.setUniform(CROP_UBO, cropUbo);
			pass.draw(3, 1, 0, 0);
		}
		hasCapture = true;
		realFrames++;
		logStats();
	}

	// ---- Minecraft.renderFrame() hook ----

	/**
	 * Frame gen fills the limiter's wait between real frames, so it needs a limit. Cap real FPS at refresh / 2 so
	 * real + generated frames exactly fill the monitor; a lower user or AFK limit still wins.
	 */
	public int capFramerateLimit(int limit) {
		if (!enabled()) {
			return limit;
		}
		int refresh = refreshRate();
		if (refresh <= 0) {
			if (!warnedNoLimit) {
				warnedNoLimit = true;
				LOGGER.info("Could not read the monitor refresh rate; set Max Framerate manually for frame generation");
			}
			return limit;
		}
		// shortcut: divides by 2 because only one frame is generated per real frame; use the multiplier once 3x/4x exist.
		return Math.min(limit, Math.max(1, refresh / 2));
	}

	private int cachedRefreshRate;
	private long refreshRateReadNs;

	/** Monitor refresh rate in Hz, re-read once a second (it changes when the window moves to another monitor). */
	private int refreshRate() {
		long now = System.nanoTime();
		if (refreshRateReadNs == 0L || now - refreshRateReadNs > 1_000_000_000L) {
			refreshRateReadNs = now;
			VideoMode mode = Minecraft.getInstance().getWindow().getActiveVideoMode();
			cachedRefreshRate = mode == null ? 0 : Math.round(mode.getRefreshRate());
		}
		return cachedRefreshRate;
	}

	/**
	 * Called in place of the frame limiter, after the real frame was presented. Waits until halfway to the next
	 * real frame, presents a generated frame there, then lets the vanilla limiter finish the wait.
	 *
	 * @param nextRealFrameNs when the vanilla limiter will release the next real frame
	 * @return false if the surface failed and the caller must mark it for reconfiguration
	 */
	public boolean presentBetweenFrames(Minecraft minecraft, GpuSurface surface, long nextRealFrameNs, int framerateLimit) {
		if (!enabled() || !hasCapture || minecraft.level == null || minecraft.gui.screen() != null) {
			return true;
		}
		if (FrameWarpFabric.config().multiplier > 2 && !warnedMultiplier) {
			warnedMultiplier = true;
			LOGGER.info("Multipliers above 2x are not implemented yet; running at 2x");
		}
		long now = System.nanoTime();
		long frameNs = 1_000_000_000L / framerateLimit;
		long midpoint = Math.min(now + frameNs / 2, nextRealFrameNs - MIN_SLACK_NS);
		if (midpoint - now < MIN_SLACK_NS) {
			skippedFrames++;
			return true;
		}
		waitUntil(midpoint);

		try {
			surface.acquireNextTexture();
			drawGenerated(minecraft);
			if (dumpRequested) {
				dumpRequested = false;
				dumpTargets(minecraft);
			}
			CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
			surface.blitFromTexture(encoder, generatedTarget.getColorTextureView());
			encoder.submit();
			surface.present();
			generatedFrames++;
			liveGenerated++;
			return true;
		} catch (SurfaceException e) {
			LOGGER.warn("Surface failed while presenting a generated frame", e);
			hasCapture = false;
			return false;
		}
	}

	private static void waitUntil(long deadlineNs) {
		long remaining;
		while ((remaining = deadlineNs - System.nanoTime()) > 0L) {
			if (remaining > SPIN_NS) {
				LockSupport.parkNanos(remaining - SPIN_NS);
			} else {
				Thread.onSpinWait();
			}
		}
	}

	/**
	 * Mouse movement since the last call, read from SDL's own relative-motion counter. Minecraft reads motion from
	 * the event queue instead, so this neither consumes nor reorders its input.
	 */
	private static void readMouseDelta(float[] out) {
		SDLEvents.SDL_PumpEvents();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			FloatBuffer dx = stack.mallocFloat(1);
			FloatBuffer dy = stack.mallocFloat(1);
			SDLMouse.SDL_GetRelativeMouseState(dx, dy);
			if (out != null) {
				out[0] = dx.get(0);
				out[1] = dy.get(0);
			}
		}
	}

	/** Camera rotation the next real frame will use, from mouse movement since the captured frame (mirrors MouseHandler.turnPlayer). */
	private void predictView(Minecraft minecraft, Matrix4f dest) {
		if (!capturedFirstPerson || minecraft.player == null) {
			dest.set(capturedView);
			return;
		}
		float[] delta = new float[2];
		readMouseDelta(delta);
		double ss = minecraft.options.sensitivity().get() * 0.6 + 0.2;
		double sensitivity = ss * ss * ss;
		if (!minecraft.player.isScoping()) {
			sensitivity *= 8.0;
		}
		double xo = delta[0] * sensitivity;
		double yo = delta[1] * sensitivity;
		if (minecraft.options.invertMouseX().get()) {
			xo = -xo;
		}
		if (minecraft.options.invertMouseY().get()) {
			yo = -yo;
		}
		// Entity.turn: 0.15 degrees per unit, pitch clamped to straight up/down.
		float yRot = capturedYRot + (float) xo * 0.15F;
		float xRot = Mth.clamp(capturedXRot + (float) yo * 0.15F, -90.0F, 90.0F);
		predictedYRot = yRot;
		predictedNs = System.nanoTime();
		hasPrediction = true;
		Reprojection.viewRotation(yRot, xRot, dest);
	}

	private void drawGenerated(Minecraft minecraft) {
		predictView(minecraft, newView);
		// Position: keep moving at the last real frames' velocity. Depth in the shader turns this into correct parallax.
		long now = System.nanoTime();
		double seconds = (now - capturedNs) / 1.0E9;
		predictedX = capturedX + velocityX * seconds;
		predictedY = capturedY + velocityY * seconds;
		predictedZ = capturedZ + velocityZ * seconds;
		movePredictedNs = now;
		hasMovePrediction = true;
		Reprojection.oldToNew(
			capturedProjection,
			capturedView,
			capturedProjection,
			newView,
			(float) (capturedX - predictedX),
			(float) (capturedY - predictedY),
			(float) (capturedZ - predictedZ),
			oldToNew
		);
		newToOld.set(oldToNew).invert();

		ByteBuffer data = MemoryUtil.memAlloc(REPROJECT_UBO_SIZE);
		try {
			// get() flips the buffer; without it writeToBuffer uploads 0 bytes and the shader reads garbage.
			ByteBuffer uniforms = Std140Builder.intoBuffer(data).putMat4f(oldToNew).putMat4f(newToOld).get();
			CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
			encoder.writeToBuffer(reprojectUbo.slice(), uniforms);

			GpuSampler linear = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
			GpuSampler nearest = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
			try (RenderPass pass = encoder.createRenderPass(
				() -> "FrameWarp reproject", generatedTarget.getColorTextureView(), Optional.empty(), null, OptionalDouble.empty()
			)) {
				pass.setPipeline(RenderSystem.getCompiledPipeline(REPROJECT));
				pass.setUniform(WORLD_COLOR, wideTarget.getColorTextureView(), linear);
				pass.setUniform(WORLD_DEPTH, wideTarget.getDepthTextureView(), nearest);
				pass.setUniform(OVERLAY, overlayTarget.getColorTextureView(), nearest);
				pass.setUniform(REPROJECT_UBO, reprojectUbo);
				pass.setUniform(CROP_UBO, cropUbo);
				pass.draw(3, 1, 0, 0);
			}
		} finally {
			MemoryUtil.memFree(data);
		}
	}

	/** Debug: save the next generated frame and the layers it was built from. */
	public void requestDump() {
		dumpRequested = true;
	}

	private void dumpTargets(Minecraft minecraft) {
		Path dir = minecraft.gameDirectory.toPath().resolve("framewarp-debug");
		LOGGER.info("dump: captured yRot={} xRot={} oldToNew={}", capturedYRot, capturedXRot, oldToNew);
		save(wideTarget, dir.resolve("1-world.png"));
		save(overlayTarget, dir.resolve("2-overlay.png"));
		save(generatedTarget, dir.resolve("3-generated.png"));
	}

	private static void save(RenderTarget target, Path file) {
		Screenshot.takeScreenshot(target, image -> {
			try (image) {
				Files.createDirectories(file.getParent());
				image.writeToFile(file);
				LOGGER.info("dump: wrote {}", file);
			} catch (IOException e) {
				LOGGER.warn("dump: could not write {}", file, e);
			}
		});
	}

	private void ensureTargets(int width, int height) {
		if (wideTarget != null && width == screenWidth && height == screenHeight) {
			return;
		}
		int marginX = Math.round(width * OVERSCAN);
		int marginY = Math.round(height * OVERSCAN);
		int wideWidth = width + 2 * marginX;
		int wideHeight = height + 2 * marginY;
		if (wideTarget == null) {
			wideTarget = new TextureTarget("FrameWarp world", wideWidth, wideHeight, GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
			overlayTarget = new TextureTarget("FrameWarp overlay", width, height, GpuFormat.RGBA8_UNORM, null);
			generatedTarget = new TextureTarget("FrameWarp generated", width, height, GpuFormat.RGBA8_UNORM, null);
			reprojectUbo = RenderSystem.getDevice()
				.createBuffer(() -> "FrameWarp reproject", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, REPROJECT_UBO_SIZE);
			cropUbo = RenderSystem.getDevice().createBuffer(() -> "FrameWarp crop", GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, CROP_UBO_SIZE);
		} else {
			wideTarget.resize(wideWidth, wideHeight);
			overlayTarget.resize(width, height);
			generatedTarget.resize(width, height);
		}
		screenWidth = width;
		screenHeight = height;
		cropScaleX = (float) width / wideWidth;
		cropScaleY = (float) height / wideHeight;

		// Screen uv -> wide uv: uv * scale + offset. Integer margins keep screen pixels on wide texel centers (no blur).
		try (MemoryStack stack = MemoryStack.stackPush()) {
			ByteBuffer crop = Std140Builder.onStack(stack, CROP_UBO_SIZE)
				.putVec4(cropScaleX, cropScaleY, (float) marginX / wideWidth, (float) marginY / wideHeight)
				.get();
			RenderSystem.getDevice().createCommandEncoder().writeToBuffer(cropUbo.slice(), crop);
		}
	}

	/** Velocity between the previous real frame and this one. Zero after a gap (skipped frames, menus) or a teleport. */
	private void updateVelocity(double x, double y, double z, long now) {
		double seconds = (now - capturedNs) / 1.0E9;
		if (!hasCapturedPosition || seconds <= 0.0 || seconds > 0.1) {
			velocityX = velocityY = velocityZ = 0.0;
			return;
		}
		velocityX = (x - capturedX) / seconds;
		velocityY = (y - capturedY) / seconds;
		velocityZ = (z - capturedZ) / seconds;
		// Faster than elytra-with-rockets means a teleport or respawn, not movement.
		if (velocityX * velocityX + velocityY * velocityY + velocityZ * velocityZ > 100.0 * 100.0) {
			velocityX = velocityY = velocityZ = 0.0;
		}
	}

	/** Same check as the turn ratio, for camera movement: predicted displacement projected on the actual one. */
	private void recordMovePrediction(double x, double y, double z, long now) {
		if (!hasMovePrediction) {
			return;
		}
		hasMovePrediction = false;
		double ax = x - capturedX;
		double ay = y - capturedY;
		double az = z - capturedZ;
		double actualSq = ax * ax + ay * ay + az * az;
		long frameNs = now - capturedNs;
		// Ignore near-still frames (under 0.02 blocks), where rounding makes the ratio meaningless.
		if (actualSq < 0.02 * 0.02 || frameNs <= 0L) {
			return;
		}
		double dot = (predictedX - capturedX) * ax + (predictedY - capturedY) * ay + (predictedZ - capturedZ) * az;
		moveRatioSum += dot / actualSq;
		moveTimeRatioSum += (double) (movePredictedNs - capturedNs) / frameNs;
		moveSamples++;
	}

	/**
	 * Compares the generated frame's predicted yaw change with the next real frame's actual yaw change.
	 * The prediction covers only part of the frame, so a correct prediction gives a ratio near the time ratio.
	 */
	private void recordPrediction(float actualYRot, long now) {
		if (!hasPrediction) {
			return;
		}
		hasPrediction = false;
		float actual = actualYRot - capturedYRot;
		float predicted = predictedYRot - capturedYRot;
		long frameNs = now - capturedNs;
		// Ignore near-still frames, where tiny jitter makes the ratio meaningless.
		if (Math.abs(actual) < 0.5F || frameNs <= 0L) {
			return;
		}
		predictionRatioSum += predicted / actual;
		timeRatioSum += (double) (predictedNs - capturedNs) / frameNs;
		predictionSamples++;
	}

	/** Shown under the vanilla FPS line in F3. */
	public String debugLine() {
		if (!enabled()) {
			return "FrameWarp: off";
		}
		return String.format(
			java.util.Locale.ROOT, "FrameWarp: %d real + %d generated = %d fps (%s)",
			realFps, generatedFps, realFps + generatedFps, FrameWarpFabric.config().mode.name().toLowerCase(java.util.Locale.ROOT)
		);
	}

	private void updateLiveCounters(long now) {
		if (liveWindowStart == 0L) {
			liveWindowStart = now;
			return;
		}
		long elapsed = now - liveWindowStart;
		if (elapsed >= 1_000_000_000L) {
			realFps = (int) Math.round(liveReal * 1.0E9 / elapsed);
			generatedFps = (int) Math.round(liveGenerated * 1.0E9 / elapsed);
			liveWindowStart = now;
			liveReal = 0;
			liveGenerated = 0;
		}
	}

	private void logStats() {
		long now = System.nanoTime();
		liveReal++;
		updateLiveCounters(now);
		if (statsWindowStart == 0L) {
			statsWindowStart = now;
			return;
		}
		double seconds = (now - statsWindowStart) / 1.0E9;
		if (seconds >= 5.0) {
			LOGGER.info(
				"real {} fps, generated {} fps, shown {} fps, skipped {} (no time before next frame)",
				Math.round(realFrames / seconds),
				Math.round(generatedFrames / seconds),
				Math.round((realFrames + generatedFrames) / seconds),
				skippedFrames
			);
			if (predictionSamples > 0) {
				LOGGER.info(
					"prediction: turn ratio {} vs time ratio {} over {} turning frames (equal = prediction matches the game)",
					String.format(java.util.Locale.ROOT, "%.2f", predictionRatioSum / predictionSamples),
					String.format(java.util.Locale.ROOT, "%.2f", timeRatioSum / predictionSamples),
					predictionSamples
				);
			}
			if (moveSamples > 0) {
				LOGGER.info(
					"prediction: move ratio {} vs time ratio {} over {} moving frames (equal = prediction matches the game)",
					String.format(java.util.Locale.ROOT, "%.2f", moveRatioSum / moveSamples),
					String.format(java.util.Locale.ROOT, "%.2f", moveTimeRatioSum / moveSamples),
					moveSamples
				);
			}
			predictionRatioSum = 0.0;
			timeRatioSum = 0.0;
			predictionSamples = 0;
			moveRatioSum = 0.0;
			moveTimeRatioSum = 0.0;
			moveSamples = 0;
			statsWindowStart = now;
			realFrames = 0;
			generatedFrames = 0;
			skippedFrames = 0;
		}
	}
}
