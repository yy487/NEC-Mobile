#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform vec3 eye;
uniform float focus;
uniform vec4 pose;
uniform vec3 screenMode;
uniform sampler2D letters, scene, consoleText;
varying vec3 p, n, c;
varying vec2 t;
varying float id, m;

float component() {
    if (id >= 100.0) return 5.0;
    if (id == 44.0) return 4.0;
    if (id == 41.0 || id == 11.0) return 1.0;
    if (id == 12.0 || id == 22.0 || id == 32.0) return 2.0;
    if (id == 13.0 || id == 23.0 || id == 33.0) return 3.0;
    return id;
}

vec3 tabletop() {
    vec2 body = max(abs(p.xz - vec2(0.0, -0.04)) - vec2(1.45, 1.0), 0.0);
    vec2 keys = max(abs(p.xz - vec2(-0.08, 2.02)) - vec2(1.49, 0.44), 0.0);
    float shadow = max(0.66 * exp(-3.5 * length(body)), screenMode.z * 0.64 * exp(-7.0 * length(keys)));
    float light = exp(-0.065 * dot(p.xz, p.xz));
    return mix(vec3(0.085, 0.119, 0.144), vec3(0.31, 0.355, 0.365), light) * (1.0 - shadow);
}

vec3 picture(vec3 V, vec3 N) {
    vec2 q = abs(t - 0.5);
    float border = 1.0 - smoothstep(0.475, 0.502, length(max(q - vec2(0.412, 0.38), 0.0)) + 0.38);
    float scan = 0.965 + 0.035 * cos(t.y * 950.0);
    float on = pose.z * pose.w;
    vec3 image = texture2D(scene, t).rgb * (0.88 - 0.39 * screenMode.x) * scan;
    vec3 rgb = mix(vec3(0.04, 0.057, 0.063), image + vec3(0.033, 0.066, 0.063), border * on);
    if (screenMode.y > 0.5 && t.y > 0.73 && t.y < 0.94 && t.x > 0.05 && t.x < 0.95 && on > 0.5) {
        float ch = texture2D(consoleText, vec2((t.x - 0.05) / 0.90, (t.y - 0.73) / 0.21)).a;
        rgb = mix(rgb * 0.49, vec3(0.71, 0.97, 0.82), ch);
    }
    float sheen = pow(max(dot(reflect(-V, N), normalize(vec3(-0.58, 0.65, 0.69))), 0.0), 6.0);
    return rgb + vec3(0.18, 0.21, 0.22) * sheen;
}

void main() {
    vec3 N = normalize(n), V = normalize(eye - p), L = normalize(vec3(-0.5, 0.88, 0.64));
    float diffuse = max(0.0, dot(N, L));
    vec3 rgb = c * (0.64 + 0.30 * diffuse + 0.09 * max(N.y, 0.0));
    rgb += vec3(0.075, 0.067, 0.056) * pow(max(dot(N, normalize(L + V)), 0.0), 19.0);
    float alpha = 1.0;
    if (m > 2.5) rgb = tabletop();
    else if (m > 1.5) rgb = picture(V, N);
    else if (m > 0.5) {
        alpha = texture2D(letters, t).a;
        if (alpha < 0.06) discard;
        rgb = c;
    }
    if (id == 41.0) rgb = mix(vec3(0.10, 0.14, 0.11), vec3(0.61, 0.93, 0.48), pose.z);
    if (id == 32.0 || id == 33.0) rgb *= 0.38 + 0.62 * pose.z * (1.0 - (id == 32.0 ? pose.x : pose.y));
    if (focus > 0.5 && abs(component() - focus) < 0.1 && m < 1.5) {
        float rim = pow(1.0 - abs(dot(N, V)), 3.0);
        rgb = mix(rgb, vec3(0.91, 0.57, 0.25), 0.09 + 0.18 * rim);
    }
    gl_FragColor = vec4(rgb, alpha);
}
