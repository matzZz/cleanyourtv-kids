package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * ParentsMagic's Marauder's Map (about 41 s): the folded map with its red seal comes up and unfolds; the oath writes
 * itself on a red ribbon; a wand taps and an ink blot spreads; Hogwarts draws itself in ink; two to four people (always
 * one of Snape, Filch or Malfoy) wander the corridors as footprints with their names, each at their own pace, Filch with
 * Mrs. Norris; "Missetat begangen!" writes itself on a ribbon; the ink fades, the map folds and is sealed again.
 * Drawn on a 1600 x 900 design map, as the preview page.
 */
final class MaraudersMap {

    static final float SECONDS = 41.2f;
    private static final float MW = 1600f, MH = 900f;
    private static final int INK = 0x3A2212;
    // the timeline, in seconds
    private static final float UNFOLD = 3.8f, OATH = 4.2f, OATH_OUT = 8.4f, WAND = 9.0f, TAP = 9.8f, DRAW = 10.2f,
            PEOPLE = 13.4f, WALK = 14.2f, WALK_FOR = 15f, DONE = 29.4f, FADE = 33.8f, FADE_FOR = 2.5f, FOLD = 36.6f,
            FOLD_FOR = 3.0f, SEALED = 39.6f, END = SECONDS;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();
    private final Typeface italic, caps;
    private final Random random;

    private final float[][] stains = new float[16][];
    private final float[] edge = new float[120];
    private final float[][] splash = new float[22][];
    private final float[][] tendrils = new float[9][];
    /** The plan: kind (0 room, 1 hall, 2 tower, 3 stairs, 4 label, 5 secret passage, 6 note), its numbers, its distance. */
    private final List<Object[]> plan = new ArrayList<>();
    private final List<Person> people = new ArrayList<>();
    private final List<Person> cast = new ArrayList<>();

    private static final class Person {
        final String name;
        final float[][] pts;
        final float[] seg;
        float length, pace = 1f;
        final boolean bad;

        Person(String name, boolean bad, float[][] pts) {
            this.name = name;
            this.bad = bad;
            this.pts = pts;
            seg = new float[pts.length - 1];
            for (int i = 1; i < pts.length; i++) {
                seg[i - 1] = (float) Math.hypot(pts[i][0] - pts[i - 1][0], pts[i][1] - pts[i - 1][1]);
                length += seg[i - 1];
            }
        }

        /** x, y and heading at that distance along the way. */
        float[] at(float d) {
            d = Math.max(0f, Math.min(length, d));
            for (int i = 0; i < seg.length; i++) {
                if (d <= seg[i]) {
                    float u = seg[i] == 0 ? 0 : d / seg[i];
                    float[] a = pts[i], b = pts[i + 1];
                    return new float[]{a[0] + (b[0] - a[0]) * u, a[1] + (b[1] - a[1]) * u,
                            (float) Math.atan2(b[1] - a[1], b[0] - a[0])};
                }
                d -= seg[i];
            }
            float[] a = pts[pts.length - 2], b = pts[pts.length - 1];
            return new float[]{b[0], b[1], (float) Math.atan2(b[1] - a[1], b[0] - a[0])};
        }
    }

    MaraudersMap(Context c, Random random) {
        this.random = random;
        italic = font(c, R.font.im_fell_italic, Typeface.create(Typeface.SERIF, Typeface.ITALIC));
        caps = font(c, R.font.im_fell_sc, Typeface.SERIF);
        Random seeded = new Random(11);
        for (int i = 0; i < stains.length; i++) {
            stains[i] = new float[]{seeded.nextFloat() * MW, seeded.nextFloat() * MH, 40 + seeded.nextFloat() * 140,
                    0.05f + seeded.nextFloat() * 0.09f};
        }
        for (int i = 0; i < edge.length; i++) edge[i] = seeded.nextFloat();
        for (int i = 0; i < splash.length; i++) {
            splash[i] = new float[]{(float) (seeded.nextFloat() * Math.PI * 2), 0.9f + seeded.nextFloat() * 1.6f,
                    4 + seeded.nextFloat() * 13, seeded.nextFloat() * 0.25f};
        }
        for (int i = 0; i < tendrils.length; i++) {
            tendrils[i] = new float[]{(float) (i / 9.0 * Math.PI * 2 + seeded.nextFloat() * 0.4f), 120 + seeded.nextFloat() * 160,
                    6 + seeded.nextFloat() * 6, seeded.nextFloat() * 6};
        }
        for (Object[] r : ROOMS) {
            float[] v = (float[]) r[0];
            room(v[0], v[1], v[2], v[3], (String) r[1]);
        }
        for (float[] v : TOWERS) tower(v[0], v[1], v[2], TOWER_NAMES[(int) v[4]], v[3]);
        walls();
        stairs(300, 392, 462);
        stairs(1450, 540, 610);
        secret(new float[][]{{92, 467}, {68, 390}, {70, 270}, {112, 190}}, "Geheimgang nach Hogsmeade", 268, 192);
        secret(new float[][]{{1500, 712}, {1570, 745}, {1566, 835}, {1484, 876}}, "Zur Peitschenden Weide", 1322, 880);
        people.add(new Person("Harry Potter", false, new float[][]{{100, 500}, {1450, 500}, {1450, 330}}));
        people.add(new Person("Ron Weasley", false, new float[][]{{1450, 680}, {1450, 500}, {1210, 500}, {1210, 340}}));
        people.add(new Person("Hermine Granger", false, new float[][]{{330, 650}, {330, 500}, {300, 500}, {300, 340}, {690, 340}}));
        people.add(new Person("Albus Dumbledore", false, new float[][]{{800, 650}, {800, 500}, {1210, 500}, {1210, 640}}));
        people.add(new Person("Severus Snape", true, new float[][]{{330, 650}, {330, 500}, {110, 500}}));
        people.add(new Person("Argus Filch", true, new float[][]{{1450, 660}, {1450, 500}, {800, 500}, {800, 430}}));
        people.add(new Person("Draco Malfoy", true, new float[][]{{1210, 640}, {1210, 500}, {330, 500}, {330, 640}}));
    }

