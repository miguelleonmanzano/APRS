package es.aprsnavigator.app.service;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import es.aprsnavigator.app.aprs.AprsParser;
import es.aprsnavigator.app.aprs.GeoUtils;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.model.ParsedPacket;

/**
 * Fuente de demostración: genera tráfico APRS simulado en la provincia de Albacete
 * para probar la app sin tracker ni conexión a internet. Todos los indicativos
 * empiezan por EA5DEMO y los comentarios incluyen «DEMO».
 */
public class DemoTransport implements Transport {
    private static final String COMMENT_SUFFIX = "APRS Navigator";
    private static final long TICK_MS = 1600L;

    private final Context context;
    private volatile boolean closed;
    private volatile Thread thread;
    private Callback callback;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int messageNumber;

    public DemoTransport(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public void start(Callback callback) {
        this.callback = callback;
        thread = new Thread(this::run, "aprs-demo");
        thread.setDaemon(true);
        thread.start();
    }

    private void run() {
        callback.onState(ConnectionSnapshot.State.CONNECTED, "Simulador APRS · Albacete");
        List<Station> stations = new ArrayList<>();
        stations.add(new Station("EA5DEMO-10", 38.9945, -1.8585, "/", "#", "Digipeater DEMO Albacete", "APLRG1"));
        stations.add(new Station("EA5DEMO-11", 38.6668, -2.5560, "/", "#", "Digipeater DEMO Alcaraz", "APLRG1"));
        stations.add(new Station("EA5DEMO-12", 38.5106, -1.7010, "/", "#", "Digipeater DEMO Hellín", "APLRG1"));
        stations.add(new Station("EA5DEMO-13", 39.2680, -2.6020, "/", "#", "Digipeater DEMO Villarrobledo", "APLRG1"));
        stations.add(new Station("EA5DEMO-2", 39.2070, -2.1570, "/", "&", "Rx-only iGate DEMO La Roda", "APLRG1"));
        // Las estaciones fijas usan indicativos sin SSID (SSID 0) para que la
        // clasificación por SSID no las confunda con trackers.
        stations.add(new Station("EA5DMO", 38.9200, -1.9800, "/", "-", "Estación fija DEMO Chinchilla"));
        stations.add(new Station("EA5DM2", 38.8690, -1.0970, "/", "-", "Estación fija DEMO Almansa"));
        stations.add(new Station("EA5DM3", 38.7060, -0.9870, "/", "-", "Estación fija DEMO Caudete"));

        List<SimTracker> trackers = new ArrayList<>();
        trackers.add(new SimTracker("EA5DEMO-1", "/", ">", "Ruta urbana DEMO Albacete", "EA5DEMO-10",
                0.0014, 64, 720, true, new double[][]{
                {38.9720, -1.9050}, {38.9800, -1.8860}, {38.9900, -1.8680}, {38.9975, -1.8520},
                {39.0040, -1.8350}, {39.0110, -1.8150}, {39.0050, -1.7960}, {38.9960, -1.7810},
                {38.9860, -1.7900}, {38.9780, -1.8100}, {38.9740, -1.8350}, {38.9700, -1.8700}}));
        trackers.add(new SimTracker("EA5DEMO-5", "/", ">", "A-31 DEMO Chinchilla–Albacete", "EA5DEMO-10",
                0.0017, 82, 690, false, new double[][]{
                {38.9030, -2.0150}, {38.9220, -1.9850}, {38.9420, -1.9500}, {38.9620, -1.9150},
                {38.9820, -1.8800}, {38.9990, -1.8500}}));
        trackers.add(new SimTracker("EA5DEMO-7", "/", "[", "Senderismo DEMO Sierra de Alcaraz", "EA5DEMO-11",
                0.00024, 4, 1180, false, new double[][]{
                {38.6580, -2.5740}, {38.6630, -2.5660}, {38.6690, -2.5580}, {38.6750, -2.5510},
                {38.6710, -2.5400}, {38.6630, -2.5460}, {38.6560, -2.5600}}));
        trackers.add(new SimTracker("EA5DEMO-8", "/", "b", "Ruta en bici DEMO La Mancha", "EA5DEMO-13",
                0.0009, 21, 705, false, new double[][]{
                {39.2550, -2.6300}, {39.2680, -2.6020}, {39.2820, -2.5720}, {39.2950, -2.5400},
                {39.2880, -2.5050}, {39.2720, -2.5300}, {39.2600, -2.5650}}));

        long now = System.currentTimeMillis();
        for (Station s : stations) {
            emit(lineForStation(s), now);
        }
        for (SimTracker t : trackers) {
            emit(lineForTracker(t), now);
        }

        int tick = 0;
        while (!closed) {
            try {
                Thread.sleep(TICK_MS);
            } catch (InterruptedException ie) {
                if (closed) break;
            }
            if (closed) break;
            tick++;
            now = System.currentTimeMillis();
            for (SimTracker t : trackers) {
                t.advance();
                emit(lineForTracker(t), now);
            }
            Station s = stations.get(tick % stations.size());
            emit(lineForStation(s), now);
        }
    }

    private void emit(String line, long now) {
        if (closed) return;
        ParsedPacket p = AprsParser.parseLine(line, now);
        if (p != null) callback.onPacket(p);
    }

    @Override
    public boolean supportsChat() {
        return !closed;
    }

    /** Envío simulado: eco de transmisión, acuse y una respuesta. No sale nada por radio. */
    @Override
    public boolean sendChat(String to, String text) {
        if (closed) return false;
        String stored = AppPrefs.getOwnCallsign(context, "demo");
        String own = stored.isEmpty() ? ConnectionController.DEMO_CALLSIGN : stored;
        int n = ++messageNumber;
        handler.postDelayed(() -> {
            if (closed) return;
            ParsedPacket p = AprsParser.parseLine(
                    message(own, to, text + "{" + n), System.currentTimeMillis());
            if (p == null) return;
            p.transmittedByTracker = true;
            p.trackerTxKind = "msg";
            callback.onPacket(p);
        }, 500);
        handler.postDelayed(() -> emit(message(to, own, "ack" + n), System.currentTimeMillis()), 2500);
        handler.postDelayed(() -> emit(message(to, own, "Recibido, respuesta DEMO{" + n),
                System.currentTimeMillis()), 4500);
        return true;
    }

    private static String message(String from, String to, String text) {
        return from + ">APLRT1::" + String.format(Locale.ROOT, "%-9s", to) + ":" + text;
    }

    private String lineForStation(Station s) {
        String info = "!" + encodePosition(s.lat, s.lon, s.table, s.symbol) + " " + s.comment + " · " + COMMENT_SUFFIX;
        return s.callsign + ">" + s.tool + ":" + info;
    }

    private String lineForTracker(SimTracker t) {
        long altitudeFeet = Math.round(t.altitudeMeters / 0.3048);
        // Formato canónico: rumbo/velocidad pegados al símbolo y la altitud justo después.
        String comment = String.format(Locale.ROOT, "%03d/%03d/A=%06d %s · %s",
                t.courseDeg, t.speedKnots, altitudeFeet, t.comment, COMMENT_SUFFIX);
        String info = "!" + encodePosition(t.curLat, t.curLon, t.table, t.symbol) + comment;
        String path = t.viaDigi == null ? "" : "," + t.viaDigi + "*";
        return t.callsign + ">APLRT1" + path + ":" + info;
    }

    /** Codifica una posición APRS sin comprimir: DDMM.mmN/DDDMM.mmW> */
    static String encodePosition(double lat, double lon, String table, String symbol) {
        double absLat = Math.abs(lat);
        int latDeg = (int) Math.floor(absLat);
        double latMin = (absLat - latDeg) * 60.0;
        String latPart = String.format(Locale.ROOT, "%02d%05.2f%c", latDeg, latMin, lat >= 0 ? 'N' : 'S');

        double absLon = Math.abs(lon);
        int lonDeg = (int) Math.floor(absLon);
        double lonMin = (absLon - lonDeg) * 60.0;
        String lonPart = String.format(Locale.ROOT, "%03d%05.2f%c", lonDeg, lonMin, lon >= 0 ? 'E' : 'W');
        return latPart + table + lonPart + symbol;
    }

    @Override
    public void close() {
        closed = true;
        handler.removeCallbacksAndMessages(null);
        Thread t = thread;
        if (t != null) t.interrupt();
    }

    private static final class Station {
        final String callsign;
        final double lat;
        final double lon;
        final String table;
        final String symbol;
        final String comment;
        /** Identificador de equipo del destino, como el que usa cada firmware real. */
        final String tool;

        Station(String callsign, double lat, double lon, String table, String symbol, String comment) {
            this(callsign, lat, lon, table, symbol, comment, "APZDMO");
        }

        Station(String callsign, double lat, double lon, String table, String symbol, String comment,
                String tool) {
            this.callsign = callsign;
            this.lat = lat;
            this.lon = lon;
            this.table = table;
            this.symbol = symbol;
            this.comment = comment;
            this.tool = tool;
        }
    }

    /** Tracker simulado que recorre una lista de puntos (en bucle o de ida y vuelta). */
    private static final class SimTracker {
        final String callsign;
        final String table;
        final String symbol;
        final String comment;
        final String viaDigi;
        final double stepDeg;
        final int speedKnots;
        final double altitudeMeters;
        final List<double[]> waypoints = new ArrayList<>();
        final boolean cyclic;

        double curLat;
        double curLon;
        double prevLat;
        double prevLon;
        int targetIndex;
        int direction = 1;
        int courseDeg;

        SimTracker(String callsign, String table, String symbol, String comment, String viaDigi,
                   double stepDeg, int speedKnots, double altitudeMeters, boolean cyclic, double[][] pts) {
            this.callsign = callsign;
            this.table = table;
            this.symbol = symbol;
            this.comment = comment;
            this.viaDigi = viaDigi;
            this.stepDeg = stepDeg;
            this.speedKnots = speedKnots;
            this.altitudeMeters = altitudeMeters;
            this.cyclic = cyclic;
            for (double[] p : pts) waypoints.add(p);
            curLat = pts[0][0];
            curLon = pts[0][1];
            prevLat = curLat;
            prevLon = curLon;
            targetIndex = pts.length > 1 ? 1 : 0;
            if (pts.length > 1) {
                courseDeg = (int) Math.round(GeoUtils.bearingDeg(pts[0][0], pts[0][1], pts[1][0], pts[1][1])) % 360;
            }
        }

        void advance() {
            if (waypoints.size() < 2) return;
            double[] target = waypoints.get(targetIndex);
            double fromLat = curLat;
            double fromLon = curLon;
            double dLat = target[0] - curLat;
            double dLon = target[1] - curLon;
            double dist = Math.sqrt(dLat * dLat + dLon * dLon);
            double newLat;
            double newLon;
            if (dist <= stepDeg) {
                newLat = target[0];
                newLon = target[1];
                advanceTarget();
            } else {
                double f = stepDeg / dist;
                newLat = curLat + dLat * f;
                newLon = curLon + dLon * f;
            }
            prevLat = fromLat;
            prevLon = fromLon;
            curLat = newLat;
            curLon = newLon;
            double bearing = GeoUtils.bearingDeg(fromLat, fromLon, newLat, newLon);
            if (!Double.isNaN(bearing) && (Math.abs(newLat - fromLat) > 1e-9 || Math.abs(newLon - fromLon) > 1e-9)) {
                courseDeg = (int) Math.round(bearing) % 360;
            }
        }

        private void advanceTarget() {
            int next = targetIndex + direction;
            if (next >= waypoints.size()) {
                if (cyclic) {
                    next = 0;
                } else {
                    direction = -1;
                    next = targetIndex - 1;
                }
            } else if (next < 0) {
                direction = 1;
                next = 1;
            }
            targetIndex = next;
        }
    }
}
