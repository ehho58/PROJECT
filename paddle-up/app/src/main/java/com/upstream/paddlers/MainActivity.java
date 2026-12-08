package com.upstream.paddlers;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.SparseIntArray;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

public class MainActivity extends Activity implements Game.Listener {
    private static final int INK = 0xFF10324A, ORANGE = 0xFFF26B3A, ORANGE_DARK = 0xFFB9441C, GREEN = 0xFF2E9E57,
            GREY = 0xFF8A96A3, NAVY = 0xFF0B4F7A, CREAM = 0xFFFFF6D6, LAVA_RED = 0xFFE2531B, YELLOW = 0xFFF4C542;

    private final Game game = new Game();
    private GLSurfaceView glView;
    private Audio audio;
    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private View titleLayer, hudLayer, deathLayer, clearLayer, pauseLayer;
    private TextView cpChip, bestDistText, bestTimeText, hudDist, hudTime, hudCp, toast, deathRestart, clearTime, clearOuts, clearBest;
    private ProgressView progress;
    private final SparseIntArray pointerSide = new SparseIntArray();
    /** UI is designed for a ~390dp tall phone screen; scaled up on tablets such as the Galaxy Tab S11. */
    private float uiScale = 1f;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (Build.VERSION.SDK_INT >= 28) {
            getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float shortDp = Math.min(dm.widthPixels, dm.heightPixels) / dm.density;
        uiScale = Math.max(1f, Math.min(1.6f, shortDp / 430f));
        prefs = getSharedPreferences("paddlers", MODE_PRIVATE);
        game.checkpointsOn = prefs.getBoolean("checkpoints", true);
        game.listener = this;
        audio = new Audio(this);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFFBFE6FF);
        glView = new GLSurfaceView(this);
        glView.setEGLContextClientVersion(2);
        glView.setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        glView.setPreserveEGLContextOnPause(true);
        glView.setRenderer(new GameRenderer(game, new Models(this)));
        glView.setOnTouchListener(this::onGameTouch);
        root.addView(glView, match());

        hudLayer = buildHud();
        root.addView(hudLayer, match());
        titleLayer = buildTitle();
        root.addView(titleLayer, match());
        deathLayer = buildDeath();
        root.addView(deathLayer, match());
        clearLayer = buildClear();
        root.addView(clearLayer, match());
        pauseLayer = buildPause();
        root.addView(pauseLayer, match());
        toast = text("", 22, Color.WHITE, true);
        toast.setBackground(round(GREEN, 999));
        toast.setPadding(dp(18), dp(6), dp(18), dp(6));
        toast.setVisibility(View.GONE);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        tlp.topMargin = dp(70);
        root.addView(toast, tlp);
        setContentView(root);

