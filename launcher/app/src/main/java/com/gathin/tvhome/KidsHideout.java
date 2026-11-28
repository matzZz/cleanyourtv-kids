package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Who lives behind a tile (KidsSurprise.carryOff): drawn between the dock and the tiles, so it is there all along
 * and shows only while the helicopter or the fishing line has the tile. A mole or a sleeping bat stay in their
 * place; a ladybird, a cross crab, a waving octopus or a little ghost (in the
 * aquarium with a diving mask and a snorkel) roam along the row (under the
 * other tiles too) and are back in their place when the tile comes down on them. Drawn on a 260 x 170 design box fitted into the tile's card; no text.
 */
final class KidsHideout {

    static final String[] DAY = {"mole", "bug", "bat"}, NIGHT = {"bat", "ghost"}, SEA = {"crab", "octo", "diver"};

    private final String kind;
    /** Seconds from the start of the carry-off: the tile is off the place, and back on it. */
    private final float reveal, land;
    private final float ox, oy, sc;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();
    /** The walk: {start, end, from, to} in seconds and design units left or right of the place. */
    private final List<float[]> legs = new ArrayList<>();

    /** A random one of the scene's. */
    static String pick(Random random, boolean sea, boolean night) {
        String[] own = sea ? SEA : night ? NIGHT : DAY;
        return own[random.nextInt(own.length)];
    }

    /**
     * card: the tile's card, rowLeft..rowRight: the row's cards, all in the canvas' coordinates; toTop: how far up
     * the picture's top edge is from the card's top, in the same pixels.
     */
    KidsHideout(String kind, RectF card, float rowLeft, float rowRight, float toTop, float reveal, float land,
                Random random) {
        this.kind = kind;
        this.reveal = reveal;
        this.land = land;
        sc = Math.min(card.width() / 260f, card.height() / 170f) * 0.94f;
        ox = card.centerX() - 130 * sc;
        oy = card.bottom - card.height() * 0.03f - 170 * sc;
        float speed = "bug".equals(kind) ? 130 : "crab".equals(kind) ? 110 : "ghost".equals(kind) || "diver".equals(kind) ? 90 : 70;
        float min = Math.max((rowLeft - card.centerX()) / sc + 50, -card.width() * 1.3f / sc);
        float max = Math.min((rowRight - card.centerX()) / sc - 50, card.width() * 1.3f / sc);
        planWalk(random, speed, min, max);
    }

    /** Back and forth along the row from a moment after the reveal, home again just before the tile lands. */
    private void planWalk(Random random, float speed, float min, float max) {
        float x = 0, time = reveal + 0.6f, end = land - 0.5f;
        for (int tries = 0; tries < 40; tries++) {
            float target = min + random.nextFloat() * (max - min);
            if (Math.abs(target - x) < 60) continue;
            float dur = Math.abs(target - x) / speed, pause = 0.3f + random.nextFloat() * 0.9f;
            if (time + dur + pause + Math.abs(target) / speed > end) break;
            legs.add(new float[]{time, time + dur, x, target});
            x = target;
            time += dur + pause;
        }
        if (x != 0) {
            float dur = Math.abs(x) / speed, start = Math.max(time, end - dur);
            legs.add(new float[]{start, Math.max(start + 0.3f, end), x, 0});
        }
    }

    /** Where the walk is at t (design units from the place), whether it is under way and which way it faces. */
    private float[] walk(float t) {
        float x = 0, dir = 1, moving = 0;
        for (float[] leg : legs) {
            if (leg[3] != leg[2]) dir = leg[3] > leg[2] ? 1 : -1;
            if (t < leg[0]) {
                dir = legs.indexOf(leg) == 0 ? (leg[3] > leg[2] ? 1 : -1) : dir;
                break;
            }
            if (t < leg[1]) {
                float u = (t - leg[0]) / (leg[1] - leg[0]);
                x = leg[2] + (leg[3] - leg[2]) * ease(u);
                moving = 1;
                return new float[]{x, dir, moving};
            }
            x = leg[3];
        }
        return new float[]{x, dir, moving};
    }

    void draw(Canvas c, float t) {
        int save = c.save();
        c.translate(ox, oy);
        c.scale(sc, sc);
        p.setStyle(Paint.Style.FILL);
        p.setAlpha(255);
        switch (kind) {
            case "mole":   // down in its mound it stays inside the tile's place, not below the dock
                c.clipRect(0, 0, 260, 170);
                mole(c, t);
                break;
            case "bug": bug(c, t); break;
            case "bat": bat(c, t); break;
            case "ghost": ghost(c, t, false); break;
            case "diver": ghost(c, t, true); break;
            case "crab": crab(c, t); break;
            default: octo(c, t);
        }
        c.restoreToCount(save);
    }

