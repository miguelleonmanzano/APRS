package es.aprsnavigator.app.aprs;

import java.util.ArrayList;
import java.util.List;

import es.aprsnavigator.app.model.AprsNode;
import es.aprsnavigator.app.model.AprsPosition;

/**
 * Cálculos de la trayectoria de un nodo: ruta dibujable, rumbo de avance y longitud
 * recorrida. Solo matemáticas puras, así que se pueden probar en la JVM.
 */
public final class TrackGeometry {
    /** Distancia mínima (km) del punto de referencia al extremo para dar por válido el rumbo. */
    public static final double MIN_HEADING_STEP_KM = 0.03;
    /** Puntos que se miran como máximo hacia atrás desde la última posición. */
    public static final int MAX_HEADING_POINTS = 15;
    /** Distancia (km) por debajo de la cual la última posición repite el último punto guardado. */
    public static final double SAME_POINT_KM = 0.00025;
    /** Ventana de la trayectoria que sigue el navegador (el historial puede tener horas). */
    public static final long RECENT_WINDOW_MS = 60 * 60_000L;
    /** Máximo de puntos de esa ventana que se dibujan y miden. */
    public static final int RECENT_MAX_POINTS = 250;

    private TrackGeometry() {
    }

    /** Resultado del cálculo del rumbo de avance. */
    public static final class Heading {
        /** Grados 0-359 (0 = norte). */
        public final double degrees;
        /** Verdadero si sale de la trayectoria y no del campo rumbo del paquete APRS. */
        public final boolean fromTrack;

        Heading(double degrees, boolean fromTrack) {
            this.degrees = degrees;
            this.fromTrack = fromTrack;
        }
    }

    /**
     * Trayectoria lista para dibujar y medir: los puntos guardados y, al final, la última
     * posición del nodo cuando aporta un punto nuevo (el historial solo guarda posiciones al
     * moverse más de 20 m o cada 10 minutos).
     */
    public static List<AprsPosition> pathWithCurrent(AprsNode node, List<AprsPosition> track) {
        List<AprsPosition> out = new ArrayList<>();
        if (track != null) {
            for (AprsPosition p : track) {
                if (p != null && GeoUtils.isValidPosition(p.lat, p.lon)) out.add(p);
            }
        }
        if (node == null || !node.isPositioned()) return out;
        if (out.isEmpty()) {
            out.add(new AprsPosition(node.callsign, timestamp(node), node.lat, node.lon));
            return out;
        }
        AprsPosition last = out.get(out.size() - 1);
        if (GeoUtils.haversineKm(last.lat, last.lon, node.lat, node.lon) > SAME_POINT_KM) {
            out.add(new AprsPosition(node.callsign, Math.max(timestamp(node), last.ts), node.lat, node.lon));
        }
        return out;
    }

    /** Rumbo de avance según la última trayectoria, o null si no hay un desplazamiento claro. */
    public static Heading trajectoryHeading(List<AprsPosition> path) {
        if (path == null || path.size() < 2) return null;
        AprsPosition end = path.get(path.size() - 1);
        int oldest = Math.max(0, path.size() - 1 - MAX_HEADING_POINTS);
        for (int i = path.size() - 2; i >= oldest; i--) {
            AprsPosition p = path.get(i);
            if (GeoUtils.haversineKm(p.lat, p.lon, end.lat, end.lon) < MIN_HEADING_STEP_KM) continue;
            Double degrees = normalizeCourse(GeoUtils.bearingDeg(p.lat, p.lon, end.lat, end.lon));
            if (degrees == null) return null;
            return new Heading(degrees, true);
        }
        return null;
    }

    /** Rumbo de avance: el de la trayectoria y, si aún no la hay, el rumbo informado por APRS. */
    public static Heading effectiveHeading(List<AprsPosition> path, Double aprsCourse) {
        Heading fromTrack = trajectoryHeading(path);
        if (fromTrack != null) return fromTrack;
        Double course = normalizeCourse(aprsCourse);
        return course == null ? null : new Heading(course, false);
    }

    /** Grados 0-359, o null si el valor no es un rumbo utilizable. */
    public static Double normalizeCourse(Double degrees) {
        if (degrees == null || degrees.isNaN() || degrees.isInfinite()) return null;
        double value = degrees % 360.0;
        if (value < 0) value += 360.0;
        return value;
    }

    /** Longitud del recorrido trazado, en kilómetros. */
    public static double pathLengthKm(List<AprsPosition> path) {
        if (path == null || path.size() < 2) return 0.0;
        double total = 0.0;
        for (int i = 1; i < path.size(); i++) {
            AprsPosition a = path.get(i - 1);
            AprsPosition b = path.get(i);
            total += GeoUtils.haversineKm(a.lat, a.lon, b.lat, b.lon);
        }
        return total;
    }

    /**
     * Recorta la trayectoria a lo reciente: los puntos de las últimas {@code windowMs}
     * y como mucho {@code maxPoints}. Sin marcas de tiempo válidas se devuelve entera.
     */
    public static List<AprsPosition> recentPath(List<AprsPosition> path, long windowMs, int maxPoints) {
        List<AprsPosition> out = new ArrayList<>();
        if (path == null || path.isEmpty()) return out;
        out.addAll(path);
        int last = out.size() - 1;
        int first = 0;
        long endTs = out.get(last).ts;
        if (endTs > 0 && windowMs > 0) {
            long limit = endTs - windowMs;
            while (first < last && out.get(first).ts < limit) first++;
        }
        if (maxPoints > 0 && last - first + 1 > maxPoints) first = last - maxPoints + 1;
        return new ArrayList<>(out.subList(first, last + 1));
    }

    /** Duración del recorrido, desde el primer punto hasta el último, en milisegundos. */
    public static long pathDurationMs(List<AprsPosition> path) {
        if (path == null || path.size() < 2) return 0L;
        long first = path.get(0).ts;
        long last = path.get(path.size() - 1).ts;
        if (first <= 0 || last <= first) return 0L;
        return last - first;
    }

    private static long timestamp(AprsNode node) {
        return node.lastPositionTime > 0 ? node.lastPositionTime : node.lastSeen;
    }
}
