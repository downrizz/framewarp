# FrameWarp plan

Frame generation (extrapolation / interpolation / hybrid, 2x-4x) and upscaling (FSR 1, temporal, FSR 3.1, DLSS) for Minecraft.

## Targets (Option B)

| Version | Loaders | Render backend |
|---|---|---|
| 1.8.9 | Ornithe Gen2, Legacy Fabric, Forge | gl2 (LWJGL 2, `Display.update()`) |
| 1.12.2 | Ornithe Gen2, Legacy Fabric, Forge | gl2 |
| 1.16.5 | Forge, Fabric | gl2 rendering, GLFW swap |
| 1.18.2 | Forge, Fabric | gl3 (core profile) |
| 1.19.2 | Forge, Fabric | gl3 |
| 1.20.1 | Forge, Fabric, NeoForge | gl3 |
| 1.21.1 | Forge, Fabric, NeoForge | gl3 |
| 1.21.11 | Fabric, NeoForge | gl3 (Blaze3D GpuDevice) |
| 26.x | Fabric, NeoForge | renderpearl (GL + Vulkan) |

Range jars are allowed where hooks stay stable. Add versions only on demand.

## User-facing settings

- Frame gen: Off / Extrapolate / Interpolate / Hybrid; multiplier 2x / 3x / 4x.
- Upscaling: Native AA / Quality 1.5x / Balanced 1.7x / Performance 2x / Ultra Performance 3x, plus a custom render-scale slider.
- No frame-gen quality presets. Frame gen auto-drops to half-resolution flow when its GPU pass is too slow.
- HUD and GUI always render at native resolution.

## Layout

```
core/           shaders, FG + upscale math, config model (Java 8, no Minecraft imports)
modern/fabric/  Fabric 26.x (first target)
```

Planned: `render-gl2/`, `render-gl3/`, `legacy/{common,ornithe,legacyfabric,forge}/`, `modern/{neoforge,forge}/`, Stonecutter for modern versions.

## Verified facts: Minecraft 26.3 (decompiled 2026-11-27)

- Window is SDL, not GLFW (`com.mojang.blaze3d.platform.SDLEventHandler`, `SdlDebug`).
- Rendering goes through `com.mojang.renderpearl`: a backend-neutral API (`api/`) with `backend/opengl` and `backend/vulkan` implementations. 26.3 already ships the Vulkan backend (option `options.graphicsApi`, enum `PreferredGraphicsApi`).
  - Drawing through `renderpearl.api` (RenderPipeline, RenderPass, CommandEncoder) works on both backends with one code path.
  - Shaders are GLSL compiled to SPIR-V by `renderpearl.frontend.shaders.GlslCompiler`.
- Present path: `Minecraft.renderFrame(boolean)`.
  1. `windowSurface.acquireNextTexture()`
  2. `gameRenderer.render()`
  3. `windowSurface.blitFromTexture(encoder, mainRenderTarget().getColorTextureView())`
  4. `createCommandEncoder().submit()`
  5. `windowSurface.present()`
  6. frame limiter (`FramerateLimiter.limitDisplayFPS`)
  - `GpuSurface` exposes `acquireNextTexture` / `blitFromTexture` / `present`, so generated frames can be presented by repeating acquire + blit + present.
- `GameRenderer.render()`:
  1. clear color + depth (depth cleared to `0.0`, which means **reverse-Z**)
  2. `renderLevel()` (projection from `cameraState.projectionMatrix` + bob/hurt/nausea)
  3. `applyPostEffects()`
  4. clear depth
  5. `guiRenderer.render()` into the same `mainRenderTarget`
  - World-only color and depth must be captured after `applyPostEffects()` and before the GUI, because the GUI draws into the same target.
  - The hand is drawn by `render3dHud` inside `renderLevel()`, after `levelRenderer.render(...)`.

## Toolchain

- 26.x: JDK 25, Gradle 9.8.2, `net.fabricmc.fabric-loom` 1.19.6 (non-remapping), loader 0.20.1, Fabric API 0.167.0+26.3.
- `core` compiles to Java 8 bytecode so legacy builds can share it.

## Build order

1. Fabric 26.3: extrapolation + FSR 1 through renderpearl (GL + Vulkan).
2. NeoForge 26.x.
3. FSR 3.1 / DLSS / Reflex on the Vulkan backend.
4. Backports: 1.21.11, 1.21.1, 1.20.1, 1.19.2, 1.18.2, 1.16.5.
5. Legacy: 1.8.9 and 1.12.2 (Ornithe, Legacy Fabric, Forge).

## Open questions

- Ornithe and Legacy Fabric Gradle plugin versions.
- Forge builds for 26.2 / 26.3.
- DLSS / Streamline license terms.
- Iris support for the Vulkan backend.
- What sets FrameWarp apart from Purescale.
