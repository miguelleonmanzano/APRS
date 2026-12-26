package es.aprsnavigator.app.aprs;

/** Valora la calidad de una recepción LoRa a partir de su SNR (dB) y RSSI (dBm). Sin dependencias de Android. */
public final class SignalQuality {
    /** UNKNOWN es «contestó, pero el equipo no informa de la calidad»: no es ni buena ni mala. */
    public enum Level { UNKNOWN, GOOD, FAIR, POOR }

    /** SNR a partir del cual la señal es buena y por debajo del cual es mala (dB). */
    static final double SNR_GOOD = 5.0;
    static final double SNR_POOR = -5.0;
    /** RSSI a partir del cual la señal es buena y por debajo del cual es mala (dBm). */
    static final double RSSI_GOOD = -100.0;
    static final double RSSI_POOR = -115.0;

    private SignalQuality() {
    }

    /**
     * Devuelve el peor de los dos niveles conocidos, o UNKNOWN si no se conoce ninguno: una
     * estación oída a través de un digipeater no trae RSSI ni SNR propios y no se puede
     * presentar como señal buena.
     */
    public static Level rate(double snrDb, double rssiDbm) {
        Level level = Level.UNKNOWN;
        if (!Double.isNaN(snrDb)) level = worst(level, snrDb >= SNR_GOOD ? Level.GOOD
                : snrDb >= SNR_POOR ? Level.FAIR : Level.POOR);
        if (!Double.isNaN(rssiDbm)) level = worst(level, rssiDbm >= RSSI_GOOD ? Level.GOOD
                : rssiDbm >= RSSI_POOR ? Level.FAIR : Level.POOR);
        return level;
    }

    private static Level worst(Level a, Level b) {
        return a.ordinal() >= b.ordinal() ? a : b;
    }
}
