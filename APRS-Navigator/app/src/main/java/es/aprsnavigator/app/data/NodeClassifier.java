package es.aprsnavigator.app.data;

import java.util.Locale;

import es.aprsnavigator.app.model.NodeRole;
import es.aprsnavigator.app.model.ParsedPacket;

/**
 * Heurística de clasificación de nodos APRS.
 * En LoRa APRS los trackers suelen usar SSID 1-9 y los digis/iGates SSID 10 o superior;
 * además se tiene en cuenta el movimiento real y el símbolo/comentario.
 */
public final class NodeClassifier {
    private static final String MOBILE_SYMBOLS = ">[<bFkrv";

    private NodeClassifier() {
    }

    public static NodeRole classifyPosition(ParsedPacket packet, NodeRole previous, boolean moved) {
        String symbol = packet.symbolCode == null ? "" : packet.symbolCode;
        String comment = packet.comment == null ? "" : packet.comment.toLowerCase(Locale.ROOT);

        if ("_".equals(symbol)) return NodeRole.WEATHER;
        if (comment.contains("igate") || comment.contains("i-gate") || comment.contains("rx-only")) {
            return NodeRole.IGATE;
        }
        if (moved) return NodeRole.TRACKER;
        if (comment.contains("digipeater") || comment.contains("digi ") || comment.equals("digi")) {
            return NodeRole.DIGI;
        }
        if (previous != null && previous != NodeRole.UNKNOWN && previous != NodeRole.STATION) {
            return previous;
        }

        int ssid = ssidOf(packet.source);
        if (ssid >= 10) return NodeRole.DIGI;
        if (ssid >= 1) return NodeRole.TRACKER;
        if (!symbol.isEmpty() && MOBILE_SYMBOLS.indexOf(symbol.charAt(0)) >= 0) {
            return NodeRole.TRACKER;
        }
        return NodeRole.STATION;
    }

    public static int ssidOf(String callsign) {
        if (callsign == null) return 0;
        int dash = callsign.lastIndexOf('-');
        if (dash < 0 || dash == callsign.length() - 1) return 0;
        try {
            return Integer.parseInt(callsign.substring(dash + 1));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }
}
