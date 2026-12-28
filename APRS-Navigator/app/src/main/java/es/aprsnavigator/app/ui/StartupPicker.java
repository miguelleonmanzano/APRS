package es.aprsnavigator.app.ui;

import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.R;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.service.BleScanner;
import es.aprsnavigator.app.service.ConnectionController;
import es.aprsnavigator.app.service.TrackerSelector;

/**
 * Elección del equipo al abrir la app.
 *
 * <p>Lo normal es que no se vea nada: si el equipo de siempre está a la vista y es el único
 * candidato, la app conecta sola y lo dice con una barra discreta que permite cambiar. La
 * pantalla solo aparece cuando hay duda de verdad: no hay equipo recordado, el de siempre no
 * aparece, o hay varios candidatos.
 *
 * <p>Cuando aparece, muestra los equipos APRS compatibles con las mismas filas que
 * Configuración, con la señal en palabras y sin direcciones MAC a la vista. Mantiene la cuenta
 * atrás de 10 s hacia el equipo de siempre; cualquier toque la detiene.
 */
public final class StartupPicker {
    private static final int SECONDS = 10;
    /**
     * Margen para decidir en silencio. Es generoso a propósito: un tracker lejano puede tardar
     * bastante en aparecer en el escaneo, y sacar la pantalla antes de tiempo sería molestar
     * justo en el caso en que no hay nada que decidir.
     */
    private static final long DECIDE_MS = 10000L;

    private final MainActivity activity;
    private final ConnectionController controller;
    private final BleScanner scanner;
    private final String defaultMac;
    private final String defaultName;
    private final Set<String> known;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<BleScanner.Item> items = new ArrayList<>();

