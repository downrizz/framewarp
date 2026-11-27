package dev.framewarp.fabric.mixin;

import net.minecraft.client.FramerateLimiter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(FramerateLimiter.class)
public interface FramerateLimiterAccessor {
	@Accessor("lastFrameTime")
	static long framewarp$getLastFrameTime() {
		throw new AssertionError();
	}
}
