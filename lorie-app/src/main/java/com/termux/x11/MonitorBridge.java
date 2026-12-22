package com.termux.x11;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowManager;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.lsposed.hiddenapibypass.HiddenApiBypass;

/**
 * A wired monitor that Android only lets mirror the phone (Android 17, and HyperOS 4 holds it there): no activity may
 * start on it ("a display that cannot host tasks"), but overlay windows may. So XDesk makes a display of its own through
 * the injector, as for the car and the wireless display (AppDisplay), and shows it in a full screen overlay on the
 * monitor. For the rest of XDesk that display is the external one (TargetDisplay), and the monitor itself is ignored.
 *
 * It uses the wireless display's injector session, which outlives app sessions, so it steps aside while a wireless
 * display is active. Main thread, except where noted; calls into the injector that may block run on one worker.
 */
final class MonitorBridge {
    interface Listener {
        /** The display is there and is XDesk's external display from now on. */
        void onBridgeDisplay(int id);
    }

    private static final String TAG = "XDeskBridge";
    /** Display.TYPE_EXTERNAL and TYPE_WIFI (Miracast), hidden. */
    private static final int TYPE_EXTERNAL = 2, TYPE_WIFI = 3;
    private static final int ANDROID_17 = 37;
    private static final long INJECTOR_MS = 15000, RETRY_MS = 1500;

    private static MonitorBridge instance;
    /** Read from any thread. */
    private static volatile int displayId = Display.INVALID_DISPLAY, panelId = Display.INVALID_DISPLAY;

