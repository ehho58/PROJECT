package com.upstream.paddlers;

import android.opengl.Matrix;

import java.util.ArrayList;

/** Builds the static scenery (terrain, water, rocks, trees, gates, lava) as chunks along the course. */
final class World {
    static final float CHUNK = 40f;
    static final float START = -30f, END = 660f;

    static final class Chunk {
        float s0, s1;
        MeshBuilder lit = new MeshBuilder();
        MeshBuilder unlit = new MeshBuilder();
        GLMesh litMesh, unlitMesh;
    }

    final ArrayList<Chunk> chunks = new ArrayList<>();

    private static final float[] PROFILE_D = {0f, 0.7f, 1.6f, 6f, 18f, 60f};
    private static final float[] PROFILE_H = {-0.3f, 0.25f, 0.6f, 1.6f, 4f, 9f};

    static float terrainHeight(float d) {
        if (d <= 0) return PROFILE_H[0];
        for (int i = 1; i < PROFILE_D.length; i++) {
            if (d <= PROFILE_D[i]) {
                float t = (d - PROFILE_D[i - 1]) / (PROFILE_D[i] - PROFILE_D[i - 1]);
                return PROFILE_H[i - 1] + t * (PROFILE_H[i] - PROFILE_H[i - 1]);
            }
        }
        return PROFILE_H[PROFILE_H.length - 1];
    }

    private static float rgb(int c, int shift) { return ((c >> shift) & 0xff) / 255f; }

    World(Course course, Models models) {
        for (float s0 = START; s0 < END; s0 += CHUNK) {
            Chunk c = new Chunk();
            c.s0 = s0;
            c.s1 = s0 + CHUNK;
            buildTerrain(c);
            chunks.add(c);
        }
        float[] m = new float[16];
        // rocks
        int rockSeed = 1;
        for (float[] r : course.rocks) {
            Chunk c = chunkFor(r[1]);
            Matrix.setIdentityM(m, 0);
            Matrix.translateM(m, 0, r[0], Course.elevation(r[1]) - 0.05f, -r[1]);
            Matrix.rotateM(m, 0, rockSeed * 47f, 0, 1, 0);
            Matrix.scaleM(m, 0, r[2], r[2] * 1.1f, r[2]);
            float g = 0.5f + 0.08f * (rockSeed % 3);
            c.lit.addTransformed(MeshBuilder.makeRock(rockSeed++ * 31 + 7), m, g, g + 0.02f, g + 0.06f);
        }
        // a wall of rocks behind the start line
        for (float xx = -7.5f; xx <= 7.5f; xx += 1.1f) {
            Chunk c = chunkFor(-5.5f);
            Matrix.setIdentityM(m, 0);
            Matrix.translateM(m, 0, xx, -0.1f, 5.5f);
            Matrix.scaleM(m, 0, 0.8f, 0.9f, 0.8f);
            c.lit.addTransformed(MeshBuilder.makeRock(rockSeed++ * 13), m, 0.52f, 0.54f, 0.58f);
        }
        // lava pools (glowing, unlit)
        for (float[] r : course.lavaPools) {
            Chunk c = chunkFor(r[1]);
            float y = Course.elevation(r[1]);
            Matrix.setIdentityM(m, 0);
            Matrix.translateM(m, 0, r[0], y + 0.02f, -r[1]);
            Matrix.scaleM(m, 0, r[2] * 2, 0.08f, r[2] * 2);
            c.unlit.addTransformed(MeshBuilder.CYL, m, 1f, 0.45f, 0.1f);
            Matrix.setIdentityM(m, 0);
            Matrix.translateM(m, 0, r[0], y + 0.05f, -r[1]);
            Matrix.scaleM(m, 0, r[2] * 1.2f, 0.08f, r[2] * 1.2f);
            c.unlit.addTransformed(MeshBuilder.CYL, m, 1f, 0.82f, 0.3f);
            Matrix.setIdentityM(m, 0);
            Matrix.translateM(m, 0, r[0], y - 0.02f, -r[1]);
            Matrix.scaleM(m, 0, r[2] * 2.5f, 0.3f, r[2] * 2.5f);
            c.lit.addTransformed(MeshBuilder.CYL, m, 0.25f, 0.18f, 0.16f);
        }
        // trees and bushes
        for (float[] t : course.trees) {
            Chunk c = chunkFor(t[1]);
            Matrix.setIdentityM(m, 0);
            Matrix.translateM(m, 0, t[0], Course.elevation(t[1]) + terrainHeight(t[4]) - 0.1f, -t[1]);
            Matrix.rotateM(m, 0, t[1] * 37f, 0, 1, 0);
            Matrix.scaleM(m, 0, t[2], t[2], t[2]);
            models.build(c.lit, t[3] == 0 ? "pine" : "bush", m, 1f);
        }
        // checkpoint gates and the goal
        for (float cp : Course.CHECKPOINTS) {
            Matrix.setIdentityM(m, 0);
            Matrix.translateM(m, 0, Course.centerX(cp), Course.elevation(cp), -cp);
            Matrix.rotateM(m, 0, (float) -Math.toDegrees(Math.atan(Course.slopeX(cp))), 0, 1, 0);
            models.build(chunkFor(cp).lit, "gate", m, 1f, Course.halfWidth(cp) + 0.3f);
        }
        float g = Course.LENGTH;
        Matrix.setIdentityM(m, 0);
        Matrix.translateM(m, 0, Course.centerX(g), Course.elevation(g), -g);
        Matrix.rotateM(m, 0, (float) -Math.toDegrees(Math.atan(Course.slopeX(g))), 0, 1, 0);
        models.build(chunkFor(g).lit, "goal", m, 1f, Course.halfWidth(g) + 0.6f);
    }

