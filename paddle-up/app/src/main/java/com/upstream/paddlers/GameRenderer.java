package com.upstream.paddlers;

import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

final class GameRenderer implements GLSurfaceView.Renderer {
    private static final float SKY_R = 0xBF / 255f, SKY_G = 0xE6 / 255f, SKY_B = 1f;

    private static final String VS =
            "uniform mat4 uMVP;\n" +
            "uniform mat4 uModel;\n" +
            "attribute vec3 aPos;\n" +
            "attribute vec3 aNormal;\n" +
            "attribute vec3 aColor;\n" +
            "varying vec3 vColor;\n" +
            "varying vec3 vNormal;\n" +
            "varying vec3 vWorld;\n" +
            "void main() {\n" +
            "  vec4 wp = uModel * vec4(aPos, 1.0);\n" +
            "  vWorld = wp.xyz;\n" +
            "  vNormal = (uModel * vec4(aNormal, 0.0)).xyz;\n" +
            "  vColor = aColor;\n" +
            "  gl_Position = uMVP * vec4(aPos, 1.0);\n" +
            "}\n";

    private static final String FS =
            "precision mediump float;\n" +
            "uniform vec3 uLight;\n" +
            "uniform vec3 uFogColor;\n" +
            "uniform vec3 uCam;\n" +
            "uniform vec2 uFog;\n" +
            "uniform float uShade;\n" +
            "uniform float uUnlit;\n" +
            "varying vec3 vColor;\n" +
            "varying vec3 vNormal;\n" +
            "varying vec3 vWorld;\n" +
            "void main() {\n" +
            "  vec3 n = normalize(vNormal);\n" +
            "  float lit = 0.55 + 0.55 * max(dot(n, uLight), 0.0) + 0.12 * n.y;\n" +
            "  vec3 c = vColor * mix(lit, 1.0, uUnlit) * uShade;\n" +
            "  float f = clamp((length(vWorld - uCam) - uFog.x) / (uFog.y - uFog.x), 0.0, 1.0);\n" +
            "  gl_FragColor = vec4(mix(c, uFogColor, f), 1.0);\n" +
            "}\n";

    private final Game game;
    private final Models models;
    private World world;

    private int program, aPos, aNormal, aColor, uMVP, uModel, uLight, uFogColor, uCam, uFog, uShade, uUnlit;
    private GLMesh boatMesh, paddleMesh, dynMesh;
    private final MeshBuilder dyn = new MeshBuilder();

    private final float[] proj = new float[16], view = new float[16], vp = new float[16], mvp = new float[16];
    private final float[] model = new float[16], tmp = new float[16], ident = new float[16];
    private float camX, camY, camZ;
    private float camYaw;
    private boolean camInit;
    private long lastNanos;
    private final float[] sweepVis = {15, 15}, tiltVis = {72, 72};

    GameRenderer(Game game, Models models) {
        this.game = game;
        this.models = models;
        Matrix.setIdentityM(ident, 0);
    }

    @Override
    public void onSurfaceCreated(GL10 unused, EGLConfig config) {
        program = link(VS, FS);
        aPos = GLES20.glGetAttribLocation(program, "aPos");
        aNormal = GLES20.glGetAttribLocation(program, "aNormal");
        aColor = GLES20.glGetAttribLocation(program, "aColor");
        uMVP = GLES20.glGetUniformLocation(program, "uMVP");
        uModel = GLES20.glGetUniformLocation(program, "uModel");
        uLight = GLES20.glGetUniformLocation(program, "uLight");
        uFogColor = GLES20.glGetUniformLocation(program, "uFogColor");
        uCam = GLES20.glGetUniformLocation(program, "uCam");
        uFog = GLES20.glGetUniformLocation(program, "uFog");
        uShade = GLES20.glGetUniformLocation(program, "uShade");
        uUnlit = GLES20.glGetUniformLocation(program, "uUnlit");

        if (world == null) world = new World(game.course, models);
        for (World.Chunk c : world.chunks) {
            c.litMesh = GLMesh.of(c.lit);
            c.unlitMesh = GLMesh.of(c.unlit);
        }
        MeshBuilder mb = new MeshBuilder();
        models.build(mb, "boat", null, 1f);
        float[] m = new float[16];
        Matrix.setIdentityM(m, 0);
        Matrix.translateM(m, 0, 0, 0.05f, -0.6f);
        models.build(mb, "otter", m, 1f);
        Matrix.setIdentityM(m, 0);
        Matrix.translateM(m, 0, 0, 0.05f, 0.6f);
        models.build(mb, "cat", m, 1f);
        boatMesh = GLMesh.of(mb);
        mb.clear();
        models.build(mb, "paddle", null, 1f);
        paddleMesh = GLMesh.of(mb);
        dynMesh = new GLMesh();

        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
        GLES20.glClearColor(SKY_R, SKY_G, SKY_B, 1f);
        lastNanos = System.nanoTime();
        camInit = false;
    }

