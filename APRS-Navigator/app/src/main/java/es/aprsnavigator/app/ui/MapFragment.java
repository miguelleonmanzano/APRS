package es.aprsnavigator.app.ui;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.PopupMenu;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;

import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.data.MessageRepository;
import es.aprsnavigator.app.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import es.aprsnavigator.app.aprs.GeoUtils;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.data.NodeRepository;
import es.aprsnavigator.app.data.ProvinceCatalog;
import es.aprsnavigator.app.databinding.FragmentMapBinding;
import es.aprsnavigator.app.map.OfflineMapManager;
import es.aprsnavigator.app.map.OfflineTileArray;
import es.aprsnavigator.app.model.AprsNode;
import es.aprsnavigator.app.model.AprsPosition;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.model.NodeRole;
import es.aprsnavigator.app.model.Province;
import es.aprsnavigator.app.service.ConnectionController;

/**
 * Pantalla principal: mapa offline estilo navegador con buscador, controles de zoom,
 * tarjeta de nodo seleccionado y recepción en vivo de los nodos APRS.
 */
public class MapFragment extends Fragment implements NodeOverlay.Listener {
    /** Información del encuadre visible, usada por la pestaña de mapas. */
    public static class VisibleZone {
        public double minLat;
        public double minLon;
        public double maxLat;
        public double maxLon;
        public double zoom;
        public boolean valid;
    }

    private FragmentMapBinding binding;
    private NodeRepository repository;
    private OfflineMapManager mapManager;
    private ConnectionController controller;
    private MessageRepository messageRepository;
    private final MessageRepository.Listener messagesListener = this::updateUnreadCount;
    private MapView mapView;
    private NodeOverlay nodeOverlay;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<AprsNode> allNodes = new ArrayList<>();
    private final List<AprsPosition> emptyTrack = new ArrayList<>();

    private String selectedCallsign;
    private AprsNode selectedNode;
    private boolean followSelected;
    private boolean showTrack;
    private boolean refreshScheduled;
    private boolean autoFollowPaused;
    private String autoFollowCallsign;
    /**
     * true cuando el usuario ha elegido el zoom (pellizco, arrastre o botones + / −). Mientras
     * sea así no se hace autozoom al aparecer estaciones nuevas; «Centrar» lo borra.
     */
    private boolean userZoomed;
    /** Estaciones que ya están encuadradas: solo una nueva dispara el autozoom. */
    private final Set<String> fittedStations = new HashSet<>();
    /** Última posición encuadrada al seguir una estación. */
    private String framedPosition = "";
    private float touchDownX;
    private float touchDownY;
    private boolean requestedLocationPermission;
    private boolean permissionRequestInFlight;
    private boolean userInitiatedPermissionRequest;

