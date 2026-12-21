package es.aprsnavigator.app.map;

import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;
import org.osmdroid.util.MapTileIndex;

/** Fuente cartográfica: WMTS del IGN, capa IGNBaseTodo (Callejero). */
public class IgnTileSource extends OnlineTileSourceBase {
    public static final String ATTRIBUTION = "© Instituto Geográfico Nacional de España (IGN) · Callejero";
    public static final String USER_AGENT = "APRSNavigator/1.2 (Android; mapas offline)";
    public static final int MIN_ZOOM = 7;
    public static final int MAX_ZOOM = 17;
    public static final int TILE_SIZE = 256;

    private static final String URL_TEMPLATE =
            "https://www.ign.es/wmts/ign-base?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0"
                    + "&LAYER=IGNBaseTodo&STYLE=default&TILEMATRIXSET=GoogleMapsCompatible&FORMAT=image/jpeg"
                    + "&TILEMATRIX=%d&TILEROW=%d&TILECOL=%d";

    public IgnTileSource() {
        super("ign_callejero", MIN_ZOOM, MAX_ZOOM, TILE_SIZE, ".jpg",
                new String[]{"https://www.ign.es/wmts/ign-base"}, ATTRIBUTION);
    }

    public static String tileUrl(int z, int x, int y) {
        return String.format(java.util.Locale.ROOT, URL_TEMPLATE, z, y, x);
    }

    @Override
    public String getTileURLString(long pMapTileIndex) {
        return tileUrl(MapTileIndex.getZoom(pMapTileIndex), MapTileIndex.getX(pMapTileIndex), MapTileIndex.getY(pMapTileIndex));
    }
}
