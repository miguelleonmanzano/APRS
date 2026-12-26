package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import es.aprsnavigator.app.model.ParsedPacket;

/**
 * Compatibilidad con los trackers, digipeaters e iGates de LoRa APRS 433 MHz que hay en el aire:
 * CA2RXU (Richonguzman), OE5BPA, los firmwares de T-Beam/Heltec/TTGO y las pasarelas que
 * reenvían a la banda. Cada caso es una trama real de esos equipos.
 */
public class LoraFirmwareCompatibilityTest {

    private static ParsedPacket parse(String line) {
        return AprsParser.parseLine(line, 1000L);
    }

    // ------------------------------------------------------------------
    // Posición comprimida (la que usan los firmwares de CA2RXU)
    // ------------------------------------------------------------------

    @Test
    public void compressedIgateBeacon() {
        // =  tabla L  lat «:m3W»  lon «MwK2»  símbolo &  cs « !» (sin datos)  T «G»
        ParsedPacket p = parse("EA5GXB-10>APLRG1,WIDE1-1:=L:m3WMwK2& !GLoRa APRS iGate");
        assertNotNull(p);
        assertTrue(p.hasPosition);
        assertEquals("L", p.symbolTable);           // overlay L, el de los equipos LoRa
        assertEquals("&", p.symbolCode);
        assertNull(p.speedKnots);                   // el espacio en «cs» significa «sin datos»
        assertEquals("LoRa APRS iGate", p.comment);
    }

    /** Velocidad comprimida: 1,08^s - 1 nudos, no un número en base 91. */
    @Test
    public void compressedTrackerCourseAndSpeed() {
        ParsedPacket p = parse("EA5GXB-7>APLRT1,WIDE1-1:=L:m3WMwK2>7PGLoRa APRS tracker");
        assertNotNull(p);
        assertEquals(88.0, p.course, 1e-6);
        assertEquals(36.2, p.speedKnots, 0.05);
        assertEquals("LoRa APRS tracker", p.comment);
    }

    // ------------------------------------------------------------------
    // Posición sin comprimir (OE5BPA y la mayoría de trackers)
    // ------------------------------------------------------------------

    @Test
    public void plainTrackerWithCourseSpeedAndAltitude() {
        ParsedPacket p = parse("OE5BPA-9>APLT00,WIDE1-1:!4812.34N/01625.67E>123/045/A=001234 Batt=4.07V");
        assertNotNull(p);
        assertTrue(p.hasPosition);
        assertEquals(48.2057, p.lat, 1e-4);
        assertEquals(16.4278, p.lon, 1e-4);
        assertEquals(123.0, p.course, 1e-6);
        assertEquals(45.0, p.speedKnots, 1e-6);
        assertEquals(1234 * 0.3048, p.altitudeMeters, 1e-6);
        assertEquals("Batt=4.07V", p.comment);
    }

    /** Un globo con «/A=» pegado al símbolo: antes se perdían rumbo, velocidad y altitud. */
    @Test
    public void balloonWithAltitudeKeepsEverything() {
        ParsedPacket p = parse("EA5GXB-11>APLRT1:!3859.00N/00151.00WO000/000/A=098765 Globo");
        assertNotNull(p);
        assertEquals(98765 * 0.3048, p.altitudeMeters, 1e-6);
        assertEquals("Globo", p.comment);
        assertEquals("O", p.symbolCode);
    }

    @Test
    public void overlayedIgateAndDigiSymbols() {
        ParsedPacket igate = parse("EA5YYY-10>APLG01,TCPIP*:!3858.00NL00151.00W&LoRa iGate 433.775");
        assertNotNull(igate);
        assertEquals("L", igate.symbolTable);
        assertEquals("&", igate.symbolCode);
        ParsedPacket digi = parse("EA5ZZZ-3>APLRG1:!3859.00N100151.00W#Digi LoRa WIDE1");
        assertNotNull(digi);
        assertEquals("1", digi.symbolTable);
        assertEquals("#", digi.symbolCode);
    }