    private final Context context;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "xdesk-bridge"));
    private Listener listener;
    private boolean enabled;

    /** Counts starts and stops: what was begun for an earlier one is dropped when it answers. */
    private int generation;
    private ServiceConnection connection;
    private boolean viaShizuku;
    private IInjector injector;
    private WindowManager windows;
    private SurfaceView view;
    private int width, height, dpi;
    private float refresh;
    private final Runnable retry = this::check;
    private final Runnable timeout = () -> {
        Log.w(TAG, "the injector did not answer");
        stop();
    };

    static MonitorBridge get(Context c) {
        if (instance == null) instance = new MonitorBridge(c.getApplicationContext());
        return instance;
    }

    private MonitorBridge(Context c) {
        context = c;
    }

    /** The display shown on the monitor, or INVALID_DISPLAY. */
    static int displayId() {
        return displayId;
    }

    static boolean isBridge(Display d) {
        return d != null && d.getDisplayId() == displayId;
    }

    /** The monitor behind the bridge's display, d itself for any other: what its size and identity are read from. */
    static Display panelOf(Context c, Display d) {
        if (!isBridge(d)) return d;
        Display panel = c.getSystemService(DisplayManager.class).getDisplay(panelId);
        return panel != null ? panel : d;
    }

    /** A wired or Miracast monitor on which the system lets no activity start. */
    static boolean needed(Display d) {
        if (Build.VERSION.SDK_INT < ANDROID_17 || d == null || d.getDisplayId() == Display.DEFAULT_DISPLAY) return false;
        try {
            int type = (Integer) HiddenApiBypass.invoke(Display.class, d, "getType");
            if (type != TYPE_EXTERNAL && type != TYPE_WIFI) return false;
        } catch (Throwable e) {
            return false;
        }
        try {
            return !(Boolean) HiddenApiBypass.invoke(Display.class, d, "canHostTasks");
        } catch (Throwable e) {
            // Not told: a display of our own works on either kind of monitor
            return true;
        }
    }

    /** From now on monitors that need it are bridged. Null when the window goes: the display stays with its contents. */
    void setListener(Listener l) {
        listener = l;
        if (l == null) return;
        enabled = true;
        check();
    }

    /** Start for a monitor that needs it, if it can now. Called whenever something it waits for may have come. */
    void check() {
        ui.removeCallbacks(retry);
        if (!enabled || connection != null || WirelessDisplay.get(context).isActive()) return;
        for (Display d : context.getSystemService(DisplayManager.class).getDisplays()) {
            if (!needed(d)) continue;
            start(d);
            return;
        }
    }

    void wirelessChanged() {
        if (WirelessDisplay.get(context).isActive()) stop();
        else check();
    }

    void panelRemoved(int id) {
        if (id == panelId) stop();
    }

    /** Another resolution: made again in the new size. */
    void panelChanged(Display d) {
        if (d == null) return;
        if (d.getDisplayId() != panelId) {
            if (needed(d)) check();
            return;
        }
        Point p = new Point();
        d.getRealSize(p);
        if (p.x == width && p.y == height) return;
        Log.i(TAG, "monitor now " + p.x + "x" + p.y);
        stop();
        ui.postDelayed(retry, RETRY_MS);
    }

    /** XDesk ends: nothing is bridged until a window of it comes back. */
    void end() {
        enabled = false;
        stop();
    }

    private void start(Display panel) {
        if (!Settings.canDrawOverlays(context)) {
            Log.i(TAG, "waiting for the overlay permission");
            return;
        }
        final int gen = ++generation;
        ServiceConnection c = new ServiceConnection() {
            @Override public void onServiceConnected(ComponentName name, IBinder binder) {
                IInjector i = binder != null && binder.pingBinder() ? IInjector.Stub.asInterface(binder) : null;
                if (gen == generation && i != null) connected(i, gen);
                // Too late. Through Shizuku a newer start has this same injector: it is not ours to end then
                else if (i != null && (connection == null || !viaShizuku)) worker.execute(() -> shutdown(i));
            }
            @Override public void onServiceDisconnected(ComponentName name) {
                lost(gen);
            }
        };
        Boolean shizuku = AppSession.get(context).openWirelessInjector(c);
        if (shizuku == null) {
            Log.i(TAG, "waiting for the injector");
            return;
        }
        Point p = new Point();
        panel.getRealSize(p);
        DisplayMetrics m = new DisplayMetrics();
        panel.getRealMetrics(m);
        width = p.x;
        height = p.y;
        dpi = m.densityDpi;
        refresh = panel.getRefreshRate();
        panelId = panel.getDisplayId();
        viaShizuku = shizuku;
        connection = c;
        Log.i(TAG, "monitor " + panelId + " cannot host apps, bridging " + width + "x" + height + " " + dpi + " dpi " + refresh + " Hz");
        ui.postDelayed(timeout, INJECTOR_MS);
    }

    private void connected(IInjector i, int gen) {
        ui.removeCallbacks(timeout);
        injector = i;
        try {
            i.asBinder().linkToDeath(() -> ui.post(() -> lost(gen)), 0);
        } catch (RemoteException e) {
            lost(gen);
            return;
        }
        Display panel = context.getSystemService(DisplayManager.class).getDisplay(panelId);
        if (panel == null || !showWindow(panel, gen)) stop();
    }

    /** The window on the monitor. Its surface makes the display. */
    private boolean showWindow(Display panel, int gen) {
        Context dc = context.createDisplayContext(panel);
        WindowManager wm = dc.getSystemService(WindowManager.class);
        SurfaceView v = new SurfaceView(dc);
        v.getHolder().setFixedSize(width, height);
        v.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override public void surfaceCreated(SurfaceHolder h) {
                if (gen == generation) surface(h.getSurface(), gen);
            }
            @Override public void surfaceChanged(SurfaceHolder h, int format, int w, int hh) { }
            @Override public void surfaceDestroyed(SurfaceHolder h) {
                // Detached before this returns: the surface is released after
                IInjector i = injector;
                int id = displayId;
                if (gen != generation || i == null || id == Display.INVALID_DISPLAY) return;
                try {
                    i.setVirtualDisplaySurface(id, null);
                } catch (RemoteException | RuntimeException e) {
                    Log.w(TAG, "surface not detached", e);
                }
            }
        });
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Touchable, as in ExternalCover: one that lets touches through is held at 0.8 opacity. The screen is kept
            // on: a phone that sleeps with the monitor connected may not get its display output back
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT);
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        p.setFitInsetsTypes(0);
        p.setTitle("XDesk monitor");
        try {
            wm.addView(v, p);
        } catch (RuntimeException e) {
            Log.w(TAG, "no window on the monitor", e);
            return false;
        }
        windows = wm;
        view = v;
        return true;
    }

    private void surface(final Surface s, final int gen) {
        final IInjector i = injector;
        final int had = displayId;
        final int w = width, h = height, density = dpi;
        final float hz = refresh;
        worker.execute(() -> {
            try {
                if (had != Display.INVALID_DISPLAY) {
                    i.setVirtualDisplaySurface(had, s);
                    return;
                }
                // Linked to XDesk: if it dies, the display ends with it. No input is taken in this session
                i.attach(WirelessDisplay.NO_EVENTS, context.getPackageName());
                i.setEnabled(false);
                final int id = i.createVirtualDisplay("XDesk monitor", w, h, density, s, hz);
                ui.post(() -> made(id, gen));
            } catch (RemoteException | RuntimeException e) {
                Log.w(TAG, "no display for the monitor", e);
                ui.post(() -> {
                    if (gen == generation) stop();
                });
            }
        });
    }

    private void made(int id, int gen) {
        // Stopped meanwhile: its injector was shut down, and the display with it
        if (gen != generation) return;
        displayId = id;
        Log.i(TAG, "display " + id + " on monitor " + panelId);
        if (listener != null) listener.onBridgeDisplay(id);
    }

    private void lost(int gen) {
        if (gen != generation) return;
        Log.w(TAG, "injector lost");
        stop();
        ui.postDelayed(retry, RETRY_MS);
    }

    private void stop() {
        ui.removeCallbacks(timeout);
        ui.removeCallbacks(retry);
        if (connection == null) return;
        generation++;
        final IInjector i = injector;
        final ServiceConnection c = connection;
        final boolean shizuku = viaShizuku;
        injector = null;
        connection = null;
        displayId = panelId = Display.INVALID_DISPLAY;
        if (view != null) {
            try {
                windows.removeViewImmediate(view);
            } catch (RuntimeException e) {
                Log.w(TAG, "window already gone", e);
            }
            view = null;
            windows = null;
        }
        worker.execute(() -> {
            if (i != null) shutdown(i);
            // Shizuku's process is this session's alone, and does not always end by itself
            if (i != null && shizuku) destroy(i);
            ui.post(() -> {
                // The connection is Shizuku's only one of its kind: not from under a new start
                if (connection == null) AppSession.get(context).closeWirelessInjector(c, shizuku);
            });
        });
    }

    private static void destroy(IInjector i) {
        try {
            i.destroy();
        } catch (RemoteException | RuntimeException ignored) { }
    }

    private static void shutdown(IInjector i) {
        try {
            i.shutdown();
        } catch (RemoteException | RuntimeException ignored) { }
    }
}
