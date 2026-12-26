package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class SignalQualityTest {
    private static final double NA = Double.NaN;

    @Test
    public void snrBuenoRegularYMalo() {
        assertEquals(SignalQuality.Level.GOOD, SignalQuality.rate(8, NA));
        assertEquals(SignalQuality.Level.FAIR, SignalQuality.rate(0, NA));
        assertEquals(SignalQuality.Level.POOR, SignalQuality.rate(-12, NA));
    }

    @Test
    public void rssiSinSnr() {
        assertEquals(SignalQuality.Level.GOOD, SignalQuality.rate(NA, -80));
        assertEquals(SignalQuality.Level.FAIR, SignalQuality.rate(NA, -110));
        assertEquals(SignalQuality.Level.POOR, SignalQuality.rate(NA, -120));
    }

    @Test
    public void mandaElPeorDeLosDos() {
        assertEquals(SignalQuality.Level.POOR, SignalQuality.rate(10, -125));
        assertEquals(SignalQuality.Level.FAIR, SignalQuality.rate(10, -110));
    }

    /**
     * Una estación oída a través de un digipeater no trae SNR ni RSSI propios: la calidad es
     * desconocida, no buena. Antes se pintaba en verde como si el enlace fuera excelente.
     */
    @Test
    public void sinDatosLaCalidadEsDesconocida() {
        assertEquals(SignalQuality.Level.UNKNOWN, SignalQuality.rate(NA, NA));
    }

    /** Un dato conocido siempre manda sobre el desconocido. */
    @Test
    public void unSoloDatoConocidoDecide() {
        assertEquals(SignalQuality.Level.GOOD, SignalQuality.rate(20, NA));
        assertEquals(SignalQuality.Level.POOR, SignalQuality.rate(NA, -130));
    }
}
