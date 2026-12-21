package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import es.aprsnavigator.app.model.ParsedPacket;

public class OwnStationInferenceTest {
    private static final long T0 = 1_700_000_000_000L;

    private static ParsedPacket pos(String source, String info, String... usedDigis) {
        ParsedPacket p = new ParsedPacket();
        p.source = source;
        p.info = info;
        p.hasPosition = true;
        p.type = ParsedPacket.Type.POSITION;
        for (String digi : usedDigis) p.usedDigis.add(digi);
        return p;
    }

    @Test
    public void deducesTheStationHeardDirectAndThenRepeated() {
        OwnStationInference inference = new OwnStationInference();
        String beacon = "=/:hUvN#75>LiB";
        // Primer ciclo: baliza directa y su eco 30 s despues.
        inference.feed(pos("EA5KGJ-5", beacon), T0);
        inference.feed(pos("EA5KGJ-5", beacon, "EA5KGJ-17"), T0 + 30_000L);
        assertNull("Un solo ciclo aun no es evidencia", inference.best());
        // Segundo ciclo: ya se puede deducir.
        inference.feed(pos("EA5KGJ-5", "=/:hUvN#76>LiB"), T0 + 600_000L);
        inference.feed(pos("EA5KGJ-5", "=/:hUvN#76>LiB", "EA5KGJ-17"), T0 + 630_000L);
        assertEquals("EA5KGJ-5", inference.best());
        assertEquals(2, inference.matchesFor("EA5KGJ-5"));
    }

    @Test
    public void stationsOnlyHeardOrOnlyRepeatedAreNotCandidates() {
        OwnStationInference inference = new OwnStationInference();
        for (int i = 0; i < 6; i++) {
            inference.feed(pos("EA5HIR-10", "!L:vecina", "EA5KGJ-17"), T0 + i * 60_000L);      // siempre repetida
            inference.feed(pos("EB5RCA-15", "!L:lejana"), T0 + i * 60_000L);                     // siempre directa
        }
        assertNull(inference.best());
    }

    @Test
    public void echoMustMatchTheSameInformationAndWindow() {
        OwnStationInference a = new OwnStationInference();
        a.feed(pos("EA5KGJ-5", "!L:una"), T0);
        a.feed(pos("EA5KGJ-5", "!L:otra", "EA5KGJ-17"), T0 + 20_000L);
        a.feed(pos("EA5KGJ-5", "!L:tres"), T0 + 40_000L);
        a.feed(pos("EA5KGJ-5", "!L:cuatro", "EA5KGJ-17"), T0 + 60_000L);
        assertNull("Ecos de otra trama no cuentan", a.best());

        OwnStationInference b = new OwnStationInference();
        b.feed(pos("EA5KGJ-5", "!L:igual"), T0);
        b.feed(pos("EA5KGJ-5", "!L:igual", "EA5KGJ-17"),
                T0 + OwnStationInference.ECHO_WINDOW_MS + 60_000L);
        b.feed(pos("EA5KGJ-5", "!L:igual2"), T0 + 2 * OwnStationInference.ECHO_WINDOW_MS);
        b.feed(pos("EA5KGJ-5", "!L:igual2", "EA5KGJ-17"),
                T0 + 3 * OwnStationInference.ECHO_WINDOW_MS);
        assertNull("Fuera de la ventana no es un eco propio", b.best());
    }

    @Test
    public void picksTheStationWithMoreEvidence() {
        OwnStationInference inference = new OwnStationInference();
        for (int i = 0; i < 3; i++) {
            long base = T0 + i * 600_000L;
            inference.feed(pos("EA5VECINA", "!L:v" + i), base);
            inference.feed(pos("EA5VECINA", "!L:v" + i, "EA5KGJ-17"), base + 25_000L);
            inference.feed(pos("EA5MIO", "!L:m" + i), base + 5_000L);
            inference.feed(pos("EA5MIO", "!L:m" + i, "EA5HKR-10"), base + 40_000L);
            inference.feed(pos("EA5MIO", "!L:m" + i, "EA5KGJ-17"), base + 55_000L);
        }
        assertEquals("EA5MIO", inference.best());
    }

    @Test
    public void ignoresNonPositionPacketsAndResets() {
        OwnStationInference inference = new OwnStationInference();
        ParsedPacket message = new ParsedPacket();
        message.source = "EA5KGJ-5";
        message.info = ":EA5HIR-10:hola";
        message.type = ParsedPacket.Type.MESSAGE;
        inference.feed(message, T0);
        inference.feed(pos("EA5KGJ-5", "!L:x", "EA5KGJ-17"), T0 + 10_000L);
        assertNull(inference.best());

        inference.feed(pos("EA5KGJ-5", "!L:x"), T0);
        inference.feed(pos("EA5KGJ-5", "!L:x", "EA5KGJ-17"), T0 + 10_000L);
        inference.feed(pos("EA5KGJ-5", "!L:y"), T0 + 20_000L);
        inference.feed(pos("EA5KGJ-5", "!L:y", "EA5KGJ-17"), T0 + 30_000L);
        assertEquals("EA5KGJ-5", inference.best());
        inference.reset();
        assertNull(inference.best());
    }
}
