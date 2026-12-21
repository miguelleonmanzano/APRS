package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MessageRulesTest {
    @Test
    public void sanitizeKeepsOnlyWhatAprsCanCarry() {
        assertEquals("Manana a las 9, cancion", MessageRules.sanitize("  Mañana a las 9,\ncanción {|~ "));
        assertEquals(67, MessageRules.sanitize(new String(new char[90]).replace('\0', 'a')).length());
        assertEquals("", MessageRules.sanitize("¿¡"));
    }

    @Test
    public void acksAndRejects() {
        assertEquals("12", MessageRules.ackedId("ack12"));
        assertEquals("AB", MessageRules.ackedId("ackAB}CD"));
        assertTrue(MessageRules.isReject("rej7"));
        assertFalse(MessageRules.isReject("ack7"));
        assertNull(MessageRules.ackedId("ack recibido, gracias"));
        assertEquals("12", MessageRules.cleanId("12}34"));
    }

    @Test
    public void firmwareNotices() {
        assertArrayEquals(new String[]{"EA1ABC-7", "hola: que tal"},
                MessageRules.incomingFromLog("Mensaje de EA1ABC-7: hola: que tal"));
        assertArrayEquals(new String[]{"EA1ABC-7", "4"},
                MessageRules.noAckFromLog("Sin acuse de EA1ABC-7 {4}"));
        assertEquals("18", MessageRules.idFromLog("Acuse (ack) de EA1ABC-10 {18}"));
        assertNull(MessageRules.incomingFromLog("RX no APRS (12 bytes)"));
    }

    @Test
    public void callsigns() {
        assertTrue(MessageRules.isValidCallsign("EA1ABC-15"));
        assertTrue(MessageRules.isValidCallsign("EA5DMO"));
        assertFalse(MessageRules.isValidCallsign("HOLA MUNDO"));
        assertFalse(MessageRules.isValidCallsign(""));
    }
}
