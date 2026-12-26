package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import es.aprsnavigator.app.model.ParsedPacket;
import es.aprsnavigator.app.model.TrackerGpsStatus;

public class NmeaGpsParserTest {

    @Test
    public void ggaGivesSatellitesAndFix() {
        NmeaGpsParser parser = new NmeaGpsParser();
        TrackerGpsStatus searching = parser.feed("$GPGGA,120000.00,,,,,0,03,,,M,,M,,", 1000L);
        assertEquals(3, searching.sats);
        assertFalse(searching.fix);
        TrackerGpsStatus fixed = parser.feed(
                "$GPGGA,120001.00,3859.00,N,00151.00,W,1,07,1.0,700,M,,M,,", 2000L);
        assertEquals(7, fixed.sats);
        assertTrue(fixed.fix);
    }

    @Test
    public void ggaGivesPositionInDecimalDegrees() {
        NmeaGpsParser parser = new NmeaGpsParser();
        TrackerGpsStatus fixed = parser.feed(
                "$GPGGA,120001.00,3930.00,N,00115.00,W,1,07,1.0,700,M,,M,,", 2000L);
        assertTrue(fixed.hasPosition());
        assertEquals(39.5, fixed.lat, 1e-9);
        assertEquals(-1.25, fixed.lon, 1e-9);
    }

    @Test
    public void noPositionWithoutFix() {
        NmeaGpsParser parser = new NmeaGpsParser();
        TrackerGpsStatus searching = parser.feed("$GPGGA,120000.00,,,,,0,03,,,M,,M,,", 1000L);
        assertFalse(searching.hasPosition());
    }

    /**
     * Los receptores de estos trackers son multiconstelación y envían una GSA por constelación;
     * las vacías llegan con modo 1. Antes, una GSA vacía detrás de una buena anulaba la fijación.
     */
    @Test
    public void emptyConstellationDoesNotCancelTheFix() {
        NmeaGpsParser parser = new NmeaGpsParser();
        parser.feed("$GPGSA,A,3,01,02,03,04,05,,,,,,,,2.1,1.1,1.8", 1000L);
        TrackerGpsStatus afterEmpty = parser.feed("$GLGSA,A,1,,,,,,,,,,,,,99.9,99.9,99.9", 2000L);
        assertTrue(afterEmpty == null || afterEmpty.fix);
        TrackerGpsStatus gga = parser.feed(
                "$GPGGA,120001.00,3859.00,N,00151.00,W,1,07,1.0,700,M,,M,,", 60_000L);
        assertTrue(gga.fix);
    }

    /** Los satélites en uso son los de todas las constelaciones juntas, no los de la última. */
    @Test
    public void satellitesFromEveryConstellationAreAddedUp() {
        NmeaGpsParser parser = new NmeaGpsParser();
        parser.feed("$GPGSA,A,3,01,02,03,04,,,,,,,,,2.1,1.1,1.8", 1000L);
        TrackerGpsStatus status = parser.feed("$GLGSA,A,3,65,66,67,,,,,,,,,,2.1,1.1,1.8", 60_000L);
        assertTrue(status.fix);
        assertEquals(7, status.sats);
    }

    @Test
    public void nmeaSplitInChunksBetweenKissFramesReachesTheListener() {
        List<String> lines = new ArrayList<>();
        AprsStreamDecoder decoder = new AprsStreamDecoder((line, now) -> lines.add(line));
        List<ParsedPacket> out = new ArrayList<>();
        byte[] frame = {(byte) 0xC0, 0x00, 0x01, (byte) 0xC0};
        String sentence = "$GPGGA,120000.00,,,,,0,03,,,M,,M,,\r\n";
        byte[] bytes = sentence.getBytes(StandardCharsets.US_ASCII);
        decoder.feed(frame, out, 0L);
        for (int i = 0; i < bytes.length; i += 20) {
            byte[] chunk = java.util.Arrays.copyOfRange(bytes, i, Math.min(bytes.length, i + 20));
            decoder.feed(chunk, out, 0L);
        }
        decoder.feed(frame, out, 0L);
        decoder.feed(bytes, out, 0L);
        assertEquals(2, lines.size());
        assertEquals(sentence.trim(), lines.get(1));
    }
}
