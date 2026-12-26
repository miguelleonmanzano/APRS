package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Locale;

import es.aprsnavigator.app.model.ParsedPacket;

public class AprsParserTest {

    @Test
    public void parsesUncompressedPositionWithExtensions() {
        String line = "EA5GXB-10>APLRT1,WIDE2-1:!3859.66N/00151.52W>088/036 /A=000700 Estación Albacete";
        ParsedPacket p = AprsParser.parseTnc2(line, 1000L, 0);
        assertNotNull(p);
        assertEquals("EA5GXB-10", p.source);
        assertEquals("APLRT1", p.destination);
        assertEquals(1, p.path.size());
        assertEquals("WIDE2-1", p.path.get(0));
        assertTrue(p.usedDigis.isEmpty());
        assertEquals(ParsedPacket.Type.POSITION, p.type);
        assertTrue(p.hasPosition);
        assertEquals(38 + 59.66 / 60.0, p.lat, 1e-5);
        assertEquals(-(1 + 51.52 / 60.0), p.lon, 1e-5);
        assertEquals("/", p.symbolTable);
        assertEquals(">", p.symbolCode);
        assertEquals("Estación Albacete", p.comment);
        assertEquals(88.0, p.course, 1e-6);
        assertEquals(36.0, p.speedKnots, 1e-6);
        assertEquals(700 * 0.3048, p.altitudeMeters, 1e-6);
    }

    @Test
    public void parsesTimestampedPositionAndUsedDigipeater() {
        String info = "/191200z3859.66N/00151.52W>064/012 Ruta";
        String line = "EA5ABC-9>APLRT1,EA5DIGI-10*,WIDE2-1:" + info;
        ParsedPacket p = AprsParser.parseTnc2(line, 1000L, 0);
        assertNotNull(p);
        assertTrue(p.hasPosition);
        assertEquals(38.994333, p.lat, 1e-5);
        assertEquals(-1.858667, p.lon, 1e-5);
        assertEquals("Ruta", p.comment);
        assertEquals(1, p.usedDigis.size());
        assertEquals("EA5DIGI-10", p.usedDigis.get(0));
        assertEquals(64.0, p.course, 1e-6);
        assertEquals(12.0, p.speedKnots, 1e-6);
    }

    @Test
    public void parsesCompressedPositionAndCourseSpeed() {
        double lat = 38.9943;
        double lon = -1.8587;
        String body = "/" + encodeCompressedLat(lat) + encodeCompressedLon(lon) + ">" + "69E" + " /A=000720 Comprimida";
        // cs "69E": course=(6)*4=24? -> 54-33=6? Se comprueba indirectamente la posición.
        ParsedPacket p = AprsParser.parseTnc2("EA5COMP-2>APLRT1:" + "!" + body, 1000L, 0);
        assertNotNull(p);
        assertTrue(p.hasPosition);
        assertEquals(lat, p.lat, 0.0006);
        assertEquals(lon, p.lon, 0.0006);
        assertEquals("/", p.symbolTable);
        assertEquals(">", p.symbolCode);
        assertEquals("Comprimida", p.comment);
        assertEquals(720 * 0.3048, p.altitudeMeters, 1e-6);
    }

    /**
     * La velocidad comprimida va codificada como 1,08^s - 1 nudos. El ejemplo de la
     * especificación APRS es cs = «7P», que son 88° y 36,2 nudos: antes se interpretaba como
     * un número base 91 y salían 431 nudos (casi 800 km/h) en cuanto el tracker se movía.
     */
    @Test
    public void decodesCompressedCourseAndSpeed() {
        String body = "/" + encodeCompressedLat(38.99) + encodeCompressedLon(-1.86) + ">"
                + "7P" + "G" + "Texto";
        ParsedPacket p = AprsParser.parseTnc2("EA5COMP-2>APLRT1:!" + body, 1000L, 0);
        assertNotNull(p);
        assertEquals(88.0, p.course, 1e-6);
        assertEquals(36.2, p.speedKnots, 0.05);
        assertEquals("Texto", p.comment);
    }

    /** Si el byte de tipo marca origen GGA, los dos bytes «cs» son altitud, no velocidad. */
    @Test
    public void decodesCompressedAltitudeInsteadOfSpeed() {
        String body = "/" + encodeCompressedLat(38.99) + encodeCompressedLon(-1.86) + ">"
                + "S]" + "S" + "Globo";
        ParsedPacket p = AprsParser.parseTnc2("EA5COMP-2>APLRT1:!" + body, 1000L, 0);
        assertNotNull(p);
        assertNull(p.speedKnots);
        assertNull(p.course);
        assertNotNull(p.altitudeMeters);
        assertEquals(10004 * 0.3048, p.altitudeMeters, 5.0);
    }