        showTitle();
        ui.post(hudTick);
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();
        glView.onResume();
        audio.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        synchronized (game) {
            if (game.state == Game.PLAY) game.paused = true;
            game.release(0);
            game.release(1);
        }
        if (game.paused) pauseLayer.setVisibility(View.VISIBLE);
        glView.onPause();
        audio.onPause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ui.removeCallbacksAndMessages(null);
        audio.release();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    @SuppressWarnings("deprecation")
    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        int state;
        boolean paused;
        synchronized (game) { state = game.state; paused = game.paused; }
        if (state == Game.TITLE) { super.onBackPressed(); return; }
        if (state == Game.PLAY && !paused) { setPaused(true); return; }
        if (paused) { setPaused(false); return; }
        goTitle();
    }

    // ------------------------------------------------------------------ flow

    private void showTitle() {
        titleLayer.setVisibility(View.VISIBLE);
        hudLayer.setVisibility(View.GONE);
        deathLayer.setVisibility(View.GONE);
        clearLayer.setVisibility(View.GONE);
        pauseLayer.setVisibility(View.GONE);
        refreshTitle();
        audio.music("bgm_title.ogg");
    }

    private void startRun() {
        audio.click();
        synchronized (game) { game.startRun(); }
        titleLayer.setVisibility(View.GONE);
        clearLayer.setVisibility(View.GONE);
        hudLayer.setVisibility(View.VISIBLE);
        hudCp.setVisibility(View.GONE);
        audio.music("bgm_play.ogg");
    }

    private void goTitle() {
        audio.click();
        saveBestDistance();
        synchronized (game) { game.toTitle(); }
        showTitle();
    }

    private void setPaused(boolean p) {
        synchronized (game) {
            if (game.state != Game.PLAY && game.state != Game.DYING) return;
            game.paused = p;
            game.release(0);
            game.release(1);
        }
        pauseLayer.setVisibility(p ? View.VISIBLE : View.GONE);
        audio.duckMusic(p);
    }

    private void saveBestDistance() {
        float maxS;
        synchronized (game) { maxS = game.maxS; }
        if (maxS > prefs.getFloat("bestDist", 0)) prefs.edit().putFloat("bestDist", maxS).apply();
    }

    private void refreshTitle() {
        boolean on = game.checkpointsOn;
        cpChip.setText(on ? "ON" : "OFF");
        cpChip.setBackground(round(on ? GREEN : GREY, 999));
        bestDistText.setText(String.format(Locale.US, "%d m", (int) Math.min(Course.LENGTH, prefs.getFloat("bestDist", 0))));
        float bt = prefs.getFloat("bestTime", 0);
        bestTimeText.setText(bt > 0 ? formatTime(bt) : "--:--");
    }

    private static String formatTime(float t) {
        int sec = (int) t;
        return String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60);
    }

    // ------------------------------------------------------------------ input

    private boolean onGameTouch(View v, MotionEvent e) {
        int action = e.getActionMasked();
        int idx = e.getActionIndex();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int side = e.getX(idx) < v.getWidth() / 2f ? 0 : 1;
                pointerSide.put(e.getPointerId(idx), side);
                boolean ok;
                synchronized (game) {
                    ok = game.state == Game.PLAY && !game.paused;
                    if (ok) game.press(side);
                }
                if (ok) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int id = e.getPointerId(idx);
                int side = pointerSide.get(id, -1);
                pointerSide.delete(id);
                if (side >= 0 && pointerSide.indexOfValue(side) < 0) {
                    synchronized (game) { game.release(side); }
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                pointerSide.clear();
                synchronized (game) { game.release(0); game.release(1); }
                return true;
        }
        return true;
    }

    // ------------------------------------------------------------------ game events (GL thread)

    @Override
    public void onStroke(int side) { audio.paddle(side); }

    @Override
    public void onBump(float strength) {
        audio.bump(strength);
        ui.post(() -> glView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS));
    }

    @Override
    public void onCheckpoint(int meters) {
        audio.checkpoint();
        ui.post(() -> showToast("CHECKPOINT " + meters + "m!"));
    }

    @Override
    public void onDeath() {
        audio.lava();
        ui.post(() -> {
            float cp;
            boolean on;
            synchronized (game) { cp = game.lastCp; on = game.checkpointsOn; }
            deathRestart.setText(on && cp > 0 ? "CP " + (int) cp + "m から再開" : "0m からやり直し");
            deathLayer.setVisibility(View.VISIBLE);
            saveBestDistance();
        });
    }

    @Override
    public void onRespawn() {
        audio.respawn();
        ui.post(() -> deathLayer.setVisibility(View.GONE));
    }

    @Override
    public void onClear(float time, int outs) {
        audio.clear();
        ui.post(() -> {
            saveBestDistance();
            float best = prefs.getFloat("bestTime", 0);
            boolean newBest = best <= 0 || time < best;
            if (newBest) prefs.edit().putFloat("bestTime", time).apply();
            clearTime.setText(formatTime(time));
            clearOuts.setText(String.valueOf(outs));
            clearBest.setVisibility(newBest ? View.VISIBLE : View.GONE);
            hudLayer.setVisibility(View.GONE);
            clearLayer.setVisibility(View.VISIBLE);
            audio.music("bgm_title.ogg");
        });
    }

    private void showToast(String msg) {
        toast.setText(msg);
        toast.setAlpha(1f);
        toast.setVisibility(View.VISIBLE);
        toast.animate().cancel();
        toast.animate().alpha(0f).setStartDelay(1400).setDuration(500).withEndAction(() -> toast.setVisibility(View.GONE)).start();
    }

    private final Runnable hudTick = new Runnable() {
        @Override
        public void run() {
            float s, time, cp, cur;
            int state;
            boolean on;
            synchronized (game) {
                s = game.s();
                time = game.time;
                cp = game.lastCp;
                state = game.state;
                on = game.checkpointsOn;
            }
            cur = Course.rapids(s);
            audio.riverLevel(state == Game.TITLE ? 0.2f : cur);
            if (hudLayer.getVisibility() == View.VISIBLE) {
                hudDist.setText(String.valueOf((int) Math.max(0, Math.min(Course.LENGTH, s))));
                hudTime.setText(formatTime(time));
                if (on && cp > 0) {
                    hudCp.setVisibility(View.VISIBLE);
                    hudCp.setText("CP " + (int) cp + "m 通過");
                }
                progress.set(s / Course.LENGTH, s / Course.LENGTH);
            }
            ui.postDelayed(this, 100);
        }
    };

    // ------------------------------------------------------------------ UI construction

    private View buildTitle() {
        FrameLayout layer = new FrameLayout(this);
        View shade = new View(this);
        shade.setBackgroundColor(0x2E0B4F7A);
        layer.addView(shade, match());

        LinearLayout left = vertical();
        left.setPadding(dp(36), dp(40), 0, 0);
        TextView sub = text("UPSTREAM PADDLERS", 13, Color.WHITE, true);
        sub.setLetterSpacing(0.2f);
        left.addView(sub);
        TextView title = text("さかのぼり\nパドラーズ", 40, Color.WHITE, true);
        title.setShadowLayer(1, 0, dp(3), NAVY);
        title.setLineSpacing(0, 1.0f);
        left.addView(title);
        TextView pill = text("流れにさからえ、上流まで600m！", 13, 0xFF8A4B12, true);
        pill.setBackground(round(CREAM, 999));
        pill.setPadding(dp(14), dp(5), dp(14), dp(5));
        LinearLayout.LayoutParams plp = wrap();
        plp.topMargin = dp(8);
        left.addView(pill, plp);
        layer.addView(left, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.TOP));

        LinearLayout right = vertical();
        TextView start = text("スタート", 24, Color.WHITE, true);
        start.setGravity(Gravity.CENTER);
        start.setBackground(round(ORANGE, 18));
        start.setElevation(dp(4));
        start.setPadding(0, dp(9), 0, dp(9));
        start.setOnClickListener(v -> startRun());
        right.addView(start, fillW());

        LinearLayout cpRow = horizontal();
        cpRow.setBackground(round(Color.WHITE, 14));
        cpRow.setPadding(dp(16), dp(8), dp(12), dp(8));
        cpRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView cpLabel = text("チェックポイント", 15, INK, true);
        cpRow.addView(cpLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        cpChip = text("ON", 13, Color.WHITE, true);
        cpChip.setPadding(dp(14), dp(3), dp(14), dp(3));
        cpRow.addView(cpChip);
        cpRow.setOnClickListener(v -> {
            audio.click();
            game.checkpointsOn = !game.checkpointsOn;
            prefs.edit().putBoolean("checkpoints", game.checkpointsOn).apply();
            refreshTitle();
        });
        right.addView(cpRow, fillWTop(10));

        LinearLayout stats = horizontal();
        LinearLayout b1 = statBox("最高到達");
        bestDistText = (TextView) b1.getChildAt(1);
        LinearLayout b2 = statBox("ベストタイム");
        bestTimeText = (TextView) b2.getChildAt(1);
        LinearLayout.LayoutParams s1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        s1.rightMargin = dp(5);
        LinearLayout.LayoutParams s2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        s2.leftMargin = dp(5);
        stats.addView(b1, s1);
        stats.addView(b2, s2);
        right.addView(stats, fillWTop(10));

        LinearLayout how = vertical();
        how.setBackground(round(Color.WHITE, 12));
        how.setPadding(dp(12), dp(8), dp(12), dp(8));
        how.addView(text("あそびかた", 12, INK, true));
        how.addView(text("左側タップ：カワウソが左パドル／右側タップ：ネコが右パドル。交互に漕いで前進、押しっぱなしで逆漕ぎ", 12, INK, false));
        right.addView(how, fillWTop(10));

        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(dp(300), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL);
        rlp.rightMargin = dp(36);
        layer.addView(right, rlp);
        return layer;
    }

    private LinearLayout statBox(String label) {
        LinearLayout box = vertical();
        box.setBackground(round(NAVY, 12));
        box.setPadding(dp(12), dp(6), dp(12), dp(6));
        box.addView(text(label, 11, Color.WHITE, false));
        box.addView(text("--", 20, Color.WHITE, true));
        return box;
    }

    private View buildHud() {
        FrameLayout layer = new FrameLayout(this);

        LinearLayout distBox = vertical();
        distBox.setBackground(round(0xCC10324A, 14));
        distBox.setPadding(dp(14), dp(5), dp(14), dp(7));
        distBox.addView(text("上流まで", 11, Color.WHITE, false));
        LinearLayout row = horizontal();
        row.setGravity(Gravity.BOTTOM);
        hudDist = text("0", 26, Color.WHITE, true);
        row.addView(hudDist);
        row.addView(text(" / 600 m", 14, Color.WHITE, true));
        distBox.addView(row);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.TOP);
        dlp.leftMargin = dp(24);
        dlp.topMargin = dp(14);
        layer.addView(distBox, dlp);

        progress = new ProgressView(this);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(dp(330), dp(26), Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        plp.topMargin = dp(18);
        layer.addView(progress, plp);

        LinearLayout rightCol = vertical();
        rightCol.setGravity(Gravity.END);
        LinearLayout timeRow = horizontal();
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        hudTime = text("00:00", 16, Color.WHITE, true);
        hudTime.setBackground(round(0xCC10324A, 999));
        hudTime.setPadding(dp(12), dp(5), dp(12), dp(5));
        timeRow.addView(hudTime);
        TextView pause = text("II", 16, Color.WHITE, true);
        pause.setGravity(Gravity.CENTER);
        pause.setBackground(round(0xCC10324A, 999));
        pause.setContentDescription("ポーズ");
        pause.setOnClickListener(v -> setPaused(true));
        LinearLayout.LayoutParams pzl = new LinearLayout.LayoutParams(dp(44), dp(44));
        pzl.leftMargin = dp(8);
        timeRow.addView(pause, pzl);
        rightCol.addView(timeRow);
        hudCp = text("", 11, Color.WHITE, true);
        hudCp.setBackground(round(GREEN, 999));
        hudCp.setPadding(dp(10), dp(3), dp(10), dp(3));
        LinearLayout.LayoutParams cpl = wrap();
        cpl.topMargin = dp(4);
        cpl.rightMargin = dp(52);
        rightCol.addView(hudCp, cpl);
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.TOP);
        rlp.rightMargin = dp(24);
        rlp.topMargin = dp(10);
        layer.addView(rightCol, rlp);

        layer.addView(paddleHint("左パドル", "カワウソ"), hintLp(Gravity.START));
        layer.addView(paddleHint("右パドル", "ネコ"), hintLp(Gravity.END));
        return layer;
    }

    private FrameLayout.LayoutParams hintLp(int g) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(112), dp(112), g | Gravity.BOTTOM);
        lp.leftMargin = lp.rightMargin = dp(28);
        lp.bottomMargin = dp(18);
        return lp;
    }

    private View paddleHint(String a, String b) {
        LinearLayout v = vertical();
        v.setGravity(Gravity.CENTER);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(0x3310324A);
        d.setStroke(dp(3), 0xB0FFFFFF, dp(8), dp(6));
        v.setBackground(d);
        for (TextView t : new TextView[]{text(a, 16, Color.WHITE, true), text(b, 11, Color.WHITE, false)}) {
            t.setGravity(Gravity.CENTER);
            v.addView(t, fillW());
        }
        v.setClickable(false);
        v.setAlpha(0.85f);
        return v;
    }

    private View buildDeath() {
        FrameLayout layer = new FrameLayout(this);
        View tint = new View(this);
        tint.setBackgroundColor(0x40FF5A1F);
        layer.addView(tint, match());
        LinearLayout card = vertical();
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(round(Color.WHITE, 24));
        card.setElevation(dp(6));
        card.setPadding(dp(24), dp(16), dp(24), dp(16));
        card.addView(text("アチッ！", 38, LAVA_RED, true));
        card.addView(text("溶岩に触れてしまった", 15, INK, false));
        deathRestart = text("", 16, Color.WHITE, true);
        deathRestart.setBackground(round(GREEN, 999));
        deathRestart.setPadding(dp(18), dp(7), dp(18), dp(7));
        LinearLayout.LayoutParams lp = wrap();
        lp.topMargin = dp(8);
        card.addView(deathRestart, lp);
        layer.addView(card, new FrameLayout.LayoutParams(dp(380), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        layer.setVisibility(View.GONE);
        return layer;
    }

    private View buildClear() {
        FrameLayout layer = new FrameLayout(this);
        View shade = new View(this);
        shade.setBackgroundColor(0x330B4F7A);
        layer.addView(shade, match());
        LinearLayout card = vertical();
        card.setBackground(round(Color.WHITE, 24));
        card.setElevation(dp(6));
        card.setPadding(dp(22), dp(16), dp(22), dp(16));
        card.addView(text("ゴール！", 34, LAVA_RED, true));
        card.addView(text("上流 600m を漕ぎきった", 14, INK, false));
        LinearLayout stats = horizontal();
        LinearLayout t = resultBox("タイム");
        clearTime = (TextView) t.getChildAt(1);
        LinearLayout o = resultBox("アウト回数");
        clearOuts = (TextView) o.getChildAt(1);
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        a.rightMargin = dp(5);
        LinearLayout.LayoutParams b = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        b.leftMargin = dp(5);
        stats.addView(t, a);
        stats.addView(o, b);
        card.addView(stats, fillWTop(10));
        clearBest = text("ベストタイム更新！", 12, 0xFF5A3A06, true);
        clearBest.setBackground(round(YELLOW, 999));
        clearBest.setPadding(dp(12), dp(3), dp(12), dp(3));
        LinearLayout.LayoutParams bl = wrap();
        bl.topMargin = dp(8);
        card.addView(clearBest, bl);
        LinearLayout buttons = horizontal();
        TextView again = button("もう一度", ORANGE);
        again.setOnClickListener(v -> startRun());
        TextView title = button("タイトルへ", NAVY);
        title.setOnClickListener(v -> goTitle());
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        l1.rightMargin = dp(5);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        l2.leftMargin = dp(5);
        buttons.addView(again, l1);
        buttons.addView(title, l2);
        card.addView(buttons, fillWTop(12));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(360), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL);
        clp.rightMargin = dp(40);
        layer.addView(card, clp);
        layer.setVisibility(View.GONE);
        layer.setClickable(true);
        return layer;
    }

    private LinearLayout resultBox(String label) {
        LinearLayout box = vertical();
        box.setBackground(round(0xFFEAF5FC, 12));
        box.setPadding(dp(12), dp(6), dp(12), dp(6));
        box.addView(text(label, 11, INK, false));
        box.addView(text("--", 22, INK, true));
        return box;
    }

    private View buildPause() {
        FrameLayout layer = new FrameLayout(this);
        layer.setBackgroundColor(0x880B1F2E);
        layer.setClickable(true);
        LinearLayout card = vertical();
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(round(Color.WHITE, 24));
        card.setPadding(dp(24), dp(18), dp(24), dp(18));
        card.addView(text("ポーズ中", 26, INK, true));
        TextView resume = button("再開", ORANGE);
        resume.setOnClickListener(v -> { audio.click(); setPaused(false); });
        card.addView(resume, fillWTop(12));
        TextView title = button("タイトルへ", NAVY);
        title.setOnClickListener(v -> goTitle());
        card.addView(title, fillWTop(10));
        layer.addView(card, new FrameLayout.LayoutParams(dp(280), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        layer.setVisibility(View.GONE);
        return layer;
    }

    // ------------------------------------------------------------------ helpers

    private TextView button(String label, int color) {
        TextView b = text(label, 18, Color.WHITE, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(round(color, 14));
        b.setPadding(dp(10), dp(9), dp(10), dp(9));
        b.setMinHeight(dp(44));
        return b;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * uiScale);
        t.setTextColor(color);
        t.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        t.setIncludeFontPadding(false);
        return t;
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private LinearLayout vertical() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout horizontal() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams fillW() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams fillWTop(int topDp) {
        LinearLayout.LayoutParams lp = fillW();
        lp.topMargin = dp(topDp);
        return lp;
    }

    private int dp(float v) {
        return Math.round(v * uiScale * getResources().getDisplayMetrics().density);
    }

    /** Course progress bar with checkpoint ticks and a goal flag. */
    static final class ProgressView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float value;

        ProgressView(Context c) { super(c); }

        void set(float v, float ignored) {
            v = Math.max(0, Math.min(1, v));
            if (Math.abs(v - value) > 0.0005f) { value = v; invalidate(); }
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float h = 10 * d, top = (getHeight() - h) / 2f, flag = 20 * d, w = getWidth() - flag - 6 * d;
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x8010324A);
            r.set(0, top, w, top + h);
            c.drawRoundRect(r, h / 2, h / 2, paint);
            paint.setColor(YELLOW);
            r.set(0, top, Math.max(h, w * value), top + h);
            c.drawRoundRect(r, h / 2, h / 2, paint);
            paint.setColor(Color.WHITE);
            for (float cp : Course.CHECKPOINTS) {
                float x = w * cp / Course.LENGTH;
                c.drawRect(x - 1.5f * d, top - 3 * d, x + 1.5f * d, top + h + 3 * d, paint);
            }
            paint.setColor(ORANGE);
            r.set(getWidth() - flag, (getHeight() - flag) / 2f, getWidth(), (getHeight() + flag) / 2f);
            c.drawRoundRect(r, 6 * d, 6 * d, paint);
            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * d);
            paint.setPathEffect(new DashPathEffect(new float[]{3 * d, 3 * d}, 0));
            c.drawLine(r.left + 5 * d, r.centerY(), r.right - 5 * d, r.centerY(), paint);
        }
    }
}
