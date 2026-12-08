package com.upstream.paddlers;

import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** A vertex buffer of interleaved position/normal/color floats (see MeshBuilder). */
final class GLMesh {
    private int vbo;
    int count;
    private FloatBuffer staging;

    GLMesh() {
        int[] ids = new int[1];
        GLES20.glGenBuffers(1, ids, 0);
        vbo = ids[0];
    }

    static GLMesh of(MeshBuilder mb) {
        GLMesh m = new GLMesh();
        m.upload(mb, GLES20.GL_STATIC_DRAW);
        return m;
    }

    void upload(MeshBuilder mb, int usage) {
        int n = mb.floats;
        if (staging == null || staging.capacity() < n) {
            staging = ByteBuffer.allocateDirect(Math.max(n, 9) * 4 * 2).order(ByteOrder.nativeOrder()).asFloatBuffer();
        }
        staging.clear();
        staging.put(mb.data, 0, n);
        staging.flip();
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, n * 4, staging, usage);
        count = n / MeshBuilder.STRIDE;
    }

    void draw(int aPos, int aNormal, int aColor) {
        if (count == 0) return;
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo);
        int stride = MeshBuilder.STRIDE * 4;
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, stride, 0);
        GLES20.glVertexAttribPointer(aNormal, 3, GLES20.GL_FLOAT, false, stride, 12);
        GLES20.glVertexAttribPointer(aColor, 3, GLES20.GL_FLOAT, false, stride, 24);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, count);
    }
}
