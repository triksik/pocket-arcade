package dev.triksik.weararcade;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.wifi.WifiManager;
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
    private WifiManager.MulticastLock multicastLock;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // Broadcast UDP (multiplayer discovery) needs a multicast lock
        // on many Wear OS builds or packets are filtered out.
        try {
            WifiManager wifi = (WifiManager) getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                multicastLock = wifi.createMulticastLock("pocket-arcade");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Exception ignored) {
        }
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
        if (multicastLock != null && multicastLock.isHeld()) multicastLock.release();
        super.onDestroy();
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
    private static final int MENU = 0, FLAPPY = 1, SNAKE = 2, BREAKOUT = 3, TAP = 4, MP = 5;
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
    private static final String[] MP_GAME_KEYS = {"flappy", "snake", "breakout", "tap"};

    // Seeded sequences for races (identical on every watch)
    private long rngState = 1;
    private final float[] seededGaps = new float[256];
    private final float[][] seededTargets = new float[256][2];
    private final int[][] seededFoods = new int[256][2];
    private final float[] seededLaunch = new float[256];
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
        net = new MpNet(Build.MODEL);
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
        switch (game) {
            case FLAPPY: return "best_flappy";
            case SNAKE: return "best_snake";
            case BREAKOUT: return "best_breakout";
            default: return "best_tap";
        }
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
    private static final String[] GAME_NAMES = {"Flappy", "Snake", "Breakout", "Tap Rush", "Multiplayer"};
    private static final int[] GAME_IDS = {FLAPPY, SNAKE, BREAKOUT, TAP, MP};
    private static final int[] GAME_COLORS = {0xFF2E7D6B, 0xFF33691E, 0xFF4A2E7D, 0xFF7D2E4A, 0xFF7D5A2E};

    private float menuRowTop(int i) {
        return -30f + i * (11.3f + 1.8f);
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
        text(c, "tap a game", 0, 41.5f, 3.8f,
                0xFF6E6E88, Paint.Align.CENTER, false);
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

    // ---------- multiplayer ----------
    private void openMultiplayer() {
        net.start();
        mpStage = MP_HOME;
        screen = MP;
    }

    private String gameKey(int gameId) {
        return MP_GAME_KEYS[gameId - 1];
    }

    private int gameIdFromKey(String key) {
        for (int i = 0; i < MP_GAME_KEYS.length; i++) {
            if (MP_GAME_KEYS[i].equals(key)) return i + 1;
        }
        return FLAPPY;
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
                text(c, "same Wi-Fi · up to 6 watches", 0, -25, 4.2f,
                        0xFF9E9EB8, Paint.Align.CENTER, false);
                drawButton(c, -17, 30, "Host a room", 0xFF7D5A2E);
                drawButton(c, -1, 30, "Join a room", 0xFF2E5A7D);
                text(c, "Wear OS + AsteroidOS", 0, 22, 3.8f,
                        0xFF6E6E88, Paint.Align.CENTER, false);
                break;
            case MP_HOST_LOBBY:
                text(c, "Room " + net.room, 0, -35, 7.5f, Color.WHITE, Paint.Align.CENTER, true);
                drawButton(c, -30, 30, "Game: " + GAME_NAMES[mpGameChoice - 1] + " ›", 0xFF26263A);
                drawRoster(c, -9);
                drawButton(c, 20, 28, "Start race", 0xFF2E7D32);
                break;
            case MP_JOIN_LIST: {
                text(c, "Join room", 0, -35, 7.5f, Color.WHITE, Paint.Align.CENTER, true);
                java.util.List<MpNet.RoomInfo> rooms = net.roomList();
                if (rooms.isEmpty()) {
                    text(c, "Looking for rooms…", 0, -8, 5.5f, Color.WHITE, Paint.Align.CENTER, true);
                    text(c, "host opens a room first,", 0, 2, 4.2f, 0xFF9E9EB8, Paint.Align.CENTER, false);
                    text(c, "same Wi-Fi network", 0, 8.5f, 4.2f, 0xFF9E9EB8, Paint.Align.CENTER, false);
                } else {
                    float top = -27;
                    for (int i = 0; i < Math.min(4, rooms.size()); i++) {
                        MpNet.RoomInfo r = rooms.get(i);
                        String label = r.hostName + " · " + GAME_NAMES[gameIdFromKey(r.game) - 1]
                                + " · " + r.count + "/6";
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
                    text(c, GAME_NAMES[gameIdFromKey(net.game) - 1], 0, -26, 5.5f,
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
                    mpStage = MP_JOIN_LIST;
                    buzz(20);
                }
                break;
            case MP_HOST_LOBBY:
                if (buttonHit(ux, uy, -30, 30)) {
                    mpGameChoice = mpGameChoice % 4 + 1;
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
    private float downUX, downUY, anchorUX, anchorUY;

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float ux = (e.getX() - cx) / u;
        float uy = (e.getY() - cy) / u;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downUX = anchorUX = ux;
                downUY = anchorUY = uy;
                onTapDown(ux, uy);
                return true;
            case MotionEvent.ACTION_MOVE:
                onDrag(ux, uy);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                return true;
        }
        return super.onTouchEvent(e);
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
                for (int i = 0; i < GAME_NAMES.length; i++) {
                    float top = menuRowTop(i);
                    if (ux >= -36 && ux <= 36 && uy >= top - 0.9f && uy <= top + 12.2f) {
                        menuSel = i;
                        buzz(15);
                        if (GAME_IDS[i] == MP) openMultiplayer();
                        else startGame(GAME_IDS[i]);
                        return;
                    }
                }
                break;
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
        }
    }

    private float clampPaddle(float ux) {
        return Math.max(FIELD_L + PADDLE_W / 2f, Math.min(FIELD_R - PADDLE_W / 2f, ux));
    }

    private void onDrag(float ux, float uy) {
        if (screen == BREAKOUT && state != OVER) {
            paddleX = clampPaddle(ux);
        } else if (screen == SNAKE && state != OVER) {
            float dx = ux - anchorUX;
            float dy = uy - anchorUY;
            if (Math.hypot(dx, dy) > 7f) {
                if (Math.abs(dx) > Math.abs(dy)) queueDir(dx > 0 ? 1 : -1, 0);
                else queueDir(0, dy > 0 ? 1 : -1);
                anchorUX = ux;
                anchorUY = uy;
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
                        buzz(8);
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