    @Override
    public void onSurfaceChanged(GL10 unused, int width, int height) {
        GLES20.glViewport(0, 0, width, height);
        Matrix.perspectiveM(proj, 0, 58f, width / (float) Math.max(1, height), 0.1f, 220f);
    }

    @Override
    public void onDrawFrame(GL10 unused) {
        long now = System.nanoTime();
        float dt = Math.min(0.05f, (now - lastNanos) / 1e9f);
        lastNanos = now;

        float bx, by, bz, yaw, s, clock;
        int state;
        synchronized (game) {
            game.update(dt);
            s = game.s();
            bx = game.x;
            bz = game.z;
            yaw = game.yaw;
            clock = game.clock;
            state = game.state;
            updatePaddleVisuals(dt);
            buildDynamic();
        }
        by = Course.elevation(s);
        updateCamera(dt, bx, by, bz, yaw, s, state, clock);

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        GLES20.glUseProgram(program);
        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glEnableVertexAttribArray(aNormal);
        GLES20.glEnableVertexAttribArray(aColor);
        GLES20.glUniform3f(uLight, -0.36f, 0.82f, 0.45f);
        GLES20.glUniform3f(uFogColor, SKY_R, SKY_G, SKY_B);
        GLES20.glUniform3f(uCam, camX, camY, camZ);
        GLES20.glUniform2f(uFog, 40f, 130f);

        // static scenery
        setModel(ident, 1f, false);
        for (World.Chunk c : world.chunks) {
            if (c.s1 < s - 35 || c.s0 > s + 150) continue;
            c.litMesh.draw(aPos, aNormal, aColor);
        }
        setModel(ident, 0.92f + 0.12f * (float) Math.sin(clock * 4f), true);
        for (World.Chunk c : world.chunks) {
            if (c.s1 < s - 35 || c.s0 > s + 150) continue;
            c.unlitMesh.draw(aPos, aNormal, aColor);
        }

        // boat + crew
        float slope = (Course.elevation(s + 0.5f) - Course.elevation(s - 0.5f));
        float pitch = (float) Math.toDegrees(Math.atan(slope));
        float roll;
        synchronized (game) { roll = Math.max(-8f, Math.min(8f, -game.w * 5f)); }
        boolean dying = state == Game.DYING;
        Matrix.setIdentityM(model, 0);
        Matrix.translateM(model, 0, bx, by + 0.03f * (float) Math.sin(clock * 2.2f) - (dying ? 0.12f : 0f), bz);
        Matrix.rotateM(model, 0, (float) -Math.toDegrees(yaw), 0, 1, 0);
        Matrix.rotateM(model, 0, pitch, 1, 0, 0);
        Matrix.rotateM(model, 0, roll + (dying ? 6f * (float) Math.sin(clock * 9f) : 0f), 0, 0, 1);
        float shade = dying ? 0.3f : 1f;
        setModel(model, shade, false);
        boatMesh.draw(aPos, aNormal, aColor);
        for (int side = 0; side < 2; side++) {
            System.arraycopy(model, 0, tmp, 0, 16);
            float lx = side == 0 ? -0.3f : 0.3f, lz = side == 0 ? -0.6f : 0.6f;
            Matrix.translateM(tmp, 0, lx, 0.72f, lz);
            Matrix.rotateM(tmp, 0, side == 0 ? -tiltVis[side] : tiltVis[side], 0, 0, 1);
            Matrix.rotateM(tmp, 0, sweepVis[side], 1, 0, 0);
            setModel(tmp, shade, false);
            paddleMesh.draw(aPos, aNormal, aColor);
        }

        // streaks, splashes, smoke
        dynMesh.upload(dyn, GLES20.GL_STREAM_DRAW);
        setModel(ident, 1f, true);
        dynMesh.draw(aPos, aNormal, aColor);
    }

