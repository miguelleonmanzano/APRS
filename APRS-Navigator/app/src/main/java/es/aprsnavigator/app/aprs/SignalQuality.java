package es.aprsnavigator.app.aprs;

/** Valora la calidad de una recepción LoRa a partir de su SNR (dB) y RSSI (dBm). Sin dependencias de Android. */
public final class SignalQuality {
    public enum Level { GOOD, FAIR, POOR }

    /** SNR a partir del cual la señal es buena y por debajo del cual es mala (dB). */
    static final double SNR_GOOD = 5.0;
    static final double SNR_POOR = -5.0;
    /** RSSI a partir del cual la señal es buena y por debajo del cual es mala (dBm). */
    static final double RSSI_GOOD = -100.0;
    static final double RSSI_POOR = -115.0;

    private SignalQuality() {
    }

    /**
     * Devuelve el peor de los dos niveles conocidos; si no se conoce ninguno, GOOD
     * (la estación sí ha contestado, solo falta el dato de calidad).
     */
    public static Level rate(double snrDb, double rssiDbm) {
        Level level = Level.GOOD;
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