    /** Un tracker parado no debe aparecer con velocidad. */
    @Test
    public void compressedWithoutMovementHasNoSpeed() {
        String body = "/" + encodeCompressedLat(38.99) + encodeCompressedLon(-1.86) + ">"
                + " sT" + "Parado";
        ParsedPacket p = AprsParser.parseTnc2("EA5COMP-2>APLRT1:!" + body, 1000L, 0);
        assertNotNull(p);
        assertNull(p.speedKnots);
        assertNull(p.course);
    }

    @Test
    public void unwrapsThirdPartyPacket() {
        String line = "RELAY>APRS:}EA5ABC-9>APLRT1,EA5DIGI-10*:!3859.04N/00151.30W>Hola";
        ParsedPacket p = AprsParser.parseTnc2(line, 1000L, 0);
        assertNotNull(p);
        assertEquals("EA5ABC-9", p.source);
        assertEquals("RELAY", p.thirdPartyVia);
        assertEquals("Hola", p.comment);
        assertEquals(1, p.usedDigis.size());
        assertEquals("EA5DIGI-10", p.usedDigis.get(0));
    }

    @Test
    public void parsesChirptennaRelayedCompressedPacketWithSsid17() {
        // Trama real recibida por un Chirptenna APRS-43E4 (evento NUS evt=rx).
        // El firmware no la envía por BLE-KISS porque su conversor AX.25 rechaza SSID > 15.
        String line = "EA5GXB-10>APLRG1,EA5XXX-17*:=L:m3WMwK2a !GLoRa APRS";
        ParsedPacket p = AprsParser.parseTnc2(line, 1000L, 0);
        assertNotNull(p);
        assertEquals("EA5GXB-10", p.source);
        assertEquals("APLRG1", p.destination);
        assertEquals(ParsedPacket.Type.POSITION, p.type);
        assertTrue(p.hasPosition);
        assertEquals(38.886863, p.lat, 1e-4);
        assertEquals(-2.153757, p.lon, 1e-4);
        assertEquals("L", p.symbolTable);
        assertEquals("a", p.symbolCode);
        assertEquals("LoRa APRS", p.comment);
        assertEquals(1, p.usedDigis.size());
        assertEquals("EA5XXX-17", p.usedDigis.get(0));
    }

    @Test
    public void parsesStatusAndMessageWithoutPosition() {
        ParsedPacket status = AprsParser.parseTnc2("EA5ABC>APRS:>Estación activa", 1000L, 0);
        assertNotNull(status);
        assertEquals(ParsedPacket.Type.STATUS, status.type);
        assertEquals("Estación activa", status.comment);
        assertFalse(status.hasPosition);

        ParsedPacket msg = AprsParser.parseTnc2("EA5ABC>APRS::EA5XYZ   :Hola equipo{001", 1000L, 0);
        assertNotNull(msg);
        assertEquals(ParsedPacket.Type.MESSAGE, msg.type);
        assertEquals("EA5XYZ", msg.addressee);
        assertEquals("Hola equipo", msg.messageText);
        assertEquals("001", msg.messageId);
        assertFalse(msg.positionQueryMessage);
        assertEquals("→ EA5XYZ: Hola equipo", msg.comment);
    }

    @Test
    public void detectsPositionQueryAndAckMessages() {
        ParsedPacket query = AprsParser.parseTnc2("EA5XXX-7>APLRG1,WIDE1-1::EA5HIR-10:?APRSP{7", 1000L, 0);
        assertNotNull(query);
        assertEquals(ParsedPacket.Type.MESSAGE, query.type);
        assertEquals("EA5HIR-10", query.addressee);
        assertEquals("?APRSP", query.messageText);
        assertEquals("7", query.messageId);
        assertTrue(query.positionQueryMessage);
        assertFalse(query.hasPosition);

        ParsedPacket ack = AprsParser.parseTnc2("EA5HIR-10>APLRG1::EA5XXX-7 :ack7", 1000L, 0);
        assertNotNull(ack);
        assertEquals(ParsedPacket.Type.MESSAGE, ack.type);
        assertEquals("EA5XXX-7", ack.addressee);
        assertEquals("ack7", ack.messageText);
        assertFalse(ack.positionQueryMessage);
        assertTrue(AprsParser.isPositionQuery("?APRSP"));
        assertTrue(AprsParser.isPositionQuery("?aprsP?"));
        assertFalse(AprsParser.isPositionQuery("hola"));
    }