    // ---- the figures, in the 260 x 170 box (y 0 at the card's top) ----------------------------------

    private void mole(Canvas c, float t) {
        // Down in its mound; up a moment after the reveal, a look around, down again before the tile lands.
        float up = Math.min(ease((t - reveal - 0.7f) / 0.6f), ease((land - 1.2f - t) / 0.6f));
        float blink = (t - reveal) % 2.6f > 1.6f && (t - reveal) % 2.6f < 1.78f ? 0.12f : 1f;
        c.save();
        c.translate((float) Math.sin(t * 1.3) * 3 * up, (1 - up) * 70);
        col(0xFF5D4E46);
        oval(c, 130, 120, 44, 40);
        for (int side : new int[]{-1, 1}) {
            col(0xFFFFFFFF);
            oval(c, 130 + 18 * side, 104, 10, 10 * blink);
            col(0xFF2B1F1A);
            oval(c, 130 + 17 * side, 105, 5, 5 * blink);
            col(0xFFF8BBD0);
            oval(c, 130 + 40 * side, 136, 9, 7);
        }
        col(0xFFF48FB1);
        oval(c, 130, 122, 12, 9);
        c.restore();
        col(0xFF7B5B3A);   // the mound in front of it
        path.rewind();
        path.moveTo(50, 170);
        path.quadTo(130, 104, 210, 170);
        path.close();
        c.drawPath(path, p);
        col(0xFF6A4C2F);
        c.drawCircle(94, 152, 5, p);
        c.drawCircle(168, 157, 4, p);
    }

    private void bug(Canvas c, float t) {
        float[] w = walk(t);
        boolean moving = w[2] > 0;
        float look = moving || t < reveal ? 0 : (float) Math.sin(t * 3) * 10;
        c.save();
        c.translate(130 + w[0], 132);
        c.scale(w[1], 1);
        c.rotate(look);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(4);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(0xFF222222);
        for (int i = 0; i < 3; i++) {
            float wiggle = moving ? (float) Math.sin(t * 28 + i * 2) * 5 : 0;
            c.drawLine(-14 + i * 14, 10, -18 + i * 14 + wiggle, 28, p);
        }
        p.setStyle(Paint.Style.FILL);
        col(0xFF222222);
        c.drawCircle(22, 2, 12, p);
        col(0xFFFFFFFF);
        c.drawCircle(26, -1, 3.5f, p);
        col(0xFF222222);
        c.drawCircle(27, -1, 1.7f, p);
        col(0xFFE53935);
        oval(c, 0, 4, 26, 20);
        col(0xFF222222);
        c.drawRect(-1.2f, -16, 1.2f, 24, p);
        c.drawCircle(-11, -2, 5, p);
        c.drawCircle(11, -2, 5, p);
        c.drawCircle(-10, 13, 4, p);
        c.drawCircle(10, 13, 4, p);
        c.restore();
    }

