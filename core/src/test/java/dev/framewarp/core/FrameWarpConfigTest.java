package dev.framewarp.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FrameWarpConfigTest {
	@TempDir
	Path dir;

	@Test
	void roundTrips() throws Exception {
		Path file = dir.resolve("framewarp.properties");
		FrameWarpConfig config = new FrameWarpConfig();
		config.mode = FrameGenMode.HYBRID;
		config.multiplier = 3;
		config.save(file);

		FrameWarpConfig loaded = FrameWarpConfig.load(file);
		assertEquals(FrameGenMode.HYBRID, loaded.mode);
		assertEquals(3, loaded.multiplier);
	}

	@Test
	void badValuesFallBackToDefaults() throws Exception {
		Path file = dir.resolve("framewarp.properties");
		Files.write(file, "mode=warp9\nmultiplier=99\n".getBytes("UTF-8"));

		FrameWarpConfig loaded = FrameWarpConfig.load(file);
		assertEquals(FrameGenMode.OFF, loaded.mode);
		assertEquals(FrameWarpConfig.MAX_MULTIPLIER, loaded.multiplier);
	}

	@Test
	void missingFileGivesDefaults() {
		FrameWarpConfig loaded = FrameWarpConfig.load(dir.resolve("nope.properties"));
		assertEquals(FrameGenMode.OFF, loaded.mode);
		assertEquals(2, loaded.multiplier);
	}
}
