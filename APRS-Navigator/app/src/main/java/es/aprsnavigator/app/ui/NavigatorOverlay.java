package es.aprsnavigator.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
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
import es.aprsnavigator.app.aprs.GeoUtils;
import es.aprsnavigator.app.aprs.TrackGeometry;
import es.aprsnavigator.app.model.AprsNode;
import es.aprsnavigator.app.model.AprsPosition;

/**
 * Capa del navegador propio: ruta recorrida por nuestro nodo con el sentido del avance,
 * punto de inicio, flecha orientada en la dirección de marcha (calculada con la última
 * trayectoria) y etiqueta con el indicativo y su rumbo.
 */
public class NavigatorOverlay extends Overlay {
    /** Distancia en pantalla entre los chevrones que marcan el sentido de la ruta. */
    private static final float CHEVRON_STEP_DP = 78f;
    private static final int MAX_CHEVRONS = 40;

    private final Context context;
    private final float density;
    private final int colorPrimary;
    private final int colorTracker;
    private final int colorOnSurface;
    private final int colorOnSurfaceVariant;

    private final Paint routeCasing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint routeLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint waypointPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint chevronPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint startPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint startStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowOutline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arrowFillUnknown = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint timePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private AprsNode node;
    private final OwnGlow ownGlow;
    private boolean own;
    private List<AprsPosition> path = new ArrayList<>();
    private TrackGeometry.Heading heading;

    public NavigatorOverlay(Context context) {
        this.context = context.getApplicationContext();
        density = context.getResources().getDisplayMetrics().density;
        ownGlow = new OwnGlow(density);
        colorPrimary = ContextCompat.getColor(context, R.color.primary);
        colorTracker = ContextCompat.getColor(context, R.color.role_tracker);
        colorOnSurface = ContextCompat.getColor(context, R.color.on_surface);
        colorOnSurfaceVariant = ContextCompat.getColor(context, R.color.on_surface_variant);

        routeCasing.setStyle(Paint.Style.STROKE);
        routeCasing.setStrokeWidth(dp(8f));
        routeCasing.setColor(0xE6FFFFFF);
        routeCasing.setStrokeCap(Paint.Cap.ROUND);
        routeCasing.setStrokeJoin(Paint.Join.ROUND);
        routeLine.setStyle(Paint.Style.STROKE);
        routeLine.setStrokeWidth(dp(4f));
        routeLine.setColor(colorPrimary);
        routeLine.setStrokeCap(Paint.Cap.ROUND);
        routeLine.setStrokeJoin(Paint.Join.ROUND);

        waypointPaint.setStyle(Paint.Style.FILL);
        waypointPaint.setColor((colorPrimary & 0x00FFFFFF) | (150 << 24));
        chevronPaint.setStyle(Paint.Style.STROKE);
        chevronPaint.setStrokeWidth(dp(2.4f));
        chevronPaint.setStrokeCap(Paint.Cap.ROUND);
        chevronPaint.setColor(colorPrimary);

        startPaint.setStyle(Paint.Style.FILL);
        startPaint.setColor(ContextCompat.getColor(context, R.color.secondary));
        startStroke.setStyle(Paint.Style.STROKE);
        startStroke.setStrokeWidth(dp(2.4f));
        startStroke.setColor(Color.WHITE);

        haloPaint.setStyle(Paint.Style.FILL);
        haloPaint.setColor((colorTracker & 0x00FFFFFF) | (56 << 24));
        arrowOutline.setStyle(Paint.Style.STROKE);
        arrowOutline.setStrokeWidth(dp(5f));
        arrowOutline.setStrokeCap(Paint.Cap.ROUND);
        arrowOutline.setStrokeJoin(Paint.Join.ROUND);
        arrowOutline.setColor(Color.WHITE);
        arrowFill.setStyle(Paint.Style.FILL);
        arrowFill.setColor(colorTracker);
        arrowFillUnknown.setStyle(Paint.Style.FILL);
        arrowFillUnknown.setColor(ContextCompat.getColor(context, R.color.role_unknown));

        labelBg.setColor(0xF2FFFFFF);
        labelStroke.setStyle(Paint.Style.STROKE);
        labelStroke.setStrokeWidth(dp(1.4f));
        labelStroke.setColor(colorTracker);
        titlePaint.setColor(colorOnSurface);
        titlePaint.setTextSize(sp(13f));
        titlePaint.setTypeface(Typeface.DEFAULT_BOLD);
        timePaint.setColor(colorOnSurfaceVariant);
        timePaint.setTextSize(sp(10f));
    }

    private float dp(float value) {
        return value * density;
    }

    private float sp(float value) {
        return value * density * 0.96f;
    }

    public void setData(AprsNode node, List<AprsPosition> path, TrackGeometry.Heading heading) {
        this.node = node;
        this.path = path == null ? new ArrayList<>() : path;
        this.heading = heading;
    }

    /** true si el nodo seguido es la estación conectada. */
    public void setOwn(boolean own) {
        this.own = own;
    }

    @Override
    public void draw(Canvas canvas, MapView mapView, boolean shadow) {
        if (shadow) return;
        Projection projection = mapView.getProjection();
        List<Point> points = projectPath(projection);
        if (points.size() > 1) {
            drawRoute(canvas, points);
            drawStart(canvas, points.get(0));
        }
        if (node != null && node.isPositioned()) {
            Point p = projection.toPixels(new GeoPoint(node.lat, node.lon), null);
            if (own) ownGlow.draw(canvas, p.x, p.y);
            drawArrow(canvas, p.x, p.y);
            drawLabel(canvas, mapView, p.x, p.y);
        }
    }

