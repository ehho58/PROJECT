package com.upstream.paddlers;

/** Game state and boat physics. All methods are called with the Game instance locked. */
final class Game {
    interface Listener {
        void onStroke(int side);
        void onBump(float strength);
        void onCheckpoint(int meters);
        void onDeath();
        void onRespawn();
        void onClear(float time, int outs);
    }

    static final int TITLE = 0, PLAY = 1, DYING = 2, CLEAR = 3;

    // Tuning
    static final float MASS = 1f, INERTIA = 0.45f;
    static final float DRAG_FWD = 0.7f, DRAG_SIDE = 4.0f, DRAG_ANG = 3.0f;
    static final float STROKE_IMPULSE = 0.65f, STROKE_TIME = 0.25f;
    static final float BRAKE_FORCE = 1.3f, HOLD_FOR_BRAKE = 0.22f;
    static final float PADDLE_LX = 0.45f, PADDLE_LF = 0.6f; // left paddle (otter, front); right (cat, back) mirrored
    static final float HULL_R = 0.4f;
    static final float[] HULL_LF = {-0.85f, 0f, 0.85f};
    static final float RESTITUTION = 0.35f;

    final Course course = new Course();
    Listener listener;

    int state = TITLE;
    boolean paused;
    boolean checkpointsOn = true;

    // boat (x, z world; yaw: forward = (sin yaw, -cos yaw))
    float x, z, vx, vz, yaw, w;
    float time;       // run time
    float clock;      // always running (animation)
    int outs;
    float lastCp;
    float maxS;
    float deathTimer;
    float bumpCooldown;

    // paddles: 0 = left, 1 = right
    final float[] strokeT = {-1, -1};
    final boolean[] pending = new boolean[2];
    final boolean[] held = new boolean[2];
    final float[] holdTime = new float[2];
    final boolean[] braking = new boolean[2];

    // particles: x, y, z, vx, vy, vz, life, maxLife, kind(0 splash, 1 ember, 2 smoke)
    static final int PSTRIDE = 9, PMAX = 300;
    final float[] parts = new float[PSTRIDE * PMAX];
    int partCount;

    // current streaks on the water: x, s, len
    static final int STREAKS = 240;
    final float[] streaks = new float[STREAKS * 3];

    private int seed = 4242;

    float rnd() {
        seed = (seed * 1103515245 + 12345) & 0x7fffffff;
        return seed / (float) 0x7fffffff;
    }

    Game() {
        placeAt(3);
        for (int i = 0; i < STREAKS; i++) respawnStreak(i, -20 + rnd() * 160);
    }

    float s() { return -z; }

    void placeAt(float s) {
        x = Course.centerX(s);
        z = -s;
        vx = vz = w = 0;
        yaw = (float) Math.atan(Course.slopeX(s));
        for (int i = 0; i < 2; i++) { strokeT[i] = -1; pending[i] = false; braking[i] = false; }
    }

    void startRun() {
        state = PLAY;
        paused = false;
        time = 0;
        outs = 0;
        lastCp = 0;
        maxS = 0;
        partCount = 0;
        placeAt(2);
        for (int i = 0; i < STREAKS; i++) respawnStreak(i, s() - 20 + rnd() * 160);
    }

    void toTitle() {
        state = TITLE;
        paused = false;
        placeAt(3);
        partCount = 0;
        for (int i = 0; i < STREAKS; i++) respawnStreak(i, -20 + rnd() * 160);
    }

    // ------------------------------------------------------------------ input

    void press(int side) {
        if (state != PLAY || paused) return;
        held[side] = true;
        holdTime[side] = 0;
        if (strokeT[side] < 0) startStroke(side);
        else pending[side] = true;
    }

    void release(int side) {
        held[side] = false;
        braking[side] = false;
    }

    private void startStroke(int side) {
        strokeT[side] = 0;
        pending[side] = false;
        if (listener != null) listener.onStroke(side);
        float[] p = bladePoint(side);
        for (int i = 0; i < 7; i++) {
            spawn(p[0] + (rnd() - 0.5f) * 0.3f, p[1] + 0.05f, p[2] + (rnd() - 0.5f) * 0.3f,
                    (rnd() - 0.5f) * 1.2f, 1.2f + rnd() * 1.4f, (rnd() - 0.5f) * 1.2f, 0.5f + rnd() * 0.3f, 0);
        }
    }

    /** Where the blade enters the water, in world space. */
    float[] bladePoint(int side) {
        float fx = (float) Math.sin(yaw), fz = (float) -Math.cos(yaw);
        float rx = (float) Math.cos(yaw), rz = (float) Math.sin(yaw);
        float lx = side == 0 ? -1.25f : 1.25f, lf = side == 0 ? PADDLE_LF : -PADDLE_LF;
        float px = x + lx * rx + lf * fx, pz = z + lx * rz + lf * fz;
        return new float[]{px, Course.elevation(-pz), pz};
    }

    // ------------------------------------------------------------------ update

