package es.aprsnavigator.app.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Una trama del registro de tráfico, tal y como pasó por la radio: si salió de nuestro equipo
 * o la recibió, por qué digipeaters fue y con qué señal llegó.
 */
public class PacketLog {
    /** Momento en que la app la vio. */
    public long ts;
    /** true si la transmitió nuestro equipo; false si la recibió. */
    public boolean tx;
    public String source = "";
    public String destination = "";
    /** Ruta declarada en la trama (WIDE1-1, el indicativo de cada digi…). */
    public final List<String> path = new ArrayList<>();
    /** Saltos de la ruta que realmente repitieron la trama (los marcados con «*»). */
    public final List<String> usedDigis = new ArrayList<>();
    /** Cuerpo de la trama, sin cabecera. */
    public String info = "";
    public String raw = "";
    public String type = "";
    /** Clase de transmisión que informa el tracker: beacon, msg, ack, digi… */
    public String txKind = "";
    public double rssiDbm = Double.NaN;
    public double snrDb = Double.NaN;
    public boolean hasPosition;
    public double lat;
    public double lon;

    public boolean hasSignal() {
        return !Double.isNaN(rssiDbm) || !Double.isNaN(snrDb);
    }

    /** true si no se sabe por dónde fue: ni ruta guardada ni trama cruda que mirar. */
    public boolean routeUnknown() {
        return path.isEmpty() && usedDigis.isEmpty() && (raw == null || raw.indexOf('>') < 0);
    }

    /**
     * Rellena destino y ruta leyendo la cabecera TNC2 de la trama cruda
     * («EA1XYZ-10&gt;APLRG1,EA1ABC-11*:…»). Hace falta para las tramas guardadas por versiones
     * anteriores, que no tenían esas columnas, y como red de seguridad para las nuevas.
     */
    public void fillRouteFromRaw() {
        if (raw == null || raw.isEmpty()) return;
        int colon = raw.indexOf(':');
        // Sin cuerpo guardado se usa lo que va tras la cabecera: la cabecera ya se enseña aparte.
        if (info.isEmpty() && colon >= 0 && colon + 1 < raw.length()) {
            info = raw.substring(colon + 1).trim();
        }
        if (!destination.isEmpty() && (!path.isEmpty() || !usedDigis.isEmpty())) return;
        String header = colon > 0 ? raw.substring(0, colon) : raw;
        int gt = header.indexOf('>');
        if (gt <= 0) return;
        if (source.isEmpty()) source = header.substring(0, gt).trim();
        String[] parts = header.substring(gt + 1).split(",");
        if (destination.isEmpty() && parts.length > 0) destination = parts[0].trim();
        if (!path.isEmpty() || !usedDigis.isEmpty()) return;
        for (int i = 1; i < parts.length; i++) {
            String hop = parts[i].trim();
            if (hop.isEmpty()) continue;
            boolean used = hop.endsWith("*");
            if (used) hop = hop.substring(0, hop.length() - 1).trim();
            if (hop.isEmpty()) continue;
            path.add(hop);
            if (used) usedDigis.add(hop);
        }
    }
}
