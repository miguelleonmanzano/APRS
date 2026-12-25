package es.aprsnavigator.app.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;

import androidx.core.content.ContextCompat;

import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.Projection;
import org.osmdroid.views.overlay.Overlay;

import java.util.ArrayList;
import java.util.List;

import es.aprsnavigator.app.R;
import es.aprsnavigator.app.model.AprsNode;
import es.aprsnavigator.app.model.AprsPosition;
import es.aprsnavigator.app.model.NodeRole;

/**
 * Dibuja los nodos APRS, sus etiquetas, el halo de selección y la ruta del nodo
 * seleccionado directamente sobre el mapa (sin generar cientos de vistas).
 */
public class NodeOverlay extends Overlay {
    public interface Listener {
        void onNodeSelected(AprsNode node);

        void onMapTapped();
    }

    private final Context context;
    private final float density;
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glyphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelTimePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selectedLabelBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint selectedLabelStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private List<AprsNode> nodes = new ArrayList<>();
    private List<AprsPosition> selectedTrack = new ArrayList<>();
    private String selectedCallsign;
    private String ownCallsign = "";
    private final OwnGlow ownGlow;
    private boolean showLabels = true;
    private Listener listener;
    private final int colorPrimary;
    private final int colorOnSurface;
    private final int colorOnSurfaceVariant;

    public NodeOverlay(Context context) {
        this.context = context.getApplicationContext();
        density = context.getResources().getDisplayMetrics().density;
        ownGlow = new OwnGlow(density);
        colorPrimary = ContextCompat.getColor(context, R.color.primary);
        colorOnSurface = ContextCompat.getColor(context, R.color.on_surface);
        colorOnSurfaceVariant = ContextCompat.getColor(context, R.color.on_surface_variant);

        markerStroke.setStyle(Paint.Style.STROKE);
        markerStroke.setStrokeWidth(dp(2f));
        markerStroke.setColor(Color.WHITE);
        glyphPaint.setStyle(Paint.Style.FILL);
        glyphPaint.setColor(Color.WHITE);
        haloPaint.setStyle(Paint.Style.FILL);
        haloPaint.setColor((colorPrimary & 0x00FFFFFF) | (60 << 24));

        trackStrokePaint.setStyle(Paint.Style.STROKE);
        trackStrokePaint.setStrokeWidth(dp(5f));
        trackStrokePaint.setColor(0x99FFFFFF);
        trackStrokePaint.setStrokeCap(Paint.Cap.ROUND);
        trackStrokePaint.setStrokeJoin(Paint.Join.ROUND);
        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeWidth(dp(3f));
        trackPaint.setColor(colorPrimary);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setStrokeJoin(Paint.Join.ROUND);

        labelBgPaint.setColor(0xEBFFFFFF);
        labelStrokePaint.setStyle(Paint.Style.STROKE);
        labelStrokePaint.setStrokeWidth(dp(1f));
        labelStrokePaint.setColor(0x33000000);
        selectedLabelBgPaint.setColor(0xFFFFFFFF);
        selectedLabelStrokePaint.setStyle(Paint.Style.STROKE);
        selectedLabelStrokePaint.setStrokeWidth(dp(1.5f));
        selectedLabelStrokePaint.setColor(colorPrimary);
        labelTextPaint.setColor(colorOnSurface);
        labelTextPaint.setTextSize(sp(11.5f));
        labelTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
        labelTimePaint.setColor(colorOnSurfaceVariant);
        labelTimePaint.setTextSize(sp(9.5f));
        labelTimePaint.setTypeface(Typeface.DEFAULT);
    }

    private float dp(float v) {
        return v * density;
    }

