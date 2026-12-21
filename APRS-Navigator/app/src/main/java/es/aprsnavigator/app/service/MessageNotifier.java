package es.aprsnavigator.app.service;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import es.aprsnavigator.app.R;
import es.aprsnavigator.app.ui.MainActivity;

/** Aviso en la barra de estado de un mensaje recibido. Sin sonido: ya suena el aviso de la app. */
public final class MessageNotifier {
    private static final String CHANNEL_ID = "aprs_messages";

    private MessageNotifier() {
    }

    static void show(Context context, String peer, String text) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(CHANNEL_ID,
                context.getString(R.string.tab_messages), NotificationManager.IMPORTANCE_LOW));
        Intent open = new Intent(context, MainActivity.class)
                .putExtra(MainActivity.EXTRA_CHAT, peer)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        nm.notify(peer, 2, new Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_aprs)
                .setContentTitle(peer)
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, peer.hashCode(), open,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                .build());
    }

    public static void cancel(Context context, String peer) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(peer, 2);
    }
}
