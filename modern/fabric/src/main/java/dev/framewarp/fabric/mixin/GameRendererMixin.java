package dev.framewarp.fabric.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.framewarp.fabric.render.FrameWarpRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.GameRenderState;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Shadow
	@Final
	private RenderTarget mainRenderTarget;

	@Shadow
	@Final
	private GameRenderState gameRenderState;

	@Shadow
	private boolean hasWorldScreenshot;

	@Inject(method = "render", at = @At("HEAD"))
	private void framewarp$beginFrame(CallbackInfo ci) {
		// Mirrors tryTakeScreenshotIfNeeded(): the world icon is grabbed from the main target right after renderLevel().
		boolean worldScreenshotPending = !this.hasWorldScreenshot && this.minecraft.isLocalServer();
		FrameWarpRenderer.INSTANCE.beginRealFrame(
			this.minecraft,
			this.gameRenderState.shouldRenderLevel,
			worldScreenshotPending,
			!this.gameRenderState.requestedPostEffects.isEmpty()
		);
	}

	@Inject(
		method = "renderLevel",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;setProjectionMatrix")
	)
	private void framewarp$widenProjection(CallbackInfo ci, @Local(ordinal = 0) Matrix4f projectionMatrix) {
		FrameWarpRenderer.INSTANCE.widenProjection(this.mainRenderTarget, projectionMatrix);
	}

	@Inject(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;render"))
	private void framewarp$beginWorldPass(CallbackInfo ci) {
		FrameWarpRenderer.INSTANCE.beginWorldPass();
	}

	@Inject(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;render3dHud"))
	private void framewarp$captureWorld(CallbackInfo ci, @Local(ordinal = 0) Matrix4f projectionMatrix) {
		FrameWarpRenderer.INSTANCE.captureWorld(
			this.mainRenderTarget, this.gameRenderState.levelRenderState.cameraRenderState, projectionMatrix
		);
	}

	/** During the world pass, everything that asks for the main target (level renderer, its frame graph) gets the wide one. */
	@Inject(method = "mainRenderTarget", at = @At("HEAD"), cancellable = true)
	private void framewarp$wideTargetDuringWorldPass(CallbackInfoReturnable<RenderTarget> cir) {
		RenderTarget wide = FrameWarpRenderer.INSTANCE.worldPassTarget();
		if (wide != null) {
			cir.setReturnValue(wide);
		}
	}

	@Inject(method = "render", at = @At("TAIL"))
	private void framewarp$endFrame(CallbackInfo ci) {
		FrameWarpRenderer.INSTANCE.endRealFrame(this.mainRenderTarget);
	}
}
