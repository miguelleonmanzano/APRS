package es.aprsnavigator.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.RectF;
import android.graphics.Typeface;

import androidx.core.content.ContextCompat;

import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.Projection;
import org.osmdroid.views.overlay.Overlay;

import java.util.ArrayList;
import java.util.List;

import es.aprsnavigator.app.R;
import es.aprsnavigator.app.model.AprsNode;

/**
 * Capa de navegación: posición actual (azul, con rumbo si se conoce), destino APRS
 * con su última hora de trama, y línea de rumbo/dirección entre ambos.
 */
public class NavigationOverlay extends Overlay {
    private final Context context;
    private final float density;
    private final int colorPrimary;
    private final int colorOnSurface;
    private final int colorOnSurfaceVariant;
    private final Paint lineCasing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint timePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint userLabelBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint userLabelTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private GeoPoint user;
    private float userBearing = Float.NaN;
    private AprsNode target;
    private AprsNode own;
    private List<GeoPoint> route = new ArrayList<>();
    private final Paint routePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final OwnGlow ownGlow;

    public NavigationOverlay(Context context) {
        this.context = context.getApplicationContext();
        density = context.getResources().getDisplayMetrics().density;
        ownGlow = new OwnGlow(density);
        colorPrimary = ContextCompat.getColor(context, R.color.primary);
        colorOnSurface = ContextCompat.getColor(context, R.color.on_surface);
        colorOnSurfaceVariant = ContextCompat.getColor(context, R.color.on_surface_variant);

        lineCasing.setStyle(Paint.Style.STROKE);
        lineCasing.setStrokeWidth(dp(6f));
        lineCasing.setColor(0xCCFFFFFF);
        lineCasing.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(3.2f));
        linePaint.setColor(colorPrimary);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setPathEffect(new DashPathEffect(new float[]{dp(10f), dp(7f)}, 0f));

        routePaint.setStyle(Paint.Style.STROKE);
        routePaint.setStrokeWidth(dp(4f));
        routePaint.setColor(ContextCompat.getColor(context, R.color.role_tracker));
        routePaint.setStrokeCap(Paint.Cap.ROUND);
        routePaint.setStrokeJoin(Paint.Join.ROUND);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(dp(2f));
        strokePaint.setColor(Color.WHITE);
        glyphPaint.setStyle(Paint.Style.FILL);
        glyphPaint.setColor(Color.WHITE);
        haloPaint.setStyle(Paint.Style.FILL);
        haloPaint.setColor((colorPrimary & 0x00FFFFFF) | (55 << 24));

        labelBgPaint.setColor(0xF2FFFFFF);
        labelStrokePaint.setStyle(Paint.Style.STROKE);
        labelStrokePaint.setStrokeWidth(dp(1.2f));
        labelStrokePaint.setColor(colorPrimary);
        titlePaint.setColor(colorOnSurface);
        titlePaint.setTextSize(sp(12.5f));
        titlePaint.setTypeface(Typeface.DEFAULT_BOLD);
        timePaint.setColor(colorOnSurfaceVariant);
        timePaint.setTextSize(sp(10f));

