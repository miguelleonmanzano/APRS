package es.aprsnavigator.app.service;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Escáner BLE sencillo para localizar trackers UART antes de conectarse. */
public class BleScanner {
    private static final String TAG = "AprsBle";

    public static class Item {
        public final String name;
        public final String address;
        public final int rssi;
        /** UUID de los servicios anunciados por el dispositivo (en minúsculas). */
        public final List<String> serviceUuids;

        Item(String name, String address, int rssi, List<String> serviceUuids) {
            this.name = name == null ? "" : name.trim();
            this.address = address == null ? "" : address;
            this.rssi = rssi;
            this.serviceUuids = serviceUuids == null ? new ArrayList<>() : serviceUuids;
        }

        public String display() {
            String n = (name == null || name.trim().isEmpty()) ? "Sin nombre" : name.trim();
            return n + "\n" + address + " · RSSI " + rssi + " dBm";
        }
    }

    public interface Listener {
        void onScanResults(List<Item> items);

        void onScanFinished(String error);
    }

    private static final long SCAN_DURATION_MS = 9000L;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Item> found = new LinkedHashMap<>();
    private BluetoothLeScanner scanner;
    private ScanCallback scanCallback;
    private Listener listener;
    private boolean scanning;
    private long lastPublish;

    public BleScanner(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean isScanning() {
        return scanning;
    }

    /** Escaneo corto (unos segundos) que termina solo avisando con {@code onScanFinished}. */
    public void start(Listener listener) {
        start(listener, false);
    }

    /**
     * Escaneo que no termina solo: sigue muestreando y publicando lo que ve hasta que se llame a
     * {@link #stop()}. Es el que usa la lista de dispositivos cuando no se encuentra el tracker:
     * así aparecen los equipos que se enciendan o se acerquen mientras la ventana está abierta.
     */
    public void startContinuous(Listener listener) {
        start(listener, true);
    }

    private void start(Listener listener, boolean continuous) {
        stop();
        this.listener = listener;
        found.clear();
        try {
            BluetoothManager manager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null || !adapter.isEnabled()) {
                listener.onScanFinished("Activa el Bluetooth para buscar dispositivos LE");
                return;
            }
            scanner = adapter.getBluetoothLeScanner();
            if (scanner == null) {
                listener.onScanFinished("No se pudo iniciar el escáner Bluetooth LE");
                return;
            }
            scanCallback = new ScanCallback() {
                @Override
                public void onScanResult(int callbackType, ScanResult result) {
                    handleResult(result);
                }

                @Override
                public void onBatchScanResults(List<ScanResult> results) {
                    for (ScanResult r : results) handleResult(r);
                }

                @Override
                public void onScanFailed(int errorCode) {
                    String msg = "Error del escáner BLE (código " + errorCode + ")";
                    if (errorCode == SCAN_FAILED_APPLICATION_REGISTRATION_FAILED
                            || errorCode == SCAN_FAILED_INTERNAL_ERROR) {
                        msg = "El escáner BLE falló. Desactiva y activa el Bluetooth e inténtalo de nuevo.";
                    }
                    finish(msg);
                }
            };
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build();
            scanning = true;
            scanner.startScan(null, settings, scanCallback);
            if (!continuous) main.postDelayed(this::finish, SCAN_DURATION_MS);
        } catch (SecurityException se) {
            scanning = false;
            listener.onScanFinished("Permiso de Bluetooth denegado");
        } catch (Exception e) {
            scanning = false;
            listener.onScanFinished("No se pudo iniciar el escáner BLE: " + e.getMessage());
        }
    }

    private void handleResult(ScanResult result) {
        if (!scanning) return;
        try {
            BluetoothDevice device = result.getDevice();
            String address = device.getAddress();
            ScanRecord record = result.getScanRecord();
            String name = null;
            if (record != null) name = record.getDeviceName();
            if (name == null || name.isEmpty()) {
                try {
                    name = device.getName();
                } catch (SecurityException ignored) {
                    // sin nombre
                }
            }
            List<String> uuids = new ArrayList<>();
            if (record != null) {
                List<ParcelUuid> advertised = record.getServiceUuids();
                if (advertised != null) {
                    for (ParcelUuid uuid : advertised) {
                        if (uuid != null) uuids.add(uuid.toString().toLowerCase(Locale.ROOT));
                    }
                }
                if (record.getServiceData() != null) {
                    for (ParcelUuid uuid : record.getServiceData().keySet()) {
                        if (uuid != null) {
                            String s = uuid.toString().toLowerCase(Locale.ROOT);
                            if (!uuids.contains(s)) uuids.add(s);
                        }
                    }
                }
            }
            boolean isNew = !found.containsKey(address);
            Item previous = found.get(address);
            if (previous != null) {
                if (name == null || name.isEmpty()) name = previous.name;
                if (previous.serviceUuids != null) {
                    for (String u : previous.serviceUuids) {
                        if (u != null && !uuids.contains(u)) uuids.add(u);
                    }
                }
            }
            found.put(address, new Item(name, address, result.getRssi(), uuids));
            if (isNew) {
                Log.d(TAG, "escaneo BLE: " + (name == null || name.isEmpty() ? "(sin nombre)" : name)
                        + " " + address + " rssi=" + result.getRssi() + " servicios=" + uuids);
            }
            long now = System.currentTimeMillis();
            if (now - lastPublish > 350) {
                lastPublish = now;
                publish();
            }
        } catch (SecurityException ignored) {
            // resultado sin permiso suficiente
        }
    }

    private void publish() {
        if (listener == null) return;
        List<Item> items = new ArrayList<>(found.values());
        items.sort(Comparator.comparingInt((Item i) -> i.rssi).reversed());
        listener.onScanResults(items);
    }

    private void finish() {
        finish(null);
    }

    private void finish(String error) {
        if (!scanning && error == null) return;
        scanning = false;
        stopScanQuietly();
        scanner = null;
        scanCallback = null;
        main.removeCallbacksAndMessages(null);
        Listener l = listener;
        if (l == null) return;
        publish();
        if (listener != l) return; // se detuvo el escáner durante onScanResults (tracker encontrado)
        listener = null;
        l.onScanFinished(error);
    }

    public void stop() {
        scanning = false;
        stopScanQuietly();
        scanner = null;
        scanCallback = null;
        listener = null;
        main.removeCallbacksAndMessages(null);
    }

    @SuppressLint("MissingPermission")
    private void stopScanQuietly() {
        try {
            if (scanner != null && scanCallback != null) scanner.stopScan(scanCallback);
        } catch (Exception ignored) {
            // se ignora: el escáner ya no está activo o faltan permisos
        }
    }
}
