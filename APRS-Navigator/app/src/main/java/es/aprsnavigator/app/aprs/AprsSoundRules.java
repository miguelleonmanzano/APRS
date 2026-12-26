package es.aprsnavigator.app.aprs;

import java.util.Locale;

import es.aprsnavigator.app.model.ParsedPacket;

/** Reglas puras que deciden qué aviso sonoro corresponde a cada trama. */
public final class AprsSoundRules {
    public enum Sound {
        /** Transmisión: baliza periódica -> ping agudo corto. */
        TX_BEACON_SHORT,
        /** Transmisión: solicitud de posición ?APRSP -> ping agudo largo. */
        TX_QUERY_LONG,
        /** Recepción: trama cualquiera (otras estaciones, digis…) -> tono grave corto. */
        RX_SHORT,
        /** Recepción: respuesta del destino a nuestra consulta ?APRSP (ACK/REJ, posición o mensaje) -> tono grave largo. */
        RX_LONG,
        /** Sin sonido (digi, telemetría u otros mensajes transmitidos). */
        NONE
    }

    /** Tipo de acuse notificado por el firmware del tracker en un evento «evt=log». */
    public enum AckKind {
        ACK, REJ
    }

    /** Acuse extraído de un aviso de firmware: tipo e indicativo que lo envía. */
    public static final class FirmwareAck {
        public final AckKind kind;
        public final String callsign;

        FirmwareAck(AckKind kind, String callsign) {
            this.kind = kind;
            this.callsign = callsign;
        }
    }

    private AprsSoundRules() {
    }

    /**
     * @param trackerTxKind tipo de transmisión Chirptenna (beacon, msg, ack, digi, telem, raw, sos)
     * @param positionQueryMessage true si el paquete transmitido es una consulta de posición
     */
    public static Sound forTransmission(String trackerTxKind, boolean positionQueryMessage) {
        String kind = trackerTxKind == null ? "" : trackerTxKind.trim();
        if ("beacon".equalsIgnoreCase(kind)) return Sound.TX_BEACON_SHORT;
        if (positionQueryMessage) return Sound.TX_QUERY_LONG;
        // Mensaje de texto del usuario (también cada reintento): ping agudo corto.
        if ("msg".equalsIgnoreCase(kind)) return Sound.TX_BEACON_SHORT;
        return Sound.NONE;
    }

    public static Sound forReception(boolean queryReply) {
        return queryReply ? Sound.RX_LONG : Sound.RX_SHORT;
    }

    /**
     * Sonido de un paquete ya almacenado:
     *  - transmisiones del tracker: baliza -> ping corto; consulta ?APRSP -> ping largo;
     *    resto (ack, digi, telem, msg normal) -> silencio;
     *  - sentencias NMEA (sin listener, p. ej. por TCP) -> silencio;
     *  - recepciones: respuesta a la consulta pendiente -> tono largo; resto -> tono corto.
     */
    public static Sound forPacket(ParsedPacket packet, boolean queryReply) {
        if (packet == null) return Sound.NONE;
        if (packet.transmittedByTracker) {
            return forTransmission(packet.trackerTxKind, packet.positionQueryMessage);
        }
        if (AprsParser.isNmeaSource(packet.source)) return Sound.NONE;
        return forReception(queryReply);
    }

    /**
     * true si la trama es la baliza del propio tracker reenviada al teléfono por Bluetooth
     * (LoRa_APRS_Tracker manda también lo que transmite): lleva nuestro indicativo, tiene
     * posición y ningún digipeater la ha repetido (ruta sin '*'). Cuenta como transmisión.
     */
    public static boolean isOwnDirectBeacon(ParsedPacket packet, String ownCallsign) {
        if (packet == null || packet.transmittedByTracker || !packet.hasPosition) return false;
        if (packet.type == ParsedPacket.Type.MESSAGE) return false;
        String own = ownCallsign == null ? "" : ownCallsign.trim();
        if (own.isEmpty() || packet.source == null || !own.equalsIgnoreCase(packet.source.trim())) {
            return false;
        }
        if (packet.thirdPartyVia != null && !packet.thirdPartyVia.isEmpty()) return false;
        for (String hop : packet.path) {
            if (hop.endsWith("*")) return false;
        }
        return packet.usedDigis.isEmpty();
    }

    /** Ventana en la que dos recepciones iguales de la misma estación cuentan como un eco. */
    public static final long RX_BURST_DEDUP_MS = 1500L;
    /** Diferencia máxima de coordenadas (±0,00001° ≈ 1 m) para considerar la misma posición. */
    private static final double RX_BURST_POS_DEG = 1e-5;

    /**
     * true si {@code packet} es un eco/repetición reciente de la última recepción que sonó:
     * misma estación, ambas con posición y prácticamente en el mismo punto dentro de
     * {@link #RX_BURST_DEDUP_MS}. Ocurre cuando dos digipeaters repiten la misma baliza
     * (a veces una copia llega truncada) casi a la vez; solo debe sonar una vez.
     */
    public static boolean isBurstDuplicate(String prevSource, boolean prevHasPosition,
                                           double prevLat, double prevLon, long prevAt,
                                           ParsedPacket packet, long now) {
        if (packet == null || packet.transmittedByTracker) return false;
        if (prevAt <= 0 || prevSource == null || prevSource.isEmpty()) return false;
        if (now < prevAt || now - prevAt > RX_BURST_DEDUP_MS) return false;
        if (!prevHasPosition || !packet.hasPosition) return false;
        if (packet.source == null || !prevSource.equalsIgnoreCase(packet.source.trim())) return false;
        return Math.abs(prevLat - packet.lat) <= RX_BURST_POS_DEG
                && Math.abs(prevLon - packet.lon) <= RX_BURST_POS_DEG;
    }

    /**
     * Interpreta los avisos «evt=log» del firmware Chirptenna cuando recibe un acuse:
     * «Acuse (ack) de EA5HIR-10 {18}» / «Ack from EA5HIR-10 {18}» y sus equivalentes
     * de rechazo. Devuelve null si el aviso no es un acuse.
     */
    public static FirmwareAck parseFirmwareAck(String logMessage) {
        if (logMessage == null) return null;
        String msg = logMessage.trim();
        AckKind kind;
        String prefix;
        if (msg.startsWith("Acuse (ack) de ")) {
            kind = AckKind.ACK;
            prefix = "Acuse (ack) de ";
        } else if (msg.startsWith("Ack from ")) {
            kind = AckKind.ACK;
            prefix = "Ack from ";
        } else if (msg.startsWith("Rechazo (rej) de ")) {
            kind = AckKind.REJ;
            prefix = "Rechazo (rej) de ";
        } else if (msg.startsWith("Reject from ")) {
            kind = AckKind.REJ;
            prefix = "Reject from ";
        } else {
            return null;
        }
        String rest = msg.substring(prefix.length()).trim();
        // El número puede venir pegado al indicativo («EA5XXX-10{18}»), no solo tras un espacio.
        int brace = rest.indexOf('{');
        if (brace >= 0) rest = rest.substring(0, brace).trim();
        if (rest.isEmpty()) return null;
        String call = rest.toUpperCase(Locale.ROOT);
        return AprsParser.isValidCallsign(call) ? new FirmwareAck(kind, call) : null;
    }
}
