package es.aprsnavigator.app.model;

/** Estado inmutable (copia) de la conexión APRS para la interfaz. */
public class ConnectionSnapshot {
    public enum State { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING, ERROR }

    public State state = State.DISCONNECTED;
    public String sourceType = "";
    public String sourceLabel = "";
    public String detail = "";
    public int packetCount;
    public long connectedSince;
    public String lastError = "";
    /** Indicativo propio del equipo conectado (nuestro nodo), cuando la app lo ha podido averiguar. */
    public String ownCallsign = "";
    /** De donde sale ese indicativo (AppPrefs.CALL_FROM_*). */
    public String ownCallsignSource = "";
    /** El tracker ha enviado al menos un evento «status» por NUS en esta conexión. */
    public boolean trackerGpsHasStatus;
    /** Instante del último evento «status» recibido del tracker. */
    public long trackerGpsStatusAt;
    /** Fijación GPS según el último evento «status» del tracker. */
    public boolean trackerGpsFix;
    /** Satélites según el último evento «status» del tracker; -1 si no informa de ellos. */
    public int trackerGpsSats = -1;
    /** Instante de la última trama con posición de nuestro propio indicativo (baliza del tracker). */
    public long trackerOwnPositionAt;
    /** Última respuesta a una consulta ?APRSP: quién, cuándo y con qué señal (NaN si no se sabe). */
    public String queryReplyFrom = "";
    /** Instante en que el tracker transmitió nuestra consulta ?APRSP (suena el ping largo). */
    public long queryPingAt;
    public long queryReplyAt;
    public double queryReplyRssi = Double.NaN;
    public double queryReplySnr = Double.NaN;

    public ConnectionSnapshot() {
    }

    public ConnectionSnapshot(ConnectionSnapshot other) {
        this.state = other.state;
        this.sourceType = other.sourceType;
        this.sourceLabel = other.sourceLabel;
        this.detail = other.detail;
        this.packetCount = other.packetCount;
        this.connectedSince = other.connectedSince;
        this.lastError = other.lastError;
        this.ownCallsign = other.ownCallsign;
        this.ownCallsignSource = other.ownCallsignSource;
        this.trackerGpsHasStatus = other.trackerGpsHasStatus;
        this.trackerGpsStatusAt = other.trackerGpsStatusAt;
        this.trackerGpsFix = other.trackerGpsFix;
        this.trackerGpsSats = other.trackerGpsSats;
        this.trackerOwnPositionAt = other.trackerOwnPositionAt;
        this.queryReplyFrom = other.queryReplyFrom;
        this.queryPingAt = other.queryPingAt;
        this.queryReplyAt = other.queryReplyAt;
        this.queryReplyRssi = other.queryReplyRssi;
        this.queryReplySnr = other.queryReplySnr;
    }

    public boolean isActive() {
        return state == State.CONNECTED || state == State.CONNECTING || state == State.RECONNECTING;
    }

    public boolean isConnected() {
        return state == State.CONNECTED;
    }
}
