package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import es.aprsnavigator.app.model.ParsedPacket;

/** Tramas de mensaje que la app construye para los trackers sin mensajería propia. */
public class MessageFrameTest {

    @Test
    public void addresseeIsAlwaysNineCharacters() {
        assertEquals("EA5XXX-10", MessageFrame.addressee("EA5XXX-10"));
        assertEquals("EA5XXX   ", MessageFrame.addressee("EA5XXX"));
        assertEquals(9, MessageFrame.addressee("AB1C").length());
    }

    @Test
    public void buildsAFrameTheParserUnderstands() {
        String frame = MessageFrame.build("EA5XXX-7", "ea5yyy-10", "Hola desde el coche", "12");
        assertNotNull(frame);
        ParsedPacket p = AprsParser.parseLine(frame, 1000L);
        assertNotNull(p);
        assertEquals(ParsedPacket.Type.MESSAGE, p.type);
        assertEquals("EA5XXX-7", p.source);
        assertEquals("EA5YYY-10", p.addressee);
        assertEquals("Hola desde el coche", p.messageText);
        assertEquals("12", MessageRules.cleanId(p.messageId));
    }

    @Test
    public void ackIsReadBackAsAnAck() {
        String frame = MessageFrame.buildAck("EA5XXX-7", "EA5YYY-10", "12");
        assertNotNull(frame);
        ParsedPacket p = AprsParser.parseLine(frame, 1000L);
        assertNotNull(p);
        assertEquals(ParsedPacket.Type.MESSAGE, p.type);
        assertEquals("12", MessageRules.ackedId(p.messageText));
    }

    @Test
    public void textIsTrimmedAndCleaned() {
        String frame = MessageFrame.build("EA5XXX", "EA5YYY",
                "Linea\ncon salto y {llave} y | y ~", "1");
        assertNotNull(frame);
        assertTrue(frame.endsWith("{1"));
        assertEquals(-1, frame.indexOf('\n'));
        assertEquals(-1, frame.indexOf('|'));
        assertEquals(-1, frame.indexOf('~'));
    }

    @Test
    public void longTextIsCutToTheAprsLimit() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 120; i++) sb.append('x');
        String frame = MessageFrame.build("EA5XXX", "EA5YYY", sb.toString(), "9");
        assertNotNull(frame);
        ParsedPacket p = AprsParser.parseLine(frame, 1000L);
        assertNotNull(p);
        assertEquals(MessageRules.MAX_TEXT, p.messageText.length());
    }

    @Test
    public void refusesIncompleteFrames() {
        assertNull(MessageFrame.build("", "EA5YYY", "hola", "1"));
        assertNull(MessageFrame.build("EA5XXX", "", "hola", "1"));
        assertNull(MessageFrame.buildAck("EA5XXX", "EA5YYY", ""));
    }
}
