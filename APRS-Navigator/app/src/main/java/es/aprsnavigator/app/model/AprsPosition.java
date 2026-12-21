package es.aprsnavigator.app.model;

/** Punto del historial de posiciones de un nodo. */
public class AprsPosition {
    public long id;
    public String callsign = "";
    public long ts;
    public double lat;
    public double lon;
    public Double speedKnots;
    public Double course;
    public Double altitudeMeters;

    public AprsPosition() {
    }

    public AprsPosition(String callsign, long ts, double lat, double lon) {
        this.callsign = callsign;
        this.ts = ts;
        this.lat = lat;
        this.lon = lon;
    }
}
