package es.aprsnavigator.app.aprs;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import es.aprsnavigator.app.model.ParsedPacket;

/**
 * Último recurso para saber qué estación somos cuando el tracker no expone su configuración
 * (ni evento {@code status}, ni tranmsisiones propias, ni nombre GATT con indicativo): la
 * baliza propia llega primero **sin repetir** —ruta aún sin digipa— y, segundos o minutos
 * después, ese mismo texto de información aparece **repetida por un digipeater**. Una estación
 * lejana suele verse solo repetida, así que exigir que el ciclo se repita deja un candidato
 * razonable… pero no una certeza: la interfaz debe marcarla como «deducida».
 */
public final class OwnStationInference {
    /** Ventana entre la baliza oída directa y su eco repetido por un digi. */
    public static final long ECHO_WINDOW_MS = 5 * 60_000L;
    /** Ciclos directo + eco necesarios para aceptar la deducción. */
    public static final int REQUIRED_MATCHES = 2;
    /** Estaciones que se recuerdan como máximo. */
    public static final int MAX_STATIONS = 64;

    private static final class Station {
        long directAt;
        String directInfo = "";
        int matches;
        int directs;
        int echoes;
        long lastEchoAt;

        void resetDirect() {
            directAt = 0L;
            directInfo = "";
        }
    }

    private final Map<String, Station> stations = new LinkedHashMap<String, Station>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Station> eldest) {
            return size() > MAX_STATIONS;
        }
    };

    /**
     * Actualiza las evidencias con un paquete decodificado. Solo interesan tramas de posición:
     * los mensajes y estados viajan por otras rutas y no sirven para este patrón.
     */
    public synchronized void feed(ParsedPacket packet, long now) {
        if (packet == null || !packet.hasPosition || packet.source == null || packet.source.isEmpty()) return;
        Station s = stations.get(packet.source);
        if (s == null) {
            s = new Station();
            stations.put(packet.source, s);
        }
        boolean repeated = packet.usedDigis != null && !packet.usedDigis.isEmpty();
        if (!repeated) {
            s.directs++;
            s.directAt = now;
            s.directInfo = identity(packet);
            return;
        }
        if (s.directAt == 0L || s.directInfo.isEmpty()) return;
        if (!s.directInfo.equals(identity(packet))) return;
        long gap = now - s.directAt;
        if (gap < 0 || gap > ECHO_WINDOW_MS) return;
        s.echoes++;
        s.matches++;
        s.lastEchoAt = now;
        s.resetDirect();
    }

    /**
     * Estación deducida como propia, o null si no hay evidencia suficiente. En caso de empate
     * gana la coincidencia más reciente.
     */
    public synchronized String best() {
        String best = null;
        Station bestState = null;
        for (Map.Entry<String, Station> e : stations.entrySet()) {
            Station s = e.getValue();
            if (s.matches < REQUIRED_MATCHES) continue;
            if (bestState == null || s.matches > bestState.matches
                    || (s.matches == bestState.matches && s.lastEchoAt > bestState.lastEchoAt)) {
                best = e.getKey();
                bestState = s;
            }
        }
        return best;
    }

    /** Ciclos directo + eco acumulados por una estación. */
    public synchronized int matchesFor(String callsign) {
        Station s = stations.get(callsign);
        return s == null ? 0 : s.matches;
    }

    /** Ciclo de vida de una trama: mismo texto de información, ignorando la ruta. */
    public static String identity(ParsedPacket packet) {
        return packet.info == null ? "" : packet.info.trim();
    }

    public synchronized void reset() {
        stations.clear();
    }

    /** Candidaturas ordenadas por evidencia, para el registro de actividad. */
    public synchronized List<String> report() {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Station> e : stations.entrySet()) {
            Station s = e.getValue();
            if (s.matches > 0) out.add(e.getKey() + "=" + s.matches);
        }
        return out;
    }
}
