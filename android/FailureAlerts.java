// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nigibasa.rimesync;
import android.app.*;
import android.content.*;
import android.os.Build;
import android.util.Log;
import android.widget.*;
import android.view.View;

final class FailureAlerts {
 static final String CHANNEL="sync_failure";
 static final int ERROR=3550, SAMPLE=3551;
 static NotificationManager manager(Context c){
  NotificationManager m=c.getSystemService(NotificationManager.class);
  if(m.getNotificationChannel(CHANNEL)==null){
   NotificationChannel ch=new NotificationChannel(CHANNEL,"词库同步失败",NotificationManager.IMPORTANCE_HIGH);
   ch.setDescription("只提醒与NAS交换词库失败，正常同步和等待家庭网络均不提醒");
   ch.setShowBadge(false);
   m.createNotificationChannel(ch);
  }
  return m;
 }
 static boolean enabled(Context c){
  try { NotificationManager m=manager(c);
   return m.areNotificationsEnabled()&&m.getNotificationChannel(CHANNEL).getImportance()!=NotificationManager.IMPORTANCE_NONE;
  } catch(RuntimeException ignored) {return false;}
 }
 static void request(Activity a){
  if(Build.VERSION.SDK_INT>=33 && a.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
   a.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},220);
  }else{
   Intent i=new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
   i.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,a.getPackageName());a.startActivity(i);
  }
 }
 static void notifyFailure(Context c,String stage,boolean test){
  if(!enabled(c))return;
  Intent details=new Intent(c,Main.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
  PendingIntent pi=PendingIntent.getActivity(c,ERROR,details,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
  String msg=test?"模拟下载失败，实际词库未改动。":stage+"失败，请检查家庭网络、NAS服务和目录授权。";
  Notification.Builder b=new Notification.Builder(c,CHANNEL)
   .setSmallIcon(android.R.drawable.stat_notify_error)
   .setContentTitle(test?"【测试】词库同步失败提醒":"词库同步失败")
   .setContentText(msg).setStyle(new Notification.BigTextStyle().bigText(msg))
   .setContentIntent(pi).setAutoCancel(true).setOnlyAlertOnce(true)
   .setCategory(Notification.CATEGORY_ERROR).setVisibility(Notification.VISIBILITY_PRIVATE);
  if(test)b.setTimeoutAfter(90000L);
  manager(c).notify(test?SAMPLE:ERROR,b.build());
 }
 static void report(Context c,String result){
  try{
   SharedPreferences p=Worker.prefs(c);
   if(result.startsWith("同步成功")){
    if(p.contains("reportedFailure")){
     manager(c).cancel(ERROR);
     p.edit().remove("reportedFailure").apply();
    }
    return;
   }
   int at=result.indexOf("失败");
   if(at<1||!enabled(c)||p.contains("reportedFailure"))return;
   notifyFailure(c,result.substring(0,at),false);
   p.edit().putBoolean("reportedFailure",true).apply();
  }catch(Exception e){Log.w("RimeWifiSync","未能发送失败提醒");}
 }
}

