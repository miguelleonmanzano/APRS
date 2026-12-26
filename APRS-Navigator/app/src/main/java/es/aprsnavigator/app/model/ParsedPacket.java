package es.aprsnavigator.app.model;

import java.util.ArrayList;
import java.util.List;

/** Resultado de decodificar una línea APRS (TNC2) o una sentencia NMEA. */
public class ParsedPacket {
    public enum Type { POSITION, STATUS, MESSAGE, OTHER }

    public String source = "";
    public String destination = "";
    public final List<String> path = new ArrayList<>();
    public final List<String> usedDigis = new ArrayList<>();
    public String info = "";
    public String rawLine = "";
    public Type type = Type.OTHER;

    public boolean hasPosition;
    public double lat;
    public double lon;
    public String symbolTable = "";
    public String symbolCode = "";
    public String comment = "";
    public Double speedKnots;
    public Double course;
    public Double altitudeMeters;
    /** Marca de tiempo incluida en el paquete, o 0 si el paquete no la trae. */
    public long positionTime;

    /** Texto del mensaje si type == MESSAGE. */
    public String addressee = "";
    /** Texto del mensaje APRS sin el sufijo {id}. */
    public String messageText = "";
    /** Identificador de mensaje APRS ({id}) si lo lleva. */
    public String messageId = "";
    /** true si el mensaje es una consulta de posición (?APRSP o ?APRSP?). */
    public boolean positionQueryMessage;
    /** Paquete original cuando se desempaqueta un paquete de terceros. */
    public String thirdPartyVia = "";
    /**
     * Nombre del objeto o ítem APRS (tramas «;» y «)») anunciado por la estación emisora.
     * Vacío en los paquetes normales. El emisor sigue estando en {@link #source}.
     */
    public String objectName = "";
    /** true si el objeto o ítem viene marcado como retirado (killed). */
    public boolean objectKilled;
    /** Alcance de radio anunciado en una posición comprimida, en kilómetros (0 si no lo trae). */
    public double rangeKm;
    /**
     * true si la trama fue transmitida por el propio tracker (evento «tx» del canal
     * NUS de Chirptenna), no recibida por su radio.
     */
    public boolean transmittedByTracker;
    /** Tipo de transmisión del tracker según Chirptenna: beacon, msg, ack, digi, telem, raw, sos. */
    public String trackerTxKind = "";
    /** Calidad de la recepción según el tracker (evt=rx): RSSI en dBm y SNR en dB; NaN si no se conoce. */
    public double rssiDbm = Double.NaN;
    public double snrDb = Double.NaN;

    public boolean isPosition() {
        return hasPosition;
    }
}
