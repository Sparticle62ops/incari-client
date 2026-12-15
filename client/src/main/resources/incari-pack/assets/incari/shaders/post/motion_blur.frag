#version 330
#extension GL_ARB_separate_shader_objects : require

// Incari's motion blur (the Motion Blur module): each pixel is smeared along the way it moved on
// screen since the last frame. Where it was is found from its depth: the pixel is taken back to
// the world with this frame's camera and forward to the screen with the last frame's
// (Reprojection holds both), so turning and moving blur, and the world itself never ghosts. The
// player seen from behind moves with the camera, so stays put on screen: its box isn't smeared.

uniform sampler2D InSampler;
uniform sampler2D DepthSampler;

layout(std140) uniform MotionBlurInfo {
    // This frame's normalized device coordinates to the last frame's clip space.
    mat4 Reprojection;
    // This frame's normalized device coordinates to camera-relative world space.
    mat4 InverseViewProjection;
    // x, y: depth texture value to device z (scale, offset). z: how much of the movement to
    // smear. w: the longest smear, in screen widths.
    vec4 BlurParams;
    // The camera's own entity (and what it rides), camera-relative: never smeared. w: 1 if
    // there's one to keep, 0 if not (first person).
    vec4 KeepMin;
    vec4 KeepMax;
};

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

const int SAMPLES = 8;

void main() {
    float depth = texture(DepthSampler, texCoord).r;
    vec4 here = vec4(texCoord * 2.0 - 1.0, depth * BlurParams.x + BlurParams.y, 1.0);
    vec4 before = Reprojection * here;
    vec2 velocity = vec2(0.0);
    bool kept = false;
    if (KeepMin.w > 0.5) {
        vec4 world = InverseViewProjection * here;
        vec3 at = world.xyz / world.w;
        kept = all(greaterThanEqual(at, KeepMin.xyz)) && all(lessThanEqual(at, KeepMax.xyz));
    }
    if (!kept && abs(before.w) > 1.0e-6) {
        vec2 then = before.xy / before.w * 0.5 + 0.5;
        velocity = (texCoord - then) * BlurParams.z;
    }
    float length2 = dot(velocity, velocity);
    float longest = BlurParams.w;
    if (length2 > longest * longest) {
        velocity *= longest / sqrt(length2);
    }

    vec3 color = vec3(0.0);
    for (int i = 0; i < SAMPLES; i++) {
        float t = float(i) / float(SAMPLES - 1) - 0.5;
        color += texture(InSampler, texCoord + velocity * t).rgb;
    }
    fragColor = vec4(color / float(SAMPLES), 1.0);
}
