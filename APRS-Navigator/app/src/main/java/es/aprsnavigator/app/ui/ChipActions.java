package es.aprsnavigator.app.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.hardware.Sensor;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.Locale;
import java.util.function.Supplier;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.R;
import es.aprsnavigator.app.model.AprsNode;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.model.GpsStatusLogic;
import es.aprsnavigator.app.service.ConnectionController;

/**
 * Acciones de los indicadores de la fila superior: el chip Bluetooth abre la configuración y
 * los chips GPS APRS, GPS móvil y Brújula muestran sus datos en directo. El GPS del móvil y la
 * brújula se pueden desactivar desde su ventana; los chips desactivados se ven en gris.
 */
public final class ChipActions {
    private static final String PREFS = "chip_prefs";
    private static final String COMPASS = "compass_enabled";
    private static final String MOBILE = "mobile_gps_enabled";
    private static final String EXTRA_CONNECTION = "open_connection";
    private static final int GREY = 0xFF8A8A98;

    private ChipActions() {
    }

    // ------------------------------------------------------------------
    // Ajustes
    // ------------------------------------------------------------------

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean compassEnabled(Context context) {
        return prefs(context).getBoolean(COMPASS, true);
    }

    public static boolean mobileEnabled(Context context) {
        return prefs(context).getBoolean(MOBILE, true);
    }

    // ------------------------------------------------------------------
    // Enganche a la fila de indicadores
    // ------------------------------------------------------------------

    public static void attach(GpsIndicatorsView row) {
        row.findViewById(R.id.bt_chip).setOnClickListener(v -> openConnection(row));
        row.findViewById(R.id.gps_aprs_chip).setOnClickListener(v -> showTrackerGps(row));
        row.findViewById(R.id.gps_mobile_chip).setOnClickListener(v -> showMobileGps(row));
        row.findViewById(R.id.compass_chip).setOnClickListener(v -> showCompass(row));
    }

    /** Pone en gris los chips desactivados; se llama tras cada refresco de la fila. */
    public static void decorate(GpsIndicatorsView row) {
        Context context = row.getContext();
        boolean mobileOn = mobileEnabled(context);
        View mobileChip = row.findViewById(R.id.gps_mobile_chip);
        dim(mobileChip, !mobileOn);
        if (!mobileOn) {
            ImageView badge = row.findViewById(R.id.gps_mobile_badge);
            Drawable drawable = badge.getDrawable();
            if (drawable != null) {
                Drawable tinted = drawable.mutate();
                tinted.setTint(GREY);
                badge.setImageDrawable(tinted);
            }
            ((TextView) row.findViewById(R.id.gps_mobile_sats)).setText("-");
            describe(mobileChip, "GPS del móvil desactivado en la app");
        }
        boolean compassOn = compassEnabled(context);
        View compassChip = row.findViewById(R.id.compass_chip);
        dim(compassChip, !compassOn);
        if (!compassOn) {
            row.findViewById(R.id.compass_badge).setBackgroundTintList(ColorStateList.valueOf(GREY));
            describe(compassChip, "Brújula desactivada en la app");
        }
    }

    private static void dim(View chip, boolean dimmed) {
        ((ViewGroup) chip).getChildAt(0).setAlpha(dimmed ? 0.5f : 1.0f);
    }

    private static void describe(View view, String text) {
        view.setContentDescription(text);
        view.setTooltipText(text);
    }

    /** Abre Configuración si llegó el aviso desde otra pantalla (Navegar o Rastreo). */
    public static void handleIntent(MainActivity activity, Intent intent) {
        if (intent == null || !intent.getBooleanExtra(EXTRA_CONNECTION, false)) return;
        intent.removeExtra(EXTRA_CONNECTION);
        activity.openConnectionTab();
    }

    private static void openConnection(View view) {
        Activity activity = activityOf(view);
        if (activity == null) return;
        if (activity instanceof MainActivity) {
            ((MainActivity) activity).openConnectionTab();
            return;
        }
        Intent intent = new Intent(activity, MainActivity.class);
        intent.putExtra(EXTRA_CONNECTION, true);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        activity.startActivity(intent);
    }

    /** Aplica el cambio de un interruptor: reinicia GPS y brújula, o recrea la pantalla de Navegar y Rastreo. */
    private static void apply(GpsIndicatorsView row, Activity activity) {
        if (activity instanceof NavigationActivity) {
            activity.recreate();
            return;
        }
        row.restartGps();
        CompassSensor compass = row.compass();
        compass.stop();
        compass.start();
        row.refresh();
    }

    // ------------------------------------------------------------------
    // Ventanas de datos en directo
    // ------------------------------------------------------------------

