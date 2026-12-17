package dev.triksik.weararcade;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.Random;

/**
 * Pocket Arcade: a tiny mini-games hub for Wear OS (3.5 / API 30 and up,
 * works back to API 26). One Activity, one Canvas view, zero dependencies.
 *
 * Everything is laid out in "unit space": 100 units across the smaller
 * screen dimension, origin at screen centre. That makes the same code
 * fit round and square watches of any size with no device-specific code.
 */
public class MainActivity extends Activity {
    private ArcadeView view;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view = new ArcadeView(this);
        setContentView(view);
    }

    @Override
    protected void onResume() {
        super.onResume();
        view.setRunning(true);
    }

    @Override
    protected void onPause() {
        view.setRunning(false);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        view.shutdownNet();
        super.onDestroy();
    }

    /** Runtime Bluetooth permissions, requested when multiplayer opens. */
    void requestBluetoothPermissions() {
        java.util.List<String> needed = new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            needed.add("android.permission.BLUETOOTH_SCAN");
            needed.add("android.permission.BLUETOOTH_CONNECT");
            needed.add("android.permission.BLUETOOTH_ADVERTISE");
        } else {
            needed.add("android.permission.ACCESS_FINE_LOCATION");
        }
        java.util.List<String> missing = new java.util.ArrayList<>();
        for (String perm : needed) {
            if (checkSelfPermission(perm)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                missing.add(perm);
            }
        }
        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]), 42);
        }
    }

    @Override
    public void onBackPressed() {
        if (!view.goBack()) super.onBackPressed();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // Stem buttons on some watches act as "back to menu" too.
        if (keyCode == KeyEvent.KEYCODE_STEM_1 || keyCode == KeyEvent.KEYCODE_STEM_2) {
            if (view.goBack()) return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}

class ArcadeView extends View {
    // Screens
    private static final int MENU = 0, FLAPPY = 1, SNAKE = 2, BREAKOUT = 3, TAP = 4, MP = 5,
            G2048 = 6, SIMON = 7, WHACK = 8, PONG = 9, CATCH = 10, MINES = 11,
            BLOCKS = 12, ASTEROIDS = 13, REACTION = 14, NUMBERS = 15, PAIRS = 16,
            SLICE = 17, STACK = 18, DODGE = 19;
    // Per-game state
    private static final int READY = 0, PLAY = 1, OVER = 2;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Random random = new Random();
    private final SharedPreferences prefs;
    private final Vibrator vibrator;

    private float w, h, cx, cy, u; // u = one unit in px (min dimension / 100)
    private int screen = MENU;
    private int menuSel = 0;
    private int state = READY;
    private int score = 0;
    private long overAt = 0;
    private float time = 0f;

    // Multiplayer
    private final MpNet net;
    private static final int MP_HOME = 0, MP_HOST_LOBBY = 1, MP_JOIN_LIST = 2,
            MP_CLIENT_LOBBY = 3, MP_WAITING = 4, MP_RESULTS = 5;
    private int mpStage = MP_HOME;
    private int mpGameChoice = FLAPPY;
    private boolean mpRace = false;
    private boolean finishSent = false;
    private long raceStartAt = 0;
    private float stateSendAcc = 0f;
    private static final int[] PLAYER_COLORS = {
            0xFFFFD54F, 0xFF8BC34A, 0xFF42A5F5, 0xFFEC407A, 0xFFFF9800, 0xFFAB47BC};
    // race games are RACE_IDS; keys come from GAME_KEYS

    // Seeded sequences for races (identical on every watch)
    private long rngState = 1;
    private final float[] seededGaps = new float[256];
    private final float[][] seededTargets = new float[256][2];
    private final int[][] seededFoods = new int[256][2];
    private final float[] seededLaunch = new float[256];
    private long seqRngState = 1;

    /** Next float for new games: seeded LCG on demand in races (matches
     *  the AsteroidOS side exactly, no wrap-around), random otherwise. */
    private float nextGameFloat() {
        if (!mpRace) return random.nextFloat();
        seqRngState = (seqRngState * 1664525L + 1013904223L) & 0xFFFFFFFFL;
        return (seqRngState >> 8) / 16777216f;
    }
    private int gapIdx = 0, targetIdx = 0, foodIdx = 0, launchIdx = 0;

    private boolean running = false;
    private long lastNs = 0;
    private final Runnable loop = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            long now = System.nanoTime();
            float dt = lastNs == 0 ? 0.016f : (now - lastNs) / 1e9f;
            lastNs = now;
            if (dt > 0.05f) dt = 0.05f;
            time += dt;
            update(dt);
            invalidate();
            postDelayed(this, 16);
        }
    };

    ArcadeView(Context context) {
        super(context);
        prefs = context.getSharedPreferences("arcade", Context.MODE_PRIVATE);
        net = new MpNet(context, Build.MODEL);
        vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        setFocusable(true);
        setFocusableInTouchMode(true);
        requestFocus();
    }

    void setRunning(boolean run) {
        if (run == running) return;
        running = run;
        lastNs = 0;
        if (run) post(loop);
        else removeCallbacks(loop);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        setRunning(true);
    }

    @Override
    protected void onDetachedFromWindow() {
        setRunning(false);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldw, int oldh) {
        w = width;
        h = height;
        cx = w / 2f;
        cy = h / 2f;
        u = Math.min(w, h) / 100f;
    }

    boolean goBack() {
        if (screen == MENU) return false;
        if (screen == MP || mpRace) {
            net.leave();
            net.stop();
            mpRace = false;
        }
        screen = MENU;
        return true;
    }

    // ---------- helpers ----------
    private float X(float unitX) { return cx + unitX * u; }
    private float Y(float unitY) { return cy + unitY * u; }

    private void fill(int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
    }

    private void circle(Canvas c, float ux, float uy, float r, int color) {
        fill(color);
        c.drawCircle(X(ux), Y(uy), r * u, paint);
    }

    private void roundRect(Canvas c, float left, float top, float right, float bottom,
                           float radius, int color) {
        fill(color);
        rect.set(X(left), Y(top), X(right), Y(bottom));
        c.drawRoundRect(rect, radius * u, radius * u, paint);
    }

    private void text(Canvas c, String s, float ux, float uy, float size,
                      int color, Paint.Align align, boolean bold) {
        textPaint.setColor(color);
        textPaint.setTextSize(size * u);
        textPaint.setTextAlign(align);
        textPaint.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        c.drawText(s, X(ux), Y(uy), textPaint);
    }

    private void buzz(long ms) {
        try {
            if (vibrator != null && vibrator.hasVibrator()) {
                vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            }
        } catch (Exception ignored) {
        }
    }

    private String bestKey(int game) {
        return "best_" + GAME_KEYS[game];
    }

    private int best(int game) {
        return prefs.getInt(bestKey(game), 0);
    }

    private void gameOver() {
        state = OVER;
        overAt = SystemClock.uptimeMillis();
        if (score > best(screen)) {
            prefs.edit().putInt(bestKey(screen), score).apply();
        }
        buzz(120);
        if (mpRace && !finishSent) {
            finishSent = true;
            net.sendFinish(score);
        }
    }

    private void startGame(int game) {
        screen = game;
        score = 0;
        state = READY;
        switch (game) {
            case FLAPPY: resetFlappy(); break;
            case SNAKE: resetSnake(); break;
            case BREAKOUT: resetBreakout(); break;
            case TAP: resetTap(); break;
            case G2048: reset2048(); break;
            case SIMON: resetSimon(); break;
            case WHACK: resetWhack(); break;
            case PONG: resetPong(); break;
            case CATCH: resetCatch(); break;
            case MINES: resetMines(); break;
            case BLOCKS: resetBlocks(); break;
            case ASTEROIDS: resetAsteroids(); break;
            case REACTION: resetReaction(); break;
            case NUMBERS: resetNumbers(); break;
            case PAIRS: resetPairs(); break;
            case SLICE: resetSlice(); break;
            case STACK: resetStack(); break;
            case DODGE: resetDodge(); break;
        }
    }

    // ---------- update ----------
    private void update(float dt) {
        pollMultiplayer(dt);
        switch (screen) {
            case FLAPPY: updateFlappy(dt); break;
            case SNAKE: updateSnake(dt); break;
            case BREAKOUT: updateBreakout(dt); break;
            case TAP: updateTap(dt); break;
            case G2048: update2048(dt); break;
            case SIMON: updateSimon(dt); break;
            case WHACK: updateWhack(dt); break;
            case PONG: updatePong(dt); break;
            case CATCH: updateCatch(dt); break;
            case BLOCKS: updateBlocks(dt); break;
            case ASTEROIDS: updateAsteroids(dt); break;
            case REACTION: updateReaction(dt); break;
            case NUMBERS: updateNumbers(dt); break;
            case PAIRS: updatePairs(dt); break;
            case SLICE: updateSlice(dt); break;
            case STACK: updateStack(dt); break;
            case DODGE: updateDodge(dt); break;
        }
    }

    // ---------- draw ----------
    @Override
    protected void onDraw(Canvas c) {
        if (u == 0) return;
        switch (screen) {
            case MENU: drawMenu(c); break;
            case FLAPPY: drawFlappy(c); break;
            case SNAKE: drawSnake(c); break;
            case BREAKOUT: drawBreakout(c); break;
            case TAP: drawTap(c); break;
            case G2048: draw2048(c); break;
            case SIMON: drawSimon(c); break;
            case WHACK: drawWhack(c); break;
            case PONG: drawPong(c); break;
            case CATCH: drawCatch(c); break;
            case MINES: drawMines(c); break;
            case BLOCKS: drawBlocks(c); break;
            case ASTEROIDS: drawAsteroids(c); break;
            case REACTION: drawReaction(c); break;
            case NUMBERS: drawNumbers(c); break;
            case PAIRS: drawPairs(c); break;
            case SLICE: drawSlice(c); break;
            case STACK: drawStack(c); break;
            case DODGE: drawDodge(c); break;
            case MP: drawMp(c); break;
        }
        if (mpRace && screen != MP && screen != MENU) drawLeaderboard(c);
        if (screen != MENU) drawBackButton(c);
    }

    private void drawBackButton(Canvas c) {
        circle(c, -31, -31, 6.5f, 0x66000000);
        text(c, "‹", -31, -28.2f, 9, Color.WHITE, Paint.Align.CENTER, true);
    }

    private void drawOverlay(Canvas c, String title, String hint) {
        fill(0xAA000000);
        c.drawRect(0, 0, w, h, paint);
        roundRect(c, -32, -20, 32, 20, 6, 0xFF1C1C28);
        text(c, title, 0, -11, 8, Color.WHITE, Paint.Align.CENTER, true);
        text(c, String.valueOf(score), 0, 2, 13, 0xFFFFD54F, Paint.Align.CENTER, true);
        text(c, "Best " + Math.max(best(screen), score), 0, 9.5f, 5,
                0xFFB0B0C0, Paint.Align.CENTER, false);
        text(c, hint, 0, 16.5f, 4.6f, 0xFF8E8EA8, Paint.Align.CENTER, false);
    }

    // ---------- menu ----------
    private static final String[] GAME_NAMES = {
            "Multiplayer", "Flappy", "Snake", "Breakout", "Tap Rush", "2048",
            "Simon", "Whack-a-Mole", "Pong", "Star Catch", "Mines", "Blocks", "Asteroids",
            "Reaction", "Number Rush", "Memory Pairs", "Fruit Slice", "Stack", "Lane Dodge"};
    private static final int[] GAME_IDS = {
            MP, FLAPPY, SNAKE, BREAKOUT, TAP, G2048, SIMON, WHACK, PONG, CATCH,
            MINES, BLOCKS, ASTEROIDS, REACTION, NUMBERS, PAIRS, SLICE, STACK, DODGE};
    private static final int[] GAME_COLORS = {
            0xFF7D5A2E, 0xFF2E7D6B, 0xFF33691E, 0xFF4A2E7D, 0xFF7D2E4A, 0xFF7D6B2E,
            0xFF2E4A7D, 0xFF5A7D2E, 0xFF2E7D7D, 0xFF6B2E7D, 0xFF555566, 0xFF7D2E2E, 0xFF33334A,
            0xFF7D2E2E, 0xFF2E5A7D, 0xFF5A2E7D, 0xFF2E7D3A, 0xFF7D5A2E, 0xFF2E3A7D};
    // Indexed by game id; "" for MENU/MP.
    private static final String[] GAME_KEYS = {
            "", "flappy", "snake", "breakout", "tap", "", "2048", "simon",
            "whack", "pong", "catch", "mines", "blocks", "asteroids",
            "reaction", "numbers", "pairs", "slice", "stack", "dodge"};
    private static final int[] RACE_IDS = {FLAPPY, SNAKE, BREAKOUT, TAP, G2048, SIMON, WHACK, CATCH,
            REACTION, NUMBERS, PAIRS, SLICE};

    private float menuScroll = 0f;

    private float menuRowTop(int i) {
        return -30f + i * (11.3f + 1.8f) - menuScroll;
    }

    private float menuMaxScroll() {
        return Math.max(0f, GAME_NAMES.length * 13.1f - 68f);
    }

    private void drawMenu(Canvas c) {
        fill(0xFF0B0B14);
        c.drawRect(0, 0, w, h, paint);
        // subtle starfield dots
        for (int i = 0; i < 40; i++) {
            float sx = -48 + ((i * 37) % 96);
            float sy = -48 + ((i * 53) % 96);
            circle(c, sx, sy, 0.35f, 0xFF2A2A44);
        }
        text(c, "POCKET ARCADE", 0, -36.5f, 6, Color.WHITE, Paint.Align.CENTER, true);

        for (int i = 0; i < GAME_NAMES.length; i++) {
            float top = menuRowTop(i);
            if (top < -44f || top > 40f) continue;
            boolean sel = i == menuSel;
            roundRect(c, -34, top, 34, top + 11.3f, 5.6f,
                    sel ? GAME_COLORS[i] : 0xFF1A1A2A);
            drawMenuIcon(c, GAME_IDS[i], -24, top + 5.65f);
            text(c, GAME_NAMES[i], -15, top + 7.7f, 5.6f, Color.WHITE, Paint.Align.LEFT, true);
            int b = GAME_IDS[i] == MP ? 0 : best(GAME_IDS[i]);
            if (b > 0) {
                text(c, String.valueOf(b), 30, top + 7.7f, 5.2f,
                        0xFFFFD54F, Paint.Align.RIGHT, true);
            }
        }
        // title/hint bars mask rows scrolling underneath
        fill(0xFF0B0B14);
        rect.set(0, 0, w, Y(-31.5f));
        c.drawRect(rect, paint);
        rect.set(0, Y(37.5f), w, h);
        c.drawRect(rect, paint);
        text(c, "POCKET ARCADE", 0, -36.5f, 6, Color.WHITE, Paint.Align.CENTER, true);
        text(c, menuScroll < menuMaxScroll() - 1 ? "scroll for more" : "tap a game",
                0, 43.5f, 3.8f, 0xFF6E6E88, Paint.Align.CENTER, false);
    }

    private void drawMenuIcon(Canvas c, int game, float x, float y) {
        switch (game) {
            case FLAPPY:
                circle(c, x, y, 3.6f, 0xFFFFD54F);
                circle(c, x + 1.4f, y - 1.2f, 1.1f, Color.WHITE);
                circle(c, x + 1.8f, y - 1.2f, 0.55f, Color.BLACK);
                fill(0xFFFF8F00);
                rect.set(X(x + 2.8f), Y(y - 0.4f), X(x + 5.2f), Y(y + 1.2f));
                c.drawRect(rect, paint);
                break;
            case SNAKE:
                for (int i = 0; i < 4; i++) {
                    roundRect(c, x - 4 + i * 2.6f, y - 1.6f, x - 1.6f + i * 2.6f, y + 1.6f,
                            1.2f, i == 3 ? 0xFF8BC34A : 0xFF558B2F);
                }
                break;
            case BREAKOUT:
                int[] cols = {0xFFEF5350, 0xFFFFCA28, 0xFF42A5F5};
                for (int i = 0; i < 3; i++) {
                    roundRect(c, x - 4.5f + i * 3.2f, y - 3.4f, x - 1.8f + i * 3.2f, y - 1.2f,
                            0.6f, cols[i]);
                }
                roundRect(c, x - 3, y + 2.2f, x + 3, y + 3.6f, 0.7f, Color.WHITE);
                circle(c, x + 0.8f, y + 0.4f, 1f, Color.WHITE);
                break;
            case MP:
                circle(c, x - 2.2f, y - 1f, 2.2f, 0xFFFFD54F);
                circle(c, x + 2.4f, y - 1f, 2.2f, 0xFF42A5F5);
                circle(c, x, y + 2.4f, 2.2f, 0xFFEC407A);
                break;
            case G2048:
                roundRect(c, x - 4, y - 4, x + 4, y + 4, 1.5f, 0xFFEDC22E);
                text(c, "2", x, y + 2.2f, 6, Color.WHITE, Paint.Align.CENTER, true);
                break;
            case SIMON:
                circle(c, x - 2.2f, y - 2.2f, 2.2f, 0xFFEF5350);
                circle(c, x + 2.2f, y - 2.2f, 2.2f, 0xFF42A5F5);
                circle(c, x - 2.2f, y + 2.2f, 2.2f, 0xFFFFCA28);
                circle(c, x + 2.2f, y + 2.2f, 2.2f, 0xFF66BB6A);
                break;
            case WHACK:
                circle(c, x, y + 1, 3.6f, 0xFF8D6E63);
                circle(c, x - 1.3f, y - 0.6f, 0.55f, Color.BLACK);
                circle(c, x + 1.3f, y - 0.6f, 0.55f, Color.BLACK);
                circle(c, x, y + 1.2f, 0.8f, 0xFFFFAB91);
                break;
            case PONG:
                roundRect(c, x - 4.5f, y - 3, x - 3, y + 3, 0.7f, Color.WHITE);
                roundRect(c, x + 3, y - 3, x + 4.5f, y + 3, 0.7f, Color.WHITE);
                circle(c, x, y, 1.2f, Color.WHITE);
                break;
            case CATCH:
                text(c, "★", x, y + 2.6f, 8, 0xFFFFD54F, Paint.Align.CENTER, true);
                break;
            case MINES:
                circle(c, x, y, 3.2f, 0xFF42424E);
                circle(c, x - 1, y - 1, 0.9f, 0xFFB0B0C0);
                break;
            case BLOCKS:
                roundRect(c, x - 4, y - 1, x - 1, y + 2, 0.5f, 0xFFAB47BC);
                roundRect(c, x - 1, y - 1, x + 2, y + 2, 0.5f, 0xFFAB47BC);
                roundRect(c, x - 2.5f, y - 4, x + 0.5f, y - 1, 0.5f, 0xFFAB47BC);
                break;
            case ASTEROIDS:
                circle(c, x + 1.5f, y - 1.5f, 2.8f, 0xFF8D8DA3);
                circle(c, x - 2.5f, y + 2.5f, 1.8f, 0xFF6E6E88);
                break;
            case REACTION:
                circle(c, x, y, 4f, 0xFF2E7D32);
                text(c, "!", x, y + 2.4f, 6.5f, Color.WHITE, Paint.Align.CENTER, true);
                break;
            case NUMBERS:
                roundRect(c, x - 4.2f, y - 4.2f, x + 4.2f, y + 4.2f, 1.5f, 0xFF26263A);
                text(c, "7", x, y + 2.4f, 6.5f, 0xFFFFD54F, Paint.Align.CENTER, true);
                break;
            case PAIRS:
                roundRect(c, x - 4.6f, y - 3.6f, x - 0.4f, y + 3.6f, 1.2f, 0xFF2E4A7D);
                roundRect(c, x + 0.4f, y - 3.6f, x + 4.6f, y + 3.6f, 1.2f, 0xFFF2F2F7);
                circle(c, x + 2.5f, y, 1.6f, 0xFFEF5350);
                break;
            case SLICE:
                circle(c, x - 1.2f, y + 0.6f, 3.6f, 0xFFFF9800);
                circle(c, x + 2.6f, y - 2.8f, 2f, 0xFFEF5350);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(0.9f * u);
                paint.setColor(Color.WHITE);
                c.drawLine(X(x - 4.6f), Y(y + 4.4f), X(x + 4.8f), Y(y - 4.6f), paint);
                break;
            case STACK:
                roundRect(c, x - 4.6f, y + 1.6f, x + 4.6f, y + 4.2f, 0.8f, 0xFF42A5F5);
                roundRect(c, x - 3.4f, y - 1.2f, x + 3.4f, y + 1.4f, 0.8f, 0xFF66BB6A);
                roundRect(c, x - 2.2f, y - 4f, x + 2.2f, y - 1.4f, 0.8f, 0xFFFFCA28);
                break;
            case DODGE:
                roundRect(c, x - 3.2f, y - 4.6f, x + 3.2f, y + 4.6f, 1.6f, 0xFF42A5F5);
                roundRect(c, x - 2.2f, y - 2f, x + 2.2f, y + 1.8f, 1f, 0xFF1C2A3A);
                break;
            case TAP:
                circle(c, x, y, 4f, 0xFFEF5350);
                circle(c, x, y, 2.6f, Color.WHITE);
                circle(c, x, y, 1.3f, 0xFFEF5350);
                break;
        }
    }

    // ---------- Flappy ----------
    private float birdY, birdVel;
    private final ArrayList<float[]> pipes = new ArrayList<>(); // {x, gapY, scored}
    private static final float BIRD_X = -18f, BIRD_R = 4.2f, PIPE_W = 15f, GROUND_Y = 44f;

    private void resetFlappy() {
        birdY = 0;
        birdVel = 0;
        pipes.clear();
        pipes.add(new float[]{28f, randomGapY(), 0});
        pipes.add(new float[]{80f, randomGapY(), 0});
    }

    private float randomGapY() {
        if (mpRace) return seededGaps[gapIdx++ % seededGaps.length];
        return -22f + random.nextFloat() * 44f;
    }

    private float flappyGap() {
        return Math.max(27f, 34f - score * 0.35f);
    }

    private void flap() {
        if (state == READY) state = PLAY;
        if (state == PLAY) birdVel = -62f;
    }

    private void updateFlappy(float dt) {
        if (state == READY) {
            birdY = (float) Math.sin(time * 3.2f) * 2.5f;
            return;
        }
        if (state != PLAY) return;
        birdVel += 175f * dt;
        birdY += birdVel * dt;
        if (birdY < -45f) { birdY = -45f; birdVel = 0; }

        float speed = Math.min(47f, 34f + score * 0.45f);
        float gap = flappyGap();
        for (float[] pipe : pipes) {
            pipe[0] -= speed * dt;
            if (pipe[2] == 0 && pipe[0] + PIPE_W < BIRD_X) {
                pipe[2] = 1;
                score++;
                buzz(18);
            }
            // collision: circle vs top and bottom pipe rects
            if (circleRect(BIRD_X, birdY, BIRD_R - 0.5f, pipe[0], -60, pipe[0] + PIPE_W, pipe[1] - gap / 2f)
                    || circleRect(BIRD_X, birdY, BIRD_R - 0.5f, pipe[0], pipe[1] + gap / 2f, pipe[0] + PIPE_W, GROUND_Y)) {
                gameOver();
                return;
            }
        }
        if (!pipes.isEmpty() && pipes.get(0)[0] + PIPE_W < -55f) {
            pipes.remove(0);
            float lastX = pipes.get(pipes.size() - 1)[0];
            pipes.add(new float[]{lastX + 52f, randomGapY(), 0});
        }
        if (birdY + BIRD_R >= GROUND_Y) {
            birdY = GROUND_Y - BIRD_R;
            gameOver();
        }
    }

    private boolean circleRect(float cxu, float cyu, float r,
                               float left, float top, float right, float bottom) {
        float nx = Math.max(left, Math.min(cxu, right));
        float ny = Math.max(top, Math.min(cyu, bottom));
        float dx = cxu - nx, dy = cyu - ny;
        return dx * dx + dy * dy < r * r;
    }

    private void drawFlappy(Canvas c) {
        fill(0xFF4EC0CA);
        c.drawRect(0, 0, w, h, paint);
        // clouds drifting
        for (int i = 0; i < 4; i++) {
            float cloudX = 55 - ((time * 4f + i * 31f) % 115f);
            float cloudY = -36 + i * 9f;
            circle(c, cloudX, cloudY, 4.5f, 0xCCFFFFFF);
            circle(c, cloudX + 4.5f, cloudY + 0.8f, 3.4f, 0xCCFFFFFF);
            circle(c, cloudX - 4.5f, cloudY + 0.8f, 3.2f, 0xCCFFFFFF);
        }
        float gap = flappyGap();
        for (float[] pipe : pipes) {
            drawPipe(c, pipe[0], -55, pipe[1] - gap / 2f, true);
            drawPipe(c, pipe[0], pipe[1] + gap / 2f, GROUND_Y, false);
        }
        // ground
        fill(0xFFDED895);
        rect.set(0, Y(GROUND_Y), w, h);
        c.drawRect(rect, paint);
        fill(0xFF74BF2E);
        rect.set(0, Y(GROUND_Y), w, Y(GROUND_Y + 2.2f));
        c.drawRect(rect, paint);

        // ghost birds of other racers
        if (mpRace) {
            for (MpNet.Player p : net.rosterList()) {
                if (p.slot == net.mySlot || !p.alive) continue;
                int color = PLAYER_COLORS[Math.max(0, Math.min(5, p.slot))];
                circle(c, BIRD_X - 3 + p.slot * 1.4f, p.aux / 10f, BIRD_R * 0.92f,
                        (color & 0x00FFFFFF) | 0x88000000);
            }
        }
        // bird, tilted by velocity
        c.save();
        c.translate(X(BIRD_X), Y(birdY));
        float tilt = state == PLAY ? Math.max(-28f, Math.min(72f, birdVel * 0.55f)) : 0f;
        c.rotate(tilt);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFD54F);
        c.drawCircle(0, 0, BIRD_R * u, paint);
        paint.setColor(0xFFFFF3C4); // belly
        c.drawCircle(0.8f * u, 1.6f * u, 2.6f * u, paint);
        paint.setColor(0xFFFFB300); // wing
        float wingY = (float) Math.sin(time * 18f) * 0.9f;
        rect.set(-3.4f * u, (-0.6f + wingY) * u, 0.6f * u, (2f + wingY) * u);
        c.drawOval(rect, paint);
        paint.setColor(Color.WHITE); // eye
        c.drawCircle(1.9f * u, -1.5f * u, 1.5f * u, paint);
        paint.setColor(Color.BLACK);
        c.drawCircle(2.4f * u, -1.5f * u, 0.75f * u, paint);
        paint.setColor(0xFFFF8F00); // beak
        rect.set(3.2f * u, -0.3f * u, 6f * u, 1.5f * u);
        c.drawOval(rect, paint);
        c.restore();

        text(c, String.valueOf(score), 0, -34, 11, Color.WHITE, Paint.Align.CENTER, true);
        if (state == READY) {
            text(c, "Tap to flap", 0, 16, 6, Color.WHITE, Paint.Align.CENTER, true);
        } else if (state == OVER) {
            drawOverlay(c, "Game over", mpRace ? "tap for standings" : "tap to retry");
        }
    }

    private void drawPipe(Canvas c, float x, float top, float bottom, boolean capAtBottom) {
        if (bottom - top <= 0) return;
        fill(0xFF5DBB2E);
        rect.set(X(x), Y(top), X(x + PIPE_W), Y(bottom));
        c.drawRect(rect, paint);
        fill(0xFF74D63E); // highlight stripe
        rect.set(X(x + 1.6f), Y(top), X(x + 4.6f), Y(bottom));
        c.drawRect(rect, paint);
        float capY = capAtBottom ? bottom - 5f : top;
        roundRect(c, x - 1.2f, capY, x + PIPE_W + 1.2f, capY + 5f, 1f, 0xFF4DA324);
        fill(0xFF74D63E);
        rect.set(X(x + 0.4f), Y(capY + 0.6f), X(x + 3.4f), Y(capY + 4.4f));
        c.drawRect(rect, paint);
    }

    // ---------- Snake ----------
    private static final int SNAKE_N = 15;
    private static final float SNAKE_TOP = -33f, SNAKE_SIZE = 74f;
    private final ArrayList<int[]> snake = new ArrayList<>();
    private final ArrayList<int[]> dirQueue = new ArrayList<>();
    private int[] snakeDir = {1, 0};
    private int[] food = {11, 7};
    private float snakeAcc = 0f;

    private void resetSnake() {
        snake.clear();
        dirQueue.clear();
        snakeDir = new int[]{1, 0};
        for (int i = 0; i < 4; i++) snake.add(new int[]{7 - i, 7});
        snakeAcc = 0;
        spawnFood();
    }

    private void spawnFood() {
        while (true) {
            int fx, fy;
            if (mpRace) {
                // One sequence step per food; if the seeded cell is
                // under the snake, scan forward for a free cell
                // (same rule as AsteroidOS, keeps races in sync).
                int[] f = seededFoods[foodIdx++ % seededFoods.length];
                for (int n = 0; n < SNAKE_N * SNAKE_N; n++) {
                    int idx = (f[1] * SNAKE_N + f[0] + n) % (SNAKE_N * SNAKE_N);
                    int cx2 = idx % SNAKE_N, cy2 = idx / SNAKE_N;
                    boolean onSnake = false;
                    for (int[] seg : snake) {
                        if (seg[0] == cx2 && seg[1] == cy2) { onSnake = true; break; }
                    }
                    if (!onSnake) {
                        food = new int[]{cx2, cy2};
                        return;
                    }
                }
                return;
            } else {
                fx = random.nextInt(SNAKE_N);
                fy = random.nextInt(SNAKE_N);
            }
            boolean onSnake = false;
            for (int[] s : snake) if (s[0] == fx && s[1] == fy) { onSnake = true; break; }
            if (!onSnake) { food = new int[]{fx, fy}; return; }
        }
    }

    private void queueDir(int dx, int dy) {
        int[] last = dirQueue.isEmpty() ? snakeDir : dirQueue.get(dirQueue.size() - 1);
        if ((dx == -last[0] && dy == -last[1]) || (dx == last[0] && dy == last[1])) return;
        if (dirQueue.size() < 3) dirQueue.add(new int[]{dx, dy});
        if (state == READY && !inCountdown()) state = PLAY;
    }

    private void updateSnake(float dt) {
        if (state != PLAY) return;
        snakeAcc += dt;
        float interval = Math.max(0.085f, 0.165f - score * 0.004f);
        while (snakeAcc >= interval && state == PLAY) {
            snakeAcc -= interval;
            stepSnake();
        }
    }

    private void stepSnake() {
        if (!dirQueue.isEmpty()) snakeDir = dirQueue.remove(0);
        int[] head = snake.get(0);
        int nx = head[0] + snakeDir[0];
        int ny = head[1] + snakeDir[1];
        boolean eats = nx == food[0] && ny == food[1];
        if (nx < 0 || ny < 0 || nx >= SNAKE_N || ny >= SNAKE_N) { gameOver(); return; }
        int checkLen = eats ? snake.size() : snake.size() - 1;
        for (int i = 0; i < checkLen; i++) {
            int[] s = snake.get(i);
            if (s[0] == nx && s[1] == ny) { gameOver(); return; }
        }
        snake.add(0, new int[]{nx, ny});
        if (eats) {
            score++;
            buzz(15);
            spawnFood();
        } else {
            snake.remove(snake.size() - 1);
        }
    }

    private void drawSnake(Canvas c) {
        fill(0xFF0E1A0E);
        c.drawRect(0, 0, w, h, paint);
        float cell = SNAKE_SIZE / SNAKE_N;
        float left = -SNAKE_SIZE / 2f;
        roundRect(c, left - 1.5f, SNAKE_TOP - 1.5f, left + SNAKE_SIZE + 1.5f,
                SNAKE_TOP + SNAKE_SIZE + 1.5f, 3, 0xFF16281A);
        // checkerboard
        for (int gy = 0; gy < SNAKE_N; gy++) {
            for (int gx = 0; gx < SNAKE_N; gx++) {
                if ((gx + gy) % 2 == 0) continue;
                fill(0xFF1B3320);
                rect.set(X(left + gx * cell), Y(SNAKE_TOP + gy * cell),
                        X(left + (gx + 1) * cell), Y(SNAKE_TOP + (gy + 1) * cell));
                c.drawRect(rect, paint);
            }
        }
        // food
        float fx = left + (food[0] + 0.5f) * cell;
        float fy = SNAKE_TOP + (food[1] + 0.5f) * cell;
        float pulse = 1f + (float) Math.sin(time * 6f) * 0.12f;
        circle(c, fx, fy, cell * 0.38f * pulse, 0xFFEF5350);
        circle(c, fx - cell * 0.13f, fy - cell * 0.15f, cell * 0.11f, 0xFFFFCDD2);
        // snake, tail first so the head draws on top
        for (int i = snake.size() - 1; i >= 0; i--) {
            int[] s = snake.get(i);
            float sx = left + s[0] * cell;
            float sy = SNAKE_TOP + s[1] * cell;
            float inset = i == 0 ? 0.25f : 0.45f;
            int color = i == 0 ? 0xFF9CCC65 : (i % 2 == 0 ? 0xFF689F38 : 0xFF558B2F);
            roundRect(c, sx + inset, sy + inset, sx + cell - inset, sy + cell - inset,
                    1.6f, color);
            if (i == 0) {
                float ex = sx + cell / 2f + snakeDir[0] * cell * 0.16f;
                float ey = sy + cell / 2f + snakeDir[1] * cell * 0.16f;
                float px = snakeDir[1] * cell * 0.2f;
                float py = snakeDir[0] * cell * 0.2f;
                circle(c, ex + px, ey + py, 0.62f, Color.WHITE);
                circle(c, ex - px, ey - py, 0.62f, Color.WHITE);
                circle(c, ex + px + snakeDir[0] * 0.3f, ey + py + snakeDir[1] * 0.3f, 0.32f, Color.BLACK);
                circle(c, ex - px + snakeDir[0] * 0.3f, ey - py + snakeDir[1] * 0.3f, 0.32f, Color.BLACK);
            }
        }
        text(c, String.valueOf(score), 0, -37, 7.5f, Color.WHITE, Paint.Align.CENTER, true);
        if (state == READY) {
            text(c, "Swipe to steer", 0, 48.5f, 4.6f, 0xFFA5D6A7, Paint.Align.CENTER, false);
        } else if (state == OVER) {
            drawOverlay(c, "Game over", "tap to retry");
        }
    }

    // ---------- Breakout ----------
    private static final int BRICK_ROWS = 4, BRICK_COLS = 6;
    private static final float FIELD_L = -38f, FIELD_R = 38f, FIELD_T = -40f;
    private static final float PADDLE_Y = 40f, PADDLE_W = 26f, BALL_R = 2.1f;
    private final boolean[][] bricks = new boolean[BRICK_ROWS][BRICK_COLS];
    private float paddleX, ballX, ballY, ballVX, ballVY;
    private int lives, level;

    private void resetBreakout() {
        lives = 3;
        level = 1;
        paddleX = 0;
        fillBricks();
        resetBall();
    }

    private void fillBricks() {
        for (int r = 0; r < BRICK_ROWS; r++)
            for (int col = 0; col < BRICK_COLS; col++)
                bricks[r][col] = true;
    }

    private void resetBall() {
        ballX = paddleX;
        ballY = PADDLE_Y - BALL_R - 1f;
        ballVX = 0;
        ballVY = 0;
        state = READY;
    }

    private void launchBall() {
        float speed = 52f + level * 5f;
        float roll = mpRace ? seededLaunch[launchIdx++ % seededLaunch.length]
                : random.nextFloat();
        float angle = (float) (-Math.PI / 2 + (roll - 0.5f) * 0.9f);
        ballVX = (float) Math.cos(angle) * speed;
        ballVY = (float) Math.sin(angle) * speed;
        state = PLAY;
    }

    private float brickLeft(int col) { return -37.5f + col * 12.5f; }
    private float brickTop(int row) { return -34f + row * 6.4f; }

    private void updateBreakout(float dt) {
        if (state == READY) {
            ballX = paddleX;
            ballY = PADDLE_Y - BALL_R - 1f;
            return;
        }
        if (state != PLAY) return;
        int steps = 4;
        float sdt = dt / steps;
        for (int s = 0; s < steps && state == PLAY; s++) {
            ballX += ballVX * sdt;
            ballY += ballVY * sdt;
            if (ballX < FIELD_L + BALL_R) { ballX = FIELD_L + BALL_R; ballVX = Math.abs(ballVX); }
            if (ballX > FIELD_R - BALL_R) { ballX = FIELD_R - BALL_R; ballVX = -Math.abs(ballVX); }
            if (ballY < FIELD_T + BALL_R) { ballY = FIELD_T + BALL_R; ballVY = Math.abs(ballVY); }

            // paddle
            if (ballVY > 0 && ballY + BALL_R >= PADDLE_Y && ballY < PADDLE_Y + 3f
                    && Math.abs(ballX - paddleX) <= PADDLE_W / 2f + BALL_R) {
                float offset = (ballX - paddleX) / (PADDLE_W / 2f);
                float speed = (float) Math.hypot(ballVX, ballVY);
                float angle = (float) (-Math.PI / 2 + offset * 1.05f);
                ballVX = (float) Math.cos(angle) * speed;
                ballVY = (float) Math.sin(angle) * speed;
                ballY = PADDLE_Y - BALL_R - 0.1f;
                buzz(10);
            }

            // bricks
            boolean anyLeft = false;
            for (int r = 0; r < BRICK_ROWS; r++) {
                for (int col = 0; col < BRICK_COLS; col++) {
                    if (!bricks[r][col]) continue;
                    anyLeft = true;
                    float bl = brickLeft(col), bt = brickTop(r);
                    if (circleRect(ballX, ballY, BALL_R, bl, bt, bl + 11.9f, bt + 5f)) {
                        bricks[r][col] = false;
                        score += 10;
                        buzz(12);
                        float overlapX = Math.min(ballX + BALL_R - bl, bl + 11.9f - (ballX - BALL_R));
                        float overlapY = Math.min(ballY + BALL_R - bt, bt + 5f - (ballY - BALL_R));
                        if (overlapX < overlapY) ballVX = ballX < bl + 5.95f ? -Math.abs(ballVX) : Math.abs(ballVX);
                        else ballVY = ballY < bt + 2.5f ? -Math.abs(ballVY) : Math.abs(ballVY);
                    }
                }
            }
            if (!anyLeft) {
                level++;
                fillBricks();
                resetBall();
                return;
            }
            if (ballY > 50f) {
                lives--;
                if (lives <= 0) {
                    gameOver();
                } else {
                    buzz(80);
                    resetBall();
                }
                return;
            }
        }
    }

    private void drawBreakout(Canvas c) {
        fill(0xFF0D0D1A);
        c.drawRect(0, 0, w, h, paint);
        int[] rowColors = {0xFFEF5350, 0xFFFF9800, 0xFFFFCA28, 0xFF66BB6A};
        for (int r = 0; r < BRICK_ROWS; r++) {
            for (int col = 0; col < BRICK_COLS; col++) {
                if (!bricks[r][col]) continue;
                float bl = brickLeft(col), bt = brickTop(r);
                roundRect(c, bl, bt, bl + 11.9f, bt + 5f, 1.2f, rowColors[r]);
            }
        }
        roundRect(c, paddleX - PADDLE_W / 2f, PADDLE_Y, paddleX + PADDLE_W / 2f,
                PADDLE_Y + 3.2f, 1.6f, 0xFF42A5F5);
        circle(c, ballX, ballY, BALL_R, Color.WHITE);
        text(c, String.valueOf(score), 0, -43, 6, Color.WHITE, Paint.Align.CENTER, true);
        for (int i = 0; i < lives; i++) {
            circle(c, 26 + i * 5.5f, -44.5f, 1.9f, 0xFFEF5350);
        }
        if (level > 1) {
            text(c, "Lv " + level, -28, -43, 4.6f, 0xFF9E9EB8, Paint.Align.CENTER, false);
        }
        if (state == READY) {
            text(c, "Drag to move · tap to launch", 0, 18, 4.8f,
                    0xFFB0B0C8, Paint.Align.CENTER, false);
        } else if (state == OVER) {
            drawOverlay(c, "Game over", "tap to retry");
        }
    }

    // ---------- Tap Rush ----------
    private float tapTimeLeft, targetX, targetY;
    private static final float TAP_DURATION = 30f;

    private void resetTap() {
        tapTimeLeft = TAP_DURATION;
        spawnTarget();
    }

    private float targetR() {
        return Math.max(5.5f, 9f - score * 0.09f);
    }

    private void spawnTarget() {
        if (mpRace) {
            float[] t = seededTargets[targetIdx++ % seededTargets.length];
            targetX = t[0];
            targetY = t[1];
            return;
        }
        double angle = random.nextDouble() * Math.PI * 2;
        double dist = random.nextDouble() * 30f;
        targetX = (float) (Math.cos(angle) * dist);
        targetY = 4f + (float) (Math.sin(angle) * dist * 0.92f);
    }

    private void updateTap(float dt) {
        if (state != PLAY) return;
        tapTimeLeft -= dt;
        if (tapTimeLeft <= 0) {
            tapTimeLeft = 0;
            gameOver();
        }
    }

    private void drawTap(Canvas c) {
        fill(0xFF160B12);
        c.drawRect(0, 0, w, h, paint);
        // timer ring
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.8f * u);
        paint.setColor(0xFF33202A);
        rect.set(X(-46), Y(-46), X(46), Y(46));
        c.drawArc(rect, 0, 360, false, paint);
        paint.setColor(tapTimeLeft < 6f ? 0xFFEF5350 : 0xFFEC407A);
        c.drawArc(rect, -90, -360f * tapTimeLeft / TAP_DURATION, false, paint);
        paint.setStyle(Paint.Style.FILL);

        if (state != OVER) {
            float pulse = 1f + (float) Math.sin(time * 7f) * 0.07f;
            float r = targetR() * pulse;
            circle(c, targetX, targetY, r, 0xFFEF5350);
            circle(c, targetX, targetY, r * 0.66f, Color.WHITE);
            circle(c, targetX, targetY, r * 0.34f, 0xFFEF5350);
        }
        text(c, String.valueOf(score), 0, -35, 10, Color.WHITE, Paint.Align.CENTER, true);
        if (state == READY) {
            text(c, "Tap the targets!", 0, 40, 5.5f, 0xFFF8BBD0, Paint.Align.CENTER, true);
            text(c, "30 seconds · tap to start", 0, 46.5f, 4.2f,
                    0xFFB08A9A, Paint.Align.CENTER, false);
        } else if (state == OVER) {
            drawOverlay(c, "Time!", "tap to retry");
        }
    }

    // ---------- 2048 ----------
    private final int[][] grid2048 = new int[4][4];
    private float time2048;

    private void reset2048() {
        for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) grid2048[y][x] = 0;
        time2048 = 90f;
        spawn2048();
        spawn2048();
    }

    private void spawn2048() {
        int empty = 0;
        for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) if (grid2048[y][x] == 0) empty++;
        if (empty == 0) return;
        int pick = (int) (nextGameFloat() * empty) % empty;
        int value = nextGameFloat() < 0.9f ? 2 : 4;
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                if (grid2048[y][x] == 0 && pick-- == 0) {
                    grid2048[y][x] = value;
                    return;
                }
            }
        }
    }

    private void move2048(int dx, int dy) {
        if (state == READY) state = PLAY;
        if (state != PLAY) return;
        boolean moved = false;
        // iterate from the leading edge
        for (int i = 0; i < 4; i++) {
            int[] line = new int[4];
            for (int j = 0; j < 4; j++) {
                int x = dx == 1 ? 3 - j : dx == -1 ? j : i;
                int y = dy == 1 ? 3 - j : dy == -1 ? j : i;
                line[j] = grid2048[y][x];
            }
            int[] merged = new int[4];
            int m = 0;
            for (int j = 0; j < 4; j++) {
                if (line[j] == 0) continue;
                if (m > 0 && merged[m - 1] == line[j] && merged[m - 1] > 0) {
                    merged[m - 1] = -merged[m - 1] * 2; // negative = just merged
                    score += -merged[m - 1];
                } else {
                    merged[m++] = line[j];
                }
            }
            for (int j = 0; j < 4; j++) {
                int x = dx == 1 ? 3 - j : dx == -1 ? j : i;
                int y = dy == 1 ? 3 - j : dy == -1 ? j : i;
                int v = Math.abs(merged[j]);
                if (grid2048[y][x] != v) moved = true;
                grid2048[y][x] = v;
            }
        }
        if (moved) {
            buzz(12);
            spawn2048();
            if (!canMove2048()) gameOver();
        }
    }

    private boolean canMove2048() {
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                if (grid2048[y][x] == 0) return true;
                if (x < 3 && grid2048[y][x] == grid2048[y][x + 1]) return true;
                if (y < 3 && grid2048[y][x] == grid2048[y + 1][x]) return true;
            }
        }
        return false;
    }

    private void update2048(float dt) {
        if (mpRace && state == PLAY) {
            time2048 -= dt;
            if (time2048 <= 0) {
                time2048 = 0;
                gameOver();
            }
        }
    }

    private void draw2048(Canvas c) {
        fill(0xFF1A140E);
        c.drawRect(0, 0, w, h, paint);
        float cell = 17.5f, left = -cell * 2, top = -cell * 2 + 4;
        int[] colors = {0xFF3A322A, 0xFFEEE4DA, 0xFFEDE0C8, 0xFFF2B179, 0xFFF59563,
                0xFFF67C5F, 0xFFF65E3B, 0xFFEDCF72, 0xFFEDCC61, 0xFFEDC850,
                0xFFEDC53F, 0xFFEDC22E};
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                int v = grid2048[y][x];
                int idx = v == 0 ? 0 : Math.min(11, Integer.numberOfTrailingZeros(v));
                roundRect(c, left + x * cell + 0.8f, top + y * cell + 0.8f,
                        left + (x + 1) * cell - 0.8f, top + (y + 1) * cell - 0.8f,
                        2, colors[idx]);
                if (v > 0) {
                    text(c, String.valueOf(v), left + (x + 0.5f) * cell,
                            top + (y + 0.5f) * cell + 2.4f, v < 100 ? 7 : v < 1000 ? 6 : 5,
                            v <= 4 ? 0xFF776E65 : Color.WHITE, Paint.Align.CENTER, true);
                }
            }
        }
        text(c, String.valueOf(score), 0, -38, 8, Color.WHITE, Paint.Align.CENTER, true);
        if (mpRace && state == PLAY) {
            text(c, String.valueOf((int) Math.ceil(time2048)), 30, -38, 6,
                    0xFFFFD54F, Paint.Align.CENTER, true);
        }
        if (state == READY) {
            text(c, "Swipe to merge", 0, 46, 4.6f, 0xFFC8B8A8, Paint.Align.CENTER, false);
        } else if (state == OVER) {
            drawOverlay(c, "Game over", mpRace ? "tap for standings" : "tap to retry");
        }
    }

    // ---------- Simon ----------
    private final ArrayList<Integer> simonSeq = new ArrayList<>();
    private int simonStep, simonFlashPad;
    private float simonTimer;
    private boolean simonShowing;
    private static final int[] SIMON_COLORS = {0xFFEF5350, 0xFF42A5F5, 0xFFFFCA28, 0xFF66BB6A};
    private static final int[] SIMON_DIM = {0xFF5A2222, 0xFF1E3A5A, 0xFF5A4A14, 0xFF24401F};

    private void resetSimon() {
        simonSeq.clear();
        simonStep = 0;
        simonFlashPad = -1;
        simonShowing = false;
        simonTimer = 0;
    }

    private void startSimonPlayback() {
        state = PLAY;
        simonSeq.add((int) (nextGameFloat() * 4) % 4);
        simonStep = 0;
        simonShowing = true;
        simonTimer = 0.55f;
        simonFlashPad = -1;
    }

    private void updateSimon(float dt) {
        if (state != PLAY) return;
        simonTimer -= dt;
        if (simonShowing) {
            if (simonTimer <= 0) {
                if (simonFlashPad >= 0) {
                    simonFlashPad = -1;
                    simonStep++;
                    simonTimer = 0.18f;
                } else if (simonStep < simonSeq.size()) {
                    simonFlashPad = simonSeq.get(simonStep);
                    simonTimer = Math.max(0.28f, 0.55f - simonSeq.size() * 0.02f);
                    buzz(20);
                } else {
                    simonShowing = false;
                    simonStep = 0;
                }
            }
        } else if (simonFlashPad >= 0 && simonTimer <= 0) {
            simonFlashPad = -1;
        }
    }

    private void simonTap(float ux, float uy) {
        if (simonShowing) return;
        int pad = (ux >= 0 ? 1 : 0) + (uy >= 4 ? 2 : 0);
        if (Math.abs(ux) > 34 || uy < -30 || uy > 38) return;
        simonFlashPad = pad;
        simonTimer = 0.25f;
        if (pad == simonSeq.get(simonStep)) {
            buzz(25);
            simonStep++;
            if (simonStep >= simonSeq.size()) {
                score = simonSeq.size();
                simonTimer = 0.7f;
                // brief pause, then next round via showing with step reset
                simonShowing = true;
                simonStep = 0;
                simonSeq.add((int) (nextGameFloat() * 4) % 4);
                simonFlashPad = -1;
            }
        } else {
            gameOver();
        }
    }

    private void drawSimon(Canvas c) {
        fill(0xFF0B0B14);
        c.drawRect(0, 0, w, h, paint);
        for (int i = 0; i < 4; i++) {
            float px = i % 2 == 0 ? -17 : 17;
            float py = i < 2 ? -13 : 21;
            boolean lit = simonFlashPad == i;
            roundRect(c, px - 15, py - 15, px + 15, py + 15, 6,
                    lit ? SIMON_COLORS[i] : SIMON_DIM[i]);
        }
        text(c, String.valueOf(score), 0, -38, 8, Color.WHITE, Paint.Align.CENTER, true);
        if (state == READY) {
            text(c, "Tap to start", 0, 46, 4.6f, 0xFF9E9EB8, Paint.Align.CENTER, false);
        } else if (state == PLAY) {
            text(c, simonShowing ? "Watch…" : "Your turn", 0, 46, 4.6f,
                    0xFF9E9EB8, Paint.Align.CENTER, false);
        } else if (state == OVER) {
            drawOverlay(c, "Wrong pad!", mpRace ? "tap for standings" : "tap to retry");
        }
    }

    // ---------- Whack-a-Mole ----------
    private int moleHole;
    private float moleTimer, whackTimeLeft;

    private void resetWhack() {
        whackTimeLeft = 30f;
        moleHole = -1;
        moleTimer = 0;
    }

    private float moleWindow() {
        return Math.max(0.45f, 0.9f - score * 0.015f);
    }

    private void updateWhack(float dt) {
        if (state != PLAY) return;
        whackTimeLeft -= dt;
        if (whackTimeLeft <= 0) {
            whackTimeLeft = 0;
            gameOver();
            return;
        }
        moleTimer -= dt;
        if (moleTimer <= 0) {
            moleHole = (int) (nextGameFloat() * 9) % 9;
            moleTimer = moleWindow();
        }
    }

    private void whackTap(float ux, float uy) {
        if (moleHole < 0) return;
        float hx = -24 + (moleHole % 3) * 24;
        float hy = -20 + (moleHole / 3) * 24;
        if (Math.hypot(ux - hx, uy - hy) <= 11f) {
            score++;
            buzz(20);
            moleHole = -1;
            moleTimer = 0.12f;
        }
    }

    private void drawWhack(Canvas c) {
        fill(0xFF12240F);
        c.drawRect(0, 0, w, h, paint);
        for (int i = 0; i < 9; i++) {
            float hx = -24 + (i % 3) * 24;
            float hy = -20 + (i / 3) * 24;
            circle(c, hx, hy + 3, 9.5f, 0xFF2E1F14);
            if (i == moleHole && state == PLAY) {
                float pop = Math.min(1f, moleTimer / 0.15f);
                circle(c, hx, hy + 3 - 5 * pop, 7.5f, 0xFF8D6E63);
                circle(c, hx - 2.6f, hy - 3.5f * pop, 1f, Color.BLACK);
                circle(c, hx + 2.6f, hy - 3.5f * pop, 1f, Color.BLACK);
                circle(c, hx, hy + 1.5f - 4 * pop, 1.6f, 0xFFFFAB91);
            }
        }
        text(c, String.valueOf(score), -24, -38, 8, Color.WHITE, Paint.Align.CENTER, true);
        text(c, String.valueOf((int) Math.ceil(whackTimeLeft)), 24, -38, 8,
                0xFFFFD54F, Paint.Align.CENTER, true);
        if (state == READY) {
            text(c, "Tap to start", 0, 46, 4.6f, 0xFFA5D6A7, Paint.Align.CENTER, false);
        } else if (state == OVER) {
            drawOverlay(c, "Time!", mpRace ? "tap for standings" : "tap to retry");
        }
    }

    // ---------- Pong ----------
    private float pongPaddleX, pongAiX, pongBallX, pongBallY, pongVX, pongVY;
    private int pongAiScore;

    private float clampPong(float ux) {
        return Math.max(-28f, Math.min(28f, ux));
    }

    private void resetPong() {
        pongPaddleX = 0;
        pongAiX = 0;
        pongAiScore = 0;
        pongBallX = 0;
        pongBallY = 0;
        pongVX = 0;
        pongVY = 0;
    }

    private void launchPong() {
        float angle = (random.nextFloat() - 0.5f) * 0.8f;
        float speed = 46f;
        pongVX = (float) Math.sin(angle) * speed;
        pongVY = (random.nextBoolean() ? 1 : -1) * (float) Math.cos(angle) * speed;
        state = PLAY;
    }

    private void updatePong(float dt) {
        if (state != PLAY) return;
        // AI tracks with capped speed
        float aiSpeed = 34f + score * 2f;
        float diff = pongBallX - pongAiX;
        pongAiX += Math.max(-aiSpeed * dt, Math.min(aiSpeed * dt, diff));
        pongAiX = clampPong(pongAiX);

        pongBallX += pongVX * dt;
        pongBallY += pongVY * dt;
        if (pongBallX < -38f) { pongBallX = -38f; pongVX = Math.abs(pongVX); }
        if (pongBallX > 38f) { pongBallX = 38f; pongVX = -Math.abs(pongVX); }
        // player paddle (bottom, y=38), AI paddle (top, y=-38)
        if (pongVY > 0 && pongBallY > 35f && pongBallY < 40f
                && Math.abs(pongBallX - pongPaddleX) <= 12f) {
            bouncePong(pongPaddleX, true);
        } else if (pongVY < 0 && pongBallY < -35f && pongBallY > -40f
                && Math.abs(pongBallX - pongAiX) <= 12f) {
            bouncePong(pongAiX, false);
        }
        if (pongBallY > 48f) {
            pongAiScore++;
            buzz(80);
            if (pongAiScore >= 5) gameOver();
            else resetPongBall();
        } else if (pongBallY < -48f) {
            score++;
            buzz(30);
            if (score >= 5) gameOver();
            else resetPongBall();
        }
    }

    private void resetPongBall() {
        pongBallX = 0;
        pongBallY = 0;
        state = READY;
    }

    private void bouncePong(float paddleX, boolean player) {
        float offset = (pongBallX - paddleX) / 12f;
        float speed = Math.min(78f, (float) Math.hypot(pongVX, pongVY) * 1.06f);
        float angle = offset * 1.0f;
        pongVX = (float) Math.sin(angle) * speed;
        pongVY = (player ? -1 : 1) * (float) Math.cos(angle) * speed;
        pongBallY = player ? 34.5f : -34.5f;
        buzz(10);
    }

    private void drawPong(Canvas c) {
        fill(0xFF050508);
        c.drawRect(0, 0, w, h, paint);
        // centre line
        for (float x = -36; x <= 36; x += 6) {
            fill(0xFF2A2A3A);
            rect.set(X(x), Y(-0.6f), X(x + 3), Y(0.6f));
            c.drawRect(rect, paint);
        }
        roundRect(c, pongAiX - 12, -40, pongAiX + 12, -36.5f, 1.7f, 0xFFEF5350);
        roundRect(c, pongPaddleX - 12, 36.5f, pongPaddleX + 12, 40, 1.7f, 0xFF42A5F5);
        circle(c, pongBallX, pongBallY, 2.2f, Color.WHITE);
        text(c, String.valueOf(pongAiScore), -30, -22, 9, 0xFFEF5350, Paint.Align.CENTER, true);
        text(c, String.valueOf(score), -30, 30, 9, 0xFF42A5F5, Paint.Align.CENTER, true);
        if (state == READY) {
            text(c, "Drag · tap to serve", 0, 14, 4.6f, 0xFF9E9EB8, Paint.Align.CENTER, false);
        } else if (state == OVER) {
            drawOverlay(c, score >= 5 ? "You win!" : "AI wins", "tap to retry");
        }
    }

    // ---------- Star Catch ----------
    private float basketX, catchTimeLeft, dropTimer, stunTimer;
    private final ArrayList<float[]> drops = new ArrayList<>(); // {x, y, vy, bomb}

    private float clampBasket(float ux) {
        return Math.max(-34f, Math.min(34f, ux));
    }

    private void resetCatch() {
        basketX = 0;
        catchTimeLeft = 45f;
        dropTimer = 0.4f;
        stunTimer = 0;
        drops.clear();
    }

    private void updateCatch(float dt) {
        if (state != PLAY) return;
        catchTimeLeft -= dt;
        if (catchTimeLeft <= 0) {
            catchTimeLeft = 0;
            gameOver();
            return;
        }
        if (stunTimer > 0) stunTimer -= dt;
        dropTimer -= dt;
        if (dropTimer <= 0) {
            float x = -36f + nextGameFloat() * 72f;
            boolean bomb = nextGameFloat() < 0.22f;
            float vy = 26f + random.nextFloat() * 14f + (45f - catchTimeLeft) * 0.25f;
            drops.add(new float[]{x, -48f, vy, bomb ? 1 : 0});
            dropTimer = Math.max(0.38f, 0.85f - (45f - catchTimeLeft) * 0.011f);
        }
        for (int i = drops.size() - 1; i >= 0; i--) {
            float[] d = drops.get(i);
            d[1] += d[2] * dt;
            if (d[1] > 36f && d[1] < 44f && Math.abs(d[0] - basketX) <= 10f) {
                if (d[3] == 1) {
                    score = Math.max(0, score - 3);
                    stunTimer = 0.6f;
                    buzz(120);
                } else {
                    score++;
                    buzz(15);
                }
                drops.remove(i);
            } else if (d[1] > 52f) {
                drops.remove(i);
            }
        }
    }

    private void drawCatch(Canvas c) {
        fill(stunTimer > 0 ? 0xFF2A0E0E : 0xFF0A0A1E);
        c.drawRect(0, 0, w, h, paint);
        for (int i = 0; i < 30; i++) {
            circle(c, -48 + ((i * 41) % 96), -48 + ((i * 59) % 96), 0.35f, 0xFF33335A);
        }
        for (float[] d : drops) {
            if (d[3] == 1) {
                circle(c, d[0], d[1], 3.6f, 0xFF22222E);
                circle(c, d[0] - 1.1f, d[1] - 1.1f, 1f, 0xFF8E8EA8);
                text(c, "✸", d[0] + 2.5f, d[1] - 2.5f, 4, 0xFFFF9800, Paint.Align.CENTER, true);
            } else {
                text(c, "★", d[0], d[1] + 3f, 8.5f, 0xFFFFD54F, Paint.Align.CENTER, true);
            }
        }
        // basket
        roundRect(c, basketX - 10, 38, basketX + 10, 44, 2, 0xFFAB47BC);
        roundRect(c, basketX - 11, 36.5f, basketX + 11, 39, 1.2f, 0xFFCE93D8);
        text(c, String.valueOf(score), -24, -38, 8, Color.WHITE, Paint.Align.CENTER, true);
        text(c, String.valueOf((int) Math.ceil(catchTimeLeft)), 24, -38, 8,
                0xFFFFD54F, Paint.Align.CENTER, true);
        if (state == READY) {
            text(c, "Drag the basket", 0, 14, 5, 0xFFB0B0D8, Paint.Align.CENTER, false);
            text(c, "★ +1 · bomb -3", 0, 21, 4.6f, 0xFF8E8EA8, Paint.Align.CENTER, false);
        } else if (state == OVER) {
            drawOverlay(c, "Time!", mpRace ? "tap for standings" : "tap to retry");
        }
    }

    // ---------- Mines ----------
    private static final int MINES_N = 7, MINES_COUNT = 8;
    private final boolean[][] mineGrid = new boolean[MINES_N][MINES_N];
    private final boolean[][] revealed = new boolean[MINES_N][MINES_N];
    private final boolean[][] flagged = new boolean[MINES_N][MINES_N];
    private boolean minesPlaced, flagMode, minesWon;

    private void resetMines() {
        for (int y = 0; y < MINES_N; y++) {
            for (int x = 0; x < MINES_N; x++) {
                mineGrid[y][x] = revealed[y][x] = flagged[y][x] = false;
            }
        }
        minesPlaced = false;
        flagMode = false;
        minesWon = false;
        state = PLAY;
    }

    private void placeMines(int safeX, int safeY) {
        int placed = 0;
        while (placed < MINES_COUNT) {
            int x = random.nextInt(MINES_N);
            int y = random.nextInt(MINES_N);
            if (mineGrid[y][x]) continue;
            if (Math.abs(x - safeX) <= 1 && Math.abs(y - safeY) <= 1) continue;
            mineGrid[y][x] = true;
            placed++;
        }
        minesPlaced = true;
    }

    private int adjacentMines(int x, int y) {
        int n = 0;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                int nx = x + dx, ny = y + dy;
                if (nx >= 0 && ny >= 0 && nx < MINES_N && ny < MINES_N
                        && mineGrid[ny][nx]) n++;
            }
        }
        return n;
    }

    private void revealCell(int x, int y) {
        if (x < 0 || y < 0 || x >= MINES_N || y >= MINES_N) return;
        if (revealed[y][x] || flagged[y][x]) return;
        revealed[y][x] = true;
        score++;
        if (adjacentMines(x, y) == 0) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx != 0 || dy != 0) revealCell(x + dx, y + dy);
                }
            }
        }
    }

    private void minesTap(float ux, float uy) {
        // flag-mode toggle button, bottom centre
        if (Math.abs(ux) <= 16 && uy >= 38 && uy <= 49) {
            flagMode = !flagMode;
            buzz(15);
            return;
        }
        float cell = 11.4f, left = -cell * MINES_N / 2f, top = -cell * MINES_N / 2f + 2;
        int gx = (int) Math.floor((ux - left) / cell);
        int gy = (int) Math.floor((uy - top) / cell);
        if (gx < 0 || gy < 0 || gx >= MINES_N || gy >= MINES_N) return;
        if (flagMode) {
            if (!revealed[gy][gx]) {
                flagged[gy][gx] = !flagged[gy][gx];
                buzz(12);
            }
            return;
        }
        if (flagged[gy][gx] || revealed[gy][gx]) return;
        if (!minesPlaced) placeMines(gx, gy);
        if (mineGrid[gy][gx]) {
            revealed[gy][gx] = true;
            gameOver();
            return;
        }
        revealCell(gx, gy);
        buzz(12);
        if (score >= MINES_N * MINES_N - MINES_COUNT) {
            minesWon = true;
            score += 50;
            gameOver();
        }
    }

    private void drawMines(Canvas c) {
        fill(0xFF101014);
        c.drawRect(0, 0, w, h, paint);
        float cell = 11.4f, left = -cell * MINES_N / 2f, top = -cell * MINES_N / 2f + 2;
        int[] numColors = {0, 0xFF42A5F5, 0xFF66BB6A, 0xFFEF5350, 0xFFAB47BC,
                0xFFFF9800, 0xFF26A69A, 0xFFFFFFFF, 0xFF9E9E9E};
        for (int y = 0; y < MINES_N; y++) {
            for (int x = 0; x < MINES_N; x++) {
                float cxu = left + (x + 0.5f) * cell;
                float cyu = top + (y + 0.5f) * cell;
                boolean showMine = mineGrid[y][x] && (revealed[y][x] || state == OVER);
                roundRect(c, left + x * cell + 0.5f, top + y * cell + 0.5f,
                        left + (x + 1) * cell - 0.5f, top + (y + 1) * cell - 0.5f, 1.6f,
                        revealed[y][x] ? 0xFF1E1E28 : 0xFF33334A);
                if (showMine) {
                    circle(c, cxu, cyu, 3.2f, revealed[y][x] ? 0xFFEF5350 : 0xFF42424E);
                } else if (flagged[y][x]) {
                    text(c, "⚑", cxu, cyu + 2.4f, 6.5f, 0xFFEF5350, Paint.Align.CENTER, true);
                } else if (revealed[y][x]) {
                    int n = adjacentMines(x, y);
                    if (n > 0) {
                        text(c, String.valueOf(n), cxu, cyu + 2.4f, 6.5f,
                                numColors[n], Paint.Align.CENTER, true);
                    }
                }
            }
        }
        text(c, String.valueOf(score), 0, -41, 7, Color.WHITE, Paint.Align.CENTER, true);
        roundRect(c, -16, 39, 16, 47.5f, 4.2f, flagMode ? 0xFF7D2E2E : 0xFF26263A);
        text(c, flagMode ? "⚑ Flagging" : "⚑ Flag", 0, 45.2f, 4.8f,
                Color.WHITE, Paint.Align.CENTER, true);
        if (state == OVER) {
            drawOverlay(c, minesWon ? "Cleared!" : "Boom!", "tap to retry");
        }
    }

    // ---------- Blocks ----------
    private static final int BLOCKS_W = 10, BLOCKS_H = 16;
    private final int[][] well = new int[BLOCKS_H][BLOCKS_W]; // colour index+1
    private static final int[][][] TETROMINOES = {
            {{0, 0}, {1, 0}, {2, 0}, {3, 0}},          // I
            {{0, 0}, {1, 0}, {0, 1}, {1, 1}},          // O
            {{1, 0}, {0, 1}, {1, 1}, {2, 1}},          // T
            {{1, 0}, {2, 0}, {0, 1}, {1, 1}},          // S
            {{0, 0}, {1, 0}, {1, 1}, {2, 1}},          // Z
            {{0, 0}, {0, 1}, {1, 1}, {2, 1}},          // J
            {{2, 0}, {0, 1}, {1, 1}, {2, 1}},          // L
    };
    private static final int[] BLOCK_COLORS = {
            0xFF26C6DA, 0xFFFFCA28, 0xFFAB47BC, 0xFF66BB6A,
            0xFFEF5350, 0xFF42A5F5, 0xFFFF9800};
    private int pieceType, pieceX, pieceY, pieceRot, blocksLines;
    private float blocksAcc;

    private int[][] pieceCells(int type, int rot) {
        int[][] cells = new int[4][2];
        for (int i = 0; i < 4; i++) {
            int x = TETROMINOES[type][i][0];
            int y = TETROMINOES[type][i][1];
            for (int r = 0; r < rot; r++) {
                int t = x;
                x = 2 - y;
                y = t;
            }
            cells[i][0] = x;
            cells[i][1] = y;
        }
        return cells;
    }

    private boolean blocksCollides(int type, int rot, int px, int py) {
        for (int[] cell : pieceCells(type, rot)) {
            int x = px + cell[0];
            int y = py + cell[1];
            if (x < 0 || x >= BLOCKS_W || y >= BLOCKS_H) return true;
            if (y >= 0 && well[y][x] != 0) return true;
        }
        return false;
    }

    private void resetBlocks() {
        for (int y = 0; y < BLOCKS_H; y++) {
            for (int x = 0; x < BLOCKS_W; x++) well[y][x] = 0;
        }
        blocksLines = 0;
        blocksAcc = 0;
        spawnPiece();
    }

    private void spawnPiece() {
        pieceType = random.nextInt(7);
        pieceRot = 0;
        pieceX = 3;
        pieceY = -1;
        if (blocksCollides(pieceType, pieceRot, pieceX, pieceY)) {
            gameOver();
        }
    }

    private void moveBlocks(int dx) {
        if (state != PLAY) return;
        if (!blocksCollides(pieceType, pieceRot, pieceX + dx, pieceY)) {
            pieceX += dx;
            buzz(8);
        }
    }

    private void rotateBlocks() {
        if (state != PLAY) return;
        int next = (pieceRot + 1) % 4;
        if (!blocksCollides(pieceType, next, pieceX, pieceY)) {
            pieceRot = next;
            buzz(8);
        } else if (!blocksCollides(pieceType, next, pieceX - 1, pieceY)) {
            pieceX--;
            pieceRot = next;
        } else if (!blocksCollides(pieceType, next, pieceX + 1, pieceY)) {
            pieceX++;
            pieceRot = next;
        }
    }

    private void hardDropBlocks() {
        if (state != PLAY) return;
        int dist = 0;
        while (!blocksCollides(pieceType, pieceRot, pieceX, pieceY + 1)) {
            pieceY++;
            dist++;
        }
        score += dist;
        lockPiece();
    }

    private void lockPiece() {
        for (int[] cell : pieceCells(pieceType, pieceRot)) {
            int x = pieceX + cell[0];
            int y = pieceY + cell[1];
            if (y < 0) {
                gameOver();
                return;
            }
            well[y][x] = pieceType + 1;
        }
        int cleared = 0;
        for (int y = BLOCKS_H - 1; y >= 0; y--) {
            boolean full = true;
            for (int x = 0; x < BLOCKS_W; x++) if (well[y][x] == 0) full = false;
            if (full) {
                cleared++;
                for (int yy = y; yy > 0; yy--) {
                    System.arraycopy(well[yy - 1], 0, well[yy], 0, BLOCKS_W);
                }
                for (int x = 0; x < BLOCKS_W; x++) well[0][x] = 0;
                y++;
            }
        }
        if (cleared > 0) {
            int[] points = {0, 100, 300, 500, 800};
            score += points[Math.min(4, cleared)];
            blocksLines += cleared;
            buzz(40);
        } else {
            buzz(15);
        }
        spawnPiece();
    }

    private void updateBlocks(float dt) {
        if (state != PLAY) return;
        float interval = Math.max(0.12f, 0.65f - (blocksLines / 5) * 0.07f);
        blocksAcc += dt;
        while (blocksAcc >= interval && state == PLAY) {
            blocksAcc -= interval;
            if (!blocksCollides(pieceType, pieceRot, pieceX, pieceY + 1)) {
                pieceY++;
            } else {
                lockPiece();
            }
        }
    }

    private void drawBlocks(Canvas c) {
        fill(0xFF0B0B14);
        c.drawRect(0, 0, w, h, paint);
        float cell = 4.9f;
        float left = -cell * BLOCKS_W / 2f;
        float top = -cell * BLOCKS_H / 2f + 4;
        roundRect(c, left - 1.2f, top - 1.2f, left + cell * BLOCKS_W + 1.2f,
                top + cell * BLOCKS_H + 1.2f, 2, 0xFF16162A);
        for (int y = 0; y < BLOCKS_H; y++) {
            for (int x = 0; x < BLOCKS_W; x++) {
                if (well[y][x] == 0) continue;
                roundRect(c, left + x * cell + 0.3f, top + y * cell + 0.3f,
                        left + (x + 1) * cell - 0.3f, top + (y + 1) * cell - 0.3f,
                        0.8f, BLOCK_COLORS[well[y][x] - 1]);
            }
        }
        if (state != OVER) {
            for (int[] cellPos : pieceCells(pieceType, pieceRot)) {
                int x = pieceX + cellPos[0];
                int y = pieceY + cellPos[1];
                if (y < 0) continue;
                roundRect(c, left + x * cell + 0.3f, top + y * cell + 0.3f,
                        left + (x + 1) * cell - 0.3f, top + (y + 1) * cell - 0.3f,
                        0.8f, BLOCK_COLORS[pieceType]);
            }
        }
        text(c, String.valueOf(score), 0, -41, 7.5f, Color.WHITE, Paint.Align.CENTER, true);
        if (state == READY) {
            text(c, "Tap to start", 0, 48, 4.4f, 0xFF9E9EB8, Paint.Align.CENTER, false);
        } else if (state == OVER) {
            drawOverlay(c, "Game over", "tap to retry");
        }
    }

    // ---------- Asteroids ----------
    private float shipX, shipY, fireTimer, rockTimer, invulnTimer;
    private int shipLives;
    private final ArrayList<float[]> rocks = new ArrayList<>();   // {x,y,vx,vy,r}
    private final ArrayList<float[]> bullets = new ArrayList<>(); // {x,y}

    private void resetAsteroids() {
        shipX = 0;
        shipY = 30;
        shipLives = 3;
        fireTimer = 0;
        rockTimer = 0.5f;
        invulnTimer = 0;
        rocks.clear();
        bullets.clear();
    }

    private void updateAsteroids(float dt) {
        if (state != PLAY) return;
        if (invulnTimer > 0) invulnTimer -= dt;
        fireTimer -= dt;
        if (fireTimer <= 0) {
            bullets.add(new float[]{shipX, shipY - 5});
            fireTimer = 0.28f;
        }
        rockTimer -= dt;
        if (rockTimer <= 0) {
            float x = -40 + random.nextFloat() * 80;
            float vx = (random.nextFloat() - 0.5f) * 14f;
            float vy = 13f + random.nextFloat() * 10f + score * 0.02f;
            rocks.add(new float[]{x, -52f, vx, vy, 6.5f});
            rockTimer = Math.max(0.55f, 1.15f - score * 0.004f);
        }
        for (int i = bullets.size() - 1; i >= 0; i--) {
            float[] b = bullets.get(i);
            b[1] -= 95f * dt;
            if (b[1] < -54f) bullets.remove(i);
        }
        for (int i = rocks.size() - 1; i >= 0; i--) {
            float[] r = rocks.get(i);
            r[0] += r[2] * dt;
            r[1] += r[3] * dt;
            if (r[0] < -50f) r[0] = 50f;
            if (r[0] > 50f) r[0] = -50f;
            if (r[1] > 56f) {
                rocks.remove(i);
                continue;
            }
            boolean hit = false;
            for (int j = bullets.size() - 1; j >= 0; j--) {
                float[] b = bullets.get(j);
                if (Math.hypot(b[0] - r[0], b[1] - r[1]) <= r[4] + 1f) {
                    bullets.remove(j);
                    hit = true;
                    break;
                }
            }
            if (hit) {
                rocks.remove(i);
                if (r[4] > 4.5f) {
                    score += 10;
                    rocks.add(new float[]{r[0] - 3, r[1], r[2] - 9f, r[3] + 4f, 3.8f});
                    rocks.add(new float[]{r[0] + 3, r[1], r[2] + 9f, r[3] + 4f, 3.8f});
                } else {
                    score += 20;
                }
                buzz(15);
                continue;
            }
            if (invulnTimer <= 0
                    && Math.hypot(shipX - r[0], shipY - r[1]) <= r[4] + 3.4f) {
                rocks.remove(i);
                shipLives--;
                invulnTimer = 1.6f;
                buzz(140);
                if (shipLives <= 0) {
                    gameOver();
                    return;
                }
            }
        }
    }

    private void drawAsteroids(Canvas c) {
        fill(0xFF05050E);
        c.drawRect(0, 0, w, h, paint);
        for (int i = 0; i < 36; i++) {
            circle(c, -48 + ((i * 37) % 96), -48 + ((i * 53) % 96), 0.35f, 0xFF2A2A44);
        }
        for (float[] r : rocks) {
            circle(c, r[0], r[1], r[4], 0xFF8D8DA3);
            circle(c, r[0] - r[4] * 0.3f, r[1] - r[4] * 0.25f, r[4] * 0.32f, 0xFF6E6E88);
            circle(c, r[0] + r[4] * 0.35f, r[1] + r[4] * 0.3f, r[4] * 0.24f, 0xFF6E6E88);
        }
        for (float[] b : bullets) {
            circle(c, b[0], b[1], 0.9f, 0xFFFFD54F);
        }
        // ship (blink while invulnerable)
        if (invulnTimer <= 0 || ((int) (time * 8) % 2 == 0)) {
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(X(shipX), Y(shipY - 5.5f));
            path.lineTo(X(shipX - 4.2f), Y(shipY + 4.5f));
            path.lineTo(X(shipX), Y(shipY + 2.2f));
            path.lineTo(X(shipX + 4.2f), Y(shipY + 4.5f));
            path.close();
            fill(0xFF42A5F5);
            c.drawPath(path, paint);
            circle(c, shipX, shipY + 5.8f, 1.5f, 0xFFFF9800);
        }
        text(c, String.valueOf(score), 0, -41, 7.5f, Color.WHITE, Paint.Align.CENTER, true);
        for (int i = 0; i < shipLives; i++) {
            circle(c, 26 + i * 5.5f, -43.5f, 1.9f, 0xFF42A5F5);
        }
        if (state == READY) {
            text(c, "Drag to fly", 0, 14, 5, 0xFFB0B0D8, Paint.Align.CENTER, false);
        } else if (state == OVER) {
            drawOverlay(c, "Game over", "tap to retry");
        }
    }

    // ---------- Reaction ----------
    private int reactRound, reactTotalMs, reactPhase; // 0 wait, 1 green, 2 flash
    private float reactTimer, reactGreenElapsed;
    private String reactMsg = "";

    private void resetReaction() {
        reactRound = 0;
        reactTotalMs = 0;
        reactPhase = 0;
        reactTimer = 0;
        reactGreenElapsed = 0;
        reactMsg = "";
    }

    private void beginReaction() {
        state = PLAY;
        score = 5000;
        startReactRound();
    }

    private void startReactRound() {
        reactPhase = 0;
        // Seeded: exactly one float per round.
        reactTimer = (1200f + nextGameFloat() * 2800f) / 1000f;
    }

    private void endReactRound(int ms, String msg) {
        reactTotalMs += ms;
        reactRound++;
        score = Math.max(0, 5000 - reactTotalMs);
        reactMsg = msg;
        reactPhase = 2;
        reactTimer = 0.9f;
    }

    private void updateReaction(float dt) {
        if (state != PLAY) return;
        if (reactPhase == 0) {
            reactTimer -= dt;
            if (reactTimer <= 0) {
                reactPhase = 1;
                reactGreenElapsed = 0;
                buzz(30);
            }
        } else if (reactPhase == 1) {
            reactGreenElapsed += dt;
            if (reactGreenElapsed >= 2f) {
                buzz(80);
                endReactRound(2000, "Too slow! +2000ms");
            }
        } else {
            reactTimer -= dt;
            if (reactTimer <= 0) {
                if (reactRound >= 5) gameOver();
                else startReactRound();
            }
        }
    }

    private void reactionTap() {
        if (reactPhase == 0) {
            buzz(80);
            endReactRound(1000, "Too soon! +1000ms");
        } else if (reactPhase == 1) {
            int ms = Math.round(reactGreenElapsed * 1000f);
            buzz(20);
            endReactRound(ms, ms + " ms");
        }
    }

    private void drawReaction(Canvas c) {
        int bg = 0xFF0B0B14;
        if (state == PLAY && reactPhase == 0) bg = 0xFF8E2323;
        else if (state == PLAY && reactPhase == 1) bg = 0xFF2E7D32;
        fill(bg);
        c.drawRect(0, 0, w, h, paint);
        text(c, "Round " + Math.min(5, reactRound + (state == PLAY && reactPhase < 2 ? 1 : 0))
                        + " / 5", 0, -38, 5.5f, 0xCCFFFFFF, Paint.Align.CENTER, true);
        if (state == READY) {
            text(c, "Reaction", 0, -8, 9, Color.WHITE, Paint.Align.CENTER, true);
            text(c, "Tap when it turns green", 0, 4, 5, 0xFFB0B0D8,
                    Paint.Align.CENTER, false);
            text(c, "5 rounds · tap to start", 0, 13, 4.6f, 0xFF8E8EA8,
                    Paint.Align.CENTER, false);
        } else if (state == PLAY) {
            if (reactPhase == 0) {
                text(c, "Wait for green…", 0, 3, 8, Color.WHITE,
                        Paint.Align.CENTER, true);
            } else if (reactPhase == 1) {
                text(c, "TAP!", 0, 6, 14, Color.WHITE, Paint.Align.CENTER, true);
            } else {
                text(c, reactMsg, 0, -2, 8, 0xFFFFD54F, Paint.Align.CENTER, true);
                text(c, "Total " + reactTotalMs + " ms", 0, 9, 5.5f,
                        0xFFB0B0C0, Paint.Align.CENTER, false);
            }
        } else if (state == OVER) {
            drawOverlay(c, reactTotalMs + " ms",
                    mpRace ? "tap for standings" : "tap to retry");
        }
    }

    // ---------- Number Rush ----------
    private final int[] numGrid = new int[16];
    private int numNext, numWrongIdx;
    private float numElapsed, numWrongTimer;

    private void resetNumbers() {
        for (int i = 0; i < 16; i++) numGrid[i] = i + 1;
        // Seeded Fisher-Yates from the end: exactly 15 floats.
        for (int i = 15; i >= 1; i--) {
            int j = (int) (nextGameFloat() * (i + 1)) % (i + 1);
            int tmp = numGrid[i];
            numGrid[i] = numGrid[j];
            numGrid[j] = tmp;
        }
        numNext = 1;
        numElapsed = 0;
        numWrongIdx = -1;
        numWrongTimer = 0;
    }

    private void updateNumbers(float dt) {
        if (state != PLAY) return;
        numElapsed += dt;
        if (numWrongTimer > 0) numWrongTimer -= dt;
        if (numElapsed >= 90f) {
            numElapsed = 90f;
            score = (numNext - 1) * 100;
            gameOver();
        }
    }

    private void numbersTap(float ux, float uy) {
        int col = (int) ((ux + 36f) / 18f);
        int row = (int) ((uy + 32f) / 18f);
        if (col < 0 || col > 3 || row < 0 || row > 3) return;
        int idx = row * 4 + col;
        int v = numGrid[idx];
        if (v < numNext) return; // already tapped
        if (v == numNext) {
            numNext++;
            score = (numNext - 1) * 100;
            buzz(15);
            if (numNext > 16) {
                int elapsedMs = Math.round(numElapsed * 1000f);
                score = 1600 + Math.max(0, 90000 - elapsedMs) / 100;
                gameOver();
            }
        } else {
            numWrongIdx = idx;
            numWrongTimer = 0.35f;
            buzz(60);
        }
    }

    private void drawNumbers(Canvas c) {
        fill(0xFF0B0B14);
        c.drawRect(0, 0, w, h, paint);
        for (int i = 0; i < 16; i++) {
            float left = -36f + (i % 4) * 18f;
            float top = -32f + (i / 4) * 18f;
            int v = numGrid[i];
            boolean tapped = v < numNext;
            int cellColor = tapped ? 0xFF14141F : 0xFF26263A;
            if (i == numWrongIdx && numWrongTimer > 0) cellColor = 0xFF7D2E2E;
            roundRect(c, left + 0.9f, top + 0.9f, left + 17.1f, top + 17.1f,
                    3, cellColor);
            if (v == numNext && state == PLAY) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(0.55f * u);
                paint.setColor(0xFFFFD54F);
                rect.set(X(left + 0.9f), Y(top + 0.9f), X(left + 17.1f), Y(top + 17.1f));
                c.drawRoundRect(rect, 3 * u, 3 * u, paint);
            }
            text(c, String.valueOf(v), left + 9, top + 12.2f, 7.5f,
                    tapped ? 0xFF44445A : Color.WHITE, Paint.Align.CENTER, true);
        }
        text(c, "Next " + Math.min(16, numNext), -24, -40, 6,
                Color.WHITE, Paint.Align.CENTER, true);
        text(c, String.valueOf((int) numElapsed) + "s", 26, -40, 6,
                0xFFFFD54F, Paint.Align.CENTER, true);
        if (state == READY) {
            text(c, "Tap 1 to 16 in order", 0, 46, 4.6f, 0xFF9E9EB8,
                    Paint.Align.CENTER, false);
        } else if (state == OVER) {
            drawOverlay(c, numNext > 16 ? "Finished!" : "Time!",
                    mpRace ? "tap for standings" : "tap to retry");
        }
    }

    // ---------- Memory Pairs ----------
    private final int[] pairDeck = new int[12];
    private final boolean[] pairMatched = new boolean[12];
    private int pairFirst, pairSecond, pairsFound, pairFlips;
    private float pairElapsed, pairLockTimer;
    private static final int[] PAIR_COLORS = {
            0xFFEF5350, 0xFF42A5F5, 0xFFFFCA28, 0xFF66BB6A, 0xFFAB47BC, 0xFFFF9800};

    private void resetPairs() {
        for (int i = 0; i < 12; i++) {
            pairDeck[i] = i / 2;
            pairMatched[i] = false;
        }
        // Seeded Fisher-Yates from the end: exactly 11 floats.
        for (int i = 11; i >= 1; i--) {
            int j = (int) (nextGameFloat() * (i + 1)) % (i + 1);
            int tmp = pairDeck[i];
            pairDeck[i] = pairDeck[j];
            pairDeck[j] = tmp;
        }
        pairFirst = -1;
        pairSecond = -1;
        pairsFound = 0;
        pairFlips = 0;
        pairElapsed = 0;
        pairLockTimer = 0;
    }

    private void updatePairScore() {
        score = Math.max(0, pairsFound * 200 - pairFlips * 5);
    }

    private void updatePairs(float dt) {
        if (state != PLAY) return;
        pairElapsed += dt;
        if (pairLockTimer > 0) {
            pairLockTimer -= dt;
            if (pairLockTimer <= 0) {
                pairFirst = -1;
                pairSecond = -1;
            }
        }
        if (pairElapsed >= 120f) {
            pairElapsed = 120f;
            updatePairScore();
            gameOver();
        }
    }

    private void pairsTap(float ux, float uy) {
        if (pairLockTimer > 0) return;
        int col = (int) ((ux + 36f) / 18f);
        int row = (int) ((uy + 30f) / 23f);
        if (col < 0 || col > 3 || row < 0 || row > 2) return;
        int idx = row * 4 + col;
        if (pairMatched[idx] || idx == pairFirst) return;
        pairFlips++;
        buzz(15);
        if (pairFirst < 0) {
            pairFirst = idx;
        } else {
            pairSecond = idx;
            if (pairDeck[pairFirst] == pairDeck[pairSecond]) {
                pairMatched[pairFirst] = true;
                pairMatched[pairSecond] = true;
                pairsFound++;
                pairFirst = -1;
                pairSecond = -1;
                buzz(30);
                updatePairScore();
                if (pairsFound >= 6) {
                    int elapsedMs = Math.round(pairElapsed * 1000f);
                    score += Math.max(0, 120000 - elapsedMs) / 200;
                    gameOver();
                    return;
                }
            } else {
                pairLockTimer = 0.7f;
            }
        }
        updatePairScore();
    }

    private void drawPairShape(Canvas c, int shape, float x, float y, int color) {
        android.graphics.Path path = new android.graphics.Path();
        switch (shape) {
            case 0: // circle
                circle(c, x, y, 4.6f, color);
                break;
            case 1: // triangle
                path.moveTo(X(x), Y(y - 5.2f));
                path.lineTo(X(x + 5f), Y(y + 4.2f));
                path.lineTo(X(x - 5f), Y(y + 4.2f));
                path.close();
                fill(color);
                c.drawPath(path, paint);
                break;
            case 2: // square
                roundRect(c, x - 4.4f, y - 4.4f, x + 4.4f, y + 4.4f, 1, color);
                break;
            case 3: // star
                for (int i = 0; i < 10; i++) {
                    double a = -Math.PI / 2 + i * Math.PI / 5;
                    float r = i % 2 == 0 ? 5.6f : 2.4f;
                    float px = x + (float) Math.cos(a) * r;
                    float py = y + (float) Math.sin(a) * r;
                    if (i == 0) path.moveTo(X(px), Y(py));
                    else path.lineTo(X(px), Y(py));
                }
                path.close();
                fill(color);
                c.drawPath(path, paint);
                break;
            case 4: // diamond
                path.moveTo(X(x), Y(y - 5.6f));
                path.lineTo(X(x + 4.2f), Y(y));
                path.lineTo(X(x), Y(y + 5.6f));
                path.lineTo(X(x - 4.2f), Y(y));
                path.close();
                fill(color);
                c.drawPath(path, paint);
                break;
            default: // cross
                roundRect(c, x - 1.8f, y - 5.2f, x + 1.8f, y + 5.2f, 0.8f, color);
                roundRect(c, x - 5.2f, y - 1.8f, x + 5.2f, y + 1.8f, 0.8f, color);
                break;
        }
    }

    private void drawPairs(Canvas c) {
        fill(0xFF0B0B14);
        c.drawRect(0, 0, w, h, paint);
        for (int i = 0; i < 12; i++) {
            float left = -36f + (i % 4) * 18f;
            float top = -30f + (i / 4) * 23f;
            boolean faceUp = pairMatched[i] || i == pairFirst || i == pairSecond;
            roundRect(c, left + 1f, top + 1f, left + 17f, top + 21f, 3,
                    faceUp ? 0xFFF2F2F7 : 0xFF2E4A7D);
            if (faceUp) {
                drawPairShape(c, pairDeck[i], left + 9, top + 11,
                        PAIR_COLORS[pairDeck[i]]);
            } else {
                circle(c, left + 9, top + 11, 2.2f, 0xFF7FA8D8);
                circle(c, left + 9, top + 11, 4.2f, 0x33000000);
                circle(c, left + 9, top + 11, 2.2f, 0xFF7FA8D8);
            }
        }
        text(c, pairsFound + " / 6", -24, -38, 6.5f, Color.WHITE,
                Paint.Align.CENTER, true);
        text(c, String.valueOf((int) pairElapsed) + "s", 26, -38, 6,
                0xFFFFD54F, Paint.Align.CENTER, true);
        if (state == READY) {
            text(c, "Find the 6 pairs", 0, 46, 4.6f, 0xFF9E9EB8,
                    Paint.Align.CENTER, false);
        } else if (state == OVER) {
            drawOverlay(c, pairsFound >= 6 ? "All pairs!" : "Time!",
                    mpRace ? "tap for standings" : "tap to retry");
        }
    }

    // ---------- Fruit Slice ----------
    // {x, y, vx, vy, bomb(0/1), colourIdx}
    private final ArrayList<float[]> fruits = new ArrayList<>();
    // {x, y, vx, vy, life, colour}
    private final ArrayList<float[]> sliceParticles = new ArrayList<>();
    // {x, y, life}
    private final ArrayList<float[]> sliceTrail = new ArrayList<>();
    private float sliceTimeLeft, sliceSpawnTimer, sliceStun, sliceFlash;
    private static final int[] FRUIT_COLORS = {
            0xFFEF5350, 0xFFFF9800, 0xFFFFCA28, 0xFF66BB6A, 0xFFAB47BC};

    private void resetSlice() {
        fruits.clear();
        sliceParticles.clear();
        sliceTrail.clear();
        sliceTimeLeft = 45f;
        sliceSpawnTimer = 0.7f;
        sliceStun = 0;
        sliceFlash = 0;
    }

    private void spawnFruit() {
        // Seeded: exactly 4 floats per spawn, in this order.
        float x = -40f + nextGameFloat() * 80f;
        float vx = -18f + nextGameFloat() * 36f;
        float vy = -(62f + nextGameFloat() * 22f);
        float kind = nextGameFloat();
        boolean bomb = kind < 0.18f;
        int colourIdx = (int) (kind * 10f) % 5;
        fruits.add(new float[]{x, 52f, vx, vy, bomb ? 1 : 0, colourIdx});
    }

    private void updateSlice(float dt) {
        if (state != PLAY) return;
        sliceTimeLeft -= dt;
        if (sliceTimeLeft <= 0) {
            sliceTimeLeft = 0;
            gameOver();
            return;
        }
        if (sliceStun > 0) sliceStun -= dt;
        if (sliceFlash > 0) sliceFlash -= dt;
        sliceSpawnTimer -= dt;
        while (sliceSpawnTimer <= 0) {
            spawnFruit();
            sliceSpawnTimer += 0.7f;
        }
        for (int i = fruits.size() - 1; i >= 0; i--) {
            float[] f = fruits.get(i);
            f[3] += 55f * dt; // gravity
            f[0] += f[2] * dt;
            f[1] += f[3] * dt;
            if (f[1] > 60f && f[3] > 0) fruits.remove(i);
        }
        for (int i = sliceParticles.size() - 1; i >= 0; i--) {
            float[] p = sliceParticles.get(i);
            p[4] -= dt;
            if (p[4] <= 0) {
                sliceParticles.remove(i);
            } else {
                p[3] += 55f * dt;
                p[0] += p[2] * dt;
                p[1] += p[3] * dt;
            }
        }
        for (int i = sliceTrail.size() - 1; i >= 0; i--) {
            sliceTrail.get(i)[2] -= dt;
            if (sliceTrail.get(i)[2] <= 0) sliceTrail.remove(i);
        }
    }

    private float segmentDist(float px, float py, float x1, float y1,
                              float x2, float y2) {
        float dx = x2 - x1, dy = y2 - y1;
        float len2 = dx * dx + dy * dy;
        float t = len2 == 0 ? 0
                : Math.max(0f, Math.min(1f, ((px - x1) * dx + (py - y1) * dy) / len2));
        float qx = x1 + t * dx, qy = y1 + t * dy;
        return (float) Math.hypot(px - qx, py - qy);
    }

    private void sliceDrag(float ux, float uy) {
        if (sliceStun > 0) return;
        sliceTrail.add(new float[]{ux, uy, 0.22f});
        if (sliceTrail.size() > 24) sliceTrail.remove(0);
        for (int i = fruits.size() - 1; i >= 0; i--) {
            float[] f = fruits.get(i);
            if (segmentDist(f[0], f[1], lastUX, lastUY, ux, uy) < 8f) {
                fruits.remove(i);
                if (f[4] == 1) {
                    score = Math.max(0, score - 30);
                    sliceStun = 1f;
                    sliceFlash = 0.35f;
                    sliceTrail.clear();
                    buzz(120);
                    return;
                }
                score += 10;
                buzz(10);
                int colour = FRUIT_COLORS[(int) f[5]];
                for (int k = 0; k < 10; k++) {
                    double a = random.nextFloat() * Math.PI * 2;
                    float sp = 12f + random.nextFloat() * 26f;
                    sliceParticles.add(new float[]{f[0], f[1],
                            (float) Math.cos(a) * sp, (float) Math.sin(a) * sp - 8f,
                            0.55f, colour});
                }
            }
        }
    }

    private void drawSlice(Canvas c) {
        fill(sliceFlash > 0 ? 0xFF4A0E0E : 0xFF101A12);
        c.drawRect(0, 0, w, h, paint);
        for (float[] f : fruits) {
            if (f[4] == 1) {
                circle(c, f[0], f[1], 6, 0xFF22222E);
                circle(c, f[0] - 2, f[1] - 2, 1.6f, 0xFF8E8EA8);
                text(c, "✸", f[0] + 3.5f, f[1] - 3.5f, 5, 0xFFFF9800,
                        Paint.Align.CENTER, true);
            } else {
                int colour = FRUIT_COLORS[(int) f[5]];
                circle(c, f[0], f[1], 6, colour);
                circle(c, f[0] - 2, f[1] - 2, 1.7f, 0x66FFFFFF);
                circle(c, f[0] + 1.5f, f[1] - 6.2f, 1.8f, 0xFF2E7D32);
            }
        }
        for (float[] p : sliceParticles) {
            circle(c, p[0], p[1], 1.1f, (int) p[5]);
        }
        if (sliceTrail.size() > 1) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.1f * u);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(0xCCFFFFFF);
            for (int i = 1; i < sliceTrail.size(); i++) {
                float[] a = sliceTrail.get(i - 1);
                float[] b = sliceTrail.get(i);
                c.drawLine(X(a[0]), Y(a[1]), X(b[0]), Y(b[1]), paint);
            }
        }
        text(c, String.valueOf(score), -24, -38, 8, Color.WHITE,
                Paint.Align.CENTER, true);
        text(c, String.valueOf((int) Math.ceil(sliceTimeLeft)), 24, -38, 8,
                0xFFFFD54F, Paint.Align.CENTER, true);
        if (sliceStun > 0 && state == PLAY) {
            text(c, "Bomb! -30", 0, 0, 8, 0xFFEF5350, Paint.Align.CENTER, true);
        }
        if (state == READY) {
            text(c, "Swipe to slice fruit", 0, -6, 6, Color.WHITE,
                    Paint.Align.CENTER, true);
            text(c, "avoid the bombs", 0, 3, 4.8f, 0xFFA5D6A7,
                    Paint.Align.CENTER, false);
        } else if (state == OVER) {
            drawOverlay(c, "Time!", mpRace ? "tap for standings" : "tap to retry");
        }
    }

    // ---------- Stack ----------
    private final ArrayList<float[]> tower = new ArrayList<>(); // {left, width}
    // {left, top, width, vy}
    private final ArrayList<float[]> stackFalling = new ArrayList<>();
    private float stackX, stackW, stackDir, stackCam, stackPerfectTimer;
    private int stackFloors, stackPerfects;
    private static final int[] STACK_COLORS = {
            0xFF42A5F5, 0xFF66BB6A, 0xFFFFCA28, 0xFFEF5350, 0xFFAB47BC, 0xFFFF9800};

    private void resetStack() {
        tower.clear();
        tower.add(new float[]{-22f, 44f}); // base
        stackFalling.clear();
        stackW = 44f;
        stackDir = random.nextBoolean() ? 1 : -1;
        stackX = stackDir > 0 ? -44f : 44f - stackW;
        stackCam = 0;
        stackFloors = 0;
        stackPerfects = 0;
        stackPerfectTimer = 0;
    }

    private float stackSpeed() {
        return Math.min(78f, 34f + stackFloors * 2.2f);
    }

    private void updateStack(float dt) {
        for (int i = stackFalling.size() - 1; i >= 0; i--) {
            float[] f = stackFalling.get(i);
            f[3] += 120f * dt;
            f[1] += f[3] * dt;
            if (f[1] > 60f) stackFalling.remove(i);
        }
        if (state != PLAY) return;
        if (stackPerfectTimer > 0) stackPerfectTimer -= dt;
        stackX += stackDir * stackSpeed() * dt;
        if (stackX < -44f) {
            stackX = -44f;
            stackDir = 1;
        } else if (stackX > 44f - stackW) {
            stackX = 44f - stackW;
            stackDir = -1;
        }
        float camTarget = Math.max(0f, tower.size() * 7f - 28f);
        stackCam += (camTarget - stackCam) * Math.min(1f, dt * 6f);
    }

    private void dropStack() {
        float[] top = tower.get(tower.size() - 1);
        float blockTopY = 38f - tower.size() * 7f + stackCam;
        float overlapL = Math.max(stackX, top[0]);
        float overlapR = Math.min(stackX + stackW, top[0] + top[1]);
        if (overlapR <= overlapL) {
            stackFalling.add(new float[]{stackX, blockTopY, stackW, 0});
            gameOver();
            return;
        }
        float newLeft, newW;
        if (Math.abs(stackX - top[0]) <= 1.5f) {
            newLeft = top[0];
            newW = top[1];
            stackPerfects++;
            stackPerfectTimer = 0.9f;
            buzz(30);
        } else {
            newLeft = overlapL;
            newW = overlapR - overlapL;
            float cutLeft = stackX < top[0] ? stackX : overlapR;
            float cutW = stackW - newW;
            stackFalling.add(new float[]{cutLeft, blockTopY, cutW, 0});
            buzz(15);
        }
        tower.add(new float[]{newLeft, newW});
        stackFloors++;
        score = stackFloors * 10 + stackPerfects * 25;
        stackW = newW;
        stackDir = -stackDir;
        stackX = stackDir > 0 ? -44f : 44f - stackW;
    }

    private void drawStack(Canvas c) {
        fill(0xFF0B0B14);
        c.drawRect(0, 0, w, h, paint);
        // ground
        fill(0xFF26263A);
        rect.set(0, Y(38f + stackCam), w, h);
        c.drawRect(rect, paint);
        for (int i = 0; i < tower.size(); i++) {
            float[] f = tower.get(i);
            float bottom = 38f - i * 7f + stackCam;
            if (bottom < -50f || bottom - 7f > 52f) continue;
            roundRect(c, f[0], bottom - 7f, f[0] + f[1], bottom, 1.2f,
                    STACK_COLORS[i % STACK_COLORS.length]);
        }
        for (float[] f : stackFalling) {
            roundRect(c, f[0], f[1], f[0] + f[2], f[1] + 7f, 1.2f, 0xFF8E8EA8);
        }
        if (state != OVER) {
            float bottom = 38f - tower.size() * 7f + stackCam;
            roundRect(c, stackX, bottom - 7f, stackX + stackW, bottom, 1.2f,
                    STACK_COLORS[tower.size() % STACK_COLORS.length]);
            // guide line down to the tower top
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.35f * u);
            paint.setColor(0x44FFFFFF);
            c.drawLine(X(stackX), Y(bottom), X(stackX), Y(bottom + 7f), paint);
            c.drawLine(X(stackX + stackW), Y(bottom),
                    X(stackX + stackW), Y(bottom + 7f), paint);
        }
        text(c, String.valueOf(score), 0, -40, 8, Color.WHITE,
                Paint.Align.CENTER, true);
        if (stackPerfectTimer > 0 && state == PLAY) {
            text(c, "Perfect!", 0, -28, 7, 0xFFFFD54F, Paint.Align.CENTER, true);
        }
        if (state == READY) {
            text(c, "Tap to drop the block", 0, -14, 5.5f, Color.WHITE,
                    Paint.Align.CENTER, true);
        } else if (state == OVER) {
            drawOverlay(c, "Stacked " + stackFloors, "tap to retry");
        }
    }

    // ---------- Lane Dodge ----------
    private static final float[] LANE_X = {-26f, 0f, 26f};
    // {lane, y, colourIdx, passedFlag}
    private final ArrayList<float[]> dodgeCars = new ArrayList<>();
    private int dodgeLane, dodgeNear;
    private float dodgePlayerX, dodgeTime, dodgeSpawnTimer, dodgeScroll;
    private static final int[] CAR_COLORS = {
            0xFFEF5350, 0xFFFFCA28, 0xFFAB47BC, 0xFFFF9800, 0xFF66BB6A};

    private void resetDodge() {
        dodgeCars.clear();
        dodgeLane = 1;
        dodgePlayerX = 0;
        dodgeTime = 0;
        dodgeSpawnTimer = 0.6f;
        dodgeScroll = 0;
        dodgeNear = 0;
    }

    private float dodgeSpeed() {
        return Math.min(78f, 42f + dodgeTime * 0.55f);
    }

    private void spawnDodgeRow() {
        // 1 or 2 cars, never all 3 lanes: one lane always stays free.
        int count = random.nextFloat() < 0.45f ? 2 : 1;
        int[] lanes = {0, 1, 2};
        for (int i = 2; i >= 1; i--) {
            int j = random.nextInt(i + 1);
            int tmp = lanes[i];
            lanes[i] = lanes[j];
            lanes[j] = tmp;
        }
        for (int i = 0; i < count; i++) {
            dodgeCars.add(new float[]{lanes[i], -58f,
                    random.nextInt(CAR_COLORS.length), 0});
        }
    }

    private void updateDodge(float dt) {
        if (state != PLAY) return;
        dodgeTime += dt;
        score = (int) (dodgeTime / 0.5f) + dodgeNear * 5;
        float target = LANE_X[dodgeLane];
        float step = 95f * dt;
        if (dodgePlayerX < target) dodgePlayerX = Math.min(target, dodgePlayerX + step);
        else if (dodgePlayerX > target) dodgePlayerX = Math.max(target, dodgePlayerX - step);
        float speed = dodgeSpeed();
        dodgeScroll = (dodgeScroll + speed * dt) % 14f;
        dodgeSpawnTimer -= dt;
        if (dodgeSpawnTimer <= 0) {
            spawnDodgeRow();
            dodgeSpawnTimer = Math.max(0.55f, 1.1f - dodgeTime * 0.008f);
        }
        for (int i = dodgeCars.size() - 1; i >= 0; i--) {
            float[] car = dodgeCars.get(i);
            float prevY = car[1];
            car[1] += speed * dt;
            float carX = LANE_X[(int) car[0]];
            if (Math.abs(carX - dodgePlayerX) < 11f && Math.abs(car[1] - 30f) < 15f) {
                buzz(150);
                gameOver();
                return;
            }
            if (car[3] == 0 && prevY < 30f && car[1] >= 30f) {
                car[3] = 1;
                if (Math.abs((int) car[0] - dodgeLane) == 1) {
                    dodgeNear++;
                    score = (int) (dodgeTime / 0.5f) + dodgeNear * 5;
                    buzz(10);
                }
            }
            if (car[1] > 62f) dodgeCars.remove(i);
        }
    }

    private void dodgeMove(int dir) {
        int next = Math.max(0, Math.min(2, dodgeLane + dir));
        if (next != dodgeLane) {
            dodgeLane = next;
            buzz(12);
        }
    }

    private void drawCar(Canvas c, float x, float y, int colour, boolean player) {
        // wheels
        roundRect(c, x - 7.4f, y - 7.5f, x - 5.4f, y - 3.5f, 0.8f, 0xFF14141C);
        roundRect(c, x + 5.4f, y - 7.5f, x + 7.4f, y - 3.5f, 0.8f, 0xFF14141C);
        roundRect(c, x - 7.4f, y + 3.5f, x - 5.4f, y + 7.5f, 0.8f, 0xFF14141C);
        roundRect(c, x + 5.4f, y + 3.5f, x + 7.4f, y + 7.5f, 0.8f, 0xFF14141C);
        // body + cabin
        roundRect(c, x - 6.2f, y - 10f, x + 6.2f, y + 10f, 3, colour);
        roundRect(c, x - 4.6f, y - 4.5f, x + 4.6f, y + 4f, 2, 0xFF1C2A3A);
        // headlights (traffic faces the player, player faces up)
        float lightY = player ? y - 9f : y + 8.2f;
        circle(c, x - 3.8f, lightY, 1.3f, 0xFFFFF9C4);
        circle(c, x + 3.8f, lightY, 1.3f, 0xFFFFF9C4);
    }

    private void drawDodge(Canvas c) {
        fill(0xFF12240F);
        c.drawRect(0, 0, w, h, paint);
        fill(0xFF26262E);
        rect.set(X(-40f), 0, X(40f), h);
        c.drawRect(rect, paint);
        // lane dashes
        for (float dashX : new float[]{-13f, 13f}) {
            for (float y = -56f + dodgeScroll; y < 56f; y += 14f) {
                roundRect(c, dashX - 0.7f, y, dashX + 0.7f, y + 7f, 0.7f,
                        0xFFB0B0C0);
            }
        }
        for (float[] car : dodgeCars) {
            drawCar(c, LANE_X[(int) car[0]], car[1],
                    CAR_COLORS[(int) car[2]], false);
        }
        drawCar(c, dodgePlayerX, 30f, 0xFF42A5F5, true);
        text(c, String.valueOf(score), 0, -40, 8, Color.WHITE,
                Paint.Align.CENTER, true);
        if (state == READY) {
            text(c, "Swipe or tap sides", 0, -14, 5.5f, Color.WHITE,
                    Paint.Align.CENTER, true);
            text(c, "dodge the traffic", 0, -6, 4.8f, 0xFFB0B0C0,
                    Paint.Align.CENTER, false);
        } else if (state == OVER) {
            drawOverlay(c, "Crash!", "tap to retry");
        }
    }

    // ---------- multiplayer ----------
    private void openMultiplayer() {
        if (getContext() instanceof MainActivity) {
            ((MainActivity) getContext()).requestBluetoothPermissions();
        }
        net.start();
        mpStage = MP_HOME;
        screen = MP;
    }

    void shutdownNet() {
        net.stop();
    }

    private String gameKey(int gameId) {
        return GAME_KEYS[gameId];
    }

    private int gameIdFromKey(String key) {
        for (int i = 0; i < GAME_KEYS.length; i++) {
            if (GAME_KEYS[i].equals(key)) return i;
        }
        return FLAPPY;
    }

    private String gameName(int gameId) {
        for (int i = 0; i < GAME_IDS.length; i++) {
            if (GAME_IDS[i] == gameId) return GAME_NAMES[i];
        }
        return GAME_NAMES[1];
    }

    private float nextSeededFloat() {
        rngState = (rngState * 1664525L + 1013904223L) & 0xFFFFFFFFL;
        return (rngState >> 8) / 16777216f;
    }

    private void seedSequences(long seed) {
        // Each game's sequence starts from the seed, matching the
        // AsteroidOS QML consumption order exactly (PROTOCOL.md).
        gapIdx = targetIdx = foodIdx = launchIdx = 0;
        rngState = seed == 0 ? 1 : seed;
        for (int i = 0; i < seededGaps.length; i++) {
            seededGaps[i] = -22f + nextSeededFloat() * 44f;
        }
        rngState = seed == 0 ? 1 : seed;
        for (int i = 0; i < seededTargets.length; i++) {
            double angle = nextSeededFloat() * Math.PI * 2;
            double dist = nextSeededFloat() * 30f;
            seededTargets[i][0] = (float) (Math.cos(angle) * dist);
            seededTargets[i][1] = 4f + (float) (Math.sin(angle) * dist * 0.92f);
        }
        rngState = seed == 0 ? 1 : seed;
        for (int i = 0; i < seededFoods.length; i++) {
            seededFoods[i][0] = (int) (nextSeededFloat() * SNAKE_N) % SNAKE_N;
            seededFoods[i][1] = (int) (nextSeededFloat() * SNAKE_N) % SNAKE_N;
        }
        rngState = seed == 0 ? 1 : seed;
        for (int i = 0; i < seededLaunch.length; i++) {
            seededLaunch[i] = nextSeededFloat();
        }
        seqRngState = seed == 0 ? 1 : seed;
    }

    private void pollMultiplayer(float dt) {
        if (screen != MP && !mpRace) return;
        long now = System.currentTimeMillis();
        if (net.pendingStartAt > 0 && raceStartAt == 0) {
            int gameId = gameIdFromKey(net.pendingGame);
            seedSequences(net.pendingSeed);
            mpRace = true;
            finishSent = false;
            raceStartAt = net.pendingStartAt;
            net.pendingStartAt = 0;
            startGame(gameId);
        }
        if (mpRace && raceStartAt > 0 && now >= raceStartAt) {
            raceStartAt = 0;
            switch (screen) {
                case FLAPPY: flap(); break;
                case SNAKE: state = PLAY; break;
                case BREAKOUT: launchBall(); break;
                case TAP: state = PLAY; break;
                case G2048: state = PLAY; break;
                case SIMON: startSimonPlayback(); break;
                case WHACK: state = PLAY; break;
                case CATCH: state = PLAY; break;
                case REACTION: beginReaction(); break;
                case NUMBERS: state = PLAY; break;
                case PAIRS: state = PLAY; break;
                case SLICE: state = PLAY; break;
            }
        }
        if (mpRace && state == PLAY) {
            stateSendAcc += dt;
            if (stateSendAcc >= 0.125f) {
                stateSendAcc = 0;
                int aux = 0;
                if (screen == FLAPPY) aux = Math.round(birdY * 10f);
                else if (screen == SNAKE) aux = snake.size();
                else if (screen == BREAKOUT) {
                    int left = 0;
                    for (boolean[] row : bricks) for (boolean b : row) if (b) left++;
                    aux = lives * 100 + left;
                }
                else if (screen == REACTION) aux = reactRound;
                else if (screen == NUMBERS) aux = numNext;
                else if (screen == PAIRS) aux = pairsFound;
                net.sendState(score, true, aux);
            }
        }
        if (screen == MP && mpStage == MP_WAITING && net.result != null) {
            mpStage = MP_RESULTS;
            mpRace = false;
            buzz(60);
        }
    }

    private boolean inCountdown() {
        return mpRace && raceStartAt > System.currentTimeMillis();
    }

    private void retryOrMp(int gameId) {
        if (mpRace) {
            screen = MP;
            mpStage = net.result != null ? MP_RESULTS : MP_WAITING;
            if (mpStage == MP_RESULTS) mpRace = false;
        } else {
            startGame(gameId);
        }
    }

    private void drawLeaderboard(Canvas c) {
        java.util.List<MpNet.Player> players = net.rosterList();
        java.util.Collections.sort(players, new java.util.Comparator<MpNet.Player>() {
            @Override public int compare(MpNet.Player a, MpNet.Player b) {
                return Integer.compare(b.score, a.score);
            }
        });
        float y = -36f;
        for (MpNet.Player p : players) {
            int color = PLAYER_COLORS[Math.max(0, Math.min(5, p.slot))];
            if (!p.alive && !p.finished) color = 0xFF666677;
            circle(c, 24, y - 1.2f, 1.7f, color);
            text(c, String.valueOf(p.score), 33, y, 4, Color.WHITE, Paint.Align.RIGHT, true);
            y += 5.2f;
        }
        if (inCountdown()) {
            long remain = raceStartAt - System.currentTimeMillis();
            int secs = (int) Math.ceil(remain / 1000.0);
            fill(0x66000000);
            c.drawRect(0, 0, w, h, paint);
            text(c, String.valueOf(Math.max(1, secs)), 0, 6, 20,
                    Color.WHITE, Paint.Align.CENTER, true);
            text(c, "Get ready", 0, 16, 5.5f, Color.WHITE, Paint.Align.CENTER, true);
        }
    }

    private void drawButton(Canvas c, float top, float halfWidth, String label, int color) {
        roundRect(c, -halfWidth, top, halfWidth, top + 11.5f, 5.7f, color);
        text(c, label, 0, top + 7.9f, 5.2f, Color.WHITE, Paint.Align.CENTER, true);
    }

    private boolean buttonHit(float ux, float uy, float top, float halfWidth) {
        return Math.abs(ux) <= halfWidth + 1 && uy >= top - 1 && uy <= top + 12.5f;
    }

    private void drawRoster(Canvas c, float top) {
        java.util.List<MpNet.Player> players = net.rosterList();
        for (int i = 0; i < MpNet.MAX_PLAYERS; i++) {
            float colX = i < 3 ? -31 : 3;
            float rowY = top + (i % 3) * 8f;
            if (i < players.size()) {
                MpNet.Player p = players.get(i);
                circle(c, colX + 2, rowY - 1.6f, 2.1f,
                        PLAYER_COLORS[Math.max(0, Math.min(5, p.slot))]);
                String label = p.name + (p.slot == net.mySlot ? " (you)" : "");
                if (label.length() > 11) label = label.substring(0, 11);
                text(c, label, colX + 6, rowY, 4.6f, Color.WHITE, Paint.Align.LEFT, false);
            } else {
                circle(c, colX + 2, rowY - 1.6f, 2.1f, 0xFF2A2A3A);
                text(c, "open", colX + 6, rowY, 4.6f, 0xFF55556A, Paint.Align.LEFT, false);
            }
        }
    }

    private void drawMp(Canvas c) {
        fill(0xFF0B0B14);
        c.drawRect(0, 0, w, h, paint);
        switch (mpStage) {
            case MP_HOME:
                text(c, "Multiplayer", 0, -33, 7.5f, Color.WHITE, Paint.Align.CENTER, true);
                text(c, "Bluetooth · up to 6 watches nearby", 0, -25, 4.2f,
                        0xFF9E9EB8, Paint.Align.CENTER, false);
                drawButton(c, -17, 30, "Host a room", 0xFF7D5A2E);
                drawButton(c, -1, 30, "Join a room", 0xFF2E5A7D);
                text(c, "Wear OS + AsteroidOS", 0, 22, 3.8f,
                        0xFF6E6E88, Paint.Align.CENTER, false);
                break;
            case MP_HOST_LOBBY:
                text(c, "Room " + net.room, 0, -35, 7.5f, Color.WHITE, Paint.Align.CENTER, true);
                if (!net.btError.isEmpty()) {
                    text(c, net.btError, 0, 34, 4.2f, 0xFFEF5350, Paint.Align.CENTER, false);
                }
                drawButton(c, -30, 30, "Game: " + gameName(mpGameChoice) + " ›", 0xFF26263A);
                drawRoster(c, -9);
                drawButton(c, 20, 28, "Start race", 0xFF2E7D32);
                break;
            case MP_JOIN_LIST: {
                text(c, "Join room", 0, -35, 7.5f, Color.WHITE, Paint.Align.CENTER, true);
                java.util.List<MpNet.RoomInfo> rooms = net.roomList();
                if (rooms.isEmpty()) {
                    text(c, "Looking for hosts…", 0, -8, 5.5f, Color.WHITE, Paint.Align.CENTER, true);
                    text(c, "host opens a room first,", 0, 2, 4.2f, 0xFF9E9EB8, Paint.Align.CENTER, false);
                    text(c, "watches within Bluetooth range", 0, 8.5f, 4.2f, 0xFF9E9EB8, Paint.Align.CENTER, false);
                    if (!net.btError.isEmpty()) {
                        text(c, net.btError, 0, 16, 4.2f, 0xFFEF5350, Paint.Align.CENTER, false);
                    }
                } else {
                    float top = -27;
                    for (int i = 0; i < Math.min(4, rooms.size()); i++) {
                        MpNet.RoomInfo r = rooms.get(i);
                        String label = r.hostName;
                        drawButton(c, top, 34, label, 0xFF26263A);
                        top += 13.5f;
                    }
                }
                break;
            }
            case MP_CLIENT_LOBBY:
                if (net.roomFull) {
                    text(c, "Room full", 0, -10, 8, Color.WHITE, Paint.Align.CENTER, true);
                    text(c, "6 players already in", 0, 0, 4.6f, 0xFF9E9EB8, Paint.Align.CENTER, false);
                    drawButton(c, 10, 26, "Back", 0xFF26263A);
                } else if (net.hostGone) {
                    text(c, "Host left", 0, -10, 8, Color.WHITE, Paint.Align.CENTER, true);
                    drawButton(c, 6, 26, "Back", 0xFF26263A);
                } else {
                    text(c, "Room " + net.room, 0, -35, 7.5f, Color.WHITE, Paint.Align.CENTER, true);
                    text(c, gameName(gameIdFromKey(net.game)), 0, -26, 5.5f,
                            0xFFFFD54F, Paint.Align.CENTER, true);
                    drawRoster(c, -9);
                    text(c, net.mySlot < 0 ? "Joining…" : "Waiting for host to start…",
                            0, 27, 4.6f, 0xFF9E9EB8, Paint.Align.CENTER, false);
                }
                break;
            case MP_WAITING: {
                text(c, "Finished!", 0, -35, 7.5f, Color.WHITE, Paint.Align.CENTER, true);
                text(c, String.valueOf(score), 0, -22, 11, 0xFFFFD54F, Paint.Align.CENTER, true);
                java.util.List<MpNet.Player> players = net.rosterList();
                java.util.Collections.sort(players, new java.util.Comparator<MpNet.Player>() {
            @Override public int compare(MpNet.Player a, MpNet.Player b) {
                return Integer.compare(b.score, a.score);
            }
        });
                float y = -10;
                for (MpNet.Player p : players) {
                    circle(c, -26, y - 1.6f, 2.1f,
                            PLAYER_COLORS[Math.max(0, Math.min(5, p.slot))]);
                    text(c, p.name, -21, y, 4.8f, Color.WHITE, Paint.Align.LEFT, false);
                    text(c, p.finished ? String.valueOf(p.score) : "…",
                            28, y, 4.8f, Color.WHITE, Paint.Align.RIGHT, true);
                    y += 7.5f;
                }
                if (net.mode == MpNet.HOST) {
                    drawButton(c, 28, 26, "End race", 0xFF7D2E2E);
                } else {
                    text(c, net.hostGone ? "Host left the race" : "Waiting for results…",
                            0, 33, 4.4f, 0xFF9E9EB8, Paint.Align.CENTER, false);
                }
                break;
            }
            case MP_RESULTS: {
                text(c, "Results", 0, -37, 7.5f, Color.WHITE, Paint.Align.CENTER, true);
                java.util.List<MpNet.Player> ranking = net.result;
                if (ranking != null) {
                    float y = -27;
                    for (int i = 0; i < ranking.size(); i++) {
                        MpNet.Player p = ranking.get(i);
                        if (i == 0) roundRect(c, -33, y - 6, 33, y + 2.5f, 4, 0xFF3A3418);
                        text(c, (i + 1) + ".", -30, y, 5.2f, Color.WHITE, Paint.Align.LEFT, true);
                        circle(c, -21, y - 1.8f, 2.3f,
                                PLAYER_COLORS[Math.max(0, Math.min(5, p.slot))]);
                        String rlabel = p.name + (p.slot == net.mySlot ? " (you)" : "");
                        if (rlabel.length() > 14) rlabel = rlabel.substring(0, 14);
                        text(c, rlabel, -16, y, 5.2f, Color.WHITE, Paint.Align.LEFT, i == 0);
                        text(c, String.valueOf(p.score), 30, y, 5.2f,
                                0xFFFFD54F, Paint.Align.RIGHT, true);
                        y += 9f;
                    }
                }
                drawButton(c, 24, 24, "Lobby", 0xFF2E7D32);
                break;
            }
        }
    }

    private void onMpTap(float ux, float uy) {
        switch (mpStage) {
            case MP_HOME:
                if (buttonHit(ux, uy, -17, 30)) {
                    net.hostRoom(gameKey(mpGameChoice));
                    mpStage = MP_HOST_LOBBY;
                    buzz(20);
                } else if (buttonHit(ux, uy, -1, 30)) {
                    net.startDiscovery();
                    mpStage = MP_JOIN_LIST;
                    buzz(20);
                }
                break;
            case MP_HOST_LOBBY:
                if (buttonHit(ux, uy, -30, 30)) {
                    int idx = 0;
                    for (int i = 0; i < RACE_IDS.length; i++) {
                        if (RACE_IDS[i] == mpGameChoice) idx = i;
                    }
                    mpGameChoice = RACE_IDS[(idx + 1) % RACE_IDS.length];
                    net.setGame(gameKey(mpGameChoice));
                    buzz(15);
                } else if (buttonHit(ux, uy, 20, 28)) {
                    buzz(30);
                    net.startRace();
                }
                break;
            case MP_JOIN_LIST: {
                java.util.List<MpNet.RoomInfo> rooms = net.roomList();
                float top = -27;
                for (int i = 0; i < Math.min(4, rooms.size()); i++) {
                    if (buttonHit(ux, uy, top, 34)) {
                        net.joinRoom(rooms.get(i));
                        mpStage = MP_CLIENT_LOBBY;
                        buzz(20);
                        return;
                    }
                    top += 13.5f;
                }
                break;
            }
            case MP_CLIENT_LOBBY:
                if ((net.roomFull || net.hostGone) && buttonHit(ux, uy, net.roomFull ? 10 : 6, 26)) {
                    net.leave();
                    mpStage = MP_HOME;
                }
                break;
            case MP_WAITING:
                if (net.mode == MpNet.HOST && buttonHit(ux, uy, 28, 26)) {
                    net.endRace();
                    mpStage = MP_RESULTS;
                    mpRace = false;
                }
                break;
            case MP_RESULTS:
                if (buttonHit(ux, uy, 24, 24)) {
                    net.result = null;
                    finishSent = false;
                    mpStage = net.mode == MpNet.HOST ? MP_HOST_LOBBY : MP_CLIENT_LOBBY;
                    buzz(20);
                }
                break;
        }
    }

    // ---------- input ----------
    private float downUX, downUY, anchorUX, anchorUY, lastUX, lastUY, menuMoved;

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float ux = (e.getX() - cx) / u;
        float uy = (e.getY() - cy) / u;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downUX = anchorUX = lastUX = ux;
                downUY = anchorUY = lastUY = uy;
                menuMoved = 0;
                if (screen != MENU) onTapDown(ux, uy);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (screen == MENU) {
                    float dy = uy - lastUY;
                    menuMoved += Math.abs(dy);
                    menuScroll = Math.max(0f, Math.min(menuMaxScroll(), menuScroll - dy));
                } else {
                    onDrag(ux, uy);
                }
                lastUX = ux;
                lastUY = uy;
                return true;
            case MotionEvent.ACTION_UP:
                if (screen == MENU && menuMoved < 3.5f) menuTap(ux, uy);
                else if (screen == DODGE && state == PLAY
                        && Math.hypot(ux - downUX, uy - downUY) < 4f) {
                    if (ux < -13f) dodgeMove(-1);
                    else if (ux > 13f) dodgeMove(1);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void menuTap(float ux, float uy) {
        for (int i = 0; i < GAME_NAMES.length; i++) {
            float top = menuRowTop(i);
            if (ux >= -36 && ux <= 36 && uy >= top - 0.9f && uy <= top + 12.2f
                    && uy > -32f && uy < 38f) {
                menuSel = i;
                buzz(15);
                if (GAME_IDS[i] == MP) openMultiplayer();
                else startGame(GAME_IDS[i]);
                return;
            }
        }
    }

    private void onTapDown(float ux, float uy) {
        // back button wins over everything in-game
        if (screen != MENU && Math.hypot(ux + 31, uy + 31) < 9.5f) {
            goBack();
            return;
        }
        switch (screen) {
            case MP:
                onMpTap(ux, uy);
                break;
            case MENU:
                break; // handled on touch-up so drags can scroll
            case FLAPPY:
                if (inCountdown()) break;
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(FLAPPY);
                } else {
                    flap();
                }
                break;
            case SNAKE:
                if (inCountdown()) break;
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(SNAKE);
                } else if (state == READY) {
                    state = PLAY;
                }
                break;
            case BREAKOUT:
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(BREAKOUT);
                } else if (inCountdown()) {
                    paddleX = clampPaddle(ux);
                } else {
                    paddleX = clampPaddle(ux);
                    if (state == READY) launchBall();
                }
                break;
            case TAP:
                if (inCountdown()) break;
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(TAP);
                } else if (state == READY) {
                    state = PLAY;
                } else if (Math.hypot(ux - targetX, uy - targetY) <= targetR() + 2.5f) {
                    score++;
                    buzz(15);
                    spawnTarget();
                }
                break;
            case G2048:
                if (state == OVER && SystemClock.uptimeMillis() - overAt > 600) retryOrMp(G2048);
                break;
            case SIMON:
                if (inCountdown()) break;
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(SIMON);
                } else if (state == READY) {
                    startSimonPlayback();
                } else {
                    simonTap(ux, uy);
                }
                break;
            case WHACK:
                if (inCountdown()) break;
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(WHACK);
                } else if (state == READY) {
                    state = PLAY;
                } else {
                    whackTap(ux, uy);
                }
                break;
            case PONG:
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(PONG);
                } else {
                    pongPaddleX = clampPong(ux);
                    if (state == READY) launchPong();
                }
                break;
            case CATCH:
                if (inCountdown()) break;
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(CATCH);
                } else {
                    basketX = clampBasket(ux);
                    if (state == READY) state = PLAY;
                }
                break;
            case MINES:
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(MINES);
                } else {
                    minesTap(ux, uy);
                }
                break;
            case BLOCKS:
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(BLOCKS);
                } else if (state == READY) {
                    state = PLAY;
                } else {
                    rotateBlocks();
                }
                break;
            case ASTEROIDS:
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(ASTEROIDS);
                } else if (state == READY) {
                    state = PLAY;
                }
                break;
            case REACTION:
                if (inCountdown()) break;
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(REACTION);
                } else if (state == READY) {
                    beginReaction();
                } else {
                    reactionTap();
                }
                break;
            case NUMBERS:
                if (inCountdown()) break;
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(NUMBERS);
                } else if (state == READY) {
                    state = PLAY;
                } else {
                    numbersTap(ux, uy);
                }
                break;
            case PAIRS:
                if (inCountdown()) break;
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(PAIRS);
                } else if (state == READY) {
                    state = PLAY;
                } else {
                    pairsTap(ux, uy);
                }
                break;
            case SLICE:
                if (inCountdown()) break;
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(SLICE);
                } else if (state == READY) {
                    state = PLAY;
                } else {
                    sliceTrail.clear();
                    sliceTrail.add(new float[]{ux, uy, 0.22f});
                }
                break;
            case STACK:
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(STACK);
                } else if (state == READY) {
                    state = PLAY;
                } else {
                    dropStack();
                }
                break;
            case DODGE:
                if (state == OVER) {
                    if (SystemClock.uptimeMillis() - overAt > 600) retryOrMp(DODGE);
                } else if (state == READY) {
                    state = PLAY;
                }
                break;
        }
    }

    private float clampPaddle(float ux) {
        return Math.max(FIELD_L + PADDLE_W / 2f, Math.min(FIELD_R - PADDLE_W / 2f, ux));
    }

    private void onDrag(float ux, float uy) {
        if (state == OVER) return;
        switch (screen) {
            case BREAKOUT:
                paddleX = clampPaddle(ux);
                break;
            case PONG:
                pongPaddleX = clampPong(ux);
                break;
            case CATCH:
                basketX = clampBasket(ux);
                break;
            case ASTEROIDS:
                shipX = Math.max(-40f, Math.min(40f, shipX + (ux - lastUX)));
                shipY = Math.max(-38f, Math.min(42f, shipY + (uy - lastUY)));
                break;
            case SNAKE: {
                float dx = ux - anchorUX;
                float dy = uy - anchorUY;
                if (Math.hypot(dx, dy) > 7f) {
                    if (Math.abs(dx) > Math.abs(dy)) queueDir(dx > 0 ? 1 : -1, 0);
                    else queueDir(0, dy > 0 ? 1 : -1);
                    anchorUX = ux;
                    anchorUY = uy;
                }
                break;
            }
            case G2048: {
                if (inCountdown()) break;
                float dx = ux - anchorUX;
                float dy = uy - anchorUY;
                if (Math.hypot(dx, dy) > 8f) {
                    if (Math.abs(dx) > Math.abs(dy)) move2048(dx > 0 ? 1 : -1, 0);
                    else move2048(0, dy > 0 ? 1 : -1);
                    anchorUX = ux;
                    anchorUY = uy;
                }
                break;
            }
            case BLOCKS: {
                float dx = ux - anchorUX;
                float dy = uy - anchorUY;
                if (Math.abs(dx) > 6f && Math.abs(dx) > Math.abs(dy)) {
                    moveBlocks(dx > 0 ? 1 : -1);
                    anchorUX = ux;
                    anchorUY = uy;
                } else if (dy > 10f) {
                    hardDropBlocks();
                    anchorUX = ux;
                    anchorUY = uy;
                }
                break;
            }
            case SLICE:
                if (state == PLAY && !inCountdown()) sliceDrag(ux, uy);
                break;
            case DODGE: {
                if (state != PLAY) break;
                float dx = ux - anchorUX;
                if (Math.abs(dx) > 8f) {
                    dodgeMove(dx > 0 ? 1 : -1);
                    anchorUX = ux;
                    anchorUY = uy;
                }
                break;
            }
        }
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_SCROLL
                && (e.getSource() & InputDevice.SOURCE_ROTARY_ENCODER) != 0) {
            float v = e.getAxisValue(MotionEvent.AXIS_SCROLL);
            if (v != 0) {
                switch (screen) {
                    case MENU:
                        menuSel = (menuSel + (v > 0 ? 1 : GAME_NAMES.length - 1)) % GAME_NAMES.length;
                        // keep selection visible
                        float top = menuRowTop(menuSel);
                        if (top < -30f) menuScroll = Math.max(0f, menuScroll + top + 30f);
                        if (top > 24f) menuScroll = Math.min(menuMaxScroll(), menuScroll + top - 24f);
                        buzz(8);
                        break;
                    case PONG:
                        pongPaddleX = clampPong(pongPaddleX + v * 5f);
                        break;
                    case CATCH:
                        basketX = clampBasket(basketX + v * 5f);
                        break;
                    case SNAKE:
                        // crown turns the snake relative to its heading
                        int[] d = dirQueue.isEmpty() ? snakeDir : dirQueue.get(dirQueue.size() - 1);
                        if (v > 0) queueDir(-d[1], d[0]);  // clockwise
                        else queueDir(d[1], -d[0]);        // counter-clockwise
                        break;
                    case BREAKOUT:
                        paddleX = clampPaddle(paddleX + v * 5f);
                        break;
                }
            }
            return true;
        }
        return super.onGenericMotionEvent(e);
    }
}
