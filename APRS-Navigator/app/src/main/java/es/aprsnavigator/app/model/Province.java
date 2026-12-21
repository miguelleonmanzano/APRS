package es.aprsnavigator.app.model;

/** Provincia española con su rectángulo envolvente. */
public class Province {
    public final String name;
    public final double minLat;
    public final double minLon;
    public final double maxLat;
    public final double maxLon;

    public Province(String name, double minLat, double minLon, double maxLat, double maxLon) {
        this.name = name;
        this.minLat = minLat;
        this.minLon = minLon;
        this.maxLat = maxLat;
        this.maxLon = maxLon;
    }
}
