package es.aprsnavigator.app.model;

/** Estado GPS notificado por el tracker en su evento «status» (canal NUS, p. ej. Chirptenna). */
public class TrackerGpsStatus {
    /** El firmware detecta un módulo GPS (aunque aún no tenga fijación). */
    public final boolean present;
    /** Hay fijación GPS válida en este momento. */
    public final boolean fix;
    /** Satélites que informa el firmware, o -1 si el evento no los incluye. */
    public final int sats;

    public TrackerGpsStatus(boolean present, boolean fix, int sats) {
        this.present = present;
        this.fix = present && fix;
        this.sats = sats < 0 ? -1 : sats;
    }
}
