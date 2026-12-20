// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nigibasa.rimesync;

import android.app.PendingIntent;
import android.app.job.JobScheduler;
import android.content.*;
import android.net.*;

public final class HomeWifi extends BroadcastReceiver {
    private static final String ACTION = "io.github.nigibasa.rimesync.WIFI";
    static final NetworkRequest WIFI = new NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build();
    private static ConnectivityManager.NetworkCallback listener;
    private static PendingIntent next(Context c) {
        Intent i = new Intent(c,HomeWifi.class).setAction(ACTION);
        return PendingIntent.getBroadcast(c,4123,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    private static void arm(Context c) {
        if (!Worker.active(c)) return;
        try { c.getSystemService(ConnectivityManager.class).registerNetworkCallback(WIFI,next(c)); }
        catch (RuntimeException ignored) { /* Periodic job remains scheduled. */ }
    }
    static synchronized void ensure(Context context) {
        if (listener != null || !Worker.active(context)) return;
        Context c = context.getApplicationContext();
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        listener = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) {
                try { Worker.schedule(c,false); } catch (RuntimeException ignored) { }
            }
            @Override public void onLost(Network n) { arm(c); }
        };
        try { cm.registerNetworkCallback(WIFI,listener); }
        catch (RuntimeException ignored) { listener = null; }
        arm(c);
    }
    static synchronized void stop(Context c) {
        Worker.prefs(c).edit().putBoolean("active",false).apply();
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        jobs.cancel(Worker.PERIODIC);
        jobs.cancel(Worker.CONNECTED);
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        try { if (listener != null) cm.unregisterNetworkCallback(listener); } catch (RuntimeException ignored) { }
        listener = null;
        try { cm.unregisterNetworkCallback(next(c)); } catch (RuntimeException ignored) { }
    }
    @Override public void onReceive(Context c, Intent i) {
        if (!Worker.active(c)) return;
        try {
            if (!ACTION.equals(i.getAction())) Worker.schedule(c,true);
            ensure(c);
            Worker.schedule(c,false);
        } catch (RuntimeException ignored) { }
    }
}
