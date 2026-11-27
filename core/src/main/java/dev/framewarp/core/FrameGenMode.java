package dev.framewarp.core;

public enum FrameGenMode {
	OFF,
	/** Warp the last real frame to the newest camera. Adds no latency. */
	EXTRAPOLATE,
	/** Blend between the last two real frames. Smoother, about one frame of added latency. */
	INTERPOLATE,
	/** Interpolate, then re-warp to the newest camera. */
	HYBRID;

	public FrameGenMode next() {
		FrameGenMode[] all = values();
		return all[(ordinal() + 1) % all.length];
	}
}
