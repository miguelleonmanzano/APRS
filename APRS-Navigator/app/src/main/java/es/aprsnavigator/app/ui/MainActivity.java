package es.aprsnavigator.app.ui;

import android.Manifest;
import android.content.Intent;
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

import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.tabs.TabLayout;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.R;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.databinding.ActivityMainBinding;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.service.ConnectionController;

/** Actividad única: el mapa y, desde su menú, Mensajes, Tráfico, Mapas y Configuración. */
public class MainActivity extends AppCompatActivity {
    public static final String TAG_MAP = "tab_map";
    public static final String TAG_NODES = "tab_nodes";
    public static final String TAG_MAPS = "tab_maps";
    public static final String TAG_CONNECTION = "tab_connection";
    public static final String TAG_MESSAGES = "tab_messages";
    /** Indicativo cuyo chat hay que abrir (desde el aviso de un mensaje). */
    public static final String EXTRA_CHAT = "chat";

    private ActivityMainBinding binding;
    private MapFragment mapFragment;
    private NodesFragment nodesFragment;
    private MapsFragment mapsFragment;
    private ConnectionFragment connectionFragment;
    private MessagesFragment messagesFragment;
    private Fragment active;
    private int currentTab = R.id.nav_map;

    private ConnectionController controller;
    private boolean autoConnectInProgress;
    private boolean autoConnectSuppressed;
    /** La configuración del tracker se ofrece una sola vez, no al volver de cada pantalla. */
    private static boolean trackerSetupOffered;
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
                connectRememberedTracker();
            });

    /** Se intenta una sola vez por apertura, no al volver del Navegador u otra pantalla. */
    private boolean autoConnectDone;

    private final ConnectionController.Listener autoConnectListener = new ConnectionController.Listener() {
        @Override
        public void onConnectionChanged(ConnectionSnapshot snapshot) {
            showAutoConnectFailure();
        }

        @Override
        public void onLog(String line) {
            // El registro se ve en Configuración.
        }
    };

    private void connectRememberedTracker() {
        autoConnectDone = true;
        StartupPicker.show(this);
    }

    /** Pide indicativo y SSID de un tracker elegido en el selector de inicio. */
    void promptTrackerSetup(es.aprsnavigator.app.service.BleScanner.Item item) {
        if (!isFinishing() && !isDestroyed()) connectionFragment.promptTrackerConfig(item);
    }

    /**
     * Aviso de que la app ha conectado sola con el equipo de siempre. Es toda la interfaz que
     * ve quien no tiene ninguna duda que resolver; «Cambiar» abre la lista de equipos.
     */
    void showConnectingBar(String deviceName) {
        if (isFinishing() || isDestroyed()) return;
        Snackbar.make(binding.getRoot(), getString(R.string.startup_connecting_bar, deviceName),
                        Snackbar.LENGTH_LONG)
                .setAction(R.string.btn_change, v -> StartupPicker.choose(this))
                .show();
    }

    private void showAutoConnectFailure() {
        if (isFinishing() || isDestroyed()) return;
        String reason = controller.consumeAutoConnectFailure();
        if (reason == null) return;
        // Directo al emparejamiento, con la lista de dispositivos visibles.
        Toast.makeText(this, reason, Toast.LENGTH_LONG).show();
        openConnectionTab();
        binding.getRoot().post(() -> {
            if (!isFinishing() && !isDestroyed()) connectionFragment.startManualTrackerSetup();
        });
    }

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
        messagesFragment = new MessagesFragment();
        active = mapFragment;
        currentTab = R.id.nav_map;
        fm.beginTransaction()
                .add(R.id.fragment_container, connectionFragment, TAG_CONNECTION).hide(connectionFragment)
                .add(R.id.fragment_container, messagesFragment, TAG_MESSAGES).hide(messagesFragment)
                .add(R.id.fragment_container, mapsFragment, TAG_MAPS).hide(mapsFragment)
                .add(R.id.fragment_container, nodesFragment, TAG_NODES).hide(nodesFragment)
                .add(R.id.fragment_container, mapFragment, TAG_MAP)
                .commitNow();

        binding.btnBackMap.setOnClickListener(v -> openTab(R.id.nav_map));
        setupTrafficTabs();

        openChatFrom(getIntent());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (currentTab == R.id.nav_messages && messagesFragment.handleBack()) {
                    // Del chat se vuelve a la lista de conversaciones.
                } else if (currentTab != R.id.nav_map) {
                    openTab(R.id.nav_map);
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
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        openChatFrom(intent);
    }

    private void openChatFrom(Intent intent) {
        ChipActions.handleIntent(this, intent);
        String peer = intent == null ? null : intent.getStringExtra(EXTRA_CHAT);
        if (peer == null) return;
        intent.removeExtra(EXTRA_CHAT);
        openChat(peer);
    }

    public void openChat(String callsign) {
        openTab(R.id.nav_messages);
        messagesFragment.openChat(callsign);
    }

    @Override
    protected void onStart() {
        super.onStart();
        controller.addListener(autoConnectListener);
        maybeAutoConnect();
        showAutoConnectFailure();
    }

    @Override
    protected void onStop() {
        super.onStop();
        controller.removeListener(autoConnectListener);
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
     * - Si ya hay trackers usados antes, se intenta conectar a ellos (el último primero) y,
     *   si no se consigue, se invita a hacerlo en la configuración de dispositivos.
     */
    private void maybeAutoConnect() {
        if (controller == null || autoConnectDone || autoConnectInProgress || autoConnectSuppressed) return;
        if (isFinishing() || isDestroyed()) return;

        String savedMac = AppPrefs.getBleMac(this);
        if (savedMac == null || savedMac.isEmpty()) {
            // Sin tracker configurado: abrir Equipo y lanzar el escaneo manual una sola vez.
            if (trackerSetupOffered) return;
            trackerSetupOffered = true;
            autoConnectSuppressed = true;
            openTab(R.id.nav_connection);
            binding.getRoot().post(() -> {
                if (connectionFragment != null && !isFinishing() && !isDestroyed()) {
                    connectionFragment.startManualTrackerSetup();
                }
            });
            return;
        }

        // Solo trackers con los que ya se ha conectado.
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
        connectRememberedTracker();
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
        } else if (itemId == R.id.nav_messages) {
            target = messagesFragment;
        } else {
            itemId = R.id.nav_map;
            target = mapFragment;
        }
        currentTab = itemId;
        updateTrafficTabs();
        if (target != active) {
            getSupportFragmentManager().beginTransaction().hide(active).show(target).commitNow();
            active = target;
        }
        if (target == mapsFragment) mapsFragment.onTabShown();
        else if (target == mapFragment) mapFragment.onTabShown();
        else if (target == nodesFragment) nodesFragment.onTabShown();
        else if (target == connectionFragment) connectionFragment.onTabShown();
        updateBackBar();
    }

    /** «Mapa» arriba en las demás pantallas; un chat abierto ya tiene su propia flecha. */
    void updateBackBar() {
        boolean show = currentTab != R.id.nav_map
                && !(currentTab == R.id.nav_messages && messagesFragment.isChatOpen());
        binding.btnBackMap.setVisibility(show ? View.VISIBLE : View.GONE);
        updateTrafficTabs();
    }

    public void openTab(int itemId) {
        switchTab(itemId);
    }

    // ------------------------------------------------------------------
    // Sección Tráfico: una pantalla con dos pestañas (Tráfico y Mensajes)
    // ------------------------------------------------------------------

    private static final int TAB_TRAFFIC = 0;
    private static final int TAB_MESSAGES = 1;
    private boolean updatingTrafficTabs;

    /** Botón «Tráfico» de la barra del mapa y entrada del menú ☰. */
    public void openTrafficSection() {
        openTab(R.id.nav_nodes);
    }

    private void setupTrafficTabs() {
        TabLayout tabs = binding.trafficTabs;
        tabs.addTab(tabs.newTab().setText(R.string.tab_nodes));
        tabs.addTab(tabs.newTab().setText(R.string.tab_messages));
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                if (updatingTrafficTabs) return;
                switchTab(tab.getPosition() == TAB_MESSAGES ? R.id.nav_messages : R.id.nav_nodes);
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab tab) {
            }
        });
    }

    /** Las pestañas solo se ven en Tráfico y Mensajes, y no con un chat abierto. */
    private void updateTrafficTabs() {
        boolean inSection = currentTab == R.id.nav_nodes || currentTab == R.id.nav_messages;
        boolean chatOpen = currentTab == R.id.nav_messages && messagesFragment.isChatOpen();
        binding.trafficTabs.setVisibility(inSection && !chatOpen ? View.VISIBLE : View.GONE);
        if (!inSection) return;
        int index = currentTab == R.id.nav_messages ? TAB_MESSAGES : TAB_TRAFFIC;
        TabLayout.Tab tab = binding.trafficTabs.getTabAt(index);
        if (tab != null && !tab.isSelected()) {
            updatingTrafficTabs = true;
            tab.select();
            updatingTrafficTabs = false;
        }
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
