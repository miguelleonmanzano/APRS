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
        assertEquals(NodeRole.DIGI, NodeClassifier.classifyPosition(packet("EA5DIGI-10", "#", "Digi"), NodeRole.DIGI, false));
    }

    /**
     * Un equipo que se declara digipeater con el símbolo «#» lo sigue siendo aunque su GPS
     * derive unos metros: antes, la deriva lo convertía en tracker para siempre.
     */
    @Test
    public void gpsDriftDoesNotTurnDigiIntoTracker() {
        assertEquals(NodeRole.DIGI, NodeClassifier.classifyPosition(packet("EA5DIGI-10", "#", "Digi"), NodeRole.DIGI, true));
        assertEquals(NodeRole.IGATE, NodeClassifier.classifyPosition(packet("EA5IGATE-10", "&", "iGate"), NodeRole.IGATE, true));
    }

    /**
     * Una estación con símbolo de casa es fija aunque una versión anterior de la app la hubiera
     * clasificado como móvil: lo que declara el equipo manda sobre lo que se supuso antes.
     */
    @Test
    public void houseSymbolMeansFixedStation() {
        assertEquals(NodeRole.STATION,
                NodeClassifier.classifyPosition(packet("EA5FIX", "-", "Estación fija"), NodeRole.TRACKER, false));
        // La antena («/r») tampoco es una estación en movimiento.
        assertEquals(NodeRole.STATION,
                NodeClassifier.classifyPosition(packet("EA5ANT-7", "r", "Antena"), NodeRole.TRACKER, false));
        // Pero un digipeater conocido sigue siendo digipeater aunque balice con casa.
        assertEquals(NodeRole.DIGI,
                NodeClassifier.classifyPosition(packet("EA5DIGI-10", "-", "Casa del digi"), NodeRole.DIGI, false));
    }

    /** Símbolos LoRa con overlay: la tabla es una letra o un dígito, no «/» ni «\». */
    @Test
    public void classifiesLoraOverlaySymbols() {
        assertEquals(NodeRole.IGATE, NodeClassifier.classifyPosition(overlay("EA5YYY-10", "L", "&", ""), null, false));
        assertEquals(NodeRole.DIGI, NodeClassifier.classifyPosition(overlay("CA2RXU-1", "L", "#", ""), null, false));
        assertEquals(NodeRole.DIGI, NodeClassifier.classifyPosition(overlay("EA5ZZZ-3", "1", "#", ""), null, false));
        assertEquals(NodeRole.IGATE, NodeClassifier.classifyPosition(overlay("OE5BPA-10", "L", "&", ""), null, false));
        // Globo, camión y barco son estaciones en movimiento.
        assertEquals(NodeRole.TRACKER, NodeClassifier.classifyPosition(overlay("EA5GXB", "/", "O", ""), null, false));
        assertEquals(NodeRole.TRACKER, NodeClassifier.classifyPosition(overlay("EA5GXB", "/", "u", ""), null, false));
    }

    /**
     * Con un símbolo que no dice si la estación se mueve o no, el identificador de equipo del
     * destino distingue tracker de iGate en LoRa APRS.
     */
    @Test
    public void classifiesByLoraToolId() {
        ParsedPacket igate = overlay("EA5YYY-5", "/", "", "");
        igate.destination = "APLRG1";
        assertEquals(NodeRole.IGATE, NodeClassifier.classifyPosition(igate, null, false));
        ParsedPacket tracker = overlay("EA5GXB-10", "/", "", "");
        tracker.destination = "APLRT1";
        assertEquals(NodeRole.TRACKER, NodeClassifier.classifyPosition(tracker, null, false));
        // Con un identificador que no dice nada y un símbolo que tampoco, manda el SSID.
        ParsedPacket unknown = overlay("EA5GXB-10", "/", "", "");
        unknown.destination = "APZCHT";
        assertEquals(NodeRole.DIGI, NodeClassifier.classifyPosition(unknown, null, false));
    }

    /**
     * Un tracker LoRa aparcado en casa baliza con destino APLRT1 y símbolo de casa: para quien
     * mira el mapa es una estación fija, y el símbolo manda sobre el firmware que construyó la
     * trama.
     */
    @Test
    public void houseSymbolBeatsTheToolId() {
        ParsedPacket parked = overlay("EA5GXB-10", "/", "-", "En casa");
        parked.destination = "APLRT1";
        assertEquals(NodeRole.STATION, NodeClassifier.classifyPosition(parked, null, false));
    }

    @Test
    public void ssidOutOfRangeIsIgnored() {
        assertEquals(0, NodeClassifier.ssidOf("EA5GXB-16"));
        assertEquals(0, NodeClassifier.ssidOf("EA5GXB-99"));
        assertEquals(15, NodeClassifier.ssidOf("EA5GXB-15"));
    }

    private static ParsedPacket overlay(String source, String table, String code, String comment) {
        ParsedPacket p = new ParsedPacket();
        p.source = source;
        p.symbolTable = table;
        p.symbolCode = code;
        p.comment = comment;
        p.hasPosition = true;
        return p;
    }

    @Test
    public void ssidExtraction() {
        assertEquals(10, NodeClassifier.ssidOf("EA5GXB-10"));
        assertEquals(0, NodeClassifier.ssidOf("EA5GXB"));
        assertEquals(0, NodeClassifier.ssidOf("EA5GXB-"));
    }
}
