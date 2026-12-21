package es.aprsnavigator.app.ui;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.R;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.databinding.ActivityMainBinding;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.service.ConnectionController;

/** Actividad única con navegación inferior: Mapa, Nodos, Mapas y Equipo. */
public class MainActivity extends AppCompatActivity {
    public static final String TAG_MAP = "tab_map";
    public static final String TAG_NODES = "tab_nodes";
    public static final String TAG_MAPS = "tab_maps";
    public static final String TAG_CONNECTION = "tab_connection";

    private ActivityMainBinding binding;
    private MapFragment mapFragment;
    private NodesFragment nodesFragment;
    private MapsFragment mapsFragment;
    private ConnectionFragment connectionFragment;
    private Fragment active;
    private int currentTab = R.id.nav_map;

    private ConnectionController controller;
    private boolean autoConnectInProgress;
    private boolean autoConnectSuppressed;
    private List<String> autoConnectEssential = new ArrayList<>();

    private final ActivityResultLauncher<String[]> autoConnectPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                autoConnectInProgress = false;
                boolean ok = true;
                for (String p : autoConnectEssential) {
                    if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                        ok = false;
                        break;
                    }
                }
                autoConnectEssential = new ArrayList<>();
                if (!ok) {
                    autoConnectSuppressed = true;
                    Toast.makeText(this, "Permiso de Bluetooth necesario para conectar al tracker",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                controller.connect();
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AprsApp app = (AprsApp) getApplication();
        controller = app.getConnectionController();
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        applyWindowInsets();

        FragmentManager fm = getSupportFragmentManager();
        if (savedInstanceState != null) {
            // Se recrea tras muerte del proceso: se parte de cero para no duplicar fragmentos.
            for (Fragment f : new ArrayList<>(fm.getFragments())) {
                fm.beginTransaction().remove(f).commitNow();
            }
        }
        mapFragment = new MapFragment();
        nodesFragment = new NodesFragment();
        mapsFragment = new MapsFragment();
        connectionFragment = new ConnectionFragment();
        active = mapFragment;
        currentTab = R.id.nav_map;
        fm.beginTransaction()
                .add(R.id.fragment_container, connectionFragment, TAG_CONNECTION).hide(connectionFragment)
                .add(R.id.fragment_container, mapsFragment, TAG_MAPS).hide(mapsFragment)
                .add(R.id.fragment_container, nodesFragment, TAG_NODES).hide(nodesFragment)
                .add(R.id.fragment_container, mapFragment, TAG_MAP)
                .commitNow();

        binding.bottomNav.setOnItemSelectedListener(item -> {
            switchTab(item.getItemId());
            return true;
        });
        binding.bottomNav.setSelectedItemId(R.id.nav_map);

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (currentTab != R.id.nav_map) {
                    binding.bottomNav.setSelectedItemId(R.id.nav_map);
                } else if (mapFragment != null && mapFragment.handleBack()) {
                    // La búsqueda estaba abierta y se ha cerrado.
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        maybeAutoConnect();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Si el usuario canceló o denegó algo, no se insiste hasta la próxima apertura.
        autoConnectSuppressed = false;
    }

    // ------------------------------------------------------------------
    // Selección manual del tracker Bluetooth
    // ------------------------------------------------------------------

    /**
     * Al abrir la app:
     * - Si no hay tracker BLE elegido, no se conecta nada: se abre la pestaña Equipo y
     *   se muestra la lista de dispositivos para que el usuario elija uno e introduzca
     *   su indicativo y SSID.
     * - Si ya hay un tracker BLE guardado, se conecta a ese (nunca elige otro solo).
     */
    private void maybeAutoConnect() {
        if (controller == null || autoConnectInProgress || autoConnectSuppressed) return;
        if (isFinishing() || isDestroyed()) return;

        String savedMac = AppPrefs.getBleMac(this);
        if (savedMac == null || savedMac.isEmpty()) {
            // Sin tracker configurado: abrir Equipo y lanzar el escaneo manual una sola vez.
            autoConnectSuppressed = true;
            binding.bottomNav.setSelectedItemId(R.id.nav_connection);
            binding.getRoot().post(() -> {
                if (connectionFragment != null && !isFinishing() && !isDestroyed()) {
                    connectionFragment.startManualTrackerSetup();
                }
            });
            return;
        }

        // Con tracker guardado: conectar solo a ese dispositivo.
        if (!AppPrefs.SOURCE_BLE.equals(AppPrefs.getSourceType(this))) return;
        ConnectionSnapshot s = controller.getSnapshot();
        if (s.isActive() || controller.isDesired()) return;

        List<String> essential = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            essential.add(Manifest.permission.BLUETOOTH_SCAN);
            essential.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            essential.add(Manifest.permission.ACCESS_FINE_LOCATION);
            essential.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        LinkedHashSet<String> needed = new LinkedHashSet<>();
        for (String p : essential) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                needed.add(p);
            }
        }
        if (Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!needed.isEmpty()) {
            autoConnectInProgress = true;
            autoConnectEssential = essential;
            autoConnectPermissionLauncher.launch(needed.toArray(new String[0]));
            return;
        }
        controller.connect();
    }

    private void applyWindowInsets() {
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(true);
        controller.setAppearanceLightNavigationBars(true);
        View root = binding.getRoot();
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            Insets ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return WindowInsetsCompat.CONSUMED;
        });
    }

    private void switchTab(int itemId) {
        Fragment target;
        if (itemId == R.id.nav_nodes) {
            target = nodesFragment;
        } else if (itemId == R.id.nav_maps) {
            target = mapsFragment;
        } else if (itemId == R.id.nav_connection) {
            target = connectionFragment;
        } else {
            itemId = R.id.nav_map;
            target = mapFragment;
        }
        currentTab = itemId;
        if (target != active) {
            getSupportFragmentManager().beginTransaction().hide(active).show(target).commitNow();
            active = target;
        }
        if (target == mapsFragment) mapsFragment.onTabShown();
        else if (target == mapFragment) mapFragment.onTabShown();
        else if (target == nodesFragment) nodesFragment.onTabShown();
        else if (target == connectionFragment) connectionFragment.onTabShown();
    }

    public void openTab(int itemId) {
        binding.bottomNav.setSelectedItemId(itemId);
    }

    public void openConnectionTab() {
        openTab(R.id.nav_connection);
    }

    public void openNodeOnMap(String callsign) {
        openTab(R.id.nav_map);
        if (mapFragment != null) mapFragment.selectNodeByCallsign(callsign, true);
    }

    public MapFragment getMapFragment() {
        return mapFragment;
    }
}
