package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class OwnCallsignTest {

    @Test
    public void readsCallsignFromDeviceNames() {
        assertEquals("EA5KGJ-5", OwnCallsign.fromText("EA5KGJ-5"));
        assertEquals("EA5KGJ-7", OwnCallsign.fromText("Tracker EA5KGJ-7 BLE"));
        assertEquals("EB5RCA-15", OwnCallsign.fromText("EB5RCA-15"));
        assertEquals("W1AW", OwnCallsign.fromText("TNC W1AW KISS"));
        assertEquals("EA5KGJ", OwnCallsign.fromText("APRS - EA5KGJ"));
    }

    @Test
    public void ignoresProductNamesThatAreNotCallsigns() {
        assertNull(OwnCallsign.fromText("LoRaTracker5"));
        assertNull(OwnCallsign.fromText("Chirptenna APRS-43E4"));
        assertNull(OwnCallsign.fromText("MeshCore-GONCORE1-client"));
        assertNull(OwnCallsign.fromText("MIK3_b320"));
        assertNull(OwnCallsign.fromText("JR-CB3"));
        assertNull(OwnCallsign.fromText("v1.2.3"));
        assertNull(OwnCallsign.fromText("HM-10"));
        assertNull(OwnCallsign.fromText(null));
        assertNull(OwnCallsign.fromText(""));
    }

    @Test
    public void rejectsImpossibleSsidAndLongTokens() {
        assertNull("Un SSID de 3 digitos no es un indicativo", OwnCallsign.fromText("EA5KGJ-123"));
        assertNull("El indicativo no puede tener 10 caracteres", OwnCallsign.fromText("ABCDEFGHIJ-5"));
    }

    @Test
    public void keepsTheFirstCallsignWhenThereAreSeveral() {
        assertEquals("EA5KGJ-5", OwnCallsign.fromText("EA5KGJ-5 / EA5HIR-10"));
    }

    @Test
    public void hasCallsignMatchesFromText() {
        assertTrue(OwnCallsign.hasCallsign("Nodo EA5IAQ-7"));
        assertFalse(OwnCallsign.hasCallsign("LoRaTracker5"));
    }
}
