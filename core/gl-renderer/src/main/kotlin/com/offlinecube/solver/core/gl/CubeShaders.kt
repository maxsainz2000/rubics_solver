package com.offlinecube.solver.core.gl

import android.opengl.GLES30

/**
 * GLSL ES 3.00 shader sources and safe compile/link helpers matching Blueprint Section 5.2.
 * All programs use explicit `layout(location = N)` bindings and run purely on the GL thread.
 */
object CubeShaders {
    const val CUBE_VERTEX_SHADER: String = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec4 aColor;
layout(location = 3) in float aErrorPulse;
layout(location = 4) in float aConfidenceLow;

uniform mat4 uMVP;
uniform mat4 uModel;
uniform mat3 uNormalMatrix;

out vec3 vNormalWorld;
out vec3 vPosWorld;
out vec4 vBaseColor;
out float vErrorPulseMask;
out float vConfidenceLow;

void main() {
    vec4 worldPos = uModel * vec4(aPos, 1.0);
    vPosWorld = worldPos.xyz;
    vNormalWorld = normalize(uNormalMatrix * aNormal);
    vBaseColor = aColor;
    vErrorPulseMask = aErrorPulse;
    vConfidenceLow = aConfidenceLow;
    gl_Position = uMVP * vec4(aPos, 1.0);
}
"""

    const val CUBE_FRAGMENT_SHADER: String = """#version 300 es
precision mediump float;

in vec3 vNormalWorld;
in vec3 vPosWorld;
in vec4 vBaseColor;
in float vErrorPulseMask;
in float vConfidenceLow;

uniform vec3 uCameraPos;
uniform float uTime;

out vec4 fragColor;

void main() {
    vec3 N = normalize(vNormalWorld);
    vec3 V = normalize(uCameraPos - vPosWorld);

    // 3-point virtual studio lighting tuned for #0E1117 dark-first viewport
    vec3 L_key  = normalize(vec3( 0.55, 0.85,  0.65)); // warm-neutral key
    vec3 L_fill = normalize(vec3(-0.70, 0.20,  0.40)); // cool fill
    vec3 L_rim  = normalize(vec3( 0.00, 0.40, -0.90)); // rim separation

    float diffKey  = max(dot(N, L_key), 0.0);
    float diffFill = max(dot(N, L_fill), 0.0) * 0.32;
    vec3 H = normalize(L_key + V);
    float spec = pow(max(dot(N, H), 0.0), 42.0) * 0.22;
    float rim = pow(1.0 - max(dot(N, V), 0.0), 3.0) * 0.18;
    float rimLight = max(dot(N, L_rim), 0.0) * 0.14;

    vec3 color = vBaseColor.rgb * (0.34 + 0.66 * diffKey + diffFill + rimLight)
               + vec3(1.0) * spec
               + vec3(0.72, 0.82, 1.0) * rim;

    // Pulsing warning glow for invalid-cube diagnostics
    if (vErrorPulseMask > 0.5) {
        float pulse = 0.5 + 0.5 * sin(uTime * 6.0);
        color = mix(color, vec3(1.0, 0.25, 0.32), 0.22 + 0.48 * pulse);
    }
    // Subtle amber hint for low-confidence camera reads
    if (vConfidenceLow > 0.5) {
        float slowPulse = 0.5 + 0.5 * sin(uTime * 3.0);
        color = mix(color, vec3(1.0, 0.82, 0.20), 0.12 + 0.22 * slowPulse);
    }

    fragColor = vec4(color, vBaseColor.a);
}
"""

    const val ARROW_VERTEX_SHADER: String = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aTexCoord;

uniform mat4 uMVP;

out vec2 vTexCoord;

void main() {
    vTexCoord = aTexCoord;
    gl_Position = uMVP * vec4(aPos, 1.0);
}
"""

    const val ARROW_FRAGMENT_SHADER: String = """#version 300 es
precision mediump float;

in vec2 vTexCoord;

uniform float uTime;
uniform vec4 uBaseColor;

out vec4 fragColor;

void main() {
    // Luminous pulse sweeping forward along the ribbon toward the arrowhead
    float wave = fract(vTexCoord.x - uTime * 1.15);
    float pulse = smoothstep(0.0, 0.18, wave) * (1.0 - smoothstep(0.18, 0.52, wave));

    // Soft lateral feathering so arrows pop cleanly without harsh edges
    float edgeFade = smoothstep(0.0, 0.20, vTexCoord.y) * smoothstep(1.0, 0.80, vTexCoord.y);
    float tailFade = smoothstep(0.0, 0.12, vTexCoord.x);
    float headBoost = smoothstep(0.68, 0.90, vTexCoord.x);

    vec3 glowColor = mix(uBaseColor.rgb, vec3(1.0), 0.25 * pulse + 0.18 * headBoost);
    float alpha = uBaseColor.a * (0.48 + 0.46 * pulse + 0.24 * headBoost) * edgeFade * tailFade;
    fragColor = vec4(glowColor, clamp(alpha, 0.0, 0.96));
}
"""

    const val SHADOW_VERTEX_SHADER: String = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aUV;

uniform mat4 uMVP;

out vec2 vUV;

void main() {
    vUV = aUV;
    gl_Position = uMVP * vec4(aPos, 1.0);
}
"""

    const val SHADOW_FRAGMENT_SHADER: String = """#version 300 es
precision mediump float;

in vec2 vUV;

uniform float uOpacity;

out vec4 fragColor;

void main() {
    vec2 centered = vUV * 2.0 - 1.0;
    float r2 = dot(centered, centered);
    float falloff = exp(-r2 * 4.2) * (1.0 - smoothstep(0.65, 1.0, sqrt(r2)));
    fragColor = vec4(0.0, 0.0, 0.02, clamp(falloff * uOpacity, 0.0, 1.0));
}
"""

    fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        if (shader == 0) {
            throw IllegalStateException("Failed to create GL shader of type $type")
        }
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == GLES30.GL_FALSE) {
            val info = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            throw IllegalStateException("GLSL compile error (type=$type): $info")
        }
        return shader
    }

    fun linkProgram(vertexSource: String, fragmentSource: String): Int {
        val vertexShader = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource)
        val fragmentShader = try {
            compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        } catch (e: RuntimeException) {
            GLES30.glDeleteShader(vertexShader)
            throw e
        }

        val program = GLES30.glCreateProgram()
        if (program == 0) {
            GLES30.glDeleteShader(vertexShader)
            GLES30.glDeleteShader(fragmentShader)
            throw IllegalStateException("Failed to create GL program")
        }
        GLES30.glAttachShader(program, vertexShader)
        GLES30.glAttachShader(program, fragmentShader)
        GLES30.glLinkProgram(program)

        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        GLES30.glDeleteShader(vertexShader)
        GLES30.glDeleteShader(fragmentShader)
        if (status[0] == GLES30.GL_FALSE) {
            val info = GLES30.glGetProgramInfoLog(program)
            GLES30.glDeleteProgram(program)
            throw IllegalStateException("GLSL link error: $info")
        }
        return program
    }
}
