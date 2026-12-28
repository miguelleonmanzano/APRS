package es.aprsnavigator.app.ui;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.hardware.GeomagneticField;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.R;
import es.aprsnavigator.app.aprs.CompassMath;
import es.aprsnavigator.app.aprs.GeoUtils;
import es.aprsnavigator.app.aprs.TrackGeometry;
import es.aprsnavigator.app.data.NodeRepository;
import es.aprsnavigator.app.databinding.ActivityNavigationBinding;
import es.aprsnavigator.app.map.OfflineMapManager;
import es.aprsnavigator.app.map.TileMath;
import es.aprsnavigator.app.model.AprsNode;
import es.aprsnavigator.app.model.AprsPosition;
import es.aprsnavigator.app.model.NodeRole;
import es.aprsnavigator.app.service.ConnectionController;

/**
 * Pantalla «Rastreo»: mapa de navegación offline con la posición actual del teléfono,
 * el destino APRS en su última posición conocida, rumbo y distancia en línea recta.
 */
public class NavigationActivity extends AppCompatActivity {
    public static final String EXTRA_CALLSIGN = "callsign";
    /** Destino elegido con la chincheta (sin estación: no se consulta nada por radio). */
    public static final String EXTRA_LAT = "lat";
    public static final String EXTRA_LON = "lon";
    private static final String PIN_NAME = "Chincheta";
    private static final double PHONE_STEP_KM = 0.008;
    private static final int PHONE_MAX_POINTS = 2000;
    /** Consulta APRS dirigida que pide a la estación que devuelva su posición. */
    private static final String POSITION_QUERY = "?APRSP";
    private static final long QUERY_INTERVAL_MS = 5 * 60 * 1000L;
    /** Una posición del GPS del móvil más vieja que esto ya no cuenta como «actual». */
    private static final long PHONE_FIX_MAX_AGE_MS = 60 * 1000L;
    /** Precisión máxima (m) para fiarse del GPS del móvil frente al del tracker. */
    private static final float PHONE_FIX_MAX_ACCURACY_M = 50f;
    /** Una posición del tracker de hace menos de esto se considera reciente. */
    private static final long TRACKER_FIX_FRESH_MS = 3 * 60 * 1000L;
    /** Evita repetir la consulta si la pantalla se reanuda brevemente (p. ej. diálogo de permisos). */
    private static final long QUERY_MIN_REENTRY_MS = 30 * 1000L;

    private ActivityNavigationBinding binding;
    private NodeRepository repository;
    private OfflineMapManager mapManager;
    private ConnectionController controller;
    private MapView mapView;
    private NavigationOverlay overlay;
    private LocationManager locationManager;
    private String callsign;
    private AprsNode target;
    private boolean pinTarget;
    /** Recorrido del teléfono mientras «Rastreo» está abierto, por si no hay ruta del tracker. */
    private final List<GeoPoint> phonePath = new ArrayList<>();
    private Location currentLocation;
    private boolean autoFit = true;
    private boolean detailsOpen;
    private AprsNode own;
    /** Último encuadre aplicado {zoom, lat, lon}, para no repintar por el temblor del GPS. */
    private double[] fitted;
    private CompassSensor compass;
    /** Rumbo magnético del teléfono; NaN si no hay sensor o aún no ha dado datos. */
    private float magneticHeading = Float.NaN;
    private boolean compassNeedsCalibration;
    private long lastQueryAttemptAt;
    private long lastReplyShownAt;
    private long lastPingShownAt;
    private final Runnable hideTag = () -> {
        if (binding != null) binding.navPingLabel.setVisibility(View.GONE);
    };
    private final ConnectionController.Listener replyListener = new ConnectionController.Listener() {
        @Override
        public void onConnectionChanged(es.aprsnavigator.app.model.ConnectionSnapshot s) {
            handler.post(() -> {
                if (binding == null || target == null || pinTarget) return;
                if (s.queryPingAt > lastPingShownAt) {
                    lastPingShownAt = s.queryPingAt;
                    String mine = controller.getOwnCallsign().trim();
                    showTag(mine.isEmpty() ? "PING" : "PING  " + mine, 0xFF1565C0, 0xFFFFFFFF);
                }
                if (s.queryReplyAt > lastReplyShownAt) {
                    lastReplyShownAt = s.queryReplyAt;
                    if (s.queryReplyFrom == null || !s.queryReplyFrom.equalsIgnoreCase(target.callsign)) return;
                    // PONG con la calidad de la señal de vuelta (si el tracker la informa) y su color.
                    StringBuilder sb = new StringBuilder("PONG  ").append(target.callsign);
                    if (!Double.isNaN(s.queryReplySnr)) sb.append(String.format(Locale.ROOT, "  SNR %.1f dB", s.queryReplySnr));
                    if (!Double.isNaN(s.queryReplyRssi)) sb.append(String.format(Locale.ROOT, "  RSSI %.0f dBm", s.queryReplyRssi));
                    switch (es.aprsnavigator.app.aprs.SignalQuality.rate(s.queryReplySnr, s.queryReplyRssi)) {
                        case GOOD: showTag(sb.toString(), 0xFF2E7D32, 0xFFFFFFFF); break;
                        case FAIR: showTag(sb.toString(), 0xFFFBC02D, 0xFF000000); break;
                        case POOR: showTag(sb.toString(), 0xFFC62828, 0xFFFFFFFF); break;
                        // Contestó, pero sin dato de calidad (por ejemplo, vía digipeater).
                        default: showTag(sb.toString(), 0xFF1565C0, 0xFFFFFFFF); break;
                    }
                }
            });
        }

        @Override
        public void onLog(String line) {
        }
    };

