package es.aprsnavigator.app.model;

/** Nodo APRS descubierto por la aplicación. */
public class AprsNode {
    public String callsign = "";
    public long firstSeen;
    public long lastSeen;
    public long lastPositionTime;
    public double lat;
    public double lon;
    public boolean hasPosition;
    public String symbolTable = "";
    public String symbolCode = "";
    public String comment = "";
    public Double speedKnots;
    public Double course;
    public Double altitudeMeters;
    public int packetCount;
    public NodeRole role = NodeRole.UNKNOWN;
    public String lastPath = "";
    public String origin = "live";

    public boolean isDemo() {
        return "demo".equals(origin);
    }

    public boolean isPositioned() {
        return hasPosition && !(Math.abs(lat) < 0.0001 && Math.abs(lon) < 0.0001);
    }
}
