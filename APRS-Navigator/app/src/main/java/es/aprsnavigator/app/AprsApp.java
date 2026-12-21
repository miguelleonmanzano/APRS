package es.aprsnavigator.app;

import android.app.Application;

import org.osmdroid.config.Configuration;

import es.aprsnavigator.app.data.AppPrefs;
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

    @Override
    public void onCreate() {
        super.onCreate();
        Configuration.getInstance().setUserAgentValue(BuildConfig.APPLICATION_ID + "/" + BuildConfig.VERSION_NAME);
        nodeRepository = new NodeRepository(this);
        nodeRepository.setMaxAgeHours(AppPrefs.getNodeMaxAgeHours(this));
        mapManager = new OfflineMapManager(this);
        beepPlayer = new BeepPlayer(this);
        connectionController = new ConnectionController(this, nodeRepository, beepPlayer);
    }

    public NodeRepository getNodeRepository() {
        return nodeRepository;
    }

    public OfflineMapManager getMapManager() {
        return mapManager;
    }

    public ConnectionController getConnectionController() {
        return connectionController;
    }
}
