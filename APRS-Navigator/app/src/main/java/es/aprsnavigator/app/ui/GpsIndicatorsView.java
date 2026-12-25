package es.aprsnavigator.app.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.util.Locale;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.R;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.model.GpsIndicatorState;
import es.aprsnavigator.app.model.GpsStatusLogic;
import es.aprsnavigator.app.service.ConnectionController;

/**
 * Fila de estado común a todas las pantallas con mapa, en este orden: Bluetooth (verde con el
 * tracker enlazado, rojo hasta entonces), «GPS APRS», «GPS móvil» (satélites dentro del símbolo) y brújula
 * del teléfono (verde si funciona, rojo si no). Se actualiza sola mientras está visible.
 */
public class GpsIndicatorsView extends LinearLayout {
    private View aprsChip;
    private View mobileChip;
    private ImageView aprsBadge;
    private ImageView mobileBadge;
    private TextView aprsSats;
    private TextView mobileSats;
    private View btChip;
    private ImageView btBadge;
    private TextView btCallsign;
    private View compassChip;
    private ImageView compassBadge;

    private MobileGpsMonitor mobileGps;
    private CompassSensor compass;
    private ConnectionController controller;
    private boolean running;
    private final Handler handler = new Handler(Looper.getMainLooper());
    /** Cada segundo caducan la fijación GPS, el estado del tracker y los datos de la brújula. */
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 1000L);
        }
    };

    public GpsIndicatorsView(Context context) {
        super(context);
        init(context);
    }

    public GpsIndicatorsView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public GpsIndicatorsView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        setOrientation(HORIZONTAL);
        LayoutInflater.from(context).inflate(R.layout.view_gps_indicators, this, true);
        aprsChip = findViewById(R.id.gps_aprs_chip);
        mobileChip = findViewById(R.id.gps_mobile_chip);
        aprsBadge = findViewById(R.id.gps_aprs_badge);
        mobileBadge = findViewById(R.id.gps_mobile_badge);
        aprsSats = findViewById(R.id.gps_aprs_sats);
        mobileSats = findViewById(R.id.gps_mobile_sats);
        btChip = findViewById(R.id.bt_chip);
        btBadge = findViewById(R.id.bt_badge);
        btCallsign = findViewById(R.id.bt_callsign);
        compassChip = findViewById(R.id.compass_chip);
        compassBadge = findViewById(R.id.compass_badge);
        mobileGps = new MobileGpsMonitor(context);
        compass = new CompassSensor(context, (heading, needsCalibration) -> { });
        controller = ((AprsApp) context.getApplicationContext()).getConnectionController();
        ChipActions.attach(this);
    }

    /** Los chips ya llevan sus propias acciones (ChipActions); estos métodos se conservan sin efecto. */
    public void setOnAprsClickListener(@Nullable OnClickListener listener) {
    }

    public void setOnMobileClickListener(@Nullable OnClickListener listener) {
    }

    public void setOnBluetoothClickListener(@Nullable OnClickListener listener) {
    }

    MobileGpsMonitor mobileGps() {
        return mobileGps;
    }

    CompassSensor compass() {
        return compass;
    }

    /** Se llama al mostrarse u ocultarse la pantalla, la pestaña o la app. */
    @Override
    public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        if (isVisible == running) return;
        running = isVisible;
        handler.removeCallbacks(tick);
        if (isVisible) {
            mobileGps.start(this::refresh);
            compass.start();
            handler.post(tick);
        } else {
            mobileGps.stop();
            compass.stop();
        }
    }

    /** Vuelve a registrar el GPS, por ejemplo tras conceder el permiso. */
    void restartGps() {
        if (running) mobileGps.start(this::refresh);
    }

    void refresh() {
        ConnectionSnapshot s = controller.getSnapshot();
        String own = controller.getOwnCallsign().trim().toUpperCase(Locale.ROOT);
        boolean linked = s.isConnected() && (AppPrefs.SOURCE_BLE.equals(s.sourceType)
                || AppPrefs.SOURCE_SPP.equals(s.sourceType));
        String label = own.isEmpty() ? getContext().getString(R.string.bt_indicator_no_callsign) : own;
        btBadge.setBackgroundTintList(color(linked ? R.color.status_green : R.color.status_red));
        btCallsign.setText(label);
        describe(btChip, getContext().getString(linked
                ? R.string.bt_indicator_linked : R.string.bt_indicator_unlinked, label));

        GpsIndicatorState aprs = GpsStatusLogic.tracker(s, System.currentTimeMillis());
        bind(aprsChip, aprsBadge, aprsSats, aprs, trackerGpsDescription(aprs));
        GpsIndicatorState mobile = mobileGps.getState();
        bind(mobileChip, mobileBadge, mobileSats, mobile, mobileGpsDescription(mobile));

        boolean working = compass.isWorking();
        compassBadge.setBackgroundTintList(color(working ? R.color.status_green : R.color.status_red));
        describe(compassChip, getContext().getString(working
                ? R.string.compass_indicator_ok : R.string.compass_indicator_bad));
        ChipActions.decorate(this);
    }

    private ColorStateList color(int res) {
        return ColorStateList.valueOf(ContextCompat.getColor(getContext(), res));
    }

    private static void describe(View chip, CharSequence description) {
        chip.setContentDescription(description);
        chip.setTooltipText(description);
    }

    private CharSequence trackerGpsDescription(GpsIndicatorState state) {
        Resources res = getResources();
        if (state.ok) {
            return state.hasSatellites()
                    ? res.getQuantityString(R.plurals.gps_aprs_ok_sats, state.satellites, state.satellites)
                    : res.getString(R.string.gps_aprs_ok_unknown);
        }
        return state.hasSatellites()
                ? res.getQuantityString(R.plurals.gps_aprs_no_fix_sats, state.satellites, state.satellites)
                : res.getString(R.string.gps_aprs_no_fix_unknown);
    }

    CharSequence mobileGpsDescription(GpsIndicatorState state) {
        Resources res = getResources();
        if (mobileGps.hasApproximatePermissionOnly()) return res.getString(R.string.gps_mobile_approximate);
        if (!mobileGps.hasPermission()) return res.getString(R.string.gps_mobile_no_permission);
        if (!mobileGps.isGpsEnabled()) return res.getString(R.string.gps_mobile_disabled);
        int sats = Math.max(0, state.satellites);
        return res.getQuantityString(state.ok ? R.plurals.gps_mobile_ok : R.plurals.gps_mobile_no_fix,
                sats, sats);
    }

    private void bind(View chip, ImageView badge, TextView sats, GpsIndicatorState state,
                      CharSequence description) {
        Context ctx = getContext();
        int color = ContextCompat.getColor(ctx, state.ok ? R.color.status_green : R.color.status_red);
        Drawable drawable = badge.getDrawable();
        if (drawable != null) {
            drawable = drawable.mutate();
            drawable.setTint(color);
            badge.setImageDrawable(drawable);
        } else {
            badge.setColorFilter(color);
        }
        sats.setText(state.hasSatellites()
                ? String.valueOf(state.satellites)
                : ctx.getString(R.string.gps_sats_unknown));
        chip.setContentDescription(description);
        chip.setTooltipText(description);
    }
}