    Chunk chunkFor(float s) {
        int i = (int) Math.floor((s - START) / CHUNK);
        i = Math.max(0, Math.min(chunks.size() - 1, i));
        return chunks.get(i);
    }

    private void buildTerrain(Chunk c) {
        final int grass = 0x5DBB63, grassFar = 0x4FA858, grassNear = 0x6FC877, sand = 0xE9D59A, lavaEdge = 0xFF7A1F, crust = 0x7A2E14;
        final int water = 0x3BA7E0, waterFast = 0x6CC3EE;
        float step = 1f;
        float[][] prev = null, prevL = null;
        float prevS = 0;
        for (float s = c.s0; s <= c.s1 + 0.001f; s += step) {
            float cx = Course.centerX(s), w = Course.halfWidth(s), y = Course.elevation(s);
            // water row
            int n = 6;
            float[][] row = new float[n + 1][];
            for (int i = 0; i <= n; i++) row[i] = new float[]{cx - w - 0.3f + (2 * w + 0.6f) * i / n, y, -s};
            if (prev != null) {
                float sm = (s + prevS) / 2;
                int col = Course.rapids(sm) > 0.5f ? waterFast : water;
                for (int i = 0; i < n; i++) {
                    float shade = ((i + (int) sm) % 2 == 0) ? 1f : 0.96f;
                    quad(c.lit, prev[i], prev[i + 1], row[i], row[i + 1], rgb(col, 16) * shade, rgb(col, 8) * shade, rgb(col, 0) * shade);
                }
            }
            // banks, one profile per side
            float[][] banks = new float[12][];
            for (int sideIdx = 0; sideIdx < 2; sideIdx++) {
                int side = sideIdx == 0 ? -1 : 1;
                for (int k = 0; k < 6; k++) {
                    float d = PROFILE_D[k];
                    float h = PROFILE_H[k];
                    if (k == 3) h += 0.5f * (float) Math.sin(s * 0.3f + side);
                    if (k == 4) h += 1.5f * (float) Math.sin(s * 0.11f + side * 2);
                    banks[sideIdx * 6 + k] = new float[]{cx + side * (w + d), y + h, -s};
                }
            }
            if (prevL != null) {
                float sm = (s + prevS) / 2;
                for (int sideIdx = 0; sideIdx < 2; sideIdx++) {
                    int side = sideIdx == 0 ? -1 : 1;
                    boolean lava = Course.isLava(sm, side);
                    int[] colors = {lava ? lavaEdge : sand, lava ? crust : grassNear, lava ? crust : grass, grass, grassFar};
                    for (int k = 0; k < 5; k++) {
                        int col = colors[k];
                        float shade = ((int) sm % 2 == 0) ? 1f : 0.97f;
                        quad(c.lit, prevL[sideIdx * 6 + k], prevL[sideIdx * 6 + k + 1], banks[sideIdx * 6 + k], banks[sideIdx * 6 + k + 1],
                                rgb(col, 16) * shade, rgb(col, 8) * shade, rgb(col, 0) * shade);
                    }
                    if (lava) {
                        // glowing lava strip along the water line
                        float pcx = Course.centerX(prevS), pw = Course.halfWidth(prevS), py = Course.elevation(prevS);
                        float[] p0 = {pcx + side * (pw + 0.05f), py + 0.03f, -prevS};
                        float[] p1 = {pcx + side * (pw + 0.9f), py + 0.38f, -prevS};
                        float[] q0 = {cx + side * (w + 0.05f), y + 0.03f, -s};
                        float[] q1 = {cx + side * (w + 0.9f), y + 0.38f, -s};
                        float pulse = ((int) sm % 3 == 0) ? 1f : 0.85f;
                        quad(c.unlit, p0, p1, q0, q1, 1f, 0.55f * pulse + 0.15f, 0.12f);
                    }
                }
            }
            prev = row;
            prevL = banks;
            prevS = s;
        }
    }

    private static void quad(MeshBuilder mb, float[] a, float[] b, float[] c, float[] d, float r, float g, float bl) {
        mb.tri(a[0], a[1], a[2], b[0], b[1], b[2], c[0], c[1], c[2], r, g, bl, false, 0, 0, 0);
        mb.tri(b[0], b[1], b[2], d[0], d[1], d[2], c[0], c[1], c[2], r, g, bl, false, 0, 0, 0);
    }
}
