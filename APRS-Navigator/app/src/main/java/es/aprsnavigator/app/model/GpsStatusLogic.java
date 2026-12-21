package es.aprsnavigator.app.model;

/**
 * Reglas de los dos indicadores GPS (sin dependencias de Android para poder probarlas):
 *  - «GPS APRS»: GPS del tracker que da la posición de nuestro nodo. Si el tracker publica su
 *    estado por NUS (Chirptenna) manda su fijación y número de satélites; en trackers que solo
 *    hablan BLE-KISS no hay número de satélites y la señal de vida son sus propias balizas
 *    con posición.
 *  - «GPS móvil»: GNSS del teléfono. Verde solo con una fijación reciente del proveedor GPS.
 */
public final class GpsStatusLogic {
    /** Un estado NUS más antiguo que esto se considera perdido (se pide cada 10 s). */
    public static final long TRACKER_STATUS_FRESH_MS = 30_000L;
    /**
     * Ventana para dar por bueno el GPS del tracker a partir de sus balizas propias: el firmware
     * LoRa APRS Tracker emite cada 15 min parado, así que 20 min deja margen sin quedar verde
     * eternamente si el GPS deja de dar posición.
     */
    public static final long TRACKER_POSITION_FRESH_MS = 20 * 60_000L;
    /** Antigüedad máxima de la última posición del teléfono para considerarla fijación actual. */
    public static final long MOBILE_FIX_FRESH_MS = 15_000L;

    private GpsStatusLogic() {
    }

    /**
     * Estado de «GPS APRS» a partir de la conexión y del estado GPS del tracker.
     *
     * @param snapshot último estado de la conexión
     * @param now      instante actual en milisegundos (System.currentTimeMillis)
     */
    public static GpsIndicatorState tracker(ConnectionSnapshot snapshot, long now) {
        if (snapshot == null || snapshot.state != ConnectionSnapshot.State.CONNECTED) {
            return new GpsIndicatorState(false, -1);
        }
        if (snapshot.trackerGpsHasStatus) {
            boolean fresh = snapshot.trackerGpsStatusAt > 0
                    && now - snapshot.trackerGpsStatusAt >= 0
                    && now - snapshot.trackerGpsStatusAt <= TRACKER_STATUS_FRESH_MS;
            if (!fresh) return new GpsIndicatorState(false, -1);
            return new GpsIndicatorState(snapshot.trackerGpsFix,
                    snapshot.trackerGpsSats >= 0 ? snapshot.trackerGpsSats : -1);
        }
        boolean ownFresh = snapshot.trackerOwnPositionAt > 0
                && now - snapshot.trackerOwnPositionAt >= 0
                && now - snapshot.trackerOwnPositionAt <= TRACKER_POSITION_FRESH_MS;
        return new GpsIndicatorState(ownFresh, -1);
    }

    /**
     * Estado de «GPS móvil». Sin fijación reciente se muestran los satélites a la vista (si los
     * hay) en rojo; con fijación reciente, los usados en la solución en verde.
     *
     * @param lastFixAgeMs edad de la última posición GPS del teléfono (Long.MAX_VALUE si no hay)
     */
    public static GpsIndicatorState mobile(boolean permission, boolean providerEnabled,
                                           long lastFixAgeMs, int usedSats, int visibleSats) {
        if (!permission || !providerEnabled) return new GpsIndicatorState(false, 0);
        boolean fix = lastFixAgeMs >= 0 && lastFixAgeMs <= MOBILE_FIX_FRESH_MS;
        int used = Math.max(0, usedSats);
        int visible = Math.max(0, visibleSats);
        if (fix) return new GpsIndicatorState(true, used);
        return new GpsIndicatorState(false, visible);
    }
}
