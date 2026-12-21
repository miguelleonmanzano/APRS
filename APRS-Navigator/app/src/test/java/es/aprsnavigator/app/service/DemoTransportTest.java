package es.aprsnavigator.app.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import es.aprsnavigator.app.aprs.AprsParser;
import es.aprsnavigator.app.model.ParsedPacket;

public class DemoTransportTest {

    @Test
    public void encodesAlbacetePositionThatParserUnderstands() {
        String body = DemoTransport.encodePosition(38.9945, -1.8585, "/", "#");
        assertEquals(19, body.length());
        ParsedPacket p = AprsParser.parseTnc2("EA5DEMO-10>APLRT1:!" + body + " Digipeater DEMO", 1000L, 0);
        assertNotNull(p);
        assertTrue(p.hasPosition);
        assertEquals(38.9945, p.lat, 0.0002);
        assertEquals(-1.8585, p.lon, 0.0002);
        assertEquals("#", p.symbolCode);
        assertEquals("Digipeater DEMO", p.comment);
    }

    @Test
    public void encodesSouthernAndEasternHemispheres() {
        String body = DemoTransport.encodePosition(-33.8688, 151.2093, "/", ">");
        ParsedPacket p = AprsParser.parseTnc2("VK2DEMO-1>APLRT1:! " + body, 1000L, 0);
        // El prefijo "! " deja un espacio inicial que el parser no espera; se usa la forma correcta.
        ParsedPacket ok = AprsParser.parseTnc2("VK2DEMO-1>APLRT1:!" + body, 1000L, 0);
        assertNotNull(ok);
        assertTrue(ok.hasPosition);
        assertEquals(-33.8688, ok.lat, 0.0002);
        assertEquals(151.2093, ok.lon, 0.0002);
    }
}
