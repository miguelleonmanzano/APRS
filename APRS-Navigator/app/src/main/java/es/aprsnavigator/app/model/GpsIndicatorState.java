package es.aprsnavigator.app.model;

/** Estado que pintan los indicadores GPS de la interfaz. */
public final class GpsIndicatorState {
    /** true (verde) si el GPS está dando posición; false (rojo) si no. */
    public final boolean ok;
    /** Número de satélites que se muestra dentro del símbolo; -1 si la fuente no lo conoce. */
    public final int satellites;

    public GpsIndicatorState(boolean ok, int satellites) {
        this.ok = ok;
        this.satellites = satellites < 0 ? -1 : satellites;
    }

    public boolean hasSatellites() {
        return satellites >= 0;
    }
}
