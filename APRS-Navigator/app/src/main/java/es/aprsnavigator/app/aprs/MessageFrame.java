package es.aprsnavigator.app.aprs;

import java.util.Locale;

/**
 * Construye las tramas TNC2 de los mensajes APRS de texto y de sus acuses, para los trackers
 * que solo saben transmitir una trama tal cual (LoRa APRS Tracker, iGates con KISS, equipos con
 * puerto serie) y no tienen una orden de «mensaje» propia como la de Chirptenna.
 *
 * <p>Formato del campo de información: dos puntos, destinatario en nueve caracteres rellenados
 * con espacios, dos puntos, el texto y, al final, el número de mensaje entre llaves, tal como
 * exige la especificación APRS.
 */
public final class MessageFrame {
    /** Identificador de equipo de la app en el destino de la trama (APZ = experimental). */
    public static final String TOOL_ID = "APZANV";
    /** Ruta de un salto: suficiente para alcanzar al digipeater local sin saturar la red. */
    public static final String PATH = "WIDE1-1";

    private MessageFrame() {
    }

    /** Trama de un mensaje de texto. Devuelve null si falta el origen o el destino. */
    public static String build(String own, String to, String text, String msgId) {
        String from = call(own);
        String dest = call(to);
        if (from.isEmpty() || dest.isEmpty()) return null;
        String body = text == null ? "" : text.replace('\n', ' ').replace('\r', ' ').replace('|', ' ')
                .replace('~', ' ').replace('{', '(');
        if (body.length() > MessageRules.MAX_TEXT) body = body.substring(0, MessageRules.MAX_TEXT);
        String id = msgId == null ? "" : msgId.trim();
        return from + ">" + TOOL_ID + "," + PATH + "::" + addressee(dest) + ":" + body
                + (id.isEmpty() ? "" : "{" + id);
    }

    /**
     * Acuse de recibo de un mensaje recibido. Los equipos sin firmware de mensajería no lo
     * mandan solos, así que lo manda la app: sin él, el que escribe ve «sin acuse» aunque su
     * mensaje haya llegado.
     */
    public static String buildAck(String own, String to, String msgId) {
        String from = call(own);
        String dest = call(to);
        String id = msgId == null ? "" : msgId.trim();
        if (from.isEmpty() || dest.isEmpty() || id.isEmpty()) return null;
        return from + ">" + TOOL_ID + "," + PATH + "::" + addressee(dest) + ":ack" + id;
    }

    /** Destinatario en los nueve caracteres exactos que exige el formato. */
    static String addressee(String call) {
        String c = call.length() > 9 ? call.substring(0, 9) : call;
        return String.format(Locale.ROOT, "%-9s", c);
    }

    private static String call(String callsign) {
        return callsign == null ? "" : callsign.trim().toUpperCase(Locale.ROOT);
    }
}
