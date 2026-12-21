package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import es.aprsnavigator.app.model.ParsedPacket;
import es.aprsnavigator.app.model.TrackerGpsStatus;

public class ChirptennaEventParserTest {

    @Test
    public void parsesRealRxEventFromChirptennaTracker() {
        // Evento real capturado por el canal NUS de un Chirptenna APRS-43E4 (fw 0.1.1b4).
        String json = "{\"evt\":\"rx\",\"pkt\":\"EA5GXB-10>APLRG1,EA5KGJ-17*:=L:m3WMwK2a !GLoRa APRS\",\"rssi\":-53,\"snr\":4.75}";
        assertEquals("rx", ChirptennaEventParser.eventName(json));
        ParsedPacket p = ChirptennaEventParser.parseRxEvent(json, 1000L);
        assertNotNull(p);
        assertEquals("EA5GXB-10", p.source);
        assertTrue(p.hasPosition);
        assertEquals(38.886863, p.lat, 1e-4);
        assertEquals(-2.153757, p.lon, 1e-4);
        assertEquals("LoRa APRS", p.comment);
        assertFalse("Una trama rx no es una transmisión propia", p.transmittedByTracker);
    }

    @Test
    public void parsesTxEventWithOwnBeacon() {
        // El firmware anuncia también sus propias transmisiones (baliza cada 15 min).
        String json = "{\"evt\":\"tx\",\"kind\":\"beacon\",\"pkt\":\"EA5KGJ-7>APLRG1,WIDE1-1:!3859.66N/00151.52W>Baliza propia\"}";
        assertEquals("tx", ChirptennaEventParser.eventName(json));
        assertNull(ChirptennaEventParser.parseRxEvent(json, 1000L));
        ParsedPacket p = ChirptennaEventParser.parseTxEvent(json, 1000L);
        assertNotNull(p);
        assertEquals("EA5KGJ-7", p.source);
        assertTrue(p.hasPosition);
        assertEquals("Baliza propia", p.comment);
        assertTrue("Una trama tx debe marcarse como transmitida por el tracker", p.transmittedByTracker);
        assertEquals("beacon", p.trackerTxKind);
        assertFalse(p.positionQueryMessage);
    }

    @Test
    public void parsesTxPositionQueryMessage() {
        String json = "{\"evt\":\"tx\",\"kind\":\"msg\",\"pkt\":\"EA5KGJ-7>APLRG1,WIDE1-1::EA5HIR-10:?APRSP{7\"}";
        ParsedPacket p = ChirptennaEventParser.parseTxEvent(json, 1000L);
        assertNotNull(p);
        assertEquals("EA5KGJ-7", p.source);
        assertEquals(ParsedPacket.Type.MESSAGE, p.type);
        assertEquals("?APRSP", p.messageText);
        assertEquals("EA5HIR-10", p.addressee);
        assertEquals("msg", p.trackerTxKind);
        assertTrue(p.positionQueryMessage);
        assertTrue(p.transmittedByTracker);
        assertFalse(p.hasPosition);
    }

    @Test
    public void ownCallsignOnlyComesFromFramesTheTrackerOriginates() {
        ParsedPacket beacon = ChirptennaEventParser.parseTxEvent(
                "{\"evt\":\"tx\",\"kind\":\"beacon\",\"pkt\":\"EA5KGJ-7>APZCHT,WIDE1-1:!3859.66N/00151.52W>Chirptenna APRS\"}", 1000L);
        assertNotNull(beacon);
        assertTrue("Una baliza propia sí define el indicativo", ChirptennaEventParser.isOwnTransmission(beacon));

        // Repetición de digipeater: el firmware la anuncia como tx, pero es tráfico de otro.
        ParsedPacket repeated = ChirptennaEventParser.parseTxEvent(
                "{\"evt\":\"tx\",\"kind\":\"digi\",\"pkt\":\"EA5GXB-10>APLRG1,EA5KGJ-7*:!J:h5LN#61a !GLoRa APRS\"}", 1000L);
        assertNotNull(repeated);
        assertFalse("Un digi repetido no puede imponer el indicativo propio",
                ChirptennaEventParser.isOwnTransmission(repeated));

        // Sin kind=digi pero con la ruta ya usada: tampoco es una trama originada aquí.
        ParsedPacket usedPath = ChirptennaEventParser.parseTxEvent(
                "{\"evt\":\"tx\",\"pkt\":\"EA5KGJ-17>APLRG1,EA5KGJ-7*:!J:h5LN#61a !GLoRa APRS\"}", 1000L);
        assertNotNull(usedPath);
        assertFalse(ChirptennaEventParser.isOwnTransmission(usedPath));

        // Lo recibido por radio nunca es transmisión propia.
        ParsedPacket rx = ChirptennaEventParser.parseRxEvent(
                "{\"evt\":\"rx\",\"pkt\":\"EA5HIR-10>APLRG1,WIDE1-1:!3859.83N/00151.51W>LoRa APRS\"}", 1000L);
        assertNotNull(rx);
        assertFalse(ChirptennaEventParser.isOwnTransmission(rx));
        assertFalse(ChirptennaEventParser.isOwnTransmission(null));
    }

