package dev.framewarp.fabric.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.framewarp.fabric.render.FrameWarpRenderer;
import net.minecraft.client.renderer.SkyRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The sky keeps its own reference to the main target from startup, so point it at the wide target during the world pass. */
@Mixin(SkyRenderer.class)
abstract class SkyRendererMixin {
	@ModifyExpressionValue(
		method = "render",
		at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/SkyRenderer;renderTarget:Lcom/mojang/blaze3d/pipeline/RenderTarget;")
	)
	private RenderTarget framewarp$wideTargetDuringWorldPass(RenderTarget original) {
		RenderTarget wide = FrameWarpRenderer.INSTANCE.worldPassTarget();
		return wide != null ? wide : original;
	}
}
