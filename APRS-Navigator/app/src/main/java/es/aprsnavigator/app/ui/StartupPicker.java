package es.aprsnavigator.app.ui;

import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.service.BleScanner;
import es.aprsnavigator.app.service.ConnectionController;
import es.aprsnavigator.app.service.TrackerSelector;

/**
 * Al abrir la app muestra los trackers visibles. A los 10 s conecta con el último usado; si no
 * está a la vista, la cuenta se detiene para que el usuario elija. Tocar la lista también la
 * detiene. Orden: el predeterminado, luego los ya conectados antes y por último el resto.
 */
public final class StartupPicker {
    private static final int SECONDS = 10;

    private final MainActivity activity;
    private final ConnectionController controller;
    private final BleScanner scanner;
    private final String defaultMac;
    private final String defaultName;
    private final Set<String> known;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<BleScanner.Item> items = new ArrayList<>();
    private ArrayAdapter<String> adapter;
    private AlertDialog dialog;
    private TextView status;
    private int remaining = SECONDS;
    private boolean paused;
    private boolean done;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (done) return;
            if (activity.isFinishing() || activity.isDestroyed()) {
                close();
                return;
            }
            // La cuenta solo avanza si la ventana está a la vista (no con el selector de permisos
            // encima). Si la ventana ya no existe, no hay nada que contar.
            View decor = dialog == null || dialog.getWindow() == null
                    ? null : dialog.getWindow().getDecorView();
            if (decor == null) {
                close();
                return;
            }
            if (!paused && decor.hasWindowFocus()) remaining--;
            if (remaining <= 0) {
                if (defaultVisible() || items.isEmpty()) {
                    connectDefault();
                    return;
                }
                paused = true;
            }
            update();
            // Detenida la cuenta, no hace falta seguir despertando al teléfono cada segundo: el
            // texto se refresca solo cuando el escaneo trae resultados nuevos.
            if (!paused) handler.postDelayed(this, 1000L);
        }
    };

    private StartupPicker(MainActivity activity) {
        this.activity = activity;
        this.controller = ((AprsApp) activity.getApplication()).getConnectionController();
        this.scanner = new BleScanner(activity);
        this.defaultMac = AppPrefs.getBleMac(activity);
        String name = AppPrefs.getBleName(activity);
        this.defaultName = name.isEmpty() ? defaultMac : name;
        this.known = AppPrefs.getKnownBleTrackers(activity);
    }

    public static void show(MainActivity activity) {
        new StartupPicker(activity).open();
    }

    private void open() {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        status = new TextView(activity);
        status.setTextSize(15f);
        status.setTextColor(0xFF333333);
        status.setPadding(dp(24), dp(8), dp(24), dp(8));
        content.addView(status);

        ListView list = new ListView(activity);
        adapter = new ArrayAdapter<String>(activity, android.R.layout.simple_list_item_1, new ArrayList<>()) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView text = (TextView) super.getView(position, convertView, parent);
                text.setTextColor(0xFF1A1A1A);
                text.setTextSize(15f);
                boolean isDefault = position < items.size()
                        && items.get(position).address.equalsIgnoreCase(defaultMac);
                text.setTypeface(null, isDefault ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                return text;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, position, id) -> {
            if (position < items.size()) choose(items.get(position));
        });
        list.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                paused = true;
                update();
            }
            return false;
        });
        content.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260)));

        dialog = new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("Trackers visibles")
                .setView(content)
                .setPositiveButton("Conectar", (d, w) -> connectDefault())
                .setNegativeButton("No conectar", (d, w) -> close())
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnCancelListener(d -> close());
        dialog.show();
        update();
        // Muestreo continuo: la lista sigue viva mientras la ventana esté abierta, así aparecen
        // los equipos que se encienden después. Solo se detiene al elegir uno o al cerrarla.
        scanner.startContinuous(new BleScanner.Listener() {
            @Override
            public void onScanResults(List<BleScanner.Item> results) {
                if (done) return;
                items.clear();
                for (BleScanner.Item item : results) {
                    if (TrackerSelector.isSupported(new TrackerSelector.Device(item.address, item.name, item.rssi,
                            item.serviceUuids), defaultMac)) {
                        items.add(item);
                    }
                }
                items.sort(Comparator.comparingInt(StartupPicker.this::rank));
                adapter.clear();
                for (BleScanner.Item item : items) adapter.add(label(item));
                update();
            }

            @Override
            public void onScanFinished(String error) {
                update();
            }
        });
        handler.postDelayed(tick, 1000L);
    }

    /** 0 predeterminado, 1 ya conectado alguna vez, 2 el resto (la ordenación es estable: mantiene la señal). */
    private int rank(BleScanner.Item item) {
        if (item.address.equalsIgnoreCase(defaultMac)) return 0;
        return known.contains(item.address.toUpperCase(Locale.ROOT)) ? 1 : 2;
    }

    private boolean defaultVisible() {
        for (BleScanner.Item item : items) {
            if (item.address.equalsIgnoreCase(defaultMac)) return true;
        }
        return false;
    }

    private String label(BleScanner.Item item) {
        String name = item.name.isEmpty() ? AppPrefs.getKnownBleName(activity, item.address) : item.name;
        if (name.isEmpty()) name = "Sin nombre";
        String callsign = AppPrefs.getOwnCallsign(activity, item.address);
        StringBuilder sb = new StringBuilder(name);
        if (!callsign.isEmpty()) sb.append(" · ").append(callsign);
        if (item.address.equalsIgnoreCase(defaultMac)) sb.append("  (predeterminado)");
        return sb.append('\n').append(item.address).toString();
    }

    private void update() {
        if (done) return;
        String text;
        if (remaining <= 0) {
            text = defaultName + " no aparece. Elige un tracker de la lista.";
        } else if (paused) {
            text = "Cuenta atrás detenida. Elige un tracker o pulsa Conectar para usar " + defaultName + ".";
        } else {
            text = "Conectando con " + defaultName + " en " + remaining + " s.";
        }
        if (items.isEmpty()) text += scanner.isScanning() ? "\nBuscando…" : "\nNo se ve ningún tracker.";
        status.setText(text);
    }

    private void choose(BleScanner.Item item) {
        close();
        if (AppPrefs.getOwnCallsign(activity, item.address).isEmpty()) {
            // Primera vez con este tracker: se pide su indicativo y SSID en Configuración.
            activity.openConnectionTab();
            handler.post(() -> activity.promptTrackerSetup(item));
        } else {
            AppPrefs.setBleDevice(activity, item.address,
                    item.name.isEmpty() ? AppPrefs.getKnownBleName(activity, item.address) : item.name);
            AppPrefs.setSourceType(activity, AppPrefs.SOURCE_BLE);
            controller.connect();
        }
    }

    private void connectDefault() {
        close();
        controller.autoConnectTracker();
    }

    private void close() {
        done = true;
        handler.removeCallbacks(tick);
        scanner.stop();
        if (dialog != null && dialog.isShowing()) {
            try {
                dialog.dismiss();
            } catch (IllegalArgumentException ignored) {
                // La ventana ya se había cerrado.
            }
        }
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
