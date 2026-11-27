package dev.framewarp.fabric;

import com.mojang.blaze3d.platform.InputConstants;
import dev.framewarp.core.FrameGenMode;
import dev.framewarp.core.FrameWarpConfig;
import dev.framewarp.fabric.render.FrameWarpRenderer;
import java.io.IOException;
import java.nio.file.Path;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class FrameWarpFabric implements ClientModInitializer {
	private static final Logger LOGGER = LoggerFactory.getLogger("FrameWarp");
	private static FrameWarpConfig config = new FrameWarpConfig();
	private static Path configFile;

	public static FrameWarpConfig config() {
		return config;
	}

	@Override
	public void onInitializeClient() {
		configFile = FabricLoader.getInstance().getConfigDir().resolve("framewarp.properties");
		config = FrameWarpConfig.load(configFile);

		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("framewarp", "framewarp"));
		KeyMapping toggle = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.framewarp.toggle", InputConstants.KEY_F8, category));
		KeyMapping dump = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.framewarp.dump", InputConstants.KEY_F9, category));
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (toggle.consumeClick()) {
				toggleFrameGen(client);
			}
			while (dump.consumeClick()) {
				FrameWarpRenderer.INSTANCE.requestDump();
				if (client.player != null) {
					client.player.sendOverlayMessage(Component.literal("FrameWarp: saving debug frames"));
				}
			}
		});
	}

	private static void toggleFrameGen(Minecraft client) {
		// shortcut: only Off/Extrapolate exist so far, so the key flips between them; cycle all modes once interpolation lands.
		config.mode = config.mode == FrameGenMode.OFF ? FrameGenMode.EXTRAPOLATE : FrameGenMode.OFF;
		try {
			config.save(configFile);
		} catch (IOException e) {
			LOGGER.warn("Could not save {}", configFile, e);
		}
		if (client.player != null) {
			client.player.sendOverlayMessage(Component.translatable("framewarp.mode." + config.mode.name().toLowerCase(java.util.Locale.ROOT)));
		}
	}
}
