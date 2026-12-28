package es.aprsnavigator.app.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;

import androidx.core.content.ContextCompat;

import org.osmdroid.views.MapView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import es.aprsnavigator.app.R;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.map.OfflineMapManager;
import es.aprsnavigator.app.map.OfflineTileArray;
import es.aprsnavigator.app.map.OfflineTileProvider;
import es.aprsnavigator.app.map.TileMath;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.model.NodeRole;

/** Pequeñas utilidades de presentación compartidas por las pantallas. */
public final class UiUtils {
    private UiUtils() {
    }

    public static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /**
     * Mapa osmdroid 100 % offline: nunca pide teselas a la red y usa la base local con
     * aviso de tesela ausente. Devuelve el MapView ya configurado y listo para añadir al layout.
     */
    public static MapView createOfflineMap(Context ctx, OfflineMapManager mapManager, double maxZoom) {
        OfflineTileProvider provider = new OfflineTileProvider(ctx, mapManager);
        OfflineTileArray tileProvider = new OfflineTileArray(provider, mapPlaceholderDrawable(ctx));
        MapView mapView = new MapView(ctx, tileProvider);
        mapView.setId(View.generateViewId());
        mapView.setMultiTouchControls(true);
        mapView.setBuiltInZoomControls(false);
        mapView.setTilesScaledToDpi(false);
        mapView.setUseDataConnection(false);
        mapView.setMinZoomLevel(7.0);
        mapView.setMaxZoomLevel(maxZoom);
        mapView.setHorizontalMapRepetitionEnabled(false);
        mapView.setVerticalMapRepetitionEnabled(false);
        return mapView;
    }

    /** Kilómetro que se ve en el lado corto del mapa al centrar o seguir una estación. */
    public static final double FOLLOW_VIEW_METERS = 1000.0;

    /** Zoom para ver {@link #FOLLOW_VIEW_METERS} en el lado corto del mapa. */
    public static double followZoom(MapView mapView, double lat) {
        int side = Math.min(mapView.getWidth(), mapView.getHeight());
        double zoom = TileMath.zoomForViewWidth(FOLLOW_VIEW_METERS, lat, side);
        if (Double.isNaN(zoom)) return 17.0;
        return Math.max(mapView.getMinZoomLevel(), Math.min(mapView.getMaxZoomLevel(), zoom));
    }

    /** Tesela de aviso para las zonas que no están descargadas. */
    public static Drawable mapPlaceholderDrawable(Context ctx) {
        Bitmap bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(ContextCompat.getColor(ctx, R.color.map_placeholder_bg));
        Paint grid = new Paint();
        grid.setColor(0xFFE1E4DA);
        grid.setStrokeWidth(1f);
        for (int i = 0; i <= 256; i += 64) {
            canvas.drawLine(i, 0, i, 256, grid);
            canvas.drawLine(0, i, 256, i, grid);
        }
        Paint title = new Paint(Paint.ANTI_ALIAS_FLAG);
        title.setColor(0xFF8A9188);
        title.setTextAlign(Paint.Align.CENTER);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(17f);
        canvas.drawText(ctx.getString(R.string.map_placeholder_title), 128f, 120f, title);
        title.setTypeface(Typeface.DEFAULT);
        title.setTextSize(11.5f);
        canvas.drawText(ctx.getString(R.string.map_placeholder_subtitle), 128f, 142f, title);
        return new BitmapDrawable(ctx.getResources(), bitmap);
    }

    /**
     * Botón «TX baliza»: transmite una baliza de posición y dice en pantalla qué ha pasado.
     * Se usa igual desde el mapa, Navegar y Rastreo.
     */
    public static void sendBeacon(Context ctx) {
        es.aprsnavigator.app.service.ConnectionController controller =
                ((es.aprsnavigator.app.AprsApp) ctx.getApplicationContext()).getConnectionController();
        es.aprsnavigator.app.service.ConnectionController.BeaconResult result = controller.sendBeaconNow();
        int msg;
        switch (result) {
            case SENT:
                android.widget.Toast.makeText(ctx, ctx.getString(R.string.beacon_sent,
                        controller.getOwnCallsign()), android.widget.Toast.LENGTH_SHORT).show();
                return;
            case NO_TRANSPORT:
                msg = R.string.beacon_failed_no_tx;
                break;
            case NO_CALLSIGN:
                msg = R.string.beacon_failed_no_call;
                break;
            case NO_POSITION:
                msg = R.string.beacon_failed_no_position;
                break;
            default:
                msg = R.string.beacon_failed;
                break;
        }
        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show();
    }

