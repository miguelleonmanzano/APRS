package es.aprsnavigator.app.data;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import es.aprsnavigator.app.aprs.AprsParser;
import es.aprsnavigator.app.aprs.GeoUtils;
import es.aprsnavigator.app.model.AprsNode;
import es.aprsnavigator.app.model.AprsPosition;
import es.aprsnavigator.app.model.NodeRole;
import es.aprsnavigator.app.model.PacketLog;
import es.aprsnavigator.app.model.ParsedPacket;

/**
 * Repositorio único de nodos APRS. Todas las escrituras están sincronizadas y se
 * hacen en una transacción; las lecturas devuelven objetos desconectados de SQLite.
 */
public class NodeRepository {
    public interface Listener {
        void onNodesChanged();
    }

    /** Único origen posible desde que se retiró la demostración: tráfico real recibido. */
    public static final String ORIGIN_LIVE = "live";

    private static final long DEDUPE_WINDOW_MS = 8000L;
    /**
     * Movimiento mínimo para considerar que la estación se ha desplazado de verdad. El error
     * típico de estos receptores GPS es de 15 a 30 m, así que con un umbral menor una estación
     * fija «se movía» sola y acababa clasificada como tracker.
     */
    private static final double MOVE_THRESHOLD_KM = 0.15; // 150 m
    private static final double TRACK_POINT_KM = 0.01;   // 10 m
    private static final int MAX_HISTORY_PER_NODE = 1000;
    private static final int MAX_PACKET_LOG = 400;
    /** Lo que se conserva en disco, muy por encima de la ventana de visualización pero finito. */
    private static final long RETENTION_MS = 7L * 24 * 3_600_000L;