    private static Typeface font(Context c, int id, Typeface fallback) {
        try {
            return c.getResources().getFont(id);
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static float dist(float x, float y) {
        return (float) Math.hypot(x - 800, y - 450);
    }

    private void room(float x, float y, float w, float h, String label) {
        plan.add(new Object[]{0, new float[]{x, y, w, h}, dist(x + w / 2, y + h / 2)});
        if (label != null) plan.add(new Object[]{4, new float[]{x + w / 2, y + h / 2 + 8}, dist(x + w / 2, y + h / 2) + 60, label});
    }

    private void tower(float x, float y, float rad, String label, float labelY) {
        plan.add(new Object[]{2, new float[]{x, y, rad}, dist(x, y)});
        if (label != null) plan.add(new Object[]{4, new float[]{x, labelY}, dist(x, y) + 60, label});
    }

    /** Rooms and towers, laid out so every corridor runs straight from door to door. */
    private static final Object[][] ROOMS = {
            {new float[]{150, 230, 300, 140}, "Bibliothek"}, {new float[]{620, 240, 360, 170}, "Große Halle"},
            {new float[]{1115, 230, 190, 130}, "Innenhof"}, {new float[]{170, 610, 320, 160}, "Kerker"},
            {new float[]{650, 620, 300, 150}, "Küche"}, {new float[]{1090, 610, 240, 140}, "Klassenzimmer"}};
    private static final String[] TOWER_NAMES = {"Gryffindor-Turm", "Astronomieturm", null};
    /** x, y, radius, label baseline, name index. */
    private static final float[][] TOWERS = {{1450, 300, 75, 205, 0}, {1450, 690, 55, 778, 1}, {100, 500, 34, 0, 2}};
    /** Corridor centre lines (axis-parallel), each HW to either side. */
    private static final float HW = 16;
    private static final float[][] HALLS = {{100, 500, 1450, 500}, {300, 360, 300, 500}, {800, 400, 800, 630},
            {1210, 350, 1210, 620}, {1450, 340, 1450, 660}, {330, 500, 330, 620}, {440, 340, 630, 340},
            {970, 300, 1125, 300}, {1295, 300, 1400, 300}};

    /** The corridor walls, cut wherever another corridor, a room or a tower begins: nothing runs into anything. */
    private void walls() {
        for (int i = 0; i < HALLS.length; i++) {
            float[] h = HALLS[i];
            boolean horiz = h[1] == h[3];
            for (float off : new float[]{-HW, HW}) {
                float fix = (horiz ? h[1] : h[0]) + off;
                float lo = horiz ? Math.min(h[0], h[2]) : Math.min(h[1], h[3]);
                float hi = horiz ? Math.max(h[0], h[2]) : Math.max(h[1], h[3]);
                List<float[]> segs = new ArrayList<>();
                segs.add(new float[]{lo, hi});
                for (float[] cut : cuts(horiz, fix, i)) {
                    List<float[]> out = new ArrayList<>();
                    for (float[] sg : segs) {
                        if (cut[1] <= sg[0] || cut[0] >= sg[1]) {
                            out.add(sg);
                            continue;
                        }
                        if (cut[0] > sg[0]) out.add(new float[]{sg[0], cut[0]});
                        if (cut[1] < sg[1]) out.add(new float[]{cut[1], sg[1]});
                    }
                    segs = out;
                }
                for (float[] sg : segs) {
                    if (sg[1] - sg[0] <= 1) continue;
                    float x1 = horiz ? sg[0] : fix, y1 = horiz ? fix : sg[0], x2 = horiz ? sg[1] : fix, y2 = horiz ? fix : sg[1];
                    plan.add(new Object[]{1, new float[]{x1, y1, x2, y2}, dist((x1 + x2) / 2, (y1 + y2) / 2)});
                }
            }
        }
    }

    private static List<float[]> cuts(boolean horiz, float fix, int self) {
        List<float[]> cuts = new ArrayList<>();
        for (int j = 0; j < HALLS.length; j++) {
            if (j == self) continue;
            float[] h = HALLS[j];
            boolean hh = h[1] == h[3];
            float a = hh ? Math.min(h[0], h[2]) : h[0] - HW, b = hh ? Math.max(h[0], h[2]) : h[0] + HW;
            float c = hh ? h[1] - HW : Math.min(h[1], h[3]), d = hh ? h[1] + HW : Math.max(h[1], h[3]);
            if (horiz) {
                if (fix > c && fix < d) cuts.add(new float[]{a, b});
            } else if (fix > a && fix < b) cuts.add(new float[]{c, d});
        }
        for (Object[] r : ROOMS) {
            float[] v = (float[]) r[0];
            if (horiz) {
                if (fix > v[1] && fix < v[1] + v[3]) cuts.add(new float[]{v[0], v[0] + v[2]});
            } else if (fix > v[0] && fix < v[0] + v[2]) cuts.add(new float[]{v[1], v[1] + v[3]});
        }
        for (float[] t : TOWERS) {
            float dd = horiz ? fix - t[1] : fix - t[0];
            if (Math.abs(dd) < t[2]) {
                float sq = (float) Math.sqrt(t[2] * t[2] - dd * dd), m = horiz ? t[0] : t[1];
                cuts.add(new float[]{m - sq, m + sq});
            }
        }
        return cuts;
    }

    /** Stairs: rungs across a vertical corridor at x, from y1 to y2. */
    private void stairs(float x, float y1, float y2) {
        plan.add(new Object[]{3, new float[]{x, y1, y2}, dist(x, (y1 + y2) / 2)});
    }

    private void secret(float[][] pts, String label, float lx, float ly) {
        float[] m = pts[pts.length / 2];
        float[] flat = new float[pts.length * 2];
        for (int i = 0; i < pts.length; i++) {
            flat[i * 2] = pts[i][0];
            flat[i * 2 + 1] = pts[i][1];
        }
        plan.add(new Object[]{5, flat, dist(m[0], m[1])});
        plan.add(new Object[]{6, new float[]{lx, ly}, dist(m[0], m[1]) + 60, label});
    }

    /** A new showing: one of the bad side and one to three more at random, each at their own pace (never faster). */
    void begin() {
        cast.clear();
        List<Person> bad = new ArrayList<>(), all = new ArrayList<>(people);
        for (Person o : people) if (o.bad) bad.add(o);
        Collections.shuffle(bad, random);
        Collections.shuffle(all, random);
        cast.add(bad.get(0));
        int more = 1 + random.nextInt(3);
        for (Person o : all) {
            if (more == 0) break;
            if (o == bad.get(0)) continue;
            cast.add(o);
            more--;
        }
        float[] paces = {1f, 0.85f, 0.72f};
        for (Person o : cast) o.pace = paces[random.nextInt(paces.length)];
    }

    private static float ease(float u) {
        u = Math.max(0f, Math.min(1f, u));
        return u * u * (3 - 2 * u);
    }

    private static float clamp(float v, float a, float b) {
        return Math.max(a, Math.min(b, v));
    }

    private static int ink(float alpha) {
        return ((int) (clamp(alpha, 0f, 1f) * 255) << 24) | INK;
    }

    /** A gradient carries its own alpha: the paint must be fully opaque, or its alpha thins the gradient too. */
    private void gradient(Shader s) {
        p.setColor(0xFF000000);
        p.setShader(s);
    }

    private static int argb(float alpha, int rgb) {
        return ((int) (clamp(alpha, 0f, 1f) * 255) << 24) | (rgb & 0xFFFFFF);
    }

    // ---- on the screen -------------------------------------------------------------------------------

    void draw(Canvas c, float t, float w, float h) {
        if (t > END) return;
        float dim = t < 0.5f ? t / 0.5f : t > END - 0.6f ? Math.max(0f, (END - t) / 0.6f) : 1f;
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(argb(0.55f * dim, 0x05060A));
        c.drawRect(0, 0, w, h, p);
        float mw = w * 0.92f, mh = Math.min(h * 0.9f, mw * MH / MW), mx = (w - mw) / 2f, my = (h - mh) / 2f;
        float side, bottom;
        if (t < UNFOLD) {
            side = ease((t - 0.8f) / 1.6f);
            bottom = ease((t - 2.4f) / 1.4f);
        } else if (t > FOLD) {
            float u = (t - FOLD) / FOLD_FOR;
            bottom = 1f - ease(u / 0.47f);
            side = 1f - ease((u - 0.47f) / 0.53f);
        } else {
            side = 1f;
            bottom = 1f;
        }
        float packet = t < 0.4f ? t / 0.4f : t > END - 0.6f ? Math.max(0f, (END - t) / 0.6f) : 1f;
        float cw = mw / 3f, ch = mh / 2f, oy = my + ch * (1 - bottom) / 2f;
        int layer = packet < 1f ? c.saveLayerAlpha(0, 0, w, h, (int) (packet * 255)) : -1;
        put(c, t, mw, mh, 1 / 3f, 0f, 1 / 3f, 0.5f, mx + cw, oy, cw, ch, 0f);
        put(c, t, mw, mh, 0f, 0f, 1 / 3f, 0.5f, mx + cw - cw * side, oy, cw * side, ch, 0.35f * (1 - side));
        put(c, t, mw, mh, 2 / 3f, 0f, 1 / 3f, 0.5f, mx + 2 * cw, oy, cw * side, ch, 0.35f * (1 - side));
        if (side >= 0.999f) put(c, t, mw, mh, 0f, 0.5f, 1f, 0.5f, mx, oy + ch, mw, ch * bottom, 0.35f * (1 - bottom));
        if (layer >= 0) c.restoreToCount(layer);
        // the red wax seal: it cracks in two as the flaps open, and is pressed on again once the map is shut
        float scx = mx + cw * 1.5f, scy = oy + ch * 0.5f, sr = ch * 0.2f;
        if (t < 1.4f) {
            float split = ease((t - 0.8f) / 0.6f);
            seal(c, scx, scy, sr, (1 - split) * packet, split * sr * 1.4f);
        } else if (t > SEALED) {
            float u = clamp((t - SEALED) / 0.5f, 0f, 1f);
            seal(c, scx, scy, sr * (1.4f - 0.4f * ease(u)), ease(u) * packet, 0f);
        }
    }

    /** One fold panel: the part sx..sx+sw, sy..sy+sh of the map, drawn squeezed into dx, dy, dw, dh. */
    private void put(Canvas c, float t, float mw, float mh, float sx, float sy, float sw, float sh,
                     float dx, float dy, float dw, float dh, float shade) {
        if (dw <= 0.5f || dh <= 0.5f) return;
        int save = c.save();
        c.clipRect(dx, dy, dx + dw, dy + dh);
        c.translate(dx, dy);
        c.scale(dw / (sw * mw), dh / (sh * mh));
        c.translate(-sx * mw, -sy * mh);
        c.scale(mw / MW, mh / MH);
        content(c, t);
        c.restoreToCount(save);
        if (shade > 0f) {
            p.setShader(null);
            p.setColor(argb(shade, 0x281608));
            c.drawRect(dx, dy, dx + dw, dy + dh, p);
        }
    }

    private void seal(Canvas c, float cx, float cy, float rad, float a, float split) {
        if (a <= 0f) return;
        int[] sides = split > 0f ? new int[]{-1, 1} : new int[]{0};
        for (int sd : sides) {
            int save = c.save();
            c.translate(cx + sd * split, cy);
            if (sd != 0) {
                c.rotate((float) Math.toDegrees(sd * split / rad * 0.25f));
                c.clipRect(sd < 0 ? -rad * 1.4f : 0, -rad * 1.4f, sd < 0 ? 0 : rad * 1.4f, rad * 1.4f);
            }
            path.rewind();
            for (int i = 0; i <= 48; i++) {
                double an = i / 48.0 * Math.PI * 2;
                float rr = rad * (1 + 0.07f * (float) Math.sin(an * 7 + 1) + 0.05f * (float) Math.sin(an * 13));
                float px = (float) Math.cos(an) * rr, py = (float) Math.sin(an) * rr;
                if (i == 0) path.moveTo(px, py);
                else path.lineTo(px, py);
            }
            path.close();
            p.setStyle(Paint.Style.FILL);
            gradient(new RadialGradient(-rad * 0.3f, -rad * 0.3f, rad * 1.1f, new int[]{argb(a, 0xC1272D), argb(a, 0x8F1419),
                    argb(a, 0x5C0B0F)}, new float[]{0.1f, 0.6f, 1f}, Shader.TileMode.CLAMP));
            p.setShadowLayer(rad * 0.3f, 0, rad * 0.1f, argb(0.5f * a, 0));
            c.drawPath(path, p);
            p.clearShadowLayer();
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(rad * 0.07f);
            p.setColor(argb(0.8f * a, 0x3C0508));
            c.drawCircle(0, 0, rad * 0.72f, p);
            p.setStyle(Paint.Style.FILL);
            // an embossed HP
            p.setTypeface(caps);
            p.setTextSize(rad * 0.78f);
            p.setTextAlign(Paint.Align.CENTER);
            float base = rad * 0.27f;
            p.setColor(argb(0.85f * a, 0x370407));
            c.drawText("HP", rad * 0.03f, base + rad * 0.06f, p);
            p.setColor(argb(0.55f * a, 0xE16E6E));
            c.drawText("HP", -rad * 0.02f, base, p);
            p.setTypeface(null);
            c.restoreToCount(save);
        }
    }

    // ---- the map itself, in its 1600 x 900 units ---------------------------------------------------------

    private void content(Canvas c, float t) {
        // ragged parchment
        path.rewind();
        path.moveTo(edge[0] * 10, edge[1] * 10);
        for (int i = 1; i <= 30; i++) path.lineTo(MW * i / 30, edge[i % 120] * 10);
        for (int i = 1; i <= 17; i++) path.lineTo(MW - edge[(i + 31) % 120] * 10, MH * i / 17);
        for (int i = 1; i <= 30; i++) path.lineTo(MW - MW * i / 30, MH - edge[(i + 50) % 120] * 10);
        for (int i = 1; i <= 17; i++) path.lineTo(edge[(i + 81) % 120] * 10, MH - MH * i / 17);
        path.close();
        p.setStyle(Paint.Style.FILL);
        gradient(new LinearGradient(0, 0, MW, MH, new int[]{0xFFDCC69E, 0xFFD2B98C, 0xFFC3A372}, null, Shader.TileMode.CLAMP));
        c.drawPath(path, p);
        int save = c.save();
        c.clipPath(path);
        for (float[] st : stains) {
            gradient(new RadialGradient(st[0], st[1], st[2], argb(st[3], 0x6E461E), 0x006E461E, Shader.TileMode.CLAMP));
            c.drawCircle(st[0], st[1], st[2], p);
        }
        gradient(new RadialGradient(MW / 2, MH / 2, MW * 0.62f, new int[]{0x00502D0F, 0x00502D0F, argb(0.38f, 0x502D0F)},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, MW, MH, p);
        p.setShader(null);
        // fold creases
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3);
        for (float fx : new float[]{MW / 3, MW * 2 / 3}) {
            p.setColor(0x405A3714);
            c.drawLine(fx, 0, fx, MH, p);
            p.setColor(0x40FFF5DC);
            c.drawLine(fx + 3, 0, fx + 3, MH, p);
        }
        p.setColor(0x405A3714);
        c.drawLine(0, MH / 2, MW, MH / 2, p);
        p.setColor(0x40FFF5DC);
        c.drawLine(0, MH / 2 + 3, MW, MH / 2 + 3, p);
        p.setStyle(Paint.Style.FILL);
        float ink = t < FADE ? 1f : Math.max(0f, 1f - (t - FADE) / FADE_FOR);
        // the oath, written on its ribbon
        String oath = "Ich schwöre feierlich, dass ich ein Tunichtgut bin.";
        if (t > OATH && t < DRAW) {
            int n = (int) (clamp((t - OATH - 0.4f) / 2.8f, 0f, 1f) * oath.length());
            float a = Math.min(1f, (t - OATH) / 0.4f) * (t > OATH_OUT ? Math.max(0f, 1f - (t - OATH_OUT) / 0.8f) : 1f);
            ribbon(c, a, oath, n, 56, MH / 2);
        }
        // the wand and its blot
        if (t > WAND && t < DRAW + 1.2f) {
            wand(c, t);
            if (t > TAP) blot(c, t - TAP, t > DRAW + 0.6f ? Math.max(0f, 1f - (t - DRAW - 0.6f) / 1.2f) : 1f);
        }
        if (t > DRAW) planAndTitle(c, t, ink);
        if (t > PEOPLE) people(c, t, ink);
        if (t > DONE && t < FOLD) {
            float a = Math.min(1f, (t - DONE) / 0.6f) * ink;
            p.setColor(argb(0.5f * a, 0x2D1606));
            c.drawRect(0, 0, MW, MH, p);
            String done = "Missetat begangen!";
            ribbon(c, a, done, (int) (clamp((t - DONE - 0.5f) / 1.5f, 0f, 1f) * done.length()), 96, MH / 2);
        }
        c.restoreToCount(save);
    }

    /** A deep red ribbon with a gold frame, the words writing themselves on it (n letters so far). */
    private void ribbon(Canvas c, float a, String text, int n, float size, float cy) {
        if (a <= 0f) return;
        p.setTypeface(italic);
        p.setTextSize(size);
        p.setTextAlign(Paint.Align.LEFT);
        float full = p.measureText(text);
        float bw = Math.min(MW - 220, full + 140), bh = size * 1.6f, bx = MW / 2 - bw / 2, by = cy - bh / 2;
        p.setStyle(Paint.Style.FILL);
        p.setShader(null);
        p.setColor(argb(a, 0x5A1012));
        for (int sd : new int[]{-1, 1}) {
            float ex = sd < 0 ? bx - 70 : bx + bw + 70, ix = sd < 0 ? bx + 30 : bx + bw - 30;
            path.rewind();
            path.moveTo(ix, by + 30);
            path.lineTo(ex, by + 30);
            path.lineTo(ex - sd * 40, by + bh / 2 + 30);
            path.lineTo(ex, by + bh + 30);
            path.lineTo(ix, by + bh + 30);
            path.close();
            c.drawPath(path, p);
        }
        gradient(new LinearGradient(0, by, 0, by + bh, new int[]{argb(a, 0x961E20), argb(a, 0x7A181A), argb(a, 0x601214)},
                null, Shader.TileMode.CLAMP));
        p.setShadowLayer(30, 0, 10, argb(0.6f * a, 0));
        c.drawRect(bx, by, bx + bw, by + bh, p);
        p.clearShadowLayer();
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3);
        p.setColor(argb(0.9f * a, 0xE8B93C));
        c.drawRect(bx + 12, by + 12, bx + bw - 12, by + bh - 12, p);
        p.setStyle(Paint.Style.FILL);
        String shown = text.substring(0, Math.max(0, Math.min(n, text.length())));
        float left = MW / 2 - full / 2, base = cy + size * 0.33f;
        p.setColor(argb(0.7f * a, 0x280808));
        c.drawText(shown, left + 3, base + 4, p);
        p.setColor(argb(a, 0xF4D68C));
        c.drawText(shown, left, base, p);
        if (n > 0 && n < text.length()) {   // the quill's glint at the end of the line while it writes
            p.setColor(argb(a, 0xFFF0BE));
            c.drawCircle(left + p.measureText(shown) + 6, base - size * 0.3f, 4, p);
        }
        p.setTypeface(null);
    }

    private void wand(Canvas c, float t) {
        float in = ease((t - WAND) / 0.8f), out = t > TAP + 0.5f ? ease((t - TAP - 0.5f) / 0.8f) : 0f;
        float dip = t > TAP - 0.15f && t < TAP + 0.25f ? (float) Math.sin((t - TAP + 0.15f) / 0.4f * Math.PI) * 14 : 0f;
        float tipX = MW / 2 + (1 - in) * 420 + out * 420, tipY = MH / 2 + (1 - in) * 330 + out * 330 + dip;
        int save = c.save();
        c.translate(tipX, tipY);
        c.rotate((float) Math.toDegrees(Math.atan2(330, 420)));
        path.rewind();
        path.moveTo(0, -3);
        path.lineTo(330, -9);
        path.lineTo(470, -12);
        path.lineTo(470, 12);
        path.lineTo(330, 9);
        path.lineTo(0, 3);
        path.close();
        p.setStyle(Paint.Style.FILL);
        gradient(new LinearGradient(0, -8, 0, 8, new int[]{0xFF6B4426, 0xFF4A2C16, 0xFF2E1A0C}, null, Shader.TileMode.CLAMP));
        p.setShadowLayer(14, 0, 8, 0x73281405);
        c.drawPath(path, p);
        p.clearShadowLayer();
        p.setShader(null);
        p.setColor(0xFF24140A);
        for (float rx : new float[]{330, 360, 390}) c.drawRect(rx, -11, rx + 8, 11, p);
        p.setColor(0x40FFF0C8);
        c.drawRect(10, -2, 330, -0.5f, p);
        c.restoreToCount(save);
    }

    /** The ink blot where the wand tapped: it splashes out with droplets, runs out in tendrils and soaks in. */
    private void blot(Canvas c, float u, float a) {
        if (a <= 0f) return;
        float cx = MW / 2, cy = MH / 2, grow = 1f - (float) Math.pow(1f - clamp(u / 0.7f, 0f, 1f), 3), rad = 20 + grow * 150;
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(ink(0.75f * a));
        float run = clamp((u - 0.2f), 0f, 1f);
        if (run > 0f) {
            for (float[] td : tendrils) {
                float px = cx + (float) Math.cos(td[0]) * rad * 0.8f, py = cy + (float) Math.sin(td[0]) * rad * 0.8f;
                for (int i = 1; i <= 12; i++) {
                    float f = i / 12f * run;
                    double an = td[0] + Math.sin(f * 6 + td[3]) * 0.25;
                    float nx = px + (float) Math.cos(an) * td[1] / 12f * run, ny = py + (float) Math.sin(an) * td[1] / 12f * run;
                    p.setStrokeWidth(td[2] * (1 - i / 12f * 0.85f));
                    c.drawLine(px, py, nx, ny, p);
                    px = nx;
                    py = ny;
                }
            }
        }
        p.setStyle(Paint.Style.FILL);
        path.rewind();
        for (int i = 0; i <= 90; i++) {
            double an = i / 90.0 * Math.PI * 2;
            float rr = rad * (1 + 0.16f * (float) Math.sin(an * 5 + 1.3) + 0.08f * (float) Math.sin(an * 9 + u * 2)
                    + 0.03f * (float) Math.sin(an * 13));
            float px = cx + (float) Math.cos(an) * rr, py = cy + (float) Math.sin(an) * rr;
            if (i == 0) path.moveTo(px, py);
            else path.lineTo(px, py);
        }
        path.close();
        gradient(new RadialGradient(cx - rad * 0.2f, cy - rad * 0.25f, rad * 1.1f,
                new int[]{argb(0.95f * a, 0x140A04), argb(0.9f * a, 0x2D190C), ink(0.75f * a)}, new float[]{0f, 0.7f, 1f},
                Shader.TileMode.CLAMP));
        c.drawPath(path, p);
        p.setShader(null);
        p.setColor(argb(0.18f * a * clamp(1 - u / 2, 0f, 1f), 0xFFF0D2));
        int save = c.save();
        c.rotate(-28.6f, cx - rad * 0.3f, cy - rad * 0.35f);
        r.set(cx - rad * 0.58f, cy - rad * 0.47f, cx - rad * 0.02f, cy - rad * 0.23f);
        c.drawOval(r, p);
        c.restoreToCount(save);
        p.setColor(ink(0.85f * a));
        for (float[] sp : splash) {
            float k = clamp((u - sp[3]) / 0.35f, 0f, 1f);
            if (k <= 0f) continue;
            float d = rad * sp[1] * (0.4f + 0.6f * k);
            c.drawCircle(cx + (float) Math.cos(sp[0]) * d, cy + (float) Math.sin(sp[0]) * d, sp[2] * (0.5f + 0.5f * k), p);
        }
        float ru = clamp(u / 1.4f, 0f, 1f);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(ink(0.35f * a * (1 - ru)));
        p.setStrokeWidth(10 * (1 - ru) + 1);
        c.drawCircle(cx, cy, rad + ru * 260, p);
        p.setStyle(Paint.Style.FILL);
    }

    private void planAndTitle(Canvas c, float t, float ink) {
        float reach = (t - DRAW) / 3.6f * 1000;
        p.setShader(null);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        for (Object[] item : plan) {
            int kind = (int) item[0];
            float[] v = (float[]) item[1];
            float a = clamp((reach - (float) item[2]) / 150f, 0f, 1f) * ink;
            if (a <= 0f) continue;
            p.setStyle(Paint.Style.STROKE);
            p.setColor(ink(a * 0.85f));
            p.setStrokeWidth(4);
            switch (kind) {
                case 0:
                    c.drawRect(v[0], v[1], v[0] + v[2], v[1] + v[3], p);
                    p.setStrokeWidth(1.5f);
                    c.drawRect(v[0] + 8, v[1] + 8, v[0] + v[2] - 8, v[1] + v[3] - 8, p);
                    break;
                case 1:
                    p.setStrokeWidth(2.5f);
                    c.drawLine(v[0], v[1], v[2], v[3], p);
                    break;
                case 2:
                    c.drawCircle(v[0], v[1], v[2], p);
                    p.setStrokeWidth(1.5f);
                    c.drawCircle(v[0], v[1], v[2] - 9, p);
                    break;
                case 3:
                    p.setStrokeWidth(2);
                    for (float y = v[1]; y <= v[2]; y += 10) c.drawLine(v[0] - HW + 5, y, v[0] + HW - 5, y, p);
                    break;
                case 5:
                    p.setStrokeWidth(3);
                    p.setPathEffect(new android.graphics.DashPathEffect(new float[]{10, 9}, 0));
                    path.rewind();
                    path.moveTo(v[0], v[1]);
                    for (int i = 2; i < v.length; i += 2) path.lineTo(v[i], v[i + 1]);
                    c.drawPath(path, p);
                    p.setPathEffect(null);
                    break;
                default:
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(ink(a * 0.9f));
                    p.setTypeface(italic);
                    p.setTextSize(kind == 4 ? 30 : 22);
                    p.setTextAlign(Paint.Align.CENTER);
                    c.drawText((String) item[3], v[0], v[1], p);
                    p.setTypeface(null);
            }
        }
        p.setStyle(Paint.Style.FILL);
        float ta = clamp((t - DRAW - 1.2f) / 1.4f, 0f, 1f) * ink;
        if (ta > 0f) {
            p.setColor(ink(ta));
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(caps);
            p.setTextSize(26);
            c.drawText("Die Herren Moony, Wurmschwanz, Tatze und Krone", MW / 2, 58, p);
            p.setTypeface(italic);
            p.setTextSize(24);
            c.drawText("präsentieren stolz", MW / 2, 88, p);
            p.setTypeface(caps);
            p.setTextSize(46);
            c.drawText("Die Karte des Rumtreibers", MW / 2, 136, p);
            p.setTypeface(null);
        }
    }

    private void people(Canvas c, float t, float ink) {
        float walk = Math.max(0f, Math.min(t, DONE) - WALK), show = clamp((t - PEOPLE) / 0.8f, 0f, 1f);
        for (int pi = 0; pi < cast.size(); pi++) {
            Person o = cast.get(pi);
            float speed = o.length * o.pace / WALK_FOR;
            float dist = Math.min(o.length, walk * speed);
            int i = 0;
            for (float d = 0; d < dist; d += 26, i++) {
                float age = (dist - d) / speed, a = clamp(1 - age / 2.6f, 0f, 1f) * ink;
                if (a <= 0f) continue;
                float[] f = o.at(d);
                int sd = i % 2 == 1 ? 1 : -1;
                int save = c.save();
                c.translate(f[0] - (float) Math.sin(f[2]) * 7 * sd, f[1] + (float) Math.cos(f[2]) * 7 * sd);
                c.rotate((float) Math.toDegrees(f[2] + Math.PI / 2));
                p.setColor(ink(a * 0.85f));
                r.set(-5, -11, 5, 5);
                c.drawOval(r, p);
                r.set(-4, 4.5f, 4, 13.5f);
                c.drawOval(r, p);
                c.restoreToCount(save);
            }
            if (FILCH.equals(o.name)) norris(c, o, dist, speed, ink, ink * show, false);
        }
        // Names last, over every trail; Filch's on the other side from Mrs. Norris, so neither hides her paws.
        for (int pi = 0; pi < cast.size(); pi++) {
            Person o = cast.get(pi);
            float speed = o.length * o.pace / WALK_FOR;
            float dist = Math.min(o.length, walk * speed);
            float[] hd = o.at(dist);
            float la = ink * show;
            boolean below = pi % 2 == 1;
            if (FILCH.equals(o.name)) below = Math.cos(hd[2]) < 0;   // she walks on his right, his name goes left
            p.setColor(ink(la));
            c.drawCircle(hd[0], hd[1], 6, p);
            banner(c, o.name, hd[0], below ? hd[1] + 18 : hd[1] - 50, 24, 32, la);
            if (FILCH.equals(o.name)) norris(c, o, dist, speed, ink, la, true);
        }
    }

    private static final String FILCH = "Argus Filch";

    /** Filch never goes without Mrs. Norris: little paw prints beside his, a step behind, her name away from his. */
    private void norris(Canvas c, Person o, float dist, float speed, float ink, float la, boolean name) {
        float cd = Math.max(0f, dist - 80);
        int i = 0;
        for (float d = 0; !name && d < cd; d += 17, i++) {
            float age = (cd - d) / speed, a = clamp(1 - age / 2.6f, 0f, 1f) * ink;
            if (a <= 0f) continue;
            float[] f = o.at(d);
            float off = 24 + (i % 2 == 1 ? 5 : -5);
            int save = c.save();
            c.translate(f[0] - (float) Math.sin(f[2]) * off, f[1] + (float) Math.cos(f[2]) * off);
            c.rotate((float) Math.toDegrees(f[2] + Math.PI / 2));
            p.setColor(ink(a * 0.8f));
            r.set(-3.6f, -1, 3.6f, 5);
            c.drawOval(r, p);
            for (float[] toe : new float[][]{{-3.6f, -3}, {-1.2f, -4.6f}, {1.2f, -4.6f}, {3.6f, -3}}) c.drawCircle(toe[0], toe[1], 1.4f, p);
            c.restoreToCount(save);
        }
        if (!name) return;
        float[] n = o.at(cd);
        float sx = -(float) Math.sin(n[2]), sy = (float) Math.cos(n[2]);   // her side of the corridor
        float ox = n[0] + sx * 24, oy = n[1] + sy * 24;
        p.setColor(ink(la));
        c.drawCircle(ox, oy, 4, p);
        p.setTypeface(italic);
        p.setTextSize(19);
        float mw = p.measureText("Mrs. Norris") + 24;
        // Her name further out on her side, clear of the paw prints she leaves behind her.
        float lx, ly;
        if (Math.abs(sy) >= Math.abs(sx)) {
            lx = ox;
            ly = sy > 0 ? oy + 14 : oy - 40;
        } else {
            lx = ox + Math.signum(sx) * (mw / 2 + 14);
            ly = oy - 13;
        }
        banner(c, "Mrs. Norris", lx, ly, 19, 26, la);
    }

    /** A little parchment name banner centred on x with its top at y. */
    private void banner(Canvas c, String name, float x, float y, float size, float h, float a) {
        if (a <= 0f) return;
        p.setTypeface(italic);
        p.setTextSize(size);
        p.setTextAlign(Paint.Align.CENTER);
        float w = p.measureText(name) + 24;
        p.setStyle(Paint.Style.FILL);
        p.setColor(argb(0.85f * a, 0xE8D6B0));
        r.set(x - w / 2, y, x + w / 2, y + h);
        c.drawRoundRect(r, 4, 4, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2);
        p.setColor(ink(a));
        c.drawRoundRect(r, 4, 4, p);
        p.setStyle(Paint.Style.FILL);
        c.drawText(name, x, y + h * 0.72f, p);
        p.setTypeface(null);
    }
}
