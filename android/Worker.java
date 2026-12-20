// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nigibasa.rimesync;

import android.app.*;
import android.app.job.*;
import android.content.*;
import android.net.*;
import java.io.*;
import java.net.*;
import java.util.*;

public final class Worker extends JobService {
    static final int PERIODIC = 4121, CONNECTED = 4122;
    static final String WAIT = "等待连接可信的家庭 Wi-Fi";
    private static final Object LOCK = new Object();
    private final Map<Integer,Thread> jobs = new HashMap<>();

    static SharedPreferences prefs(Context app) { return app.getSharedPreferences("sync",MODE_PRIVATE); }
    static boolean ready(Context c) {
        SharedPreferences p = prefs(c);
        return p.contains("pair") && p.contains("uri") && p.contains("owner");
    }
    static boolean active(Context c) { return ready(c) && prefs(c).getBoolean("active",false); }

    static boolean schedule(Context c, boolean periodic) {
        if (!active(c)) return false;
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        JobInfo.Builder b = new JobInfo.Builder(periodic ? PERIODIC : CONNECTED,new ComponentName(c,Worker.class))
                .setRequiredNetwork(HomeWifi.WIFI);
        if (periodic) b.setPeriodic(900000L).setPersisted(true);
        else b.setMinimumLatency(1200L);
        return jobs.schedule(b.build()) == JobScheduler.RESULT_SUCCESS;
    }

    @Override public boolean onStartJob(JobParameters params) {
        if (!active(this)) return false;
        HomeWifi.ensure(this);
        Thread thread = new Thread(() -> {
            try { sync(this,params.getNetwork(),false,params.getJobId()==CONNECTED); }
            finally {
                Thread finished = Thread.currentThread();
                getMainExecutor().execute(() -> {
                    if (jobs.remove(params.getJobId(),finished)) jobFinished(params,false);
                });
            }
        },"SnapshotExchange");
        jobs.put(params.getJobId(),thread);
        thread.start();
        return true;
    }
    @Override public boolean onStopJob(JobParameters params) {
        Thread thread = jobs.remove(params.getJobId());
        if (thread != null) thread.interrupt();
        return active(this);
    }

    private static boolean eligible(ConnectivityManager cm, Network n, String ip) throws Exception {
        NetworkCapabilities caps = cm.getNetworkCapabilities(n);
        LinkProperties props = cm.getLinkProperties(n);
        if (caps == null || props == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return false;
        InetAddress nas = InetAddress.getByName(ip);
        for (LinkAddress addr : props.getLinkAddresses()) {
            if (!(addr.getAddress() instanceof Inet4Address) || addr.getPrefixLength() < 8) continue;
            byte[] local = addr.getAddress().getAddress(), target = nas.getAddress();
            boolean match = true;
            for (int bit = 0; bit < addr.getPrefixLength(); bit++) {
                if (((local[bit/8] ^ target[bit/8]) & (128 >> (bit%8))) != 0) {
                    match = false;
                    break;
                }
            }
            if (match) return true;
        }
        return false;
    }

    private static void current(Context c, String pair, String folder, String owner, boolean manual)
            throws InterruptedException {
        SharedPreferences p = prefs(c);
        if (Thread.interrupted() || (!manual && !active(c)) || !pair.equals(p.getString("pair",""))
                || !folder.equals(p.getString("uri","")) || !owner.equals(p.getString("owner","")))
            throw new InterruptedException();
    }

    static String sync(Context c, Network requested, boolean manual, boolean reconnected) {
        synchronized (LOCK) {
            if (!ready(c) || (!manual && !active(c))) return "同步未启用";
            SharedPreferences p = prefs(c);
            String pair = p.getString("pair",""), folder = p.getString("uri",""), owner = p.getString("owner","");
            String stage = "配对校验";
            String result;
            try {
                Pairing config = Pairing.load(c);
                ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
                Network wifi = requested;
                if (wifi == null) {
                    for (Network n : cm.getAllNetworks()) {
                        if (eligible(cm,n,config.host)) { wifi = n; break; }
                    }
                }
                if (wifi == null || !eligible(cm,wifi,config.host)) return record(c,WAIT);
                Transport channel = config.transport(wifi);
                stage = "连接家庭 NAS";
                byte[] remote;
                try { remote = channel.request(null); }
                catch (Transport.Rejected rejected) { return record(c,"配对认证失败，请确认配对文件仍有效"); }
                catch (Transport.InvalidSnapshot invalid) { return record(c,"校验远端快照失败"); }
                catch (IOException unavailable) {
                    // Unknown networks may reuse the same subnet. No alert until the NAS was authenticated.
                    return record(c,manual ? "连接未验证，请检查 Wi-Fi、NAS 与配对文件" : WAIT);
                }
                current(c,pair,folder,owner,manual);
                stage = "读取手机快照";
                Snapshots files = new Snapshots(c,Uri.parse(folder));
                byte[] local = files.stable(owner);
                if (remote != null) {
                    stage = "保存电脑快照";
                    current(c,pair,folder,owner,manual);
                    files.save(owner,remote);
                }
                if (files.keyboard.equals(Snapshots.TRIME) && (manual ||
                        (reconnected && c.getSystemService(KeyguardManager.class).isKeyguardLocked()))) {
                    stage = "等待同文合并";
                    current(c,pair,folder,owner,manual);
                    c.sendBroadcast(new Intent(files.keyboard + ".MERGE")
                            .setClassName(files.keyboard,"com.osfans.trime.worker.MergeRequest"));
                    Thread.sleep(1700);
                    local = files.stable(owner);
                }
                stage = "上传手机快照";
                current(c,pair,folder,owner,manual);
                channel.request(local);
                current(c,pair,folder,owner,manual);
                p.edit().putLong("ok",System.currentTimeMillis()).apply();
                result = remote == null ? "同步成功 · 等待电脑首次上传" : "同步成功 · 已交换两端快照";
            } catch (InterruptedException stopped) { return "本次任务已停止"; }
            catch (Exception failed) { result = stage + "失败"; }
            return record(c,result);
        }
    }

    static String record(Context c, String result) {
        if (ready(c)) {
            prefs(c).edit().putString("status",result).apply();
            FailureAlerts.report(c,result);
        }
        return result;
    }
}
