#version 330
#extension GL_ARB_separate_shader_objects : require

// Extrapolated frame: warp the captured (overscanned) world to the newest camera, then put the overlay (hand, HUD) back on top.
// All reprojection math runs in the wide image's uv/clip space; only the overlay uses screen uv.

uniform sampler2D WorldColorSampler;
uniform sampler2D WorldDepthSampler;
uniform sampler2D OverlaySampler;

layout(std140) uniform Reproject {
    mat4 OldToNew;
    mat4 NewToOld;
};

layout(std140) uniform Crop {
    // xy: screen size / wide size, zw: margin / wide size. Screen uv -> wide uv = uv * xy + zw.
    vec4 CropScaleOffset;
};

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

vec2 project(mat4 m, vec2 uv, float depth) {
    vec4 clip = m * vec4(uv * 2.0 - 1.0, depth, 1.0);
    // Behind the camera: keep the pixel where it is instead of exploding to infinity.
    if (clip.w <= 1e-6) {
        return uv;
    }
    return clip.xy / clip.w * 0.5 + 0.5;
}

void main() {
    vec2 target = texCoord * CropScaleOffset.xy + CropScaleOffset.zw;

    // Gather: find the source pixel that lands on this output pixel.
    // First guess assumes the depth here did not change, then fixed-point refinement corrects for parallax.
    vec2 src = project(NewToOld, target, texture(WorldDepthSampler, target).r);
    for (int i = 0; i < 3; i++) {
        vec2 landed = project(OldToNew, src, texture(WorldDepthSampler, src).r);
        src += target - landed;
    }
    // Only turns faster than the overscan margin run off the wide image; those still stretch its edge.
    src = clamp(src, vec2(0.0), vec2(1.0));

    vec3 world = texture(WorldColorSampler, src).rgb;
    vec4 overlay = texture(OverlaySampler, texCoord);
    // Overlay was drawn over transparent black with straight-alpha blending, so its color is already premultiplied.
    fragColor = vec4(overlay.rgb + world * (1.0 - overlay.a), 1.0);
}
