package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;

/**
 * The picture on kids mode's out-of-time notice (MainActivity.refreshKidsTime), one per reason, drawn like the Kids
 * tile: the three kids playing (a break), waving with hearts (the day's time is used up), asleep under the moon
 * (evening), a sun coming up with a clock at the starting time (too early), a friendly lock (locked). A ring around
 * it empties towards the TV going to standby (setCountdown), for kids who can't read the seconds yet.
 */
final class KidsStopArt extends View {

    enum Scene { BREAK, DONE, SLEEP, EARLY, LOCKED }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Path path = new Path(), moon = new Path(), bite = new Path(), disc = new Path();
    private final Drawable awake, asleep;
    private Scene scene = Scene.BREAK;
    /** Minute of the day the clock in EARLY shows. */
    private int clockMinute = 10 * 60;
    /** Share of the minute to standby still left, 1 to 0; below 0: no countdown, no ring. */
    private float countdown = -1f;

    KidsStopArt(Context ctx) {
        super(ctx);
        awake = ctx.getDrawable(R.drawable.ic_kids);
        asleep = ctx.getDrawable(R.drawable.ic_kids_sleep);
    }

    void show(Scene scene, int clockMinute) {
        if (this.scene == scene && this.clockMinute == clockMinute) return;
        this.scene = scene;
        this.clockMinute = clockMinute;
        invalidate();
    }

