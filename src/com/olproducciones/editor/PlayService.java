package com.olproducciones.editor;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/** Servicio en primer plano (mediaPlayback) para que la reproduccion siga con la pantalla apagada. */
public class PlayService extends Service {
  static final String CH = "reproduccion";
  @Override public IBinder onBind(Intent i) { return null; }
  @Override public int onStartCommand(Intent in, int flags, int id) {
    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= 26) {
      NotificationChannel c = new NotificationChannel(CH, "Reproducción", NotificationManager.IMPORTANCE_LOW);
      nm.createNotificationChannel(c);
    }
    Intent open = new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
    PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    Notification n = new Notification.Builder(this, CH).setContentTitle("OL Producciones Editor")
        .setContentText("Reproduciendo audio. Toque para volver a la aplicación.")
        .setSmallIcon(android.R.drawable.ic_media_play).setContentIntent(pi).setOngoing(true).build();
    try {
      if (Build.VERSION.SDK_INT >= 29) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
      else startForeground(7, n);
    } catch (Exception e) { stopSelf(); }
    return START_NOT_STICKY;
  }
}