    private AlertDialog dialog;
    private TextView status;
    private LinearLayout list;
    private MaterialCheckBox always;
    /** false mientras se decide en silencio; true cuando ya se le pregunta al usuario. */
    private boolean picking;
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
        this.defaultName = name.isEmpty() ? activity.getString(R.string.startup_default_unnamed) : name;
        this.known = AppPrefs.getKnownBleTrackers(activity);
    }

    /** Arranque de la app: decide solo y únicamente pregunta si hace falta. */
    public static void show(MainActivity activity) {
        new StartupPicker(activity).start();
    }

    /** «Cambiar» en la barra de conexión o «Elegir equipo de inicio» en Configuración. */
    public static void choose(MainActivity activity) {
        StartupPicker picker = new StartupPicker(activity);
        picker.openPicker();
        picker.startScan();
    }

    private void start() {
        if (defaultMac.isEmpty()) {
            // Primera vez: no hay nada que suponer, se pregunta.
            openPicker();
            startScan();
            return;
        }
        if (AppPrefs.isAlwaysConnect(activity)) {
            // El usuario ya dijo que siempre con este: ni se busca ni se pregunta.
            connectDirect();
            return;
        }
        startScan();
        handler.postDelayed(this::decideAfterWait, DECIDE_MS);
    }

    /** Pasado el margen sin una respuesta clara, se pregunta. */
    private void decideAfterWait() {
        if (done || picking) return;
        openPicker();
    }

    private void startScan() {
        // Muestreo continuo: la lista sigue viva mientras haga falta, así aparecen los equipos
        // que se encienden después. Solo se detiene al elegir uno o al cerrar.
        scanner.startContinuous(new BleScanner.Listener() {
            @Override
            public void onScanResults(List<BleScanner.Item> results) {
                if (done) return;
                items.clear();
                for (BleScanner.Item item : results) {
                    if (TrackerSelector.isSupported(new TrackerSelector.Device(item.address, item.name,
                            item.rssi, item.serviceUuids), defaultMac)) {
                        items.add(item);
                    }
                }
                items.sort(Comparator.comparingInt(StartupPicker.this::rank));
                if (!picking) {
                    decideNow();
                    return;
                }
                renderList();
                update();
            }

            @Override
            public void onScanFinished(String error) {
                if (picking) update();
            }
        });
    }

    /**
     * Decisión en silencio: si el único equipo a la vista es el de siempre, se conecta sin
     * molestar. Con más de un candidato hay duda y se pregunta.
     */
    private void decideNow() {
        if (done || picking) return;
        if (items.size() == 1 && defaultVisible()) {
            connectDirect();
        } else if (items.size() > 1) {
            openPicker();
        }
    }

    // ------------------------------------------------------------------
    // Pantalla de elección
    // ------------------------------------------------------------------

    private void openPicker() {
        if (done || picking) return;
        if (activity.isFinishing() || activity.isDestroyed()) return;
        picking = true;
        handler.removeCallbacksAndMessages(null);

        View content = LayoutInflater.from(activity).inflate(R.layout.dialog_startup_picker, null);
        status = content.findViewById(R.id.startup_status);
        list = content.findViewById(R.id.startup_list);
        always = content.findViewById(R.id.startup_always);
        TextView helpToggle = content.findViewById(R.id.startup_help_toggle);
        View help = content.findViewById(R.id.startup_help);
        helpToggle.setOnClickListener(v -> {
            boolean visible = help.getVisibility() == View.VISIBLE;
            help.setVisibility(visible ? View.GONE : View.VISIBLE);
            helpToggle.setText(visible ? R.string.startup_help_toggle : R.string.startup_help_hide);
            pause();
        });
        always.setVisibility(defaultMac.isEmpty() ? View.GONE : View.VISIBLE);
        always.setOnCheckedChangeListener((b, checked) -> pause());

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.startup_title)
                .setView(content)
                .setNegativeButton(R.string.startup_btn_skip, (d, w) -> close());
        if (!defaultMac.isEmpty()) {
            builder.setPositiveButton(activity.getString(R.string.startup_btn_connect_default, defaultName),
                    (d, w) -> connectDefault());
        }
        dialog = builder.create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnCancelListener(d -> close());
        dialog.show();
        renderList();
        // La cuenta atrás solo tiene sentido si el equipo de siempre está a la vista: si no,
        // la pantalla se abre ya detenida y con el aviso de que no aparece.
        if (defaultMac.isEmpty() || !defaultVisible()) {
            remaining = 0;
            paused = true;
        } else {
            handler.postDelayed(tick, 1000L);
        }
        update();
    }

    /** Cualquier gesto del usuario detiene la cuenta atrás: ya está decidiendo él. */
    private void pause() {
        if (paused) return;
        paused = true;
        handler.removeCallbacks(tick);
        update();
    }

    private void renderList() {
        if (list == null) return;
        list.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(activity);
        for (BleScanner.Item item : items) {
            View row = inflater.inflate(R.layout.item_device, list, false);
            boolean isDefault = item.address.equalsIgnoreCase(defaultMac);
            boolean isKnown = known.contains(item.address.toUpperCase(Locale.ROOT));
            TextView name = row.findViewById(R.id.device_name);
            TextView detail = row.findViewById(R.id.device_detail);
            TextView badge = row.findViewById(R.id.device_badge);
            name.setText(displayName(item));
            String callsign = AppPrefs.getOwnCallsign(activity, item.address);
            String signal = UiUtils.signalLabel(activity, item.rssi);
            detail.setText(callsign.isEmpty()
                    ? activity.getString(R.string.startup_detail_new, signal)
                    : activity.getString(R.string.startup_detail_known, callsign, signal));
            badge.setVisibility(View.VISIBLE);
            badge.setText(isDefault ? R.string.startup_badge_yours
                    : isKnown ? R.string.startup_badge_known : R.string.startup_badge_new);
            UiUtils.tintBackground(row.findViewById(R.id.device_dot),
                    androidx.core.content.ContextCompat.getColor(activity,
                            isDefault ? R.color.status_green : R.color.on_surface_variant));
            row.setOnClickListener(v -> choose(item));
            // La dirección MAC no ocupa sitio en la fila, pero sigue a mano para quien la necesite.
            row.setOnLongClickListener(v -> {
                Toast.makeText(activity, item.address, Toast.LENGTH_LONG).show();
                pause();
                return true;
            });
            list.addView(row);
        }
        list.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private String displayName(BleScanner.Item item) {
        String name = item.name.isEmpty() ? AppPrefs.getKnownBleName(activity, item.address) : item.name;
        return name.isEmpty() ? activity.getString(R.string.device_unnamed) : name;
    }

    private void update() {
        if (done || status == null) return;
        String text;
        if (defaultMac.isEmpty()) {
            text = activity.getString(R.string.startup_pick_one);
        } else if (remaining <= 0 && !defaultVisible()) {
            text = activity.getString(R.string.startup_default_missing, defaultName);
        } else if (paused || remaining <= 0) {
            text = activity.getString(R.string.startup_paused, defaultName);
        } else {
            text = activity.getString(R.string.startup_countdown, defaultName, remaining);
        }
        if (items.isEmpty()) {
            text += "\n" + activity.getString(scanner.isScanning()
                    ? R.string.startup_searching : R.string.startup_empty);
        }
        status.setText(text);
    }

    /** 0 el de siempre, 1 los ya usados, 2 el resto (orden estable: dentro de cada grupo, por señal). */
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

    // ------------------------------------------------------------------
    // Conexión
    // ------------------------------------------------------------------

    /**
     * Conecta con el equipo elegido. Nunca se pide nada: su indicativo y SSID los averigua la
     * app del propio equipo en cuanto transmite o informa de su estado.
     */
    private void choose(BleScanner.Item item) {
        saveAlwaysChoice();
        close();
        AppPrefs.setBleDevice(activity, item.address,
                item.name.isEmpty() ? AppPrefs.getKnownBleName(activity, item.address) : item.name);
        AppPrefs.setSourceType(activity, AppPrefs.SOURCE_BLE);
        controller.connect();
    }

    private void connectDefault() {
        saveAlwaysChoice();
        close();
        controller.autoConnectTracker();
    }

    /** Conexión silenciosa con el equipo de siempre: se avisa con una barra, sin pantallas. */
    private void connectDirect() {
        close();
        controller.autoConnectTracker();
        activity.showConnectingBar(defaultName);
    }

    private void saveAlwaysChoice() {
        if (always != null && always.isChecked()) AppPrefs.setAlwaysConnect(activity, true);
    }

    private void close() {
        done = true;
        handler.removeCallbacksAndMessages(null);
        scanner.stop();
        if (dialog != null && dialog.isShowing()) {
            try {
                dialog.dismiss();
            } catch (IllegalArgumentException ignored) {
                // La ventana ya se había cerrado.
            }
        }
        dialog = null;
    }
}