    /** Etiqueta bajo los indicadores durante tres segundos: PING al transmitir, PONG al contestar el destino. */
    private void showTag(String text, int color, int textColor) {
        binding.navPingLabel.setText(text);
        binding.navPingLabel.setTextColor(textColor);
        binding.navPingLabel.getBackground().mutate().setTint(color);
        binding.navPingLabel.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideTag);
        handler.postDelayed(hideTag, 3000L);
    }
    private long lastQuerySentAt;
    private boolean lastQuerySent;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable queryRunnable = new Runnable() {
        @Override
        public void run() {
            if (binding == null) return;
            attemptPositionQuery();
            handler.postDelayed(this, QUERY_INTERVAL_MS);
        }
    };

    /** Revisa cada 2 s si el GPS del móvil sigue dando posición, para el cartel y el respaldo del tracker. */
    private boolean lastPhoneFixFresh = true;
    private final Runnable gpsWatch = new Runnable() {
        @Override
        public void run() {
            if (binding == null) return;
            boolean fresh = phoneFixFresh();
            if (fresh != lastPhoneFixFresh) {
                lastPhoneFixFresh = fresh;
                updateNavigation();
            }
            updateGpsCard();
            handler.postDelayed(this, 2000L);
        }
    };

    private final LocationListener locationListener = new LocationListener() {
        @Override
        public void onLocationChanged(@NonNull Location location) {
            if (currentLocation == null || location.getTime() >= currentLocation.getTime() - 1500L) {
                currentLocation = location;
                recordPhonePath(location);
                updateNavigation();
            }
        }
    };

    private final NodeRepository.Listener repositoryListener = () -> handler.post(this::onRepositoryChanged);

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                if (hasLocationPermission()) {
                    startLocationUpdates();
                }
                updateNavigation();
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        binding = ActivityNavigationBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        ScreenExtras.foxHunt(this);
        applyWindowInsets();

        AprsApp app = (AprsApp) getApplication();
        repository = app.getNodeRepository();
        mapManager = app.getMapManager();
        controller = app.getConnectionController();

        callsign = getIntent().getStringExtra(EXTRA_CALLSIGN);
        pinTarget = getIntent().hasExtra(EXTRA_LAT);
        if (pinTarget) {
            callsign = PIN_NAME;
            target = new AprsNode();
            target.callsign = PIN_NAME;
            target.lat = getIntent().getDoubleExtra(EXTRA_LAT, 0);
            target.lon = getIntent().getDoubleExtra(EXTRA_LON, 0);
            target.hasPosition = true;
        } else {
            target = callsign == null ? null : repository.getNode(callsign);
        }
        if (target == null || !target.isPositioned()) {
            Toast.makeText(this, R.string.nav_target_missing, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);

        compass = new CompassSensor(this, (heading, needsCalibration) -> {
            magneticHeading = heading;
            compassNeedsCalibration = needsCalibration;
            updateDirection();
        });

        setupMap();
        setupUi();
        if (!hasLocationPermission()) {
            requestLocationPermission();
        }
        updateNavigation();
    }

    private void applyWindowInsets() {
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(true);
        controller.setAppearanceLightNavigationBars(true);
        View root = binding.getRoot();
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
    }

    private void setupMap() {
        Context ctx = this;
        mapView = UiUtils.createOfflineMap(ctx, mapManager, 17.8);
        FrameLayout container = binding.navMapContainer;
        container.addView(mapView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        overlay = new NavigationOverlay(ctx);
        mapView.getOverlays().add(overlay);
        mapView.getController().setZoom(12.0);
        mapView.getController().setCenter(new GeoPoint(target.lat, target.lon));
        mapView.addOnFirstLayoutListener((v, left, top, right, bottom) -> fitToPoints());
        // Las tarjetas cambian de alto con la información y el teléfono puede girar.
        View.OnLayoutChangeListener refit = (v, l, t, r, b, ol, ot, or, ob) -> {
            if (autoFit && (r - l != or - ol || b - t != ob - ot)) v.post(this::fitToPoints);
        };
        mapView.addOnLayoutChangeListener(refit);
        binding.navTopBar.addOnLayoutChangeListener(refit);
        binding.navBottomCard.addOnLayoutChangeListener(refit);

        mapView.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
                autoFit = false;
                updateCenterButton();
            }
            return false;
        });
    }

    private void setupUi() {
        binding.btnNavBack.setOnClickListener(v -> finish());
        binding.btnNavZoomIn.setOnClickListener(v -> {
            releaseFit();
            mapView.getController().zoomIn();
        });
        binding.btnNavZoomOut.setOnClickListener(v -> {
            releaseFit();
            mapView.getController().zoomOut();
        });
        binding.btnNavCenter.setOnClickListener(v -> {
            autoFit = true;
            updateCenterButton();
            fitToPoints();
        });
        binding.btnNavBeacon.setOnClickListener(v -> UiUtils.sendBeacon(this));
        binding.btnNavPermission.setOnClickListener(v -> requestLocationPermission());
        binding.navSummary.setOnClickListener(v -> {
            detailsOpen = !detailsOpen;
            showDetails();
        });
        showDetails();
    }

    /** La ficha del destino queda plegada en una línea para dejar ver el mapa. */
    private void showDetails() {
        binding.navDetails.setVisibility(detailsOpen ? View.VISIBLE : View.GONE);
        binding.navExpand.setText(detailsOpen ? R.string.nav_less : R.string.nav_more);
    }

    /** El usuario toma el control del encuadre; la mira lo devuelve al automático. */
    private void releaseFit() {
        autoFit = false;
        updateCenterButton();
    }

    private void updateCenterButton() {
        if (binding == null) return;
        int color = ContextCompat.getColor(this, autoFit ? R.color.primary : R.color.on_surface_variant);
        binding.btnNavCenter.setColorFilter(color);
    }

    // ------------------------------------------------------------------
    // Ubicación (GPS del teléfono; funciona sin internet)
    // ------------------------------------------------------------------

    private boolean hasLocationPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestLocationPermission() {
        permissionLauncher.launch(new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
        });
    }

    private void startLocationUpdates() {
        if (!ChipActions.mobileEnabled(this) || !hasLocationPermission() || locationManager == null) return;
        try {
            if (currentLocation == null) {
                for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
                    if (!LocationManager.PASSIVE_PROVIDER.equals(provider) && !locationManager.isProviderEnabled(provider)) continue;
                    Location last = locationManager.getLastKnownLocation(provider);
                    if (last != null && (currentLocation == null || last.getTime() > currentLocation.getTime())) {
                        currentLocation = last;
                    }
                }
            }
            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locationListener, Looper.getMainLooper());
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2000L, 0f, locationListener, Looper.getMainLooper());
            }
        } catch (SecurityException ignored) {
            // el diálogo de permisos volverá a mostrarse si es necesario
        }
    }

    /** true si el GPS del móvil está activo en la app y ha dado una posición reciente. */
    private boolean phoneFixFresh() {
        return ChipActions.mobileEnabled(this) && hasLocationPermission() && currentLocation != null
                && System.currentTimeMillis() - currentLocation.getTime() <= PHONE_FIX_MAX_AGE_MS;
    }

    /**
     * Nuestra posición: la del GPS del móvil si es reciente; si no, la última del tracker (la app
     * debe servir sin red ni GPS del móvil) y, como último recurso, la última del móvil aunque sea vieja.
     */
    private Location here() {
        Location phone = phoneFixFresh() ? currentLocation : null;
        Location tracker = trackerLocation();
        long now = System.currentTimeMillis();
        // El GPS del móvil, si da posición reciente y precisa, manda: se actualiza cada segundo.
        if (phone != null && (!phone.hasAccuracy() || phone.getAccuracy() <= PHONE_FIX_MAX_ACCURACY_M)) return phone;
        // Si el móvil es impreciso, gana el tracker solo si su posición es reciente.
        if (tracker != null && now - tracker.getTime() <= TRACKER_FIX_FRESH_MS) return tracker;
        if (phone != null) return phone;
        if (tracker != null) return tracker;
        return currentLocation;
    }

    /** Última posición del GPS del tracker (la de nuestro nodo), o null si no la hay. */
    private Location trackerLocation() {
        String mine = controller.getOwnCallsign().trim().toUpperCase(Locale.ROOT);
        AprsNode node = mine.isEmpty() ? null : repository.getNode(mine);
        if (node == null || !node.isPositioned()) return null;
        Location fromTracker = new Location(TRACKER_PROVIDER);
        fromTracker.setLatitude(node.lat);
        fromTracker.setLongitude(node.lon);
        fromTracker.setTime(node.lastPositionTime);
        return fromTracker;
    }

    private static final String TRACKER_PROVIDER = "tracker";

    /** Cartel «Buscando señal GPS» mientras el móvil no da posición; avisa de que se usa la del tracker. */
    private void updateGpsCard() {
        if (binding == null) return;
        boolean fresh = phoneFixFresh();
        binding.navGpsCard.setVisibility(fresh ? View.GONE : View.VISIBLE);
        if (fresh) return;
        Location here = here();
        boolean tracker = here != null && TRACKER_PROVIDER.equals(here.getProvider());
        binding.navGpsCard.setText(tracker
                ? getString(R.string.nav_gps_searching_card) + "\n" + getString(R.string.nav_gps_using_tracker)
                : getString(R.string.nav_gps_searching_card));
    }

    private void stopLocationUpdates() {
        if (locationManager == null) return;
        try {
            locationManager.removeUpdates(locationListener);
        } catch (Exception ignored) {
            // nada
        }
    }

    // ------------------------------------------------------------------
    // Cálculo y pintado de rumbo/distancia
    // ------------------------------------------------------------------

    private void onRepositoryChanged() {
        if (binding == null) return;
        if (pinTarget) {
            updateNavigation();
            return;
        }
        AprsNode fresh = callsign == null ? null : repository.getNode(callsign);
        if (fresh == null || !fresh.isPositioned()) {
            Toast.makeText(this, R.string.nav_target_missing, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        target = fresh;
        updateNavigation();
    }

    @SuppressLint("Range")
    private void updateNavigation() {
        if (binding == null || target == null) return;
        long now = System.currentTimeMillis();
        NodeRole role = target.role == null ? NodeRole.UNKNOWN : target.role;
        String roleText = role.label;
        if (target.lastPath != null && !target.lastPath.isEmpty()) roleText += " · vía " + target.lastPath;
        if (pinTarget) roleText = getString(R.string.nav_pin_role);
        binding.navTargetCallsign.setText(target.callsign);
        binding.navTargetRole.setText(roleText);
        binding.navTargetCoords.setText(GeoUtils.formatLat(target.lat) + " · " + GeoUtils.formatLon(target.lon));
        // El «QTH: lat, lon» repite las coordenadas que ya se muestran.
        String comment = target.comment == null ? "" : target.comment
                .replaceAll("(?i)(iGate\\s+)?QTH:?\\s*-?\\d+\\.\\d+[,\\s]+-?\\d+\\.\\d+", "").trim();
        binding.navTargetComment.setText(comment);
        binding.navTargetComment.setVisibility(comment.isEmpty() ? View.GONE : View.VISIBLE);

        boolean permission = hasLocationPermission();
        binding.btnNavPermission.setVisibility(permission ? View.GONE : View.VISIBLE);
        GeoPoint targetPoint = new GeoPoint(target.lat, target.lon);

        Location me = here();
        if (me != null) {
            double distanceKm = GeoUtils.haversineKm(me.getLatitude(), me.getLongitude(),
                    target.lat, target.lon);
            binding.navDistance.setText(GeoUtils.formatDistance(distanceKm));
            String coord = GeoUtils.formatCoord(me.getLatitude(), me.getLongitude());
            if (TRACKER_PROVIDER.equals(me.getProvider())) {
                binding.navMyLocation.setText(getString(R.string.nav_my_location_tracker, coord));
            } else if (me.hasAccuracy()) {
                binding.navMyLocation.setText(getString(R.string.nav_my_location, coord,
                        Math.round(me.getAccuracy())));
            } else {
                binding.navMyLocation.setText(getString(R.string.nav_my_location_no_accuracy, coord));
            }
        } else {
            binding.navDistance.setText(R.string.nav_distance_unknown);
            binding.navMyLocation.setText(permission ? R.string.nav_gps_waiting_hint : R.string.nav_no_location_permission);
        }
        if (pinTarget) {
            binding.navGoal.setText(R.string.nav_pin_goal);
        } else {
            binding.navGoal.setText(getString(R.string.nav_goal, target.callsign) + " · "
                    + getString(R.string.nav_last_packet,
                    UiUtils.formatLastPacketTime(this, target.lastSeen, now),
                    UiUtils.timeAgo(this, target.lastSeen, now)));
        }

        String mine = controller.getOwnCallsign().trim().toUpperCase(Locale.ROOT);
        own = mine.isEmpty() || mine.equalsIgnoreCase(target.callsign) ? null : repository.getNode(mine);
        overlay.setOwn(null); // un solo punto: el de here()
        overlay.setRoute(route(mine));
        updateDirection();
        updateQueryStatus();

        if (autoFit) fitToPoints();
    }

    /** Ruta recorrida: la del tracker (como en Navegar) o, si no la hay, la del teléfono. */
    private List<GeoPoint> route(String mine) {
        List<GeoPoint> points = new ArrayList<>();
        if (!mine.isEmpty()) {
            for (AprsPosition p : TrackGeometry.recentPath(
                    TrackGeometry.pathWithCurrent(repository.getNode(mine), repository.getTrack(mine)),
                    TrackGeometry.RECENT_WINDOW_MS, TrackGeometry.RECENT_MAX_POINTS)) {
                points.add(new GeoPoint(p.lat, p.lon));
            }
        }
        return points.size() > 1 ? points : new ArrayList<>(phonePath);
    }

    private void recordPhonePath(Location location) {
        if (!LocationManager.GPS_PROVIDER.equals(location.getProvider())) return;
        if (location.hasAccuracy() && location.getAccuracy() > 30f) return;
        if (!phonePath.isEmpty()) {
            GeoPoint last = phonePath.get(phonePath.size() - 1);
            if (GeoUtils.haversineKm(last.getLatitude(), last.getLongitude(),
                    location.getLatitude(), location.getLongitude()) < PHONE_STEP_KM) return;
        }
        phonePath.add(new GeoPoint(location.getLatitude(), location.getLongitude()));
        if (phonePath.size() > PHONE_MAX_POINTS) phonePath.remove(0);
    }

    /**
     * Flecha y texto de dirección. Con brújula la flecha señala hacia dónde ir respecto a como
     * se sostiene el teléfono; sin ella, respecto al norte (arriba del mapa).
     */
    private void updateDirection() {
        if (binding == null || target == null || mapView == null) return;
        boolean permission = hasLocationPermission();
        Location here = here();
        float heading = Float.NaN;
        if (!Float.isNaN(magneticHeading)) {
            float declination = here == null ? 0f : new GeomagneticField((float) here.getLatitude(),
                    (float) here.getLongitude(), (float) here.getAltitude(),
                    System.currentTimeMillis()).getDeclination();
            heading = CompassMath.normalize(magneticHeading + declination);
        }
        GeoPoint userPoint = null;
        float userArrow = heading;
        if (here == null) {
            binding.navDirection.setText(permission
                    ? R.string.nav_searching_location : R.string.nav_no_location_permission);
            binding.navDirectionIcon.setRotation(0f);
        } else {
            userPoint = new GeoPoint(here.getLatitude(), here.getLongitude());
            // Sin brújula, la flecha del mapa sigue el rumbo de marcha del GPS.
            if (Float.isNaN(userArrow) && here.hasBearing()) userArrow = here.getBearing();
            double bearing = GeoUtils.bearingDeg(here.getLatitude(), here.getLongitude(),
                    target.lat, target.lon);
            String absolute = getString(R.string.nav_direction_line,
                    ((int) Math.round(bearing)) % 360, GeoUtils.compassPoint(bearing));
            if (Float.isNaN(heading)) {
                binding.navDirection.setText(absolute);
                binding.navDirectionIcon.setRotation((float) bearing);
            } else {
                float turn = CompassMath.turn(heading, (float) bearing);
                int degrees = Math.round(Math.abs(turn));
                String hint = degrees <= 15 ? getString(R.string.nav_turn_ahead)
                        : getString(turn > 0 ? R.string.nav_turn_right : R.string.nav_turn_left, degrees);
                String text = hint + " \u00b7 " + absolute;
                if (compassNeedsCalibration) text += "\n" + getString(R.string.nav_calibrate);
                binding.navDirection.setText(text);
                binding.navDirectionIcon.setRotation(turn);
            }
        }
        overlay.setData(userPoint, userArrow, target);
        mapView.invalidate();
    }

    /**
     * Encuadra lo más grande posible el destino y nuestra estación (y la posición del
     * teléfono, que es el origen de la distancia) en la parte del mapa libre de tarjetas.
     */
    private void fitToPoints() {
        if (mapView == null || binding == null || target == null || !mapView.isLayoutOccurred()) return;
        List<GeoPoint> points = new ArrayList<>();
        points.add(new GeoPoint(target.lat, target.lon));
        Location me = here();
        if (me != null) points.add(new GeoPoint(me.getLatitude(), me.getLongitude()));
        double minLat = 90.0;
        double maxLat = -90.0;
        double minLon = 180.0;
        double maxLon = -180.0;
        for (GeoPoint p : points) {
            minLat = Math.min(minLat, p.getLatitude());
            maxLat = Math.max(maxLat, p.getLatitude());
            minLon = Math.min(minLon, p.getLongitude());
            maxLon = Math.max(maxLon, p.getLongitude());
        }

        double maxZoom = mapView.getMaxZoomLevel();
        // No pedir más de lo que se puede ampliar desde el detalle guardado (5 niveles).
        for (GeoPoint p : points) {
            int stored = mapManager.getMaxStoredZoom(p.getLatitude(), p.getLongitude());
            if (stored >= 0) maxZoom = Math.min(maxZoom, stored + 5);
        }

        int width = mapView.getWidth();
        int height = mapView.getHeight();
        int side = UiUtils.dp(this, 40);
        int top = binding.navIndicators.getBottom() + UiUtils.dp(this, 32);
        int bottom = height - binding.navBottomCard.getTop() + UiUtils.dp(this, 32);
        // En apaisado las tarjetas casi tapan el mapa: se dejan márgenes mínimos.
        if (height - top - bottom < height / 4) {
            top = height * 3 / 8;
            bottom = height * 3 / 8;
        }
        double[] fit = TileMath.fitBounds(minLat, minLon, maxLat, maxLon, width, height,
                side, top, side + UiUtils.dp(this, 44), bottom, maxZoom);
        if (fit == null) return;
        double zoom = Math.max(mapView.getMinZoomLevel(), fit[0]);
        if (fitted != null && Math.abs(fitted[0] - zoom) < 0.05
                && GeoUtils.haversineKm(fitted[1], fitted[2], fit[1], fit[2]) < 0.015
                && Math.abs(mapView.getZoomLevelDouble() - zoom) < 0.05
                && GeoUtils.haversineKm(mapView.getMapCenter().getLatitude(),
                        mapView.getMapCenter().getLongitude(), fit[1], fit[2]) < 0.015) {
            return;
        }
        fitted = new double[]{zoom, fit[1], fit[2]};
        mapView.getController().setZoom(zoom);
        mapView.getController().setCenter(new GeoPoint(fit[1], fit[2]));
    }

    // ------------------------------------------------------------------
    // Consulta de posición ?APRSP (solo mientras «Rastreo» está activo)
    // ------------------------------------------------------------------

    private void startQueryLoop() {
        handler.removeCallbacks(queryRunnable);
        if (target == null || pinTarget) return;
        long now = System.currentTimeMillis();
        long elapsed = lastQueryAttemptAt == 0 ? Long.MAX_VALUE : now - lastQueryAttemptAt;
        if (elapsed >= QUERY_MIN_REENTRY_MS) {
            attemptPositionQuery();
            handler.postDelayed(queryRunnable, QUERY_INTERVAL_MS);
        } else {
            // Reanudación breve (permiso, diálogo…): no duplicar; mantener el ciclo de 5 min.
            long delay = Math.max(1000L, QUERY_INTERVAL_MS - elapsed);
            handler.postDelayed(queryRunnable, delay);
        }
        updateQueryStatus();
    }

    private void stopQueryLoop() {
        handler.removeCallbacks(queryRunnable);
    }

    private void attemptPositionQuery() {
        if (target == null || pinTarget) return;
        lastQueryAttemptAt = System.currentTimeMillis();
        lastQuerySent = controller.sendAprsMessage(target.callsign, POSITION_QUERY);
        if (lastQuerySent) lastQuerySentAt = lastQueryAttemptAt;
        updateQueryStatus();
    }

    private void updateQueryStatus() {
        if (binding == null || target == null) return;
        binding.navQueryStatus.setVisibility(pinTarget ? View.GONE : View.VISIBLE);
        if (lastQueryAttemptAt == 0) {
            binding.navQueryStatus.setText(getString(R.string.nav_query_pending, target.callsign));
        } else if (lastQuerySent) {
            binding.navQueryStatus.setText(getString(R.string.nav_query_sent, target.callsign,
                    UiUtils.formatClockTime(lastQuerySentAt)));
        } else {
            binding.navQueryStatus.setText(getString(R.string.nav_query_failed, target.callsign));
        }
    }

    // ------------------------------------------------------------------
    // Ciclo de vida
    // ------------------------------------------------------------------

    @Override
    protected void onResume() {
        super.onResume();
        repository.addListener(repositoryListener);
        lastReplyShownAt = controller.getSnapshot().queryReplyAt;
        lastPingShownAt = controller.getSnapshot().queryPingAt;
        controller.addListener(replyListener);
        if (mapView != null) mapView.onResume();
        handler.post(gpsWatch);
        if (hasLocationPermission()) startLocationUpdates();
        updateNavigation();
        if (compass != null) compass.start();
        startQueryLoop();
    }

    @Override
    protected void onPause() {
        // Al salir de «Rastreo» se detienen las consultas ?APRSP y se dejan de esperar respuestas.
        stopQueryLoop();
        if (compass != null) compass.stop();
        magneticHeading = Float.NaN;
        if (controller != null) controller.cancelPendingPositionQueries();
        super.onPause();
        handler.removeCallbacks(gpsWatch);
        if (controller != null) controller.removeListener(replyListener);
        repository.removeListener(repositoryListener);
        stopLocationUpdates();
        if (mapView != null) mapView.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (mapView != null) {
            mapView.onDetach();
            mapView = null;
        }
        binding = null;
        super.onDestroy();
    }
}
