package es.aprsnavigator.app.ui;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.R;
import es.aprsnavigator.app.aprs.GeoUtils;
import es.aprsnavigator.app.aprs.TrackGeometry;
import es.aprsnavigator.app.data.NodeRepository;
import es.aprsnavigator.app.data.ProvinceCatalog;
import es.aprsnavigator.app.databinding.ActivityNavigatorBinding;
import es.aprsnavigator.app.map.OfflineMapManager;
import es.aprsnavigator.app.model.AprsNode;
import es.aprsnavigator.app.model.AprsPosition;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.service.ConnectionController;
import es.aprsnavigator.app.model.Province;

/**
 * Pantalla «Navegador»: sigue a nuestro nodo (el tracker propio) sobre el mapa offline,
 * dibuja la ruta recorrida y lo representa con una flecha orientada en la dirección de
 * avance calculada con su última trayectoria. El encuadre abre 1 km en el lado corto del mapa.
 * Es una pantalla solo de recepción: no emite ninguna trama APRS.
 */
public class NavigatorActivity extends AppCompatActivity {
    /**
     * Zoom máximo del navegador. Es mayor que el zoom 17 guardado porque osmdroid pide las
     * teselas del zoom inferior y las escala: así 1 km cabe también en pantallas anchas.
     */
    private static final double MAX_ZOOM = 17.8;
    /** Refresco de los textos de tiempo («hace 5 min») mientras la pantalla está abierta. */
    private static final long TICK_MS = 30_000L;

    private ActivityNavigatorBinding binding;
    private NodeRepository repository;
    private OfflineMapManager mapManager;
    private ConnectionController controller;
    private MapView mapView;
    private NavigatorOverlay overlay;
    private NodeOverlay others;

