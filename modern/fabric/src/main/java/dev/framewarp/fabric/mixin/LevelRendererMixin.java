package dev.framewarp.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.framewarp.fabric.render.FrameWarpRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
	@Shadow
	@Final
	private GameRenderer gameRenderer;

	/** With overscan, the outline texture covers the wide view; crop it like the world instead of stretching it over the screen. */
	@WrapOperation(
		method = "blitEntityOutline",
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/pipeline/RenderTarget;blitAndBlendToTexture")
	)
	private void framewarp$cropOutline(RenderTarget outline, GpuTextureView output, GpuTextureView outputDepth, Operation<Void> original) {
		if (!FrameWarpRenderer.INSTANCE.blitEntityOutline(outline, this.gameRenderer.mainRenderTarget())) {
			original.call(outline, output, outputDepth);
		}
	}
}