    private float sp(float v) {
        return v * density * 0.96f;
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setShowLabels(boolean showLabels) {
        this.showLabels = showLabels;
    }

    public void setNodes(List<AprsNode> nodes) {
        this.nodes = nodes == null ? new ArrayList<>() : nodes;
    }

    /** Indicativo de la estación conectada: se pinta la última y con resplandor. */
    public void setOwnCallsign(String callsign) {
        this.ownCallsign = callsign == null ? "" : callsign;
    }

    private boolean isOwn(AprsNode node) {
        return !ownCallsign.isEmpty() && ownCallsign.equalsIgnoreCase(node.callsign);
    }

    public void setSelected(String callsign, List<AprsPosition> track) {
        this.selectedCallsign = callsign;
        this.selectedTrack = track == null ? new ArrayList<>() : track;
    }

    @Override
    public void draw(Canvas canvas, MapView mapView, boolean shadow) {
        if (shadow) return;
        Projection projection = mapView.getProjection();
        float zoom = (float) mapView.getZoomLevelDouble();

        // 1) Ruta del nodo seleccionado
        if (selectedTrack != null && selectedTrack.size() > 1) {
            Path path = new Path();
            boolean first = true;
            Point pt = new Point();
            for (AprsPosition pos : selectedTrack) {
                projection.toPixels(new GeoPoint(pos.lat, pos.lon), pt);
                if (first) {
                    path.moveTo(pt.x, pt.y);
                    first = false;
                } else {
                    path.lineTo(pt.x, pt.y);
                }
            }
            canvas.drawPath(path, trackStrokePaint);
            canvas.drawPath(path, trackPaint);
        }

        if (nodes == null) return;
        List<RectF> placedLabels = new ArrayList<>();
        drawnLabels.clear();

        // La etiqueta propia reserva su hueco antes que ninguna otra.
        for (AprsNode node : nodes) {
            if (isOwn(node) && node.isPositioned()) {
                Point p = projection.toPixels(new GeoPoint(node.lat, node.lon), null);
                placedLabels.add(computeLabelRect(mapView, p.x, p.y, node));
            }
        }

        // La etiqueta del nodo seleccionado tiene prioridad: se reserva su hueco para que
        // ninguna etiqueta de otro nodo quede debajo.
        if (selectedCallsign != null) {
            for (AprsNode node : nodes) {
                if (node.callsign.equals(selectedCallsign) && node.isPositioned()) {
                    Point p = projection.toPixels(new GeoPoint(node.lat, node.lon), null);
                    placedLabels.add(computeLabelRect(mapView, p.x, p.y, node));
                    break;
                }
            }
        }

        // 2) Nodos no seleccionados
        for (AprsNode node : nodes) {
            if (!node.isPositioned()) continue;
            if (node.callsign.equals(selectedCallsign) || isOwn(node)) continue;
            drawNode(canvas, mapView, projection, node, false, zoom, placedLabels);
        }

        // 3) Nodo seleccionado al final (siempre encima)
        if (selectedCallsign != null) {
            for (AprsNode node : nodes) {
                if (!node.callsign.equals(selectedCallsign) || !node.isPositioned()
                        || isOwn(node)) continue;
                drawNode(canvas, mapView, projection, node, true, zoom, placedLabels);
            }
        }

        // 4) Nuestra estación, por encima de todo.
        for (AprsNode node : nodes) {
            if (!isOwn(node) || !node.isPositioned()) continue;
            Point p = projection.toPixels(new GeoPoint(node.lat, node.lon), null);
            ownGlow.draw(canvas, p.x, p.y);
            drawNode(canvas, mapView, projection, node, true, zoom, placedLabels);
        }
    }

    private void drawNode(Canvas canvas, MapView mapView, Projection projection, AprsNode node,
                          boolean selected, float zoom, List<RectF> placedLabels) {
        Point pt = projection.toPixels(new GeoPoint(node.lat, node.lon), null);
        int margin = (int) dp(90f);
        if (pt.x < -margin || pt.y < -margin || pt.x > mapView.getWidth() + margin || pt.y > mapView.getHeight() + margin) {
            return;
        }
        float x = pt.x;
        float y = pt.y;
        int color = UiUtils.roleColor(mapView.getContext(), node.role);
        float radius = selected ? dp(10.5f) : dp(8.5f);

        if (selected) {
            canvas.drawCircle(x, y, dp(22f), haloPaint);
        }

        markerPaint.setColor(color);
        canvas.drawCircle(x, y, radius, markerPaint);
        canvas.drawCircle(x, y, radius, markerStroke);
        drawGlyph(canvas, x, y, node, selected);

        if (selected) {
            // Anillo exterior de selección
            markerStroke.setStrokeWidth(dp(2.2f));
            canvas.drawCircle(x, y, dp(15f), markerStroke);
            markerStroke.setStrokeWidth(dp(2f));
        }

        boolean labelVisible = showLabels && (selected || zoom >= 10.2
                || node.role == NodeRole.TRACKER || node.role == NodeRole.DIGI || node.role == NodeRole.IGATE);
        if (labelVisible) {
            drawLabel(canvas, mapView, x, y, node, selected, placedLabels);
        }
    }

    private void drawGlyph(Canvas canvas, float x, float y, AprsNode node, boolean selected) {
        float s = dp(selected ? 5.2f : 4.3f);
        NodeRole role = node.role == null ? NodeRole.UNKNOWN : node.role;
        switch (role) {
            case TRACKER: {
                if (node.course != null) {
                    canvas.save();
                    canvas.rotate(node.course.floatValue(), x, y);
                    Path arrow = new Path();
                    arrow.moveTo(x, y - s * 1.15f);
                    arrow.lineTo(x + s * 0.95f, y + s * 0.95f);
                    arrow.lineTo(x, y + s * 0.45f);
                    arrow.lineTo(x - s * 0.95f, y + s * 0.95f);
                    arrow.close();
                    canvas.drawPath(arrow, glyphPaint);
                    canvas.restore();
                } else {
                    canvas.drawCircle(x, y, s * 0.55f, glyphPaint);
                }
                break;
            }
            case DIGI: {
                Path tri = new Path();
                tri.moveTo(x, y - s);
                tri.lineTo(x + s * 1.05f, y + s * 0.85f);
                tri.lineTo(x - s * 1.05f, y + s * 0.85f);
                tri.close();
                canvas.drawPath(tri, glyphPaint);
                break;
            }
            case IGATE: {
                Path diamond = new Path();
                diamond.moveTo(x, y - s);
                diamond.lineTo(x + s, y);
                diamond.lineTo(x, y + s);
                diamond.lineTo(x - s, y);
                diamond.close();
                canvas.drawPath(diamond, glyphPaint);
                break;
            }
            case STATION: {
                canvas.drawRoundRect(new RectF(x - s * 0.8f, y - s * 0.8f, x + s * 0.8f, y + s * 0.8f),
                        dp(1.2f), dp(1.2f), glyphPaint);
                break;
            }
            case WEATHER: {
                canvas.drawCircle(x - s * 0.55f, y, s * 0.48f, glyphPaint);
                canvas.drawCircle(x + s * 0.55f, y, s * 0.48f, glyphPaint);
                canvas.drawCircle(x, y - s * 0.25f, s * 0.55f, glyphPaint);
                break;
            }
            default: {
                canvas.drawCircle(x, y, s * 0.5f, glyphPaint);
                break;
            }
        }
    }

    private RectF computeLabelRect(MapView mapView, float x, float y, AprsNode node) {
        if (isOwn(node)) return new RectF();
        String title = node.callsign + (node.isDemo() ? " · demo" : "");
        String time = UiUtils.formatLastPacketTime(context, node.lastSeen, System.currentTimeMillis());
        Paint.FontMetrics fm1 = labelTextPaint.getFontMetrics();
        Paint.FontMetrics fm2 = labelTimePaint.getFontMetrics();
        float padH = dp(5f);
        float padV = dp(2.5f);
        float lineGap = dp(0.5f);
        float textWidth = Math.max(labelTextPaint.measureText(title), labelTimePaint.measureText(time));
        float height1 = fm1.descent - fm1.ascent;
        float height2 = fm2.descent - fm2.ascent;
        float totalHeight = height1 + lineGap + height2 + padV * 2f;
        float left = x + dp(12f);
        float top = y - totalHeight / 2f;
        RectF rect = new RectF(left, top, left + textWidth + padH * 2f, top + totalHeight);
        if (rect.right > mapView.getWidth() - dp(4f)) {
            rect.offsetTo(x - dp(12f) - rect.width(), rect.top);
        }
        return rect;
    }

    private final Paint leaderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** Dónde se ha dibujado la etiqueta de cada estación en el último fotograma (para tocarla). */
    private final java.util.Map<String, RectF> drawnLabels = new java.util.HashMap<>();

    /** Primer hueco libre para la etiqueta: la posición habitual y luego desplazada o en el lado contrario. */
    private RectF findFreeLabelRect(MapView mapView, RectF base, float x, List<RectF> placed) {
        float step = base.height() + dp(2f);
        float[] dys = {0f, step, -step, 2f * step, -2f * step, 3f * step, -3f * step};
        for (float dy : dys) {
            for (int side = 0; side < 2; side++) {
                RectF candidate = new RectF(base);
                if (side == 1) candidate.offsetTo(x - dp(12f) - base.width(), base.top);
                candidate.offset(0f, dy);
                if (candidate.left < dp(2f) || candidate.right > mapView.getWidth() - dp(2f)
                        || candidate.top < dp(2f) || candidate.bottom > mapView.getHeight() - dp(2f)) {
                    continue;
                }
                boolean free = true;
                for (RectF other : placed) {
                    if (RectF.intersects(candidate, other)) {
                        free = false;
                        break;
                    }
                }
                if (free) return candidate;
            }
        }
        return null;
    }

    private void drawLabel(Canvas canvas, MapView mapView, float x, float y, AprsNode node,
                           boolean selected, List<RectF> placedLabels) {
        if (isOwn(node)) return;
        String title = node.callsign + (node.isDemo() ? " · demo" : "");
        String time = UiUtils.formatLastPacketTime(context, node.lastSeen, System.currentTimeMillis());
        Paint.FontMetrics fm1 = labelTextPaint.getFontMetrics();
        Paint.FontMetrics fm2 = labelTimePaint.getFontMetrics();
        float padH = dp(5f);
        float padV = dp(2.5f);
        float lineGap = dp(0.5f);
        RectF rect = computeLabelRect(mapView, x, y, node);
        if (!selected) {
            // Si el sitio habitual está ocupado por otra etiqueta, se busca otro cerca (debajo, encima
            // o al otro lado) y se une con una línea al marcador, para que se vean todas las estaciones.
            rect = findFreeLabelRect(mapView, rect, x, placedLabels);
            if (rect == null) return;
            float anchorY = Math.max(rect.top, Math.min(y, rect.bottom));
            float anchorX = Math.max(rect.left, Math.min(x, rect.right));
            if (Math.abs(anchorY - y) > dp(1f) || Math.abs(anchorX - x) > dp(14f)) {
                leaderPaint.setStyle(Paint.Style.STROKE);
                leaderPaint.setStrokeWidth(dp(1.2f));
                leaderPaint.setColor(colorOnSurfaceVariant);
                canvas.drawLine(x, y, anchorX, anchorY, leaderPaint);
            }
        }
        placedLabels.add(rect);
        drawnLabels.put(node.callsign, rect);
        canvas.drawRoundRect(rect, dp(5f), dp(5f), selected ? selectedLabelBgPaint : labelBgPaint);
        canvas.drawRoundRect(rect, dp(5f), dp(5f), selected ? selectedLabelStrokePaint : labelStrokePaint);
        labelTextPaint.setColor(selected ? colorPrimary : colorOnSurface);
        float baseline1 = rect.top + padV - fm1.ascent;
        canvas.drawText(title, rect.left + padH, baseline1, labelTextPaint);
        labelTimePaint.setColor(selected ? colorPrimary : colorOnSurfaceVariant);
        float baseline2 = rect.top + padV + (fm1.descent - fm1.ascent) + lineGap - fm2.ascent;
        canvas.drawText(time, rect.left + padH, baseline2, labelTimePaint);
    }

    @Override
    public boolean onSingleTapConfirmed(MotionEvent e, MapView mapView) {
        if (nodes == null) return false;
        Projection projection = mapView.getProjection();
        float hitRadius = dp(26f);
        AprsNode best = null;
        float bestDist = Float.MAX_VALUE;
        for (AprsNode node : nodes) {
            if (!node.isPositioned()) continue;
            Point pt = projection.toPixels(new GeoPoint(node.lat, node.lon), null);
            float dx = pt.x - e.getX();
            float dy = pt.y - e.getY();
            float dist = (float) Math.sqrt(dx * dx + dy * dy);
            boolean isSelected = node.callsign.equals(selectedCallsign);
            float effective = isSelected ? dist - dp(4f) : dist;
            if (dist <= hitRadius && effective < bestDist) {
                best = node;
                bestDist = effective;
            }
        }
        if (best == null) {
            // Si no se ha tocado el marcador, se comprueba la etiqueta (callsign) del nodo.
            float labelBest = Float.MAX_VALUE;
            float tapX = e.getX();
            float tapY = e.getY();
            for (AprsNode node : nodes) {
                if (!node.isPositioned()) continue;
                Point pt = projection.toPixels(new GeoPoint(node.lat, node.lon), null);
                RectF drawn = drawnLabels.get(node.callsign);
                RectF rect = drawn != null ? new RectF(drawn) : computeLabelRect(mapView, pt.x, pt.y, node);
                rect.inset(-dp(5f), -dp(5f));
                if (rect.contains(tapX, tapY)) {
                    float cx = rect.centerX();
                    float cy = rect.centerY();
                    float dist = (float) Math.sqrt((cx - tapX) * (cx - tapX) + (cy - tapY) * (cy - tapY));
                    if (dist < labelBest) {
                        labelBest = dist;
                        best = node;
                    }
                }
            }
        }
        if (best != null) {
            if (listener != null) listener.onNodeSelected(best);
            return true;
        }
        if (listener != null) listener.onMapTapped();
        return false;
    }
}
