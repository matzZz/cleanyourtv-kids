package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Calendar;
import java.util.Random;

/**
 * Kids mode's backdrop (Kids, kids_apps): a sunny meadow by day and a starry sky from 17:00 to 6:00, or an aquarium
 * by day and by night; shuffle() picks one of the two each time the kids come back to Home. Drawn on a 1920x1080 design canvas
 * scaled to the screen. No bitmaps, so it costs no memory and stays sharp; refresh() once a minute switches the scene
 * at the hour.
 */
final class KidsBackdrop extends Drawable {

    private static final float W = 1920f, H = 1080f;
    static final int NIGHT_FROM = 17, NIGHT_UNTIL = 6;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sky = new Paint();
    private final RectF oval = new RectF();
    private final Path back = new Path(), front = new Path(), moon = new Path();
    private final float[] stars;
    private boolean night;
    /** The aquarium instead of the meadow and the stars. */
    private boolean sea;
    // Aquarium: the sand, the surface's shimmer, the seaweed, a fish, the light rays, a jellyfish and the moon above.
    private final Path sand = new Path(), surface = new Path(), weed = new Path(), fish = new Path(), tail = new Path();
    private final Path rays = new Path(), nightRay = new Path(), jelly = new Path(), tentacles = new Path(), seaMoon = new Path();
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] bubbles, glow;
    // The meadow's animals: bees and butterflies by day; an owl, a hare, a hedgehog, bats and fireflies by night.
    private final Path beeTrail = new Path(), wings = new Path(), antennae = new Path();
    private final Path spikes = new Path(), hogBody = new Path(), hogFace = new Path(), smile = new Path();
    private final Path batWings = new Path(), ears = new Path(), tufts = new Path(), beak = new Path();
    private final DashPathEffect dots = new DashPathEffect(new float[]{2, 9}, 0);
    private static final float[][] FIREFLIES = {{420, 860}, {520, 820}, {900, 880}, {1100, 860}, {1300, 900},
            {1760, 820}, {1850, 640}, {140, 640}, {1800, 480}, {1200, 420}};

    KidsBackdrop() {
        night = isNight(Calendar.getInstance().get(Calendar.HOUR_OF_DAY));
        // Fixed seed: the same stars every time Home is drawn.
        Random r = new Random(7);
        stars = new float[70 * 4];
        for (int i = 0; i < stars.length; i += 4) {
            do {   // none on the moon
                stars[i] = r.nextFloat() * W;
                stars[i + 1] = r.nextFloat() * 760f;
            } while (Math.hypot(stars[i] - 1580, stars[i + 1] - 340) < 130);
            stars[i + 2] = 1.5f + r.nextFloat() * 3.5f;
            stars[i + 3] = 0.45f + r.nextFloat() * 0.55f;
        }
        Path disc = new Path();
        disc.addCircle(1580, 340, 96, Path.Direction.CW);   // between the pills and the dock
        Path bite = new Path();
        bite.addCircle(1622, 310, 88, Path.Direction.CW);
        moon.op(disc, bite, Path.Op.DIFFERENCE);
        bubbles = scatter(new Random(21), 26, 220, 760, 8, 22);
        glow = scatter(new Random(33), 46, 120, 880, 2, 3.5f);
        buildSea();
        buildAnimals();
        sea = new Random().nextBoolean();
        buildScene();
    }

    /** x, y, size and a 0..1 strength for n points over the water, none behind the tiles, the header or the pills. */
    private static float[] scatter(Random r, int n, float top, float depth, float size, float spread) {
        float[] p = new float[n * 4];
        for (int i = 0; i < p.length; i += 4) {
            do {
                p[i] = r.nextFloat() * W;
                p[i + 1] = top + r.nextFloat() * depth;
            } while (p[i] > 220 && p[i] < 1700 && p[i + 1] > 500 && p[i + 1] < 820
                    || p[i] < 1060 && p[i + 1] < 420 || p[i] > 1200 && p[i + 1] < 170);
            p[i + 2] = size + r.nextFloat() * spread;
            p[i + 3] = 0.35f + r.nextFloat() * 0.5f;
        }
        return p;
    }

    /** The aquarium's shapes, the same as on the preview page; only their colours change by night. */
    private void buildSea() {
        sand.moveTo(0, 1010);
        sand.cubicTo(400, 980, 800, 1000, 1200, 1020);
        sand.cubicTo(1600, 1040, 1700, 1000, 1920, 1010);
        sand.lineTo(W, H);
        sand.lineTo(0, H);
        sand.close();
        surface.moveTo(0, 0);
        surface.lineTo(W, 0);
        surface.lineTo(W, 60);
        surface.cubicTo(1600, 100, 1300, 40, 960, 80);
        surface.cubicTo(620, 120, 300, 40, 0, 70);
        surface.close();
        for (float[] w : new float[][]{{120, 300}, {190, 220}, {1780, 280}, {1850, 200}}) {
            float x = w[0], h = w[1];
            weed.moveTo(x, H);
            weed.cubicTo(x - 30, H - h * 0.35f, x + 30, H - h * 0.65f, x, H - h);
        }
        fish.addOval(new RectF(-46, -26, 46, 26), Path.Direction.CW);
        tail.moveTo(40, 0);
        tail.lineTo(76, -24);
        tail.lineTo(76, 24);
        tail.close();
        rays.moveTo(380, 0);
        rays.lineTo(520, 0);
        rays.lineTo(760, H);
        rays.lineTo(560, H);
        rays.close();
        rays.moveTo(1180, 0);
        rays.lineTo(1260, 0);
        rays.lineTo(1420, H);
        rays.lineTo(1300, H);
        rays.close();
        nightRay.moveTo(1060, 0);
        nightRay.lineTo(1240, 0);
        nightRay.lineTo(1060, H);
        nightRay.lineTo(780, H);
        nightRay.close();
        jelly.moveTo(-40, 0);
        jelly.arcTo(new RectF(-40, -34, 40, 34), 180, 180);
        jelly.quadTo(20, 8, 0, 0);
        jelly.quadTo(-20, 8, -40, 0);
        jelly.close();
        for (int t : new int[]{-28, -10, 10, 28}) {
            tentacles.moveTo(t, 4);
            tentacles.rQuadTo(8, 24, 0, 48);
            tentacles.rQuadTo(-8, 24, 0, 48);
        }
        Path disc = new Path();
        disc.addCircle(1130, 120, 44, Path.Direction.CW);   // between the greeting and the pills
        Path bite = new Path();
        bite.addCircle(1152, 104, 40, Path.Direction.CW);
        seaMoon.op(disc, bite, Path.Op.DIFFERENCE);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
    }

    /** The meadow's animals, the same shapes as on the preview page, each around its own 0,0. */
    private void buildAnimals() {
        beeTrail.moveTo(38, 6);
        beeTrail.rQuadTo(24, -18, 48, 0);
        beeTrail.rQuadTo(24, 18, 48, 0);
        antennae.moveTo(-2, -24);
        antennae.rQuadTo(-6, -14, -12, -16);
        antennae.moveTo(2, -24);
        antennae.rQuadTo(6, -14, 12, -16);
        spikes.moveTo(-60, 0);
        float[] zig = {8, -30, 10, 22, 6, -36, 12, 30, 8, -38, 12, 34, 10, -32, 8, 30, 10, -24, 4, 44};
        for (int i = 0; i < zig.length; i += 2) spikes.rLineTo(zig[i], zig[i + 1]);
        spikes.close();
        hogBody.moveTo(-58, 0);
        hogBody.cubicTo(-58, -40, 40, -40, 46, 0);
        hogBody.close();
        hogFace.moveTo(30, -22);
        hogFace.cubicTo(50, -22, 70, -10, 76, -2);
        hogFace.cubicTo(60, 4, 40, 4, 30, 0);
        hogFace.close();
        // A bat's wing, scalloped underneath; the other one is its mirror.
        batWings.moveTo(-12, -4);
        batWings.cubicTo(-30, -26, -56, -20, -66, -6);
        batWings.cubicTo(-56, -8, -52, 0, -48, 4);
        batWings.cubicTo(-40, -2, -34, 2, -30, 8);
        batWings.cubicTo(-24, 2, -18, 4, -12, 6);
        batWings.close();
        Path mirror = new Path(batWings);
        android.graphics.Matrix flip = new android.graphics.Matrix();
        flip.setScale(-1, 1);
        mirror.transform(flip);
        batWings.addPath(mirror);
        ears.moveTo(-9, -24);
        ears.lineTo(-11, -40);
        ears.lineTo(-1, -30);
        ears.close();
        ears.moveTo(9, -24);
        ears.lineTo(11, -40);
        ears.lineTo(1, -30);
        ears.close();
        tufts.moveTo(-34, -40);
        tufts.lineTo(-26, -72);
        tufts.lineTo(-12, -50);
        tufts.close();
        tufts.moveTo(34, -40);
        tufts.lineTo(26, -72);
        tufts.lineTo(12, -50);
        tufts.close();
        beak.moveTo(-7, -6);
        beak.lineTo(7, -6);
        beak.lineTo(0, 6);
        beak.close();
    }

    private void drawBee(Canvas c, float x, float y, boolean flip) {
        int save = c.save();
        c.translate(x, y);
        c.scale(flip ? -1 : 1, 1);
        stroke.setStrokeWidth(3);
        stroke.setColor(0xCCFFFFFF);
        stroke.setPathEffect(dots);
        c.drawPath(beeTrail, stroke);
        stroke.setPathEffect(null);
        color(0xD9FFFFFF);
        rotatedOval(c, -4, -20, 13, 17, -20);
        color(0xBFFFFFFF);
        rotatedOval(c, 10, -18, 11, 14, 20);
        color(0xFFFFD54F);
        oval(c, 0, 0, 26, 18);
        stroke.setStrokeWidth(7);
        stroke.setColor(0xFF3E2723);
        stroke.setStrokeCap(Paint.Cap.BUTT);
        c.drawLine(-6, -17, -6, 17, stroke);
        c.drawLine(8, -15, 8, 15, stroke);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeWidth(3);
        c.drawLine(26, 0, 35, 0, stroke);
        color(0xFF3E2723);
        c.drawCircle(-22, -3, 3.2f, paint);
        smile(c, -26, 5, 9, 2.5f, 0xFF3E2723);
        c.restoreToCount(save);
    }

    private void drawButterfly(Canvas c, float x, float y, int top, int bottom, float tilt) {
        int save = c.save();
        c.translate(x, y);
        c.rotate(tilt);
        color(top);
        oval(c, -20, -14, 22, 17);
        oval(c, 20, -14, 22, 17);
        color(bottom);
        oval(c, -15, 13, 14, 12);
        oval(c, 15, 13, 14, 12);
        color(0xB3FFFFFF);
        c.drawCircle(-20, -14, 6, paint);
        c.drawCircle(20, -14, 6, paint);
        color(0xFF4A3A5C);
        oval.set(-3.5f, -24, 3.5f, 22);
        c.drawRoundRect(oval, 3.5f, 3.5f, paint);
        stroke.setStrokeWidth(2.5f);
        stroke.setColor(0xFF4A3A5C);
        c.drawPath(antennae, stroke);
        c.restoreToCount(save);
    }

    private void drawOwl(Canvas c, float x, float y) {
        int save = c.save();
        c.translate(x, y);
        color(0xFF8D6E63);
        c.drawPath(tufts, paint);
        oval(c, 0, 0, 44, 54);
        color(0xFFD7CCC8);
        oval(c, 0, 14, 28, 34);
        for (int side : new int[]{-1, 1}) {
            color(0xFFFFFFFF);
            c.drawCircle(17 * side, -20, 15, paint);
            color(0xFF3E2723);
            c.drawCircle(15 * side, -19, 7, paint);
            color(0xFFFFFFFF);
            c.drawCircle(side < 0 ? -13 : 17, -22, 2.5f, paint);
        }
        color(0xFFFFB74D);
        c.drawPath(beak, paint);
        stroke.setStrokeWidth(4);
        stroke.setColor(0xFFFFB74D);
        for (int f : new int[]{-14, -8, 8, 14}) c.drawLine(f, 54, f, 62, stroke);
        c.restoreToCount(save);
    }

    /** The hare, brown so it doesn't shine out of the night. */
    private void drawHare(Canvas c, float x, float y) {
        int save = c.save();
        c.translate(x, y);
        color(0xFFD7CCC8);
        oval(c, -34, -6, 12, 11);
        color(0xFFA1887F);
        oval(c, 0, 0, 40, 28);
        rotatedOval(c, 34, -30, 12, 40, 14);
        rotatedOval(c, 50, -30, 12, 40, 30);
        color(0xFFD7A9A9);
        rotatedOval(c, 34, -30, 5, 28, 14);
        color(0xFFA1887F);
        c.drawCircle(38, -18, 22, paint);
        color(0xFF3E2723);
        c.drawCircle(44, -22, 4, paint);
        color(0xFFF48FB1);
        c.drawCircle(58, -14, 3.5f, paint);
        smile(c, 50, -8, 10, 2.5f, 0xFF3E2723);
        c.restoreToCount(save);
    }

    private void drawHedgehog(Canvas c, float x, float y) {
        int save = c.save();
        c.translate(x, y);
        color(0xFF5D4037);
        c.drawPath(spikes, paint);
        color(0xFF6D4C41);
        c.drawPath(hogBody, paint);
        color(0xFFE0C3A0);
        c.drawPath(hogFace, paint);
        color(0xFF3E2723);
        c.drawCircle(78, -3, 5, paint);
        smile(c, 44, -14, 12, 3, 0xFF3E2723);   // a shut, sleepy eye
        color(0xB3F48FB1);
        c.drawCircle(54, -5, 4, paint);
        c.restoreToCount(save);
    }

    private void drawBat(Canvas c, float x, float y, float s, float tilt) {
        int save = c.save();
        c.translate(x, y);
        c.rotate(tilt);
        c.scale(s, s);
        color(0xFF5E548E);
        c.drawPath(batWings, paint);
        c.drawPath(ears, paint);
        oval(c, 0, 0, 14, 16);
        c.drawCircle(0, -16, 11, paint);
        for (int side : new int[]{-1, 1}) {
            color(0xFFFFFFFF);
            c.drawCircle(4.5f * side, -18, 3.6f, paint);
            color(0xFF263238);
            c.drawCircle(4.5f * side, -17.5f, 1.8f, paint);
        }
        smile(c, -4, -11, 8, 2, 0xFFFFFFFF);
        c.restoreToCount(save);
    }

    /** A little smile from x,y, w wide. */
    private void smile(Canvas c, float x, float y, float w, float width, int argb) {
        smile.rewind();
        smile.moveTo(x, y);
        smile.rQuadTo(w / 2, w * 0.45f, w, 0);
        stroke.setStrokeWidth(width);
        stroke.setColor(argb);
        c.drawPath(smile, stroke);
    }

    private void rotatedOval(Canvas c, float cx, float cy, float rx, float ry, float degrees) {
        int save = c.save();
        c.rotate(degrees, cx, cy);
        oval(c, cx, cy, rx, ry);
        c.restoreToCount(save);
    }

    /** Back on the kids' Home: meadow or aquarium, at random. */
    void shuffle() {
        if (System.currentTimeMillis() < previewUntil) return;   // tvhome://backdrop is showing one
        boolean now = new Random().nextBoolean();
        if (now == sea) return;
        sea = now;
        buildScene();
        invalidateSelf();
    }

    static boolean isNight(int hour) {
        return hour >= NIGHT_FROM || hour < NIGHT_UNTIL;
    }

    boolean isSea() {
        return sea;
    }

    boolean isNightNow() {
        return night;
    }

    /** tvhome://backdrop: this scene for a while, whatever the hour; refresh() then puts the real one back. */
    private long previewUntil;
    private boolean realSea;

    void preview(boolean sea, boolean night, long ms) {
        if (previewUntil == 0) realSea = this.sea;
        previewUntil = System.currentTimeMillis() + ms;
        this.sea = sea;
        this.night = night;
        buildScene();
        invalidateSelf();
    }

    /** Once a minute: true when the scene changed (and was redrawn). */
    boolean refresh() {
        boolean now = isNight(Calendar.getInstance().get(Calendar.HOUR_OF_DAY));
        if (previewUntil != 0) {
            if (System.currentTimeMillis() < previewUntil) return false;
            previewUntil = 0;
            sea = realSea;
            night = now;
            buildScene();
            invalidateSelf();
            return true;
        }
        if (now == night) return false;
        night = now;
        buildScene();
        invalidateSelf();
        return true;
    }

    /** Hills (two layers) and the sky gradient of the current scene; the same curves as the preview page. */
    private void buildScene() {
        back.rewind();
        front.rewind();
        if (night) {
            back.moveTo(0, 900);
            back.cubicTo(320, 820, 640, 840, 960, 900);
            back.cubicTo(1280, 960, 1560, 950, 1920, 860);
            front.moveTo(0, 980);
            front.cubicTo(420, 920, 820, 940, 1200, 990);
            front.cubicTo(1580, 1040, 1700, 1030, 1920, 980);
            sky.setShader(sea ? new LinearGradient(0, 0, 0, H, 0xFF1F5A8C, 0xFF0F3361, Shader.TileMode.CLAMP)
                    : new LinearGradient(0, 0, 0, H, 0xFF141A4A, 0xFF4A2F7A, Shader.TileMode.CLAMP));
        } else {
            back.moveTo(0, 860);
            back.cubicTo(300, 760, 620, 770, 900, 840);
            back.cubicTo(1180, 910, 1500, 900, 1920, 800);
            front.moveTo(0, 950);
            front.cubicTo(380, 870, 760, 900, 1100, 960);
            front.cubicTo(1440, 1020, 1660, 1010, 1920, 930);
            sky.setShader(sea ? new LinearGradient(0, 0, 0, H, 0xFF45C9C0, 0xFF1A7E9C, Shader.TileMode.CLAMP)
                    : new LinearGradient(0, 0, 0, H, 0xFF3F97D9, 0xFFA8DCF7, Shader.TileMode.CLAMP));
        }
        for (Path p : new Path[]{back, front}) {
            p.lineTo(W, H);
            p.lineTo(0, H);
            p.close();
        }
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        int save = canvas.save();
        canvas.translate(b.left, b.top);
        canvas.scale(b.width() / W, b.height() / H);
        canvas.drawRect(0, 0, W, H, sky);
        if (sea) drawSea(canvas);
        else if (night) drawNight(canvas);
        else drawDay(canvas);
        canvas.restoreToCount(save);
    }

    private void drawDay(Canvas c) {
        color(0x40FFF8E1);
        c.drawCircle(1560, 340, 150, paint);
        color(0xFFFFD54F);
        c.drawCircle(1560, 340, 110, paint);
        color(0xFFFFFFFF);
        oval(c, 260, 540, 120, 46);   // left of the tiles, clear of the header's lines
        oval(c, 330, 510, 80, 56);
        oval(c, 200, 520, 60, 40);
        oval(c, 1180, 330, 100, 36);
        oval(c, 1240, 306, 64, 44);
        color(0xFF8BC34A);
        c.drawPath(back, paint);
        color(0xFF558B2F);
        c.drawPath(front, paint);
        int[][] flowers = {{240, 905, 0xFFFF7043}, {330, 930, 0xFFFFF176}, {1500, 960, 0xFFF06292},
                {1610, 940, 0xFFFFFFFF}, {1720, 975, 0xFFFFB74D}};
        for (int[] f : flowers) {
            color(f[2]);
            c.drawCircle(f[0], f[1], 13, paint);
            color(0xFFF9A825);
            c.drawCircle(f[0], f[1], 5, paint);
        }
        drawBee(c, 560, 860, false);
        drawBee(c, 1400, 850, true);
        drawBee(c, 1860, 560, true);
        drawButterfly(c, 150, 720, 0xFFF48FB1, 0xFFCE93D8, -12);
        drawButterfly(c, 1790, 720, 0xFFFFB74D, 0xFFFFE082, 10);
        drawButterfly(c, 1020, 880, 0xFF81D4FA, 0xFFB39DDB, -6);
        drawButterfly(c, 1330, 190, 0xFFF06292, 0xFFFFCC80, 14);
    }

    private void drawNight(Canvas c) {
        for (int i = 0; i < stars.length; i += 4) {
            color(0xFFFFFFFF);
            paint.setAlpha(Math.round(stars[i + 3] * 255));
            c.drawCircle(stars[i], stars[i + 1], stars[i + 2], paint);
        }
        color(0xFFFFF4C2);
        c.drawPath(moon, paint);
        color(0xFF1D3B3A);
        c.drawPath(back, paint);
        color(0xFF132B2A);
        c.drawPath(front, paint);
        for (float[] f : FIREFLIES) {
            color(0x38FFF59D);
            c.drawCircle(f[0], f[1], 16, paint);
            color(0xFFFFF59D);
            c.drawCircle(f[0], f[1], 5, paint);
        }
        drawOwl(c, 150, 835);
        drawHare(c, 640, 915);
        drawHedgehog(c, 1480, 955);
        drawBat(c, 1260, 250, 1f, -8);
        drawBat(c, 1800, 260, 0.8f, 10);
        drawBat(c, 1170, 470, 0.7f, 6);
    }

    private void drawSea(Canvas c) {
        color(night ? 0x598FB4E0 : 0x66B8F0D8);
        c.drawPath(surface, paint);
        if (night) {
            color(0x1AD8E4FF);
            c.drawPath(nightRay, paint);
            for (int i = 0; i < glow.length; i += 4) {
                color(0xFF9FF3FF);
                paint.setAlpha(Math.round(glow[i + 3] * 255));
                c.drawCircle(glow[i], glow[i + 1], glow[i + 2], paint);
            }
            drawJelly(c, 1500, 400, 1f, 0xFFFF9BE6);
            drawJelly(c, 250, 830, 0.75f, 0xFF8FE9FF);
            drawFish(c, 1250, 430, 0.8f, true, 0xFF4FC3F7);
            drawFish(c, 440, 940, 0.9f, false, 0xFFFF7043);
            drawFish(c, 780, 890, 0.7f, false, 0xFFFFD54F);
        } else {
            color(0x2EFFF1C4);   // warm sunlight through the water
            c.drawPath(rays, paint);
            stroke.setStrokeWidth(3);
            stroke.setColor(0x8CE0F7FA);
            for (int i = 0; i < bubbles.length; i += 4) c.drawCircle(bubbles[i], bubbles[i + 1], bubbles[i + 2], stroke);
            drawFish(c, 1500, 420, 1f, true, 0xFFFFB300);
            drawFish(c, 330, 880, 1f, false, 0xFFFFB300);
            drawJelly(c, 1180, 330, 0.7f, 0xFFFF9BE6);
            drawJelly(c, 720, 880, 0.6f, 0xFFB39DDB);
            drawJelly(c, 1010, 900, 0.55f, 0xFF8FE9FF);
        }
        drawFish(c, 1620, night ? 900 : 870, 1f, true, night ? 0xFFFFB300 : 0xFFFF7043);
        drawFish(c, night ? 1440 : 1460, night ? 1000 : 990, 0.8f, true, 0xFFAB47BC);
        color(night ? 0xFF5A5478 : 0xFFF3D9A4);
        c.drawPath(sand, paint);
        color(night ? 0xFF9C8BBA : 0xFFFF8A80);
        c.drawCircle(1000, 1032, 10, paint);
        c.drawCircle(1026, 1040, 7, paint);
        stroke.setStrokeWidth(22);
        stroke.setColor(night ? 0xFF22704F : 0xFF2E7D32);
        c.drawPath(weed, stroke);
    }

    /** One smiling fish facing left (or right, flipped). */
    private void drawFish(Canvas c, float x, float y, float s, boolean flip, int argb) {
        int save = c.save();
        c.translate(x, y);
        c.scale(flip ? -s : s, s);
        color(argb);
        c.drawPath(fish, paint);
        c.drawPath(tail, paint);
        color(0xFFFFFFFF);
        c.drawCircle(-22, -6, 6, paint);
        color(0xFF263238);
        c.drawCircle(-23, -6, 3, paint);
        stroke.setStrokeWidth(3.5f);
        stroke.setColor(0xFF263238);
        oval.set(-40, -2, -24, 12);
        c.drawArc(oval, 30, 120, false, stroke);
        c.restoreToCount(save);
    }

    private void drawJelly(Canvas c, float x, float y, float s, int argb) {
        int save = c.save();
        c.translate(x, y);
        c.scale(s, s);
        color(argb);
        paint.setAlpha(46);
        c.drawCircle(0, 0, 70, paint);
        paint.setAlpha(230);
        c.drawPath(jelly, paint);
        stroke.setStrokeWidth(5);
        stroke.setColor(argb);
        stroke.setAlpha(180);
        c.drawPath(tentacles, stroke);
        c.restoreToCount(save);
    }

    private void color(int argb) {
        paint.setColor(argb);
    }

    private void oval(Canvas c, float cx, float cy, float rx, float ry) {
        oval.set(cx - rx, cy - ry, cx + rx, cy + ry);
        c.drawOval(oval, paint);
    }

    @Override
    public void setAlpha(int alpha) {
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
    }

    @Override
    public int getOpacity() {
        return PixelFormat.OPAQUE;
    }
}
