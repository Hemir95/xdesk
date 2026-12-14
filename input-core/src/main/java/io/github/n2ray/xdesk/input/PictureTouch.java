// SPDX-License-Identifier: GPL-3.0-only
package io.github.n2ray.xdesk.input;

/**
 * Desktop gestures in picture-local pixels. Zoom is opt-in for surfaces that render the transform.
 * <ul>
 * <li>a tap clicks with the left button where it landed (a second tap within the double-tap time repeats there, so
 * the target sees the double click);</li>
 * <li>one finger dragging scrolls what is under it, with momentum after the lift;</li>
 * <li>a long press that lifts where it started is the right click, a long press that moves drags with the left
 * button (INPUT.md §3.2);</li>
 * <li>a two-finger tap is the right click, two fingers moving scroll, a pinch zooms and a zoomed picture pans.</li>
 * </ul>
 * Positions are fractions of the picture, so the sink scales them to its own pixels (the target's display mode, its
 * letterboxing and HiDPI) and nothing here changes when the video does. What a position, a button and wheel steps
 * become on the wire is the sink's own — that is the target's edge, not this class's.
 */
public final class PictureTouch implements ViewportGestures.Target {
    /** Where the gestures go: an absolute pointer and a wheel, the only things such a target understands. */
    public interface Sink {
        /** The pointer at this place of the picture: 0 to 1 across and down. */
        void position(float x, float y);
        /** X numbered, see Input.LEFT. */
        void button(int button, boolean down);
        /** Wheel steps, dy > 0 the wheel turning down; fractions add up at the sink. */
        void scroll(float dy, float dx);
        default void transformed(float scale, float left, float top) { }
        default boolean canCycle() { return false; }
        default void cycle(int step) { }
        default void finishCycle(boolean cancel) { }
    }

    private final Tuning tuning;
    private final Sink sink;
    private final ViewportGestures gestures;
    private final boolean scalable;
    private float scale = 1, left, top;
    private int pen = -1;
    private int width = 1, height = 1;

    public PictureTouch(Tuning tuning, Scheduler clock, Sink sink) {
        this(tuning, clock, sink, false);
    }

    public PictureTouch(Tuning tuning, Scheduler clock, Sink sink, boolean scalable) {
        this.scalable = scalable;
        this.tuning = tuning;
        this.sink = sink;
        gestures = new ViewportGestures(clock, this, tuning.density, tuning.slopDp * tuning.density,
                tuning.longPressMs, tuning.doubleTapMs);
    }

    /** The picture's size in pixels: positions come in as pixels of it and go out as fractions. */
    public void bounds(int width, int height) {
        if (width != this.width || height != this.height) reset();
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
    }

    public void onTouch(Touches e) {
        if (e.action == Touches.CANCEL || e.count == 0) {
            cancel();
            return;
        }
        if (e.action == Touches.DOWN && (e.tool == Touches.TOOL_STYLUS || e.tool == Touches.TOOL_ERASER)) {
            cancel();
            pen = e.id[0];
            touch(Touches.DOWN, e.x[0], e.y[0]);
            return;
        }
        if (pen >= 0) {
            for (int i = 0; i < e.count; i++) {
                if (e.id[i] != pen) continue;
                position(e.x[i], e.y[i]);
                if (e.action == Touches.UP || (e.action == Touches.POINTER_UP && e.index == i)) cancel();
                return;
            }
            cancel();
            return;
        }
        gestures.onTouch(e);
        if (e.action == Touches.UP && scale < 1.02f && scale != 1) apply(1, 0, 0);
    }

    /** The gesture is over, whatever it held is let go (INPUT.md §2 cancel). */
    public void cancel() {
        if (pen >= 0) sink.button(Input.LEFT, false);
        pen = -1;
        gestures.cancel();
    }

    // --- ViewportGestures.Target ---

    public float zoom() { return scale; }
    public float fractionX(float x) { return fraction((x - left) / scale, width); }
    public float fractionY(float y) { return fraction((y - top) / scale, height); }

    public void reset() {
        cancel();
        if (scale != 1) apply(1, 0, 0);
    }

    public void transform(float ratio, float fromX, float fromY, float toX, float toY) {
        if (!scalable) return;
        float next = Math.max(1, Math.min(2.5f, scale * ratio));
        apply(next, toX - (fromX - left) * next / scale, toY - (fromY - top) * next / scale);
    }

    private void apply(float next, float x, float y) {
        scale = next;
        left = Math.max(width * (1 - scale), Math.min(0, x));
        top = Math.max(height * (1 - scale), Math.min(0, y));
        sink.transformed(scale, left, top);
    }

    public void touch(int action, float x, float y) {
        position(x, y);
        if (action == Touches.DOWN) sink.button(Input.LEFT, true);
        else if (action == Touches.UP || action == Touches.CANCEL) sink.button(Input.LEFT, false);
    }

    public boolean beginScroll(float x, float y) {
        position(x, y);
        return true;
    }

    /** Finger travel in pixels to wheel steps, the content following the finger when natural (§3.1). */
    public void scroll(float dx, float dy) {
        float sign = tuning.naturalScroll ? -1 : 1, step = tuning.scrollStepDp * tuning.density * scale;
        sink.scroll(sign * dy / step, sign * dx / step);
    }

    public void endScroll() { }

    public boolean desktopActions() {
        return true;
    }

    public boolean canCycle() {
        return sink.canCycle();
    }

    public void context(float x, float y) {
        position(x, y);
        sink.button(Input.RIGHT, true);
        sink.button(Input.RIGHT, false);
    }

    public void cycle(int step) { sink.cycle(step); }

    public void finishCycle(boolean cancel) { sink.finishCycle(cancel); }

    private void position(float x, float y) {
        sink.position(fractionX(x), fractionY(y));
    }

    private static float fraction(float v, int size) {
        return Math.max(0, Math.min(1, v / Math.max(1, size - 1)));
    }
}
