#version 330
#extension GL_ARB_separate_shader_objects : require

// Real frame: crop the overscanned world back to the screen, then put the overlay (hand, HUD) on top.

uniform sampler2D WorldColorSampler;
uniform sampler2D OverlaySampler;

layout(std140) uniform Crop {
    // xy: screen size / wide size, zw: margin / wide size. Screen uv -> wide uv = uv * xy + zw.
    vec4 CropScaleOffset;
};

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

void main() {
    vec3 world = texture(WorldColorSampler, texCoord * CropScaleOffset.xy + CropScaleOffset.zw).rgb;
    vec4 overlay = texture(OverlaySampler, texCoord);
    fragColor = vec4(overlay.rgb + world * (1.0 - overlay.a), 1.0);
}