    /**
     * Calidad de la señal en palabras. Los dBm no le dicen nada a casi nadie y en la lista de
     * equipos lo único que importa es si está cerca o lejos.
     */
    public static String signalLabel(Context ctx, int rssi) {
        int res;
        if (rssi >= -65) res = R.string.signal_very_good;
        else if (rssi >= -80) res = R.string.signal_good;
        else if (rssi >= -92) res = R.string.signal_weak;
        else res = R.string.signal_very_weak;
        return ctx.getString(res);
    }

    /** Texto legible del origen del indicativo propio (estado, tramas, GATT, nombre o deducción). */
    public static String ownCallsignSourceLabel(Context ctx, String source) {
        if (AppPrefs.CALL_FROM_MANUAL.equals(source)) return ctx.getString(R.string.own_src_manual);
        if (AppPrefs.CALL_FROM_STATUS.equals(source)) return ctx.getString(R.string.own_src_status);
        if (AppPrefs.CALL_FROM_TX.equals(source)) return ctx.getString(R.string.own_src_tx);
        if (AppPrefs.CALL_FROM_GATT.equals(source)) return ctx.getString(R.string.own_src_gatt);
        if (AppPrefs.CALL_FROM_DEDUCTED.equals(source)) return ctx.getString(R.string.own_src_deducted);
        if (AppPrefs.CALL_FROM_STORED.equals(source)) return ctx.getString(R.string.own_src_stored);
        if (AppPrefs.CALL_FROM_NAME.equals(source)) return ctx.getString(R.string.own_src_name);
        return ctx.getString(R.string.own_src_name);
    }

    public static int roleColor(Context context, NodeRole role) {
        int res;
        if (role == null) role = NodeRole.UNKNOWN;
        switch (role) {
            case TRACKER:
                res = R.color.role_tracker;
                break;
            case DIGI:
                res = R.color.role_digi;
                break;
            case IGATE:
                res = R.color.role_igate;
                break;
            case WEATHER:
                res = R.color.role_weather;
                break;
            case STATION:
                res = R.color.role_station;
                break;
            default:
                res = R.color.role_unknown;
                break;
        }
        return ContextCompat.getColor(context, res);
    }

    public static int statusColor(Context context, ConnectionSnapshot.State state) {
        int res;
        if (state == null) state = ConnectionSnapshot.State.DISCONNECTED;
        switch (state) {
            case CONNECTED:
                res = R.color.status_green;
                break;
            case CONNECTING:
            case RECONNECTING:
                res = R.color.status_amber;
                break;
            case ERROR:
                res = R.color.status_red;
                break;
            default:
                res = R.color.status_gray;
                break;
        }
        return ContextCompat.getColor(context, res);
    }

    public static void tintBackground(View view, int color) {
        if (view == null || view.getBackground() == null) return;
        view.getBackground().mutate().setTint(color);
    }

    /** Fondo redondeado semitransparente para las etiquetas de rol. */
    public static GradientDrawable badgeBackground(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setCornerRadius(18f);
        int alpha = 40;
        d.setColor((color & 0x00FFFFFF) | (alpha << 24));
        return d;
    }

    public static String timeAgo(Context context, long timestamp, long now) {
        if (timestamp <= 0) return "";
        long diff = Math.max(0, now - timestamp);
        long seconds = diff / 1000L;
        if (seconds < 5) return context.getString(R.string.node_last_seen_now);
        if (seconds < 60) return context.getString(R.string.node_last_seen_seconds, (int) seconds);
        long minutes = seconds / 60;
        if (minutes < 60) return context.getString(R.string.node_last_seen_minutes, (int) minutes);
        long hours = minutes / 60;
        if (hours < 24) return context.getString(R.string.node_last_seen_hours, (int) hours);
        return context.getString(R.string.node_last_seen_days, (int) (hours / 24));
    }

    public static String speedKmh(Double knots) {
        if (knots == null) return "";
        return String.format(Locale.getDefault(), "%.0f", knots * 1.852);
    }

    /** Hora local de la última trama: HH:mm. */
    public static String formatClockTime(long timestamp) {
        if (timestamp <= 0) return "--:--";
        return Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault())
                .toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"));
    }

    /**
     * Hora de la última trama para etiquetas y listas: «HH:mm» si es de hoy,
     * «ayer HH:mm» si fue el día anterior y «dd/MM HH:mm» si es más antigua.
     */
    public static String formatLastPacketTime(Context context, long timestamp, long now) {
        if (timestamp <= 0) return "--:--";
        ZoneId zone = ZoneId.systemDefault();
        LocalDate day = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate();
        LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        String clock = formatClockTime(timestamp);
        if (day.equals(today)) return clock;
        if (day.equals(today.minusDays(1))) return context.getString(R.string.last_time_yesterday, clock);
        return DateTimeFormatter.ofPattern("dd/MM HH:mm").format(Instant.ofEpochMilli(timestamp).atZone(zone));
    }
}