    private void bat(Canvas c, float t) {
        p.setStyle(Paint.Style.STROKE);   // the branch
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(9);
        p.setColor(0xFF4E342E);
        path.rewind();
        path.moveTo(20, 22);
        path.quadTo(130, 8, 240, 26);
        c.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);
        c.save();
        c.rotate((float) Math.sin(t * 2.1) * 7, 130, 20);
        col(0xFF3B3466);
        c.drawRect(122, 18, 126, 36, p);
        c.drawRect(134, 18, 138, 36, p);
        col(0xFF4A4280);   // folded wings
        path.rewind();
        path.moveTo(118, 86);
        path.cubicTo(104, 96, 96, 76, 106, 52);
        path.cubicTo(110, 64, 114, 68, 118, 72);
        path.close();
        path.moveTo(142, 86);
        path.cubicTo(156, 96, 164, 76, 154, 52);
        path.cubicTo(150, 64, 146, 68, 142, 72);
        path.close();
        c.drawPath(path, p);
        col(0xFF5E548E);
        oval(c, 130, 70, 18, 24);
        c.drawCircle(130, 94, 15, p);
        path.rewind();   // ears, pointing down
        path.moveTo(119, 104);
        path.lineTo(116, 124);
        path.lineTo(128, 110);
        path.close();
        path.moveTo(141, 104);
        path.lineTo(144, 124);
        path.lineTo(132, 110);
        path.close();
        c.drawPath(path, p);
        p.setStyle(Paint.Style.STROKE);   // shut eyes, upside down
        p.setStrokeWidth(2.4f);
        col(0xFFFFFFFF);
        path.rewind();
        path.moveTo(120, 96);
        path.quadTo(124, 93, 128, 96);
        path.moveTo(132, 96);
        path.quadTo(136, 93, 140, 96);
        c.drawPath(path, p);
        c.restore();
        p.setStrokeWidth(2);   // breath bubbles
        for (int i = 0; i < 3; i++) {
            float u = ((t + i) % 3f) / 3f;
            colA(0xFFC9C3FF, Math.round(255 * Math.min(1f, Math.min(u * 5, (1 - u) * 1.5f))));
            c.drawCircle(150 + u * 26, 110 - u * 60, (4 + i * 2) * (0.5f + u * 0.7f), p);
        }
        p.setStyle(Paint.Style.FILL);
    }

    private void ghost(Canvas c, float t, boolean diver) {
        float[] w = walk(t);
        float bob = (float) Math.sin(t * 2.4) * 5;
        c.save();
        c.translate(130 + w[0], -12 + bob);
        c.rotate(w[2] > 0 ? w[1] * 6 : 0, 0, 90);
        col(0xFFF5F5FF);
        path.rewind();
        path.moveTo(-40, 150);
        path.lineTo(-40, 70);
        r.set(-40, 30, 40, 110);
        path.arcTo(r, 180, 180);
        path.lineTo(40, 150);
        for (int i = 0; i < 4; i++) path.quadTo(30 - i * 20, 138, 20 - i * 20, 150);
        path.close();
        c.drawPath(path, p);
        if (diver) {
            diverFace(c, t, t < reveal + 1.6f);
        } else if (t < reveal + 1.6f) {   // startled to be found: O eyes, O mouth
            col(0xFF263238);
            oval(c, -14, 76, 7, 10);
            oval(c, 14, 76, 7, 10);
            oval(c, 0, 104, 10, 13);
        } else {                   // and then it laughs
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(4);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(0xFF263238);
            path.rewind();
            path.moveTo(-21, 78);
            path.quadTo(-14, 68, -7, 78);
            path.moveTo(7, 78);
            path.quadTo(14, 68, 21, 78);
            c.drawPath(path, p);
            p.setStyle(Paint.Style.FILL);
            path.rewind();
            path.moveTo(-12, 96);
            path.quadTo(0, 112, 12, 96);
            path.close();
            c.drawPath(path, p);
            col(0xFFF8BBD0);
            c.drawCircle(-24, 92, 6, p);
            c.drawCircle(24, 92, 6, p);
        }
        c.restore();
    }

    /** The aquarium's ghost: a diving mask over the eyes, a snorkel in its mouth, bubbles out of the top. */
    private void diverFace(Canvas c, float t, boolean startled) {
        col(0xFF37474F);   // the strap
        c.drawRect(-41, 70, 41, 78, p);
        r.set(-30, 60, 30, 92);   // the glass
        col(0x8C80DEEA);
        c.drawRoundRect(r, 12, 12, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        if (startled) {
            p.setStyle(Paint.Style.FILL);
            col(0xFF263238);
            oval(c, -14, 76, 6, 9);
            oval(c, 14, 76, 6, 9);
            p.setStyle(Paint.Style.STROKE);
        } else {
            p.setStrokeWidth(4);
            p.setColor(0xFF263238);
            path.rewind();
            path.moveTo(-21, 80);
            path.quadTo(-14, 70, -7, 80);
            path.moveTo(7, 80);
            path.quadTo(14, 70, 21, 80);
            c.drawPath(path, p);
        }
        p.setStrokeWidth(5);   // the frame
        p.setColor(0xFFFF7043);
        c.drawRoundRect(r, 12, 12, p);
        p.setStrokeWidth(3);
        c.drawLine(0, 62, 0, 90, p);
        p.setStyle(Paint.Style.FILL);
        col(0xB3FFFFFF);
        oval(c, -20, 66, 5, 2.5f);
        col(0xFF263238);   // the mouthpiece and the snorkel
        oval(c, 0, 108, 9, 7);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(8);
        p.setColor(0xFFFFCA28);
        path.rewind();
        path.moveTo(6, 108);
        path.quadTo(48, 110, 48, 80);
        path.lineTo(50, 28);
        c.drawPath(path, p);
        p.setColor(0xFFFF7043);
        c.drawLine(50, 34, 50, 26, p);
        if (!startled) {
            p.setStyle(Paint.Style.FILL);
            col(0xFFF8BBD0);
            c.drawCircle(-26, 98, 6, p);
            c.drawCircle(26, 98, 6, p);
            p.setStyle(Paint.Style.STROKE);
        }
        p.setStrokeWidth(2.5f);   // bubbles out of the snorkel
        for (int i = 0; i < 4; i++) {
            float u = ((t * 0.8f + i * 0.25f) % 1f);
            colA(0xFFE1FAFF, Math.round(230 * Math.min(1f, Math.min(u * 6, (1 - u) * 2))));
            c.drawCircle(50 + (float) Math.sin(u * 9 + i) * 6, 20 - u * 90, 3 + (i % 3) * 1.5f + u * 2, p);
        }
        p.setStyle(Paint.Style.FILL);
    }

    private void crab(Canvas c, float t) {
        float[] w = walk(t);
        boolean moving = w[2] > 0;
        c.save();
        c.translate(130 + w[0] + (moving ? 0 : (float) Math.sin(t * 40) * 2), 120
                - (moving ? Math.abs((float) Math.sin(t * 18)) * 4 : 0));
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(5);
        p.setColor(0xFFC62828);
        for (int side : new int[]{-1, 1}) {
            for (int i = 0; i < 3; i++) {
                float step = moving ? (float) Math.sin(t * 22 + i * 2 + side) * 6 : 0;
                path.rewind();
                path.moveTo(side * 26, 4 + i * 7);
                path.rQuadTo(side * 22, 4 + step, side * 30, 22);
                c.drawPath(path, p);
            }
        }
        p.setStrokeWidth(8);
        p.setColor(0xFFE53935);
        c.drawLine(-40, -4, -56, -18, p);
        c.drawLine(40, -4, 56, -18, p);
        p.setStrokeWidth(5);
        c.drawLine(-12, -18, -14, -36, p);
        c.drawLine(12, -18, 14, -36, p);
        p.setStyle(Paint.Style.FILL);
        col(0xFFE53935);
        oval(c, 0, 8, 44, 28);
        float clack = t < reveal ? 0 : (float) Math.abs(Math.sin(t * 9)) * 26;
        for (int side : new int[]{-1, 1}) {
            c.save();
            c.translate(side * 60, -30);
            c.save();
            c.rotate(-side * clack);
            oval(c, side * 4, -8, 17, 10);   // upper pincer
            c.restore();
            c.save();
            c.rotate(side * clack * 0.6f);
            oval(c, side * 4, 6, 15, 8);     // lower pincer
            c.restore();
            c.restore();
            col(0xFFFFFFFF);
            c.drawCircle(14 * side, -40, 9, p);
            col(0xFF222222);
            c.drawCircle(12 * side + (moving ? w[1] * 2 : 0), -38, 4.5f, p);
            col(0xFFE53935);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(4);
        p.setColor(0xFF222222);
        c.drawLine(-24, -52, -8, -46, p);   // cross brows
        c.drawLine(24, -52, 8, -46, p);
        p.setStrokeWidth(3.5f);
        p.setColor(0xFF7F0000);
        path.rewind();
        path.moveTo(-10, 18);
        path.quadTo(0, 10, 10, 18);
        c.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);
        c.restore();
    }

    private void octo(Canvas c, float t) {
        float[] w = walk(t);
        c.save();
        c.translate(130 + w[0], 88 + (float) Math.sin(t * 2) * 6);
        c.rotate(w[2] > 0 ? w[1] * 8 : 0);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(11);
        p.setColor(0xFFAB47BC);
        for (int i = 0; i < 8; i++) {
            float x = -42 + i * 12, side = i < 4 ? -1 : 1;
            c.save();
            c.rotate((float) Math.sin(t * (6 + i % 3) + i * 0.8) * 16, x, 20);
            path.rewind();
            path.moveTo(x, 20);
            path.rQuadTo(side * 14, 26, side * 4, 52);
            c.drawPath(path, p);
            c.restore();
        }
        p.setStyle(Paint.Style.FILL);
        col(0xFFBA68C8);
        oval(c, 0, 0, 46, 40);
        col(0xFFCE93D8);
        c.drawCircle(-24, -18, 6, p);
        c.drawCircle(20, -26, 4, p);
        for (int side : new int[]{-1, 1}) {
            col(0xFFFFFFFF);
            c.drawCircle(15 * side, 2, 8, p);
            col(0xFF222222);
            c.drawCircle(14 * side + w[1] * 2, 3, 4, p);
            col(0xFFF48FB1);
            c.drawCircle(28 * side, 14, 5, p);
        }
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3.5f);
        p.setColor(0xFF4A148C);
        path.rewind();
        path.moveTo(-10, 18);
        path.quadTo(0, 28, 10, 18);
        c.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);
        c.restore();
    }

    // ---- helpers --------------------------------------------------------------------------------------

    private void col(int argb) {
        p.setColor(argb);
    }

    private void colA(int rgb, int alpha) {
        p.setColor((Math.max(0, Math.min(255, alpha)) << 24) | (rgb & 0xFFFFFF));
    }

    private void oval(Canvas c, float cx, float cy, float rx, float ry) {
        r.set(cx - rx, cy - ry, cx + rx, cy + ry);
        c.drawOval(r, p);
    }

    private static float ease(float u) {
        u = Math.max(0f, Math.min(1f, u));
        return u * u * (3 - 2 * u);
    }
}