    private final Runnable refreshRunnable = this::refreshData;
    private final ActivityResultLauncher<String[]> locationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                permissionRequestInFlight = false;
                if (!isAdded()) return;
                if (binding != null) binding.gpsIndicators.restartGps();
                boolean fine = ContextCompat.checkSelfPermission(requireContext(),
                        Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                boolean coarse = ContextCompat.checkSelfPermission(requireContext(),
                        Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
                if (fine) {
                    userInitiatedPermissionRequest = false;
                    return;
                }
                if (coarse) {
                    // Ubicación aproximada: no basta para leer la constelación GNSS.
                    Toast.makeText(requireContext(), R.string.gps_mobile_approximate,
                            Toast.LENGTH_LONG).show();
                } else if (userInitiatedPermissionRequest
                        && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)) {
                    // Denegado de forma permanente tras pedirlo el usuario: guiar a los ajustes.
                    Toast.makeText(requireContext(), R.string.gps_mobile_permission_settings,
                            Toast.LENGTH_LONG).show();
                    openAppSettings();
                }
                userInitiatedPermissionRequest = false;
            });

    private final NodeRepository.Listener repositoryListener = this::scheduleRefresh;
    private final OfflineMapManager.Listener mapListener = new OfflineMapManager.Listener() {
        @Override
        public void onMapDataChanged() {
            invalidateTiles();
        }

        @Override
        public void onDownloadProgress(es.aprsnavigator.app.model.DownloadProgress progress) {
            if (progress.finished) invalidateTiles();
        }
    };
    private final ConnectionController.Listener connectionListener = new ConnectionController.Listener() {
        @Override
        public void onConnectionChanged(ConnectionSnapshot snapshot) {
            if (binding == null) return;
            // El número de nodos cambia con cada paquete; refrescar de forma diferida.
            scheduleRefresh();
        }

        @Override
        public void onLog(String line) {
            // El mapa no muestra el registro.
        }
    };

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AprsApp app = (AprsApp) requireActivity().getApplication();
        repository = app.getNodeRepository();
        mapManager = app.getMapManager();
        controller = app.getConnectionController();
        messageRepository = app.getMessageRepository();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = FragmentMapBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        setupMap();
        setupButtons();
        messageRepository.addListener(messagesListener);
        updateUnreadCount();
        refreshData();
    }

    private void setupMap() {
        Context ctx = requireContext();
        mapView = UiUtils.createOfflineMap(ctx, mapManager, 17.8);
        FrameLayout mapContainer = binding.mapContainer;
        mapContainer.addView(mapView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        nodeOverlay = new NodeOverlay(ctx);
        nodeOverlay.setListener(this);
        mapView.getOverlays().add(nodeOverlay);
        // Se añade la última para que reciba los toques antes que las estaciones.
        mapView.getOverlays().add(new PinOverlay(ctx, new PinOverlay.Listener() {
            @Override
            public void onPinPlaced() {
                onUserMovedMap();
            }

            @Override
            public void onGoToPin(double lat, double lon) {
                launchNavigationToPin(lat, lon);
            }
        }));

        // Al arrastrar el mapa se pausa el seguimiento automático.
        mapView.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            // Pellizco: dos dedos sobre el mapa es elegir zoom a mano.
            if (action == MotionEvent.ACTION_POINTER_DOWN
                    || (action == MotionEvent.ACTION_MOVE && event.getPointerCount() > 1)) {
                userZoomed = true;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                // Solo un arrastre real (no el temblor de un toque ni el pellizco) libera el mapa.
                int slop = android.view.ViewConfiguration.get(ctx).getScaledTouchSlop();
                if (event.getPointerCount() == 1 && Math.hypot(event.getX() - touchDownX,
                        event.getY() - touchDownY) > slop) {
                    onUserMovedMap();
                }
            } else if (action == MotionEvent.ACTION_DOWN) {
                touchDownX = event.getX();
                touchDownY = event.getY();
            }
            return false;
        });

        // Encuadre inicial: provincia de Albacete (paquete offline incluido).
        mapView.getController().setZoom(9.0);
        mapView.getController().setCenter(new GeoPoint(38.72, -1.90));
        mapView.addOnFirstLayoutListener((v, left, top, right, bottom) -> {
            Province albacete = ProvinceCatalog.albacete();
            BoundingBox box = new BoundingBox(albacete.maxLat, albacete.maxLon, albacete.minLat, albacete.minLon);
            mapView.zoomToBoundingBox(box, false, UiUtils.dp(ctx, 18));
            // La vista por defecto es nuestra estación; Albacete solo mientras no se conozca.
            autoFollowCallsign = null;
            mapView.post(this::scheduleRefresh);
        });
        mapView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (ol != or && (r - l != or - ol || b - t != ob - ot)) {
                autoFollowCallsign = null;
                v.post(this::scheduleRefresh);
            }
        });
    }

    private void invalidateTiles() {
        if (mapView == null) return;
        mapView.getTileProvider().clearTileCache();
        if (mapView.getTileProvider() instanceof OfflineTileArray) {
            ((OfflineTileArray) mapView.getTileProvider()).clearParentCache();
        }
        mapView.invalidate();
    }

    // ------------------------------------------------------------------
    // Botones y buscador
    // ------------------------------------------------------------------

    private void setupButtons() {
        binding.btnZoomIn.setOnClickListener(v -> {
            userZoomed = true;
            mapView.getController().zoomIn();
        });
        binding.btnZoomOut.setOnClickListener(v -> {
            userZoomed = true;
            mapView.getController().zoomOut();
        });
        binding.btnCenter.setOnClickListener(v -> onCenterClicked());
        binding.btnCloseNode.setOnClickListener(v -> clearSelection());
        binding.btnFollow.setOnClickListener(v -> toggleFollow());
        binding.btnTrack.setOnClickListener(v -> toggleTrack());
        binding.btnNavigate.setOnClickListener(v -> launchNavigation());
        binding.btnMessage.setOnClickListener(v -> {
            if (selectedCallsign != null) ((MainActivity) requireActivity()).openChat(selectedCallsign);
        });
        binding.btnMenuMore.setOnClickListener(this::showMainMenu);
        binding.btnMenuNavigate.setOnClickListener(v -> openNavigator());
        binding.btnMenuGo.setOnClickListener(v -> chooseDestination());
        binding.btnMenuTraffic.setOnClickListener(
                v -> ((MainActivity) requireActivity()).openTrafficSection());
        binding.btnBeacon.setOnClickListener(v -> UiUtils.sendBeacon(requireContext()));
        binding.gpsIndicators.setOnAprsClickListener(v -> onTrackerGpsClicked());
        binding.gpsIndicators.setOnBluetoothClickListener(v -> openConnectionTab());
        binding.gpsIndicators.setOnMobileClickListener(v -> onMobileGpsClicked());
        binding.btnSoundToggle.setOnClickListener(v -> {
            boolean enabled = !AppPrefs.isSoundEnabled(requireContext());
            AppPrefs.setSoundEnabled(requireContext(), enabled);
            updateSoundToggle();
            AppMenu.soundInfo(v);
        });
        updateSoundToggle();
    }

    /** Si el tracker no manda el dato de satélites, se explica cómo conseguirlo. */
    private void onTrackerGpsClicked() {
        ConnectionSnapshot s = ((AprsApp) requireActivity().getApplication())
                .getConnectionController().getSnapshot();
        if (!s.isConnected() || s.trackerGpsHasStatus) {
            openConnectionTab();
            return;
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.gps_aprs_no_sats_title)
                .setMessage(R.string.gps_aprs_no_sats_message)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void updateSoundToggle() {
        if (binding == null) return;
        Context ctx = requireContext();
        boolean enabled = AppPrefs.isSoundEnabled(ctx);
        binding.btnSoundToggle.setImageResource(enabled ? R.drawable.ic_volume_up : R.drawable.ic_volume_off);
        binding.btnSoundToggle.setColorFilter(ContextCompat.getColor(ctx, enabled ? R.color.primary : R.color.outline));
        binding.btnSoundToggle.setContentDescription(getString(
                enabled ? R.string.sound_toggle_on : R.string.sound_toggle_off));
    }

    private void launchNavigation() {
        if (selectedNode == null || !selectedNode.isPositioned()) return;
        Intent intent = new Intent(requireContext(), NavigationActivity.class);
        intent.putExtra(NavigationActivity.EXTRA_CALLSIGN, selectedNode.callsign);
        startActivity(intent);
    }

    private void launchNavigationToPin(double lat, double lon) {
        Intent intent = new Intent(requireContext(), NavigationActivity.class);
        intent.putExtra(NavigationActivity.EXTRA_LAT, lat);
        intent.putExtra(NavigationActivity.EXTRA_LON, lon);
        startActivity(intent);
    }

    private void showMainMenu(View anchor) {
        PopupMenu menu = new PopupMenu(requireContext(), anchor);
        menu.inflate(R.menu.main_menu);
        menu.setOnMenuItemClickListener(item -> {
            ((MainActivity) requireActivity()).openTab(item.getItemId());
            return true;
        });
        AppMenu.extend(menu, anchor);
        menu.show();
    }

    private void updateUnreadCount() {
        if (binding == null) return;
        int unread = messageRepository.unreadCount();
        binding.btnMenuTraffic.setText(unread == 0 ? getString(R.string.tab_nodes)
                : getString(R.string.menu_traffic_unread, unread));
    }

    /** «Rastreo» desde el menú: primero se elige la estación de destino. */
    private void chooseDestination() {
        String own = controller.getOwnCallsign().trim();
        List<AprsNode> stations = new ArrayList<>(repository.getAllNodes());
        stations.removeIf(n -> !n.isPositioned() || n.callsign.equalsIgnoreCase(own));
        StationPicker.show(requireContext(), R.string.picker_go_title, stations, 20, false, callsign -> {
            Intent intent = new Intent(requireContext(), NavigationActivity.class);
            intent.putExtra(NavigationActivity.EXTRA_CALLSIGN, callsign);
            startActivity(intent);
        });
    }

    /** Navegador de nuestro nodo: sigue al tracker propio y dibuja su ruta. */
    private void openNavigator() {
        startActivity(new Intent(requireContext(), NavigatorActivity.class));
    }


    private void openConnectionTab() {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).openConnectionTab();
        }
    }

    // ------------------------------------------------------------------
    // Indicadores de funcionamiento del GPS («GPS APRS» y «GPS móvil»)
    // ------------------------------------------------------------------

    private void onMobileGpsClicked() {
        if (binding == null) return;
        MobileGpsMonitor mobileGps = binding.gpsIndicators.mobileGps();
        if (!mobileGps.hasPermission()) {
            if (mobileGps.hasApproximatePermissionOnly()) {
                // Solo ubicación aproximada: el sistema no volverá a mostrar el diálogo;
                // hay que activar «Ubicación precisa» en los ajustes de la app.
                Toast.makeText(requireContext(), R.string.gps_mobile_approximate,
                        Toast.LENGTH_LONG).show();
                openAppSettings();
                return;
            }
            if (shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
                    || !hasRequestedLocationPermission()) {
                requestLocationPermission(true);
            } else {
                Toast.makeText(requireContext(), R.string.gps_mobile_permission_settings,
                        Toast.LENGTH_LONG).show();
                openAppSettings();
            }
            return;
        }
        if (!mobileGps.isGpsEnabled()) {
            try {
                startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
            } catch (Exception ignored) {
                // sin pantalla de ajustes de ubicación
            }
            return;
        }
        Toast.makeText(requireContext(), binding.gpsIndicators.mobileGpsDescription(mobileGps.getState()), Toast.LENGTH_SHORT).show();
    }

    private boolean hasRequestedLocationPermission() {
        return requestedLocationPermission
                || AppPrefs.isLocationPermissionAsked(requireContext());
    }

    /** Lanza el diálogo del sistema para el permiso de ubicación (precisa y aproximada). */
    private void requestLocationPermission(boolean userInitiated) {
        if (permissionRequestInFlight || !isAdded()) return;
        requestedLocationPermission = true;
        AppPrefs.setLocationPermissionAsked(requireContext(), true);
        userInitiatedPermissionRequest = userInitiated;
        permissionRequestInFlight = true;
        locationPermissionLauncher.launch(new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
        });
    }

    /**
     * Al mostrar el mapa por primera vez se pide el permiso de ubicación automáticamente,
     * una sola vez (se recuerda en preferencias) y sin volver a insistir si se deniega.
     */
    private void maybeAutoRequestLocationPermission() {
        if (binding == null || !isAdded()) return;
        MobileGpsMonitor mobileGps = binding.gpsIndicators.mobileGps();
        if (mobileGps.hasPermission() || mobileGps.hasApproximatePermissionOnly()) return;
        if (hasRequestedLocationPermission()) return;
        requestLocationPermission(false);
    }

    private void openAppSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", requireContext().getPackageName(), null));
            startActivity(intent);
        } catch (Exception ignored) {
            // sin pantalla de ajustes de la aplicación
        }
    }

    private void fitProvince(Province p) {
        autoFollowPaused = true;
        BoundingBox box = new BoundingBox(p.maxLat, p.maxLon, p.minLat, p.minLon);
        mapView.zoomToBoundingBox(box, false, UiUtils.dp(requireContext(), 18));
    }

    private void moveTo(double lat, double lon, double zoom) {
        if (mapView == null) return;
        autoFollowPaused = true;
        mapView.getController().setZoom(Math.max(mapView.getMinZoomLevel(), Math.min(zoom, mapView.getMaxZoomLevel())));
        mapView.getController().setCenter(new GeoPoint(lat, lon));
    }

    // ------------------------------------------------------------------
    // Selección de nodos y tarjeta inferior
    // ------------------------------------------------------------------

    public void selectNodeByCallsign(String callsign, boolean center) {
        if (repository == null) return;
        AprsNode node = repository.getNode(callsign);
        if (node == null) {
            if (getContext() != null) {
                Toast.makeText(getContext(), getString(R.string.node_not_found, callsign), Toast.LENGTH_SHORT).show();
            }
            return;
        }
        selectNode(node, center);
    }

    private void selectNode(AprsNode node, boolean center) {
        if (binding == null) return;
        selectedCallsign = node.callsign;
        selectedNode = repository.getNode(node.callsign);
        if (selectedNode == null) selectedNode = node;
        followSelected = false;
        showTrack = false;
        autoFollowPaused = true;
        nodeOverlay.setSelected(selectedCallsign, emptyTrack);
        binding.mapMenu.setVisibility(View.GONE);
        binding.bottomNode.setVisibility(View.VISIBLE);
        updateNodeCard(selectedNode);
        mapView.invalidate();
        if (center && selectedNode.isPositioned()) {
            moveTo(selectedNode.lat, selectedNode.lon, UiUtils.followZoom(mapView, selectedNode.lat));
        }
    }

    private void clearSelection() {
        if (binding == null) return;
        selectedCallsign = null;
        selectedNode = null;
        followSelected = false;
        showTrack = false;
        nodeOverlay.setSelected(null, emptyTrack);
        binding.bottomNode.setVisibility(View.GONE);
        binding.mapMenu.setVisibility(View.VISIBLE);
        // Al cerrar la ficha se vuelve a nuestra estación.
        autoFollowPaused = false;
        autoFollowCallsign = null;
        scheduleRefresh();
        mapView.invalidate();
    }

    private void updateNodeCard(AprsNode n) {
        Context ctx = requireContext();
        binding.nodeCallsign.setText(n.callsign);
        NodeRole role = n.role == null ? NodeRole.UNKNOWN : n.role;
        String roleText = role.label;
        if (n.lastPath != null && !n.lastPath.isEmpty()) {
            roleText += " · vía " + n.lastPath;
        }
        binding.nodeRole.setText(roleText);

        if (n.isPositioned()) {
            binding.nodeCoords.setText(GeoUtils.formatLat(n.lat) + " · " + GeoUtils.formatLon(n.lon));
        } else {
            binding.nodeCoords.setText(R.string.node_no_position_short);
        }

        long now = System.currentTimeMillis();
        StringBuilder stats = new StringBuilder();
        stats.append(getString(R.string.node_last_packet_stats,
                UiUtils.formatLastPacketTime(ctx, n.lastSeen, now),
                UiUtils.timeAgo(ctx, n.lastSeen, now), n.packetCount));
        if (n.isPositioned()) {
            boolean hasMotion = n.speedKnots != null || n.course != null || n.altitudeMeters != null;
            if (hasMotion) stats.append("\n");
            if (n.speedKnots != null) {
                stats.append(UiUtils.speedKmh(n.speedKnots)).append(" km/h");
            }
            if (n.course != null) {
                if (n.speedKnots != null) stats.append(" · ");
                int course = (int) Math.round(n.course);
                stats.append("rumbo ").append(course).append("° ").append(GeoUtils.compassPoint(n.course));
            }
            if (n.altitudeMeters != null) {
                if (n.speedKnots != null || n.course != null) stats.append(" · ");
                stats.append(String.format(Locale.getDefault(), "alt. %.0f m", n.altitudeMeters));
            }
        }
        binding.nodeStats.setText(stats.toString());

        String comment = n.comment == null ? "" : n.comment.trim();
        if (comment.isEmpty() && n.lastPath != null && !n.lastPath.isEmpty()) {
            comment = "Ruta: " + n.lastPath;
        }
        binding.nodeComment.setText(comment);
        binding.nodeComment.setVisibility(comment.isEmpty() ? View.GONE : View.VISIBLE);

        boolean canFollow = n.isPositioned();
        binding.btnFollow.setEnabled(canFollow);
        binding.btnFollow.setAlpha(canFollow ? 1f : 0.4f);
        binding.btnTrack.setEnabled(canFollow);
        binding.btnTrack.setAlpha(canFollow ? 1f : 0.4f);
        binding.btnNavigate.setEnabled(canFollow);
        binding.btnNavigate.setAlpha(canFollow ? 1f : 0.4f);
        // A nosotros mismos no nos escribimos.
        binding.btnMessage.setVisibility(n.callsign.equalsIgnoreCase(controller.getMessageCallsign())
                ? View.GONE : View.VISIBLE);
        updateFollowButton();
        updateTrackButton();
    }

    private void updateFollowButton() {
        if (binding == null) return;
        binding.btnFollow.setText(followSelected ? R.string.btn_following : R.string.btn_follow);
    }

    private void updateTrackButton() {
        if (binding == null) return;
        binding.btnTrack.setText(showTrack ? R.string.btn_track_hide : R.string.btn_track);
    }

    private void toggleFollow() {
        if (selectedNode == null || !selectedNode.isPositioned()) return;
        followSelected = !followSelected;
        autoFollowPaused = false;
        updateFollowButton();
        if (followSelected) centerOnNode(selectedNode, true);
    }

    private void toggleTrack() {
        if (selectedNode == null || !selectedNode.isPositioned()) return;
        showTrack = !showTrack;
        updateTrackButton();
        if (showTrack) {
            List<AprsPosition> track = repository.getTrack(selectedCallsign);
            nodeOverlay.setSelected(selectedCallsign, track);
            if (track.size() < 2 && getContext() != null) {
                Toast.makeText(getContext(), "Aún no hay suficientes posiciones para dibujar la ruta", Toast.LENGTH_SHORT).show();
            }
        } else {
            nodeOverlay.setSelected(selectedCallsign, emptyTrack);
        }
        mapView.invalidate();
    }

    private void centerOnNode(AprsNode node, boolean raiseZoom) {
        if (mapView == null || node == null || !node.isPositioned()) return;
        if (raiseZoom && mapView.isLayoutOccurred()) {
            mapView.getController().setZoom(UiUtils.followZoom(mapView, node.lat));
        }
        mapView.getController().setCenter(new GeoPoint(node.lat, node.lon));
        framedPosition = positionKey(node);
    }

    private static String positionKey(AprsNode node) {
        return String.format(Locale.ROOT, "%s %.5f %.5f", node.callsign, node.lat, node.lon);
    }

    private boolean isNewPosition(AprsNode node) {
        return !positionKey(node).equals(framedPosition);
    }

    private void onCenterClicked() {
        autoFollowPaused = false;
        // Centrar devuelve el control del zoom al mapa: vuelve a poder hacer autozoom.
        userZoomed = false;
        if (selectedNode != null) {
            if (selectedNode.isPositioned()) {
                followSelected = true;
                updateFollowButton();
                centerOnNode(selectedNode, true);
            } else {
                fitProvince(ProvinceCatalog.albacete());
            }
            return;
        }
        // Volver a nuestra estación con 1 km (aunque el seguimiento automático esté apagado).
        autoFollowCallsign = null;
        AprsNode mine = followTarget();
        if (mine != null) {
            centerOnNode(mine, true);
            autoFollowCallsign = mine.callsign;
            return;
        }
        // Sin selección: volver a la vista general de Albacete.
        fitProvince(ProvinceCatalog.albacete());
    }

    private void onUserMovedMap() {
        autoFollowPaused = true;
        userZoomed = true;
        if (followSelected) {
            followSelected = false;
            updateFollowButton();
        }
    }

    // ------------------------------------------------------------------
    // Actualización de datos
    // ------------------------------------------------------------------

    private void scheduleRefresh() {
        if (refreshScheduled || binding == null) return;
        refreshScheduled = true;
        handler.postDelayed(refreshRunnable, 250);
    }

    private void refreshData() {
        refreshScheduled = false;
        if (binding == null || repository == null) return;
        allNodes.clear();
        allNodes.addAll(repository.getAllNodes());
        List<AprsNode> positioned = new ArrayList<>(repository.getPositionedNodes());
        // Nuestra estación se ve siempre, aunque quede fuera del filtro de antigüedad.
        String own = controller.getOwnCallsign().trim().toUpperCase(Locale.ROOT);
        AprsNode mine = own.isEmpty() ? null : repository.getNode(own);
        if (mine != null && mine.isPositioned()) {
            positioned.removeIf(n -> n.callsign.equalsIgnoreCase(own));
            positioned.add(mine);
        }
        nodeOverlay.setOwnCallsign(own);
        nodeOverlay.setNodes(positioned);

        if (selectedCallsign != null) {
            AprsNode fresh = repository.getNode(selectedCallsign);
            if (fresh == null || !repository.isWithinTimeWindow(fresh)) {
                clearSelection();
            } else {
                selectedNode = fresh;
                updateNodeCard(fresh);
                if (showTrack) {
                    nodeOverlay.setSelected(selectedCallsign, repository.getTrack(selectedCallsign));
                } else {
                    nodeOverlay.setSelected(selectedCallsign, emptyTrack);
                }
                if (followSelected && fresh.isPositioned()) {
                    centerOnNode(fresh, isNewPosition(fresh));
                }
            }
        } else {
            nodeOverlay.setSelected(null, emptyTrack);
            maybeFitStations(positioned);
            maybeAutoFollow();
        }

        mapView.invalidate();

    }

    /** Estación que centra el mapa: la conectada; si aún no se conoce, el último tracker. */
    private AprsNode followTarget() {
        String callsign = controller.getOwnCallsign().trim().toUpperCase(Locale.ROOT);
        if (callsign.isEmpty()) callsign = repository.getLatestTrackerCallsign();
        if (callsign == null || callsign.isEmpty()) return null;
        AprsNode node = repository.getNode(callsign);
        return node != null && node.isPositioned() ? node : null;
    }

    /**
     * Autozoom: cuando aparece una estación con posición que no estaba encuadrada, se encuadran
     * todas las visibles y se deja de seguir nuestra estación. No se hace si el usuario ya ha
     * elegido el zoom; las estaciones que desaparecen no disparan nada.
     */
    private void maybeFitStations(List<AprsNode> positioned) {
        if (mapView == null || !mapView.isLayoutOccurred() || userZoomed || selectedCallsign != null) {
            return;
        }
        Set<String> current = new HashSet<>();
        double minLat = 90, maxLat = -90, minLon = 180, maxLon = -180;
        for (AprsNode node : positioned) {
            if (!node.isPositioned()) continue;
            current.add(node.callsign);
            minLat = Math.min(minLat, node.lat);
            maxLat = Math.max(maxLat, node.lat);
            minLon = Math.min(minLon, node.lon);
            maxLon = Math.max(maxLon, node.lon);
        }
        if (current.isEmpty() || fittedStations.containsAll(current)) return;
        fittedStations.addAll(current);
        // Ya no se sigue a nuestra estación: el encuadre manda hasta que el usuario pida Centrar.
        autoFollowPaused = true;
        if (current.size() == 1 || (maxLat - minLat < 1e-5 && maxLon - minLon < 1e-5)) {
            moveTo(minLat, minLon, UiUtils.followZoom(mapView, minLat));
        } else {
            BoundingBox box = new BoundingBox(maxLat, maxLon, minLat, minLon);
            mapView.zoomToBoundingBox(box, false, UiUtils.dp(requireContext(), 32));
        }
    }

    private void maybeAutoFollow() {
        if (!AppPrefs.isAutoFollow(requireContext()) || autoFollowPaused
                || mapView == null || !mapView.isLayoutOccurred()) {
            return;
        }
        AprsNode target = followTarget();
        if (target == null) return;
        // Con cada posición nueva se vuelve a 1 km; entre tanto se respeta el zoom elegido.
        centerOnNode(target, isNewPosition(target) || !target.callsign.equals(autoFollowCallsign));
        autoFollowCallsign = target.callsign;
    }

    private int positionedCount() {
        int c = 0;
        for (AprsNode n : allNodes) if (n.hasPosition) c++;
        return c;
    }


    /** Encuadre actual del mapa, para descargar exactamente la zona visible. */
    public VisibleZone getVisibleZone() {
        VisibleZone zone = new VisibleZone();
        if (mapView == null || !mapView.isLayoutOccurred()) {
            Province p = ProvinceCatalog.albacete();
            zone.minLat = p.minLat;
            zone.minLon = p.minLon;
            zone.maxLat = p.maxLat;
            zone.maxLon = p.maxLon;
            zone.zoom = 9.0;
            zone.valid = false;
            return zone;
        }
        BoundingBox box = mapView.getBoundingBox();
        if (box == null) {
            Province p = ProvinceCatalog.albacete();
            zone.minLat = p.minLat;
            zone.minLon = p.minLon;
            zone.maxLat = p.maxLat;
            zone.maxLon = p.maxLon;
            zone.zoom = mapView.getZoomLevelDouble();
            zone.valid = false;
            return zone;
        }
        zone.minLat = Math.max(-85.0, box.getLatSouth());
        zone.maxLat = Math.min(85.0, box.getLatNorth());
        zone.minLon = Math.max(-180.0, box.getLonWest());
        zone.maxLon = Math.min(180.0, box.getLonEast());
        zone.zoom = mapView.getZoomLevelDouble();
        zone.valid = true;
        return zone;
    }

    // ------------------------------------------------------------------
    // Ciclo de vida y callbacks
    // ------------------------------------------------------------------

    public void onTabShown() {
        if (mapView != null) {
            if (AppPrefs.isAutoFollow(requireContext()) && selectedCallsign == null) {
                autoFollowPaused = false;
            }
            invalidateTiles();
            scheduleRefresh();
        }
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (!hidden && isResumed()) maybeAutoRequestLocationPermission();
    }

    public boolean handleBack() {
        if (binding == null) return false;
        if (selectedCallsign != null) {
            clearSelection();
            return true;
        }
        return false;
    }

    @Override
    public void onResume() {
        super.onResume();
        repository.addListener(repositoryListener);
        mapManager.addListener(mapListener);
        controller.addListener(connectionListener);
        if (mapView != null) mapView.onResume();
        updateSoundToggle();
        if (!isHidden()) maybeAutoRequestLocationPermission();
        scheduleRefresh();
    }

    @Override
    public void onPause() {
        super.onPause();
        repository.removeListener(repositoryListener);
        mapManager.removeListener(mapListener);
        controller.removeListener(connectionListener);
        if (mapView != null) mapView.onPause();
        handler.removeCallbacks(refreshRunnable);
        refreshScheduled = false;
    }

    @Override
    public void onDestroyView() {
        messageRepository.removeListener(messagesListener);
        super.onDestroyView();
        handler.removeCallbacksAndMessages(null);
        if (mapView != null) {
            mapView.onDetach();
            mapView = null;
        }
        binding = null;
    }

    // ------------------------------------------------------------------
    // NodeOverlay.Listener
    // ------------------------------------------------------------------

    @Override
    public void onNodeSelected(AprsNode node) {
        if (node.callsign.equals(selectedCallsign)) return;
        selectNode(node, false);
    }

    @Override
    public void onMapTapped() {
        if (selectedCallsign != null) clearSelection();
    }
}
