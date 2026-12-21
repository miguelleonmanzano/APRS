package es.aprsnavigator.app.map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import es.aprsnavigator.app.data.ProvinceCatalog;
import es.aprsnavigator.app.model.Province;

public class TileMathTest {

    @Test
    public void computesTileForAlbaceteCapital() {
        assertEquals(4053, TileMath.lonToTileX(-1.8587, 13));
        assertEquals(3130, TileMath.latToTileY(38.9943, 13));
        assertEquals(5061, TileMath.tmsRow(13, 3130));
    }

    @Test
    public void tileNorthWestBoundsContainPoint() {
        int z = 13, x = 4053, y = 3130;
        double lat = 38.9943, lon = -1.8587;
        double[] nw = TileMath.tileNorthWest(z, x, y);
        double[] se = TileMath.tileNorthWest(z, x + 1, y + 1);
        assertTrue(nw[0] >= lat && se[0] <= lat);
        assertTrue(nw[1] <= lon && se[1] >= lon);
    }

    @Test
    public void albaceteBundledTileCountMatchesAsset() {
        Province p = ProvinceCatalog.albacete();
        assertEquals(2615, TileMath.countTiles(p.minLat, p.minLon, p.maxLat, p.maxLon, 7, 13));
    }

    @Test
    public void countIncreasesWithZoom() {
        Province p = ProvinceCatalog.albacete();
        int basic = TileMath.countTiles(p.minLat, p.minLon, p.maxLat, p.maxLon, 7, 14);
        int streets = TileMath.countTiles(p.minLat, p.minLon, p.maxLat, p.maxLon, 7, 16);
        assertTrue(basic > 2615);
        assertTrue(streets > basic);
    }

    @Test
    public void zoomForViewWidthMatchesRequestedMeters() {
        // Pantalla del S21+ (1080 px) en Albacete: unos 800 m de anchura.
        double zoom = TileMath.zoomForViewWidth(800.0, 38.9943, 1080);
        assertTrue("Zoom inesperado: " + zoom, zoom > 17.2 && zoom < 17.45);
        assertEquals(800.0, TileMath.viewWidthMeters(zoom, 38.9943, 1080), 1.0);
    }

    @Test
    public void viewWidthCoversTheGroundAtTheGivenZoom() {
        // Zoom 17 en Albacete: cada píxel son ~0,93 m, así que 1080 px rozan el kilómetro.
        double meters = TileMath.viewWidthMeters(17.0, 38.9943, 1080);
        assertTrue("Anchura inesperada: " + meters, meters > 950 && meters < 1050);
        // Alejar un nivel duplica la anchura visible.
        assertEquals(meters * 2.0, TileMath.viewWidthMeters(16.0, 38.9943, 1080), 1.0);
        assertTrue(TileMath.zoomForViewWidth(800.0, 0.0, 1080)
                > TileMath.zoomForViewWidth(800.0, 43.0, 1080));
        assertTrue(Double.isNaN(TileMath.zoomForViewWidth(0.0, 38.9943, 1080)));
        assertTrue(Double.isNaN(TileMath.viewWidthMeters(17.0, 38.9943, 0)));
    }

    @Test
    public void childCropRectCutsTheParentTile() {
        assertEquals(4, TileMath.childCropRect(256, 256, 64, 0, 0)[2]);
        int[] first = TileMath.childCropRect(256, 256, 16, 0, 0);
        int[] last = TileMath.childCropRect(256, 256, 16, 15, 15);
        assertEquals(0, first[0]);
        assertEquals(16, first[2]);
        assertEquals(240, last[0]);
        assertEquals(256, last[2]);
        assertEquals(256, last[3]);
        // El recorte cubre la madre sin solapes: 16 hijos de 16 px en 256 px.
        int covered = 0;
        for (int col = 0; col < 16; col++) {
            int[] r = TileMath.childCropRect(256, 256, 16, col, 3);
            covered += r[2] - r[0];
        }
        assertEquals(256, covered);
        assertNull(TileMath.childCropRect(256, 256, 16, 16, 0));
        assertNull(TileMath.childCropRect(256, 256, 1, 0, 0));
        assertNull(TileMath.childCropRect(8, 8, 16, 0, 0));
    }

    @Test
    public void fitBoundsKeepsBothPointsInsideTheFreeArea() {
        double[] fit = TileMath.fitBounds(38.98, -1.90, 39.02, -1.80, 1080, 2000, 100, 400, 100, 600, 17.8);
        double world = 256.0 * Math.pow(2.0, fit[0]);
        double halfWidthDeg = 880 / 2.0 / world * 360.0;
        org.junit.Assert.assertEquals(0.05, halfWidthDeg, 1e-6);
        org.junit.Assert.assertEquals(-1.85, fit[2], 1e-9);
        // Más margen abajo que arriba: el centro del mapa queda al sur de los puntos.
        org.junit.Assert.assertTrue(fit[1] < 39.0);
        org.junit.Assert.assertEquals(17.8,
                TileMath.fitBounds(39.0, -1.85, 39.0, -1.85, 1080, 2000, 0, 0, 0, 0, 17.8)[0], 1e-9);
    }
}
