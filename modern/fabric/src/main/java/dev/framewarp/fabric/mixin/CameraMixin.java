package dev.framewarp.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.framewarp.core.FrameGenMode;
import dev.framewarp.fabric.FrameWarpFabric;
import dev.framewarp.fabric.render.FrameWarpRenderer;
import net.minecraft.client.Camera;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Widen the culling frustum to match the overscan margin, or chunks in the margin would be culled and show as empty sky. */
@Mixin(Camera.class)
abstract class CameraMixin {
	@ModifyReturnValue(method = "createProjectionMatrixForCulling", at = @At("RETURN"))
	private Matrix4f framewarp$widenCulling(Matrix4f projection) {
		if (FrameWarpFabric.config().mode == FrameGenMode.OFF) {
			return projection;
		}
		// Small extra margin so rounding of the wide target size never culls its outermost pixels.
		float scale = 1.0F / (1.0F + 2.0F * (FrameWarpRenderer.OVERSCAN + 0.01F));
		return projection.scaleLocal(scale, scale, 1.0F);
	}
}