    private static void showTrackerGps(GpsIndicatorsView row) {
        Activity activity = activityOf(row);
        if (activity == null) return;
        live(builder(activity, "GPS APRS (tracker)"), () -> trackerText(activity));
    }

    private static void showMobileGps(GpsIndicatorsView row) {
        Activity activity = activityOf(row);
        if (activity == null) return;
        boolean enabled = mobileEnabled(activity);
        MobileGpsMonitor monitor = row.mobileGps();
        AlertDialog.Builder builder = builder(activity, "GPS del móvil");
        builder.setPositiveButton(enabled ? "Desactivar" : "Activar", (d, w) -> {
            prefs(activity).edit().putBoolean(MOBILE, !enabled).apply();
            apply(row, activity);
        });
        if (enabled && !monitor.hasPermission()) {
            builder.setNeutralButton("Permisos", (d, w) -> {
                if (activity.shouldShowRequestPermissionRationale(android.Manifest.permission.ACCESS_FINE_LOCATION)) {
                    activity.requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,
                            android.Manifest.permission.ACCESS_COARSE_LOCATION}, 9001);
                } else {
                    open(activity, new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", activity.getPackageName(), null)));
                }
            });
        } else if (enabled && !monitor.isGpsEnabled()) {
            builder.setNeutralButton("Ajustes", (d, w) ->
                    open(activity, new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
        }
        boolean[] hadPermission = {monitor.hasPermission()};
        live(builder, () -> {
            // Si se concede el permiso con la ventana abierta, el GPS arranca solo.
            if (!hadPermission[0] && monitor.hasPermission()) {
                hadPermission[0] = true;
                row.restartGps();
            }
            return mobileText(activity, monitor);
        });
    }

    private static void showCompass(GpsIndicatorsView row) {
        Activity activity = activityOf(row);
        if (activity == null) return;
        boolean enabled = compassEnabled(activity);
        CompassSensor compass = row.compass();
        AlertDialog.Builder builder = builder(activity, "Brújula");
        builder.setPositiveButton(enabled ? "Desactivar" : "Activar", (d, w) -> {
            prefs(activity).edit().putBoolean(COMPASS, !enabled).apply();
            apply(row, activity);
        });
        live(builder, () -> compassText(activity, compass));
    }

    private static AlertDialog.Builder builder(Activity activity, String title) {
        return new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(title).setNegativeButton("Cerrar", null);
    }

    /** Muestra el diálogo y refresca su texto cada segundo mientras esté abierto. */
    private static void live(AlertDialog.Builder builder, Supplier<String> text) {
        AlertDialog dialog = builder.setMessage(text.get()).create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable refresh = new Runnable() {
            @Override
            public void run() {
                if (!dialog.isShowing()) return;
                String now = text.get();
                TextView message = dialog.findViewById(android.R.id.message);
                if (message != null && !now.contentEquals(message.getText())) message.setText(now);
                handler.postDelayed(this, 1000L);
            }
        };
        dialog.setOnDismissListener(d -> handler.removeCallbacks(refresh));
        dialog.show();
        handler.postDelayed(refresh, 1000L);
    }

    private static void open(Activity activity, Intent intent) {
        try {
            activity.startActivity(intent);
        } catch (Exception ignored) {
            // Sin pantalla de ajustes disponible: no hay nada más que hacer.
        }
    }

    private static Activity activityOf(View view) {
        Context context = view.getContext();
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Textos
    // ------------------------------------------------------------------

    private static String compassText(Activity activity, CompassSensor compass) {
        if (!compassEnabled(activity)) {
            return "Desactivada en la app.\nAPRS Navigator no usa el sensor de orientación.";
        }
        Sensor sensor = compass.sensor();
        if (sensor == null) return "Este móvil no tiene sensor de orientación.";
        StringBuilder sb = new StringBuilder();
        boolean calibrate = compass.needsCalibration();
        line(sb, "Estado", compass.isWorking() ? "funcionando" : calibrate ? "necesita calibración" : "sin lecturas");
        float heading = compass.heading();
        if (!Float.isNaN(heading)) line(sb, "Rumbo magnético", num(heading % 360f, 0) + "°");
        line(sb, "Sensor", sensor.getName());
        line(sb, "Fabricante", sensor.getVendor());
        if (calibrate) sb.append("\nMueve el móvil dibujando un ocho para calibrar.");
        return sb.toString().trim();
    }

    private static String mobileText(Activity activity, MobileGpsMonitor monitor) {
        if (!mobileEnabled(activity)) {
            return "Desactivado en la app.\nAPRS Navigator no usa el GPS del móvil.";
        }
        if (!monitor.hasPermission()) {
            return monitor.hasApproximatePermissionOnly()
                    ? "Solo hay permiso de ubicación aproximada." : "Sin permiso de ubicación.";
        }
        if (!monitor.isGpsEnabled()) return "La ubicación está apagada en el móvil.";
        StringBuilder sb = new StringBuilder();
        line(sb, "Posición fijada", monitor.getState().ok ? "sí" : "no, buscando");
        line(sb, "Satélites usados", String.valueOf(monitor.usedSats()));
        line(sb, "Satélites visibles", String.valueOf(monitor.visibleSats()));
        Location last = null;
        try {
            last = ((LocationManager) activity.getSystemService(Context.LOCATION_SERVICE))
                    .getLastKnownLocation(LocationManager.GPS_PROVIDER);
        } catch (SecurityException ignored) {
            // Sin permiso: se omiten los datos de la última posición.
        }
        if (last != null) {
            sb.append('\n');
            line(sb, "Latitud", num(last.getLatitude(), 5));
            line(sb, "Longitud", num(last.getLongitude(), 5));
            if (last.hasAccuracy()) line(sb, "Precisión", "±" + num(last.getAccuracy(), 0) + " m");
            if (last.hasAltitude()) line(sb, "Altitud (elipsoidal)", num(last.getAltitude(), 0) + " m");
            if (last.hasSpeed()) line(sb, "Velocidad", num(last.getSpeed() * 3.6, 0) + " km/h");
            if (last.hasBearing()) line(sb, "Rumbo", num(last.getBearing(), 0) + "°");
            line(sb, "Última posición",
                    ago((SystemClock.elapsedRealtimeNanos() - last.getElapsedRealtimeNanos()) / 1_000_000L));
        }
        return sb.toString().trim();
    }

    private static String trackerText(Activity activity) {
        AprsApp app = (AprsApp) activity.getApplication();
        ConnectionController controller = app.getConnectionController();
        ConnectionSnapshot s = controller.getSnapshot();
        String own = controller.getOwnCallsign().trim().toUpperCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder();
        line(sb, "Indicativo", own.isEmpty() ? "sin identificar" : own);
        boolean connected = s.isConnected();
        line(sb, "Enlace", connected ? "conectado (" + s.sourceType.toUpperCase(Locale.ROOT) + ")" : "sin conexión");
        if (connected) line(sb, "Tramas recibidas", String.valueOf(s.packetCount));
        if (connected && s.trackerGpsHasStatus && s.trackerGpsStatusAt > 0) {
            String fix = now - s.trackerGpsStatusAt <= GpsStatusLogic.TRACKER_STATUS_FRESH_MS
                    ? (s.trackerGpsFix ? "sí" : "no") : "estado caducado";
            line(sb, "Posición fijada", fix);
            line(sb, "Satélites", s.trackerGpsSats >= 0 ? String.valueOf(s.trackerGpsSats) : "no informados");
            line(sb, "Último estado", ago(now - s.trackerGpsStatusAt));
        } else {
            line(sb, "Estado del GPS", "el tracker no lo ha informado");
        }
        if (s.trackerOwnPositionAt > 0) line(sb, "Última baliza propia", ago(now - s.trackerOwnPositionAt));
        AprsNode node = own.isEmpty() ? null : app.getNodeRepository().getNode(own);
        if (node != null && node.isPositioned()) {
            sb.append('\n');
            line(sb, "Latitud", num(node.lat, 5));
            line(sb, "Longitud", num(node.lon, 5));
            if (node.altitudeMeters != null) line(sb, "Altitud", num(node.altitudeMeters, 0) + " m");
            if (node.speedKnots != null) line(sb, "Velocidad", num(node.speedKnots * 1.852, 0) + " km/h");
            if (node.course != null) line(sb, "Rumbo", num(node.course, 0) + "°");
            if (node.lastPositionTime > 0) line(sb, "Posición recibida", ago(now - node.lastPositionTime));
        }
        return sb.toString().trim();
    }

    private static void line(StringBuilder sb, String label, String value) {
        sb.append(label).append(": ").append(value).append('\n');
    }

    private static String num(double value, int decimals) {
        return String.format(Locale.ROOT, "%." + decimals + "f", value);
    }

    private static String ago(long millis) {
        long s = Math.max(0L, millis / 1000L);
        if (s < 60) return "hace " + s + " s";
        if (s < 3600) return "hace " + (s / 60) + " min";
        return "hace " + (s / 3600) + " h " + ((s % 3600) / 60) + " min";
    }
}
