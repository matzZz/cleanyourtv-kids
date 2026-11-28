package com.gathin.tvhome;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Kids mode's little surprises: after 5 to 20 s on the kids' Home with no key pressed, something small moves
 * across the backdrop for a few seconds (a bee, a shooting star, a school of fish...), chosen for the scene that
 * shows. Each figure is a small view moved by the GPU (translation, scale, alpha), so the backdrop is not redrawn.
 * Animals fly or swim in from outside the screen and out again; the figures play in front of the tiles and the
 * text. Everything stops when Home goes or a key is pressed.
 */
final class KidsSurprise {

    private static final float W = 1920f;
    private final FrameLayout layer;
    private final KidsBackdrop backdrop;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private final List<Animator> running = new ArrayList<>();
    /** The Home tiles an animal may tickle or land on (the visible ones), from MainActivity. */
    private final java.util.function.Supplier<List<View>> tiles;
    /** Figures that are not animals passing by (the sun's rays, the owl's lids, the fireflies): they tickle nothing. */
    private final java.util.Set<View> still = new java.util.HashSet<>();
    private final java.util.Set<View> tickled = new java.util.HashSet<>();
    private final List<Animator> wobbles = new ArrayList<>();
    private boolean active;

    KidsSurprise(FrameLayout root, KidsBackdrop backdrop, java.util.function.Supplier<List<View>> tiles) {
        this.backdrop = backdrop;
        this.tiles = tiles;
        layer = new FrameLayout(root.getContext());
        layer.setClipChildren(false);
        // In front of the tiles, the greeting and the pills; it takes no focus and no keys.
        layer.setFocusable(false);
        layer.setTranslationZ(100);
        root.addView(layer, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private final Runnable play = this::play;
    /** The rare one: every 3 to 5 minutes without a key, a tile is carried off and brought back (steal). */
    private final Runnable steal = this::steal;
    /** Home's focus highlight stays where a tile was: told when the focused tile goes and comes back. */
    interface CarryListener {
        void carried(View tile, boolean away);
    }

    private CarryListener carryListener;

    /**
     * Until when the kids' remote (the Amazon one) is ignored: a carry-off started by hand (the speaker key on the TV's
     * remote, or Home Assistant) plays to the end. 0 when none runs.
     */
    static volatile long lockedUntil;

    void setCarryListener(CarryListener l) {
        carryListener = l;
    }

    private void carriedOff(View tile, boolean away) {
        if (carryListener != null) carryListener.carried(tile, away);
    }

    /** Tiles carried off by the helicopter or the fishing line, put back by settle(). */
    private static final java.util.Set<View> carried = new java.util.HashSet<>();

    /** DockDecoration: this tile is up in the air, so the dock's band stays where the tile belongs. */
    static boolean isCarried(View tile) {
        return carried.contains(tile);
    }

    /** Home is in front: the next surprise in 5 to 20 s, the rare one in 3 to 5 minutes. */
    void start() {
        active = true;
        schedule();
        scheduleSteal();
    }

    /** Home left: nothing moves, nothing waits. */
    void stop() {
        active = false;
        lockedUntil = 0;
        handler.removeCallbacks(play);
        handler.removeCallbacks(steal);
        clear();
    }

    /** A key: the counts start over, and whatever moves goes (a carried tile is back in its place at once). */
    void poke() {
        if (!active) return;
        handler.removeCallbacks(play);
        handler.removeCallbacks(steal);
        clear();
        schedule();
        scheduleSteal();
    }

    private void scheduleSteal() {
        handler.postDelayed(steal, 180_000L + random.nextInt(120_001));
    }

    /** Whatever is on its way finishes first; then a tile is fished out of the water or flown off the meadow. */
    private void steal() {
        if (!active || layer.getWidth() == 0) return;
        handler.removeCallbacks(play);
        if (!running.isEmpty()) {
            handler.postDelayed(steal, 2_000L);
            return;
        }
        carryOff();
        schedule();
        scheduleSteal();
    }

    /** Started but not yet off: the second and third helicopter or line, a moment after the first. */
    private final List<Runnable> following = new ArrayList<>();

    /** One, two or all of the tiles (at random) are fished out or flown off, one after the other. */
    private void carryOff() {
        carryOff(0, AUTO_HOLD);
    }

    /** Seconds the tiles stay out of the picture: on their own 4, asked for (Home Assistant, the remote) 8. */
    private static final float AUTO_HOLD = 4f, ASKED_HOLD = 8f;

    /** count 0: one, two or all at random. */
    private void carryOff(int count, float hold) {
        carryOff(count, hold, false);
    }

    /** sorry: asked for (the microphone key, Home Assistant): the thief comes back with a star or two after. */
    private void carryOff(int count, float hold, boolean sorry) {
        List<View> on = new ArrayList<>(tiles.get());
        if (on.isEmpty()) return;
        java.util.Collections.shuffle(on, random);
        int[] choices = {1, Math.min(2, on.size()), on.size()};
        int n = count > 0 ? Math.min(count, on.size()) : choices[random.nextInt(choices.length)];
        boolean sea = backdrop.isSea(), ltr = random.nextBoolean();
        // Each helicopter (or float) its own colour, starting from a random one.
        int[] colours = {0xFFE53935, 0xFF1E88E5, 0xFFFDD835, 0xFF43A047, 0xFF8E24AA, 0xFFFB8C00};
        int first = random.nextInt(colours.length);
        int hidden = random.nextInt(n);   // only one gap shows something (KidsHideout)
        sorryAfter = sorry && sorryListener != null;
        sorryColour = colours[first];
        sorryLtr = ltr;
        for (int i = 0; i < n; i++) {
            View tile = on.get(i);
            int colour = colours[(first + i) % colours.length];
            boolean hide = i == hidden;
            Runnable go = () -> {
                if (!active) return;
                if (hide) hideout(tile, sea, hold);
                if (sea) fishingLine(tile, colour, hold); else helicopter(tile, ltr, colour, hold);
            };
            if (i == 0) {
                go.run();
            } else {
                Runnable later = new Runnable() {
                    @Override
                    public void run() {
                        following.remove(this);
                        go.run();
                    }
                };
                following.add(later);
                handler.postDelayed(later, i * 900L);
            }
        }
    }

    /** tvhome://surprise[?name=bee]: that one, or one for the scene, now (to show it off); then the usual wait. */
    void playNow(String name) {
        handler.removeCallbacks(play);
        clear();
        active = true;
        if (name != null && (name.startsWith("steal") || name.equals("helicopter") || name.equals("fishing"))) {
            lockedUntil = SystemClock.elapsedRealtime() + 27_000L;
        }
        if (name == null) {
            play();
            return;
        }
        // hide-mole, hide-crab...: one tile carried off with that in its gap (to show it off).
        if (name.startsWith("hide-")) {
            lockedUntil = SystemClock.elapsedRealtime() + 27_000L;
            forcedHide = name.substring(5);
            carryOff(1, ASKED_HOLD);
            schedule();
            return;
        }
        switch (name) {
            case "bee": bee(); break;
            case "butterfly": butterfly(); break;
            case "landbee": land(true); break;
            case "landbutterfly": land(false); break;
            case "helicopter": carryOff(0, ASKED_HOLD, true); break;
            case "fishing": carryOff(0, ASKED_HOLD, true); break;
            case "steal1": carryOff(1, ASKED_HOLD, true); break;
            case "steal2": carryOff(2, ASKED_HOLD, true); break;
            case "stealall": carryOff(99, ASKED_HOLD, true); break;
            case "sun": sunWink(); break;
            case "star": shootingStar(); break;
            case "owl": owlBlink(); break;
            case "fireflies": fireflies(); break;
            case "sorry":   // just the thief's stars, to show them off: the time stays as it is
                sorryTest = true;
                sorryLtr = random.nextBoolean();
                sorryColour = 0xFFE53935;
                sorry();
                break;
            case "bats": batSwarm(); break;
            case "fish": fishSchool(); break;
            case "turtle": turtle(); break;
            case "bubbles": bubbles(); break;
            case "jelly": jellyfish(); break;
            default: anglerfish();
        }
        schedule();
    }

    private void schedule() {
        handler.postDelayed(play, 5_000L + random.nextInt(15_001));
    }

    private void clear() {
        sorryAfter = false;
        handler.removeCallbacks(sorryRun);
        handler.removeCallbacks(touch);
        for (Runnable r : following) handler.removeCallbacks(r);
        following.clear();
        for (Animator a : new ArrayList<>(running)) a.cancel();
        running.clear();
        layer.removeAllViews();
        still.clear();
        settle();
    }

    /** Every tile straight again, at once: a key must find them where they belong. */
    private void settle() {
        for (Animator a : new ArrayList<>(wobbles)) a.cancel();
        wobbles.clear();
        for (View t : tickled) {
            t.setRotation(0f);
            t.setTranslationY(0f);
        }
        tickled.clear();
        for (View t : carried) {
            t.setTranslationX(0f);
            t.setTranslationY(0f);
            t.setRotation(0f);
            carriedOff(t, false);
        }
        carried.clear();
        reclip();
    }

    /** Ten times a second while an animal is out: a tile it passes over wobbles, once. */
    private final Runnable touch = new Runnable() {
        @Override
        public void run() {
            if (running.isEmpty()) {
                tickled.clear();
                return;
            }
            int[] at = new int[2];
            android.graphics.Rect animal = new android.graphics.Rect(), tile = new android.graphics.Rect();
            for (int i = 0; i < layer.getChildCount(); i++) {
                View a = layer.getChildAt(i);
                if (still.contains(a)) continue;
                a.getLocationOnScreen(at);
                int w = Math.round(a.getWidth() * Math.abs(a.getScaleX())), h = a.getHeight();
                animal.set(at[0] + w / 4, at[1] + h / 4, at[0] + w * 3 / 4, at[1] + h * 3 / 4);
                if (a.getScaleX() < 0) animal.offset(-w, 0);
                for (View t : tiles.get()) {
                    if (tickled.contains(t)) continue;
                    t.getLocationOnScreen(at);
                    tile.set(at[0], at[1], at[0] + t.getWidth(), at[1] + t.getHeight());
                    if (android.graphics.Rect.intersects(animal, tile)) wobble(t);
                }
            }
            handler.postDelayed(this, 100);
        }
    };

    /** A tile tickled by an animal: a little wobble and hop, then still again. */
    private void wobble(View t) {
        tickled.add(t);
        float s = scale();
        AnimatorSet w = new AnimatorSet();
        w.playTogether(ObjectAnimator.ofFloat(t, View.ROTATION, 0f, -4f, 4f, -2.5f, 2f, 0f),
                ObjectAnimator.ofFloat(t, View.TRANSLATION_Y, 0f, -10 * s, 0f, -4 * s, 0f));
        w.setDuration(650);
        wobbles.add(w);
        w.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                wobbles.remove(animation);
            }
        });
        w.start();
    }

    private void play() {
        if (!active || layer.getWidth() == 0) return;
        // One at a time: a slow turtle still on its way gets the screen to itself; the pause starts over.
        if (!running.isEmpty()) {
            schedule();
            return;
        }
        boolean night = backdrop.isNightNow(), sea = backdrop.isSea();
        int pick = random.nextInt(sea && night ? 2 : 3);
        if (!sea && !night) {
            pick = random.nextInt(5);
            if (pick == 0) bee(); else if (pick == 1) butterfly(); else if (pick == 2) sunWink(); else land(pick == 3);
        } else if (!sea) {
            pick = random.nextInt(4);
            if (pick == 0) shootingStar(); else if (pick == 1) owlBlink(); else if (pick == 2) fireflies(); else batSwarm();
        } else if (!night) {
            if (pick == 0) fishSchool(); else if (pick == 1) turtle(); else bubbles();
        } else {
            if (pick == 0) jellyfish(); else anglerfish();
        }
        schedule();
    }

    // ---- the surprises ------------------------------------------------------------------------------

    /** A bee loops across the screen from left to right, below the greeting. */
    private void bee() {
        View v = actor(beeFigure(), 80, 60);
        boolean ltr = random.nextBoolean();
        v.setScaleX(ltr ? -1f : 1f);   // drawn facing left
        run(ObjectAnimator.ofFloat(v, View.X, View.Y, wander(ltr, 90, 1000, true)), 7000, v);
    }

    private static Figure beeFigure() {
        return new Figure(80, 60, (c, p) -> {
            p.setColor(0xD9FFFFFF);
            c.drawOval(new RectF(24, 2, 50, 30), p);
            c.drawOval(new RectF(40, 4, 62, 30), p);
            p.setColor(0xFFFFD54F);
            c.drawOval(new RectF(14, 22, 66, 58), p);
            p.setColor(0xFF3E2723);
            c.drawRect(32, 23, 39, 57, p);
            c.drawRect(46, 24, 53, 56, p);
            c.drawCircle(20, 37, 3.2f, p);
        });
    }

    /** A butterfly flutters across the screen from right to left, its wings beating. */
    private void butterfly() {
        View v = actor(butterflyFigure(), 90, 80);
        ObjectAnimator fly = ObjectAnimator.ofFloat(v, View.X, View.Y, wander(random.nextBoolean(), 90, 1000, false));
        ObjectAnimator flap = ObjectAnimator.ofFloat(v, View.SCALE_X, 1f, 0.35f);
        flap.setRepeatCount(28);
        flap.setRepeatMode(ValueAnimator.REVERSE);
        flap.setDuration(250);
        AnimatorSet all = new AnimatorSet();
        all.playTogether(fly, flap);
        fly.setDuration(7000);
        run(all, -1, v);
    }

    private static Figure butterflyFigure() {
        return new Figure(90, 80, (c, p) -> {
            p.setColor(0xFFF48FB1);
            c.drawOval(new RectF(2, 6, 44, 40), p);
            c.drawOval(new RectF(46, 6, 88, 40), p);
            p.setColor(0xFFCE93D8);
            c.drawOval(new RectF(12, 38, 42, 66), p);
            c.drawOval(new RectF(48, 38, 78, 66), p);
            p.setColor(0xB3FFFFFF);
            c.drawCircle(23, 22, 6, p);
            c.drawCircle(67, 22, 6, p);
            p.setColor(0xFF4A3A5C);
            c.drawRoundRect(new RectF(41.5f, 14, 48.5f, 66), 3.5f, 3.5f, p);
        });
    }

    /**
     * A bee or a butterfly flies in, lands on top of one of the tiles (the tile hops as it lands), rests there for a
     * few seconds and flies off the other way.
     */
    private void land(boolean bee) {
        List<View> on = tiles.get();
        if (on.isEmpty()) {
            bee();
            return;
        }
        View tile = on.get(random.nextInt(on.size()));
        float s = scale(), w = (bee ? 80 : 90) * s, h = (bee ? 60 : 80) * s;
        int[] at = new int[2], base = new int[2];
        tile.getLocationOnScreen(at);
        layer.getLocationOnScreen(base);
        float tx = at[0] - base[0] + tile.getWidth() * (0.25f + random.nextFloat() * 0.5f) - w / 2;
        float ty = at[1] - base[1] - h * 0.75f;
        View v = actor(bee ? beeFigure() : butterflyFigure(), bee ? 80 : 90, bee ? 60 : 80);
        boolean ltr = random.nextBoolean();
        float from = ltr ? -150 * s : 2000 * s, to = ltr ? 2000 * s : -150 * s;
        Path in = new Path();
        in.moveTo(from, (150 + random.nextInt(500)) * s);
        in.cubicTo((from + tx) / 2, ty - 300 * s, tx - (ltr ? 200 : -200) * s, ty - 160 * s, tx, ty);
        Path out = new Path();
        out.moveTo(tx, ty);
        out.cubicTo(tx + (ltr ? 200 : -200) * s, ty - 260 * s, (tx + to) / 2, ty - 200 * s, to, (100 + random.nextInt(500)) * s);
        if (bee) v.setScaleX(ltr ? -1f : 1f);
        ObjectAnimator arrive = ObjectAnimator.ofFloat(v, View.X, View.Y, in);
        arrive.setDuration(2600);
        arrive.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (!tickled.contains(tile) && active) wobble(tile);
            }
        });
        // Resting: a butterfly slowly opens and shuts its wings, a bee hops on the spot.
        ObjectAnimator rest = bee ? ObjectAnimator.ofFloat(v, View.TRANSLATION_Y, ty, ty - 8 * s, ty, ty - 8 * s, ty)
                : ObjectAnimator.ofFloat(v, View.SCALE_X, 1f, 0.3f, 1f, 0.3f, 1f, 0.3f, 1f);
        rest.setDuration(3200);
        ObjectAnimator leave = ObjectAnimator.ofFloat(v, View.X, View.Y, out);
        leave.setDuration(2600);
        AnimatorSet all = new AnimatorSet();
        all.playSequentially(arrive, rest, leave);
        if (!bee) {
            ObjectAnimator flapIn = ObjectAnimator.ofFloat(v, View.SCALE_X, 1f, 0.35f);
            flapIn.setRepeatCount(9);
            flapIn.setRepeatMode(ValueAnimator.REVERSE);
            flapIn.setDuration(250);
            // And again on the way off, after the rest.
            ObjectAnimator flapOut = ObjectAnimator.ofFloat(v, View.SCALE_X, 1f, 0.35f);
            flapOut.setRepeatCount(9);
            flapOut.setRepeatMode(ValueAnimator.REVERSE);
            flapOut.setDuration(250);
            flapOut.setStartDelay(arrive.getDuration() + rest.getDuration());
            AnimatorSet withFlap = new AnimatorSet();
            withFlap.playTogether(all, flapIn, flapOut);
            run(withFlap, -1, v);
        } else {
            run(all, -1, v);
        }
    }

    /** The sun gets a face, beams with big turning rays, winks once and smiles. */
    private void sunWink() {
        View rays = actor(new Figure(600, 600, (c, p) -> {
            p.setColor(0x66FFE082);
            for (int i = 0; i < 12; i++) {
                c.save();
                c.rotate(i * 30f, 300, 300);
                Path ray = new Path();
                ray.moveTo(286, 150);
                ray.lineTo(300, 8);
                ray.lineTo(314, 150);
                ray.close();
                c.drawPath(ray, p);
                c.restore();
            }
            p.setColor(0x33FFF59D);
            c.drawCircle(300, 300, 190, p);
        }), 600, 600);
        place(rays, 1260, 40);
        still.add(rays);
        rays.setAlpha(0f);
        rays.setScaleX(0.5f);
        rays.setScaleY(0.5f);
        AnimatorSet beam = new AnimatorSet();
        beam.playTogether(ObjectAnimator.ofFloat(rays, View.ALPHA, 0f, 1f, 1f, 1f, 0f),
                ObjectAnimator.ofFloat(rays, View.SCALE_X, 0.5f, 1.15f, 1f, 1.15f, 0.5f),
                ObjectAnimator.ofFloat(rays, View.SCALE_Y, 0.5f, 1.15f, 1f, 1.15f, 0.5f),
                ObjectAnimator.ofFloat(rays, View.ROTATION, 0f, 60f));
        beam.setDuration(4200);
        run(beam, -1, rays);
        View face = actor(new Figure(220, 220, (c, p) -> {
            p.setColor(0xFF6D4C41);
            c.drawCircle(78, 96, 11, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(7);
            p.setStrokeCap(Paint.Cap.ROUND);
            c.drawArc(new RectF(70, 110, 150, 160), 20, 140, false, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x66FF8A65);
            c.drawCircle(60, 128, 14, p);
            c.drawCircle(160, 128, 14, p);
        }), 220, 220);
        View eye = actor(new Figure(30, 30, (c, p) -> {
            p.setColor(0xFF6D4C41);
            c.drawCircle(15, 15, 11, p);
        }), 30, 30);
        place(face, 1450, 230);
        place(eye, 1577, 311);
        still.add(face);
        still.add(eye);
        face.setAlpha(0f);
        eye.setAlpha(0f);
        eye.setPivotY(15 * scale());
        AnimatorSet show = new AnimatorSet();
        show.playTogether(ObjectAnimator.ofFloat(face, View.ALPHA, 0f, 1f), ObjectAnimator.ofFloat(eye, View.ALPHA, 0f, 1f));
        show.setDuration(600);
        ObjectAnimator wink = ObjectAnimator.ofFloat(eye, View.SCALE_Y, 1f, 0.1f, 1f);
        wink.setDuration(500);
        wink.setStartDelay(900);
        AnimatorSet hide = new AnimatorSet();
        hide.playTogether(ObjectAnimator.ofFloat(face, View.ALPHA, 1f, 0f), ObjectAnimator.ofFloat(eye, View.ALPHA, 1f, 0f));
        hide.setDuration(700);
        hide.setStartDelay(1600);
        AnimatorSet all = new AnimatorSet();
        all.playSequentially(show, wink, hide);
        run(all, -1, face, eye);
    }

    /** A shooting star crosses the night sky. */
    private void shootingStar() {
        View v = actor(new Figure(260, 40, (c, p) -> {
            for (int i = 0; i < 26; i++) {
                p.setColor((Math.round(i / 26f * 200) << 24) | 0xFFF4C2);
                c.drawCircle(10 + i * 9, 20, 2 + i * 0.2f, p);
            }
            p.setColor(0xFFFFFFFF);
            c.drawCircle(244, 20, 9, p);
        }), 260, 40);
        float s = scale();
        float startX = -300 + random.nextInt(900), endY = 380 + random.nextInt(520);
        v.setRotation((float) Math.toDegrees(Math.atan2(endY + 60, 2100 - startX)));
        Path path = new Path();
        path.moveTo(startX * s, -60 * s);
        path.lineTo(2100 * s, endY * s);
        ObjectAnimator move = ObjectAnimator.ofFloat(v, View.X, View.Y, path);
        move.setInterpolator(new LinearInterpolator());
        run(move, 2600, v);
    }

    /** A bat's wing (the backdrop's shape), its shoulder at 0,0; the other wing is its mirror. */
    private static final Path BAT_WING = new Path(), BAT_EARS = new Path();

    static {
        BAT_WING.moveTo(0, -4);
        BAT_WING.cubicTo(-18, -26, -44, -20, -54, -6);
        BAT_WING.cubicTo(-44, -8, -40, 0, -36, 4);
        BAT_WING.cubicTo(-28, -2, -22, 2, -18, 8);
        BAT_WING.cubicTo(-12, 2, -6, 4, 0, 6);
        BAT_WING.close();
        BAT_EARS.moveTo(-9, -24);
        BAT_EARS.lineTo(-11, -40);
        BAT_EARS.lineTo(-1, -30);
        BAT_EARS.close();
        BAT_EARS.moveTo(9, -24);
        BAT_EARS.lineTo(11, -40);
        BAT_EARS.lineTo(1, -30);
        BAT_EARS.close();
    }

    /** A little swarm of two to four bats flutters across the night sky in waves, above the tiles. */
    private void batSwarm() {
        float s = scale();
        boolean ltr = random.nextBoolean();
        int n = 2 + random.nextInt(3);
        float y0 = 150 + random.nextInt(250);
        AnimatorSet all = new AnimatorSet();
        List<Animator> parts = new ArrayList<>();
        View[] views = new View[n];
        for (int i = 0; i < n; i++) {
            float size = 0.45f + random.nextFloat() * 0.3f, w = 140 * size, h = 100 * size;
            float[] flap = {1f};
            Figure figure = new Figure(140, 100, (c, p) -> {
                c.translate(70, 54);
                p.setColor(0xFF5E548E);
                for (int side : new int[]{-1, 1}) {
                    int save = c.save();
                    c.translate(12 * side, 0);
                    c.scale(-side, flap[0]);   // the path is the left wing
                    c.drawPath(BAT_WING, p);
                    c.restoreToCount(save);
                }
                c.drawPath(BAT_EARS, p);
                c.drawOval(-14, -16, 14, 16, p);
                c.drawCircle(0, -16, 11, p);
            });
            View v = actor(figure, w, h);
            views[i] = v;
            float dx = -i * (90 + random.nextInt(60)), dy = random.nextInt(120) - 60;
            float amp = 25 + random.nextInt(30), freq = 1 + random.nextFloat() * 0.6f;
            double phase = random.nextFloat() * Math.PI * 2;
            ValueAnimator fly = ValueAnimator.ofFloat(0f, 1f);
            fly.setInterpolator(new LinearInterpolator());
            fly.addUpdateListener(a -> {
                float t = (float) a.getAnimatedValue();
                double wave = t * Math.PI * 2 * freq + phase;
                float bx = -300 + dx + t * 2900;
                v.setX((x(bx, ltr) - w / 2) * s);
                v.setY((y0 + dy + (float) Math.sin(wave) * amp - h / 2) * s);
                v.setRotation((ltr ? 6 : -6) + (float) Math.cos(wave) * 8);
                flap[0] = 0.35f + 0.75f * (float) Math.sin(a.getCurrentPlayTime() / 1000.0 * 16 + phase);
                figure.invalidateSelf();
            });
            parts.add(fly);
        }
        all.playTogether(parts);
        run(all, 5000 + random.nextInt(2000), views);
    }

    /** The owl shuts its eyes twice. */
    private void owlBlink() {
        View lids = actor(new Figure(70, 32, (c, p) -> {
            p.setColor(0xFF8D6E63);
            c.drawCircle(18, 16, 16, p);
            c.drawCircle(52, 16, 16, p);
        }), 70, 32);
        place(lids, 115, 799);
        still.add(lids);
        lids.setAlpha(0f);
        ObjectAnimator blink = ObjectAnimator.ofFloat(lids, View.ALPHA, 0f, 1f, 1f, 0f, 0f, 1f, 1f, 0f);
        blink.setDuration(1800);
        run(blink, -1, lids);
    }

    /** The fireflies gather and circle for a moment. */
    private void fireflies() {
        List<View> flies = new ArrayList<>();
        AnimatorSet all = new AnimatorSet();
        List<Animator> parts = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            View f = actor(new Figure(40, 40, (c, p) -> {
                p.setColor(0x47FFF59D);
                c.drawCircle(20, 20, 18, p);
                p.setColor(0xFFFFF59D);
                c.drawCircle(20, 20, 6, p);
            }), 40, 40);
            flies.add(f);
            still.add(f);
            double start = i * Math.PI * 2 / 7;
            float s = scale();
            ValueAnimator circle = ValueAnimator.ofFloat(0f, 1f);
            circle.setInterpolator(new LinearInterpolator());
            circle.addUpdateListener(a -> {
                float t = (float) a.getAnimatedValue();
                double angle = start + t * Math.PI * 4;
                float r = (110 + 40 * (float) Math.sin(t * Math.PI * 6)) * s;
                f.setX((float) (1000 * s + Math.cos(angle) * r * 1.6));
                f.setY((float) (880 * s + Math.sin(angle) * r * 0.5));
                f.setAlpha(t < 0.1f ? t * 10 : t > 0.9f ? (1 - t) * 10 : 1f);
            });
            parts.add(circle);
        }
        all.playTogether(parts);
        all.setDuration(5000);
        run(all, -1, flies.toArray(new View[0]));
    }

    /** A school of small fish swims from right to left with a gentle wave. */
    private void fishSchool() {
        int[] colors = {0xFFFFB300, 0xFFFF7043, 0xFF4FC3F7, 0xFFFFD54F, 0xFFAB47BC, 0xFFFF8A65, 0xFF81C784};
        List<Animator> parts = new ArrayList<>();
        List<View> fish = new ArrayList<>();
        float s = scale();
        boolean ltr = random.nextBoolean();
        float top = 150 + random.nextInt(660);   // below the water's surface
        for (int n = 0; n < colors.length; n++) {
            final int i = n;
            int color = colors[i];
            View f = actor(new Figure(70, 40, (c, p) -> {
                p.setColor(color);
                c.drawOval(new RectF(2, 6, 54, 34), p);
                Path tail = new Path();
                tail.moveTo(48, 20);
                tail.lineTo(68, 6);
                tail.lineTo(68, 34);
                tail.close();
                c.drawPath(tail, p);
                p.setColor(0xFFFFFFFF);
                c.drawCircle(16, 16, 5, p);
                p.setColor(0xFF263238);
                c.drawCircle(15, 16, 2.5f, p);
            }), 70, 40);
            fish.add(f);
            f.setScaleX(ltr ? -1f : 1f);   // drawn facing left
            float y = (top + (i % 3) * 60 + (i / 3) * 25) * s;
            float delay = i * 0.06f + (i % 2) * 0.03f;
            ValueAnimator swim = ValueAnimator.ofFloat(0f, 1f);
            swim.setInterpolator(new LinearInterpolator());
            swim.addUpdateListener(a -> {
                float t = Math.max(0f, Math.min(1f, (float) a.getAnimatedValue() * 1.3f - delay));
                float x = 2000 - t * 2200 + (i % 3) * 50;
                f.setX((ltr ? 1880 - x : x) * s);
                f.setY(y + (float) Math.sin(t * Math.PI * 4 + i) * 18 * s);
            });
            parts.add(swim);
        }
        AnimatorSet all = new AnimatorSet();
        all.playTogether(parts);
        all.setDuration(7000);
        run(all, -1, fish.toArray(new View[0]));
    }

    /** A sea turtle glides by low over the sand. */
    private void turtle() {
        View v = actor(new Figure(200, 120, (c, p) -> {
            p.setColor(0xFF8BC34A);
            c.drawOval(new RectF(150, 40, 196, 76), p);           // head
            c.drawOval(new RectF(120, 76, 170, 108), p);          // flippers
            c.drawOval(new RectF(30, 76, 80, 104), p);
            c.drawOval(new RectF(110, 6, 160, 40), p);
            p.setColor(0xFF6D8B3A);
            c.drawOval(new RectF(20, 22, 160, 100), p);           // shell
            p.setColor(0xFF9CCC65);
            c.drawCircle(70, 50, 14, p);
            c.drawCircle(110, 50, 14, p);
            c.drawCircle(90, 76, 14, p);
            p.setColor(0xFF263238);
            c.drawCircle(182, 54, 4, p);
        }), 200, 120);
        float s = scale();
        float y = (150 + random.nextInt(800)) * s;
        boolean ltr = random.nextBoolean();
        v.setScaleX(ltr ? 1f : -1f);   // drawn facing right
        ObjectAnimator move = ltr ? ObjectAnimator.ofFloat(v, View.X, -220 * s, 2000 * s)
                : ObjectAnimator.ofFloat(v, View.X, 2000 * s, -220 * s);
        move.setInterpolator(new LinearInterpolator());
        ObjectAnimator bob = ObjectAnimator.ofFloat(v, View.Y, y, y - 14 * s, y, y + 10 * s, y);
        AnimatorSet all = new AnimatorSet();
        all.playTogether(move, bob);
        all.setDuration(9000);
        run(all, -1, v);
    }

    /** A cloud of bubbles rises from the sand. */
    private void bubbles() {
        List<Animator> parts = new ArrayList<>();
        List<View> list = new ArrayList<>();
        float s = scale();
        int centre = 200 + random.nextInt(1520);
        for (int i = 0; i < 16; i++) {
            float size = 14 + random.nextInt(26);
            View b = actor(new Figure(size + 6, size + 6, (c, p) -> {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(3);
                p.setColor(0xB3E0F7FA);
                c.drawCircle((size + 6) / 2f, (size + 6) / 2f, size / 2f, p);
                p.setStyle(Paint.Style.FILL);
            }), size + 6, size + 6);
            list.add(b);
            float x = (centre + random.nextInt(260) - 130) * s;
            ObjectAnimator up = ObjectAnimator.ofFloat(b, View.Y, 1020 * s, -60 * s);
            up.setStartDelay(i * 140L);
            up.setDuration(3600 + random.nextInt(1400));
            ObjectAnimator sway = ObjectAnimator.ofFloat(b, View.X, x, x + 30 * s, x - 30 * s, x);
            sway.setStartDelay(i * 140L);
            sway.setDuration(up.getDuration());
            b.setX(x);
            b.setY(1100 * s);
            parts.add(up);
            parts.add(sway);
        }
        AnimatorSet all = new AnimatorSet();
        all.playTogether(parts);
        run(all, -1, list.toArray(new View[0]));
    }

    /** A jellyfish rises, pulsing. */
    private void jellyfish() {
        View v = actor(new Figure(110, 160, (c, p) -> {
            p.setColor(0x33FF9BE6);
            c.drawCircle(55, 45, 52, p);
            p.setColor(0xE6FF9BE6);
            c.drawArc(new RectF(15, 15, 95, 80), 180, 180, true, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(5);
            p.setStrokeCap(Paint.Cap.ROUND);
            for (int t = 27; t <= 83; t += 18) {
                Path tentacle = new Path();
                tentacle.moveTo(t, 50);
                tentacle.rQuadTo(8, 25, 0, 50);
                tentacle.rQuadTo(-8, 25, 0, 50);
                c.drawPath(tentacle, p);
            }
            p.setStyle(Paint.Style.FILL);
        }), 110, 160);
        float s = scale();
        v.setX((120 + random.nextInt(1680)) * s);
        ObjectAnimator rise = ObjectAnimator.ofFloat(v, View.Y, 1100 * s, -200 * s);
        rise.setDuration(9000);
        ObjectAnimator pulse = ObjectAnimator.ofFloat(v, View.SCALE_X, 1f, 0.8f, 1f, 0.8f, 1f, 0.8f, 1f, 0.8f, 1f, 0.8f, 1f);
        pulse.setDuration(9000);
        AnimatorSet all = new AnimatorSet();
        all.playTogether(rise, pulse);
        run(all, -1, v);
    }

    /** An anglerfish with a glowing lure swims through the dark water. */
    private void anglerfish() {
        View v = actor(new Figure(220, 150, (c, p) -> {
            p.setColor(0x55FFF59D);
            c.drawCircle(28, 30, 26, p);
            p.setColor(0xFFFFF59D);
            c.drawCircle(28, 30, 9, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(4);
            p.setColor(0xFF5C6BC0);
            Path rod = new Path();
            rod.moveTo(90, 60);
            rod.quadTo(60, 10, 30, 32);
            c.drawPath(rod, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF5C6BC0);
            c.drawOval(new RectF(60, 50, 190, 140), p);
            Path tail = new Path();
            tail.moveTo(180, 95);
            tail.lineTo(218, 62);
            tail.lineTo(218, 128);
            tail.close();
            c.drawPath(tail, p);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(96, 82, 9, p);
            p.setColor(0xFF263238);
            c.drawCircle(94, 82, 4.5f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(4);
            p.setColor(0xFF263238);
            c.drawArc(new RectF(66, 98, 100, 122), 20, 140, false, p);
            p.setStyle(Paint.Style.FILL);
        }), 220, 150);
        float s = scale();
        float y = (150 + random.nextInt(780)) * s;
        boolean ltr = random.nextBoolean();
        v.setScaleX(ltr ? -1f : 1f);   // drawn facing left
        ObjectAnimator move = ltr ? ObjectAnimator.ofFloat(v, View.X, -240 * s, 2000 * s)
                : ObjectAnimator.ofFloat(v, View.X, 2000 * s, -240 * s);
        move.setInterpolator(new LinearInterpolator());
        ObjectAnimator bob = ObjectAnimator.ofFloat(v, View.Y, y, y - 18 * s, y, y + 14 * s, y);
        AnimatorSet all = new AnimatorSet();
        all.playTogether(move, bob);
        all.setDuration(9000);
        run(all, -1, v);
    }

    // ---- the rare one: a tile carried off and brought back -------------------------------------------

    /** Where a tile is, in the layer's pixels. */
    private android.graphics.RectF tileRect(View tile) {
        int[] at = new int[2], base = new int[2];
        tile.getLocationOnScreen(at);
        layer.getLocationOnScreen(base);
        float x = at[0] - base[0] - tile.getTranslationX(), y = at[1] - base[1] - tile.getTranslationY();
        return new android.graphics.RectF(x, y, x + tile.getWidth(), y + tile.getHeight());
    }

    /**
     * Meadow: a little helicopter flies in, lowers its hook onto a tile, flies off with it, and a moment later
     * brings it back, sets it down and flies away.
     */
    /** The little helicopter with its rope and hook (tip at 120, 300 of its 240 x 300); a headlight at night. */
    private static Figure heliFigure(int body, boolean night) {
        return new Figure(240, 300, (c, p) -> {
            p.setColor(0xFF455A64);
            c.drawRect(118, 120, 122, 288, p);                      // the rope
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(5);
            c.drawArc(new RectF(108, 280, 132, 300), 0, 180, false, p);   // the hook
            p.setStyle(Paint.Style.FILL);
            p.setColor(body);
            c.drawRoundRect(new RectF(150, 52, 236, 66), 7, 7, p);      // tail
            c.drawRect(222, 34, 234, 66, p);
            c.drawOval(new RectF(50, 40, 180, 116), p);                 // body
            p.setColor(0xFFB3E5FC);
            c.drawOval(new RectF(60, 52, 112, 94), p);                  // window
            p.setColor(0xFF37474F);
            c.drawRect(112, 26, 118, 42, p);                            // mast
            c.drawRoundRect(new RectF(20, 18, 210, 28), 5, 5, p);       // rotor
            c.drawRoundRect(new RectF(64, 122, 166, 130), 4, 4, p);     // skids
            c.drawRect(84, 112, 90, 124, p);
            c.drawRect(140, 112, 146, 124, p);
            if (night) {
                p.setColor(0xFFFFF59D);
                c.drawCircle(56, 90, 7, p);                             // headlight
            }
        });
    }

    private void helicopter(View tile, boolean ltr, int body, float hold) {
        android.graphics.RectF r = tileRect(tile);
        float s = scale(), w = 240 * s, h = 300 * s;
        boolean night = backdrop.isNightNow();
        View heli = actor(heliFigure(body, night), 240, 300);
        // The hook's tip is at (120, 300) of the figure: over the tile's top centre.
        float hx = r.centerX() - 120 * s, hy = r.top - 290 * s;
        float sideIn = ltr ? -320 * s : layer.getWidth() + 80 * s;
        float sideOut = ltr ? layer.getWidth() + 80 * s : -320 * s;
        float awayY = -h - (r.top - hy) - 60 * s;
        carried.add(tile);
        unclip(tile);
        boolean[] gone = {false};
        ValueAnimator flight = ValueAnimator.ofFloat(0f, 1f);
        flight.setInterpolator(new LinearInterpolator());
        flight.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue() * (11.5f + hold);   // seconds of the flight
            float x, y, carry;
            if (t < 2.5f) {                 // fly in and hover over the tile
                float u = ease(t / 2.5f);
                x = sideIn + (hx - sideIn) * u;
                y = (120 * s) + (hy - 120 * s) * u;
                carry = 0;
            } else if (t < 3.3f) {          // hooked: a little tug
                x = hx;
                y = hy - (float) Math.sin((t - 2.5f) / 0.8f * Math.PI) * 10 * s;
                carry = 0;
            } else if (t < 5.8f) {          // up and away with it
                float u = ease((t - 3.3f) / 2.5f);
                x = hx + (sideOut - hx) * u;
                y = hy + (awayY - hy) * u;
                carry = 1;
            } else if (t < 5.8f + hold) {   // out of sight
                x = sideOut;
                y = awayY;
                carry = 1;
            } else if (t < 8.3f + hold) {   // back with it
                float u = ease((t - 5.8f - hold) / 2.5f);
                x = sideOut + (hx - sideOut) * u;
                y = awayY + (hy - awayY) * u;
                carry = 1;
            } else if (t < 9f + hold) {     // set down
                x = hx;
                y = hy;
                carry = 0;
            } else {                        // and off
                float u = ease((t - 9f - hold) / 2.5f);
                x = hx + (sideOut - hx) * u;
                y = hy + (120 * s - hy) * u;
                carry = 0;
            }
            heli.setX(x);
            heli.setY(y);
            // The figure's nose points left: mirrored while it flies right. Out and off go one way, back the other.
            boolean right = (t >= 5.8f + hold && t < 9f + hold) != ltr;
            heli.setScaleX(right ? -1f : 1f);
            float lean = t < 2.5f || t >= 9f + hold ? 6 : t >= 3.3f && t < 8.3f + hold ? 8 : 0;
            heli.setRotation(right ? lean : -lean);
            if (carry > 0 && !gone[0]) {
                gone[0] = true;
                carriedOff(tile, true);
            }
            tile.setTranslationX(carry * (x - hx));
            tile.setTranslationY(carry * (y - hy));
            tile.setRotation(carry * (float) Math.sin(t * 3) * 4);
        });
        flight.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                tile.setTranslationX(0f);
                tile.setTranslationY(0f);
                tile.setRotation(0f);
                if (carried.remove(tile)) carriedOff(tile, false);
                if (carried.isEmpty()) reclip();
            }
        });
        still.add(heli);   // it is the one carrying: no tickling on the way
        run(flight, Math.round((11.5f + hold) * 1000), heli);
    }

    /**
     * Aquarium: a fishing line comes down from above the water, hooks a tile, pulls it up out of the picture, and
     * a moment later lowers it back into its place.
     */
    private void fishingLine(View tile, int bobber, float hold) {
        android.graphics.RectF r = tileRect(tile);
        float s = scale();
        float len = r.top + 40 * s;   // from the top edge down to the tile
        View line = new View(layer.getContext());
        line.setBackground(new Figure(40, 1000, (c, p) -> {
            p.setColor(0xFFECEFF1);
            c.drawRect(19, 0, 21, 965, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(4);
            p.setColor(0xFFB0BEC5);
            c.drawArc(new RectF(8, 950, 32, 990), 0, 180, false, p);   // the hook
            c.drawLine(32, 970, 32, 958, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(bobber);
            c.drawOval(new RectF(10, 880, 30, 910), p);                 // the float
            p.setColor(0xFFFFFFFF);
            c.drawRect(10, 893, 30, 897, p);
        }));
        line.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        layer.addView(line, new FrameLayout.LayoutParams(Math.round(40 * s), Math.round(len)));
        float lx = r.centerX() - 20 * s;
        line.setX(lx);
        float up = -(r.bottom + 60 * s);
        carried.add(tile);
        unclip(tile);
        boolean[] gone = {false};
        ValueAnimator pull = ValueAnimator.ofFloat(0f, 1f);
        pull.setInterpolator(new LinearInterpolator());
        pull.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue() * (9.6f + hold);
            float y, carry;
            if (t < 2.2f) {                 // down to the tile
                y = -len + len * ease(t / 2.2f);
                carry = 0;
            } else if (t < 3.0f) {          // a bite: tug tug
                y = (float) Math.sin((t - 2.2f) / 0.8f * Math.PI * 2) * 12 * s;
                carry = 0;
            } else if (t < 5.2f) {          // reeled in
                y = up * ease((t - 3.0f) / 2.2f);
                carry = 1;
            } else if (t < 5.2f + hold) {   // up out of the picture
                y = up;
                carry = 1;
            } else if (t < 7.4f + hold) {   // let back down
                y = up - up * ease((t - 5.2f - hold) / 2.2f);
                carry = 1;
            } else {                        // unhooked, the line goes up
                y = -len * ease((t - 7.4f - hold) / 2.2f);
                carry = 0;
            }
            line.setY(y);
            if (carry > 0 && !gone[0]) {
                gone[0] = true;
                carriedOff(tile, true);
            }
            tile.setTranslationY(carry * y);
            tile.setRotation(carry * (float) Math.sin(t * 4) * 3);
        });
        pull.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                tile.setTranslationY(0f);
                tile.setRotation(0f);
                if (carried.remove(tile)) carriedOff(tile, false);
                if (carried.isEmpty()) reclip();
            }
        });
        still.add(line);
        run(pull, Math.round((9.6f + hold) * 1000), line);
    }

    /**
     * Who lives behind the tile (KidsHideout), drawn by an item decoration of the tiles' RecyclerView: after the
     * dock's band, before the tiles, so it shows only while the tile is away and the tile covers it again.
     */
    /** tvhome://surprise?name=hide-…: the next tile carried off has this one behind it. */
    private String forcedHide;

    private void hideout(View tile, boolean sea, float hold) {
        if (!(tile.getParent() instanceof androidx.recyclerview.widget.RecyclerView)) return;
        androidx.recyclerview.widget.RecyclerView grid = (androidx.recyclerview.widget.RecyclerView) tile.getParent();
        android.graphics.RectF card = cardRect(tile);
        float rowLeft = card.left, rowRight = card.right;
        for (int i = 0; i < grid.getChildCount(); i++) {
            View other = grid.getChildAt(i);
            if (other.getTop() != tile.getTop()) continue;
            android.graphics.RectF o = cardRect(other);
            rowLeft = Math.min(rowLeft, o.left);
            rowRight = Math.max(rowRight, o.right);
        }
        int[] at = new int[2];
        grid.getLocationOnScreen(at);
        float toTop = at[1] + card.top;
        float reveal = sea ? 3.4f : 3.8f, land = sea ? 7.4f + hold : 8.3f + hold;
        String kind = forcedHide != null ? forcedHide : KidsHideout.pick(random, sea, backdrop.isNightNow());
        forcedHide = null;
        KidsHideout who = new KidsHideout(kind, card, rowLeft, rowRight, toTop, reveal, land, random);
        float[] now = {0f};
        androidx.recyclerview.widget.RecyclerView.ItemDecoration behind =
                new androidx.recyclerview.widget.RecyclerView.ItemDecoration() {
                    @Override
                    public void onDraw(@NonNull Canvas c, @NonNull androidx.recyclerview.widget.RecyclerView parent,
                                       @NonNull androidx.recyclerview.widget.RecyclerView.State state) {
                        who.draw(c, now[0]);
                    }
                };
        grid.addItemDecoration(behind);
        float end = land + 0.6f;
        ValueAnimator clock = ValueAnimator.ofFloat(0f, end);
        clock.setInterpolator(new LinearInterpolator());
        clock.addUpdateListener(a -> {
            now[0] = (float) a.getAnimatedValue();
            grid.invalidate();
        });
        clock.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                grid.removeItemDecoration(behind);
            }
        });
        run(clock, Math.round(end * 1000));
    }

    /** The tile's card in its RecyclerView's coordinates, where it is laid out (not where it is carried). */
    private static android.graphics.RectF cardRect(View tile) {
        View card = tile.findViewById(R.id.card);
        float x = tile.getLeft(), y = tile.getTop();
        if (card == null || card == tile) return new android.graphics.RectF(x, y, x + tile.getWidth(), y + tile.getHeight());
        for (View v = card; v != tile && v.getParent() instanceof View; v = (View) v.getParent()) {
            x += v.getLeft();
            y += v.getTop();
        }
        return new android.graphics.RectF(x, y, x + card.getWidth(), y + card.getHeight());
    }

    // ---- more screen time (Home Assistant's "+5", "+15"): one hopping star per minute ---------------------

    /** The "N more minutes" line under the greeting, for the stars to fly into. */
    interface GiftLine {
        /** The number's centre, on screen. */
        float[] numberCentre();

        /** One star arrived: one minute more on show. */
        void count();

        /** All in: the real time again. */
        void done();
    }

    /**
     * A star per minute (up to 30) drops in and hops along the dock and the tiles; then, one after the other, they
     * fly into the time line, which counts up, while the tiles do a Mexican wave. Fewer, bigger stars for 5 minutes.
     */
    void timeGift(int minutes, GiftLine line) {
        if (layer.getWidth() == 0) return;
        handler.removeCallbacks(play);
        clear();
        active = true;
        int n = Math.max(1, Math.min(minutes, 30));
        float s = scale(), r = (minutes <= 5 ? 74 : 48) * s, size = r * 2.6f;
        List<View> on = new ArrayList<>(tiles.get());
        on.sort((a, b) -> Float.compare(a.getX(), b.getX()));
        List<android.graphics.RectF> cards = new ArrayList<>();
        float left = Float.MAX_VALUE, right = 0, bottom = 0;
        for (View tile : on) {
            android.graphics.RectF rect = tileRect(tile);
            View card = tile.findViewById(R.id.card);
            if (card != null && card != tile) {
                rect.set(rect.left + card.getLeft(), rect.top + card.getTop(), rect.left + card.getRight(), rect.top + card.getBottom());
            }
            cards.add(rect);
            left = Math.min(left, rect.left);
            right = Math.max(right, rect.right);
            bottom = Math.max(bottom, rect.bottom);
        }
        if (cards.isEmpty()) {
            left = 300 * s;
            right = 1620 * s;
            bottom = 780 * s;
        }
        float minX = left + r, maxX = right - r, ground = bottom + 6 * s;
        int[] base = new int[2];
        layer.getLocationOnScreen(base);
        float[] at = line.numberCentre();
        float tx = at[0] - base[0], ty = at[1] - base[1];
        float step = n > 8 ? 0.16f : 0.32f;
        // per star: x, y, vx, vy, squash, spawn, fly, from x, from y, arrived
        float[][] st = new float[n][];
        View[] views = new View[n];
        StarFigure[] figs = new StarFigure[n];
        for (int i = 0; i < n; i++) {
            st[i] = new float[]{minX + random.nextFloat() * (maxX - minX), -size - random.nextFloat() * 300 * s,
                    (random.nextBoolean() ? 1 : -1) * (180 + random.nextInt(160)) * s, 0, 1, i * 0.12f,
                    2.8f + i * step, 0, 0, 0};
            figs[i] = new StarFigure();
            views[i] = actor(figs[i], size / s, size / s);
            views[i].setPivotX(size / 2);
            views[i].setPivotY(size * 0.85f);
            still.add(views[i]);
        }
        float end = st[n - 1][6] + 0.55f + 0.6f;
        long[] lastWobble = new long[Math.max(1, cards.size())];
        float[] prev = {0f};
        boolean[] waved = {false};
        ValueAnimator clock = ValueAnimator.ofFloat(0f, end);
        clock.setInterpolator(new LinearInterpolator());
        clock.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue(), dt = Math.min(0.05f, Math.max(0f, t - prev[0]));
            prev[0] = t;
            if (!waved[0] && t >= st[0][6]) {
                waved[0] = true;
                wave(on, st[n - 1][6] + 0.55f - st[0][6]);
            }
            for (int i = 0; i < n; i++) {
                float[] q = st[i];
                View v = views[i];
                if (t < q[5] || q[9] > 0) continue;
                if (t < q[6]) {   // hopping about
                    q[3] += 2600 * s * dt;
                    q[0] += q[2] * dt;
                    q[1] += q[3] * dt;
                    int hit = -1;
                    for (int k = 0; k < cards.size(); k++) {
                        if (q[0] > cards.get(k).left - r * 0.3f && q[0] < cards.get(k).right + r * 0.3f) hit = k;
                    }
                    float floor = hit >= 0 ? cards.get(hit).top + r * 0.1f : ground;
                    if (q[1] > floor && q[3] > 0) {
                        q[1] = floor;
                        q[3] = -(1050 + random.nextInt(150)) * s;
                        q[4] = 0.62f;
                        long now = SystemClock.elapsedRealtime();
                        if (hit >= 0 && now - lastWobble[hit] > 500) {
                            lastWobble[hit] = now;
                            wobble(on.get(hit));
                        }
                    }
                    if ((q[0] < minX && q[2] < 0) || (q[0] > maxX && q[2] > 0)) q[2] = -q[2];
                    q[4] += (1 - q[4]) * 0.25f;
                    float stretch = q[3] < 0 ? 1 + Math.min(0.18f, -q[3] / (6000 * s)) : 1;
                    float sy = q[4] * stretch;
                    v.setScaleY(sy);
                    v.setScaleX(1 / (float) Math.sqrt(sy));
                    v.setRotation(q[2] / s * 0.02f);
                    v.setX(q[0] - size / 2);
                    v.setY(q[1] - size * 0.85f);
                    q[7] = q[0];
                    q[8] = q[1];
                } else {          // into the time line
                    float u = Math.min(1f, (t - q[6]) / 0.55f), e = u * u;
                    float mx = (q[7] + tx) / 2, my = Math.min(q[8], ty) - 300 * s;
                    float px = (1 - e) * (1 - e) * q[7] + 2 * (1 - e) * e * mx + e * e * tx;
                    float py = (1 - e) * (1 - e) * q[8] + 2 * (1 - e) * e * my + e * e * ty;
                    float k = 1 - e * 0.55f;
                    v.setRotation(0);
                    v.setScaleX(k);
                    v.setScaleY(k);
                    v.setX(px - size / 2);
                    v.setY(py - size * 0.58f);   // the star's middle on the path
                    figs[i].flash = u > 0.55f ? u : 0;
                    figs[i].invalidateSelf();
                    if (u >= 1) {
                        q[9] = 1;
                        v.setVisibility(View.GONE);
                        line.count();
                        sparkle(tx, ty);
                    }
                }
            }
        });
        clock.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                line.done();
            }
        });
        run(clock, Math.round(end * 1000), views);
    }

    /** The tiles jump one after the other, over and over, for so many seconds; the last one ends with a somersault. */
    private void wave(List<View> on, float seconds) {
        float s = scale();
        int rounds = Math.max(1, Math.round(seconds / 0.6f));
        for (int i = 0; i < on.size(); i++) {
            View tile = on.get(i);
            if (carried.contains(tile)) continue;
            tickled.add(tile);
            ObjectAnimator jump = ObjectAnimator.ofFloat(tile, View.TRANSLATION_Y, 0f, -70 * s, 0f);
            jump.setDuration(420);
            jump.setRepeatCount(rounds - 1);
            jump.setStartDelay(i * 140L);
            AnimatorSet w = new AnimatorSet();
            if (i == on.size() - 1) {
                ObjectAnimator high = ObjectAnimator.ofFloat(tile, View.TRANSLATION_Y, 0f, -170 * s, 0f);
                ObjectAnimator flip = ObjectAnimator.ofFloat(tile, View.ROTATION, 0f, 360f);
                AnimatorSet salto = new AnimatorSet();
                salto.playTogether(high, flip);
                salto.setDuration(800);
                w.playSequentially(jump, salto);
            } else {
                w.play(jump);
            }
            wobbles.add(w);
            w.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    wobbles.remove(animation);
                    tile.setRotation(0f);
                    tile.setTranslationY(0f);
                }
            });
            w.start();
        }
    }

    /** A ring and a few sparks where a star went in. */
    private void sparkle(float x, float y) {
        float s = scale();
        View ring = actor(new Figure(200, 200, (c, p) -> {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(6);
            p.setColor(0xFFFFF59D);
            c.drawCircle(100, 100, 60, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            for (int i = 0; i < 6; i++) {
                double a = i * Math.PI / 3;
                c.drawCircle(100 + (float) Math.cos(a) * 88, 100 + (float) Math.sin(a) * 88, 7, p);
            }
        }), 200, 200);
        still.add(ring);
        ring.setX(x - 100 * s);
        ring.setY(y - 100 * s);
        AnimatorSet pop = new AnimatorSet();
        pop.playTogether(ObjectAnimator.ofFloat(ring, View.SCALE_X, 0.3f, 1.3f),
                ObjectAnimator.ofFloat(ring, View.SCALE_Y, 0.3f, 1.3f),
                ObjectAnimator.ofFloat(ring, View.ALPHA, 1f, 0f));
        run(pop, 400, ring);
    }

    /** A plump, round-tipped star with two tall eyes; flash (0..1) makes it shine in rainbow colours. */
    private static final class StarFigure extends Drawable {
        private static final int[] RAINBOW = {0xFFFF5252, 0xFFFFCA28, 0xFF69F0AE, 0xFF40C4FF, 0xFFE040FB};
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path star = new Path();
        private final RectF o = new RectF();
        float flash;

        @Override
        public void draw(@NonNull Canvas c) {
            android.graphics.Rect b = getBounds();
            float r = Math.min(b.width(), b.height()) / 2.6f;
            int save = c.save();
            c.translate(b.exactCenterX(), b.exactCenterY() + b.height() * 0.08f);
            star.rewind();
            for (int i = 0; i < 10; i++) {
                float rr = (i % 2 == 0 ? 1f : 0.52f) * r * 0.92f;
                double a = i * Math.PI / 5 - Math.PI / 2;
                if (i == 0) star.moveTo((float) Math.cos(a) * rr, (float) Math.sin(a) * rr);
                else star.lineTo((float) Math.cos(a) * rr, (float) Math.sin(a) * rr);
            }
            star.close();
            int fill = flash > 0 ? RAINBOW[(int) (flash * 20) % RAINBOW.length] : 0xFFFFD600;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(r * 0.42f);
            p.setColor(flash > 0 ? 0xFFFFFFFF : 0xFFF57C00);
            c.drawPath(star, p);
            p.setStrokeWidth(r * 0.3f);
            p.setColor(fill);
            c.drawPath(star, p);
            p.setStyle(Paint.Style.FILL);
            c.drawPath(star, p);
            p.setColor(0x8CFFFFFF);
            c.save();
            c.rotate(-28, -r * 0.32f, -r * 0.42f);
            o.set(-r * 0.44f, -r * 0.64f, -r * 0.2f, -r * 0.2f);
            c.drawOval(o, p);
            c.restore();
            for (int side : new int[]{-1, 1}) {
                p.setColor(0xFF111111);
                o.set(side * r * 0.17f - r * 0.085f, -r * 0.22f, side * r * 0.17f + r * 0.085f, r * 0.18f);
                c.drawOval(o, p);
                p.setColor(0xFFFFFFFF);
                o.set(side * r * 0.17f + r * 0.02f - r * 0.03f, -r * 0.18f, side * r * 0.17f + r * 0.02f + r * 0.03f, -r * 0.06f);
                c.drawOval(o, p);
            }
            c.restoreToCount(save);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    // ---- the thief's apology: a star or two after a carry-off the kids asked for --------------------------

    /** MainActivity: grants the bonus minutes (1 or 2, at most 6 a day) and lends the time line to count them. */
    interface SorryListener {
        /** How many of the wanted minutes are given (0 when today's are used up). */
        int grant(int wanted);

        /** The time line for that many stars, counting up from before them. */
        GiftLine line(int granted);
    }

    private SorryListener sorryListener;
    private boolean sorryAfter, sorryLtr, sorryTest;
    private int sorryColour;
    private final Runnable sorryRun = this::sorry;

    void setSorryListener(SorryListener listener) {
        sorryListener = listener;
    }

    /**
     * Now and then (two times in three) the helicopter (or the fishing line) comes back with one or two stars on its hook, sets them on the middle
     * tile and goes, waving; the stars hop twice along the dock (the tiles they land on wobble) and fly into the time
     * line, one after the other, a minute each.
     */
    private void sorry() {
        if (!active || layer.getWidth() == 0 || sorryListener == null) {
            lockedUntil = 0;
            return;
        }
        // None, one or two, at random; none: the thief does not come back at all.
        int wanted = sorryTest ? 1 + random.nextInt(2) : random.nextInt(3);
        int n = wanted == 0 ? 0 : sorryTest ? wanted : sorryListener.grant(wanted);   // ?name=sorry: no real minutes
        sorryTest = false;
        if (n <= 0) {
            lockedUntil = 0;   // no stars: the kids' remote is free now
            return;
        }
        GiftLine line = sorryListener.line(n);
        float s = scale(), r = 78 * s, size = r * 2.6f;
        List<View> on = new ArrayList<>(tiles.get());
        if (on.isEmpty()) {
            line.done();
            return;
        }
        on.sort((a, b) -> Float.compare(a.getX(), b.getX()));
        List<android.graphics.RectF> cards = new ArrayList<>();
        for (View tile : on) {
            android.graphics.RectF rect = tileRect(tile);
            View card = tile.findViewById(R.id.card);
            if (card != null && card != tile) {
                rect.set(rect.left + card.getLeft(), rect.top + card.getTop(), rect.left + card.getRight(), rect.top + card.getBottom());
            }
            cards.add(rect);
        }
        android.graphics.RectF mid = cards.get(cards.size() / 2);
        float cx = mid.centerX(), foot = mid.top + r * 0.1f;   // the stars' feet on the middle tile
        int[] base = new int[2];
        layer.getLocationOnScreen(base);
        float[] at = line.numberCentre();
        float tx = at[0] - base[0], ty = at[1] - base[1];
        boolean sea = backdrop.isSea(), ltr = sorryLtr;
        // the carrier: the helicopter of the carry-off, or a fishing line
        View carrier;
        float lineLen = foot - size * 0.85f;   // from the top edge down to the stars' tops
        if (sea) {
            int bobber = sorryColour;
            carrier = new View(layer.getContext());
            carrier.setBackground(new Figure(40, 1000, (c, p) -> {
                p.setColor(0xFFECEFF1);
                c.drawRect(19, 0, 21, 965, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(4);
                p.setColor(0xFFB0BEC5);
                c.drawArc(new RectF(8, 950, 32, 990), 0, 180, false, p);
                p.setStyle(Paint.Style.FILL);
                p.setColor(bobber);
                c.drawOval(new RectF(10, 880, 30, 910), p);
                p.setColor(0xFFFFFFFF);
                c.drawRect(10, 893, 30, 897, p);
            }));
            carrier.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            layer.addView(carrier, new FrameLayout.LayoutParams(Math.round(40 * s), Math.round(Math.max(lineLen, 100 * s))));
            carrier.setX(cx - 20 * s);
            carrier.setY(-lineLen);
        } else {
            carrier = actor(heliFigure(sorryColour, backdrop.isNightNow()), 240, 300);
            if (ltr) carrier.setScaleX(-1f);   // nose to the right while it flies right
        }
        still.add(carrier);
        float hookX = cx, hookY = foot - size * 0.85f;   // the hook's tip: the stars hang just under it
        float sideIn = ltr ? -320 * s : layer.getWidth() + 80 * s, sideOut = ltr ? layer.getWidth() + 80 * s : -320 * s;
        View[] views = new View[n];
        StarFigure[] figs = new StarFigure[n];
        float[] off = new float[n];
        for (int i = 0; i < n; i++) {
            figs[i] = new StarFigure();
            views[i] = actor(figs[i], size / s, size / s);
            views[i].setPivotX(size / 2);
            views[i].setPivotY(size * 0.85f);
            still.add(views[i]);
            off[i] = n == 2 ? (i == 0 ? -55 : 55) * s : 0;
        }
        float release = 3.0f, end = Math.max(6.6f, release + (n - 1) * 0.5f + 2.2f + 0.6f);
        // the kids' remote stays locked until the stars are in (the carry-off's lock is extended)
        lockedUntil = SystemClock.elapsedRealtime() + Math.round(end * 1000) + 300;
        boolean[] counted = new boolean[n], landedA = new boolean[n], landedB = new boolean[n], landedC = new boolean[n];
        ValueAnimator clock = ValueAnimator.ofFloat(0f, end);
        clock.setInterpolator(new LinearInterpolator());
        clock.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            // the carrier
            float hx, hy;
            if (sea) {
                float len = t < 2.2f ? ease(t / 2.2f) : t < release ? 1f : 1f - ease((t - release) / 1.6f);
                float tug = t >= 2.2f && t < release ? (float) Math.sin((t - 2.2f) / 0.8f * Math.PI * 2) * 10 * s : 0;
                carrier.setY(-lineLen + lineLen * len + tug - 40 * s);
                hx = hookX;
                hy = carrier.getY() + lineLen + 40 * s;
            } else {
                float hover = hookY - 0;
                if (t < 2.2f) {
                    float u = ease(t / 2.2f);
                    hx = sideIn + (hookX - sideIn) * u;
                    hy = 120 * s + (hover - 120 * s) * u;
                } else if (t < 4.4f) {
                    hx = hookX;
                    hy = hover - (t < release ? (float) Math.sin((t - 2.2f) / 0.8f * Math.PI) * 12 * s : 0);
                } else {
                    float u = ease((t - 4.4f) / 2f);
                    hx = hookX + (sideOut - hookX) * u;
                    hy = hover + (120 * s - hover) * u;
                }
                carrier.setX(hx - 120 * s);
                carrier.setY(hy - 290 * s);
                float waving = t >= release && t < 4.4f ? (float) Math.sin((t - release) * 9) * 10 : 0;
                carrier.setRotation((t < 2.2f || t >= 4.4f ? (ltr ? 6 : -6) : 0) + waving);
            }
            // the stars
            for (int i = 0; i < n; i++) {
                View v = views[i];
                float tt = t - release - i * 0.5f, x0 = hx + off[i];
                if (counted[i]) continue;
                if (t < release || tt < 0) {   // on the hook, then waiting on the tile
                    float x = t < release ? x0 : hookX + off[i];
                    float y = t < release ? hy + size * 0.85f : foot;
                    v.setX(x - size / 2);
                    v.setY(y - size * 0.85f);
                    if (t >= release && !landedA[i]) {
                        landedA[i] = true;
                        bump(on, cards, x);
                    }
                    continue;
                }
                float start = hookX + off[i];
                if (tt < 1.4f) {               // two hops to the left along the dock
                    float k = tt / 1.4f, x = start - 260 * s * k;
                    int seg = k < 0.55f ? 0 : 1;
                    float u = seg == 0 ? k / 0.55f : (k - 0.55f) / 0.45f;
                    float y = foot - (seg == 0 ? 170 : 90) * s * (float) Math.sin(u * Math.PI);
                    if (seg == 1 && !landedB[i]) {
                        landedB[i] = true;
                        bump(on, cards, x);
                    }
                    float sq = u < 0.12f || u > 0.9f ? 0.7f : 1f;
                    v.setScaleY(sq);
                    v.setScaleX(1 / (float) Math.sqrt(sq));
                    v.setX(x - size / 2);
                    v.setY(y - size * 0.85f);
                } else if (tt < 2.2f) {        // into the time line
                    if (!landedC[i]) {
                        landedC[i] = true;
                        bump(on, cards, start - 260 * s);
                    }
                    float u = (tt - 1.4f) / 0.8f, e = u * u;
                    float fx = start - 260 * s, fy = foot - size * 0.35f;
                    float mx = (fx + tx) / 2, my = Math.min(fy, ty) - 320 * s;
                    float px = (1 - e) * (1 - e) * fx + 2 * (1 - e) * e * mx + e * e * tx;
                    float py = (1 - e) * (1 - e) * fy + 2 * (1 - e) * e * my + e * e * ty;
                    float k = 1 - e * 0.6f;
                    v.setScaleX(k);
                    v.setScaleY(k);
                    v.setX(px - size / 2);
                    v.setY(py - size * 0.58f);
                    figs[i].flash = u > 0.5f ? u : 0;
                    figs[i].invalidateSelf();
                } else {
                    counted[i] = true;
                    v.setVisibility(View.GONE);
                    line.count();
                    sparkle(tx, ty);
                }
            }
        });
        clock.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                line.done();
                lockedUntil = 0;
            }
        });
        View[] all = new View[n + 1];
        System.arraycopy(views, 0, all, 0, n);
        all[n] = carrier;
        run(clock, Math.round(end * 1000), all);
    }

    /** A star landed at x: the tile there gives under it. */
    private void bump(List<View> on, List<android.graphics.RectF> cards, float x) {
        for (int k = 0; k < cards.size(); k++) {
            if (x > cards.get(k).left - 10 && x < cards.get(k).right + 10) {
                wobble(on.get(k));
                return;
            }
        }
    }

    /** The tile may leave its row and the screen: its parents stop clipping it until put back (unclipped). */
    private final List<android.view.ViewGroup> unclipped = new ArrayList<>();

    private void unclip(View tile) {
        for (android.view.ViewParent p = tile.getParent(); p instanceof android.view.ViewGroup; p = p.getParent()) {
            android.view.ViewGroup g = (android.view.ViewGroup) p;
            if (g.getClipChildren()) {
                g.setClipChildren(false);
                unclipped.add(g);
            }
            if (g == layer.getParent()) break;
        }
    }

    /** The kids' remote is free again once all tiles are back, unless the thief still has stars to bring. */
    private void unlockIfDone() {
        if (carried.isEmpty() && following.isEmpty() && !sorryAfter) lockedUntil = 0;
    }

    private void reclip() {
        unlockIfDone();
        // All back after one the kids asked for: the thief returns with a star or two.
        if (sorryAfter && carried.isEmpty() && following.isEmpty()) {
            lockedUntil = Math.max(lockedUntil, SystemClock.elapsedRealtime() + 2_000L);   // held until sorry() decides
            sorryAfter = false;
            handler.postDelayed(sorryRun, 500);
        }
        for (android.view.ViewGroup g : unclipped) g.setClipChildren(true);
        unclipped.clear();
    }

    private static float ease(float u) {
        u = Math.max(0f, Math.min(1f, u));
        return u * u * (3 - 2 * u);
    }

    // ---- helpers ------------------------------------------------------------------------------------

    /**
     * A flight across the screen from one side to the other (left to right when ltr), through four random points
     * between top and bottom; loopy adds a little loop-the-loop on the way.
     */
    private Path wander(boolean ltr, int top, int bottom, boolean loopy) {
        float s = scale();
        float[] xs = {-140, 420, 900, 1380, 2060};
        float[] ys = new float[xs.length];
        for (int i = 0; i < ys.length; i++) ys[i] = top + random.nextInt(bottom - top);
        Path path = new Path();
        path.moveTo(x(xs[0], ltr) * s, ys[0] * s);
        for (int i = 1; i < xs.length; i++) {
            float mid = (xs[i - 1] + xs[i]) / 2;
            float lift = (random.nextBoolean() ? -1 : 1) * (120 + random.nextInt(160));
            if (loopy && i == 2) {
                // a loop: back over itself and on
                path.cubicTo(x(xs[i] + 120, ltr) * s, (ys[i - 1] - 220) * s, x(mid - 160, ltr) * s, (ys[i] - 220) * s,
                        x(xs[i], ltr) * s, ys[i] * s);
            } else {
                path.cubicTo(x(mid - 120, ltr) * s, (ys[i - 1] + lift) * s, x(mid + 120, ltr) * s, (ys[i] - lift) * s,
                        x(xs[i], ltr) * s, ys[i] * s);
            }
        }
        return path;
    }

    /** x for a flight from the left, mirrored for one from the right. */
    private static float x(float x, boolean ltr) {
        return ltr ? x : 1920 - x;
    }

    private float scale() {
        return layer.getWidth() / W;
    }

    /** A figure, w x h design pixels, added to the layer; positioned by the caller. */
    private View actor(Drawable figure, float w, float h) {
        View v = new View(layer.getContext());
        v.setBackground(figure);
        // A hardware layer: moving, scaling and fading it re-uses the texture instead of redrawing.
        v.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        float s = scale();
        layer.addView(v, new FrameLayout.LayoutParams(Math.round(w * s), Math.round(h * s)));
        v.setX(-1000);
        return v;
    }

    private void place(View v, float x, float y) {
        float s = scale();
        v.setX(x * s);
        v.setY(y * s);
    }

    /** Starts it (with the duration, unless -1) and removes the views when it is over or cancelled. */
    private void run(Animator a, long duration, View... views) {
        if (duration > 0) a.setDuration(duration);
        running.add(a);
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                running.remove(animation);
                for (View v : views) {
                    layer.removeView(v);
                    still.remove(v);
                }
            }
        });
        a.start();
        handler.removeCallbacks(touch);
        handler.postDelayed(touch, 100);
    }

    /** A figure drawn in its own w x h design pixels, scaled to the view's size. */
    private static final class Figure extends Drawable {
        interface Painter {
            void paint(Canvas c, Paint p);
        }

        private final float w, h;
        private final Painter painter;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Figure(float w, float h, Painter painter) {
            this.w = w;
            this.h = h;
            this.painter = painter;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            int save = canvas.save();
            canvas.translate(getBounds().left, getBounds().top);
            canvas.scale(getBounds().width() / w, getBounds().height() / h);
            paint.reset();
            paint.setAntiAlias(true);
            painter.paint(canvas, paint);
            canvas.restoreToCount(save);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
