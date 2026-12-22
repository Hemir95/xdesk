package com.termux.x11;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** The built-in Linux with SSH alone when the phone starts or this app was updated, if the user turned that on. */
public final class LinuxBootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) return;
        if (!BuiltinLinux.get(c).sshBoot()) return;
        try {
            c.startForegroundService(new Intent(c, LinuxService.class).setAction(LinuxService.ACTION_SSH));
            Log.i("XDeskBuiltin", "SSH at " + a);
        } catch (RuntimeException e) {
            Log.w("XDeskBuiltin", "no SSH at " + a, e);
        }
    }
}