        userLabelBgPaint.setColor(colorPrimary);
        userLabelTextPaint.setColor(Color.WHITE);
        userLabelTextPaint.setTextSize(sp(10f));
        userLabelTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
    }

    private float dp(float v) {
        return v * density;
    }

    private float sp(float v) {
        return v * density * 0.96f;
    }

    public void setData(GeoPoint user, float userBearing, AprsNode target) {
        this.user = user;
        this.userBearing = userBearing;
        this.target = target;
    }

    /** Ruta recorrida hasta ahora. */
    public void setRoute(List<GeoPoint> route) {
        this.route = route;
    }

    /** Estación conectada por Bluetooth (puede ser null si no tiene posición). */
    public void setOwn(AprsNode own) {
        this.own = own;
    }

    @Override
    public void draw(Canvas canvas, MapView mapView, boolean shadow) {
        if (shadow) return;
        Projection projection = mapView.getProjection();

        Point targetPoint = null;
        if (target != null && target.isPositioned()) {
            targetPoint = projection.toPixels(new GeoPoint(target.lat, target.lon), null);
        }
        Point userPoint = user == null ? null : projection.toPixels(user, null);

        if (route.size() > 1) {
            Path path = new Path();
            Point p = new Point();
            for (int i = 0; i < route.size(); i++) {
                projection.toPixels(route.get(i), p);
                if (i == 0) path.moveTo(p.x, p.y);
                else path.lineTo(p.x, p.y);
            }
            canvas.drawPath(path, lineCasing);
            canvas.drawPath(path, routePaint);
        }

        // 1) Línea de rumbo entre la posición actual y el destino.
        if (userPoint != null && targetPoint != null) {
            canvas.drawLine(userPoint.x, userPoint.y, targetPoint.x, targetPoint.y, lineCasing);
            canvas.drawLine(userPoint.x, userPoint.y, targetPoint.x, targetPoint.y, linePaint);
        }

        // 2) Marcador de destino con indicativo y hora de la última trama.
        if (target != null && targetPoint != null) {
            float x = targetPoint.x;
            float y = targetPoint.y;
            canvas.drawCircle(x, y, dp(21f), haloPaint);
            int color = UiUtils.roleColor(context, target.role);
            markerPaint.setColor(color);
            canvas.drawCircle(x, y, dp(10f), markerPaint);
            canvas.drawCircle(x, y, dp(10f), strokePaint);
            // Punto blanco interior (destino)
            glyphPaint.setColor(Color.WHITE);
            canvas.drawCircle(x, y, dp(3.4f), glyphPaint);
            drawTargetLabel(canvas, mapView, x, y, target);
        }

        // 3) Posición actual (azul) con flecha de rumbo si el GPS la proporciona.
        if (userPoint != null) {
            float x = userPoint.x;
            float y = userPoint.y;
            canvas.drawCircle(x, y, dp(14f), haloPaint);
            markerPaint.setColor(ContextCompat.getColor(context, R.color.role_tracker));
            canvas.drawCircle(x, y, dp(8.5f), markerPaint);
            canvas.drawCircle(x, y, dp(8.5f), strokePaint);
            glyphPaint.setColor(Color.WHITE);
            if (!Float.isNaN(userBearing)) {
                canvas.save();
                canvas.rotate(userBearing, x, y);
                Path arrow = new Path();
                float s = dp(4.6f);
                arrow.moveTo(x, y - s * 1.15f);
                arrow.lineTo(x + s * 0.95f, y + s * 0.95f);
                arrow.lineTo(x, y + s * 0.45f);
                arrow.lineTo(x - s * 0.95f, y + s * 0.95f);
                arrow.close();
                canvas.drawPath(arrow, glyphPaint);
                canvas.restore();
            } else {
                canvas.drawCircle(x, y, dp(2.8f), glyphPaint);
            }
            drawUserTag(canvas, mapView, x, y);
        }

        // 4) Nuestra estación, por encima de todo.
        if (own != null && own.isPositioned()) {
            Point p = projection.toPixels(new GeoPoint(own.lat, own.lon), null);
            ownGlow.draw(canvas, p.x, p.y);
            markerPaint.setColor(ContextCompat.getColor(context, R.color.role_tracker));
            canvas.drawCircle(p.x, p.y, dp(10f), markerPaint);
            canvas.drawCircle(p.x, p.y, dp(10f), strokePaint);
            drawTargetLabel(canvas, mapView, p.x, p.y, own);
        }
    }

    private void drawTargetLabel(Canvas canvas, MapView mapView, float x, float y, AprsNode node) {
        String title = node.callsign;
        // La chincheta no es una estación: no tiene hora de trama.
        String time = node.lastSeen == 0 ? context.getString(R.string.nav_pin_role)
                : UiUtils.formatLastPacketTime(context, node.lastSeen, System.currentTimeMillis());
        Paint.FontMetrics fm1 = titlePaint.getFontMetrics();
        Paint.FontMetrics fm2 = timePaint.getFontMetrics();
        float padH = dp(6f);
        float padV = dp(3.5f);
        float lineGap = dp(1f);
        float width = Math.max(titlePaint.measureText(title), timePaint.measureText(time)) + padH * 2f;
        float h1 = fm1.descent - fm1.ascent;
        float h2 = fm2.descent - fm2.ascent;
        float height = h1 + lineGap + h2 + padV * 2f;
        float left = x + dp(15f);
        float top = y - height / 2f;
        if (left + width > mapView.getWidth() - dp(6f)) {
            left = x - dp(15f) - width;
        }
        RectF rect = new RectF(left, top, left + width, top + height);
        canvas.drawRoundRect(rect, dp(7f), dp(7f), labelBgPaint);
        canvas.drawRoundRect(rect, dp(7f), dp(7f), labelStrokePaint);
        float baseline1 = rect.top + padV - fm1.ascent;
        canvas.drawText(title, rect.left + padH, baseline1, titlePaint);
        float baseline2 = rect.top + padV + (fm1.descent - fm1.ascent) + lineGap - fm2.ascent;
        canvas.drawText(time, rect.left + padH, baseline2, timePaint);
    }

    private void drawUserTag(Canvas canvas, MapView mapView, float x, float y) {
        String text = "Tú";
        Paint.FontMetrics fm = userLabelTextPaint.getFontMetrics();
        float padH = dp(5f);
        float padV = dp(2f);
        float width = userLabelTextPaint.measureText(text) + padH * 2f;
        float height = fm.descent - fm.ascent + padV * 2f;
        float left = x - width / 2f;
        float top = y - dp(25f) - height;
        if (top < dp(4f)) top = y + dp(18f);
        left = Math.max(dp(4f), Math.min(mapView.getWidth() - width - dp(4f), left));
        RectF rect = new RectF(left, top, left + width, top + height);
        canvas.drawRoundRect(rect, dp(5f), dp(5f), userLabelBgPaint);
        canvas.drawText(text, rect.left + padH, rect.top + padV - fm.ascent, userLabelTextPaint);
    }
}
