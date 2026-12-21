package es.aprsnavigator.app.ui;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import es.aprsnavigator.app.R;
import es.aprsnavigator.app.model.GpsIndicatorState;

/**
 * Dos indicadores compactos de funcionamiento del GPS: «GPS APRS» (GPS del tracker, que da la
 * posición de nuestro nodo) y «GPS móvil» (GNSS del teléfono). Cada uno muestra el número de
 * satélites dentro del símbolo, en verde si hay posición y en rojo si no.
 */
public class GpsIndicatorsView extends LinearLayout {
    private View aprsChip;
    private View mobileChip;
    private ImageView aprsBadge;
    private ImageView mobileBadge;
    private TextView aprsSats;
    private TextView mobileSats;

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
        setOrientation(VERTICAL);
        LayoutInflater.from(context).inflate(R.layout.view_gps_indicators, this, true);
        aprsChip = findViewById(R.id.gps_aprs_chip);
        mobileChip = findViewById(R.id.gps_mobile_chip);
        aprsBadge = findViewById(R.id.gps_aprs_badge);
        mobileBadge = findViewById(R.id.gps_mobile_badge);
        aprsSats = findViewById(R.id.gps_aprs_sats);
        mobileSats = findViewById(R.id.gps_mobile_sats);
    }

    public void setOnAprsClickListener(@Nullable OnClickListener listener) {
        aprsChip.setOnClickListener(listener);
    }

    public void setOnMobileClickListener(@Nullable OnClickListener listener) {
        mobileChip.setOnClickListener(listener);
    }

    public void bindAprs(GpsIndicatorState state, CharSequence description) {
        bind(aprsChip, aprsBadge, aprsSats, state, description);
    }

    public void bindMobile(GpsIndicatorState state, CharSequence description) {
        bind(mobileChip, mobileBadge, mobileSats, state, description);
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
