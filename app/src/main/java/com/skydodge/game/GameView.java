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
    private static final int STATE_SHOP = 3;

    private static final int SHIP_COUNT = 5;
    private static final String[] SHIP_NAMES = {"SCOUT", "FALCON", "NOVA", "PHANTOM", "TITAN"};
    private static final int[] SHIP_PRICES = {0, 50, 200, 400, 1000};
    private static final int[] SHIP_BODY_COLORS = {
            0xFFE2E8F0, 0xFFFBBF24, 0xFF34D399, 0xFFA78BFA, 0xFFF87171};
    private static final int[] SHIP_ACCENT_COLORS = {
            0xFF38BDF8, 0xFFF97316, 0xFF059669, 0xFF6366F1, 0xFFDC2626};
    private static final float[] SHIP_CONTROL = {1f, 1.35f, 1.35f, 1.4f, 1.45f};
    private static final int[] SHIP_SCORE_MULT = {1, 1, 1, 2, 2};
    private static final int[] SHIP_COIN_STEP = {2, 2, 1, 1, 1};
    private static final int[] SHIP_SHIELDS = {0, 0, 0, 0, 1};
    private static final String[] SHIP_ABILITIES = {
            "STARTER - NO BONUS",
            "STEER +35%",
            "STEER + COINS x2",
            "COINS x2 + SCORE x2",
            "ALL BONUSES + SHIELD"};

    private static final float DIFFICULTY_MAX_SCORE = 250f;
    private static final int REWARD_COINS = 25;

    public interface AdHost {
        void onRoundFinished();

        void maybeShowInterstitial(Runnable onContinue);

        boolean isRewardedReady();

        void ensureRewardedLoaded();

        void showRewarded(Runnable onReward);
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF shipRect = new RectF();
    private final RectF restartRect = new RectF();
    private final RectF panelRect = new RectF();
    private final RectF startRect = new RectF();
    private final RectF readyShopRect = new RectF();
    private final RectF overShopRect = new RectF();
    private final RectF backRect = new RectF();
    private final RectF rewardRect = new RectF();
    private final RectF[] cardRects = new RectF[SHIP_COUNT];
    private final Random random = new Random();
    private final SharedPreferences prefs;
    private final AdHost adHost;
    private final List<Obstacle> obstacles = new ArrayList<>();
    private final boolean[] unlocked = new boolean[SHIP_COUNT];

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
    private int coins;
    private int runCoins;
    private int coinAccum;
    private int selectedShip;
    private int shopReturnState = STATE_READY;
    private boolean newBest;
    private boolean shieldReady;
    private float spawnTimer;
    private float invulnTimer;
    private float shieldBannerTimer;
    private String shopMessage = "";
    private float shopMessageTimer;

    private float[] starX = new float[0];
    private float[] starY = new float[0];
    private float[] starR = new float[0];
    private float[] starSpeed = new float[0];

    private Shader skyShader;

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

    public GameView(Context context, AdHost adHost) {
        super(context);
        this.adHost = adHost;
        density = context.getResources().getDisplayMetrics().density;
        prefs = context.getSharedPreferences("sky_dodge", Context.MODE_PRIVATE);
        best = prefs.getInt("best_score", 0);
        coins = prefs.getInt("coins", 0);
        selectedShip = prefs.getInt("selected_ship", 0);
        if (selectedShip < 0 || selectedShip >= SHIP_COUNT) {
            selectedShip = 0;
        }
        unlocked[0] = true;
        for (int i = 1; i < SHIP_COUNT; i++) {
            unlocked[i] = prefs.getBoolean("ship_unlocked_" + i, false);
        }
        if (!unlocked[selectedShip]) {
            selectedShip = 0;
        }
        for (int i = 0; i < SHIP_COUNT; i++) {
            cardRects[i] = new RectF();
        }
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
        if (shopMessageTimer > 0f) {
            shopMessageTimer = Math.max(0f, shopMessageTimer - dt);
        }
        if (shieldBannerTimer > 0f) {
            shieldBannerTimer = Math.max(0f, shieldBannerTimer - dt);
        }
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
        if (invulnTimer > 0f) {
            invulnTimer = Math.max(0f, invulnTimer - dt);
        }
        if (shieldBannerTimer > 0f) {
            shieldBannerTimer = Math.max(0f, shieldBannerTimer - dt);
        }

        prevShipX = shipX;
        float follow = Math.min(1f, dt * 14f * SHIP_CONTROL[selectedShip]);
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
            if (invulnTimer <= 0f && hitsShip(obstacle)) {
                if (shieldReady) {
                    shieldReady = false;
                    invulnTimer = 1.6f;
                    shieldBannerTimer = 1.4f;
                    iterator.remove();
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    continue;
                }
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
        float speed = h * (0.42f + 0.48f * difficultyProgress());
        obstacles.add(new Obstacle(x, y, radius, speed, random));
    }

    private float difficultyProgress() {
        return Math.min(1f, score / DIFFICULTY_MAX_SCORE);
    }

    private float spawnInterval() {
        return Math.max(0.35f, 0.95f - 0.60f * difficultyProgress());
    }

    private void onObstaclePassed() {
        score += SHIP_SCORE_MULT[selectedShip];
        coinAccum++;
        int step = SHIP_COIN_STEP[selectedShip];
        if (coinAccum >= step) {
            coinAccum -= step;
            coins++;
            runCoins++;
            prefs.edit().putInt("coins", coins).apply();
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
        newBest = score > best;
        if (newBest) {
            best = score;
            prefs.edit().putInt("best_score", best).apply();
        }
        prefs.edit().putInt("coins", coins).apply();
        if (adHost != null) {
            adHost.onRoundFinished();
        }
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        invalidate();
    }

    private void startGame() {
        score = 0;
        runCoins = 0;
        coinAccum = 0;
        newBest = false;
        shieldReady = SHIP_SHIELDS[selectedShip] > 0;
        invulnTimer = 0f;
        shieldBannerTimer = 0f;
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

    private void openShop(int returnState) {
        shopReturnState = returnState;
        shopMessage = "";
        shopMessageTimer = 0f;
        state = STATE_SHOP;
        if (adHost != null) {
            adHost.ensureRewardedLoaded();
        }
        invalidate();
    }

    private void continueAfterInterstitial(final Runnable action) {
        if (adHost != null) {
            adHost.maybeShowInterstitial(action);
        } else {
            action.run();
        }
    }

    private void claimRewardedCoins() {
        if (adHost == null || !adHost.isRewardedReady()) {
            if (adHost != null) {
                adHost.ensureRewardedLoaded();
            }
            shopMessage = "AD NOT READY - TRY AGAIN";
            shopMessageTimer = 1.8f;
            invalidate();
            return;
        }
        adHost.showRewarded(new Runnable() {
            @Override
            public void run() {
                coins += REWARD_COINS;
                prefs.edit().putInt("coins", coins).apply();
                shopMessage = "+" + REWARD_COINS + " COINS!";
                shopMessageTimer = 2.2f;
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                invalidate();
            }
        });
    }

    private void onShipCardTapped(int index) {
        if (index < 0 || index >= SHIP_COUNT) {
            return;
        }
        if (index == selectedShip) {
            shopMessage = SHIP_NAMES[index] + " IS EQUIPPED";
            shopMessageTimer = 1.4f;
            invalidate();
            return;
        }
        if (unlocked[index]) {
            selectedShip = index;
            prefs.edit().putInt("selected_ship", selectedShip).apply();
            shopMessage = SHIP_NAMES[index] + " EQUIPPED";
            shopMessageTimer = 1.6f;
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            invalidate();
            return;
        }
        int price = SHIP_PRICES[index];
        if (coins >= price) {
            coins -= price;
            unlocked[index] = true;
            selectedShip = index;
            prefs.edit()
                    .putInt("coins", coins)
                    .putBoolean("ship_unlocked_" + index, true)
                    .putInt("selected_ship", selectedShip)
                    .apply();
            shopMessage = SHIP_NAMES[index] + " UNLOCKED!";
            shopMessageTimer = 2f;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        } else {
            shopMessage = "NEED " + (price - coins) + " MORE COINS";
            shopMessageTimer = 1.6f;
        }
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX();
        float y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (state == STATE_READY) {
                    if (readyShopRect.contains(x, y)) {
                        openShop(STATE_READY);
                    } else {
                        startGame();
                        targetX = clampX(x);
                    }
                    return true;
                }
                if (state == STATE_OVER) {
                    if (overShopRect.contains(x, y)) {
                        continueAfterInterstitial(new Runnable() {
                            @Override
                            public void run() {
                                openShop(STATE_OVER);
                            }
                        });
                    } else if (restartRect.contains(x, y)) {
                        continueAfterInterstitial(new Runnable() {
                            @Override
                            public void run() {
                                startGame();
                            }
                        });
                    }
                    return true;
                }
                if (state == STATE_SHOP) {
                    if (rewardRect.contains(x, y)) {
                        claimRewardedCoins();
                        return true;
                    }
                    if (backRect.contains(x, y)) {
                        state = shopReturnState;
                        shopMessage = "";
                        shopMessageTimer = 0f;
                        invalidate();
                        return true;
                    }
                    for (int i = 0; i < SHIP_COUNT; i++) {
                        if (cardRects[i].contains(x, y)) {
                            onShipCardTapped(i);
                            return true;
                        }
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
        if (state != STATE_SHOP) {
            for (Obstacle obstacle : obstacles) {
                drawObstacle(canvas, obstacle);
            }
            drawShip(canvas);
            drawHud(canvas);
            drawShieldBanner(canvas);
        }
        if (state == STATE_READY) {
            drawReady(canvas);
        } else if (state == STATE_OVER) {
            drawGameOver(canvas);
        } else if (state == STATE_SHOP) {
            drawShop(canvas);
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
        float cx = shipX;
        float cy = shipY + halfH;

        if (SHIP_SHIELDS[selectedShip] > 0) {
            if (shieldReady) {
                float pulse = 0.85f + 0.15f * (float) Math.sin(flamePhase * 0.9f);
                float radius = shipW * 0.78f * pulse;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x2238BDF8);
                canvas.drawCircle(cx, cy, radius, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2f));
                paint.setColor(0xCC38BDF8);
                canvas.drawCircle(cx, cy, radius, paint);
            }
            if (invulnTimer > 0f) {
                float t = Math.max(0f, invulnTimer / 1.6f);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2f));
                paint.setColor(Color.argb((int) (180f * t), 34, 211, 238));
                canvas.drawCircle(cx, cy, shipW * (0.9f + (1f - t) * 0.7f), paint);
            }
        }

        drawShipBody(canvas, cx, cy, halfW, halfH, selectedShip, tilt, true);
    }

    private void drawShipBody(Canvas canvas, float cx, float cy, float halfW, float halfH,
                              int index, float tilt, boolean withFlame) {
        if (index < 0 || index >= SHIP_COUNT) {
            index = 0;
        }
        int bodyColor = SHIP_BODY_COLORS[index];
        int accentColor = SHIP_ACCENT_COLORS[index];

        canvas.save();
        canvas.translate(cx, cy);
        canvas.rotate(tilt);

        if (withFlame) {
            float flicker = 0.75f + 0.25f * (float) Math.sin(flamePhase);
            float flameLen = halfH * 0.60f * flicker;

            path.reset();
            path.moveTo(-halfW * 0.28f, halfH * 0.70f);
            path.lineTo(0f, halfH * 0.70f + flameLen);
            path.lineTo(halfW * 0.28f, halfH * 0.70f);
            path.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFF97316);
            canvas.drawPath(path, paint);

            path.reset();
            path.moveTo(-halfW * 0.14f, halfH * 0.70f);
            path.lineTo(0f, halfH * 0.70f + flameLen * 0.55f);
            path.lineTo(halfW * 0.14f, halfH * 0.70f);
            path.close();
            paint.setColor(0xFFFDE68A);
            canvas.drawPath(path, paint);
        }

        path.reset();
        switch (index) {
            case 1:
                // FALCON (redesigned): swept-wing interceptor silhouette.
                path.moveTo(0f, -halfH);
                path.lineTo(halfW * 0.20f, -halfH * 0.58f);
                path.lineTo(halfW * 0.52f, -halfH * 0.14f);
                path.lineTo(halfW, halfH * 0.10f);
                path.lineTo(halfW * 0.56f, halfH * 0.30f);
                path.lineTo(halfW * 0.42f, halfH * 0.72f);
                path.lineTo(halfW * 0.16f, halfH * 0.94f);
                path.lineTo(0f, halfH * 0.72f);
                path.lineTo(-halfW * 0.16f, halfH * 0.94f);
                path.lineTo(-halfW * 0.42f, halfH * 0.72f);
                path.lineTo(-halfW * 0.56f, halfH * 0.30f);
                path.lineTo(-halfW, halfH * 0.10f);
                path.lineTo(-halfW * 0.52f, -halfH * 0.14f);
                path.lineTo(-halfW * 0.20f, -halfH * 0.58f);
                break;
            case 2:
                path.moveTo(0f, -halfH);
                path.lineTo(halfW * 0.72f, halfH * 0.20f);
                path.lineTo(halfW * 0.56f, halfH * 0.86f);
                path.lineTo(0f, halfH * 0.58f);
                path.lineTo(-halfW * 0.56f, halfH * 0.86f);
                path.lineTo(-halfW * 0.72f, halfH * 0.20f);
                break;
            case 3:
                path.moveTo(0f, -halfH);
                path.lineTo(halfW * 0.26f, halfH * 0.02f);
                path.lineTo(halfW, halfH * 0.62f);
                path.lineTo(halfW * 0.30f, halfH * 0.48f);
                path.lineTo(0f, halfH * 0.92f);
                path.lineTo(-halfW * 0.30f, halfH * 0.48f);
                path.lineTo(-halfW, halfH * 0.62f);
                path.lineTo(-halfW * 0.26f, halfH * 0.02f);
                break;
            case 4:
                path.moveTo(0f, -halfH * 0.92f);
                path.lineTo(halfW * 0.44f, -halfH * 0.52f);
                path.lineTo(halfW, halfH * 0.06f);
                path.lineTo(halfW * 0.74f, halfH * 0.62f);
                path.lineTo(halfW * 0.28f, halfH * 0.86f);
                path.lineTo(-halfW * 0.28f, halfH * 0.86f);
                path.lineTo(-halfW * 0.74f, halfH * 0.62f);
                path.lineTo(-halfW, halfH * 0.06f);
                path.lineTo(-halfW * 0.44f, -halfH * 0.52f);
                break;
            default:
                // SCOUT (starter): keep original silhouette unchanged.
                path.moveTo(0f, -halfH);
                path.lineTo(halfW * 0.92f, halfH * 0.52f);
                path.lineTo(halfW * 0.40f, halfH * 0.86f);
                path.lineTo(0f, halfH * 0.66f);
                path.lineTo(-halfW * 0.40f, halfH * 0.86f);
                path.lineTo(-halfW * 0.92f, halfH * 0.52f);
                break;
        }
        path.close();

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(bodyColor);
        canvas.drawPath(path, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.6f));
        paint.setColor(0xFFE2E8F0);
        canvas.drawPath(path, paint);

        paint.setStyle(Paint.Style.FILL);
        if (index == 1) {
            // FALCON details: canopy + wing strakes (distinct from other ships).
            paint.setColor(accentColor);
            path.reset();
            path.moveTo(0f, -halfH * 0.46f);
            path.lineTo(halfW * 0.16f, -halfH * 0.08f);
            path.lineTo(0f, halfH * 0.12f);
            path.lineTo(-halfW * 0.16f, -halfH * 0.08f);
            path.close();
            canvas.drawPath(path, paint);
            paint.setColor(0xFFFFF7ED);
            canvas.drawCircle(-halfW * 0.04f, -halfH * 0.16f, halfW * 0.05f, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.6f));
            paint.setColor(accentColor);
            canvas.drawLine(-halfW * 0.82f, halfH * 0.10f, -halfW * 0.20f, halfH * 0.18f, paint);
            canvas.drawLine(halfW * 0.82f, halfH * 0.10f, halfW * 0.20f, halfH * 0.18f, paint);
            canvas.drawLine(-halfW * 0.30f, halfH * 0.46f, 0f, halfH * 0.58f, paint);
            canvas.drawLine(halfW * 0.30f, halfH * 0.46f, 0f, halfH * 0.58f, paint);
            canvas.drawLine(0f, halfH * 0.12f, 0f, halfH * 0.56f, paint);
        } else {
            // SCOUT/NOVA/PHANTOM/TITAN: preserve existing detail style.
            paint.setColor(accentColor);
            canvas.drawCircle(0f, -halfH * 0.18f, halfW * (index == 4 ? 0.30f : 0.24f), paint);
            paint.setColor(0xFFE0F2FE);
            canvas.drawCircle(-halfW * 0.06f, -halfH * 0.23f, halfW * 0.08f, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2f));
            paint.setColor(accentColor);
            canvas.drawLine(-halfW * 0.30f, halfH * 0.30f, halfW * 0.30f, halfH * 0.30f, paint);
        }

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
        canvas.drawText("COINS", w / 2f, dp(34), textPaint);

        textPaint.setLetterSpacing(0f);
        textPaint.setTextSize(dp(24));
        textPaint.setColor(0xFFFFD166);
        canvas.drawText(String.valueOf(coins), w / 2f, dp(62), textPaint);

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

    private void drawShieldBanner(Canvas canvas) {
        if (shieldBannerTimer <= 0f) {
            return;
        }
        float alpha = Math.min(1f, shieldBannerTimer / 0.5f);
        int textAlpha = (int) (255f * alpha);
        textPaint.setLetterSpacing(0.08f);
        textPaint.setTextSize(dp(20));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(Color.argb(textAlpha, 56, 189, 248));
        canvas.drawText("SHIELD!", w / 2f, h * 0.22f, textPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setLetterSpacing(0f);
    }

    private void drawReady(Canvas canvas) {
        float panelW = Math.min(w * 0.88f, dp(380));
        float panelH = Math.min(dp(330), h * 0.52f);
        float cy = h * 0.44f;
        panelRect.set(w / 2f - panelW / 2f, cy - panelH / 2f,
                w / 2f + panelW / 2f, cy + panelH / 2f);
        drawPanel(canvas, panelRect, 0xE60A1324, 0x5522D3EE);

        textPaint.setLetterSpacing(0.02f);
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setTextSize(Math.min(panelW * 0.12f, dp(38)));
        drawCentered(canvas, "SKY DODGE", w / 2f, panelRect.top + panelH * 0.22f);

        textPaint.setLetterSpacing(0f);
        textPaint.setColor(0xFFBFE3F5);
        textPaint.setTextSize(dp(14));
        drawCentered(canvas, "Dodge the falling rocks", w / 2f, panelRect.top + panelH * 0.34f);

        textPaint.setColor(0xFF93A9C4);
        textPaint.setTextSize(dp(12));
        drawCentered(canvas, "Drag anywhere to steer", w / 2f, panelRect.top + panelH * 0.42f);

        textPaint.setLetterSpacing(0.04f);
        textPaint.setTextSize(dp(13));
        textPaint.setColor(SHIP_ACCENT_COLORS[selectedShip]);
        drawCentered(canvas, SHIP_NAMES[selectedShip], w / 2f, panelRect.top + panelH * 0.51f);

        textPaint.setLetterSpacing(0f);
        textPaint.setTextSize(dp(11));
        textPaint.setColor(0xFF93A9C4);
        drawCentered(canvas, SHIP_ABILITIES[selectedShip], w / 2f, panelRect.top + panelH * 0.58f);

        textPaint.setColor(0xFFFFD166);
        textPaint.setTextSize(dp(12));
        drawCentered(canvas, "BEST  " + best + "     COINS  " + coins,
                w / 2f, panelRect.top + panelH * 0.66f);

        float btnTop = panelRect.bottom - dp(70);
        float btnBottom = panelRect.bottom - dp(20);
        float mid = w / 2f;
        startRect.set(mid - panelW * 0.40f, btnTop, mid - dp(6), btnBottom);
        readyShopRect.set(mid + dp(6), btnTop, mid + panelW * 0.40f, btnBottom);
        drawButton(canvas, startRect, "START", 0xFF22D3EE, 0xFF06202A, dp(15));
        drawButton(canvas, readyShopRect, "SHOP", 0x22FFFFFF, 0xFFFFFFFF, dp(15));
    }

    private void drawGameOver(Canvas canvas) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xB3050B18);
        canvas.drawRect(0, 0, w, h, paint);

        float panelW = Math.min(w * 0.86f, dp(380));
        float panelH = Math.min(dp(360), h * 0.56f);
        float cy = h * 0.45f;
        panelRect.set(w / 2f - panelW / 2f, cy - panelH / 2f,
                w / 2f + panelW / 2f, cy + panelH / 2f);
        drawPanel(canvas, panelRect, 0xF20A1324, 0x66F87171);

        textPaint.setLetterSpacing(0.03f);
        textPaint.setColor(0xFFF87171);
        textPaint.setTextSize(Math.min(panelW * 0.11f, dp(32)));
        drawCentered(canvas, "GAME OVER", w / 2f, panelRect.top + panelH * 0.14f);

        textPaint.setLetterSpacing(0.08f);
        textPaint.setColor(0xFFB9C7DA);
        textPaint.setTextSize(dp(12));
        drawCentered(canvas, "SCORE", w / 2f, panelRect.top + panelH * 0.25f);

        textPaint.setLetterSpacing(0f);
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setTextSize(dp(46));
        drawCentered(canvas, String.valueOf(score), w / 2f, panelRect.top + panelH * 0.38f);

        textPaint.setLetterSpacing(0.04f);
        textPaint.setColor(0xFFFFD166);
        textPaint.setTextSize(dp(14));
        drawCentered(canvas, "COINS  +" + runCoins, w / 2f, panelRect.top + panelH * 0.48f);

        textPaint.setLetterSpacing(0.08f);
        textPaint.setColor(0xFFFFD166);
        textPaint.setTextSize(dp(14));
        drawCentered(canvas, "BEST  " + best, w / 2f, panelRect.top + panelH * 0.56f);

        if (newBest) {
            textPaint.setColor(0xFF34D399);
            textPaint.setTextSize(dp(14));
            drawCentered(canvas, "NEW BEST!", w / 2f, panelRect.top + panelH * 0.64f);
        }

        float btnTop = panelRect.bottom - dp(70);
        float btnBottom = panelRect.bottom - dp(20);
        float mid = w / 2f;
        restartRect.set(mid - panelW * 0.40f, btnTop, mid - dp(6), btnBottom);
        overShopRect.set(mid + dp(6), btnTop, mid + panelW * 0.40f, btnBottom);
        drawButton(canvas, restartRect, "RESTART", 0xFF22D3EE, 0xFF06202A, dp(15));
        drawButton(canvas, overShopRect, "SHOP", 0x22FFFFFF, 0xFFFFFFFF, dp(15));
    }

    private void drawShop(Canvas canvas) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xD9050B18);
        canvas.drawRect(0, 0, w, h, paint);

        float panelW = Math.min(w * 0.92f, dp(400));
        float panelH = Math.min(h * 0.90f, dp(620));
        panelRect.set(w / 2f - panelW / 2f, h / 2f - panelH / 2f,
                w / 2f + panelW / 2f, h / 2f + panelH / 2f);
        drawPanel(canvas, panelRect, 0xF20A1324, 0x6622D3EE);

        textPaint.setLetterSpacing(0.04f);
        textPaint.setTextSize(dp(24));
        textPaint.setColor(0xFFFFFFFF);
        drawCentered(canvas, "SHIP SHOP", w / 2f, panelRect.top + dp(38));

        textPaint.setLetterSpacing(0.06f);
        textPaint.setTextSize(dp(13));
        textPaint.setColor(0xFFFFD166);
        drawCentered(canvas, "COINS  " + coins, w / 2f, panelRect.top + dp(60));

        textPaint.setLetterSpacing(0.05f);
        textPaint.setTextSize(dp(9));
        textPaint.setColor(0xFF93A9C4);
        drawCentered(canvas, "EACH SHIP IS STRONGER", w / 2f, panelRect.top + dp(76));
        textPaint.setLetterSpacing(0f);

        float cardsTop = panelRect.top + dp(90);
        float cardsBottom = panelRect.bottom - dp(72);
        float gap = dp(8);
        float cardH = (cardsBottom - cardsTop - gap * (SHIP_COUNT - 1)) / SHIP_COUNT;
        float inset = dp(14);
        for (int i = 0; i < SHIP_COUNT; i++) {
            RectF card = cardRects[i];
            card.set(panelRect.left + inset, cardsTop + i * (cardH + gap),
                    panelRect.right - inset, cardsTop + i * (cardH + gap) + cardH);
            drawShipCard(canvas, card, i);
        }

        float bottomTop = panelRect.bottom - dp(58);
        float bottomBottom = panelRect.bottom - dp(12);
        float midX = w / 2f;
        rewardRect.set(panelRect.left + inset, bottomTop, midX - dp(4), bottomBottom);
        backRect.set(midX + dp(4), bottomTop, panelRect.right - inset, bottomBottom);
        boolean rewardReady = adHost != null && adHost.isRewardedReady();
        drawButton(canvas, rewardRect, "WATCH AD +" + REWARD_COINS,
                rewardReady ? 0xFF34D399 : 0x2234D399,
                rewardReady ? 0xFF06251B : 0x9934D399, dp(12));
        drawButton(canvas, backRect, "BACK", 0x22FFFFFF, 0xFFFFFFFF, dp(15));

        if (shopMessageTimer > 0f && shopMessage.length() > 0) {
            float alpha = Math.min(1f, shopMessageTimer / 0.4f);
            int textAlpha = (int) (255f * alpha);
            textPaint.setLetterSpacing(0.03f);
            textPaint.setTextSize(dp(14));
            float textW = textPaint.measureText(shopMessage);
            float pillW = textW + dp(40);
            float pillH = dp(44);
            RectF pill = new RectF(w / 2f - pillW / 2f, h / 2f - pillH / 2f,
                    w / 2f + pillW / 2f, h / 2f + pillH / 2f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb((int) (235f * alpha), 10, 19, 36));
            canvas.drawRoundRect(pill, pillH / 2f, pillH / 2f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.4f));
            paint.setColor(Color.argb((int) (140f * alpha), 34, 211, 238));
            canvas.drawRoundRect(pill, pillH / 2f, pillH / 2f, paint);
            textPaint.setColor(Color.argb(textAlpha, 255, 255, 255));
            drawCentered(canvas, shopMessage, w / 2f, h / 2f + dp(5));
            textPaint.setLetterSpacing(0f);
        }
    }

    private void drawShipCard(Canvas canvas, RectF card, int index) {
        boolean owned = unlocked[index];
        boolean active = index == selectedShip;
        int price = SHIP_PRICES[index];

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(active ? 0x3322D3EE : 0x14FFFFFF);
        canvas.drawRoundRect(card, dp(16), dp(16), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.4f));
        paint.setColor(active ? 0xCC22D3EE : 0x22FFFFFF);
        canvas.drawRoundRect(card, dp(16), dp(16), paint);

        drawShipBody(canvas, card.left + dp(40), card.centerY(), dp(17), dp(22),
                index, 0f, false);

        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setLetterSpacing(0.02f);
        textPaint.setTextSize(dp(15));
        textPaint.setColor(owned ? 0xFFFFFFFF : 0xFFA9B8CC);
        canvas.drawText(SHIP_NAMES[index], card.left + dp(74), card.centerY() - dp(12), textPaint);

        textPaint.setLetterSpacing(0.03f);
        textPaint.setTextSize(dp(9.5f));
        textPaint.setColor(SHIP_ACCENT_COLORS[index]);
        canvas.drawText(SHIP_ABILITIES[index], card.left + dp(74), card.centerY() + dp(3), textPaint);

        textPaint.setLetterSpacing(0.04f);
        textPaint.setTextSize(dp(10));
        String status;
        int statusColor;
        if (active) {
            status = "SELECTED";
            statusColor = 0xFF34D399;
        } else if (owned) {
            status = "OWNED";
            statusColor = 0xFF93A9C4;
        } else {
            status = price + " COINS";
            statusColor = coins >= price ? 0xFFFFD166 : 0xFF8FA3BA;
        }
        textPaint.setColor(statusColor);
        canvas.drawText(status, card.left + dp(74), card.centerY() + dp(17), textPaint);
        textPaint.setLetterSpacing(0f);

        float pillW = dp(74);
        float pillH = dp(30);
        RectF pill = new RectF(card.right - dp(8) - pillW, card.centerY() - pillH / 2f,
                card.right - dp(8), card.centerY() + pillH / 2f);
        String label;
        int pillFill;
        int pillText;
        if (active) {
            label = "USED";
            pillFill = 0xFF22D3EE;
            pillText = 0xFF06202A;
        } else if (owned) {
            label = "EQUIP";
            pillFill = 0x33FFFFFF;
            pillText = 0xFFFFFFFF;
        } else if (coins >= price) {
            label = "BUY";
            pillFill = 0xFFFFD166;
            pillText = 0xFF241A00;
        } else {
            label = "LOCKED";
            pillFill = 0x1FFFFFFF;
            pillText = 0xFF8FA3BA;
        }
        drawButton(canvas, pill, label, pillFill, pillText, dp(11));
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
