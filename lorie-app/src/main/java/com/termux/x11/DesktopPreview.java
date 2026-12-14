// SPDX-License-Identifier: GPL-3.0-only
package com.termux.x11;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/** A phone-local view of the selected desktop. Never capture the display, overlays, or other apps. */
final class DesktopPreview extends View {
    private static final ExecutorService copies = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Supplier<InputSink> selected;
    private final Runnable tick = this::capture;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect fit = new Rect();
    private DesktopGestures gestures;
    private SurfaceView source;
    private Bitmap frame, spare;
    private int generation, width, height, misses;
    private boolean visible, resumed, pending;
    private float left, top;

    DesktopPreview(Context context, Supplier<InputSink> selected) {
        super(context);
        this.selected = selected;
        setBackgroundColor(0xff000000);
        setVisibility(GONE);
    }

    void bind(InputSink target, boolean natural, float speed) {
        if (gestures != null && target != gestures.target) {
            clear();
            gestures = null;
        }
        if (target == null) return;
        if (gestures == null) {
            gestures = new DesktopGestures(this, target) {
                @Override public void transformed(float scale, float x, float y) {
                    left = x;
                    top = y;
                    invalidate();
                }
            };
        }
        gestures.tuning.naturalScroll = natural;
        gestures.tuning.setScrollSpeed(speed);
        schedule(0);
    }

    void resume(boolean on) {
        resumed = on;
        if (on) schedule(0);
        else clear();
    }

    @Override public void onVisibilityAggregated(boolean on) {
        super.onVisibilityAggregated(on);
        visible = on;
        if (on) schedule(0);
        else clear();
    }

    @Override protected void onDetachedFromWindow() {
        visible = false;
        clear();
        super.onDetachedFromWindow();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        clear();
        schedule(0);
    }

    private void clear() {
        generation++;
        misses = 0;
        ui.removeCallbacks(tick);
        if (gestures != null) gestures.picture.reset();
        source = null;
        frame = spare = null;
        fit.setEmpty();
        invalidate();
    }

    private boolean active() {
        return visible && resumed && gestures != null && getWidth() > 0 && getHeight() > 0;
    }

    private void schedule(long delay) {
        ui.removeCallbacks(tick);
        if (active() && !pending) ui.postDelayed(tick, delay);
    }

    private SurfaceView current() {
        return selected.get() == gestures.target ? DesktopGestures.surface(gestures.target) : null;
    }

    private void capture() {
        if (!active() || pending) return;
        SurfaceView view = current();
        if (view == null || !view.isShown() || !view.getHolder().getSurface().isValid()
                || view.getWidth() < 2 || view.getHeight() < 2) {
            if (source != null) clear();
            schedule(200);
            return;
        }
        if (source != view || width != view.getWidth() || height != view.getHeight()) {
            clear();
            source = view;
            width = view.getWidth();
            height = view.getHeight();
            float ratio = Math.min((float) getWidth() / width, (float) getHeight() / height);
            int w = Math.round(width * ratio), h = Math.round(height * ratio);
            int x = (getWidth() - w) / 2, y = (getHeight() - h) / 2;
            fit.set(x, y, x + w, y + h);
            gestures.picture.bounds(w, h);
        }
        if (spare == null) {
            float ratio = Math.min(1f, 1920f / Math.max(width, height));
            spare = Bitmap.createBitmap(Math.max(1, Math.round(width * ratio)),
                    Math.max(1, Math.round(height * ratio)), Bitmap.Config.ARGB_8888);
        }
        Bitmap next = spare;
        int token = generation;
        pending = true;
        copies.execute(() -> {
            try {
                PixelCopy.request(view, next, result -> complete(token, next, result), ui);
            } catch (IllegalArgumentException invalidSurface) {
                ui.post(() -> complete(token, next, PixelCopy.ERROR_SOURCE_INVALID));
            }
        });
    }

    private void complete(int token, Bitmap next, int result) {
        pending = false;
        if (token != generation || !active()) {
            schedule(0);
            return;
        }
        if (source != current() || !source.isShown()
                || source.getWidth() != width || source.getHeight() != height) {
            clear();
            schedule(150);
            return;
        }
        // A dropped frame must not release a drag. Bound the time we allow input on a stale picture.
        if (result != PixelCopy.SUCCESS) {
            if (++misses >= 3) clear();
            schedule(80);
            return;
        }
        misses = 0;
        spare = frame;
        frame = next;
        invalidate();
        schedule(33);
    }

    @Override protected void onDraw(Canvas canvas) {
        if (frame == null) return;
        canvas.save();
        canvas.clipRect(fit);
        canvas.translate(fit.left + left, fit.top + top);
        float zoom = gestures.picture.zoom();
        canvas.scale(zoom * fit.width() / frame.getWidth(), zoom * fit.height() / frame.getHeight());
        canvas.drawBitmap(frame, 0, 0, paint);
        canvas.restore();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (frame == null) return false;
        if (source != current() || !source.isShown() || !source.getHolder().getSurface().isValid()) {
            clear();
            schedule(150);
            return false;
        }
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                && !fit.contains((int) event.getX(), (int) event.getY())) return false;
        gestures.dispatch(event, 1, -fit.left, -fit.top);
        return true;
    }
}
