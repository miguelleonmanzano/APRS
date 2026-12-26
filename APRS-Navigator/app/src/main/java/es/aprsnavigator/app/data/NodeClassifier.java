package es.aprsnavigator.app.data;

import java.util.Locale;

import es.aprsnavigator.app.model.NodeRole;
import es.aprsnavigator.app.model.ParsedPacket;

/**
 * Heurística de clasificación de nodos APRS.
 *
 * El criterio más fiable es el símbolo: «#» es un digipeater y «&amp;» una pasarela (iGate),
 * en cualquier tabla. En LoRa APRS esos símbolos llegan casi siempre con un overlay (una
 * letra o un dígito en el sitio de la tabla, como «L&amp;» o «1#»), así que la tabla no se
 * puede exigir. Después se mira el identificador de equipo del destino (APLRG1, APLRT1…),
 * el comentario, el movimiento real y por último el SSID.
 */
public final class NodeClassifier {
    /** Símbolos de estación en movimiento: coche, moto, camión, barco, avión, globo, a pie… */
    private static final String MOBILE_SYMBOLS = ">[<bFkvjuUsSgYO^*RX'";
    /**
     * Símbolos con los que una estación se declara fija: casa, antena, yagi y cuadrícula. Mandan
     * sobre cualquier suposición anterior, porque es el propio equipo quien lo dice.
     */
    private static final String FIXED_SYMBOLS = "-ryq";

    private NodeClassifier() {
    }

    public static NodeRole classifyPosition(ParsedPacket packet, NodeRole previous, boolean moved) {
        String symbol = packet.symbolCode == null ? "" : packet.symbolCode;
        String comment = packet.comment == null ? "" : packet.comment.toLowerCase(Locale.ROOT);
        char code = symbol.isEmpty() ? 0 : symbol.charAt(0);

        // 1) Símbolo, que es lo que el propio equipo declara ser.
        if (code == '_') return NodeRole.WEATHER;
        if (code == '&' || code == 'I') return NodeRole.IGATE;   // pasarela / TCP-IP
        if (code == '#') return NodeRole.DIGI;                   // digipeater (L#, 1#, S#…)

        // 2) Comentario, con el que muchas pasarelas y digipeaters se presentan.
        if (comment.contains("igate") || comment.contains("i-gate") || comment.contains("rx-only")) {
            return NodeRole.IGATE;
        }
        if (comment.contains("digipeater") || comment.contains("digi ") || comment.equals("digi")) {
            return NodeRole.DIGI;
        }

        // 3) Movimiento real comprobado por la app.
        if (moved) return NodeRole.TRACKER;

        // 4) Lo que dice el símbolo sobre si la estación se mueve o está quieta. Va por delante
        // del identificador de equipo: un tracker LoRa aparcado en casa baliza con el símbolo de
        // casa y es, para quien mira el mapa, una estación fija.
        if (MOBILE_SYMBOLS.indexOf(code) >= 0) {
            return NodeRole.TRACKER;
        }
        if (FIXED_SYMBOLS.indexOf(code) >= 0) {
            // Solo un papel de infraestructura ya conocido manda sobre «me declaro fijo».
            return previous == NodeRole.DIGI || previous == NodeRole.IGATE ? previous : NodeRole.STATION;
        }

        // 5) Identificador del equipo, que en LoRa APRS distingue tracker de iGate.
        NodeRole byTool = fromToolId(packet.destination);
        if (byTool != null) return byTool;

        if (previous != null && previous != NodeRole.UNKNOWN && previous != NodeRole.STATION) {
            return previous;
        }

        // 6) Último recurso: el SSID.
        int ssid = ssidOf(packet.source);
        if (ssid >= 10) return NodeRole.DIGI;
        if (ssid >= 1) return NodeRole.TRACKER;
        return NodeRole.STATION;
    }

    /**
     * Pista según el identificador de equipo que los firmwares LoRa APRS ponen como destino:
     * APLRG1/APLG01 en los iGate y APLRT1/APLT00 en los trackers. Devuelve null si no dice nada.
     */
    static NodeRole fromToolId(String destination) {
        if (destination == null || destination.length() < 4) return null;
        String d = destination.toUpperCase(Locale.ROOT);
        if (d.startsWith("APLRG") || d.startsWith("APLG")) return NodeRole.IGATE;
        if (d.startsWith("APLRT") || d.startsWith("APLT")) return NodeRole.TRACKER;
        if (d.startsWith("APLRD") || d.startsWith("APLD")) return NodeRole.DIGI;
        return null;
    }

    /** SSID del indicativo (0 si no lleva, o si no es un SSID válido de 0 a 15). */
    public static int ssidOf(String callsign) {
        if (callsign == null) return 0;
        int dash = callsign.lastIndexOf('-');
        if (dash < 0 || dash == callsign.length() - 1) return 0;
        try {
            int ssid = Integer.parseInt(callsign.substring(dash + 1));
            return ssid >= 0 && ssid <= 15 ? ssid : 0;
        } catch (NumberFormatException ex) {
            return 0;
        }
    }
}