    void update(float dt) {
        clock += dt;
        if (paused) return;
        updateStreaks(dt);
        updateParticles(dt);
        if (state == TITLE) {
            // drift gently in place for the title backdrop
            yaw = (float) Math.atan(Course.slopeX(s())) + 0.25f * (float) Math.sin(clock * 0.4f);
            return;
        }
        if (state == CLEAR) return;
        time += dt;
        if (state == DYING) {
            deathTimer -= dt;
            if (rnd() < 0.6f) {
                spawn(x + (rnd() - 0.5f) * 0.8f, Course.elevation(s()) + 0.8f, z + (rnd() - 0.5f) * 1.6f,
                        (rnd() - 0.5f) * 0.4f, 1.0f + rnd(), (rnd() - 0.5f) * 0.4f, 1.2f + rnd() * 0.6f, 2);
            }
            if (deathTimer <= 0) {
                placeAt((checkpointsOn ? lastCp : 0) + 2);
                state = PLAY;
                if (listener != null) listener.onRespawn();
            }
            return;
        }
        int steps = Math.max(1, (int) Math.ceil(dt / (1f / 120f)));
        float h = dt / steps;
        for (int i = 0; i < steps && state == PLAY; i++) step(h);
        if (state != PLAY) return;

        float s = s();
        if (s > maxS) maxS = s;
        if (checkpointsOn) {
            for (float cp : Course.CHECKPOINTS) {
                if (s >= cp && lastCp < cp) {
                    lastCp = cp;
                    if (listener != null) listener.onCheckpoint((int) cp);
                }
            }
        }
        if (s >= Course.LENGTH) {
            state = CLEAR;
            if (listener != null) listener.onClear(time, outs);
        }
    }

    private void step(float dt) {
        float s = s();
        float fx = (float) Math.sin(yaw), fz = (float) -Math.cos(yaw);
        float rx = (float) Math.cos(yaw), rz = (float) Math.sin(yaw);

        // paddles
        for (int side = 0; side < 2; side++) {
            float lx = side == 0 ? -PADDLE_LX : PADDLE_LX;
            float lf = side == 0 ? PADDLE_LF : -PADDLE_LF;
            float force = 0;
            if (strokeT[side] >= 0) {
                strokeT[side] += dt;
                if (strokeT[side] < STROKE_TIME) {
                    force = STROKE_IMPULSE / STROKE_TIME;
                } else {
                    strokeT[side] = -1;
                    if (pending[side]) startStroke(side);
                }
            }
            if (held[side]) {
                holdTime[side] += dt;
                braking[side] = holdTime[side] > HOLD_FOR_BRAKE && strokeT[side] < 0;
                if (braking[side]) force = -BRAKE_FORCE;
            }
            if (force != 0) {
                float Fx = force * fx, Fz = force * fz;
                vx += Fx / MASS * dt;
                vz += Fz / MASS * dt;
                // torque = lf (F.r) - lx (F.f)
                float tau = lf * (Fx * rx + Fz * rz) - lx * (Fx * fx + Fz * fz);
                w += tau / INERTIA * dt;
            }
        }

        // water drag relative to the current (flows downstream along the river)
        float tx = Course.slopeX(s), tn = (float) Math.sqrt(tx * tx + 1);
        float cur = Course.current(s);
        float wx = -tx / tn * cur, wz = 1f / tn * cur;
        float rvx = vx - wx, rvz = vz - wz;
        float vf = rvx * fx + rvz * fz, vr = rvx * rx + rvz * rz;
        vf *= (float) Math.exp(-DRAG_FWD * dt);
        vr *= (float) Math.exp(-DRAG_SIDE * dt);
        vx = wx + vf * fx + vr * rx;
        vz = wz + vf * fz + vr * rz;
        w *= (float) Math.exp(-DRAG_ANG * dt);

        x += vx * dt;
        z += vz * dt;
        yaw += w * dt;
        if (bumpCooldown > 0) bumpCooldown -= dt;

        collide();
    }

    private void collide() {
        for (float lf : HULL_LF) {
            float fx = (float) Math.sin(yaw), fz = (float) -Math.cos(yaw);
            float px = x + lf * fx, pz = z + lf * fz, ps = -pz;
            for (int side = -1; side <= 1; side += 2) {
                float f = Course.bankX(ps, side), fs = Course.bankSlope(ps, side);
                float norm = (float) Math.sqrt(1 + fs * fs);
                float dist, nx, nz;
                if (side < 0) { dist = (px - f) / norm; nx = 1 / norm; nz = fs / norm; }
                else { dist = (f - px) / norm; nx = -1 / norm; nz = -fs / norm; }
                if (dist < HULL_R) {
                    if (Course.isLava(ps, side)) { die(); return; }
                    resolve(px, pz, nx, nz, HULL_R - dist);
                }
            }
            for (float[] r : course.rocks) {
                if (Math.abs(r[1] - ps) > 3) continue;
                float dx = px - r[0], dz = pz + r[1];
                float d = (float) Math.sqrt(dx * dx + dz * dz), rr = HULL_R + r[2] * 0.85f;
                if (d < rr && d > 1e-4f) resolve(px, pz, dx / d, dz / d, rr - d);
            }
            for (float[] r : course.lavaPools) {
                if (Math.abs(r[1] - ps) > 3) continue;
                float dx = px - r[0], dz = pz + r[1];
                if (dx * dx + dz * dz < (HULL_R + r[2] * 0.85f) * (HULL_R + r[2] * 0.85f)) { die(); return; }
            }
            if (ps < -4) resolve(px, pz, 0, -1, -4 - ps);
        }
    }

