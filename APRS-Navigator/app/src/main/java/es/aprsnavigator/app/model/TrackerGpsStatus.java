package es.aprsnavigator.app.model;

/** Estado GPS notificado por el tracker en su evento «status» (canal NUS, p. ej. Chirptenna). */
public class TrackerGpsStatus {
    /** El firmware detecta un módulo GPS (aunque aún no tenga fijación). */
    public final boolean present;
    /** Hay fijación GPS válida en este momento. */
    public final boolean fix;
    /** Satélites que informa el firmware, o -1 si el evento no los incluye. */
    public final int sats;

    /** Posición que el GPS del tracker tiene en memoria (NaN si no la informa). */
    public final double lat;
    public final double lon;

    public TrackerGpsStatus(boolean present, boolean fix, int sats) {
        this(present, fix, sats, Double.NaN, Double.NaN);
    }

    public TrackerGpsStatus(boolean present, boolean fix, int sats, double lat, double lon) {
        this.present = present;
        this.fix = present && fix;
        this.sats = sats < 0 ? -1 : sats;
        this.lat = lat;
        this.lon = lon;
    }

    /** true si hay fijación y coordenadas válidas que se puedan usar como posición del tracker. */
    public boolean hasPosition() {
        return fix && !Double.isNaN(lat) && !Double.isNaN(lon)
                && Math.abs(lat) <= 90.0 && Math.abs(lon) <= 180.0
                && !(Math.abs(lat) < 0.0001 && Math.abs(lon) < 0.0001);
    }
}