    private final AprsDatabase helper;
    private final SQLiteDatabase db;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicBoolean notifyPending = new AtomicBoolean(false);
    private final LinkedHashMap<String, Long> recentFingerprints = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > 256;
        }
    };
    private int packetLogCounter;
    private volatile int maxAgeHours = AppPrefs.DEFAULT_NODE_MAX_AGE_HOURS;

    public NodeRepository(Context context) {
        helper = new AprsDatabase(context);
        db = helper.getWritableDatabase();
    }

    /** Ventana de visualización: solo se listan nodos vistos en las últimas {@code hours} horas. */
    public int getMaxAgeHours() {
        return maxAgeHours;
    }

    public void setMaxAgeHours(int hours) {
        int value = Math.max(1, hours);
        if (maxAgeHours != value) {
            maxAgeHours = value;
            notifyChanged();
        }
    }

    public boolean isWithinTimeWindow(AprsNode node) {
        return node != null && node.lastSeen >= cutoff();
    }

    private long cutoff() {
        return System.currentTimeMillis() - maxAgeHours * 3_600_000L;
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    private void notifyChanged() {
        if (notifyPending.compareAndSet(false, true)) {
            mainHandler.post(() -> {
                notifyPending.set(false);
                for (Listener l : listeners) {
                    l.onNodesChanged();
                }
            });
        }
    }

    /**
     * Registra un paquete decodificado. Devuelve true si se almacenó (false si era duplicado o inválido).
     */
    public synchronized boolean record(ParsedPacket packet, long now) {
        if (packet == null) return false;
        // Un objeto o ítem APRS (un repetidor anunciado por un iGate, por ejemplo) es una
        // estación propia: se guarda con el nombre del objeto, no con el del que lo anuncia.
        String source = nodeKey(packet);
        if (source == null) return false;
        // Todo lo que entra viene del aire: la fuente de demostración ya no existe.
        String safeOrigin = ORIGIN_LIVE;

        String fingerprint = source + "|" + packet.info;
        Long seenAt = recentFingerprints.get(fingerprint);
        if (seenAt != null && now - seenAt < DEDUPE_WINDOW_MS) {
            return false;
        }
        recentFingerprints.put(fingerprint, now);

        boolean stored = false;
        db.beginTransaction();
        try {
            long previousPositionTime = 0;
            AprsNode node = queryNode(source);
            if (node == null) {
                node = new AprsNode();
                node.callsign = source;
                node.firstSeen = now;
                node.role = NodeRole.UNKNOWN;
            } else {
                previousPositionTime = node.lastPositionTime;
            }
            node.origin = safeOrigin;
            node.lastSeen = Math.max(node.lastSeen, now);
            node.packetCount += 1;
            node.lastPath = AprsParser.formatPath(packet.path);

            if (packet.hasPosition && GeoUtils.isUsablePosition(packet.lat, packet.lon)) {
                boolean hadPosition = node.hasPosition;
                double oldLat = node.lat;
                double oldLon = node.lon;
                double movedKm = hadPosition ? GeoUtils.haversineKm(oldLat, oldLon, packet.lat, packet.lon) : Double.MAX_VALUE;
                boolean moved = hadPosition && movedKm > MOVE_THRESHOLD_KM;
                // El rol aprendido antes (por ejemplo DIGI al verlo en una ruta) se conserva como
                // pista aunque todavía no tuviera posición propia.
                NodeRole previousRole = node.role == null || node.role == NodeRole.UNKNOWN ? null : node.role;
                node.role = NodeClassifier.classifyPosition(packet, previousRole, moved);
                node.lat = packet.lat;
                node.lon = packet.lon;
                node.hasPosition = true;
                node.lastPositionTime = now;
                node.symbolTable = nullToEmpty(packet.symbolTable);
                node.symbolCode = nullToEmpty(packet.symbolCode);
                // Una baliza sin comentario no debe borrar la descripción aprendida antes.
                if (packet.comment != null && !packet.comment.isEmpty()) {
                    node.comment = packet.comment;
                } else if (node.comment == null) {
                    node.comment = "";
                }
                node.speedKnots = packet.speedKnots;
                node.course = packet.course;
                node.altitudeMeters = packet.altitudeMeters;

                boolean addHistory = !hadPosition
                        || (moved && movedKm >= TRACK_POINT_KM)
                        || (now - previousPositionTime >= 600_000L);
                if (addHistory) {
                    insertPosition(node);
                    pruneHistory(source);
                }
            } else {
                if (packet.type == ParsedPacket.Type.STATUS && packet.comment != null && !packet.comment.isEmpty()) {
                    if (!node.hasPosition || node.comment == null || node.comment.isEmpty()) {
                        node.comment = packet.comment;
                    }
                } else if ((node.comment == null || node.comment.isEmpty())
                        && packet.comment != null && !packet.comment.isEmpty()) {
                    node.comment = packet.comment;
                }
                if (node.role == null) node.role = NodeRole.UNKNOWN;
            }

            writeNode(node);

            // Los digipeaters usados en la ruta también son nodos descubiertos (sin posición propia).
            for (String digi : packet.usedDigis) {
                if (digi.equals(source) || !AprsParser.isValidCallsign(digi)) continue;
                AprsNode d = queryNode(digi);
                if (d == null) {
                    d = new AprsNode();
                    d.callsign = digi;
                    d.firstSeen = now;
                    d.role = NodeRole.DIGI;
                    d.origin = safeOrigin;
                    d.comment = "Digipeater visto en la ruta de " + source;
                }
                d.lastSeen = Math.max(d.lastSeen, now);
                d.packetCount += 1;
                d.lastPath = node.lastPath;
                if (d.role == NodeRole.UNKNOWN) d.role = NodeRole.DIGI;
                writeNode(d);
            }

            insertPacketLog(packet, now);
            packetLogCounter++;
            if (packetLogCounter % 20 == 0) {
                db.execSQL("DELETE FROM packets WHERE id NOT IN (SELECT id FROM packets ORDER BY id DESC LIMIT " + MAX_PACKET_LOG + ")");
            }
            db.setTransactionSuccessful();
            stored = true;
        } finally {
            db.endTransaction();
        }
        if (stored) notifyChanged();
        return stored;
    }

    /** Clave con la que se guarda el paquete: el nombre del objeto o ítem, o el indicativo. */
    private static String nodeKey(ParsedPacket packet) {
        String objectName = packet.objectName == null ? "" : packet.objectName.trim();
        if (!objectName.isEmpty()) {
            return objectName.matches("^[A-Z0-9][A-Z0-9/_.-]{0,8}$") ? objectName : null;
        }
        return AprsParser.isValidCallsign(packet.source) ? packet.source : null;
    }

    /**
     * Posición que el GPS del tracker tiene en memoria (NMEA o evento de estado), aunque la estación
     * no la haya transmitido. Actualiza las coordenadas y la hora de la última noticia, pero no
     * cuenta como trama recibida ni toca el símbolo ni el comentario.
     */
    public synchronized void recordTrackerPosition(String callsign, double lat, double lon, long now) {
        if (!AprsParser.isValidCallsign(callsign) || !GeoUtils.isUsablePosition(lat, lon)) return;
        db.beginTransaction();
        try {
            AprsNode node = queryNode(callsign);
            long previousPositionTime = 0;
            if (node == null) {
                node = new AprsNode();
                node.callsign = callsign;
                node.firstSeen = now;
                node.lastSeen = now;
                node.role = NodeRole.TRACKER;
            } else {
                previousPositionTime = node.lastPositionTime;
            }
            boolean hadPosition = node.hasPosition;
            double movedKm = hadPosition ? GeoUtils.haversineKm(node.lat, node.lon, lat, lon) : Double.MAX_VALUE;
            node.origin = ORIGIN_LIVE;
            node.lat = lat;
            node.lon = lon;
            node.hasPosition = true;
            node.lastPositionTime = now;
            // Sin esto, un tracker cuyas balizas no vuelven por el enlace se quedaba con la hora
            // congelada y desaparecía del mapa y de la lista al pasar la ventana de antigüedad.
            node.lastSeen = Math.max(node.lastSeen, now);
            writeNode(node);
            if (!hadPosition || movedKm >= TRACK_POINT_KM || now - previousPositionTime >= 600_000L) {
                insertPosition(node);
                pruneHistory(callsign);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        notifyChanged();
    }

    private void insertPosition(AprsNode node) {
        ContentValues cv = new ContentValues();
        cv.put("callsign", node.callsign);
        cv.put("ts", node.lastPositionTime);
        cv.put("lat", node.lat);
        cv.put("lon", node.lon);
        cv.put("speed_knots", node.speedKnots);
        cv.put("course", node.course);
        cv.put("altitude_m", node.altitudeMeters);
        db.insertOrThrow("positions", null, cv);
    }

    private void pruneHistory(String callsign) {
        db.execSQL("DELETE FROM positions WHERE callsign = ? AND id NOT IN "
                        + "(SELECT id FROM positions WHERE callsign = ? ORDER BY ts DESC, id DESC LIMIT " + MAX_HISTORY_PER_NODE + ")",
                new Object[]{callsign, callsign});
    }

    private void insertPacketLog(ParsedPacket p, long now) {
        ContentValues cv = new ContentValues();
        cv.put("ts", now);
        cv.put("source", p.source);
        String raw = p.rawLine == null ? "" : p.rawLine;
        cv.put("raw", raw.length() > 500 ? raw.substring(0, 500) : raw);
        cv.put("type", p.type == null ? "OTHER" : p.type.name());
        cv.put("origin", ORIGIN_LIVE);
        cv.put("has_position", p.hasPosition ? 1 : 0);
        if (p.hasPosition) {
            cv.put("lat", p.lat);
            cv.put("lon", p.lon);
        } else {
            cv.putNull("lat");
            cv.putNull("lon");
        }
        cv.put("tx", p.transmittedByTracker ? 1 : 0);
        cv.put("destination", p.destination == null ? "" : p.destination);
        cv.put("path", joinList(p.path));
        cv.put("used_digis", joinList(p.usedDigis));
        String info = p.info == null ? "" : p.info;
        cv.put("info", info.length() > 300 ? info.substring(0, 300) : info);
        cv.put("tx_kind", p.trackerTxKind == null ? "" : p.trackerTxKind);
        if (Double.isNaN(p.rssiDbm)) cv.putNull("rssi");
        else cv.put("rssi", p.rssiDbm);
        if (Double.isNaN(p.snrDb)) cv.putNull("snr");
        else cv.put("snr", p.snrDb);
        db.insertOrThrow("packets", null, cv);
    }

    private static String joinList(List<String> values) {
        if (values == null || values.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String v : values) {
            if (v == null || v.isEmpty()) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(v);
        }
        return sb.toString();
    }

    private static void splitInto(String value, List<String> target) {
        if (value == null || value.isEmpty()) return;
        for (String part : value.split(",")) {
            String v = part.trim();
            if (!v.isEmpty()) target.add(v);
        }
    }

    /**
     * Últimas tramas vistas, la más reciente primero. Es el registro que enseña la pestaña de
     * tráfico: qué salió, qué entró y por dónde pasó.
     */
    public synchronized List<PacketLog> getRecentPackets(int limit) {
        List<PacketLog> out = new ArrayList<>();
        String sql = "SELECT ts, source, raw, type, has_position, lat, lon, tx, destination, path,"
                + " used_digis, info, tx_kind, rssi, snr FROM packets ORDER BY ts DESC, id DESC LIMIT ?";
        try (Cursor c = db.rawQuery(sql, new String[]{String.valueOf(Math.max(1, limit))})) {
            while (c.moveToNext()) {
                PacketLog p = new PacketLog();
                p.ts = c.getLong(0);
                p.source = text(c, 1);
                p.raw = text(c, 2);
                p.type = text(c, 3);
                p.hasPosition = c.getInt(4) == 1;
                if (!c.isNull(5)) p.lat = c.getDouble(5);
                if (!c.isNull(6)) p.lon = c.getDouble(6);
                p.tx = c.getInt(7) == 1;
                p.destination = text(c, 8);
                splitInto(text(c, 9), p.path);
                splitInto(text(c, 10), p.usedDigis);
                p.info = text(c, 11);
                p.txKind = text(c, 12);
                p.rssiDbm = c.isNull(13) ? Double.NaN : c.getDouble(13);
                p.snrDb = c.isNull(14) ? Double.NaN : c.getDouble(14);
                // Las tramas de versiones anteriores no traen destino ni ruta: se sacan del raw.
                p.fillRouteFromRaw();
                out.add(p);
            }
        }
        return out;
    }

    private static String text(Cursor c, int index) {
        return c.isNull(index) ? "" : c.getString(index);
    }

    private void writeNode(AprsNode n) {
        ContentValues cv = new ContentValues();
        cv.put("callsign", n.callsign);
        cv.put("first_seen", n.firstSeen);
        cv.put("last_seen", n.lastSeen);
        cv.put("last_position_time", n.lastPositionTime);
        if (n.hasPosition) {
            cv.put("lat", n.lat);
            cv.put("lon", n.lon);
        } else {
            cv.putNull("lat");
            cv.putNull("lon");
        }
        cv.put("has_position", n.hasPosition ? 1 : 0);
        cv.put("symbol_table", n.symbolTable);
        cv.put("symbol_code", n.symbolCode);
        cv.put("comment", n.comment);
        cv.put("speed_knots", n.speedKnots);
        cv.put("course", n.course);
        cv.put("altitude_m", n.altitudeMeters);
        cv.put("packet_count", n.packetCount);
        cv.put("role", (n.role == null ? NodeRole.UNKNOWN : n.role).name());
        cv.put("last_path", n.lastPath);
        cv.put("origin", n.origin);
        db.insertWithOnConflict("nodes", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private AprsNode queryNode(String callsign) {
        try (Cursor c = db.query("nodes", null, "callsign = ?", new String[]{callsign}, null, null, null)) {
            if (c.moveToFirst()) return readNode(c);
        }
        return null;
    }

    public synchronized AprsNode getNode(String callsign) {
        if (callsign == null) return null;
        return queryNode(callsign.trim().toUpperCase(java.util.Locale.ROOT));
    }

    public synchronized List<AprsNode> getAllNodes() {
        List<AprsNode> out = new ArrayList<>();
        try (Cursor c = db.query("nodes", null, "last_seen >= ?", new String[]{String.valueOf(cutoff())},
                null, null, "last_seen DESC")) {
            while (c.moveToNext()) out.add(readNode(c));
        }
        return out;
    }

    public synchronized List<AprsNode> getPositionedNodes() {
        List<AprsNode> out = new ArrayList<>();
        try (Cursor c = db.query("nodes", null, "has_position = 1 AND last_seen >= ?",
                new String[]{String.valueOf(cutoff())}, null, null, "last_seen DESC")) {
            while (c.moveToNext()) out.add(readNode(c));
        }
        return out;
    }

    /**
     * Recorrido de una estación dentro de la misma ventana de antigüedad que el mapa. Sin ese
     * filtro, el historial (que se poda por número de puntos) podía remontarse más allá de las
     * 24 h que el mapa dice mostrar.
     */
    public synchronized List<AprsPosition> getTrack(String callsign) {
        List<AprsPosition> out = new ArrayList<>();
        try (Cursor c = db.query("positions", null, "callsign = ? AND ts >= ?",
                new String[]{callsign, String.valueOf(cutoff())}, null, null, "ts ASC, id ASC")) {
            while (c.moveToNext()) {
                AprsPosition p = new AprsPosition();
                p.id = c.getLong(c.getColumnIndexOrThrow("id"));
                p.callsign = c.getString(c.getColumnIndexOrThrow("callsign"));
                p.ts = c.getLong(c.getColumnIndexOrThrow("ts"));
                p.lat = c.getDouble(c.getColumnIndexOrThrow("lat"));
                p.lon = c.getDouble(c.getColumnIndexOrThrow("lon"));
                p.speedKnots = getNullableDouble(c, "speed_knots");
                p.course = getNullableDouble(c, "course");
                p.altitudeMeters = getNullableDouble(c, "altitude_m");
                out.add(p);
            }
        }
        return out;
    }

    public synchronized int countNodes() {
        return scalar("SELECT COUNT(*) FROM nodes WHERE last_seen >= " + cutoff());
    }

    public synchronized int countPositioned() {
        return scalar("SELECT COUNT(*) FROM nodes WHERE has_position = 1 AND last_seen >= " + cutoff());
    }

    public synchronized int countLiveNodes() {
        return scalar("SELECT COUNT(*) FROM nodes WHERE origin = 'live' AND last_seen >= " + cutoff());
    }

    public synchronized String getLatestTrackerCallsign() {
        try (Cursor c = db.rawQuery(
                "SELECT callsign FROM nodes WHERE has_position = 1 AND role = 'TRACKER' AND last_seen >= ? "
                        + "ORDER BY last_position_time DESC LIMIT 1",
                new String[]{String.valueOf(cutoff())})) {
            if (c.moveToFirst()) return c.getString(0);
        }
        return null;
    }

    /** Base compartida con los mensajes. */
    public AprsDatabase getDatabase() {
        return helper;
    }

    public synchronized void deleteAllNodes() {
        db.beginTransaction();
        try {
            db.delete("positions", null, null);
            db.delete("packets", null, null);
            db.delete("nodes", null, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        recentFingerprints.clear();
        notifyChanged();
    }

    /**
     * Borra del disco los nodos, posiciones y tramas más antiguos que la retención. La ventana de
     * visualización solo filtra las consultas: sin esta purga, la base crece sin tope y acaba
     * llena de estaciones que ya nadie puede consultar.
     *
     * <p>Debe llamarse desde un hilo de fondo: recorre tablas grandes.
     */
    public synchronized int purgeOlderThan(long now) {
        long limit = now - RETENTION_MS;
        int removed;
        db.beginTransaction();
        try {
            removed = db.delete("nodes", "last_seen < ?", new String[]{String.valueOf(limit)});
            db.delete("positions", "ts < ? OR callsign NOT IN (SELECT callsign FROM nodes)",
                    new String[]{String.valueOf(limit)});
            db.delete("packets", "ts < ?", new String[]{String.valueOf(limit)});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        if (removed > 0) notifyChanged();
        return removed;
    }

    /**
     * Limpieza de los datos que dejó la antigua demostración en instalaciones anteriores: se
     * ejecuta una vez al arrancar, junto con la purga por antigüedad, y en una base nueva no
     * borra nada.
     */
    public synchronized int deleteLegacyDemoData() {
        int deleted;
        db.beginTransaction();
        try {
            deleted = db.delete("nodes", "origin = 'demo'", null);
            db.delete("positions", "callsign NOT IN (SELECT callsign FROM nodes)", null);
            db.delete("packets", "origin = 'demo'", null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        recentFingerprints.clear();
        if (deleted > 0) notifyChanged();
        return deleted;
    }

    private int scalar(String sql) {
        try (Cursor c = db.rawQuery(sql, null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    private static AprsNode readNode(Cursor c) {
        AprsNode n = new AprsNode();
        n.callsign = c.getString(c.getColumnIndexOrThrow("callsign"));
        n.firstSeen = c.getLong(c.getColumnIndexOrThrow("first_seen"));
        n.lastSeen = c.getLong(c.getColumnIndexOrThrow("last_seen"));
        n.lastPositionTime = c.getLong(c.getColumnIndexOrThrow("last_position_time"));
        n.hasPosition = c.getInt(c.getColumnIndexOrThrow("has_position")) == 1;
        n.lat = c.isNull(c.getColumnIndexOrThrow("lat")) ? 0 : c.getDouble(c.getColumnIndexOrThrow("lat"));
        n.lon = c.isNull(c.getColumnIndexOrThrow("lon")) ? 0 : c.getDouble(c.getColumnIndexOrThrow("lon"));
        n.symbolTable = nullToEmpty(c.getString(c.getColumnIndexOrThrow("symbol_table")));
        n.symbolCode = nullToEmpty(c.getString(c.getColumnIndexOrThrow("symbol_code")));
        n.comment = nullToEmpty(c.getString(c.getColumnIndexOrThrow("comment")));
        n.speedKnots = getNullableDouble(c, "speed_knots");
        n.course = getNullableDouble(c, "course");
        n.altitudeMeters = getNullableDouble(c, "altitude_m");
        n.packetCount = c.getInt(c.getColumnIndexOrThrow("packet_count"));
        n.role = NodeRole.fromStored(c.getString(c.getColumnIndexOrThrow("role")));
        n.lastPath = nullToEmpty(c.getString(c.getColumnIndexOrThrow("last_path")));
        n.origin = nullToEmpty(c.getString(c.getColumnIndexOrThrow("origin")));
        if (n.origin.isEmpty()) n.origin = "live";
        return n;
    }

    private static Double getNullableDouble(Cursor c, String column) {
        int idx = c.getColumnIndexOrThrow(column);
        return c.isNull(idx) ? null : c.getDouble(idx);
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