    @Test
    public void positionWithTimestamp() {
        ParsedPacket p = parse("EA5GXB-7>APLRT1,WIDE1-1:@092345z3859.00N/00151.00W>En ruta");
        assertNotNull(p);
        assertTrue(p.hasPosition);
        assertEquals(38.9833, p.lat, 1e-4);
        assertEquals("En ruta", p.comment);
    }

    // ------------------------------------------------------------------
    // Encapsulado y suciedad del enlace LoRa
    // ------------------------------------------------------------------

    /** Los firmwares LoRa APRS anteponen «&lt;» 0xFF 0x01 al payload de radio. */
    @Test
    public void loraFramingPrefixIsIgnored() {
        ParsedPacket p = parse("<\u00FF\u0001EA5GXB-7>APLRT1,WIDE1-1:!3859.00N/00151.00W>En ruta");
        assertNotNull(p);
        assertEquals("EA5GXB-7", p.source);
        assertTrue(p.hasPosition);
        assertEquals("En ruta", p.comment);
    }

    @Test
    public void objectsAndItemsBecomeTheirOwnStation() {
        ParsedPacket object = parse("EA5YYY-10>APLG01:;LORA-ALB *111111z3859.00N/00151.00W#Digipeater LoRa");
        assertNotNull(object);
        assertEquals("LORA-ALB", object.objectName);
        assertTrue(object.hasPosition);
        assertEquals("#", object.symbolCode);

        ParsedPacket item = parse("EA5YYY-10>APLG01:)REPETIDOR!3859.00N/00151.00W#Item LoRa");
        assertNotNull(item);
        assertEquals("REPETIDOR", item.objectName);
        assertTrue(item.hasPosition);
    }

    /** Mic-E: raro en LoRa, pero llega por las pasarelas que cruzan de 144 MHz a 433 MHz. */
    @Test
    public void micEPositionIsDecoded() {
        ParsedPacket p = parse("EA5GXB-7>S32U6T,WIDE1-1:`1Vl!x[>/\"4T}");
        assertNotNull(p);
        assertTrue(p.hasPosition);
        assertEquals(33.4273, p.lat, 0.001);
    }

    @Test
    public void foreignCallsignsAndSsid15() {
        ParsedPacket p = parse("9A1ABC-15>APLG01:!4548.00N/01600.00E&iGate");
        assertNotNull(p);
        assertEquals("9A1ABC-15", p.source);
        assertTrue(p.hasPosition);
    }

    /** Un iGate con salida a APRS-IS añade «qAC,SERVIDOR» a la ruta; no es un digipeater. */
    @Test
    public void aprsIsQConstructIsNotADigipeater() {
        ParsedPacket p = parse("EA5GXB-7>APLRT1,TCPIP*,qAC,T2SPAIN:!3859.00N/00151.00W>via APRS-IS");
        assertNotNull(p);
        assertTrue(p.hasPosition);
        assertTrue(p.usedDigis.isEmpty());
    }

    @Test
    public void weatherWindIsNotCourse() {
        ParsedPacket p = parse("EA5YYY-13>APLG01:!3859.00N/00151.00W_225/004g005t077r000p000h50b09900");
        assertNotNull(p);
        assertTrue(p.hasPosition);
        assertEquals("_", p.symbolCode);
        assertNull(p.course);        // 225 es la dirección del viento, no el rumbo de la estación
        assertNull(p.speedKnots);
    }