    private String ownCallsign = "";
    private String ownCallsignSource = "";
    private boolean usingOwnCallsign;
    private AprsNode node;
    private List<AprsPosition> path = new ArrayList<>();
    private TrackGeometry.Heading heading;
    private boolean autoFollow = true;
    private boolean positionFramed;
    private double framedLat = Double.NaN;
    private double framedLon = Double.NaN;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (binding == null) return;
            updateCards();
            handler.postDelayed(this, TICK_MS);
        }
    };
    private final Runnable refreshRunnable = this::refreshTarget;
    private final NodeRepository.Listener repositoryListener = () -> {
        // Varios paquetes en el mismo ciclo de mensajes se resuelven con una sola lectura.
        handler.removeCallbacks(refreshRunnable);
        handler.post(refreshRunnable);
    };
    /** La app puede averiguar el indicativo propio con la pantalla ya abierta. */
    private final ConnectionController.Listener connectionListener = new ConnectionController.Listener() {
        @Override
        public void onConnectionChanged(ConnectionSnapshot snapshot) {
            handler.removeCallbacks(refreshRunnable);
            handler.post(refreshRunnable);
        }

        @Override
        public void onLog(String line) {
            // El navegador no muestra registro.
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        binding = ActivityNavigatorBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenExtras.navigator(this);
        applyWindowInsets();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        AprsApp app = (AprsApp) getApplication();
        repository = app.getNodeRepository();
        mapManager = app.getMapManager();
        controller = app.getConnectionController();

        setupMap();
        setupUi();
        refreshTarget();
    }

    private void applyWindowInsets() {
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(true);
        controller.setAppearanceLightNavigationBars(true);
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
    }

    private void setupMap() {
        Context ctx = this;
        mapView = UiUtils.createOfflineMap(ctx, mapManager, MAX_ZOOM);
        binding.navigatorMapContainer.addView(mapView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        others = new NodeOverlay(ctx);
        mapView.getOverlays().add(others);
        overlay = new NavigatorOverlay(ctx);
        mapView.getOverlays().add(overlay);

        Province albacete = ProvinceCatalog.albacete();
        mapView.getController().setZoom(11.0);
        mapView.getController().setCenter(new GeoPoint((albacete.minLat + albacete.maxLat) / 2.0,
                (albacete.minLon + albacete.maxLon) / 2.0));
        mapView.addOnFirstLayoutListener((v, left, top, right, bottom) -> frameOnce());
        // Al girar el teléfono cambia el lado corto: volver a ajustar el kilómetro.
        mapView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if ((r - l != or - ol || b - t != ob - ot) && autoFollow) v.post(() -> followNode(true));
        });

        // Arrastrar con un dedo libera el seguimiento; pellizcar lo mantiene.
        mapView.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE && event.getPointerCount() == 1) {
                if (autoFollow) {
                    autoFollow = false;
                    updateCenterButton();
                }
            }
            return false;
        });
    }

    private void setupUi() {
        binding.btnNavigatorBack.setOnClickListener(v -> finish());
        binding.btnNavigatorZoomIn.setOnClickListener(v -> mapView.getController().zoomIn());
        binding.btnNavigatorZoomOut.setOnClickListener(v -> mapView.getController().zoomOut());
        binding.btnNavigatorCenter.setOnClickListener(v -> recenter());
        binding.btnNavigatorBeacon.setOnClickListener(v -> UiUtils.sendBeacon(this));
        updateCenterButton();
    }

    private void recenter() {
        autoFollow = true;
        updateCenterButton();
        if (followNode(true)) {
            return;
        }
        Province albacete = ProvinceCatalog.albacete();
        mapView.zoomToBoundingBox(new BoundingBox(albacete.maxLat, albacete.maxLon,
                albacete.minLat, albacete.minLon), false, UiUtils.dp(this, 18));
        Toast.makeText(this, node == null || ownCallsign.isEmpty()
                ? R.string.navigator_no_nodes : R.string.navigator_no_position_toast, Toast.LENGTH_SHORT).show();
    }

    private void updateCenterButton() {
        if (binding == null) return;
        int color = ContextCompat.getColor(this, autoFollow ? R.color.primary : R.color.on_surface_variant);
        binding.btnNavigatorCenter.setColorFilter(color);
    }

    // ------------------------------------------------------------------
    // Datos de nuestro nodo
    // ------------------------------------------------------------------

    /**
     * Indicativo propio averiguado por la app para el equipo conectado: sale del estado del
     * firmware, de sus tramas transmitidas, de su nombre Bluetooth o de su GATT. Si el equipo
     * aun no lo ha dado, se mantiene el ultimo conocido de la fuente activa.
     */
    private void resolveTarget() {
        String own = controller == null ? "" : controller.getOwnCallsign().trim().toUpperCase(Locale.ROOT);
        usingOwnCallsign = !own.isEmpty();
        if (usingOwnCallsign) {
            ownCallsignSource = controller.getOwnCallsignSource();
            if (!own.equals(ownCallsign)) ownCallsign = own;
            return;
        }
        if (!ownCallsign.isEmpty()) return;
        String latest = repository.getLatestTrackerCallsign();
        ownCallsign = latest == null ? "" : latest;
    }

    private void refreshTarget() {
        if (binding == null || mapView == null) return;
        String previous = ownCallsign;
        resolveTarget();
        if (!previous.equals(ownCallsign)) {
            // Se ha pasado del tracker más reciente al indicativo propio (o cambia): re-encuadrar.
            positionFramed = false;
            framedLat = Double.NaN;
            framedLon = Double.NaN;
        }
        node = ownCallsign.isEmpty() ? null : repository.getNode(ownCallsign);
        List<AprsPosition> track = ownCallsign.isEmpty()
                ? new ArrayList<>() : repository.getTrack(ownCallsign);
        path = TrackGeometry.recentPath(TrackGeometry.pathWithCurrent(node, track),
                TrackGeometry.RECENT_WINDOW_MS, TrackGeometry.RECENT_MAX_POINTS);
        heading = TrackGeometry.effectiveHeading(path, node == null ? null : node.course);
        overlay.setData(node, path, heading);
        overlay.setOwn(usingOwnCallsign);
        List<AprsNode> rest = new ArrayList<>(repository.getPositionedNodes());
        rest.removeIf(n -> n.callsign.equalsIgnoreCase(ownCallsign));
        others.setNodes(rest);
        mapView.invalidate();
        updateCards();

        if (autoFollow && node != null && node.isPositioned() && mapView.isLayoutOccurred()) {
            boolean moved = Double.isNaN(framedLat)
                    || Math.abs(framedLat - node.lat) > 1e-6
                    || Math.abs(framedLon - node.lon) > 1e-6;
            // Con cada posición nueva se vuelve a la vista de 1 km.
            if (moved) followNode(true);
        }
    }

    private void frameOnce() {
        followNode(true);
    }

    /** Centra el mapa en nuestro nodo; con {@code applyZoom} ajusta la vista de 1 km. */
    private boolean followNode(boolean applyZoom) {
        if (mapView == null || node == null || !node.isPositioned() || !mapView.isLayoutOccurred()) return false;
        if (applyZoom) mapView.getController().setZoom(targetZoom());
        mapView.getController().setCenter(new GeoPoint(node.lat, node.lon));
        framedLat = node.lat;
        framedLon = node.lon;
        positionFramed = true;
        return true;
    }

    /** Zoom para ver 1 km en este teléfono. */
    private double targetZoom() {
        return UiUtils.followZoom(mapView, node.lat);
    }

    // ------------------------------------------------------------------
    // Tarjetas
    // ------------------------------------------------------------------

    private void updateCards() {
        updateTopCard();
    }

    private void updateTopCard() {
        if (binding == null) return;
        long now = System.currentTimeMillis();
        binding.navigatorCallsign.setText(ownCallsign.isEmpty() ? getString(R.string.navigator_title) : ownCallsign);
        if (heading == null) {
            binding.navigatorHeading.setText(R.string.navigator_heading_none);
            binding.navigatorHeadingSource.setText(R.string.navigator_heading_unknown);
            binding.navigatorHeadingIcon.setRotation(0f);
        } else {
            int degrees = (int) Math.round(heading.degrees) % 360;
            binding.navigatorHeading.setText(getString(R.string.navigator_heading,
                    degrees, GeoUtils.compassPoint(heading.degrees)));
            binding.navigatorHeadingSource.setText(heading.fromTrack
                    ? R.string.navigator_heading_track : R.string.navigator_heading_course);
            binding.navigatorHeadingIcon.setRotation((float) heading.degrees);
        }
        if (node == null) {
            binding.navigatorGoal.setText(ownCallsign.isEmpty()
                    ? getString(R.string.navigator_no_nodes)
                    : getString(R.string.navigator_waiting_packets, ownCallsign));
        } else {
            binding.navigatorGoal.setText(getString(R.string.nav_last_packet,
                    UiUtils.formatLastPacketTime(this, node.lastSeen, now),
                    UiUtils.timeAgo(this, node.lastSeen, now))
                    + " · " + node.packetCount + (node.packetCount == 1 ? " paquete" : " paquetes"));
        }
    }

    // ------------------------------------------------------------------
    // Ciclo de vida
    // ------------------------------------------------------------------

    @Override
    protected void onResume() {
        super.onResume();
        repository.addListener(repositoryListener);
        if (controller != null) {
            controller.addListener(connectionListener);
            // La posición que el GPS del tracker tenga en memoria se recupera aunque no haya balizado.
            controller.requestTrackerStatus();
        }
        if (mapView != null) mapView.onResume();
        refreshTarget();
        handler.removeCallbacks(ticker);
        handler.postDelayed(ticker, TICK_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
        handler.removeCallbacks(refreshRunnable);
        repository.removeListener(repositoryListener);
        if (controller != null) controller.removeListener(connectionListener);
        if (mapView != null) mapView.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (mapView != null) {
            mapView.onDetach();
            mapView = null;
        }
        binding = null;
        super.onDestroy();
    }
}
