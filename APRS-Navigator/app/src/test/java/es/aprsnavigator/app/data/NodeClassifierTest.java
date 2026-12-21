package es.aprsnavigator.app.data;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import es.aprsnavigator.app.model.NodeRole;
import es.aprsnavigator.app.model.ParsedPacket;

public class NodeClassifierTest {

    private static ParsedPacket packet(String source, String symbol, String comment) {
        ParsedPacket p = new ParsedPacket();
        p.source = source;
        p.symbolCode = symbol;
        p.symbolTable = "/";
        p.comment = comment;
        p.hasPosition = true;
        return p;
    }

    @Test
    public void classifiesBySsidSymbolAndComment() {
        assertEquals(NodeRole.TRACKER, NodeClassifier.classifyPosition(packet("EA5ABC-7", ">", "En ruta"), null, false));
        assertEquals(NodeRole.DIGI, NodeClassifier.classifyPosition(packet("EA5ABC-10", "#", "Digipeater"), null, false));
        assertEquals(NodeRole.IGATE, NodeClassifier.classifyPosition(packet("EA5ABC", "&", "Rx-only iGate"), null, false));
        assertEquals(NodeRole.WEATHER, NodeClassifier.classifyPosition(packet("EA5WX", "_", "Meteo"), null, false));
        assertEquals(NodeRole.STATION, NodeClassifier.classifyPosition(packet("EA5FIX", "-", "Casa"), null, false));
        assertEquals(NodeRole.STATION, NodeClassifier.classifyPosition(packet("EA5FIX", "-", "Casa"), null, false));
    }

    @Test
    public void movementTurnsNodeIntoTracker() {
        assertEquals(NodeRole.TRACKER, NodeClassifier.classifyPosition(packet("EA5ABC", "-", "Casa"), NodeRole.STATION, true));
        assertEquals(NodeRole.TRACKER, NodeClassifier.classifyPosition(packet("EA5DIGI-10", "#", "Digi"), NodeRole.DIGI, true));
        assertEquals(NodeRole.DIGI, NodeClassifier.classifyPosition(packet("EA5DIGI-10", "#", "Digi"), NodeRole.DIGI, false));
    }

    @Test
    public void ssidExtraction() {
        assertEquals(10, NodeClassifier.ssidOf("EA5GXB-10"));
        assertEquals(0, NodeClassifier.ssidOf("EA5GXB"));
        assertEquals(0, NodeClassifier.ssidOf("EA5GXB-"));
    }
}