    /** Posición en crudo NMEA dentro del campo de información (formato que admite el estándar). */
    @Test
    public void rawNmeaInsideTheInformationField() {
        ParsedPacket rmc = parse("EA5GXB-7>APLRT1:$GPRMC,123519,A,3859.0000,N,00151.0000,W,022.4,084.4,230394,003.1,W*78");
        assertNotNull(rmc);
        assertTrue(rmc.hasPosition);
        assertEquals(38.9833, rmc.lat, 1e-4);
        assertEquals(22.4, rmc.speedKnots, 1e-6);
        assertEquals(84.4, rmc.course, 1e-6);

        ParsedPacket gga = parse("EA5GXB-7>APLRT1:$GPGGA,123519,3859.0000,N,00151.0000,W,1,08,0.9,545.4,M,46.9,M,,*55");
        assertNotNull(gga);
        assertTrue(gga.hasPosition);
        assertEquals(545.4, gga.altitudeMeters, 1e-6);

        ParsedPacket gll = parse("EA5GXB-7>APLRT1:$GPGLL,3859.0000,N,00151.0000,W,123519,A*37");
        assertNotNull(gll);
        assertTrue(gll.hasPosition);
        assertEquals(-1.85, gll.lon, 1e-4);
    }

    /** Una sentencia con el checksum equivocado es ruido, no una posición. */
    @Test
    public void nmeaWithBadChecksumIsNotAPosition() {
        ParsedPacket p = parse("EA5GXB-7>APLRT1:$GPRMC,123519,A,3859.0000,N,00151.0000,W,022.4,084.4,230394,003.1,W*6A");
        assertTrue(p == null || !p.hasPosition);
    }

    // ------------------------------------------------------------------
    // Flujo de bytes del enlace (BLE troceado, terminadores, basura)
    // ------------------------------------------------------------------

    private static List<ParsedPacket> stream(String... chunks) {
        AprsStreamDecoder decoder = new AprsStreamDecoder();
        List<ParsedPacket> out = new ArrayList<>();
        for (String c : chunks) {
            byte[] b = c.getBytes(StandardCharsets.ISO_8859_1);
            decoder.feed(b, b.length, 1000L, out);
        }
        return out;
    }

    @Test
    public void splitWritesAreReassembled() {
        List<ParsedPacket> out = stream("EA5GXB-7>APLRT1,WIDE", "1-1:!3859.00N/001", "51.00W>Troceada\r\n");
        assertEquals(1, out.size());
        assertEquals("Troceada", out.get(0).comment);
    }

    @Test
    public void acceptsCrOnlyAndLfOnlyTerminators() {
        assertEquals(1, stream("EA5GXB-7>APLRT1:!3859.00N/00151.00W>Solo CR\r").size());
        assertEquals(1, stream("EA5GXB-7>APLRT1:!3859.00N/00151.00W>Solo LF\n").size());
    }

    @Test
    public void twoFramesInOneWrite() {
        List<ParsedPacket> out = stream("EA5GXB-7>APLRT1:!3859.00N/00151.00W>Una\r\n"
                + "EA5GXB-8>APLRT1:!3900.00N/00200.00W>Dos\r\n");
        assertEquals(2, out.size());
        assertEquals("EA5GXB-7", out.get(0).source);
        assertEquals("EA5GXB-8", out.get(1).source);
    }

    /** Ruido en la radio antes de la trama: no debe llevarse por delante el paquete entero. */
    @Test
    public void binaryJunkBeforeFrameIsDropped() {
        List<ParsedPacket> out = stream("\u00FF\u00FE\u00FD\u0001\u0002",
                "EA5GXB-7>APLRT1:!3859.00N/00151.00W>Tras basura\r\n");
        assertEquals(1, out.size());
        assertEquals("Tras basura", out.get(0).comment);
    }

    @Test
    public void hugeLineDoesNotBlockTheNextFrame() {
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 1500; i++) huge.append('A');
        List<ParsedPacket> out = stream(huge.toString(),
                "\r\nEA5GXB-7>APLRT1:!3859.00N/00151.00W>Tras linea gigante\r\n");
        assertEquals(1, out.size());
        assertEquals("Tras linea gigante", out.get(0).comment);
    }
}