    void setCountdown(float left) {
        if (Math.abs(left - countdown) < 0.001f) return;
        countdown = left;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), s = Math.min(w, h);
        float cx = w / 2f, cy = h / 2f, r = s / 2f;
        // A soft disc behind the picture, and the countdown ring on its edge.
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x26FFFFFF);
        c.drawCircle(cx, cy, r * 0.92f, paint);
        if (countdown >= 0f) {
            float stroke = s * 0.045f;
            box.set(cx - r + stroke, cy - r + stroke, cx + r - stroke, cy + r - stroke);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(0x33FFFFFF);
            c.drawArc(box, 0, 360, false, paint);
            paint.setColor(0xFFFFD54F);
            c.drawArc(box, -90, 360f * countdown, false, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        // Everything inside the disc, clear of the ring.
        int save = c.save();
        disc.rewind();
        disc.addCircle(cx, cy, r * 0.9f, Path.Direction.CW);
        c.clipPath(disc);
        switch (scene) {
            case BREAK: drawBreak(c, cx, cy, s); break;
            case DONE: drawDone(c, cx, cy, s); break;
            case SLEEP: drawSleep(c, cx, cy, s); break;
            case EARLY: drawEarly(c, cx, cy, s); break;
            default: drawLock(c, cx, cy, s); break;
        }
        c.restoreToCount(save);
    }

    /** The three heads (ic_kids, 69:28) centred at (cx, cy), w wide. */
    private void heads(Canvas c, Drawable d, float cx, float cy, float w) {
        float hgt = w * 28f / 69f;
        d.setBounds(Math.round(cx - w / 2), Math.round(cy - hgt / 2), Math.round(cx + w / 2), Math.round(cy + hgt / 2));
        d.draw(c);
    }

    private void drawBreak(Canvas c, float cx, float cy, float s) {
        heads(c, awake, cx, cy + s * 0.16f, s * 0.74f);
        // A beach ball, top left.
        float bx = cx - s * 0.20f, by = cy - s * 0.18f, br = s * 0.11f;
        int[] colours = {0xFFE53935, 0xFFFFFFFF, 0xFF1E88E5, 0xFFFFFFFF, 0xFFFDD835, 0xFFFFFFFF};
        box.set(bx - br, by - br, bx + br, by + br);
        for (int i = 0; i < 6; i++) {
            paint.setColor(colours[i]);
            c.drawArc(box, i * 60f, 60f, true, paint);
        }
        // Three crayons, top right.
        int[] crayons = {0xFFE53935, 0xFF43A047, 0xFF8E24AA};
        for (int i = 0; i < 3; i++) {
            c.save();
            c.rotate(-25f + i * 18f, cx + s * 0.20f, cy - s * 0.12f);
            float x = cx + s * 0.20f - s * 0.025f + (i - 1) * s * 0.06f, top = cy - s * 0.30f, len = s * 0.20f;
            paint.setColor(crayons[i]);
            box.set(x, top + s * 0.04f, x + s * 0.05f, top + len);
            c.drawRoundRect(box, s * 0.01f, s * 0.01f, paint);
            path.rewind();
            path.moveTo(x, top + s * 0.04f);
            path.lineTo(x + s * 0.025f, top);
            path.lineTo(x + s * 0.05f, top + s * 0.04f);
            path.close();
            paint.setColor(0xFFFFE0B2);
            c.drawPath(path, paint);
            c.restore();
        }
    }

    private void drawDone(Canvas c, float cx, float cy, float s) {
        heads(c, awake, cx, cy + s * 0.16f, s * 0.74f);
        heart(c, cx - s * 0.20f, cy - s * 0.20f, s * 0.09f, 0xFFF06292);
        heart(c, cx, cy - s * 0.27f, s * 0.11f, 0xFFE53935);
        heart(c, cx + s * 0.20f, cy - s * 0.20f, s * 0.09f, 0xFFBA68C8);
    }

    private void heart(Canvas c, float x, float y, float r, int colour) {
        path.rewind();
        path.moveTo(x, y + r);
        path.cubicTo(x - r * 1.6f, y - r * 0.2f, x - r * 0.7f, y - r * 1.4f, x, y - r * 0.5f);
        path.cubicTo(x + r * 0.7f, y - r * 1.4f, x + r * 1.6f, y - r * 0.2f, x, y + r);
        path.close();
        paint.setColor(colour);
        c.drawPath(path, paint);
    }

    private void drawSleep(Canvas c, float cx, float cy, float s) {
        heads(c, asleep, cx, cy + s * 0.16f, s * 0.74f);
        // A small moon and "Z z z" drifting up.
        moon.rewind();
        bite.rewind();
        moon.addCircle(cx - s * 0.18f, cy - s * 0.20f, s * 0.09f, Path.Direction.CW);
        bite.addCircle(cx - s * 0.14f, cy - s * 0.23f, s * 0.08f, Path.Direction.CW);
        moon.op(bite, Path.Op.DIFFERENCE);
        paint.setColor(0xFFFFF4C2);
        c.drawPath(moon, paint);
        paint.setColor(0xFFFFFFFF);
        paint.setFakeBoldText(true);
        float[] size = {0.09f, 0.11f, 0.13f};
        for (int i = 0; i < 3; i++) {
            paint.setTextSize(s * size[i]);
            c.drawText("Z", cx + s * (0.04f + i * 0.08f), cy - s * (0.08f + i * 0.08f), paint);
        }
        paint.setFakeBoldText(false);
    }

    private void drawEarly(Canvas c, float cx, float cy, float s) {
        // A little sun peeking over a hill at the bottom.
        float horizon = cy + s * 0.30f;
        paint.setColor(0xFFFFD54F);
        c.drawCircle(cx + s * 0.20f, horizon, s * 0.10f, paint);
        paint.setColor(0xFF7CB342);
        box.set(cx - s * 0.60f, horizon - s * 0.02f, cx + s * 0.60f, horizon + s * 0.40f);
        c.drawOval(box, paint);
        // A big clock at the starting time: white face, hour marks, 12 3 6 9, a short thick and a long hand.
        float ky = cy - s * 0.04f, kr = s * 0.27f;
        paint.setColor(0xFFFFFFFF);
        c.drawCircle(cx, ky, kr, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(0xFFE53935);
        paint.setStrokeWidth(s * 0.025f);
        c.drawCircle(cx, ky, kr, paint);
        paint.setColor(0xFF90A4AE);
        paint.setStrokeWidth(s * 0.012f);
        for (int i = 0; i < 12; i++) {
            if (i % 3 == 0) continue;
            double a = i / 12.0 * 2 * Math.PI;
            float sin = (float) Math.sin(a), cos = (float) Math.cos(a);
            c.drawLine(cx + sin * kr * 0.80f, ky - cos * kr * 0.80f, cx + sin * kr * 0.90f, ky - cos * kr * 0.90f, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF263238);
        paint.setFakeBoldText(true);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(s * 0.075f);
        float t = s * 0.027f;
        c.drawText("12", cx, ky - kr * 0.66f + t, paint);
        c.drawText("3", cx + kr * 0.70f, ky + t, paint);
        c.drawText("6", cx, ky + kr * 0.70f + t, paint);
        c.drawText("9", cx - kr * 0.70f, ky + t, paint);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setFakeBoldText(false);
        double hour = (clockMinute / 60 % 12 + clockMinute % 60 / 60.0) / 12.0 * 2 * Math.PI;
        double minute = clockMinute % 60 / 60.0 * 2 * Math.PI;
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(0xFF1E88E5);
        paint.setStrokeWidth(s * 0.04f);
        c.drawLine(cx, ky, cx + (float) Math.sin(hour) * kr * 0.36f, ky - (float) Math.cos(hour) * kr * 0.36f, paint);
        paint.setColor(0xFF43A047);
        paint.setStrokeWidth(s * 0.025f);
        c.drawLine(cx, ky, cx + (float) Math.sin(minute) * kr * 0.50f, ky - (float) Math.cos(minute) * kr * 0.50f, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF263238);
        c.drawCircle(cx, ky, s * 0.025f, paint);
    }

    private void drawLock(Canvas c, float cx, float cy, float s) {
        float bw = s * 0.42f, bh = s * 0.34f, top = cy - s * 0.05f;
        // Shackle down into the body, then the body with a face.
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(s * 0.06f);
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setColor(0xFFB0BEC5);
        float sx = bw * 0.32f, arcTop = top - bw * 0.62f, arcMid = top - bw * 0.26f;
        box.set(cx - sx, arcTop, cx + sx, arcMid + (arcMid - arcTop));
        c.drawArc(box, 180, 180, false, paint);
        c.drawLine(cx - sx, arcMid, cx - sx, top + s * 0.02f, paint);
        c.drawLine(cx + sx, arcMid, cx + sx, top + s * 0.02f, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFB300);
        box.set(cx - bw / 2, top, cx + bw / 2, top + bh);
        c.drawRoundRect(box, s * 0.05f, s * 0.05f, paint);
        paint.setColor(0xFF3E2723);
        c.drawCircle(cx - bw * 0.18f, top + bh * 0.40f, s * 0.022f, paint);
        c.drawCircle(cx + bw * 0.18f, top + bh * 0.40f, s * 0.022f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(s * 0.018f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        box.set(cx - bw * 0.16f, top + bh * 0.48f, cx + bw * 0.16f, top + bh * 0.72f);
        c.drawArc(box, 20, 140, false, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x99F48FB1);
        c.drawCircle(cx - bw * 0.30f, top + bh * 0.58f, s * 0.025f, paint);
        c.drawCircle(cx + bw * 0.30f, top + bh * 0.58f, s * 0.025f, paint);
    }
}
