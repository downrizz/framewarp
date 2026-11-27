package dev.framewarp.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.device.GpuSurface;
import dev.framewarp.fabric.render.FrameWarpRenderer;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@Shadow
	@Final
	private GpuSurface windowSurface;

	@Shadow
	private boolean surfaceIsInvalid;

	@Shadow
	private boolean windowSurfaceNeedsReconfiguring;

	/** The limiter's wait is the gap between real frames: present the generated frame in the middle of it. */
	@WrapOperation(
		method = "renderFrame",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/FramerateLimiter;limitDisplayFPS(I)V")
	)
	private void framewarp$presentBetweenFrames(int framerateLimit, Operation<Void> original) {
		long nextRealFrame = FramerateLimiterAccessor.framewarp$getLastFrameTime() + 1_000_000_000L / framerateLimit;
		if (!FrameWarpRenderer.INSTANCE.presentBetweenFrames((Minecraft) (Object) this, this.windowSurface, nextRealFrame, framerateLimit)) {
			// Same recovery vanilla uses when acquire fails.
			this.surfaceIsInvalid = true;
			this.windowSurfaceNeedsReconfiguring = true;
		}
		original.call(framerateLimit);
	}

	@Inject(method = "renderFrame", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;render()V"))
	private void framewarp$checkFrameLimit(boolean advanceGameTime, CallbackInfo ci) {
		// shortcut: frame gen only runs inside the vanilla limiter; auto-cap to half the refresh rate once that exists.
		if (((Minecraft) (Object) this).options.framerateLimit().get() >= 260) {
			FrameWarpRenderer.INSTANCE.warnNoFrameLimit();
		}
	}
}
