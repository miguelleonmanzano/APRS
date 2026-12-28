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
import android.widget.ArrayAdapter;
import android.widget.Button;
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
import es.aprsnavigator.app.service.TrackerSelector;

/**
 * Pantalla de configuración en tres apartados:
 *
 * <ol>
 *   <li><b>Tracker conectado</b>: estado, indicativo propio (lo averigua la app a partir del
 *       propio equipo), GPS del tracker, contadores y el botón de conectar/desconectar.</li>
 *   <li><b>Dispositivos disponibles</b>: equipos BLE a la vista y emparejados por SPP; un toque
 *       conecta con el elegido. La búsqueda sigue hasta que se pulsa «Detener búsqueda».</li>
 *   <li><b>Nuevo dispositivo</b>: emparejar por Bluetooth clásico y conexión a un digipeater o
 *       iGate de la red local.</li>
 * </ol>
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
    /** Equipos emparejados por Bluetooth clásico (SPP). */
    private final List<BluetoothDevice> bondedDevices = new ArrayList<>();
    /** Equipos Bluetooth LE vistos en el escaneo en curso. */
    private final List<BleScanner.Item> bleItems = new ArrayList<>();
    /** Ventana de búsqueda de equipos y lo que muestra. */
    private AlertDialog deviceDialog;
    private ArrayAdapter<String> deviceAdapter;
    private final List<Row> deviceRows = new ArrayList<>();
    private final List<String> deviceLabels = new ArrayList<>();
    /** Diálogo de corrección manual del indicativo; se cierra con la pantalla. */
    private AlertDialog callsignDialog;
    /** Evita volver a lanzar la búsqueda en cada reintento del mismo fallo. */
    private boolean scanOfferedForError;
    private boolean logVisible;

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
    private final Handler leaveHandler = new Handler(Looper.getMainLooper());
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
            if (binding == null) return;
            updateStatus(snapshot);
            refreshDeviceDialog();
            if (snapshot.state == ConnectionSnapshot.State.CONNECTED) {
                if (autoLeaveArmed) startAutoLeave();
            } else if (leaveSecondsLeft > 0 || snapshot.state == ConnectionSnapshot.State.ERROR) {
                stopAutoLeave();
                autoLeaveArmed = snapshot.state != ConnectionSnapshot.State.ERROR && autoLeaveArmed;
            }
            if (snapshot.state != ConnectionSnapshot.State.ERROR) scanOfferedForError = false;
            else searchDevicesAfterFailure();
        }

        @Override
        public void onLog(String line) {
            if (binding != null && logVisible) updateLog();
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
        binding.tcpHost.setText(AppPrefs.getTcpHost(ctx));
        binding.tcpPort.setText(String.valueOf(AppPrefs.getTcpPort(ctx)));
        binding.switchAutoReconnect.setChecked(AppPrefs.isAutoReconnect(ctx));
        binding.switchAutoFollow.setChecked(AppPrefs.isAutoFollow(ctx));

        binding.tcpHost.addTextChangedListener(new SimpleTextWatcher(this::saveTcpConfig));
        binding.tcpPort.addTextChangedListener(new SimpleTextWatcher(this::saveTcpConfig));
        binding.switchAutoReconnect.setOnCheckedChangeListener((b, checked) -> AppPrefs.setAutoReconnect(ctx, checked));
        binding.switchAutoFollow.setOnCheckedChangeListener((b, checked) -> AppPrefs.setAutoFollow(ctx, checked));

        binding.btnConnect.setOnClickListener(v -> {
            if (controller.getSnapshot().isActive()) {
                controller.disconnect();
                // Al desconectar se enseñan de nuevo los equipos que hay a la vista.
                requestBleScan();
            } else {
                requestConnect();
            }
        });
        binding.btnScanToggle.setOnClickListener(v -> requestBleScan());
        binding.btnStartupPicker.setOnClickListener(v -> {
            // Al volver a elegir se deja de conectar a ciegas con el equipo de siempre.
            AppPrefs.setAlwaysConnect(ctx, false);
            if (getActivity() instanceof MainActivity) StartupPicker.choose((MainActivity) getActivity());
        });
        binding.btnSppPair.setOnClickListener(v -> openBluetoothSettings());
        binding.btnTcpConnect.setOnClickListener(v -> connectTcp());
        binding.btnClearAll.setOnClickListener(v -> confirmClearAll());
        binding.btnCallsignEdit.setOnClickListener(v -> promptCallsignEdit());
        binding.btnCallsignConfirm.setOnClickListener(v -> confirmLearnedCallsign());
        binding.btnToggleLog.setOnClickListener(v -> {
            logVisible = !logVisible;
            binding.connectionLog.setVisibility(logVisible ? View.VISIBLE : View.GONE);
            binding.btnToggleLog.setText(logVisible ? R.string.btn_hide_log : R.string.btn_show_log);
            if (logVisible) updateLog();
        });

        updateStatus(controller.getSnapshot());
        loadBondedDevices();
    }

    // ------------------------------------------------------------------
    // Estado del tracker conectado
    // ------------------------------------------------------------------

    private void updateStatus(ConnectionSnapshot s) {
        if (binding == null) return;
        Context ctx = requireContext();
        UiUtils.tintBackground(binding.connDot, UiUtils.statusColor(ctx, s.state));
        String stateText;
        String detail;
        switch (s.state) {
            case CONNECTED:
                stateText = getString(R.string.connection_state_connected);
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
        updateCallsign();
        int nodes = repository.countNodes();
        int positioned = repository.countPositioned();
        binding.connStats.setText(getString(R.string.connection_packets_and_nodes,
                s.packetCount, nodes, positioned));
        styleConnectButton(s.isActive());
        updateTrackerGps(s);
    }

    /**
     * Indicativo propio: lo pone la app a partir de lo que diga el tracker (estado del firmware,
     * sus transmisiones, su GATT o su nombre) o de la deducción por balizas. Solo se pide
     * confirmación cuando es deducido, porque con él se transmite por radio.
     */
    private void updateCallsign() {
        if (binding == null) return;
        String call = controller.getOwnCallsign().trim();
        String source = controller.getOwnCallsignSource();
        boolean deducted = AppPrefs.CALL_FROM_DEDUCTED.equals(source);
        if (call.isEmpty()) {
            binding.connCallsign.setText(R.string.own_call_unknown);
            binding.connCallsignHint.setText(R.string.own_call_hint_waiting);
            binding.connCallsignHint.setVisibility(View.VISIBLE);
            binding.btnCallsignConfirm.setVisibility(View.GONE);
            return;
        }
        binding.connCallsign.setText(getString(R.string.own_call_known, call));
        if (deducted) {
            binding.connCallsignHint.setText(R.string.own_call_hint_deducted);
            binding.connCallsignHint.setVisibility(View.VISIBLE);
            binding.btnCallsignConfirm.setVisibility(View.VISIBLE);
        } else {
            binding.connCallsignHint.setText(getString(R.string.own_call_source,
                    UiUtils.ownCallsignSourceLabel(requireContext(), source)));
            binding.connCallsignHint.setVisibility(View.VISIBLE);
            binding.btnCallsignConfirm.setVisibility(View.GONE);
        }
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
    // Indicativo propio: confirmación y corrección manual
    // ------------------------------------------------------------------

    /** Acepta como definitivo el indicativo deducido para poder transmitir con él. */
    private void confirmLearnedCallsign() {
        String call = controller.getOwnCallsign().trim().toUpperCase(Locale.ROOT);
        if (call.isEmpty()) return;
        controller.setOwnCallsignManually(call);
        updateCallsign();
        Toast.makeText(requireContext(), getString(R.string.own_call_confirmed, call), Toast.LENGTH_SHORT).show();
    }

    /** Por si la app se equivoca o el equipo no dice nada: indicativo y SSID a mano. */
    private void promptCallsignEdit() {
        if (binding == null || !isAdded()) return;
        Context ctx = requireContext();
        View view = getLayoutInflater().inflate(R.layout.dialog_tracker_config, null);
        EditText callsignInput = view.findViewById(R.id.et_callsign);
        EditText ssidInput = view.findViewById(R.id.et_ssid);
        String current = controller.getOwnCallsign().trim();
        int dash = current.indexOf('-');
        if (dash > 0) {
            callsignInput.setText(current.substring(0, dash));
            ssidInput.setText(current.substring(dash + 1));
        } else {
            callsignInput.setText(current);
        }
        AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.tracker_config_title)
                .setMessage(R.string.tracker_config_message)
                .setView(view)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.btn_accept, null)
                .create();
        callsignDialog = dialog;
        dialog.setOnDismissListener(d -> callsignDialog = null);
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String base = callsignInput.getText().toString().trim().toUpperCase(Locale.ROOT);
            String ssid = ssidInput.getText().toString().trim();
            if (base.isEmpty()) {
                Toast.makeText(ctx, R.string.tracker_callsign_required, Toast.LENGTH_SHORT).show();
                return;
            }
            String full = base;
            if (!base.contains("-") && !ssid.isEmpty() && !"0".equals(ssid)) full = base + "-" + ssid;
            controller.setOwnCallsignManually(full);
            AppPrefs.setTrackerSsid(ctx, AppPrefs.rememberedMac(ctx), ssid.isEmpty() ? "0" : ssid);
            updateCallsign();
            Toast.makeText(ctx, R.string.tracker_saved, Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        }));
        dialog.show();
    }

    // ------------------------------------------------------------------
    // Buscar y elegir equipo
    // ------------------------------------------------------------------

    /**
     * Ventana de búsqueda de equipos: lista en vivo de los trackers Bluetooth LE que se van
     * viendo y de los emparejados por SPP. Un toque conecta con el elegido; «Detener búsqueda»
     * para el muestreo sin cerrar la ventana y «Cancelar» la cierra.
     */
    private void showDeviceDialog() {
        if (binding == null || !isAdded()) return;
        Context ctx = requireContext();
        deviceRows.clear();
        deviceLabels.clear();
        deviceAdapter = new ArrayAdapter<>(ctx, android.R.layout.simple_list_item_1, deviceLabels);
        AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.devices_title)
                .setAdapter(deviceAdapter, (d, which) -> {
                    if (which >= 0 && which < deviceRows.size()) connectToRow(deviceRows.get(which));
                })
                .setNegativeButton(R.string.btn_cancel, null)
                .setNeutralButton(R.string.btn_scan_stop, null)
                .create();
        deviceDialog = dialog;
        dialog.setOnDismissListener(d -> {
            deviceDialog = null;
            deviceAdapter = null;
            if (bleScanner.isScanning()) bleScanner.stop();
        });
        // El botón de detener/reanudar no debe cerrar la ventana, así que se engancha a mano.
        dialog.setOnShowListener(d -> {
            Button neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            neutral.setOnClickListener(v -> {
                if (bleScanner.isScanning()) bleScanner.stop();
                else startBleScan();
                refreshDeviceDialog();
            });
        });
        dialog.show();
        startBleScan();
        refreshDeviceDialog();
    }

    /** Rehace la lista de la ventana con lo que hay a la vista y lo emparejado. */
    private void refreshDeviceDialog() {
        if (deviceDialog == null || !isAdded()) return;
        Context ctx = requireContext();
        String activeMac = AppPrefs.rememberedMac(ctx).toUpperCase(Locale.ROOT);
        boolean active = controller.getSnapshot().isActive();
        Set<String> known = AppPrefs.getKnownBleTrackers(ctx);
        deviceRows.clear();
        deviceLabels.clear();

        for (BleScanner.Item item : bleItems) {
            String mac = item.address.toUpperCase(Locale.ROOT);
            boolean isKnown = known.contains(mac);
            boolean compatible = TrackerSelector.isSupported(new TrackerSelector.Device(
                    item.address, item.name, item.rssi, item.serviceUuids), activeMac);
            // Solo lo que parece un tracker o iGate APRS: la lista no es un escáner general.
            if (!compatible && !isKnown) continue;
            Row r = new Row();
            r.mac = mac;
            r.name = item.name == null || item.name.trim().isEmpty()
                    ? AppPrefs.getKnownBleName(ctx, item.address) : item.name.trim();
            if (r.name.isEmpty()) r.name = getString(R.string.device_unnamed);
            r.detail = getString(R.string.device_ble_detail, item.rssi, mac);
            r.bleItem = item;
            r.known = isKnown;
            r.inUse = active && mac.equals(activeMac);
            deviceRows.add(r);
        }
        for (BluetoothDevice device : bondedDevices) {
            String mac = device.getAddress().toUpperCase(Locale.ROOT);
            if (containsMac(deviceRows, mac)) continue;
            String name = safeDeviceName(device);
            boolean isKnown = !AppPrefs.getOwnCallsign(ctx, mac).isEmpty();
            if (!isKnown && !TrackerSelector.looksLikeTracker(name)) continue;
            Row r = new Row();
            r.mac = mac;
            r.name = name;
            r.detail = getString(R.string.device_spp_detail, mac);
            r.sppDevice = device;
            r.known = isKnown;
            r.inUse = active && mac.equals(activeMac);
            deviceRows.add(r);
        }
        deviceRows.sort((a, b) -> {
            if (a.inUse != b.inUse) return a.inUse ? -1 : 1;
            if (a.known != b.known) return a.known ? -1 : 1;
            return 0;
        });
        for (Row r : deviceRows) {
            String own = AppPrefs.getOwnCallsign(ctx, r.mac);
            StringBuilder sb = new StringBuilder(r.name);
            if (r.inUse) sb.append("  (").append(getString(R.string.device_badge_in_use)).append(')');
            sb.append('\n');
            if (!own.isEmpty()) sb.append(own).append(" · ");
            sb.append(r.detail);
            deviceLabels.add(sb.toString());
        }
        if (deviceAdapter != null) deviceAdapter.notifyDataSetChanged();

        boolean scanning = bleScanner.isScanning();
        deviceDialog.setTitle(scanning
                ? getString(R.string.devices_searching_trackers, deviceRows.size())
                : getString(R.string.devices_found_trackers, deviceRows.size()));
        Button neutral = deviceDialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (neutral != null) neutral.setText(scanning ? R.string.btn_scan_stop : R.string.btn_scan_start);
    }

    private static boolean containsMac(List<Row> rows, String mac) {
        for (Row r : rows) {
            if (r.mac.equals(mac)) return true;
        }
        return false;
    }

    /** Un equipo de la lista: BLE visto en el escaneo o emparejado por SPP. */
    private static final class Row {
        String mac = "";
        String name = "";
        String detail = "";
        BleScanner.Item bleItem;
        BluetoothDevice sppDevice;
        boolean known;
        boolean inUse;
    }

    /**
     * Conecta con el equipo elegido. No se pide nada al usuario: la app guarda el dispositivo,
     * conecta y el indicativo (con su SSID) lo aprende del propio tracker.
     */
    private void connectToRow(Row row) {
        if (binding == null || !isAdded()) return;
        Context ctx = requireContext();
        if (row.bleItem != null) {
            AppPrefs.setBleDevice(ctx, row.bleItem.address,
                    row.bleItem.name == null ? "" : row.bleItem.name.trim());
            AppPrefs.setSourceType(ctx, AppPrefs.SOURCE_BLE);
        } else if (row.sppDevice != null) {
            AppPrefs.setSppDevice(ctx, row.sppDevice.getAddress(), safeDeviceName(row.sppDevice));
            AppPrefs.setSourceType(ctx, AppPrefs.SOURCE_SPP);
        } else {
            return;
        }
        if (bleScanner.isScanning()) bleScanner.stop();
        if (deviceDialog != null) deviceDialog.dismiss();
        Toast.makeText(ctx, getString(R.string.device_connecting, row.name), Toast.LENGTH_SHORT).show();
        autoLeaveArmed = true;
        requestConnect();
    }

    private void connectTcp() {
        if (binding == null || !isAdded()) return;
        saveTcpConfig();
        AppPrefs.setSourceType(requireContext(), AppPrefs.SOURCE_TCP);
        requestConnect();
    }

    private void startBleScan() {
        if (bleScanner.isScanning()) return;
        bleItems.clear();
        // Muestreo continuo: la lista sigue viva hasta que se pulsa «Detener búsqueda», se
        // elige un equipo o se cierra la ventana.
        bleScanner.startContinuous(new BleScanner.Listener() {
            @Override
            public void onScanResults(List<BleScanner.Item> items) {
                if (binding == null) return;
                bleItems.clear();
                bleItems.addAll(items);
                refreshDeviceDialog();
            }

            @Override
            public void onScanFinished(String error) {
                if (binding == null) return;
                refreshDeviceDialog();
                if (error != null && !error.isEmpty() && isAdded()) {
                    Toast.makeText(requireContext(), getString(R.string.ble_scan_error, error), Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private String safeDeviceName(BluetoothDevice device) {
        try {
            String name = device.getName();
            return name == null || name.trim().isEmpty() ? getString(R.string.device_unnamed) : name.trim();
        } catch (SecurityException e) {
            return getString(R.string.device_unnamed);
        }
    }

    private void loadBondedDevices() {
        bondedDevices.clear();
        BluetoothAdapter adapter = getAdapter();
        boolean canList = adapter != null && adapter.isEnabled()
                && (Build.VERSION.SDK_INT < 31 || hasPermission(Manifest.permission.BLUETOOTH_CONNECT));
        if (canList) {
            try {
                Set<BluetoothDevice> bonded = adapter.getBondedDevices();
                if (bonded != null) bondedDevices.addAll(bonded);
            } catch (SecurityException ignored) {
                // sin permiso no se listan los emparejados
            }
        }
        refreshDeviceDialog();
    }

    private void openBluetoothSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
            Toast.makeText(requireContext(), R.string.spp_pair_opened, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(requireContext(), "No se pudieron abrir los Ajustes de Bluetooth", Toast.LENGTH_SHORT).show();
        }
    }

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
        String type = AppPrefs.getSourceType(requireContext());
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

    /** Pide los permisos que falten y abre la ventana de búsqueda de equipos. */
    private void requestBleScan() {
        if (deviceDialog != null) return;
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

    /** Llamado desde MainActivity al abrir la app sin tracker configurado: busca equipos. */
    public void startManualTrackerSetup() {
        if (binding == null || !isAdded()) return;
        requestBleScan();
    }

    /**
     * Si el intento de conexión acaba en error (el tracker no está a la vista o no responde),
     * se pone a buscar equipos para que el usuario elija otro. Solo una vez por fallo, para no
     * reiniciar la búsqueda con cada reintento de la reconexión automática.
     */
    private void searchDevicesAfterFailure() {
        if (scanOfferedForError || deviceDialog != null) return;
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

    /** Al abrir la pantalla se piden los permisos necesarios para listar los emparejados. */
    private void maybeRequestSppListPermission() {
        if (binding == null || !isAdded()) return;
        if (Build.VERSION.SDK_INT < 31) {
            loadBondedDevices();
            return;
        }
        if (hasPermission(Manifest.permission.BLUETOOTH_CONNECT)) {
            loadBondedDevices();
            return;
        }
        if (sppPermissionRequested) return;
        sppPermissionRequested = true;
        requestPermissionsThen(ACT_REFRESH_DEVICES,
                java.util.Collections.singletonList(Manifest.permission.BLUETOOTH_CONNECT), new ArrayList<>());
    }

    private void continuePendingAction(int action) {
        if (!isAdded() || binding == null) return;
        switch (action) {
            case ACT_REFRESH_DEVICES:
                loadBondedDevices();
                break;
            case ACT_CONNECT: {
                String type = AppPrefs.getSourceType(requireContext());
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
                loadBondedDevices();
                showDeviceDialog();
                break;
            }
            default:
                break;
        }
    }

    private boolean isLocationServiceEnabled() {
        LocationManager lm = (LocationManager) requireContext().getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return false;
        return lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
    }

    private void promptEnableBluetooth(int action) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.bluetooth_enable_title)
                .setMessage(R.string.bluetooth_enable_message)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.bluetooth_enable_confirm, (d, w) -> {
                    actionAfterEnable = action;
                    bluetoothEnableLauncher.launch(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
                })
                .show();
    }

    private void saveTcpConfig() {
        if (binding == null) return;
        String host = binding.tcpHost.getText().toString().trim();
        int port;
        try {
            port = Integer.parseInt(binding.tcpPort.getText().toString().trim());
        } catch (NumberFormatException ignored) {
            // se guarda 0 para que la validación avise al conectar
            port = 0;
        }
        AppPrefs.setTcp(requireContext(), host, port);
    }

    // ------------------------------------------------------------------
    // Datos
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

    /**
     * Conecta con un tracker elegido en el selector de inicio: tampoco se pide nada, la app
     * aprende su indicativo en cuanto el equipo transmita o informe de su estado.
     */
    void promptTrackerConfig(BleScanner.Item item) {
        if (binding == null || !isAdded()) return;
        Row row = new Row();
        row.mac = item.address.toUpperCase(Locale.ROOT);
        row.name = item.name == null || item.name.trim().isEmpty()
                ? getString(R.string.device_unnamed) : item.name.trim();
        row.bleItem = item;
        connectToRow(row);
    }

    public void onTabShown() {
        if (binding == null) return;
        updateStatus(controller.getSnapshot());
        if (logVisible) updateLog();
        maybeRequestSppListPermission();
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
            updateStatus(controller.getSnapshot());
            if (logVisible) updateLog();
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
            if (bleScanner.isScanning()) bleScanner.stop();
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
        // La búsqueda consume batería: no sigue con la pantalla en segundo plano.
        if (bleScanner.isScanning()) bleScanner.stop();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        bleScanner.stop();
        if (callsignDialog != null) {
            callsignDialog.dismiss();
            callsignDialog = null;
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
