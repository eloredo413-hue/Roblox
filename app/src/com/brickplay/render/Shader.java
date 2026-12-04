package com.brickplay.render;

import android.opengl.GLES20;
import android.util.Log;

/** Compiles and links a GLSL ES 1.00 program. */
public final class Shader {
    public final int program;

    public Shader(String vs, String fs, String... attribs) {
        int v = compile(GLES20.GL_VERTEX_SHADER, vs);
        int f = compile(GLES20.GL_FRAGMENT_SHADER, fs);
        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, v);
        GLES20.glAttachShader(program, f);
        for (int i = 0; i < attribs.length; i++) GLES20.glBindAttribLocation(program, i, attribs[i]);
        GLES20.glLinkProgram(program);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) {
            String log = GLES20.glGetProgramInfoLog(program);
            throw new RuntimeException("Shader link failed: " + log);
        }
        GLES20.glDeleteShader(v);
        GLES20.glDeleteShader(f);
    }

    private static int compile(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            String log = GLES20.glGetShaderInfoLog(s);
            Log.e("BrickPlay", "Shader compile failed: " + log + "\n" + src);
            throw new RuntimeException("Shader compile failed: " + log);
        }
        return s;
    }

    public int u(String name) { return GLES20.glGetUniformLocation(program, name); }

    public void use() { GLES20.glUseProgram(program); }
}
