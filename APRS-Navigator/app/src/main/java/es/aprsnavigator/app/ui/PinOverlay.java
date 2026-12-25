package es.aprsnavigator.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;

import androidx.core.content.ContextCompat;

import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Overlay;

import es.aprsnavigator.app.R;

/**
 * Chincheta que el usuario pone con una pulsación larga, con el botón «Rastreo» encima.
 * Tocar en otro punto del mapa la quita.
 */
final class PinOverlay extends Overlay {
    interface Listener {
        /** Se ha colocado: el mapa no debe moverse solo. */
        void onPinPlaced();

        void onGoToPin(double lat, double lon);
    }

    private final float density;
    private final Listener listener;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int colorPin;
    private final int colorButton;
    private final RectF button = new RectF();
    private GeoPoint pin;

    PinOverlay(Context context, Listener listener) {
        this.listener = listener;
        density = context.getResources().getDisplayMetrics().density;
        colorPin = ContextCompat.getColor(context, R.color.status_red);
        colorButton = ContextCompat.getColor(context, R.color.primary);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(2f));
        stroke.setColor(Color.WHITE);
        text.setColor(Color.WHITE);
        text.setTextSize(dp(15f));
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setTextAlign(Paint.Align.CENTER);
    }

    private float dp(float v) {
        return v * density;
    }

    @Override
    public void draw(Canvas canvas, MapView mapView, boolean shadow) {
        if (shadow || pin == null) return;
        Point p = mapView.getProjection().toPixels(pin, null);
        // La punta de la chincheta marca el sitio elegido.
        float cy = p.y - dp(28f);
        Path tail = new Path();
        tail.moveTo(p.x - dp(9f), cy + dp(7f));
        tail.lineTo(p.x, p.y);
        tail.lineTo(p.x + dp(9f), cy + dp(7f));
        tail.close();
        fill.setColor(colorPin);
        canvas.drawPath(tail, fill);
        canvas.drawCircle(p.x, cy, dp(12f), fill);
        canvas.drawCircle(p.x, cy, dp(12f), stroke);
        fill.setColor(Color.WHITE);
        canvas.drawCircle(p.x, cy, dp(4.5f), fill);

        button.set(p.x - dp(52f), cy - dp(56f), p.x + dp(52f), cy - dp(20f));
        fill.setColor(colorButton);
        canvas.drawRoundRect(button, dp(18f), dp(18f), fill);
        canvas.drawRoundRect(button, dp(18f), dp(18f), stroke);
        Paint.FontMetrics fm = text.getFontMetrics();
        canvas.drawText("Rastreo", button.centerX(), button.centerY() - (fm.ascent + fm.descent) / 2f, text);
    }

    @Override
    public boolean onLongPress(MotionEvent e, MapView mapView) {
        GeoPoint point = (GeoPoint) mapView.getProjection().fromPixels((int) e.getX(), (int) e.getY());
        pin = new GeoPoint(point.getLatitude(), point.getLongitude());
        mapView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        listener.onPinPlaced();
        mapView.invalidate();
        return true;
    }

    @Override
    public boolean onSingleTapConfirmed(MotionEvent e, MapView mapView) {
        if (pin == null) return false;
        if (button.contains(e.getX(), e.getY())) {
            listener.onGoToPin(pin.getLatitude(), pin.getLongitude());
            return true;
        }
        pin = null;
        mapView.invalidate();
        return false;
    }
}
