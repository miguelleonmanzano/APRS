package es.aprsnavigator.app;

import android.app.Application;

import org.osmdroid.config.Configuration;

import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.data.MessageRepository;
import es.aprsnavigator.app.data.NodeRepository;
import es.aprsnavigator.app.map.OfflineMapManager;
import es.aprsnavigator.app.service.BeepPlayer;
import es.aprsnavigator.app.service.ConnectionController;

/** Punto de entrada: mantiene repositories y controlador compartidos por actividad y servicio. */
public class AprsApp extends Application {
    private NodeRepository nodeRepository;
    private OfflineMapManager mapManager;
    private ConnectionController connectionController;
    private BeepPlayer beepPlayer;
    private MessageRepository messageRepository;

    @Override
    public void onCreate() {
        super.onCreate();
        Configuration.getInstance().setUserAgentValue(BuildConfig.APPLICATION_ID + "/" + BuildConfig.VERSION_NAME);
        nodeRepository = new NodeRepository(this);
        nodeRepository.setMaxAgeHours(AppPrefs.getNodeMaxAgeHours(this));
        mapManager = new OfflineMapManager(this);
        beepPlayer = new BeepPlayer(this);
        messageRepository = new MessageRepository(nodeRepository.getDatabase());
        connectionController = new ConnectionController(this, nodeRepository, messageRepository, beepPlayer);
        purgeOldDataInBackground();
    }

    /**
     * Limpieza de lo que ya ha caducado en disco. Se hace en un hilo aparte para no retrasar el
     * arranque y una sola vez por proceso.
     */
    private void purgeOldDataInBackground() {
        Thread cleaner = new Thread(() -> {
            try {
                long now = System.currentTimeMillis();
                nodeRepository.purgeOlderThan(now);
                messageRepository.purgeOlderThan(now);
                // Restos de la demostración de versiones anteriores: fuera de la base.
                nodeRepository.deleteLegacyDemoData();
                messageRepository.deleteLegacyDemoData();
            } catch (RuntimeException ignored) {
                // una limpieza fallida no debe impedir que la app funcione
            }
        }, "aprs-purge");
        cleaner.setPriority(Thread.MIN_PRIORITY);
        cleaner.setDaemon(true);
        cleaner.start();
    }

    public NodeRepository getNodeRepository() {
        return nodeRepository;
    }

    public MessageRepository getMessageRepository() {
        return messageRepository;
    }

    public OfflineMapManager getMapManager() {
        return mapManager;
    }

    public ConnectionController getConnectionController() {
        return connectionController;
    }
}
