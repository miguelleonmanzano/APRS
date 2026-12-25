package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class BeaconFrameTest {
    @Test
    public void hemisferioNorteYOeste() {
        assertEquals("EA5XXX-7>APZCHT,WIDE1-1:!3840.50N/00030.25W>Hola",
                BeaconFrame.build("EA5XXX-7", 38.675, -0.5041667, "/", ">", "Hola"));
    }

    @Test
    public void hemisferioSurYEste() {
        assertEquals("EA5XXX>APZCHT,WIDE1-1:!3354.00S\\15112.00E[",
                BeaconFrame.build("EA5XXX", -33.9, 151.2, "\\", "[", ""));
    }

    @Test
    public void simboloPorDefectoYRedondeoDeMinutos() {
        // 59.99999 min se redondea a 60,00: pasa al grado siguiente.
        assertEquals("!3900.00N", BeaconFrame.build("A", 38.9999999, 0.0, null, null, null).substring(
                "A>APZCHT,WIDE1-1:".length(), "A>APZCHT,WIDE1-1:".length() + 9));
        assertEquals("A>APZCHT,WIDE1-1:!0000.00N/00000.00E>",
                BeaconFrame.build("A", 0.0, 0.0, "", "", null));
    }
}
