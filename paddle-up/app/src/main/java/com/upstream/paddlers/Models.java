package com.upstream.paddlers;

import android.content.Context;
import android.graphics.Color;
import android.opengl.Matrix;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;

/** Loads the primitive-based models from assets/models.json (same file the design preview used). */
final class Models {
    static final class Part {
        float[] verts;
        float[] pos = new float[3], scale = new float[3], rot = new float[3];
        float r, g, b;
    }

    private final HashMap<String, ArrayList<Part>> models = new HashMap<>();
    private final float[] m = new float[16];
    private final float[] tmp = new float[16];

    Models(Context ctx) {
        try (InputStream in = ctx.getAssets().open("models.json")) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            JSONObject root = new JSONObject(bo.toString("UTF-8"));
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if (k.startsWith("_")) continue;
                JSONArray arr = root.getJSONArray(k);
                ArrayList<Part> parts = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    Part p = new Part();
                    String shape = o.getString("shape");
                    p.verts = "sphere".equals(shape) ? MeshBuilder.SPHERE : "box".equals(shape) ? MeshBuilder.BOX
                            : "cyl".equals(shape) ? MeshBuilder.CYL : MeshBuilder.CONE;
                    read(o.getJSONArray("pos"), p.pos);
                    read(o.getJSONArray("scale"), p.scale);
                    if (o.has("rot")) read(o.getJSONArray("rot"), p.rot);
                    int c = Color.parseColor(o.getString("color"));
                    p.r = Color.red(c) / 255f; p.g = Color.green(c) / 255f; p.b = Color.blue(c) / 255f;
                    parts.add(p);
                }
                models.put(k, parts);
            }
        } catch (Exception e) {
            throw new RuntimeException("models.json", e);
        }
    }

    private static void read(JSONArray a, float[] out) throws org.json.JSONException {
        for (int i = 0; i < 3; i++) out[i] = (float) a.getDouble(i);
    }

    /** Adds model `name` transformed by `base` (may be null for identity). `shade` multiplies colors. */
    void build(MeshBuilder mb, String name, float[] base, float shade) {
        build(mb, name, base, shade, 1f);
    }

    /**
     * Same, but stretches the model sideways by `stretchX` without fattening it: part positions move
     * outward and only wide parts (beams, banners) get longer. Used for gates spanning the river.
     */
    void build(MeshBuilder mb, String name, float[] base, float shade, float stretchX) {
        ArrayList<Part> parts = models.get(name);
        if (parts == null) return;
        for (Part p : parts) {
            float sx = p.scale[0] > 1.5f ? p.scale[0] * stretchX : p.scale[0];
            Matrix.setIdentityM(m, 0);
            Matrix.translateM(m, 0, p.pos[0] * stretchX, p.pos[1], p.pos[2]);
            if (p.rot[0] != 0) Matrix.rotateM(m, 0, p.rot[0], 1, 0, 0);
            if (p.rot[1] != 0) Matrix.rotateM(m, 0, p.rot[1], 0, 1, 0);
            if (p.rot[2] != 0) Matrix.rotateM(m, 0, p.rot[2], 0, 0, 1);
            Matrix.scaleM(m, 0, sx, p.scale[1], p.scale[2]);
            if (base != null) {
                Matrix.multiplyMM(tmp, 0, base, 0, m, 0);
                mb.addTransformed(p.verts, tmp, p.r * shade, p.g * shade, p.b * shade);
            } else {
                mb.addTransformed(p.verts, m, p.r * shade, p.g * shade, p.b * shade);
            }
        }
    }
}
