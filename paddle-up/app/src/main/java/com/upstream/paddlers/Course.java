package com.upstream.paddlers;

import java.util.ArrayList;

/**
 * The river course. Distance along the course is "s" (meters, 0..LENGTH).
 * World axes: x = right, y = up, z = toward the camera; upstream is -z, so a point at distance s
 * on the centerline sits at (centerX(s), elevation(s), -s).
 */
final class Course {
    static final float LENGTH = 600f;
    static final float[] CHECKPOINTS = {100, 200, 300, 400, 500};
    static final float[][] RAPIDS = {{60, 75}, {140, 160}, {230, 250}, {330, 355}, {430, 460}, {540, 575}};
    /** {start, end, side} side -1 = left bank, +1 = right bank. */
    static final float[][] LAVA_BANKS = {{300, 330, 1}, {380, 395, -1}, {470, 500, 1}, {520, 540, -1}, {560, 585, 1}};

    /** Obstacles: {x, s, radius}. */
    final ArrayList<float[]> rocks = new ArrayList<>();
    final ArrayList<float[]> lavaPools = new ArrayList<>();
    /** Scenery on the banks: {x, s, scale, kind(0 = pine, 1 = bush)}. */
    final ArrayList<float[]> trees = new ArrayList<>();

    private int seed;

    private float rnd() {
        seed = (seed * 1103515245 + 12345) & 0x7fffffff;
        return seed / (float) 0x7fffffff;
    }

    Course() {
        seed = 777;
        for (float s = 30; s < LENGTH - 10; s += 5 + rnd() * 5) {
            float r = 0.4f + rnd() * 0.6f;
            float c = centerX(s), w = halfWidth(s);
            float x = c + (rnd() * 2 - 1) * (w - r);
            boolean pool = s > 150 && rnd() < 0.3f;
            if (nearCheckpoint(s, 6)) continue;
            float gapL = (x - r) - (c - w), gapR = (c + w) - (x + r);
            if (gapL < 1.6f && gapR < 1.6f) continue; // always leave a passage
            (pool ? lavaPools : rocks).add(new float[]{x, s, r});
            // In wide sections add a second rock on the other side.
            if (w > 4.2f && rnd() < 0.5f) {
                float x2 = c - (x - c) * 0.8f;
                if (Math.abs(x2 - x) > r * 2 + 2.0f) rocks.add(new float[]{x2, s + 2.5f, 0.35f + rnd() * 0.4f});
            }
        }
        seed = 99;
        for (float s = -25; s < LENGTH + 60; s += 3) {
            for (int side = -1; side <= 1; side += 2) {
                float d = 2.5f + rnd() * 10;
                float kind = rnd() < 0.7f ? 0 : 1;
                float k = 0.8f + rnd() * 0.8f;
                if (isLava(s, side)) continue;
                trees.add(new float[]{centerX(s) + side * (halfWidth(s) + d), s, k, kind, d});
            }
        }
    }

    static boolean nearCheckpoint(float s, float range) {
        for (float cp : CHECKPOINTS) if (Math.abs(s - cp) < range) return true;
        return Math.abs(s - LENGTH) < range;
    }

    static float smooth(float t) {
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        return t * t * (3 - 2 * t);
    }

    static float centerX(float s) {
        return smooth((s - 15) / 40f) * (6f * (float) Math.sin(s * 0.021f) + 3f * (float) Math.sin(s * 0.057f + 1.3f));
    }

    static float halfWidth(float s) {
        if (s < 20) return 6f;
        float w = 6f - 3.2f * s / LENGTH + 0.9f * (float) Math.sin(s * 0.05f);
        return Math.max(2.4f, Math.min(6f, w + (6f - w) * (1 - smooth((s - 20) / 15f))));
    }

    static float elevation(float s) {
        float y = 0.05f * s;
        for (float[] r : RAPIDS) y += 2.5f * smooth((s - r[0]) / (r[1] - r[0]));
        return y;
    }

    /** 0..1 strength of rapids at s. */
    static float rapids(float s) {
        float best = 0;
        for (float[] r : RAPIDS) {
            float edge = 4f;
            float k = Math.min(smooth((s - r[0] + edge) / edge), smooth((r[1] + edge - s) / edge));
            best = Math.max(best, k);
        }
        return best;
    }

    /** Downstream current speed (m/s). */
    static float current(float s) {
        float base = 0.45f + 1.3f * Math.max(0, Math.min(1, s / LENGTH));
        return base + 1.6f * rapids(s);
    }

    static boolean isLava(float s, int side) {
        for (float[] l : LAVA_BANKS) if ((int) l[2] == side && s >= l[0] && s <= l[1]) return true;
        return false;
    }

    static float slopeX(float s) {
        return (centerX(s + 0.25f) - centerX(s - 0.25f)) / 0.5f;
    }

    static float bankX(float s, int side) {
        return centerX(s) + side * halfWidth(s);
    }

    static float bankSlope(float s, int side) {
        return (bankX(s + 0.25f, side) - bankX(s - 0.25f, side)) / 0.5f;
    }
}
