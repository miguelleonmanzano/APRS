package es.aprsnavigator.app.model;

import es.aprsnavigator.app.map.TileMath;

/** Sección de mapa (rectángulo geográfico) registrada en la base de mapas offline. */
public class MapRegion {
    public long id;
    public String name = "";
    public double minLat;
    public double minLon;
    public double maxLat;
    public double maxLon;
    public int minZoom;
    public int maxZoom;
    public int expectedTiles;
    public boolean done;
    public long bytes;
    public String source = "";
    public long createdAt;
    public long updatedAt;

    public boolean isBundled() {
        return "Incluido".equalsIgnoreCase(source);
    }

    /** Comprueba si una tesela XYZ (zoom, columna, fila) cae dentro de esta sección. */
    public boolean covers(int z, int x, int y) {
        if (z < minZoom || z > maxZoom) return false;
        int[] r = TileMath.tileRange(minLat, minLon, maxLat, maxLon, z);
        return x >= r[0] && x <= r[1] && y >= r[2] && y <= r[3];
    }
}
