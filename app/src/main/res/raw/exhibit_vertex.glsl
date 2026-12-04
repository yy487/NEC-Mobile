uniform mat4 pv;
uniform vec4 pose, hinges;
uniform vec2 keyPose;
attribute vec3 pos, norm, col;
attribute vec2 tex;
attribute float part, mat;
varying vec3 p, n, c;
varying vec2 t;
varying float id, m;

void main() {
    p = pos; n = norm; c = col; t = tex; id = part; m = mat;
    // Part IDs and transforms also drive ray picking in MuseumMesh.
    if (part == 12.0 || part == 13.0)
        p.z += part == 12.0 ? pose.x : pose.y;
    if (part == 22.0 || part == 23.0) {
        float angle = 1.26 * (part == 22.0 ? pose.x : pose.y);
        vec2 hinge = part == 22.0 ? hinges.xy : hinges.zw;
        mat2 rotation = mat2(cos(angle), sin(angle), -sin(angle), cos(angle));
        p.xy = hinge + rotation * (p.xy - hinge);
        n.xy = rotation * n.xy;
    }
    if (part == 11.0) p.z -= 0.025 * (1.0 - pose.z);
    if (part >= 100.0 && part == keyPose.x) p.y -= keyPose.y;
    gl_Position = pv * vec4(p, 1.0);
    // Keep silkscreen lettering legible on 16-bit depth buffers.
    if (mat == 1.0) gl_Position.z -= 0.000025 * gl_Position.w;
}