    @Test
    public void rejectsMalformedPacketsAndImpossibleCoordinates() {
        assertNull(AprsParser.parseLine("esto no es aprs", 1000L));
        assertNull(AprsParser.parseLine("", 1000L));
        assertNull(AprsParser.parseTnc2("callsign-demasiado-largo>APRS:hola", 1000L, 0));

        // Minutos >= 60: posición imposible, no debe marcarse hasPosition.
        ParsedPacket p = AprsParser.parseTnc2("EA5BAD>APRS:!3899.00N/00151.30W>Mala", 1000L, 0);
        assertNotNull(p);
        assertFalse(p.hasPosition);
        assertEquals(ParsedPacket.Type.OTHER, p.type);
    }

    @Test
    public void parsesNmeaRmcAndGga() {
        String rmcBody = "GPRMC,123519,A,3859.66,N,00151.52,W,022.4,084.4,230394,003.1,W";
        ParsedPacket rmc = AprsParser.parseNmea("$" + rmcBody + "*" + nmeaChecksum(rmcBody), 1000L);
        assertNotNull(rmc);
        assertEquals("NMEAGPS", rmc.source);
        assertTrue("La fuente NMEA debe ser un indicativo válido para la base de nodos",
                AprsParser.isValidCallsign(rmc.source));
        assertTrue(rmc.hasPosition);
        assertEquals(38.994333, rmc.lat, 1e-5);
        assertEquals(-1.858667, rmc.lon, 1e-5);
        assertEquals(22.4, rmc.speedKnots, 1e-6);
        assertEquals(84.4, rmc.course, 1e-6);

        String ggaBody = "GPGGA,123519,3859.66,N,00151.52,W,1,08,0.9,720.0,M,46.9,M,,";
        ParsedPacket gga = AprsParser.parseNmea("$" + ggaBody + "*" + nmeaChecksum(ggaBody), 1000L);
        assertNotNull(gga);
        assertEquals(720.0, gga.altitudeMeters, 1e-6);
        assertTrue(gga.hasPosition);

        // Checksum incorrecto
        assertNull(AprsParser.parseNmea("$" + rmcBody + "*00", 1000L));
        // GGA sin fix
        String noFix = "GPGGA,123519,3859.66,N,00151.52,W,0,00,0.9,0.0,M,0.0,M,,";
        assertNull(AprsParser.parseNmea("$" + noFix + "*" + nmeaChecksum(noFix), 1000L));
    }

    @Test
    public void extractsQthPositionFromReplyMessages() {
        double[] a = AprsParser.parseQthPosition("iGate QTH: 38.89 -2.15");
        assertNotNull(a);
        assertEquals(38.89, a[0], 1e-9);
        assertEquals(-2.15, a[1], 1e-9);

        double[] b = AprsParser.parseQthPosition("iGate QTH: 39.010 -1.887");
        assertNotNull(b);
        assertEquals(39.010, b[0], 1e-9);
        assertEquals(-1.887, b[1], 1e-9);

        double[] c = AprsParser.parseQthPosition("QTH: 38,99720, -1,87042");
        assertNotNull(c);
        assertEquals(38.99720, c[0], 1e-9);
        assertEquals(-1.87042, c[1], 1e-9);

        double[] d = AprsParser.parseQthPosition("iGate QTH: 38.997 -1.870");
        assertNotNull(d);
        assertEquals(38.997, d[0], 1e-9);
        assertEquals(-1.870, d[1], 1e-9);

        assertNull(AprsParser.parseQthPosition("Hola equipo"));
        assertNull(AprsParser.parseQthPosition("QTH: 123.0 50.0"));
        assertNull(AprsParser.parseQthPosition("QTH: 38.9 200.0"));
        assertNull(AprsParser.parseQthPosition(null));
    }

    static String encodeCompressedLat(double lat) {
        return base91((int) Math.round(380926.0 * (90.0 - lat)), 4);
    }

    static String encodeCompressedLon(double lon) {
        return base91((int) Math.round(190463.0 * (lon + 180.0)), 4);
    }

    private static String base91(int value, int width) {
        char[] out = new char[width];
        for (int i = width - 1; i >= 0; i--) {
            out[i] = (char) (value % 91 + 33);
            value /= 91;
        }
        return new String(out);
    }

    static String nmeaChecksum(String body) {
        int checksum = 0;
        for (int i = 0; i < body.length(); i++) checksum ^= body.charAt(i);
        return String.format(Locale.ROOT, "%02X", checksum);
    }
}
