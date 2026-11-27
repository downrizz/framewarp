package dev.framewarp.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/** Settings shared by every loader and version. Stored as a plain .properties file. */
public final class FrameWarpConfig {
	public static final int MIN_MULTIPLIER = 2;
	public static final int MAX_MULTIPLIER = 4;

	public FrameGenMode mode = FrameGenMode.OFF;
	public int multiplier = 2;

	public static FrameWarpConfig load(Path file) {
		FrameWarpConfig config = new FrameWarpConfig();
		if (!Files.isRegularFile(file)) {
			return config;
		}
		Properties props = new Properties();
		try (InputStream in = Files.newInputStream(file)) {
			props.load(in);
		} catch (IOException e) {
			return config;
		}
		config.mode = parseMode(props.getProperty("mode"), config.mode);
		config.multiplier = clamp(parseInt(props.getProperty("multiplier"), config.multiplier), MIN_MULTIPLIER, MAX_MULTIPLIER);
		return config;
	}

	public void save(Path file) throws IOException {
		Properties props = new Properties();
		props.setProperty("mode", mode.name().toLowerCase(Locale.ROOT));
		props.setProperty("multiplier", Integer.toString(multiplier));
		Files.createDirectories(file.getParent());
		try (OutputStream out = Files.newOutputStream(file)) {
			props.store(out, "FrameWarp settings");
		}
	}

	private static FrameGenMode parseMode(String value, FrameGenMode fallback) {
		if (value == null) {
			return fallback;
		}
		try {
			return FrameGenMode.valueOf(value.trim().toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException e) {
			return fallback;
		}
	}

	private static int parseInt(String value, int fallback) {
		if (value == null) {
			return fallback;
		}
		try {
			return Integer.parseInt(value.trim());
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	private static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}
}
