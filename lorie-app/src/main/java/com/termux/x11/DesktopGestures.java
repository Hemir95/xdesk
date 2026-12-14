// SPDX-License-Identifier: GPL-3.0-only
package com.termux.x11;

import android.view.MotionEvent;
import android.view.SurfaceView;
import android.view.View;
import io.github.n2ray.xdesk.input.Input;
import io.github.n2ray.xdesk.input.PictureTouch;
import io.github.n2ray.xdesk.input.Touches;
import io.github.n2ray.xdesk.input.Tuning;

/** One gesture stream per screen. Its releases always go to the sink that received the press. */
abstract class DesktopGestures implements PictureTouch.Sink {
    final InputSink target;
    final PictureTouch picture;
    final Tuning tuning;
    private final Touches sample = new Touches();
    private boolean alt;

    DesktopGestures(View host, InputSink target) {
        this.target = target;
        tuning = MotionTouches.tuning(host);
        picture = new PictureTouch(tuning, MotionTouches.scheduler(host), this, true);
    }

    static SurfaceView surface(InputSink target) {
        if (target instanceof DesktopInput || target instanceof WindowScopedInput) return DesktopInput.view();
        if (target instanceof MacInput) return ((MacInput) target).picture();
        if (target instanceof ScreenShareInput) return ((ScreenShareInput) target).picture();
        return null;
    }

    void dispatch(MotionEvent event, float scale, float x, float y) {
        int n = event.getActionMasked() == MotionEvent.ACTION_MOVE ? event.getHistorySize() : 0;
        for (int h = 0; h <= n; h++) {
            MotionTouches.fill(sample, event, h == n ? -1 : h);
            for (int i = 0; i < sample.count; i++) {
                sample.x[i] = sample.x[i] * scale + x;
                sample.y[i] = sample.y[i] * scale + y;
            }
            picture.onTouch(sample);
        }
    }

    @Override public void position(float x, float y) {
        if (target instanceof MacInput) ((MacInput) target).client().pointerTo(x, y);
        else target.warpTo(x, y);
    }

    @Override public void button(int button, boolean down) { target.button(button, down); }

    @Override public void scroll(float dy, float dx) {
        // X uses 120 units per detent. DesktopInput sends 60 per step.
        float factor = target instanceof DesktopInput || target instanceof WindowScopedInput ? 2 : 1;
        target.scrollFine(dy * factor, dx * factor, Input.WHEEL);
    }

    @Override public boolean canCycle() { return target instanceof DesktopInput; }

    @Override public void cycle(int step) {
        if (!alt) target.key(56, true);
        alt = true;
        if (step < 0) target.key(42, true);
        target.tapKey(15);
        if (step < 0) target.key(42, false);
    }

    @Override public void finishCycle(boolean cancel) {
        if (!alt) return;
        if (cancel) target.tapKey(1);
        target.key(56, false);
        alt = false;
    }

    /** Android has already inverted the child's transform. Restore viewport coordinates once per batch. */
    static final class External extends DesktopGestures implements View.OnTouchListener,
            View.OnLayoutChangeListener, View.OnAttachStateChangeListener {
        final SurfaceView view;

        External(SurfaceView view, InputSink target) {
            super(view, target);
            this.view = view;
            view.setOnTouchListener(this);
            view.addOnLayoutChangeListener(this);
            view.addOnAttachStateChangeListener(this);
        }

        @Override public boolean onTouch(View v, MotionEvent e) {
            if (e.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER || view != surface(target)) return false;
            picture.bounds(v.getWidth(), v.getHeight());
            dispatch(e, v.getScaleX(), v.getTranslationX(), v.getTranslationY());
            return true;
        }

        @Override public void transformed(float scale, float x, float y) {
            view.setPivotX(0);
            view.setPivotY(0);
            view.setScaleX(scale);
            view.setScaleY(scale);
            view.setTranslationX(x);
            view.setTranslationY(y);
            if (target instanceof MacInput) ((MacInput) target).refreshCursor();
            if (target instanceof ScreenShareInput) ((ScreenShareInput) target).refreshCursor();
        }

        @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
            if (l != ol || t != ot || r != or || b != ob) picture.reset();
        }

        @Override public void onViewAttachedToWindow(View v) { }
        @Override public void onViewDetachedFromWindow(View v) { picture.reset(); }

        void close() {
            picture.reset();
            view.setOnTouchListener(null);
            view.removeOnLayoutChangeListener(this);
            view.removeOnAttachStateChangeListener(this);
        }
    }
}
