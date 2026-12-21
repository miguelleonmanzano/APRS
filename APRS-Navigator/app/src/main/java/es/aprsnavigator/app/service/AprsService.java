package es.aprsnavigator.app.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.R;
import es.aprsnavigator.app.data.NodeRepository;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.ui.MainActivity;

/** Servicio en primer plano que mantiene viva la recepción APRS con la pantalla apagada. */
public class AprsService extends Service {
    public static final String ACTION_DISCONNECT = "es.aprsnavigator.app.action.DISCONNECT";
    private static final String CHANNEL_ID = "aprs_connection";
    private static final int NOTIFICATION_ID = 1001;

    private ConnectionController controller;
    private NodeRepository repository;
    private final Handler main = new Handler(Looper.getMainLooper());
    private String lastNotificationKey = "";
    private long lastNotificationAt;

    private final ConnectionController.Listener controllerListener = new ConnectionController.Listener() {
        @Override
        public void onConnectionChanged(ConnectionSnapshot snapshot) {
            updateNotification(snapshot, false);
            if (snapshot.state == ConnectionSnapshot.State.DISCONNECTED && !controller.isDesired()) {
                stopSelfSafely();
            }
        }

        @Override
        public void onLog(String line) {
            // El servicio no muestra el registro.
        }
    };

    public static void start(Context context) {
        Intent intent = new Intent(context, AprsService.class);
        ContextCompat.startForegroundService(context, intent);
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, AprsService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        AprsApp app = (AprsApp) getApplication();
        controller = app.getConnectionController();
        repository = app.getNodeRepository();
        createChannel();
        controller.addListener(controllerListener);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_DISCONNECT.equals(intent.getAction())) {
            controller.disconnect();
            return START_NOT_STICKY;
        }
        ConnectionSnapshot snapshot = controller.getSnapshot();
        startForeground(NOTIFICATION_ID, buildNotification(snapshot));
        lastNotificationAt = System.currentTimeMillis();
        lastNotificationKey = keyOf(snapshot);

        if (!controller.isDesired() && !snapshot.isActive()) {
            // Reinicio del sistema: reintentar solo si había una conexión activa.
            controller.reconnectFromService();
            if (!controller.isDesired()) {
                stopSelfSafely();
                return START_NOT_STICKY;
            }
        }
        return START_STICKY;
    }

    private void stopSelfSafely() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Exception ignored) {
            // nada
        }
        stopSelf();
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Conexión APRS", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Estado de la recepción APRS en segundo plano");
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    private String keyOf(ConnectionSnapshot s) {
        return s.state + "|" + s.sourceLabel + "|" + s.detail;
    }

    private void updateNotification(ConnectionSnapshot snapshot, boolean force) {
        String key = keyOf(snapshot);
        boolean stateChanged = !key.equals(lastNotificationKey);
        long now = System.currentTimeMillis();
        if (!force && !stateChanged && now - lastNotificationAt < 1500L) return;
        lastNotificationKey = key;
        lastNotificationAt = now;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.notify(NOTIFICATION_ID, buildNotification(snapshot));
            } catch (SecurityException ignored) {
                // Notificaciones desactivadas por el usuario; el servicio sigue funcionando.
            }
        }
    }

    private Notification buildNotification(ConnectionSnapshot s) {
        int nodes = repository == null ? 0 : repository.countNodes();
        String text;
        switch (s.state) {
            case CONNECTED:
                text = "Conectado · " + s.sourceLabel + " · " + nodes + " nodos";
                break;
            case CONNECTING:
                text = s.detail == null || s.detail.isEmpty() ? "Conectando…" : s.detail;
                break;
            case RECONNECTING:
                text = s.detail == null || s.detail.isEmpty() ? "Reintentando conexión…" : s.detail;
                break;
            case ERROR:
                text = "Error: " + (s.lastError == null || s.lastError.isEmpty() ? "conexión" : s.lastError);
                break;
            default:
                text = "Desconectado";
                break;
        }
        if (text.length() > 110) text = text.substring(0, 107) + "…";

        Intent openIntent = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent disconnectIntent = new Intent(this, AprsService.class).setAction(ACTION_DISCONNECT);
        PendingIntent disconnectPending = PendingIntent.getService(this, 1, disconnectIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_aprs)
                .setContentTitle("APRS Navigator")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE);
        if (s.state == ConnectionSnapshot.State.CONNECTED) {
            builder.setColor(0xFF1B7F5C);
        } else if (s.state == ConnectionSnapshot.State.ERROR) {
            builder.setColor(0xFFC62828);
        }
        builder.addAction(new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_stop), "Desconectar", disconnectPending).build());
        return builder.build();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        if (controller != null) controller.removeListener(controllerListener);
        main.removeCallbacksAndMessages(null);
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
