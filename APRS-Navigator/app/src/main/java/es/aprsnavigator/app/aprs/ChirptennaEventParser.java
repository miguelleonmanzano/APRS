package es.aprsnavigator.app.aprs;

import org.json.JSONObject;

import es.aprsnavigator.app.model.ParsedPacket;
import es.aprsnavigator.app.model.TrackerGpsStatus;

/**
 * Intérprete de los eventos JSON que el firmware Chirptenna APRS envía por su canal
 * Nordic UART en modo lectura. Solo interesan los avisos «evt=rx», que incluyen la
 * trama APRS recibida por radio en formato TNC2:
 *
 *   {"evt":"rx","pkt":"EA5GXB-10>APLRG1,EA5KGJ-17*:=L:m3WMwK2a !GLoRa APRS","rssi":-53,"snr":4.75}
 *
 * Es un complemento de BLE-KISS: el conversor AX.25 del tracker descarta tramas con
 * SSID mayor que 15 en la ruta (como EA5KGJ-17), pero sí las anuncia por este canal.
 */
public final class ChirptennaEventParser {
    private ChirptennaEventParser() {
    }

    public static String eventName(String jsonLine) {
        JSONObject obj = parseObject(jsonLine);
        return obj == null ? "" : obj.optString("evt", "");
    }

    /** Devuelve el paquete APRS de un evento «rx» (recibido por radio) o null. */
    public static ParsedPacket parseRxEvent(String jsonLine, long now) {
        JSONObject obj = parseObject(jsonLine);
        if (obj == null || !"rx".equals(obj.optString("evt", ""))) return null;
        return parsePositionPayload(obj, now);
    }

    /**
     * Devuelve el paquete APRS de un evento «tx» (baliza o mensaje transmitido por el
     * propio tracker; el firmware lo anuncia por el mismo canal NUS) o null.
     */
    public static ParsedPacket parseTxEvent(String jsonLine, long now) {
        JSONObject obj = parseObject(jsonLine);
        if (obj == null || !"tx".equals(obj.optString("evt", ""))) return null;
        ParsedPacket packet = parsePositionPayload(obj, now);
        if (packet != null) {
            packet.transmittedByTracker = true;
            packet.trackerTxKind = obj.optString("kind", "");
        }
        return packet;
    }

    /**
     * true si la trama del aviso «evt=tx» la origina el propio tracker. El firmware anuncia
     * también las repeticiones que hace como digipeater, y esas llevan el indicativo de otra
     * estación (p. ej. {@code EA5GXB-10>APLRG1,EA5KGJ-7*}): no deben tomarse como indicativo
     * propio, o la app acabaría tratando como «nuestro nodo» a una estación ajena.
     */
    public static boolean isOwnTransmission(ParsedPacket packet) {
        if (packet == null || !packet.transmittedByTracker) return false;
        if (packet.source == null || packet.source.trim().isEmpty()) return false;
        if ("digi".equalsIgnoreCase(packet.trackerTxKind.trim())) return false;
        for (String hop : packet.path) {
            if (hop != null && hop.indexOf('*') >= 0) return false;
        }
        return true;
    }

    /**
     * Extrae el estado del GPS del evento «status» del firmware (canal NUS). El bloque «gps»
     * del Chirptenna APRS tiene esta forma:
     * {@code {"evt":"status","call":"EA5KGJ-5","gps":{"on":true,"present":true,"fix":true,
     * "sats":9,"lat":...,"lon":...},...}}. Devuelve null si no es un «status» con datos GPS.
     */
    public static TrackerGpsStatus parseStatusGps(String jsonLine) {
        JSONObject obj = parseObject(jsonLine);
        if (obj == null || !"status".equals(obj.optString("evt", ""))) return null;
        JSONObject gps = obj.optJSONObject("gps");
        if (gps == null) return null;
        boolean present = gps.optBoolean("present", true);
        boolean fix = present && gps.optBoolean("fix", false);
        int sats = gps.has("sats") && !gps.isNull("sats") ? gps.optInt("sats", 0) : -1;
        double lat = gps.has("lat") && !gps.isNull("lat") ? gps.optDouble("lat", Double.NaN) : Double.NaN;
        double lon = gps.has("lon") && !gps.isNull("lon") ? gps.optDouble("lon", Double.NaN) : Double.NaN;
        return new TrackerGpsStatus(present, fix, sats, lat, lon);
    }

    /**
     * El firmware corta la respuesta «status» hacia los 247 bytes (sin salto de línea), ya
     * pasado el bloque «gps». Devuelve el JSON cerrado justo tras ese bloque, o null si la
     * línea no es un «status» o el bloque «gps» aún no ha llegado entero.
     */
    public static String repairStatus(String partialLine) {
        if (partialLine == null || !partialLine.startsWith("{\"evt\":\"status\"")) return null;
        int gps = partialLine.indexOf("\"gps\":{");
        if (gps < 0) return null;
        int end = partialLine.indexOf('}', gps); // el bloque gps no anida objetos
        if (end < 0) return null;
        String repaired = partialLine.substring(0, end + 1) + "}";
        return parseObject(repaired) == null ? null : repaired;
    }

    private static ParsedPacket parsePositionPayload(JSONObject obj, long now) {
        String pkt = obj.optString("pkt", "");
        if (pkt.isEmpty()) return null;
        ParsedPacket packet = AprsParser.parseLine(pkt, now);
        if (packet != null) {
            if (obj.has("rssi") && !obj.isNull("rssi")) packet.rssiDbm = obj.optDouble("rssi", Double.NaN);
            if (obj.has("snr") && !obj.isNull("snr")) packet.snrDb = obj.optDouble("snr", Double.NaN);
        }
        return packet;
    }

    private static JSONObject parseObject(String jsonLine) {
        if (jsonLine == null) return null;
        String s = jsonLine.trim();
        if (s.isEmpty() || s.charAt(0) != '{') return null;
        try {
            return new JSONObject(s);
        } catch (Exception ex) {
            return null;
        }
    }
}