    private void resolve(float px, float pz, float nx, float nz, float pen) {
        x += nx * pen;
        z += nz * pen;
        float fx = (float) Math.sin(yaw), fz = (float) -Math.cos(yaw);
        float rx = (float) Math.cos(yaw), rz = (float) Math.sin(yaw);
        // contact point relative to the center of mass
        float dx = px - nx * HULL_R - x, dz = pz - nz * HULL_R - z;
        float lf = dx * fx + dz * fz, lx = dx * rx + dz * rz;
        float kx = lf * rx - lx * fx, kz = lf * rz - lx * fz;
        float vpn = (vx + w * kx) * nx + (vz + w * kz) * nz;
        if (vpn >= 0) return;
        float kn = kx * nx + kz * nz;
        float j = -(1 + RESTITUTION) * vpn / (1 / MASS + kn * kn / INERTIA);
        vx += j * nx / MASS;
        vz += j * nz / MASS;
        w += j * kn / INERTIA;
        // a little friction along the wall
        float tx = -nz, tz = nx;
        float vt = vx * tx + vz * tz;
        vx -= vt * tx * 0.08f;
        vz -= vt * tz * 0.08f;
        if (-vpn > 0.6f && bumpCooldown <= 0) {
            bumpCooldown = 0.2f;
            if (listener != null) listener.onBump(Math.min(1f, -vpn / 3f));
            for (int i = 0; i < 6; i++) {
                spawn(px - nx * HULL_R, Course.elevation(-pz) + 0.2f, pz - nz * HULL_R,
                        nx * 0.8f + (rnd() - 0.5f), 1f + rnd(), nz * 0.8f + (rnd() - 0.5f), 0.4f + rnd() * 0.3f, 0);
            }
        }
    }

    private void die() {
        if (state != PLAY) return;
        state = DYING;
        deathTimer = 1.8f;
        outs++;
        vx = vz = w = 0;
        for (int i = 0; i < 2; i++) { strokeT[i] = -1; pending[i] = false; held[i] = false; braking[i] = false; }
        for (int i = 0; i < 24; i++) {
            spawn(x + (rnd() - 0.5f), Course.elevation(s()) + 0.3f, z + (rnd() - 0.5f) * 2,
                    (rnd() - 0.5f) * 3, 2 + rnd() * 3, (rnd() - 0.5f) * 3, 0.6f + rnd() * 0.6f, 1);
        }
        if (listener != null) listener.onDeath();
    }

    // ------------------------------------------------------------------ particles & streaks

    void spawn(float px, float py, float pz, float pvx, float pvy, float pvz, float life, int kind) {
        if (partCount >= PMAX) return;
        int i = partCount++ * PSTRIDE;
        parts[i] = px; parts[i + 1] = py; parts[i + 2] = pz;
        parts[i + 3] = pvx; parts[i + 4] = pvy; parts[i + 5] = pvz;
        parts[i + 6] = life; parts[i + 7] = life; parts[i + 8] = kind;
    }

    private void updateParticles(float dt) {
        for (int p = 0; p < partCount; ) {
            int i = p * PSTRIDE;
            parts[i + 6] -= dt;
            if (parts[i + 6] <= 0) {
                int last = (--partCount) * PSTRIDE;
                System.arraycopy(parts, last, parts, i, PSTRIDE);
                continue;
            }
            int kind = (int) parts[i + 8];
            float g = kind == 2 ? -0.3f : 9f;
            parts[i + 4] -= g * dt;
            parts[i] += parts[i + 3] * dt;
            parts[i + 1] += parts[i + 4] * dt;
            parts[i + 2] += parts[i + 5] * dt;
            p++;
        }
    }

    private void respawnStreak(int i, float s) {
        for (int tries = 0; tries < 4; tries++) {
            if (rnd() < 0.3f + 0.7f * Course.rapids(s)) break;
            s += 3 + rnd() * 10;
        }
        float w = Course.halfWidth(s) - 0.3f;
        streaks[i * 3] = Course.centerX(s) + (rnd() * 2 - 1) * w;
        streaks[i * 3 + 1] = s;
        streaks[i * 3 + 2] = 0.3f + rnd() * 0.5f;
    }

    private void updateStreaks(float dt) {
        float bs = s();
        for (int i = 0; i < STREAKS; i++) {
            float s = streaks[i * 3 + 1];
            float tx = Course.slopeX(s);
            float cur = Course.current(s);
            streaks[i * 3 + 1] = s - cur * dt;
            streaks[i * 3] -= tx * cur * dt;
            float ns = streaks[i * 3 + 1];
            if (ns < bs - 25 || ns > bs + 150) respawnStreak(i, bs + 20 + rnd() * 130);
        }
    }

    float progress() { return Math.max(0, Math.min(1, s() / Course.LENGTH)); }
}