    @Test
    public void parsesStatusGpsFromChirptenna() {
        String fixed = "{\"evt\":\"status\",\"mode\":\"tracker\",\"tx\":true,\"call\":\"EA5KGJ-5\","
                + "\"gps\":{\"on\":true,\"present\":true,\"fix\":true,\"sats\":9,\"lat\":38.99,\"lon\":-1.85},"
                + "\"battery\":{\"v\":4.1,\"pct\":92,\"low\":false},\"counters\":{\"rx\":10,\"tx\":4,\"gpsSkipped\":0}}";
        TrackerGpsStatus gps = ChirptennaEventParser.parseStatusGps(fixed);
        assertNotNull(gps);
        assertTrue(gps.present);
        assertTrue(gps.fix);
        assertEquals(9, gps.sats);

        String searching = "{\"evt\":\"status\",\"call\":\"EA5KGJ-5\","
                + "\"gps\":{\"on\":true,\"present\":true,\"fix\":false,\"sats\":4}}";
        TrackerGpsStatus wait = ChirptennaEventParser.parseStatusGps(searching);
        assertNotNull(wait);
        assertTrue(wait.present);
        assertFalse(wait.fix);
        assertEquals(4, wait.sats);

        String noModule = "{\"evt\":\"status\",\"call\":\"EA5KGJ-5\","
                + "\"gps\":{\"on\":false,\"present\":false,\"fix\":false,\"sats\":0}}";
        TrackerGpsStatus absent = ChirptennaEventParser.parseStatusGps(noModule);
        assertNotNull(absent);
        assertFalse(absent.present);
        assertFalse(absent.fix);
        assertEquals(0, absent.sats);

        String noSatsField = "{\"evt\":\"status\",\"gps\":{\"present\":true,\"fix\":true}}";
        TrackerGpsStatus unknown = ChirptennaEventParser.parseStatusGps(noSatsField);
        assertNotNull(unknown);
        assertTrue(unknown.fix);
        assertEquals(-1, unknown.sats);
    }

    @Test
    public void ignoresStatusWithoutGpsOrOtherEvents() {
        assertNull(ChirptennaEventParser.parseStatusGps("{\"evt\":\"status\",\"call\":\"EA5KGJ-5\"}"));
        assertNull(ChirptennaEventParser.parseStatusGps("{\"evt\":\"tx\",\"gps\":{\"fix\":true,\"sats\":8}}"));
        assertNull(ChirptennaEventParser.parseStatusGps("{\"evt\":\"status\",\"gps\":\"roto\"}"));
        assertNull(ChirptennaEventParser.parseStatusGps("no es json"));
        assertNull(ChirptennaEventParser.parseStatusGps(null));
    }

    @Test
    public void recoversGpsFromTruncatedStatus() {
        String cut = "{\"evt\":\"status\",\"call\":\"EA5KGJ-7\",\"gps\":{\"on\":true,"
                + "\"present\":true,\"fix\":true,\"sats\":6},\"battery\":{\"v\":3.64,\"p";
        TrackerGpsStatus gps = ChirptennaEventParser.parseStatusGps(
                ChirptennaEventParser.repairStatus(cut));
        assertNotNull(gps);
        assertTrue(gps.fix);
        assertEquals(6, gps.sats);
        assertNull(ChirptennaEventParser.repairStatus(cut.substring(0, cut.indexOf("sats"))));
        assertNull(ChirptennaEventParser.repairStatus("{\"evt\":\"rx\",\"pkt\":\"x"));
    }

    @Test
    public void parsesEventWithEscapedCharacters() {
        String json = "{\"evt\":\"rx\",\"pkt\":\"EA5TST-1>APLRT1:!3859.66N/00151.52W>Hola \\\"equipo\\\"\"}";
        ParsedPacket p = ChirptennaEventParser.parseRxEvent(json, 1000L);
        assertNotNull(p);
        assertEquals("EA5TST-1", p.source);
        assertEquals("Hola \"equipo\"", p.comment);
    }

    @Test
    public void ignoresNonRxEventsAndInvalidJson() {
        assertNull(ChirptennaEventParser.parseRxEvent("{\"evt\":\"status\",\"call\":\"EA5KGJ-7\"}", 1000L));
        assertNull(ChirptennaEventParser.parseRxEvent("{\"evt\":\"rx\",\"pkt\":\"\"}", 1000L));
        assertNull(ChirptennaEventParser.parseRxEvent("no es json", 1000L));
        assertNull(ChirptennaEventParser.parseRxEvent("{\"evt\":\"rx\",\"pkt\":\"basura\"}", 1000L));
        assertEquals("hello", ChirptennaEventParser.eventName("{\"evt\":\"hello\",\"fw\":\"chirptenna-aprs\"}"));
        assertEquals("", ChirptennaEventParser.eventName("{roto"));
    }
}
