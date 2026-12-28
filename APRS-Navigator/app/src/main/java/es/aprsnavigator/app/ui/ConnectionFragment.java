package es.aprsnavigator.app.ui;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.R;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.data.NodeRepository;
import es.aprsnavigator.app.databinding.FragmentConnectionBinding;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.model.GpsStatusLogic;
import es.aprsnavigator.app.service.BleScanner;
import es.aprsnavigator.app.service.ConnectionController;

/**
 * Pantalla de conexión: elección de fuente APRS, permisos de Bluetooth, escaneo BLE,
 * estado en vivo, registro de actividad y borrado de datos.
 */
public class ConnectionFragment extends Fragment {
    private static final int ACT_NONE = 0;
    private static final int ACT_CONNECT = 1;
    private static final int ACT_SCAN = 2;
    private static final int ACT_REFRESH_DEVICES = 3;

    private FragmentConnectionBinding binding;
    private ConnectionController controller;
    private NodeRepository repository;
    private BleScanner bleScanner;
    private final List<BluetoothDevice> bondedDevices = new ArrayList<>();
    private final List<BleScanner.Item> scanItems = new ArrayList<>();
    private final List<String> scanLabels = new ArrayList<>();
    private ArrayAdapter<String> scanAdapter;
    private AlertDialog scanDialog;
    /** Diálogo de indicativo y SSID de un tracker nuevo; se cierra con la pantalla. */
    private AlertDialog configDialog;
    /** Evita volver a abrir la lista de dispositivos en cada reintento del mismo fallo. */
    private boolean scanOfferedForError;

