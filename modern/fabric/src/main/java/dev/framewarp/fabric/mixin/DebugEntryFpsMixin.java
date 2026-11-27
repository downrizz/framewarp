package dev.framewarp.fabric.mixin;

import dev.framewarp.fabric.render.FrameWarpRenderer;
import net.minecraft.client.gui.components.debug.DebugEntryFps;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Adds FrameWarp's real/generated FPS right under the vanilla F3 FPS line. */
@Mixin(DebugEntryFps.class)
abstract class DebugEntryFpsMixin {
	@Inject(method = "display", at = @At("TAIL"))
	private void framewarp$addFrameGenLine(
		DebugScreenDisplayer displayer, Level serverOrClientLevel, LevelChunk clientChunk, LevelChunk serverChunk, CallbackInfo ci
	) {
		displayer.addPriorityLine(FrameWarpRenderer.INSTANCE.debugLine());
	}
}
