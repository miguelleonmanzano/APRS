package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GeoUtilsTest {

    @Test
    public void distanceAndBearingAlbaceteMadrid() {
        double d = GeoUtils.haversineKm(38.9943, -1.8587, 40.4168, -3.7038);
        assertTrue("Distancia inesperada: " + d, d > 215 && d < 230);
        double bearing = GeoUtils.bearingDeg(38.9943, -1.8587, 40.4168, -3.7038);
        assertTrue("Rumbo inesperado: " + bearing, bearing > 300 && bearing < 335);
    }

    @Test
    public void parsesDecimalCoordinates() {
        double[] c = GeoUtils.parseCoordinates("38.9943, -1.8587");
        assertNotNull(c);
        assertEquals(38.9943, c[0], 1e-9);
        assertEquals(-1.8587, c[1], 1e-9);
        c = GeoUtils.parseCoordinates("38,9943 -1,8587");
        assertNotNull(c);
        assertEquals(38.9943, c[0], 1e-9);
        assertNull(GeoUtils.parseCoordinates("Albacete"));
        assertNull(GeoUtils.parseCoordinates("95.0, 10.0"));
    }

    @Test
    public void compassPoints() {
        assertEquals("N", GeoUtils.compassPoint(0));
        assertEquals("E", GeoUtils.compassPoint(90));
        assertEquals("S", GeoUtils.compassPoint(180));
        assertEquals("NO", GeoUtils.compassPoint(315));
    }
}
