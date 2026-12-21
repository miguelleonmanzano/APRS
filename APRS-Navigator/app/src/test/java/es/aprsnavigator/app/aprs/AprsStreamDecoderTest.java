package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import es.aprsnavigator.app.model.ParsedPacket;

public class AprsStreamDecoderTest {

    @Test
    public void decodesMultipleTextLinesAndIgnoresGarbage() {
        AprsStreamDecoder decoder = new AprsStreamDecoder();
        List<ParsedPacket> out = new ArrayList<>();
        String stream = "basura sin formato\r\n"
                + "EA5ONE-1>APLRT1:!3859.66N/00151.52W>Hola uno\r\n"
                + "\r\n"
                + "EA5TWO>APRS:>Estación dos\n"
                + "$GPRMC,123519,A,3859.66,N,00151.52,W,022.4,084.4,230394,003.1,W*"
                + AprsParserTest.nmeaChecksum("GPRMC,123519,A,3859.66,N,00151.52,W,022.4,084.4,230394,003.1,W") + "\r\n";
        decoder.feed(stream.getBytes(StandardCharsets.ISO_8859_1), out, 5000L);
        assertEquals(AprsStreamDecoder.Mode.TEXT, decoder.getMode());
        assertEquals(3, out.size());
        assertEquals("EA5ONE-1", out.get(0).source);
        assertEquals("Hola uno", out.get(0).comment);
        assertEquals(ParsedPacket.Type.STATUS, out.get(1).type);
        assertEquals("NMEAGPS", out.get(2).source);
    }

    @Test
    public void decodesKissAx25UiFrameWithDigipeater() {
        byte[] frame = buildKissUiFrame("EA5TST-1", "APLRT1", new String[]{"EA5DIG-10*"},
                "!3859.66N/00151.52W>KISS funciona");
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        stream.write(0xC0);
        for (byte b : frame) {
            int v = b & 0xFF;
            if (v == 0xC0) {
                stream.write(0xDB);
                stream.write(0xDC);
            } else if (v == 0xDB) {
                stream.write(0xDB);
                stream.write(0xDD);
            } else {
                stream.write(v);
            }
        }
        stream.write(0xC0);

        AprsStreamDecoder decoder = new AprsStreamDecoder();
        List<ParsedPacket> out = new ArrayList<>();
        decoder.feed(stream.toByteArray(), out, 7000L);
        assertEquals(AprsStreamDecoder.Mode.KISS, decoder.getMode());
        assertEquals(1, out.size());
        ParsedPacket p = out.get(0);
        assertEquals("EA5TST-1", p.source);
        assertEquals("APLRT1", p.destination);
        assertTrue(p.hasPosition);
        assertEquals("KISS funciona", p.comment);
        assertEquals(1, p.usedDigis.size());
        assertEquals("EA5DIG-10", p.usedDigis.get(0));
    }

    @Test
    public void ignoresNonDataKissFrames() {
        // Comando 0x01 = TXDELAY, no es una trama de datos.
        byte[] frame = new byte[]{0x01, 0x00, 0x20, 0x20};
        AprsStreamDecoder decoder = new AprsStreamDecoder();
        List<ParsedPacket> out = new ArrayList<>();
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        stream.write(0xC0);
        stream.write(frame, 0, frame.length);
        stream.write(0xC0);
        decoder.feed(stream.toByteArray(), out, 7000L);
        assertEquals(0, out.size());
    }

    /**
     * Construye una trama KISS (comando 0x00) con una UI AX.25.
     * Los saltos terminados en «*» llevan el bit H (repetido).
     */
    static byte[] buildKissUiFrame(String source, String destination, String[] hops, String info) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0x00); // comando KISS: datos, puerto 0
        List<String[]> addresses = new ArrayList<>();
        addresses.add(new String[]{destination, "false"});
        addresses.add(new String[]{source, "false"});
        for (String h : hops) {
            if (h.endsWith("*")) addresses.add(new String[]{h.substring(0, h.length() - 1), "true"});
            else addresses.add(new String[]{h, "false"});
        }
        for (int i = 0; i < addresses.size(); i++) {
            String call = addresses.get(i)[0];
            boolean repeated = "true".equals(addresses.get(i)[1]);
            boolean last = i == addresses.size() - 1;
            int dash = call.indexOf('-');
            String base = dash >= 0 ? call.substring(0, dash) : call;
            int ssid = 0;
            if (dash >= 0) ssid = Integer.parseInt(call.substring(dash + 1));
            for (int c = 0; c < 6; c++) {
                char ch = c < base.length() ? base.charAt(c) : ' ';
                out.write((ch << 1) & 0xFF);
            }
            int ssidByte = 0x60 | ((ssid & 0x0F) << 1);
            if (last) ssidByte |= 0x01;
            if (repeated) ssidByte |= 0x80;
            out.write(ssidByte);
        }
        out.write(0x03); // control UI
        out.write(0xF0); // PID sin capa 3
        byte[] infoBytes = info.getBytes(StandardCharsets.ISO_8859_1);
        out.write(infoBytes, 0, infoBytes.length);
        return out.toByteArray();
    }
}
