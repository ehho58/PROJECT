package com.upstream.paddlers;

import android.opengl.Matrix;

/**
 * Collects flat-shaded triangles as interleaved floats: position(3) normal(3) color(3).
 * Every primitive is generated in unit space and transformed by a 4x4 matrix; normals are taken
 * from the transformed triangle, and are turned to face away from the primitive center so the
 * winding of the source data never matters.
 */
final class MeshBuilder {
    static final int STRIDE = 9;
    float[] data = new float[STRIDE * 3 * 1024];
    int floats = 0;

    private final float[] tmpIn = new float[4];
    private final float[] tmpOut = new float[4];

    void clear() { floats = 0; }

    int vertexCount() { return floats / STRIDE; }

    private void ensure(int more) {
        if (floats + more > data.length) {
            float[] n = new float[Math.max(data.length * 2, floats + more)];
            System.arraycopy(data, 0, n, 0, floats);
            data = n;
        }
    }

    /** Adds a triangle. If (ox,oy,oz) is given (hasOutside) the normal is flipped to point away from it; otherwise up. */
    void tri(float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz,
             float r, float g, float b, boolean hasCenter, float ox, float oy, float oz) {
        float ux = bx - ax, uy = by - ay, uz = bz - az;
        float vx = cx - ax, vy = cy - ay, vz = cz - az;
        float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-9f) return;
        nx /= len; ny /= len; nz /= len;
        if (hasCenter) {
            float mx = (ax + bx + cx) / 3 - ox, my = (ay + by + cy) / 3 - oy, mz = (az + bz + cz) / 3 - oz;
            if (nx * mx + ny * my + nz * mz < 0) { nx = -nx; ny = -ny; nz = -nz; }
        } else if (ny < 0) { nx = -nx; ny = -ny; nz = -nz; }
        ensure(STRIDE * 3);
        put(ax, ay, az, nx, ny, nz, r, g, b);
        put(bx, by, bz, nx, ny, nz, r, g, b);
        put(cx, cy, cz, nx, ny, nz, r, g, b);
    }

    private void put(float x, float y, float z, float nx, float ny, float nz, float r, float g, float b) {
        float[] d = data;
        int i = floats;
        d[i] = x; d[i + 1] = y; d[i + 2] = z;
        d[i + 3] = nx; d[i + 4] = ny; d[i + 5] = nz;
        d[i + 6] = r; d[i + 7] = g; d[i + 8] = b;
        floats += STRIDE;
    }

    /** Adds a triangle list given in unit space, transformed by m, normals facing away from the transformed origin. */
    void addTransformed(float[] verts, float[] m, float r, float g, float b) {
        tmpIn[0] = 0; tmpIn[1] = 0; tmpIn[2] = 0; tmpIn[3] = 1;
        Matrix.multiplyMV(tmpOut, 0, m, 0, tmpIn, 0);
        float ox = tmpOut[0], oy = tmpOut[1], oz = tmpOut[2];
        float[] t = new float[9];
        for (int i = 0; i + 8 < verts.length; i += 9) {
            for (int k = 0; k < 3; k++) {
                tmpIn[0] = verts[i + k * 3]; tmpIn[1] = verts[i + k * 3 + 1]; tmpIn[2] = verts[i + k * 3 + 2]; tmpIn[3] = 1;
                Matrix.multiplyMV(tmpOut, 0, m, 0, tmpIn, 0);
                t[k * 3] = tmpOut[0]; t[k * 3 + 1] = tmpOut[1]; t[k * 3 + 2] = tmpOut[2];
            }
            tri(t[0], t[1], t[2], t[3], t[4], t[5], t[6], t[7], t[8], r, g, b, true, ox, oy, oz);
        }
    }

    void append(MeshBuilder other) {
        ensure(other.floats);
        System.arraycopy(other.data, 0, data, floats, other.floats);
        floats += other.floats;
    }

    // ---------------------------------------------------------------- unit primitives (triangle lists)

    static final float[] SPHERE = makeSphere(12, 8);
    static final float[] BOX = makeBox();
    static final float[] CYL = makeCylinder(10);
    static final float[] CONE = makeCone(8);

    private static float[] makeSphere(int lon, int lat) {
        FloatList out = new FloatList();
        for (int j = 0; j < lat; j++) {
            double t0 = Math.PI * j / lat, t1 = Math.PI * (j + 1) / lat;
            for (int i = 0; i < lon; i++) {
                double p0 = 2 * Math.PI * i / lon, p1 = 2 * Math.PI * (i + 1) / lon;
                float[] a = sp(t0, p0), b = sp(t0, p1), c = sp(t1, p0), d = sp(t1, p1);
                if (j > 0) out.tri(a, b, c);
                if (j < lat - 1) out.tri(b, d, c);
            }
        }
        return out.toArray();
    }

    private static float[] sp(double t, double p) {
        return new float[]{(float) (0.5 * Math.sin(t) * Math.cos(p)), (float) (0.5 * Math.cos(t)), (float) (0.5 * Math.sin(t) * Math.sin(p))};
    }

    private static float[] makeBox() {
        FloatList out = new FloatList();
        float h = 0.5f;
        float[][] c = new float[8][];
        for (int i = 0; i < 8; i++) c[i] = new float[]{(i & 1) == 0 ? -h : h, (i & 2) == 0 ? -h : h, (i & 4) == 0 ? -h : h};
        int[][] faces = {{0, 1, 3, 2}, {4, 5, 7, 6}, {0, 1, 5, 4}, {2, 3, 7, 6}, {0, 2, 6, 4}, {1, 3, 7, 5}};
        for (int[] f : faces) { out.tri(c[f[0]], c[f[1]], c[f[2]]); out.tri(c[f[0]], c[f[2]], c[f[3]]); }
        return out.toArray();
    }

    private static float[] makeCylinder(int n) {
        FloatList out = new FloatList();
        float[] top = {0, 0.5f, 0}, bot = {0, -0.5f, 0};
        for (int i = 0; i < n; i++) {
            double a0 = 2 * Math.PI * i / n, a1 = 2 * Math.PI * (i + 1) / n;
            float x0 = (float) (0.5 * Math.cos(a0)), z0 = (float) (0.5 * Math.sin(a0));
            float x1 = (float) (0.5 * Math.cos(a1)), z1 = (float) (0.5 * Math.sin(a1));
            float[] a = {x0, 0.5f, z0}, b = {x1, 0.5f, z1}, c = {x0, -0.5f, z0}, d = {x1, -0.5f, z1};
            out.tri(a, b, c); out.tri(b, d, c);
            out.tri(top, a, b); out.tri(bot, c, d);
        }
        return out.toArray();
    }

    private static float[] makeCone(int n) {
        FloatList out = new FloatList();
        float[] apex = {0, 0.5f, 0}, bot = {0, -0.5f, 0};
        for (int i = 0; i < n; i++) {
            double a0 = 2 * Math.PI * i / n, a1 = 2 * Math.PI * (i + 1) / n;
            float[] a = {(float) (0.5 * Math.cos(a0)), -0.5f, (float) (0.5 * Math.sin(a0))};
            float[] b = {(float) (0.5 * Math.cos(a1)), -0.5f, (float) (0.5 * Math.sin(a1))};
            out.tri(apex, a, b); out.tri(bot, a, b);
        }
        return out.toArray();
    }

    /** A lumpy low-poly rock of radius ~1 (flattened), deterministic for a seed. */
    static float[] makeRock(int seed) {
        float t = (float) ((1 + Math.sqrt(5)) / 2);
        float[][] v = {{-1, t, 0}, {1, t, 0}, {-1, -t, 0}, {1, -t, 0}, {0, -1, t}, {0, 1, t}, {0, -1, -t}, {0, 1, -t}, {t, 0, -1}, {t, 0, 1}, {-t, 0, -1}, {-t, 0, 1}};
        int[][] f = {{0, 11, 5}, {0, 5, 1}, {0, 1, 7}, {0, 7, 10}, {0, 10, 11}, {1, 5, 9}, {5, 11, 4}, {11, 10, 2}, {10, 7, 6}, {7, 1, 8},
                {3, 9, 4}, {3, 4, 2}, {3, 2, 6}, {3, 6, 8}, {3, 8, 9}, {4, 9, 5}, {2, 4, 11}, {6, 2, 10}, {8, 6, 7}, {9, 8, 1}};
        int s = seed;
        float[] k = new float[12];
        for (int i = 0; i < 12; i++) {
            s = (s * 1103515245 + 12345) & 0x7fffffff;
            k[i] = 0.75f + 0.5f * (s / (float) 0x7fffffff);
            float len = (float) Math.sqrt(v[i][0] * v[i][0] + v[i][1] * v[i][1] + v[i][2] * v[i][2]);
            v[i][0] = v[i][0] / len * k[i];
            v[i][1] = v[i][1] / len * k[i] * 0.75f;
            v[i][2] = v[i][2] / len * k[i];
        }
        FloatList out = new FloatList();
        for (int[] tr : f) out.tri(v[tr[0]], v[tr[1]], v[tr[2]]);
        return out.toArray();
    }

    static final class FloatList {
        float[] a = new float[256];
        int n;

        void tri(float[] p, float[] q, float[] r) { add(p); add(q); add(r); }

        void add(float[] p) {
            if (n + 3 > a.length) { float[] b = new float[a.length * 2]; System.arraycopy(a, 0, b, 0, n); a = b; }
            a[n++] = p[0]; a[n++] = p[1]; a[n++] = p[2];
        }

        float[] toArray() { float[] r = new float[n]; System.arraycopy(a, 0, r, 0, n); return r; }
    }
}
