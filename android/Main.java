// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nigibasa.rimesync;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.text.DateFormat;

public final class Main extends Activity {
    private static final int PAIR=20, FOLDER=21;
    private static final int INK=0xff152d3b, GRAY=0xff506777, TEAL=0xff036b67;
    private SharedPreferences prefs;
    private LinearLayout body;
    private TextView status;
    private Button pair, grant, start, now, notify, forget;
    private int px(int dp) { return Math.round(dp*getResources().getDisplayMetrics().density); }

    private TextView text(String s, int size, int color, boolean bold) {
        TextView v=new TextView(this);
        v.setText(s);
        v.setTextSize(size);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setPadding(0,px(8),0,px(6));
        v.setLineSpacing(px(3),1);
        body.addView(v);
        return v;
    }
    private Button action(String label, boolean primary, View.OnClickListener listener) {
        Button b=new Button(this);
        b.setText(label);
        b.setTextSize(16);
        b.setTextColor(primary?0xffffffff:TEAL);
        b.setAllCaps(false);
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(primary?TEAL:0xffffffff);
        bg.setCornerRadius(px(14));
        b.setBackground(bg);
        b.setMinHeight(px(50));
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(0,px(9),0,px(2));
        body.addView(b,lp);
        return b;
    }
    private void message(String msg) { Toast.makeText(this,msg,Toast.LENGTH_LONG).show(); }
    private void visible(View v,boolean value) { v.setVisibility(value?View.VISIBLE:View.GONE); }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs=Worker.prefs(this);
        ScrollView page=new ScrollView(this);
        page.setBackgroundColor(0xfff1f6f6);
        page.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(0,insets.getSystemWindowInsetTop(),0,insets.getSystemWindowInsetBottom());
            return insets;
        });
        body=new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(px(22),px(22),px(22),px(32));
        page.addView(body);
        setContentView(page);
        text("万象 Lite   /   家庭 Wi-Fi",14,TEAL,true);
        text("词库同步",29,INK,true);
        status=text("",16,INK,false);
        text("先在同文·万象九键中输入并选中几个词，再打开「配置」手动同步一次。后台传输只需要授权同文的 rime/sync 文件夹。",15,GRAY,false);
        pair=action("1   导入 phone.rimepair",false,v->pickPair());
        grant=action("2   授权同文的 sync 文件夹",false,v->pickFolder());
        start=action("",true,v->toggle());
        now=action("立即同步",false,v->runNow());
        text("提醒与隐私",19,INK,true);
        text("仅交换万象个人词库快照。成功时静默，网络尚未验证时等待。合并由同文负责，传输完成后可能要等下一轮合并。",14,GRAY,false);
        notify=action("",false,v->{
            try {
                if (FailureAlerts.enabled(this)) FailureAlerts.notifyFailure(this,"",true);
                else FailureAlerts.request(this);
            } catch (RuntimeException error) { message("请在系统设置中开启通知"); }
        });
        ComponentName icon=new ComponentName(this,getPackageName()+".Desktop");
        PackageManager pm=getPackageManager();
        Switch show=new Switch(this);
        show.setMinHeight(px(56));
        show.setText("显示桌面图标");
        show.setTextSize(16);
        show.setChecked(pm.getComponentEnabledSetting(icon)!=PackageManager.COMPONENT_ENABLED_STATE_DISABLED);
        show.setOnCheckedChangeListener((v,checked)->{
            pm.setComponentEnabledSetting(icon,checked?PackageManager.COMPONENT_ENABLED_STATE_DEFAULT:
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,PackageManager.DONT_KILL_APP);
        });
        body.addView(show);
        text("隐藏图标前，先在系统控制中心添加「词库同步设置」。也可以从系统应用详情的设置入口恢复。",14,GRAY,false);
        forget=action("解除配对",false,v->new AlertDialog.Builder(this).setTitle("停止同步并解除配对？")
                .setMessage("删除本机配对凭据，释放目录授权。保留手机和 NAS 上已有的词库。")
                .setNegativeButton("取消",null).setPositiveButton("解除",(d,i)->reset()).show());
    }

    @Override protected void onResume() {
        super.onResume();
        if (Worker.active(this)) HomeWifi.ensure(this);
        refresh();
    }
    @Override public void onRequestPermissionsResult(int req,String[] perms,int[] results) {
        super.onRequestPermissionsResult(req,perms,results);
        refresh();
    }
    private void refresh() {
        boolean paired=prefs.contains("pair"), ready=Worker.ready(this), auto=Worker.active(this);
        String state=!paired?"尚未配对":!ready?"已配对 · 等待目录授权":auto?"自动同步已开启":"自动同步已暂停";
        if (ready) state+="\n"+prefs.getString("status","可以开始传输");
        if (prefs.contains("ok")) state+="\n最近成功  "+DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT)
                .format(new Date(prefs.getLong("ok",0)));
        status.setText(state);
        visible(pair,!paired);
        visible(grant,paired&&!auto);
        visible(start,ready);
        visible(now,ready);
        visible(forget,paired);
        grant.setText(ready?"更换同步目录":"2   授权同文的 sync 文件夹");
        start.setText(auto?"暂停自动同步":"开启自动同步");
        notify.setText(FailureAlerts.enabled(this)?"测试失败提醒":"开启失败提醒");
        now.setEnabled(true);
    }
    private void reset() {
        HomeWifi.stop(this);
        String old=prefs.getString("uri",null);
        prefs.edit().clear().apply();
        if (old!=null) release(Uri.parse(old));
        try { Pairing.removeKey(); } catch (Exception ignored) { }
        getSystemService(NotificationManager.class).cancelAll();
        refresh();
    }
    private void release(Uri uri) {
        try { getContentResolver().releasePersistableUriPermission(uri,3); }
        catch (SecurityException ignored) { }
    }
    private void pickPair() {
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(i,PAIR);
    }
    private void pickFolder() {
        String provider=Snapshots.TRIME+".provider";
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.putExtra(DocumentsContract.EXTRA_INITIAL_URI,DocumentsContract.buildDocumentUri(provider,Snapshots.ROOT));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        startActivityForResult(i,FOLDER);
    }
    @Override protected void onActivityResult(int request,int result,Intent intent) {
        super.onActivityResult(request,result,intent);
        if (result!=RESULT_OK||intent==null||intent.getData()==null) return;
        Uri uri=intent.getData();
        if (request==PAIR) {
            new Thread(()->{
                try {
                    byte[] bytes=Transport.read(getContentResolver().openInputStream(uri),32768);
                    Pairing p=new Pairing(bytes);
                    runOnUiThread(()->{
                        if (isFinishing()||isDestroyed()) return;
                        new AlertDialog.Builder(this).setTitle("确认家庭 NAS")
                                .setMessage(p.host+":"+p.port+"\n\n请只导入自己 NAS 生成的手机配对文件。开启同步后会上传个人词库。")
                                .setNegativeButton("取消",null).setPositiveButton("配对",(d,i)->{
                                    try { Pairing.save(this,bytes); refresh(); }
                                    catch (Exception failed) { message("无法保存凭据，请检查设备安全设置"); }
                                }).show();
                    });
                } catch (Exception failed) {
                    runOnUiThread(()->message("文件无效，请选择 NAS 生成的 phone.rimepair"));
                }
            }).start();
        } else if (request==FOLDER) {
            new Thread(()->{
                try {
                    Snapshots s=new Snapshots(this,uri);
                    List<String> ids=s.candidates();
                    runOnUiThread(()->{
                        if (isFinishing()||isDestroyed()) return;
                        if (ids.isEmpty()) {
                            message("没有找到万象快照。请先在同文中选词，再到「配置」执行同步。");
                        } else if (ids.size()==1) grant(uri,ids.get(0));
                        else new AlertDialog.Builder(this).setTitle("选择本机 installation_id")
                                .setItems(ids.toArray(new String[0]),(d,i)->grant(uri,ids.get(i)))
                                .setNegativeButton("取消",null).show();
                    });
                } catch (Exception failed) {
                    runOnUiThread(()->message("请在同文输入法的文件提供器中选择 files/rime/sync"));
                }
            }).start();
        }
    }
    private void grant(Uri uri,String owner) {
        try {
            getContentResolver().takePersistableUriPermission(uri,3);
            String old=prefs.getString("uri",null);
            prefs.edit().putString("uri",uri.toString()).putString("owner",owner).remove("status").remove("ok").apply();
            if (old!=null&&!old.equals(uri.toString())) release(Uri.parse(old));
            refresh();
        } catch (RuntimeException e) { message("无法取得长期读写授权，请重新选择目录"); }
    }
    private void toggle() {
        if (Worker.active(this)) HomeWifi.stop(this);
        else {
            prefs.edit().putBoolean("active",true).apply();
            try {
                if (!Worker.schedule(this,true)) throw new IllegalStateException();
                HomeWifi.ensure(this);
                if (!FailureAlerts.enabled(this) && android.os.Build.VERSION.SDK_INT>=33)
                    requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},220);
                message("自动同步已开启，建议允许后台运行");
            } catch (RuntimeException error) {
                HomeWifi.stop(this);
                message("系统无法登记后台任务，请检查应用限制");
            }
        }
        refresh();
    }
    private void runNow() {
        now.setEnabled(false);
        status.setText("正在检查家庭网络…");
        new Thread(()->{
            Worker.sync(getApplicationContext(),null,true,false);
            runOnUiThread(this::refresh);
        }).start();
    }
}
