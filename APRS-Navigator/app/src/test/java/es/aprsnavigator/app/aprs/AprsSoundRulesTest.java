package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import es.aprsnavigator.app.model.ParsedPacket;

public class AprsSoundRulesTest {

    @Test
    public void beaconTransmissionUsesShortPing() {
        assertEquals(AprsSoundRules.Sound.TX_BEACON_SHORT, AprsSoundRules.forTransmission("beacon", false));
        assertEquals(AprsSoundRules.Sound.TX_BEACON_SHORT, AprsSoundRules.forTransmission("BEACON", false));
    }

    @Test
    public void positionQueryTransmissionUsesLongPing() {
        assertEquals(AprsSoundRules.Sound.TX_QUERY_LONG, AprsSoundRules.forTransmission("msg", true));
    }

    @Test
    public void otherTransmissionsAreSilent() {
        assertEquals(AprsSoundRules.Sound.NONE, AprsSoundRules.forTransmission("ack", false));
        assertEquals(AprsSoundRules.Sound.NONE, AprsSoundRules.forTransmission("digi", false));
        assertEquals(AprsSoundRules.Sound.TX_BEACON_SHORT, AprsSoundRules.forTransmission("msg", false));
        assertEquals(AprsSoundRules.Sound.NONE, AprsSoundRules.forTransmission("telem", false));
        assertEquals(AprsSoundRules.Sound.NONE, AprsSoundRules.forTransmission("", false));
    }

    @Test
    public void ownBeaconForwardedByTrackerIsATransmission() {
        ParsedPacket own = AprsParser.parseTnc2("EA5KGJ-5>APLRT1,WIDE1-1:!3859.00N/00151.00W>", 0L, 0);
        assertTrue(AprsSoundRules.isOwnDirectBeacon(own, "EA5KGJ-5"));
        ParsedPacket repeated = AprsParser.parseTnc2("EA5KGJ-5>APLRT1,EA5XX*:!3859.00N/00151.00W>", 0L, 0);
        assertFalse(AprsSoundRules.isOwnDirectBeacon(repeated, "EA5KGJ-5"));
        assertFalse(AprsSoundRules.isOwnDirectBeacon(own, "EA5KGJ-7"));
        assertFalse(AprsSoundRules.isOwnDirectBeacon(own, ""));
    }

    @Test
    public void parsesFirmwareAckLogMessages() {
        AprsSoundRules.FirmwareAck ack = AprsSoundRules.parseFirmwareAck("Acuse (ack) de EA5HIR-10 {18}");
        assertNotNull(ack);
        assertEquals(AprsSoundRules.AckKind.ACK, ack.kind);
        assertEquals("EA5HIR-10", ack.callsign);

        AprsSoundRules.FirmwareAck en = AprsSoundRules.parseFirmwareAck("Ack from EA5WA-7 {3}");
        assertNotNull(en);
        assertEquals(AprsSoundRules.AckKind.ACK, en.kind);
        assertEquals("EA5WA-7", en.callsign);

        AprsSoundRules.FirmwareAck rej = AprsSoundRules.parseFirmwareAck("Rechazo (rej) de eb5rca-15 {07}");
        assertNotNull(rej);
        assertEquals(AprsSoundRules.AckKind.REJ, rej.kind);
        assertEquals("EB5RCA-15", rej.callsign);

        assertNull(AprsSoundRules.parseFirmwareAck("Sin acuse de EA5HIR-10 {18}"));
        assertNull(AprsSoundRules.parseFirmwareAck("Mensaje de EA5WA-7: hola"));
        assertNull(AprsSoundRules.parseFirmwareAck(null));
    }

    @Test
    public void receptionsUseLowToneAndQueryRepliesAreLong() {
        // Trama cualquiera (otras estaciones, digis, tramas propias repetidas…) -> grave corto.
        assertEquals(AprsSoundRules.Sound.RX_SHORT, AprsSoundRules.forReception(false));
        // Respuesta del destino a nuestra consulta ?APRSP (ACK/REJ, posición o mensaje) -> grave largo.
        assertEquals(AprsSoundRules.Sound.RX_LONG, AprsSoundRules.forReception(true));
    }
}