    private void setModel(float[] m, float shade, boolean unlit) {
        Matrix.multiplyMM(mvp, 0, vp, 0, m, 0);
        GLES20.glUniformMatrix4fv(uMVP, 1, false, mvp, 0);
        GLES20.glUniformMatrix4fv(uModel, 1, false, m, 0);
        GLES20.glUniform1f(uShade, shade);
        GLES20.glUniform1f(uUnlit, unlit ? 1f : 0f);
    }

    private void updatePaddleVisuals(float dt) {
        for (int side = 0; side < 2; side++) {
            float targetSweep, targetTilt;
            float t = game.strokeT[side];
            if (t >= 0 && t < Game.STROKE_TIME) {
                float p = t / Game.STROKE_TIME;
                sweepVis[side] = 50f - 100f * p;
                tiltVis[side] = 55f;
                continue;
            } else if (game.braking[side]) {
                targetSweep = -40f;
                targetTilt = 52f;
            } else {
                targetSweep = 20f;
                targetTilt = 74f;
            }
            float k = Math.min(1f, dt * 10f);
            sweepVis[side] += (targetSweep - sweepVis[side]) * k;
            tiltVis[side] += (targetTilt - tiltVis[side]) * k;
        }
    }

    private void updateCamera(float dt, float bx, float by, float bz, float yaw, float s, int state, float clock) {
        float ex, ey, ez, lx, ly, lz;
        if (state == Game.TITLE) {
            float a = clock * 0.12f + 2.4f;
            ex = bx + (float) Math.sin(a) * 4.2f;
            ez = bz - (float) Math.cos(a) * 4.2f;
            ey = by + 1.5f;
            lx = bx - 1.2f;
            ly = by + 0.6f;
            lz = bz - 0.5f;
            camX = ex; camY = ey; camZ = ez;
            camInit = false;
        } else {
            float yawC = (float) Math.atan(Course.slopeX(s));
            float rel = wrap(yaw - yawC);
            float target = yawC + Math.max(-0.6f, Math.min(0.6f, rel));
            if (!camInit) { camYaw = target; }
            camYaw += wrap(target - camYaw) * Math.min(1f, dt * 2.5f);
            float fx = (float) Math.sin(camYaw), fz = (float) -Math.cos(camYaw);
            ex = bx - fx * 4.8f;
            ez = bz - fz * 4.8f;
            ey = by + 2.7f;
            lx = bx + fx * 6f;
            lz = bz + fz * 6f;
            ly = by + 0.7f;
            if (!camInit) { camX = ex; camY = ey; camZ = ez; camInit = true; }
            float k = Math.min(1f, dt * 6f);
            camX += (ex - camX) * k;
            camY += (ey - camY) * k;
            camZ += (ez - camZ) * k;
        }
        Matrix.setLookAtM(view, 0, camX, camY, camZ, lx, ly, lz, 0, 1, 0);
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0);
    }

    private static float wrap(float a) {
        while (a > Math.PI) a -= 2 * Math.PI;
        while (a < -Math.PI) a += 2 * Math.PI;
        return a;
    }

    /** Streaks on the water, particles and the boat's shadow; called with the game locked. */
    private void buildDynamic() {
        dyn.clear();
        float bs = game.s();
        for (int i = 0; i < Game.STREAKS; i++) {
            float x = game.streaks[i * 3], s = game.streaks[i * 3 + 1], len = game.streaks[i * 3 + 2];
            if (s < bs - 20 || s > bs + 140) continue;
            float tx = Course.slopeX(s), tn = (float) Math.sqrt(tx * tx + 1);
            float dx = -tx / tn, dz = 1f / tn;
            float half = len * (0.6f + 0.45f * Course.current(s)) * 0.5f;
            float wdt = 0.035f;
            float y = Course.elevation(s) + 0.03f;
            float cz = -s;
            float ax = x - dx * half, az = cz - dz * half, bx = x + dx * half, bz = cz + dz * half;
            float px = -dz * wdt, pz = dx * wdt;
            float c = 0.93f;
            dyn.tri(ax + px, y, az + pz, ax - px, y, az - pz, bx + px, y, bz + pz, c, c, 1f, false, 0, 0, 0);
            dyn.tri(ax - px, y, az - pz, bx - px, y, bz - pz, bx + px, y, bz + pz, c, c, 1f, false, 0, 0, 0);
        }
        // boat shadow
        float y = Course.elevation(bs) + 0.015f;
        float fx = (float) Math.sin(game.yaw), fz = (float) -Math.cos(game.yaw);
        float rx = (float) Math.cos(game.yaw), rz = (float) Math.sin(game.yaw);
        int seg = 10;
        for (int i = 0; i < seg; i++) {
            double a0 = 2 * Math.PI * i / seg, a1 = 2 * Math.PI * (i + 1) / seg;
            float u0 = (float) Math.cos(a0) * 0.5f, v0 = (float) Math.sin(a0) * 1.45f;
            float u1 = (float) Math.cos(a1) * 0.5f, v1 = (float) Math.sin(a1) * 1.45f;
            dyn.tri(game.x, y, game.z,
                    game.x + u0 * rx + v0 * fx, y, game.z + u0 * rz + v0 * fz,
                    game.x + u1 * rx + v1 * fx, y, game.z + u1 * rz + v1 * fz,
                    0.16f, 0.5f, 0.72f, false, 0, 0, 0);
        }
        // particles as small octahedra
        for (int p = 0; p < game.partCount; p++) {
            int i = p * Game.PSTRIDE;
            float px = game.parts[i], py = game.parts[i + 1], pz = game.parts[i + 2];
            float life = game.parts[i + 6] / game.parts[i + 7];
            int kind = (int) game.parts[i + 8];
            float size, r, g, b;
            if (kind == 0) { size = 0.07f + 0.05f * life; r = g = b = 1f; }
            else if (kind == 1) { size = 0.06f + 0.04f * life; r = 1f; g = 0.45f + 0.4f * life; b = 0.1f; }
            else { size = 0.15f + 0.35f * (1 - life); r = g = b = 0.55f + 0.3f * (1 - life); }
            octa(px, py, pz, size, r, g, b);
        }
    }

    private void octa(float x, float y, float z, float s, float r, float g, float b) {
        float[][] v = {{x + s, y, z}, {x - s, y, z}, {x, y + s, z}, {x, y - s, z}, {x, y, z + s}, {x, y, z - s}};
        int[][] f = {{0, 2, 4}, {4, 2, 1}, {1, 2, 5}, {5, 2, 0}, {0, 4, 3}, {4, 1, 3}, {1, 5, 3}, {5, 0, 3}};
        for (int[] t : f) {
            dyn.tri(v[t[0]][0], v[t[0]][1], v[t[0]][2], v[t[1]][0], v[t[1]][1], v[t[1]][2], v[t[2]][0], v[t[2]][1], v[t[2]][2],
                    r, g, b, true, x, y, z);
        }
    }

    private static int compile(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException("shader: " + GLES20.glGetShaderInfoLog(s));
        return s;
    }

    private static int link(String vs, String fs) {
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, compile(GLES20.GL_VERTEX_SHADER, vs));
        GLES20.glAttachShader(p, compile(GLES20.GL_FRAGMENT_SHADER, fs));
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException("link: " + GLES20.glGetProgramInfoLog(p));
        return p;
    }
}
