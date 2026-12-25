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

    @Test
    public void sinDatosEsBuena() {
        assertEquals(SignalQuality.Level.GOOD, SignalQuality.rate(NA, NA));
    }
}