    private List<Point> projectPath(Projection projection) {
        List<Point> out = new ArrayList<>();
        if (path == null) return out;
        Point reuse = new Point();
        for (AprsPosition position : path) {
            projection.toPixels(new GeoPoint(position.lat, position.lon), reuse);
            out.add(new Point(reuse));
        }
        return out;
    }

    private void drawRoute(Canvas canvas, List<Point> points) {
        Path route = new Path();
        route.moveTo(points.get(0).x, points.get(0).y);
        for (int i = 1; i < points.size(); i++) {
            route.lineTo(points.get(i).x, points.get(i).y);
        }
        canvas.drawPath(route, routeCasing);
        canvas.drawPath(route, routeLine);
        if (points.size() <= 40) {
            for (int i = 1; i < points.size() - 1; i++) {
                canvas.drawCircle(points.get(i).x, points.get(i).y, dp(2.6f), waypointPaint);
            }
        }
        drawDirectionChevrons(canvas, points);
    }

    /** Chevrones pequeños para que el sentido del recorrido se lea en toda la ruta. */
    private void drawDirectionChevrons(Canvas canvas, List<Point> points) {
        float step = dp(CHEVRON_STEP_DP);
        float accumulated = 0f;
        int drawn = 0;
        for (int i = 1; i < points.size() && drawn < MAX_CHEVRONS; i++) {
            Point a = points.get(i - 1);
            Point b = points.get(i);
            float dx = b.x - a.x;
            float dy = b.y - a.y;
            float length = (float) Math.hypot(dx, dy);
            if (length < 1f) continue;
            accumulated += length;
            if (accumulated < step) continue;
            accumulated = 0f;
            drawn++;
            float angle = (float) Math.toDegrees(Math.atan2(dx, -dy));
            float cx = (a.x + b.x) / 2f;
            float cy = (a.y + b.y) / 2f;
            float size = dp(4.2f);
            Path chevron = new Path();
            chevron.moveTo(cx - size, cy + size * 0.7f);
            chevron.lineTo(cx, cy - size * 0.7f);
            chevron.lineTo(cx + size, cy + size * 0.7f);
            canvas.save();
            canvas.rotate(angle, cx, cy);
            canvas.drawPath(chevron, chevronPaint);
            canvas.restore();
        }
    }

    private void drawStart(Canvas canvas, Point p) {
        canvas.drawCircle(p.x, p.y, dp(6f), startPaint);
        canvas.drawCircle(p.x, p.y, dp(6f), startStroke);
    }

    /** Flecha de avance: norte con rumbo desconocido, girada según la trayectoria. */
    private void drawArrow(Canvas canvas, float x, float y) {
        canvas.drawCircle(x, y, dp(27f), haloPaint);
        float s = dp(16f);
        Path arrow = new Path();
        arrow.moveTo(x, y - s * 1.45f);
        arrow.lineTo(x + s * 1.0f, y + s * 1.02f);
        arrow.lineTo(x, y + s * 0.4f);
        arrow.lineTo(x - s * 1.0f, y + s * 1.02f);
        arrow.close();
        canvas.save();
        canvas.rotate(heading == null ? 0f : (float) heading.degrees, x, y);
        canvas.drawPath(arrow, arrowOutline);
        canvas.drawPath(arrow, heading == null ? arrowFillUnknown : arrowFill);
        canvas.restore();
    }

    private void drawLabel(Canvas canvas, MapView mapView, float x, float y) {
        if (node == null) return;
        long now = System.currentTimeMillis();
        String title = node.callsign;
        StringBuilder second = new StringBuilder(UiUtils.formatLastPacketTime(context, node.lastSeen, now));
        if (heading != null) {
            second.append(" · ").append((int) Math.round(heading.degrees) % 360)
                    .append("° ").append(GeoUtils.compassPoint(heading.degrees));
        }
        if (node.speedKnots != null) {
            second.append(" · ").append(UiUtils.speedKmh(node.speedKnots)).append(" km/h");
        }
        Paint.FontMetrics fm1 = titlePaint.getFontMetrics();
        Paint.FontMetrics fm2 = timePaint.getFontMetrics();
        float padH = dp(7f);
        float padV = dp(3.5f);
        float lineGap = dp(1f);
        float width = Math.max(titlePaint.measureText(title), timePaint.measureText(second.toString())) + padH * 2f;
        float height = (fm1.descent - fm1.ascent) + lineGap + (fm2.descent - fm2.ascent) + padV * 2f;
        float left = x - width / 2f;
        float top = y + dp(24f);
        if (top + height > mapView.getHeight() - dp(8f)) top = y - dp(24f) - height;
        left = Math.max(dp(6f), Math.min(mapView.getWidth() - width - dp(6f), left));
        RectF rect = new RectF(left, top, left + width, top + height);
        canvas.drawRoundRect(rect, dp(8f), dp(8f), labelBg);
        canvas.drawRoundRect(rect, dp(8f), dp(8f), labelStroke);
        float baseline1 = rect.top + padV - fm1.ascent;
        canvas.drawText(title, rect.left + padH, baseline1, titlePaint);
        float baseline2 = rect.top + padV + (fm1.descent - fm1.ascent) + lineGap - fm2.ascent;
        canvas.drawText(second.toString(), rect.left + padH, baseline2, timePaint);
    }
}
