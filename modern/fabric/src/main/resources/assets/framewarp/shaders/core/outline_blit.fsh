#version 330
#extension GL_ARB_separate_shader_objects : require

// Glowing-entity outlines were drawn with the overscan projection, so their texture covers the wide view.
// Sample it through the same crop as the world so outlines line up with the screen.

uniform sampler2D InSampler;

layout(std140) uniform Crop {
    // xy: screen size / wide size, zw: margin / wide size. Screen uv -> wide uv = uv * xy + zw.
    vec4 CropScaleOffset;
};

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

void main() {
    fragColor = texture(InSampler, texCoord * CropScaleOffset.xy + CropScaleOffset.zw);
}
