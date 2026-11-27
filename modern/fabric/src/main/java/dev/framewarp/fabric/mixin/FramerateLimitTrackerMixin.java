package dev.framewarp.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.platform.FramerateLimitTracker;
import dev.framewarp.fabric.render.FrameWarpRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** With frame gen on, cap real FPS so real + generated frames match the monitor's refresh rate. */
@Mixin(FramerateLimitTracker.class)
abstract class FramerateLimitTrackerMixin {
	@ModifyReturnValue(method = "getFramerateLimit", at = @At("RETURN"))
	private int framewarp$capForFrameGen(int limit) {
		return FrameWarpRenderer.INSTANCE.capFramerateLimit(limit);
	}
}