    private boolean suppressSourceEvents;
    private boolean updatingSpinner;
    private boolean sppPermissionRequested;
    private int pendingAction = ACT_NONE;
    private String[] pendingEssential = new String[0];
    private int actionAfterEnable = ACT_NONE;

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                int action = pendingAction;
                pendingAction = ACT_NONE;
                boolean ok = true;
                for (String p : pendingEssential) {
                    if (!hasPermission(p)) {
                        ok = false;
                        break;
                    }
                }
                pendingEssential = new String[0];
                if (!ok) {
                    if (action == ACT_REFRESH_DEVICES) sppPermissionRequested = false;
                    if (isAdded()) {
                        int msg;
                        if (action == ACT_SCAN) msg = R.string.permission_scan_required;
                        else if (action == ACT_REFRESH_DEVICES) msg = R.string.permission_bluetooth_required;
                        else msg = R.string.permission_denied;
                        Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show();
                    }
                    return;
                }
                continuePendingAction(action);
            });

    private final ActivityResultLauncher<Intent> bluetoothEnableLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                int action = actionAfterEnable;
                actionAfterEnable = ACT_NONE;
                if (result.getResultCode() == Activity.RESULT_OK) {
                    continuePendingAction(action);
                } else if (isAdded() && action != ACT_NONE) {
                    Toast.makeText(requireContext(), R.string.permission_denied, Toast.LENGTH_SHORT).show();
                }
            });

    // Tras elegir un tracker de la lista y conectar, se vuelve al mapa a los 10 s con cuenta atrás.
    private static final int AUTO_LEAVE_SECONDS = 10;
    private final android.os.Handler leaveHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean autoLeaveArmed;
    private int leaveSecondsLeft;
    private final Runnable leaveTick = new Runnable() {
        @Override
        public void run() {
            if (binding == null || !isAdded()) return;
            leaveSecondsLeft--;
            if (leaveSecondsLeft <= 0) {
                stopAutoLeave();
                if (getActivity() instanceof MainActivity) ((MainActivity) getActivity()).openTab(R.id.nav_map);
                return;
            }
            binding.connectionTitle.setText(getString(R.string.connection_title_countdown, leaveSecondsLeft));
            leaveHandler.postDelayed(this, 1000L);
        }
    };

    private void startAutoLeave() {
        if (binding == null || leaveSecondsLeft > 0) return;
        autoLeaveArmed = false;
        leaveSecondsLeft = AUTO_LEAVE_SECONDS;
        binding.connectionTitle.setText(getString(R.string.connection_title_countdown, leaveSecondsLeft));
        leaveHandler.postDelayed(leaveTick, 1000L);
    }

    private void stopAutoLeave() {
        leaveHandler.removeCallbacks(leaveTick);
        leaveSecondsLeft = 0;
        if (binding != null) binding.connectionTitle.setText(R.string.connection_title);
    }

    private final ConnectionController.Listener controllerListener = new ConnectionController.Listener() {
        @Override
        public void onConnectionChanged(ConnectionSnapshot snapshot) {
            if (binding != null) {
                syncSourceFromPrefs();
                updateStatus(snapshot);
                if (snapshot.state == ConnectionSnapshot.State.CONNECTED) {
                    scanOfferedForError = false;
                    if (autoLeaveArmed) startAutoLeave();
                } else if (leaveSecondsLeft > 0 || snapshot.state == ConnectionSnapshot.State.ERROR) {
                    stopAutoLeave();
                    autoLeaveArmed = snapshot.state != ConnectionSnapshot.State.ERROR && autoLeaveArmed;
                }
                if (snapshot.state != ConnectionSnapshot.State.ERROR) scanOfferedForError = false;
                else offerDeviceListAfterFailure();
            }
        }

        @Override
        public void onLog(String line) {
            if (binding != null) updateLog();
        }
    };

    private final NodeRepository.Listener repositoryListener = () -> {
        if (binding != null) updateStatus(controller.getSnapshot());
    };

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AprsApp app = (AprsApp) requireActivity().getApplication();
        controller = app.getConnectionController();
        repository = app.getNodeRepository();
        bleScanner = new BleScanner(requireContext());
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = FragmentConnectionBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Context ctx = requireContext();
        suppressSourceEvents = true;
        String type = AppPrefs.getSourceType(ctx);
        int radioId = R.id.rb_spp;
        if (AppPrefs.SOURCE_BLE.equals(type)) radioId = R.id.rb_ble;
        else if (AppPrefs.SOURCE_TCP.equals(type)) radioId = R.id.rb_tcp;
        binding.sourceGroup.check(radioId);
        binding.tcpHost.setText(AppPrefs.getTcpHost(ctx));
        binding.tcpPort.setText(String.valueOf(AppPrefs.getTcpPort(ctx)));
        binding.switchAutoReconnect.setChecked(AppPrefs.isAutoReconnect(ctx));
        binding.switchAutoFollow.setChecked(AppPrefs.isAutoFollow(ctx));
        suppressSourceEvents = false;

        updateSourceViews(type);
        updateBleSelected();

        binding.sourceGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (suppressSourceEvents) return;
            String newType = sourceTypeForRadio(checkedId);
            AppPrefs.setSourceType(ctx, newType);
            updateSourceViews(newType);
            if (controller.getSnapshot().isActive()) {
                controller.disconnect();
                Toast.makeText(ctx, "Fuente cambiada. Pulsa Conectar para iniciar la nueva.", Toast.LENGTH_SHORT).show();
            }
            if (AppPrefs.SOURCE_SPP.equals(newType)) {
                sppPermissionRequested = false;
                maybeRequestSppListPermission();
            }
        });

        binding.tcpHost.addTextChangedListener(new SimpleTextWatcher(() -> saveTcpConfig()));
        binding.tcpPort.addTextChangedListener(new SimpleTextWatcher(() -> saveTcpConfig()));
        binding.switchAutoReconnect.setOnCheckedChangeListener((button, checked) -> AppPrefs.setAutoReconnect(ctx, checked));
        binding.switchAutoFollow.setOnCheckedChangeListener((button, checked) -> AppPrefs.setAutoFollow(ctx, checked));

        binding.btnConnect.setOnClickListener(v -> {
            ConnectionSnapshot s = controller.getSnapshot();
            if (s.isActive()) {
                controller.disconnect();
                // Al desconectar siempre se ofrecen los dispositivos visibles.
                requestBleScan();
            } else {
                requestConnect();
            }
        });
        binding.btnSppPair.setOnClickListener(v -> openBluetoothSettings());
        binding.btnBleScan.setOnClickListener(v -> requestBleScan());
        binding.btnClearAll.setOnClickListener(v -> confirmClearAll());

        binding.sppSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (updatingSpinner) return;
                int deviceIndex = position - 1;
                if (deviceIndex >= 0 && deviceIndex < bondedDevices.size()) {
                    BluetoothDevice device = bondedDevices.get(deviceIndex);
                    AppPrefs.setSppDevice(requireContext(), device.getAddress(), safeDeviceName(device));
                }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        updateStatus(controller.getSnapshot());
        updateLog();
        loadBondedDevices();
        // Los permisos de Bluetooth se solicitan al abrir la app (conexión automática al
        // tracker) y también desde esta pestaña al buscar dispositivos o conectar.
    }

    /** Refleja en los controles la fuente guardada (p. ej. tras la conexión automática a BLE). */
    private void syncSourceFromPrefs() {
        if (binding == null) return;
        String type = AppPrefs.getSourceType(requireContext());
        if (!type.equals(selectedSourceType())) {
            int radioId = R.id.rb_spp;
            if (AppPrefs.SOURCE_BLE.equals(type)) radioId = R.id.rb_ble;
            else if (AppPrefs.SOURCE_TCP.equals(type)) radioId = R.id.rb_tcp;
            suppressSourceEvents = true;
            binding.sourceGroup.check(radioId);
            suppressSourceEvents = false;
            updateSourceViews(type);
        } else if (AppPrefs.SOURCE_BLE.equals(type)) {
            updateBleSelected();
        }
    }

    // ------------------------------------------------------------------
    // Estado y registro
    // ------------------------------------------------------------------

    private void updateStatus(ConnectionSnapshot s) {
        if (binding == null) return;
        Context ctx = requireContext();
        UiUtils.tintBackground(binding.connDot, UiUtils.statusColor(ctx, s.state));
        String stateText;
        String detail;
        switch (s.state) {
            case CONNECTED:
                // «Conectado · EA5XXX-7 · Bluetooth LE»: el indicativo va antes del tipo de conexión.
                String own = controller.getOwnCallsign().trim();
                String source = own.isEmpty() ? s.sourceLabel
                        : getString(R.string.connection_status_line, own, s.sourceLabel);
                stateText = getString(R.string.connection_status_line,
                        getString(R.string.connection_state_connected), source);
                detail = s.detail == null || s.detail.isEmpty() ? s.sourceLabel : s.detail;
                break;
            case CONNECTING:
                stateText = getString(R.string.connection_state_connecting);
                detail = s.detail == null || s.detail.isEmpty() ? "Iniciando conexión…" : s.detail;
                break;
            case RECONNECTING:
                stateText = getString(R.string.connection_state_reconnecting);
                detail = s.detail == null || s.detail.isEmpty() ? "Reintentando conexión…" : s.detail;
                break;
            case ERROR:
                stateText = getString(R.string.connection_state_error);
                detail = s.lastError == null || s.lastError.isEmpty() ? getString(R.string.permission_denied) : s.lastError;
                break;
            default:
                stateText = getString(R.string.connection_state_disconnected);
                detail = getString(R.string.connection_detail_idle);
                break;
        }
        binding.connState.setText(stateText);
        binding.connDetail.setText(detail);
        int nodes = repository.countNodes();
        int positioned = repository.countPositioned();
        binding.connStats.setText(getString(R.string.connection_packets_and_nodes,
                s.packetCount, nodes, positioned));
        styleConnectButton(s.isActive());
        updateTrackerGps(s);
    }

    /** Satélites del tracker y si tiene posición para poder mandar su baliza. */
    private void updateTrackerGps(ConnectionSnapshot s) {
        if (binding == null) return;
        boolean connected = s.state == ConnectionSnapshot.State.CONNECTED;
        long age = System.currentTimeMillis() - s.trackerGpsStatusAt;
        boolean hasData = connected && s.trackerGpsHasStatus && s.trackerGpsStatusAt > 0
                && age >= 0 && age <= GpsStatusLogic.TRACKER_STATUS_FRESH_MS;
        binding.trackerGpsSats.setText(hasData && s.trackerGpsSats >= 0
                ? getString(R.string.tracker_gps_sats, s.trackerGpsSats)
                : getString(R.string.tracker_gps_sats_unknown));
        int beacon = !hasData ? R.string.tracker_gps_beacon_unknown
                : s.trackerGpsFix ? R.string.tracker_gps_beacon_ready
                : R.string.tracker_gps_beacon_waiting;
        binding.trackerGpsBeacon.setText(beacon);
        binding.trackerGpsHint.setVisibility(hasData ? View.GONE : View.VISIBLE);
        binding.trackerGpsHint.setText(connected
                ? R.string.tracker_gps_hint_no_data
                : R.string.tracker_gps_hint_disconnected);
    }

    private void styleConnectButton(boolean active) {
        if (binding == null) return;
        MaterialButton button = binding.btnConnect;
        Context ctx = requireContext();
        int bg = ContextCompat.getColor(ctx, active ? R.color.error : R.color.primary);
        button.setText(active ? R.string.btn_disconnect : R.string.btn_connect);
        button.setIconResource(active ? R.drawable.ic_stop : R.drawable.ic_play);
        button.setBackgroundTintList(ColorStateList.valueOf(bg));
        button.setTextColor(ContextCompat.getColor(ctx, R.color.white));
        button.setIconTint(ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.white)));
    }

    private void updateLog() {
        if (binding == null) return;
        List<String> logs = controller.getLogs();
        if (logs.isEmpty()) {
            binding.connectionLog.setText(R.string.activity_empty);
            return;
        }
        int from = Math.max(0, logs.size() - 14);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < logs.size(); i++) {
            if (i > from) sb.append('\n');
            sb.append(logs.get(i));
        }
        binding.connectionLog.setText(sb.toString());
    }

    // ------------------------------------------------------------------
    // Fuente y configuración
    // ------------------------------------------------------------------

    private String sourceTypeForRadio(int radioId) {
        if (radioId == R.id.rb_ble) return AppPrefs.SOURCE_BLE;
        if (radioId == R.id.rb_tcp) return AppPrefs.SOURCE_TCP;
        return AppPrefs.SOURCE_SPP;
    }

    private String selectedSourceType() {
        return sourceTypeForRadio(binding.sourceGroup.getCheckedRadioButtonId());
    }

    private void updateSourceViews(String type) {
        binding.sourceSpp.setVisibility(AppPrefs.SOURCE_SPP.equals(type) ? View.VISIBLE : View.GONE);
        binding.sourceBle.setVisibility(AppPrefs.SOURCE_BLE.equals(type) ? View.VISIBLE : View.GONE);
        binding.sourceTcp.setVisibility(AppPrefs.SOURCE_TCP.equals(type) ? View.VISIBLE : View.GONE);
        if (AppPrefs.SOURCE_BLE.equals(type)) updateBleSelected();
    }

    private void saveTcpConfig() {
        if (binding == null || suppressSourceEvents) return;
        String host = binding.tcpHost.getText().toString().trim();
        int port = 8001;
        try {
            port = Integer.parseInt(binding.tcpPort.getText().toString().trim());
        } catch (NumberFormatException ignored) {
            // se guarda 0 para que la validación avise al conectar
            port = 0;
        }
        AppPrefs.setTcp(requireContext(), host, port);
    }

    private void updateBleSelected() {
        if (binding == null) return;
        Context ctx = requireContext();
        String mac = AppPrefs.getBleMac(ctx);
        if (mac == null || mac.isEmpty()) {
            binding.bleSelected.setText(R.string.ble_none);
            return;
        }
        String name = AppPrefs.getBleName(ctx);
        StringBuilder sb = new StringBuilder();
        sb.append(name == null || name.isEmpty() ? "Dispositivo BLE" : name).append('\n').append(mac);
        String own = AppPrefs.getOwnCallsign(ctx, mac);
        if (own != null && !own.isEmpty()) {
            sb.append('\n').append(getString(R.string.ble_selected_own, own));
            String ssid = AppPrefs.getTrackerSsid(ctx, mac);
            if (ssid != null && !ssid.isEmpty() && !"0".equals(ssid)) {
                sb.append(" · SSID ").append(ssid);
            }
        }
        binding.bleSelected.setText(sb.toString());
    }

    // ------------------------------------------------------------------
    // Permisos y conexión
    // ------------------------------------------------------------------

    private boolean hasPermission(String permission) {
        return ContextCompat.checkSelfPermission(requireContext(), permission) == PackageManager.PERMISSION_GRANTED;
    }

    private BluetoothAdapter getAdapter() {
        if (getContext() == null) return null;
        BluetoothManager manager = (BluetoothManager) requireContext().getSystemService(Context.BLUETOOTH_SERVICE);
        return manager == null ? null : manager.getAdapter();
    }

    private void requestConnect() {
        String type = selectedSourceType();
        AppPrefs.setSourceType(requireContext(), type);
        saveTcpConfig();
        List<String> essential = new ArrayList<>();
        List<String> optional = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) optional.add(Manifest.permission.POST_NOTIFICATIONS);
        if ((AppPrefs.SOURCE_SPP.equals(type) || AppPrefs.SOURCE_BLE.equals(type)) && Build.VERSION.SDK_INT >= 31) {
            essential.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        // Con BLE se busca primero el último tracker, así que también hace falta poder escanear.
        if (AppPrefs.SOURCE_BLE.equals(type)) {
            if (Build.VERSION.SDK_INT >= 31) essential.add(Manifest.permission.BLUETOOTH_SCAN);
            else essential.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        requestPermissionsThen(ACT_CONNECT, essential, optional);
    }

    private void requestBleScan() {
        if (bleScanner.isScanning()) return;
        List<String> essential = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            essential.add(Manifest.permission.BLUETOOTH_SCAN);
            essential.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            essential.add(Manifest.permission.ACCESS_FINE_LOCATION);
            essential.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        requestPermissionsThen(ACT_SCAN, essential, new ArrayList<>());
    }

    /** Llamado desde MainActivity al abrir la app sin tracker configurado: inicia el escaneo manual. */
    public void startManualTrackerSetup() {
        if (binding == null || !isAdded()) return;
        requestBleScan();
    }

    /**
     * Si el intento de conexión acaba en error (el tracker no está a la vista, no responde o no
     * hay ninguno elegido), se abre la lista de dispositivos y se deja muestreando hasta que el
     * usuario elija uno o pulse Cancelar. Solo se ofrece una vez por fallo, para no reabrir la
     * ventana una y otra vez con la reconexión automática.
     */
    private void offerDeviceListAfterFailure() {
        if (scanOfferedForError || scanDialog != null || bleScanner.isScanning()) return;
        if (binding == null || !isAdded() || isHidden()) return;
        // Con TCP el problema es la dirección, no el equipo: ahí no tiene sentido escanear.
        String type = AppPrefs.getSourceType(requireContext());
        if (!AppPrefs.SOURCE_BLE.equals(type) && !AppPrefs.SOURCE_SPP.equals(type)) return;
        scanOfferedForError = true;
        requestBleScan();
    }

    private void requestPermissionsThen(int action, List<String> essential, List<String> optional) {
        LinkedHashSet<String> needed = new LinkedHashSet<>();
        for (String p : essential) if (!hasPermission(p)) needed.add(p);
        for (String p : optional) if (!hasPermission(p)) needed.add(p);
        pendingAction = action;
        pendingEssential = essential.toArray(new String[0]);
        if (needed.isEmpty()) {
            pendingAction = ACT_NONE;
            pendingEssential = new String[0];
            continuePendingAction(action);
            return;
        }
        permissionLauncher.launch(needed.toArray(new String[0]));
    }

    private void maybeRequestSppListPermission() {
        if (binding == null || !isAdded()) return;
        if (!AppPrefs.SOURCE_SPP.equals(selectedSourceType())) return;
        if (Build.VERSION.SDK_INT < 31) {
            loadBondedDevices();
            return;
        }
        if (!hasPermission(Manifest.permission.BLUETOOTH_CONNECT) && !sppPermissionRequested) {
            sppPermissionRequested = true;
            requestPermissionsThen(ACT_REFRESH_DEVICES,
                    java.util.Collections.singletonList(Manifest.permission.BLUETOOTH_CONNECT), new ArrayList<>());
        } else {
            loadBondedDevices();
        }
    }

    private void continuePendingAction(int action) {
        if (!isAdded() || binding == null) return;
        switch (action) {
            case ACT_REFRESH_DEVICES:
                loadBondedDevices();
                break;
            case ACT_CONNECT: {
                String type = selectedSourceType();
                AppPrefs.setSourceType(requireContext(), type);
                saveTcpConfig();
                if (AppPrefs.SOURCE_SPP.equals(type) || AppPrefs.SOURCE_BLE.equals(type)) {
                    BluetoothAdapter adapter = getAdapter();
                    if (adapter == null) {
                        Toast.makeText(requireContext(), "Este teléfono no tiene Bluetooth", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (!adapter.isEnabled()) {
                        promptEnableBluetooth(ACT_CONNECT);
                        return;
                    }
                }
                if (!AppPrefs.SOURCE_BLE.equals(type)) {
                    controller.connect();
                } else if (AppPrefs.getBleMac(requireContext()).isEmpty()) {
                    requestBleScan();
                } else {
                    controller.autoConnectTracker();
                }
                break;
            }
            case ACT_SCAN: {
                BluetoothAdapter adapter = getAdapter();
                if (adapter == null) {
                    Toast.makeText(requireContext(), "Este teléfono no tiene Bluetooth", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (!adapter.isEnabled()) {
                    promptEnableBluetooth(ACT_SCAN);
                    return;
                }
                if (Build.VERSION.SDK_INT < 31 && !isLocationServiceEnabled()) {
                    Toast.makeText(requireContext(), R.string.location_services_hint, Toast.LENGTH_LONG).show();
                    return;
                }
                startBleScan();
                break;
            }
            default:
                break;
        }
    }

    private boolean isLocationServiceEnabled() {
        LocationManager lm = (LocationManager) requireContext().getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return false;
        try {
            return lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        } catch (Exception e) {
            return false;
        }
    }

    private void promptEnableBluetooth(int action) {
        actionAfterEnable = action;
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.bluetooth_enable_title)
                .setMessage(R.string.bluetooth_enable_message)
                .setNegativeButton(R.string.btn_cancel, (d, w) -> actionAfterEnable = ACT_NONE)
                .setPositiveButton(R.string.bluetooth_enable_confirm, (d, w) -> {
                    try {
                        bluetoothEnableLauncher.launch(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
                    } catch (Exception e) {
                        actionAfterEnable = ACT_NONE;
                        Toast.makeText(requireContext(), "No se pudo activar el Bluetooth", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    // ------------------------------------------------------------------
    // Bluetooth SPP
    // ------------------------------------------------------------------

    private String safeDeviceName(BluetoothDevice device) {
        try {
            String name = device.getName();
            return name == null || name.trim().isEmpty() ? "Tracker" : name.trim();
        } catch (SecurityException e) {
            return "Tracker";
        }
    }

    private void loadBondedDevices() {
        if (binding == null) return;
        bondedDevices.clear();
        BluetoothAdapter adapter = getAdapter();
        boolean canList = adapter != null && adapter.isEnabled()
                && (Build.VERSION.SDK_INT < 31 || hasPermission(Manifest.permission.BLUETOOTH_CONNECT));
        if (canList) {
            try {
                Set<BluetoothDevice> bonded = adapter.getBondedDevices();
                if (bonded != null) bondedDevices.addAll(bonded);
            } catch (SecurityException ignored) {
                canList = false;
            }
        }
        List<String> labels = new ArrayList<>();
        if (bondedDevices.isEmpty()) {
            labels.add(getString(canList ? R.string.spp_none : R.string.spp_permission_hint));
        } else {
            labels.add(getString(R.string.spp_select_hint));
            for (BluetoothDevice d : bondedDevices) {
                labels.add(safeDeviceName(d) + " · " + d.getAddress());
            }
        }
        updatingSpinner = true;
        ArrayAdapter<String> spinnerAdapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_item, labels);
        spinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        binding.sppSpinner.setAdapter(spinnerAdapter);
        String savedMac = AppPrefs.getSppMac(requireContext());
        int selection = 0;
        if (savedMac != null && !savedMac.isEmpty()) {
            for (int i = 0; i < bondedDevices.size(); i++) {
                if (savedMac.equalsIgnoreCase(bondedDevices.get(i).getAddress())) {
                    selection = i + 1;
                    break;
                }
            }
        }
        if (selection > 0) binding.sppSpinner.setSelection(selection, false);
        updatingSpinner = false;
    }

    private void openBluetoothSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
            Toast.makeText(requireContext(), R.string.spp_pair_opened, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(requireContext(), "No se pudieron abrir los Ajustes de Bluetooth", Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------------
    // Bluetooth LE
    // ------------------------------------------------------------------

    private void startBleScan() {
        if (binding == null) return;
        if (bleScanner.isScanning()) return;
        scanItems.clear();
        scanLabels.clear();
        // Los trackers ya conectados antes y visibles ahora van los primeros y en negrita.
        final Set<String> known = AppPrefs.getKnownBleTrackers(requireContext());
        scanAdapter = new ArrayAdapter<String>(requireContext(), android.R.layout.simple_list_item_1, scanLabels) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                if (v instanceof android.widget.TextView && position < scanItems.size()) {
                    boolean isKnown = known.contains(scanItems.get(position).address.toUpperCase(java.util.Locale.ROOT));
                    ((android.widget.TextView) v).setTypeface(null, isKnown
                            ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                }
                return v;
            }
        };
        AlertDialog.Builder builder = new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.ble_scan_title_progress)
                .setAdapter(scanAdapter, (d, which) -> {
                    if (which >= 0 && which < scanItems.size()) {
                        BleScanner.Item item = scanItems.get(which);
                        if (scanDialog != null) scanDialog.dismiss();
                        promptTrackerConfig(item);
                    }
                })
                .setNegativeButton(R.string.btn_cancel, null);
        scanDialog = builder.create();
        scanDialog.setOnDismissListener(d -> {
            scanDialog = null;
            if (bleScanner.isScanning()) bleScanner.stop();
            if (binding != null) {
                binding.btnBleScan.setEnabled(true);
                binding.btnBleScan.setText(R.string.btn_ble_scan);
            }
        });
        scanDialog.show();
        binding.btnBleScan.setEnabled(false);
        binding.btnBleScan.setText(R.string.ble_scanning);

        // Escaneo continuo: la lista se va refrescando mientras la ventana esté abierta y solo
        // se detiene al pulsar Cancelar (o al elegir un equipo).
        bleScanner.startContinuous(new BleScanner.Listener() {
            @Override
            public void onScanResults(List<BleScanner.Item> items) {
                if (binding == null) return;
                scanItems.clear();
                scanItems.addAll(items);
                scanItems.sort((a, b) -> Boolean.compare(
                        known.contains(b.address.toUpperCase(java.util.Locale.ROOT)),
                        known.contains(a.address.toUpperCase(java.util.Locale.ROOT))));
                scanLabels.clear();
                for (BleScanner.Item item : scanItems) scanLabels.add(item.display());
                if (scanAdapter != null) scanAdapter.notifyDataSetChanged();
                if (scanDialog != null) {
                    // Sigue buscando aunque ya haya resultados: el título lo deja claro.
                    scanDialog.setTitle(items.isEmpty()
                            ? R.string.ble_scan_title_progress : R.string.ble_scan_title_searching);
                }
            }

            @Override
            public void onScanFinished(String error) {
                if (binding == null) return;
                binding.btnBleScan.setEnabled(true);
                binding.btnBleScan.setText(R.string.btn_ble_scan);
                if (scanDialog != null) {
                    if (error != null && !error.isEmpty()) {
                        scanDialog.dismiss();
                        if (isAdded()) {
                            Toast.makeText(requireContext(), getString(R.string.ble_scan_error, error), Toast.LENGTH_LONG).show();
                        }
                    } else if (scanItems.isEmpty()) {
                        scanDialog.setTitle(R.string.ble_scan_none);
                    } else {
                        scanDialog.setTitle(R.string.ble_scan_title);
                    }
                } else if (error != null && !error.isEmpty() && isAdded()) {
                    Toast.makeText(requireContext(), getString(R.string.ble_scan_error, error), Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    /** Tras elegir un dispositivo BLE, pide indicativo y SSID y los guarda para ese equipo. */
    void promptTrackerConfig(BleScanner.Item item) {
        if (binding == null || !isAdded()) return;
        Context ctx = requireContext();
        // Si ya tiene indicativo guardado, no se vuelve a pedir: se conecta directamente.
        String saved = AppPrefs.getOwnCallsign(ctx, item.address);
        if (saved != null && !saved.trim().isEmpty()) {
            String name = item.name == null ? "" : item.name.trim();
            AppPrefs.setBleDevice(ctx, item.address, name);
            AppPrefs.setSourceType(ctx, AppPrefs.SOURCE_BLE);
            syncSourceFromPrefs();
            updateBleSelected();
            autoLeaveArmed = true;
            requestConnect();
            return;
        }
        View view = getLayoutInflater().inflate(R.layout.dialog_tracker_config, null);
        EditText callsignInput = view.findViewById(R.id.et_callsign);
        EditText ssidInput = view.findViewById(R.id.et_ssid);

        // Rellenar con lo que ya hubiera guardado para ese dispositivo
        String existing = AppPrefs.getOwnCallsign(ctx, item.address);
        String existingSsid = AppPrefs.getTrackerSsid(ctx, item.address);
        if (existing != null && !existing.isEmpty()) {
            int dash = existing.indexOf('-');
            if (dash > 0) {
                callsignInput.setText(existing.substring(0, dash));
                if (existingSsid == null || existingSsid.isEmpty() || "0".equals(existingSsid)) {
                    ssidInput.setText(existing.substring(dash + 1));
                }
            } else {
                callsignInput.setText(existing);
            }
        }
        if (existingSsid != null && !existingSsid.isEmpty() && !"0".equals(existingSsid)) {
            ssidInput.setText(existingSsid);
        }

        String savedName = item.name == null ? "" : item.name.trim();
        String deviceLabel = savedName.isEmpty() ? item.address : savedName;
        AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.tracker_config_title)
                .setMessage(getString(R.string.tracker_config_message, deviceLabel))
                .setView(view)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.btn_accept, null)
                .create();
        // Se guarda para poder cerrarlo si la pantalla desaparece con el diálogo abierto.
        configDialog = dialog;
        dialog.setOnDismissListener(d -> configDialog = null);
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String base = callsignInput.getText().toString().trim().toUpperCase(Locale.ROOT);
            String ssid = ssidInput.getText().toString().trim();
            if (base.isEmpty()) {
                Toast.makeText(ctx, R.string.tracker_callsign_required, Toast.LENGTH_SHORT).show();
                return;
            }
            String full = base;
            if (!base.contains("-") && !ssid.isEmpty() && !"0".equals(ssid)) {
                full = base + "-" + ssid;
            }
            AppPrefs.setBleDevice(ctx, item.address, savedName);
            AppPrefs.setSourceType(ctx, AppPrefs.SOURCE_BLE);
            AppPrefs.setOwnCallsign(ctx, item.address, full, AppPrefs.CALL_FROM_MANUAL);
            AppPrefs.setTrackerSsid(ctx, item.address, ssid.isEmpty() ? "0" : ssid);
            syncSourceFromPrefs();
            updateBleSelected();
            Toast.makeText(ctx, R.string.tracker_saved, Toast.LENGTH_SHORT).show();
            dialog.dismiss();
            autoLeaveArmed = true;
            requestConnect();
        }));
        dialog.show();
    }

    // ------------------------------------------------------------------
    // Borrado de datos
    // ------------------------------------------------------------------

    private void confirmClearAll() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.dialog_clear_all_title)
                .setMessage(R.string.dialog_clear_all_message)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.btn_delete, (d, w) -> {
                    repository.deleteAllNodes();
                    updateStatus(controller.getSnapshot());
                    Toast.makeText(requireContext(), R.string.nodes_cleared_all, Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    public void onTabShown() {
        if (binding == null) return;
        syncSourceFromPrefs();
        updateStatus(controller.getSnapshot());
        updateLog();
        maybeRequestSppListPermission();
        if (AppPrefs.SOURCE_BLE.equals(selectedSourceType())) updateBleSelected();
    }

    private final Handler gpsHandler = new Handler(Looper.getMainLooper());
    private final Runnable gpsTicker = new Runnable() {
        @Override
        public void run() {
            updateTrackerGps(controller.getSnapshot());
            gpsHandler.postDelayed(this, 1000L);
        }
    };

    @Override
    public void onResume() {
        super.onResume();
        gpsHandler.post(gpsTicker);
        controller.addListener(controllerListener);
        repository.addListener(repositoryListener);
        if (binding != null) {
            syncSourceFromPrefs();
            updateStatus(controller.getSnapshot());
            updateLog();
            loadBondedDevices();
        }
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        // Si el usuario cambia de pantalla por su cuenta, no se le arrastra al mapa.
        if (hidden) {
            stopAutoLeave();
            autoLeaveArmed = false;
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        gpsHandler.removeCallbacks(gpsTicker);
        stopAutoLeave();
        autoLeaveArmed = false;
        controller.removeListener(controllerListener);
        repository.removeListener(repositoryListener);
        if (bleScanner.isScanning()) bleScanner.stop();
        if (scanDialog != null) scanDialog.dismiss();
        if (binding != null) {
            binding.btnBleScan.setEnabled(true);
            binding.btnBleScan.setText(R.string.btn_ble_scan);
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        bleScanner.stop();
        if (scanDialog != null) {
            scanDialog.dismiss();
            scanDialog = null;
        }
        if (configDialog != null) {
            configDialog.dismiss();
            configDialog = null;
        }
        binding = null;
    }

    private static final class SimpleTextWatcher implements TextWatcher {
        private final Runnable after;

        SimpleTextWatcher(Runnable after) {
            this.after = after;
        }

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable s) {
            after.run();
        }
    }
}
