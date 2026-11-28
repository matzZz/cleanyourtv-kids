package com.gathin.tvhome;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/**
 * clock_pill: the icons before the time in a row, each in its own colour (the green VPN lock, the headphones in the
 * text colour). The pill's drawableTint would paint them all one colour, so this ignores the tint it is given.
 */
final class ClockIcons extends Drawable {
    private final Drawable[] icons;
    private final ColorStateList[] colors;
    private final int size;
    private final int gap;

    ClockIcons(Drawable[] icons, ColorStateList[] colors, int size, int gap) {
        this.icons = icons;
        this.colors = colors;
        this.size = size;
        this.gap = gap;
        for (Drawable d : icons) d.mutate();
        onStateChange(new int[0]);
    }

    @Override
    public int getIntrinsicWidth() {
        return icons.length * size + (icons.length - 1) * gap;
    }

    @Override
    public int getIntrinsicHeight() {
        return size;
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        int x = b.left;
        for (Drawable d : icons) {
            d.setBounds(x, b.top, x + size, b.top + size);
            d.draw(canvas);
            x += size + gap;
        }
    }

    @Override
    public boolean isStateful() {
        return true;
    }

    @Override
    protected boolean onStateChange(int[] state) {
        for (int i = 0; i < icons.length; i++) icons[i].setTint(colors[i].getColorForState(state, colors[i].getDefaultColor()));
        invalidateSelf();
        return true;
    }

    @Override
    public void setTintList(ColorStateList tint) {
        // each icon keeps its own colour
    }

    @Override
    public void setAlpha(int alpha) {
        for (Drawable d : icons) d.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        for (Drawable d : icons) d.setColorFilter(filter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
