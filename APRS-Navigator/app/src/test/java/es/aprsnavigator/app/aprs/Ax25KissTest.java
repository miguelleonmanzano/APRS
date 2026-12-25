package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Arrays;

public class Ax25KissTest {
    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) out[i] = (byte) values[i];
        return out;
    }

    @Test
    public void tramaSencillaSinRepetidores() {
        byte[] frame = Ax25Kiss.toAx25("N0CALL>APRS:hi");
        byte[] expected = bytes(
                0x82, 0xA0, 0xA4, 0xA6, 0x40, 0x40, 0x60,   // APRS-0
                0x9C, 0x60, 0x86, 0x82, 0x98, 0x98, 0x61,   // N0CALL-0 (última dirección)
                0x03, 0xF0, 'h', 'i');
        assertArrayEquals(expected, frame);
    }

    @Test
    public void repetidorConSsidYMarcaDeFin() {
        byte[] frame = Ax25Kiss.toAx25("EA5ABC-7>APZCHT,WIDE1-1::EA5XYZ   :?APRSP{1");
        // destino(7) + origen(7) + repetidor(7) + control/PID + info
        assertEquals(14 + 7 + 2 + ":EA5XYZ   :?APRSP{1".length(), frame.length);
        assertEquals(0x60 | (7 << 1), frame[13] & 0xFF);          // origen: SSID 7, sin bit de fin
        assertEquals(0x60 | (1 << 1) | 1, frame[20] & 0xFF);      // WIDE1-1: SSID 1 y bit de fin
        assertEquals('W' << 1, frame[14] & 0xFF);
    }

    @Test
    public void kissEnvuelveYEscapa() {
        byte[] kiss = Ax25Kiss.encodeTnc2("N0CALL>APRS:\u00c0\u00db");
        assertEquals(0xC0, kiss[0] & 0xFF);
        assertEquals(0x00, kiss[1]);
        assertEquals(0xC0, kiss[kiss.length - 1] & 0xFF);
        // El 0xC0 y el 0xDB de los datos se escapan (FESC+TFEND, FESC+TFESC).
        byte[] tail = Arrays.copyOfRange(kiss, kiss.length - 5, kiss.length - 1);
        assertArrayEquals(bytes(0xDB, 0xDC, 0xDB, 0xDD), tail);
    }

    @Test
    public void indicativoInvalidoDevuelveNull() {
        assertNull(Ax25Kiss.encodeTnc2("INDICATIVOLARGO>APRS:x"));
        assertNull(Ax25Kiss.encodeTnc2("N0CALL-99>APRS:x"));
        assertNull(Ax25Kiss.encodeTnc2("sin separadores"));
    }
}
