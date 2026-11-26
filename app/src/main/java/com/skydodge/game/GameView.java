package com.skydodge.game;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

public class GameView extends View {

    private static final int STATE_READY = 0;
    private static final int STATE_RUNNING = 1;
    private static final int STATE_OVER = 2;

    private static final int MAX_LEVEL = 100;
    private static final int LEVEL_STEP = 5;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF shipRect = new RectF();
    private final RectF restartRect = new RectF();
    private final RectF panelRect = new RectF();
    private final Random random = new Random();
    private final SharedPreferences prefs;
    private final List<Obstacle> obstacles = new ArrayList<>();

    private float density;
    private float w;
    private float h;
    private float shipW;
    private float shipH;
    private float shipX;
    private float shipY;
    private float targetX;
    private float shipVX;
    private float prevShipX;
    private float flamePhase;

    private int state = STATE_READY;
    private int score;
    private int best;
    private int level = 1;
    private int passed;
    private boolean newBest;
    private float spawnTimer;
    private float levelBannerTimer;

    private float[] starX = new float[0];
    private float[] starY = new float[0];
    private float[] starR = new float[0];
    private float[] starSpeed = new float[0];

    private Shader skyShader;
    private Shader shipShader;

    private boolean loopRunning;
    private long lastFrame;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!loopRunning) {
                return;
            }
            long now = SystemClock.uptimeMillis();
            float dt = (now - lastFrame) / 1000f;
            lastFrame = now;
            if (dt > 0.05f) {
                dt = 0.05f;
            }
            if (dt < 0f) {
                dt = 0f;
            }
            if (state == STATE_RUNNING) {
                update(dt);
            } else {
                updateIdle(dt);
            }
            invalidate();
            handler.postDelayed(this, 16);
        }
    };

    public GameView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        prefs = context.getSharedPreferences("sky_dodge", Context.MODE_PRIVATE);
        best = prefs.getInt("best_score", 0);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        setFocusable(true);
        setContentDescription("Sky Dodge. Drag left or right to steer the ship and avoid falling rocks.");
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startLoop();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopLoop();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) {
            startLoop();
        } else {
            stopLoop();
        }
    }

    public void pause() {
        stopLoop();
    }

    public void resume() {
        startLoop();
    }

    private void startLoop() {
        if (loopRunning) {
            return;
        }
        loopRunning = true;
        lastFrame = SystemClock.uptimeMillis();
        handler.postDelayed(ticker, 16);
    }

    private void stopLoop() {
        loopRunning = false;
        handler.removeCallbacks(ticker);
    }

    @Override
    protected void onSizeChanged(int newW, int newH, int oldW, int oldH) {
        super.onSizeChanged(newW, newH, oldW, oldH);
        w = newW;
        h = newH;
        density = getResources().getDisplayMetrics().density;
        shipW = Math.max(dp(28), Math.min(w * 0.09f, dp(42)));
        shipH = shipW * 1.32f;
        shipY = h - shipH - dp(52);
        if (shipX == 0f) {
            shipX = w / 2f;
        }
        shipX = clampX(shipX);
        targetX = shipX;
        prevShipX = shipX;
        skyShader = new LinearGradient(0, 0, 0, h,
                new int[]{0xFF050B1A, 0xFF0B1B38, 0xFF13456B},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        shipShader = new LinearGradient(0, -shipH / 2f, 0, shipH / 2f,
                0xFFF8FAFC, 0xFF94A3B8, Shader.TileMode.CLAMP);
        initStars();
    }

    private void initStars() {
        int count = (int) (w * h / 16000f);
        if (count < 40) {
            count = 40;
        }
        if (count > 160) {
            count = 160;
        }
        starX = new float[count];
        starY = new float[count];
        starR = new float[count];
        starSpeed = new float[count];
        for (int i = 0; i < count; i++) {
            starX[i] = random.nextFloat() * w;
            starY[i] = random.nextFloat() * h;
            starR[i] = dp(0.7f) + random.nextFloat() * dp(1.6f);
            starSpeed[i] = dp(18) + random.nextFloat() * dp(70);
        }
    }

    private void updateIdle(float dt) {
        flamePhase += dt * 9f;
        updateStars(dt);
    }

    private void updateStars(float dt) {
        for (int i = 0; i < starX.length; i++) {
            starY[i] += starSpeed[i] * dt;
            if (starY[i] > h + starR[i]) {
                starY[i] = -starR[i];
                starX[i] = random.nextFloat() * w;
            }
        }
    }

    private void update(float dt) {
        flamePhase += dt * 14f;
        updateStars(dt);
        if (levelBannerTimer > 0f) {
            levelBannerTimer = Math.max(0f, levelBannerTimer - dt);
        }

        prevShipX = shipX;
        float follow = Math.min(1f, dt * 14f);
        shipX += (targetX - shipX) * follow;
        shipX = clampX(shipX);
        shipVX = (shipX - prevShipX) / Math.max(dt, 0.001f);

        spawnTimer -= dt;
        if (spawnTimer <= 0f) {
            spawnObstacle();
            spawnTimer = spawnInterval();
        }

        Iterator<Obstacle> iterator = obstacles.iterator();
        while (iterator.hasNext()) {
            Obstacle obstacle = iterator.next();
            obstacle.y += obstacle.speed * dt;
            obstacle.rot += obstacle.rotSpeed * dt;
            if (obstacle.y - obstacle.r > h) {
                iterator.remove();
                onObstaclePassed();
                continue;
            }
            if (hitsShip(obstacle)) {
                gameOver();
                return;
            }
        }
    }

    private void spawnObstacle() {
        float radius = w * (0.045f + random.nextFloat() * 0.035f);
        if (radius < dp(16)) {
            radius = dp(16);
        }
        float x = radius + random.nextFloat() * Math.max(1f, w - radius * 2f);
        float y = -radius - dp(10);
        float speed = h * (0.42f + 0.48f * levelProgress());
        obstacles.add(new Obstacle(x, y, radius, speed, random));
    }

    private float levelProgress() {
        return (level - 1) / (float) (MAX_LEVEL - 1);
    }

    private float spawnInterval() {
        return Math.max(0.35f, 0.95f - 0.60f * levelProgress());
    }

    private void onObstaclePassed() {
        score++;
        passed++;
        int nextLevel = Math.min(MAX_LEVEL, 1 + passed / LEVEL_STEP);
        if (nextLevel > level) {
            level = nextLevel;
            levelBannerTimer = 2.2f;
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        }
    }

    private boolean hitsShip(Obstacle obstacle) {
        shipRect.set(
                shipX - shipW * 0.30f,
                shipY + shipH * 0.12f,
                shipX + shipW * 0.30f,
                shipY + shipH * 0.94f);
        float nearestX = Math.max(shipRect.left, Math.min(obstacle.x, shipRect.right));
        float nearestY = Math.max(shipRect.top, Math.min(obstacle.y, shipRect.bottom));
        float dx = obstacle.x - nearestX;
        float dy = obstacle.y - nearestY;
        float hitRadius = obstacle.r * 0.86f;
        return dx * dx + dy * dy < hitRadius * hitRadius;
    }

    private void gameOver() {
        state = STATE_OVER;
        levelBannerTimer = 0f;
        newBest = score > best;
        if (newBest) {
            best = score;
            prefs.edit().putInt("best_score", best).apply();
        }
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        invalidate();
    }

    private void startGame() {
        score = 0;
        level = 1;
        passed = 0;
        levelBannerTimer = 0f;
        newBest = false;
        obstacles.clear();
        spawnTimer = 0.55f;
        shipX = w / 2f;
        targetX = shipX;
        prevShipX = shipX;
        shipVX = 0f;
        restartRect.setEmpty();
        state = STATE_RUNNING;
        lastFrame = SystemClock.uptimeMillis();
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX();
        float y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (state == STATE_READY) {
                    startGame();
                    targetX = clampX(x);
                    return true;
                }
                if (state == STATE_OVER) {
                    if (restartRect.contains(x, y)) {
                        startGame();
                    }
                    return true;
                }
                if (state == STATE_RUNNING) {
                    targetX = clampX(x);
                    return true;
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (state == STATE_RUNNING) {
                    targetX = clampX(x);
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                return true;
            default:
                return true;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (w <= 0f || h <= 0f) {
            return;
        }
        drawSky(canvas);
        drawStars(canvas);
        for (Obstacle obstacle : obstacles) {
            drawObstacle(canvas, obstacle);
        }
        drawShip(canvas);
        drawHud(canvas);
        drawLevelBanner(canvas);
        if (state == STATE_READY) {
            drawReady(canvas);
        } else if (state == STATE_OVER) {
            drawGameOver(canvas);
        }
    }

    private void drawSky(Canvas canvas) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(skyShader);
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
        paint.setColor(0x1F38BDF8);
        canvas.drawCircle(w * 0.78f, h * 0.16f, w * 0.26f, paint);
        paint.setColor(0x2E7DD3FC);
        canvas.drawCircle(w * 0.78f, h * 0.16f, w * 0.18f, paint);
    }

    private void drawStars(Canvas canvas) {
        paint.setStyle(Paint.Style.FILL);
        float maxR = dp(2.3f);
        for (int i = 0; i < starX.length; i++) {
            int alpha = 90 + (int) (140f * Math.min(1f, starR[i] / maxR));
            if (alpha > 235) {
                alpha = 235;
            }
            paint.setColor(Color.argb(alpha, 255, 255, 255));
            canvas.drawCircle(starX[i], starY[i], starR[i], paint);
        }
    }

    private void drawObstacle(Canvas canvas, Obstacle obstacle) {
        path.reset();
        path.moveTo(obstacle.points[0], obstacle.points[1]);
        for (int i = 1; i < 9; i++) {
            path.lineTo(obstacle.points[i * 2], obstacle.points[i * 2 + 1]);
        }
        path.close();

        canvas.save();
        canvas.translate(obstacle.x, obstacle.y);
        canvas.rotate(obstacle.rot);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF5B6B82);
        canvas.drawPath(path, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2f));
        paint.setColor(0xFFAFC0D6);
        canvas.drawPath(path, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x2EFFFFFF);
        canvas.drawCircle(-obstacle.r * 0.22f, -obstacle.r * 0.26f, obstacle.r * 0.30f, paint);

        for (int i = 0; i < 3; i++) {
            paint.setColor(0x66334155);
            canvas.drawCircle(obstacle.craters[i * 3], obstacle.craters[i * 3 + 1],
                    obstacle.craters[i * 3 + 2], paint);
        }
        canvas.restore();
    }

    private void drawShip(Canvas canvas) {
        float halfW = shipW / 2f;
        float halfH = shipH / 2f;
        float tilt = Math.max(-18f, Math.min(18f, shipVX * 0.018f));

        canvas.save();
        canvas.translate(shipX, shipY + halfH);
        canvas.rotate(tilt);

        float flicker = 0.75f + 0.25f * (float) Math.sin(flamePhase);
        float flameLen = shipH * 0.30f * flicker;

        path.reset();
        path.moveTo(-halfW * 0.28f, halfH * 0.72f);
        path.lineTo(0f, halfH * 0.72f + flameLen);
        path.lineTo(halfW * 0.28f, halfH * 0.72f);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFF97316);
        canvas.drawPath(path, paint);

        path.reset();
        path.moveTo(-halfW * 0.15f, halfH * 0.72f);
        path.lineTo(0f, halfH * 0.72f + flameLen * 0.58f);
        path.lineTo(halfW * 0.15f, halfH * 0.72f);
        path.close();
        paint.setColor(0xFFFDE68A);
        canvas.drawPath(path, paint);

        path.reset();
        path.moveTo(0f, -halfH);
        path.lineTo(halfW * 0.92f, halfH * 0.52f);
        path.lineTo(halfW * 0.40f, halfH * 0.86f);
        path.lineTo(0f, halfH * 0.66f);
        path.lineTo(-halfW * 0.40f, halfH * 0.86f);
        path.lineTo(-halfW * 0.92f, halfH * 0.52f);
        path.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(shipShader);
        canvas.drawPath(path, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.6f));
        paint.setColor(0xFFE2E8F0);
        canvas.drawPath(path, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF0EA5E9);
        canvas.drawCircle(0f, -halfH * 0.20f, halfW * 0.26f, paint);
        paint.setColor(0xFFE0F2FE);
        canvas.drawCircle(-halfW * 0.06f, -halfH * 0.25f, halfW * 0.09f, paint);

        canvas.restore();
    }

    private void drawHud(Canvas canvas) {
        textPaint.setLetterSpacing(0.08f);
        textPaint.setTextSize(dp(12));
        textPaint.setColor(0xCCDDEBFF);
        textPaint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("SCORE", dp(20), dp(34), textPaint);

        textPaint.setLetterSpacing(0f);
        textPaint.setTextSize(dp(30));
        textPaint.setColor(0xFFFFFFFF);
        canvas.drawText(String.valueOf(score), dp(20), dp(66), textPaint);

        textPaint.setLetterSpacing(0.08f);
        textPaint.setTextSize(dp(12));
        textPaint.setColor(0xCCDDEBFF);
        textPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("LEVEL", w / 2f, dp(34), textPaint);

        textPaint.setLetterSpacing(0f);
        textPaint.setTextSize(dp(22));
        textPaint.setColor(0xFF22D3EE);
        canvas.drawText(level + "/" + MAX_LEVEL, w / 2f, dp(64), textPaint);

        textPaint.setLetterSpacing(0.08f);
        textPaint.setTextSize(dp(12));
        textPaint.setColor(0xCCDDEBFF);
        textPaint.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("BEST", w - dp(20), dp(34), textPaint);

        textPaint.setLetterSpacing(0f);
        textPaint.setTextSize(dp(24));
        textPaint.setColor(0xFFFFD166);
        canvas.drawText(String.valueOf(best), w - dp(20), dp(62), textPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
    }

    private void drawLevelBanner(Canvas canvas) {
        if (levelBannerTimer <= 0f) {
            return;
        }
        float alpha = Math.min(1f, levelBannerTimer / 0.6f);
        int textAlpha = (int) (255f * alpha);
        String title = level >= MAX_LEVEL ? "MAX LEVEL!" : "LEVEL UP!";
        String subtitle = "LEVEL " + level + " / " + MAX_LEVEL;
        float cx = w / 2f;
        float cy = h * 0.26f;

        textPaint.setLetterSpacing(0.04f);
        textPaint.setTextSize(dp(28));
        textPaint.setTextAlign(Paint.Align.CENTER);
        float titleWidth = textPaint.measureText(title);
        float pillW = Math.max(titleWidth, dp(150)) + dp(40);
        float pillH = dp(78);
        RectF pill = new RectF(cx - pillW / 2f, cy - pillH / 2f,
                cx + pillW / 2f, cy + pillH / 2f);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb((int) (230f * alpha), 10, 19, 36));
        canvas.drawRoundRect(pill, dp(18), dp(18), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.5f));
        paint.setColor(Color.argb((int) (102f * alpha), 34, 211, 238));
        canvas.drawRoundRect(pill, dp(18), dp(18), paint);

        textPaint.setColor(Color.argb(textAlpha, 34, 211, 238));
        canvas.drawText(title, cx, cy - dp(2), textPaint);

        textPaint.setTextSize(dp(15));
        textPaint.setLetterSpacing(0.06f);
        textPaint.setColor(Color.argb(textAlpha, 255, 255, 255));
        canvas.drawText(subtitle, cx, cy + dp(28), textPaint);

        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setLetterSpacing(0f);
    }

    private void drawReady(Canvas canvas) {
        float panelW = Math.min(w * 0.86f, dp(380));
        float panelH = Math.min(dp(300), h * 0.46f);
        float cy = h * 0.42f;
        panelRect.set(w / 2f - panelW / 2f, cy - panelH / 2f,
                w / 2f + panelW / 2f, cy + panelH / 2f);
        drawPanel(canvas, panelRect, 0xE60A1324, 0x5522D3EE);

        textPaint.setLetterSpacing(0.02f);
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setTextSize(Math.min(panelW * 0.13f, dp(40)));
        drawCentered(canvas, "SKY DODGE", w / 2f, panelRect.top + panelH * 0.28f);

        textPaint.setLetterSpacing(0f);
        textPaint.setColor(0xFFBFE3F5);
        textPaint.setTextSize(dp(15));
        drawCentered(canvas, "Dodge the falling rocks", w / 2f, panelRect.top + panelH * 0.40f);

        textPaint.setColor(0xFF93A9C4);
        textPaint.setTextSize(dp(13));
        drawCentered(canvas, "Drag anywhere to steer", w / 2f, panelRect.top + panelH * 0.50f);

        textPaint.setColor(0xFFFFD166);
        textPaint.setTextSize(dp(14));
        drawCentered(canvas, "BEST  " + best, w / 2f, panelRect.top + panelH * 0.62f);

        RectF button = new RectF(
                w / 2f - panelW * 0.32f,
                panelRect.bottom - dp(74),
                w / 2f + panelW * 0.32f,
                panelRect.bottom - dp(22));
        drawButton(canvas, button, "TAP TO START", 0xFF22D3EE, 0xFF06202A, dp(16));
    }

    private void drawGameOver(Canvas canvas) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xB3050B18);
        canvas.drawRect(0, 0, w, h, paint);

        float panelW = Math.min(w * 0.86f, dp(380));
        float panelH = Math.min(dp(340), h * 0.50f);
        float cy = h * 0.45f;
        panelRect.set(w / 2f - panelW / 2f, cy - panelH / 2f,
                w / 2f + panelW / 2f, cy + panelH / 2f);
        drawPanel(canvas, panelRect, 0xF20A1324, 0x66F87171);

        textPaint.setLetterSpacing(0.03f);
        textPaint.setColor(0xFFF87171);
        textPaint.setTextSize(Math.min(panelW * 0.11f, dp(32)));
        drawCentered(canvas, "GAME OVER", w / 2f, panelRect.top + panelH * 0.15f);

        textPaint.setLetterSpacing(0.08f);
        textPaint.setColor(0xFF22D3EE);
        textPaint.setTextSize(dp(14));
        drawCentered(canvas, "LEVEL " + level + " / " + MAX_LEVEL, w / 2f, panelRect.top + panelH * 0.25f);

        textPaint.setLetterSpacing(0.08f);
        textPaint.setColor(0xFFB9C7DA);
        textPaint.setTextSize(dp(12));
        drawCentered(canvas, "SCORE", w / 2f, panelRect.top + panelH * 0.36f);

        textPaint.setLetterSpacing(0f);
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setTextSize(dp(46));
        drawCentered(canvas, String.valueOf(score), w / 2f, panelRect.top + panelH * 0.49f);

        textPaint.setColor(0xFFFFD166);
        textPaint.setTextSize(dp(15));
        drawCentered(canvas, "BEST  " + best, w / 2f, panelRect.top + panelH * 0.61f);

        if (newBest) {
            textPaint.setColor(0xFF34D399);
            textPaint.setTextSize(dp(14));
            drawCentered(canvas, "NEW BEST!", w / 2f, panelRect.top + panelH * 0.69f);
        }

        restartRect.set(
                w / 2f - panelW * 0.34f,
                panelRect.bottom - dp(76),
                w / 2f + panelW * 0.34f,
                panelRect.bottom - dp(22));
        drawButton(canvas, restartRect, "RESTART", 0xFF22D3EE, 0xFF06202A, dp(16));
    }

    private void drawPanel(Canvas canvas, RectF rect, int fill, int stroke) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fill);
        canvas.drawRoundRect(rect, dp(22), dp(22), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.5f));
        paint.setColor(stroke);
        canvas.drawRoundRect(rect, dp(22), dp(22), paint);
    }

    private void drawButton(Canvas canvas, RectF rect, String label, int fill, int textColor, float size) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fill);
        canvas.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, paint);
        textPaint.setLetterSpacing(0.04f);
        textPaint.setTextSize(size);
        textPaint.setColor(textColor);
        textPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(label, rect.centerX(), rect.centerY() + size * 0.34f, textPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
    }

    private void drawCentered(Canvas canvas, String text, float cx, float baseline) {
        textPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(text, cx, baseline, textPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
    }

    private float clampX(float x) {
        float min = shipW * 0.5f + dp(4);
        float max = w - shipW * 0.5f - dp(4);
        if (max < min) {
            return w / 2f;
        }
        return Math.max(min, Math.min(max, x));
    }

    private float dp(float value) {
        return value * density;
    }

    private static final class Obstacle {
        final float[] points = new float[18];
        final float[] craters = new float[9];
        float x;
        float y;
        float r;
        float speed;
        float rot;
        float rotSpeed;

        Obstacle(float x, float y, float r, float speed, Random rnd) {
            this.x = x;
            this.y = y;
            this.r = r;
            this.speed = speed;
            this.rot = rnd.nextFloat() * 360f;
            this.rotSpeed = (rnd.nextFloat() - 0.5f) * 70f;
            int sides = 9;
            for (int i = 0; i < sides; i++) {
                double angle = i * Math.PI * 2 / sides;
                float radius = r * (0.82f + rnd.nextFloat() * 0.18f);
                points[i * 2] = (float) (Math.cos(angle) * radius);
                points[i * 2 + 1] = (float) (Math.sin(angle) * radius);
            }
            for (int i = 0; i < 3; i++) {
                double angle = rnd.nextDouble() * Math.PI * 2;
                float distance = rnd.nextFloat() * r * 0.45f;
                craters[i * 3] = (float) (Math.cos(angle) * distance);
                craters[i * 3 + 1] = (float) (Math.sin(angle) * distance);
                craters[i * 3 + 2] = r * (0.10f + rnd.nextFloat() * 0.09f);
            }
        }
    }
}
