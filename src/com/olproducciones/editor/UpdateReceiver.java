package com.olproducciones.editor;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;

/** Revisa en segundo plano, cada 2 horas, si hay una versión nueva en GitHub y avisa con una notificación. */
public class UpdateReceiver extends BroadcastReceiver {
  static final String CH = "actualizaciones";

  /** Programa la revisión periódica (sigue aunque la app esté cerrada; se reprograma sola tras reiniciar el teléfono). */
  static void schedule(Context c) {
    try {
      AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
      PendingIntent pi = PendingIntent.getBroadcast(c, 7, new Intent(c, UpdateReceiver.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      long gap = 2 * AlarmManager.INTERVAL_HOUR;
      am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + gap, gap, pi);
    } catch (Exception e) {}
  }

  @Override public void onReceive(final Context c, Intent i) {
    if (Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) { schedule(c); return; }
    final PendingResult pr = goAsync();
    Update.check(MainActivity.APP_VER, new Update.Cb() {
      public void newer(String ver, String url) { notifyUpdate(c, ver, url); pr.finish(); }
      public void none(String why) { pr.finish(); }
    });
  }

  static void notifyUpdate(Context c, String ver, String url) {
    try {
      NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
      if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel(CH, "Actualizaciones", NotificationManager.IMPORTANCE_DEFAULT));
      Intent open = new Intent(c, MainActivity.class).putExtra("upd_ver", ver).putExtra("upd_url", url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      PendingIntent pi = PendingIntent.getActivity(c, 8, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CH) : new Notification.Builder(c);
      b.setSmallIcon(c.getApplicationInfo().icon)
       .setContentTitle("Actualización disponible")
       .setContentText("Hay una nueva versión " + ver + " de ol producciones editor de audio para Android. Toca para instalarla.")
       .setContentIntent(pi).setAutoCancel(true);
      nm.notify(7, b.build());
    } catch (Exception e) {}
  }
}
