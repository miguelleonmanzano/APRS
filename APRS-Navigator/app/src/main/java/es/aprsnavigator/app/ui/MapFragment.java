package es.aprsnavigator.app.ui;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Resources;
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
import java.util.List;
import java.util.Locale;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.R;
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
import es.aprsnavigator.app.model.GpsIndicatorState;
import es.aprsnavigator.app.model.GpsStatusLogic;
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
    private MapView mapView;
    private NodeOverlay nodeOverlay;
    private SearchAdapter searchAdapter;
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
    /** Última posición encuadrada al seguir una estación. */
    private String framedPosition = "";
    private float touchDownX;
    private float touchDownY;
    private MobileGpsMonitor mobileGps;
    private boolean requestedLocationPermission;
    private boolean permissionRequestInFlight;
    private boolean userInitiatedPermissionRequest;

    private final Runnable refreshRunnable = this::refreshData;
    private final MobileGpsMonitor.Listener mobileGpsListener = this::updateGpsIndicators;
    /** Reevalúa cada segundo los indicadores GPS (caducidad de fijación y de estado del tracker). */
    private final Runnable gpsTickRunnable = new Runnable() {
        @Override
        public void run() {
            updateGpsIndicators();
            handler.postDelayed(this, 1000L);
        }
    };

    private final ActivityResultLauncher<String[]> locationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                permissionRequestInFlight = false;
                if (!isAdded()) return;
                if (mobileGps != null && isResumed() && !isHidden()) {
                    mobileGps.start(mobileGpsListener);
                }
                updateGpsIndicators();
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
            updateConnectionUi(snapshot);
            updateGpsIndicators();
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
        mobileGps = new MobileGpsMonitor(requireContext().getApplicationContext());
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
        setupSearch();
        setupButtons();
        updateConnectionUi(controller.getSnapshot());
        updateGpsIndicators();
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

        // Al arrastrar el mapa se pausa el seguimiento automático.
        mapView.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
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
                View focused = requireActivity().getCurrentFocus();
                if (focused == binding.searchInput) {
                    hideSearchKeyboard();
                }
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
        binding.btnZoomIn.setOnClickListener(v -> mapView.getController().zoomIn());
        binding.btnZoomOut.setOnClickListener(v -> mapView.getController().zoomOut());
        binding.btnCenter.setOnClickListener(v -> onCenterClicked());
        binding.btnConnectionStatus.setOnClickListener(v -> openConnectionTab());
        binding.btnBottomConnect.setOnClickListener(v -> openConnectionTab());
        binding.btnCloseNode.setOnClickListener(v -> clearSelection());
        binding.btnFollow.setOnClickListener(v -> toggleFollow());
        binding.btnTrack.setOnClickListener(v -> toggleTrack());
        binding.btnNavigate.setOnClickListener(v -> launchNavigation());
        binding.navigatorEntry.setOnClickListener(v -> openNavigator());
        binding.btnMapMenu.setOnClickListener(v -> NodeFilterMenu.show(requireContext(), v, repository));
        binding.gpsIndicators.setOnAprsClickListener(v -> openConnectionTab());
        binding.gpsIndicators.setOnMobileClickListener(v -> onMobileGpsClicked());
        binding.btnSoundToggle.setOnClickListener(v -> {
            boolean enabled = !AppPrefs.isSoundEnabled(requireContext());
            AppPrefs.setSoundEnabled(requireContext(), enabled);
            updateSoundToggle();
            Toast.makeText(requireContext(), enabled ? R.string.sound_enabled_toast : R.string.sound_disabled_toast,
                    Toast.LENGTH_SHORT).show();
        });
        updateSoundToggle();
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

    /** Navegador de nuestro nodo: sigue al tracker propio y dibuja su ruta. */
    private void openNavigator() {
        startActivity(new Intent(requireContext(), NavigatorActivity.class));
    }

    /** El botón del navegador muestra el indicativo propio averiguado para el equipo activo. */
    private void updateNavigatorEntry() {
        if (binding == null) return;
        String own = controller.getOwnCallsign().trim().toUpperCase(Locale.ROOT);
        binding.navigatorEntryCallsign.setText(own.isEmpty()
                ? getString(R.string.navigator_entry_no_node) : own);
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
        if (mobileGps == null || binding == null) return;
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
        Toast.makeText(requireContext(), mobileGpsDescription(mobileGps.getState()), Toast.LENGTH_SHORT).show();
    }

    private void updateGpsIndicators() {
        if (binding == null || mobileGps == null) return;
        GpsIndicatorState aprs = GpsStatusLogic.tracker(controller.getSnapshot(), System.currentTimeMillis());
        GpsIndicatorState mobile = mobileGps.getState();
        binding.gpsIndicators.bindAprs(aprs, trackerGpsDescription(aprs));
        binding.gpsIndicators.bindMobile(mobile, mobileGpsDescription(mobile));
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
        if (mobileGps == null || binding == null || !isAdded()) return;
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

    private CharSequence trackerGpsDescription(GpsIndicatorState state) {
        Resources res = getResources();
        if (state.ok) {
            return state.hasSatellites()
                    ? res.getQuantityString(R.plurals.gps_aprs_ok_sats, state.satellites, state.satellites)
                    : getString(R.string.gps_aprs_ok_unknown);
        }
        return state.hasSatellites()
                ? res.getQuantityString(R.plurals.gps_aprs_no_fix_sats, state.satellites, state.satellites)
                : getString(R.string.gps_aprs_no_fix_unknown);
    }

    private CharSequence mobileGpsDescription(GpsIndicatorState state) {
        if (mobileGps != null && mobileGps.hasApproximatePermissionOnly()) {
            return getString(R.string.gps_mobile_approximate);
        }
        if (mobileGps != null && !mobileGps.hasPermission()) {
            return getString(R.string.gps_mobile_no_permission);
        }
        if (mobileGps != null && !mobileGps.isGpsEnabled()) {
            return getString(R.string.gps_mobile_disabled);
        }
        int sats = Math.max(0, state.satellites);
        Resources res = getResources();
        if (state.ok) return res.getQuantityString(R.plurals.gps_mobile_ok, sats, sats);
        return res.getQuantityString(R.plurals.gps_mobile_no_fix, sats, sats);
    }

    private void setupSearch() {
        searchAdapter = new SearchAdapter(this::onSuggestionSelected);
        binding.searchResults.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.searchResults.setAdapter(searchAdapter);
        binding.searchResults.setNestedScrollingEnabled(false);

        binding.searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                binding.btnClearSearch.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                updateSearchSuggestions();
            }
        });
        binding.searchInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) updateSearchSuggestions();
            else binding.searchResultsCard.setVisibility(View.GONE);
        });
        binding.searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                String q = binding.searchInput.getText().toString().trim();
                if (!q.isEmpty()) {
                    List<SearchAdapter.Suggestion> suggestions = buildSuggestions(q);
                    if (!suggestions.isEmpty()) onSuggestionSelected(suggestions.get(0));
                    else hideSearchKeyboard();
                }
                return true;
            }
            return false;
        });
        binding.btnClearSearch.setOnClickListener(v -> {
            binding.searchInput.setText("");
            binding.searchInput.requestFocus();
        });
    }

    private void updateSearchSuggestions() {
        if (binding == null) return;
        String q = binding.searchInput.getText().toString().trim();
        List<SearchAdapter.Suggestion> suggestions = buildSuggestions(q);
        searchAdapter.submit(suggestions);
        boolean show = !q.isEmpty() && binding.searchInput.hasFocus() && !suggestions.isEmpty();
        binding.searchResultsCard.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private List<SearchAdapter.Suggestion> buildSuggestions(String query) {
        List<SearchAdapter.Suggestion> out = new ArrayList<>();
        if (query == null || query.trim().isEmpty()) return out;
        Context ctx = requireContext();
        String q = query.trim();
        String qLower = ProvinceCatalog.normalize(q);

        double[] coords = GeoUtils.parseCoordinates(q);
        if (coords != null) {
            out.add(new SearchAdapter.Suggestion(SearchAdapter.Kind.COORDS,
                    String.format(Locale.getDefault(), "%.5f, %.5f", coords[0], coords[1]),
                    getString(R.string.search_kind_coords) + " · ir al punto",
                    ContextCompat.getColor(ctx, R.color.status_blue), null, null, coords[0], coords[1]));
        }

        List<AprsNode> nodes = repository.getAllNodes();
        String qUpper = q.toUpperCase(Locale.ROOT);
        List<AprsNode> matched = new ArrayList<>();
        for (AprsNode n : nodes) {
            if (matchScore(n, qUpper, qLower) >= 0) matched.add(n);
        }
        // Primero coincidencia exacta del indicativo, luego prefijo y después el resto;
        // a igualdad de relevancia, el nodo visto más recientemente.
        Collections.sort(matched, (a, b) -> {
            int cmp = Integer.compare(matchScore(a, qUpper, qLower), matchScore(b, qUpper, qLower));
            if (cmp != 0) return cmp;
            return Long.compare(b.lastSeen, a.lastSeen);
        });
        int nodeCount = 0;
        for (AprsNode n : matched) {
            StringBuilder sub = new StringBuilder();
            if (n.isPositioned()) {
                sub.append(GeoUtils.formatCoord(n.lat, n.lon)).append(" · ");
            }
            sub.append(n.role == null ? getString(R.string.node_role_unknown) : n.role.label);
            if (n.comment != null && !n.comment.isEmpty()) sub.append(" · ").append(n.comment);
            out.add(new SearchAdapter.Suggestion(SearchAdapter.Kind.NODE, n.callsign, sub.toString(),
                    UiUtils.roleColor(ctx, n.role), n, null, 0, 0));
            if (++nodeCount >= 6) break;
        }

        int provinceCount = 0;
        for (Province p : ProvinceCatalog.search(q, 4)) {
            if (provinceCount++ >= 4) break;
            out.add(new SearchAdapter.Suggestion(SearchAdapter.Kind.PROVINCE, p.name,
                    getString(R.string.search_kind_place) + " · toca para encuadrar",
                    ContextCompat.getColor(ctx, R.color.tertiary), null, p, 0, 0));
        }
        return out;
    }

    /** Menor valor = más relevante; -1 si el nodo no coincide con la búsqueda. */
    private static int matchScore(AprsNode n, String qUpper, String qLower) {
        String call = n.callsign.toUpperCase(Locale.ROOT);
        if (call.equals(qUpper)) return 0;
        if (call.startsWith(qUpper)) return 1;
        if (call.contains(qUpper)) return 2;
        String comment = ProvinceCatalog.normalize(n.comment == null ? "" : n.comment);
        String role = ProvinceCatalog.normalize(n.role == null ? "" : n.role.label);
        if (comment.contains(qLower) || role.contains(qLower)) return 3;
        return -1;
    }

    private void onSuggestionSelected(SearchAdapter.Suggestion s) {
        String query = binding.searchInput.getText().toString();
        hideSearchKeyboard();
        binding.searchResultsCard.setVisibility(View.GONE);
        switch (s.kind) {
            case NODE:
                binding.searchInput.setText(s.node.callsign);
                binding.searchInput.setSelection(binding.searchInput.getText().length());
                selectNodeByCallsign(s.node.callsign, true);
                break;
            case PROVINCE:
                binding.searchInput.setText(s.province.name);
                binding.searchInput.setSelection(binding.searchInput.getText().length());
                fitProvince(s.province);
                break;
            case COORDS:
                binding.searchInput.setText(query);
                moveTo(s.lat, s.lon, 13.0);
                break;
            default:
                break;
        }
        binding.searchInput.clearFocus();
    }

    private void hideSearchKeyboard() {
        if (binding == null) return;
        InputMethodManager imm = (InputMethodManager) requireContext().getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(binding.searchInput.getWindowToken(), 0);
        binding.searchInput.clearFocus();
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
        binding.bottomStatus.setVisibility(View.GONE);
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
        binding.bottomStatus.setVisibility(View.VISIBLE);
        updateConnectionUi(controller.getSnapshot());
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
        String roleText = role.label + (n.isDemo() ? " · DEMO" : "");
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
        updateNavigatorEntry();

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
            maybeAutoFollow();
        }

        ConnectionSnapshot snapshot = controller.getSnapshot();
        updateConnectionUi(snapshot);
        mapView.invalidate();

        if (binding.searchInput.hasFocus() && !binding.searchInput.getText().toString().trim().isEmpty()) {
            updateSearchSuggestions();
        }
    }

    /** Estación que centra el mapa: la conectada; si aún no se conoce, el último tracker. */
    private AprsNode followTarget() {
        String callsign = controller.getOwnCallsign().trim().toUpperCase(Locale.ROOT);
        if (callsign.isEmpty()) callsign = repository.getLatestTrackerCallsign();
        if (callsign == null || callsign.isEmpty()) return null;
        AprsNode node = repository.getNode(callsign);
        return node != null && node.isPositioned() ? node : null;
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

    private void updateConnectionUi(ConnectionSnapshot s) {
        if (binding == null) return;
        Context ctx = requireContext();
        int color = UiUtils.statusColor(ctx, s.state);
        binding.btnConnectionStatus.setColorFilter(color);
        if (selectedCallsign != null) return; // la tarjeta de nodo está visible

        UiUtils.tintBackground(binding.bottomStatusDot, color);
        int nodes = allNodes.isEmpty() ? repository.countNodes() : allNodes.size();
        int withPos = allNodes.isEmpty() ? repository.countPositioned() : positionedCount();
        String counts = nodes + " nodos · " + withPos + " con posición";
        switch (s.state) {
            case CONNECTED:
                binding.bottomStatusTitle.setText(s.sourceLabel + " · conectado");
                binding.bottomStatusSubtitle.setText(counts);
                binding.btnBottomConnect.setText(R.string.btn_connection_short);
                binding.btnBottomConnect.setIconResource(R.drawable.ic_bluetooth);
                break;
            case CONNECTING:
            case RECONNECTING:
                binding.bottomStatusTitle.setText(s.state == ConnectionSnapshot.State.CONNECTING ? "Conectando…" : "Reconectando…");
                binding.bottomStatusSubtitle.setText(s.detail == null || s.detail.isEmpty() ? counts : s.detail);
                binding.btnBottomConnect.setText(R.string.btn_connection_short);
                binding.btnBottomConnect.setIconResource(R.drawable.ic_bluetooth);
                break;
            case ERROR:
                binding.bottomStatusTitle.setText(R.string.status_disconnected);
                binding.bottomStatusSubtitle.setText(s.lastError == null || s.lastError.isEmpty()
                        ? getString(R.string.status_disconnected_hint) : s.lastError);
                binding.btnBottomConnect.setText(R.string.btn_connection_short);
                binding.btnBottomConnect.setIconResource(R.drawable.ic_bluetooth);
                break;
            default:
                binding.bottomStatusTitle.setText(R.string.status_disconnected);
                binding.bottomStatusSubtitle.setText(nodes > 0 ? counts + " · conecta tu tracker" : getString(R.string.status_disconnected_hint));
                binding.btnBottomConnect.setText(R.string.btn_connect);
                binding.btnBottomConnect.setIconResource(R.drawable.ic_play);
                break;
        }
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
            updateGpsIndicators();
        }
    }

    private void startGpsMonitor() {
        if (mobileGps == null) return;
        mobileGps.start(mobileGpsListener);
        handler.removeCallbacks(gpsTickRunnable);
        handler.post(gpsTickRunnable);
        maybeAutoRequestLocationPermission();
    }

    private void stopGpsMonitor() {
        if (mobileGps != null) mobileGps.stop();
        handler.removeCallbacks(gpsTickRunnable);
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (hidden) {
            stopGpsMonitor();
        } else if (isResumed()) {
            startGpsMonitor();
            updateGpsIndicators();
        }
    }

    public boolean handleBack() {
        if (binding == null) return false;
        if (binding.searchResultsCard.getVisibility() == View.VISIBLE
                || binding.searchInput.hasFocus()
                || !binding.searchInput.getText().toString().isEmpty()) {
            binding.searchResultsCard.setVisibility(View.GONE);
            hideSearchKeyboard();
            return true;
        }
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
        if (!isHidden()) startGpsMonitor();
        updateGpsIndicators();
        scheduleRefresh();
    }

    @Override
    public void onPause() {
        super.onPause();
        repository.removeListener(repositoryListener);
        mapManager.removeListener(mapListener);
        controller.removeListener(connectionListener);
        if (mapView != null) mapView.onPause();
        stopGpsMonitor();
        handler.removeCallbacks(refreshRunnable);
        refreshScheduled = false;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        stopGpsMonitor();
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
