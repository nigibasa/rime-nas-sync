// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nigibasa.rimesync;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.TileService;

public final class SettingsTile extends TileService {
 @Override public void onClick(){
  super.onClick();
  if(isLocked())unlockAndRun(this::openSettings);
  else openSettings();
 }
 private void openSettings(){
  Intent settings=new Intent(this,Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TOP);
  if(Build.VERSION.SDK_INT>=34){
   PendingIntent view=PendingIntent.getActivity(this,3519,settings,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
   startActivityAndCollapse(view);
  }else startActivityAndCollapse(settings);
 }
}
