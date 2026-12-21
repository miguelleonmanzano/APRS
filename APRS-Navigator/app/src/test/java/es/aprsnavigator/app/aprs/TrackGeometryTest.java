package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import es.aprsnavigator.app.model.AprsNode;
import es.aprsnavigator.app.model.AprsPosition;

public class TrackGeometryTest {
    /** En latitud 39°, 0,001° de longitud ≈ 86 m y 0,001° de latitud ≈ 111 m. */
    private static final double LAT = 39.0;

    private static AprsPosition p(long ts, double lat, double lon) {
        return new AprsPosition("EA5KGJ-7", ts, lat, lon);
    }

    @Test
    public void headingFollowsTheLastSignificantMove() {
        List<AprsPosition> path = Arrays.asList(
                p(1_000L, LAT, -2.0),
                p(2_000L, LAT + 0.004, -2.0),          // 440 m al norte
                p(3_000L, LAT + 0.004, -2.0 + 0.005)); // y luego 430 m al este
        TrackGeometry.Heading heading = TrackGeometry.trajectoryHeading(path);
        assertNotNull("Debería dar un rumbo desde la trayectoria", heading);
        assertTrue("Se esperaba el último tramo hacia el este, got " + heading.degrees,
                heading.degrees > 80 && heading.degrees < 100);
        assertTrue(heading.fromTrack);
    }

    @Test
    public void tinyMovesAreNotDirection() {
        List<AprsPosition> path = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            path.add(p(1_000L + i * 60_000L, LAT + i * 0.00003, -2.0 + i * 0.00003));
        }
        assertNull("Menos de 30 m de desplazamiento no definen rumbo",
                TrackGeometry.trajectoryHeading(path));
        TrackGeometry.Heading fallback = TrackGeometry.effectiveHeading(path, 300.0);
        assertNotNull(fallback);
        assertEquals(300.0, fallback.degrees, 0.001);
        assertFalse("El rumbo de relleno no viene de la trayectoria", fallback.fromTrack);
    }

    @Test
    public void withoutTrackItUsesTheAprsCourse() {
        List<AprsPosition> path = Arrays.asList(p(5_000L, LAT, -2.0));
        assertNull(TrackGeometry.trajectoryHeading(path));
        TrackGeometry.Heading heading = TrackGeometry.effectiveHeading(path, 352.0);
        assertNotNull(heading);
        assertEquals(352.0, heading.degrees, 0.001);
        assertFalse(heading.fromTrack);
        assertNull(TrackGeometry.effectiveHeading(path, null));
        assertNull(TrackGeometry.effectiveHeading(path, Double.NaN));
    }

    @Test
    public void pathAppendsTheCurrentPositionOnlyWhenItDiffers() {
        AprsNode node = new AprsNode();
        node.callsign = "EA5KGJ-7";
        node.hasPosition = true;
        node.lat = LAT;
        node.lon = -2.0;
        node.lastPositionTime = 9_000L;

        List<AprsPosition> track = new ArrayList<>();
        track.add(p(1_000L, LAT - 0.01, -2.0));
        List<AprsPosition> withCurrent = TrackGeometry.pathWithCurrent(node, track);
        assertEquals(2, withCurrent.size());
        assertEquals(LAT, withCurrent.get(1).lat, 1e-9);
        assertEquals(9_000L, withCurrent.get(1).ts);

        // Misma coordenada: no se duplica el punto.
        track.add(p(8_000L, LAT, -2.0));
        assertEquals(2, TrackGeometry.pathWithCurrent(node, track).size());

        // Sin historial: la trayectoria es solo la posición actual.
        assertEquals(1, TrackGeometry.pathWithCurrent(node, new ArrayList<>()).size());
        // Nodo sin posición: se queda lo que había.
        node.hasPosition = false;
        assertEquals(2, TrackGeometry.pathWithCurrent(node, track).size());
        assertTrue(TrackGeometry.pathWithCurrent(null, track).size() >= 1);
    }

    @Test
    public void routeLengthAndDuration() {
        List<AprsPosition> path = Arrays.asList(
                p(10_000L, LAT, -2.0),
                p(40_000L, LAT + 0.002, -2.0),   // ~222 m
                p(70_000L, LAT + 0.002, -2.002)); // y ~172 m al oeste
        double km = TrackGeometry.pathLengthKm(path);
        assertTrue("Longitud inesperada: " + km, km > 0.35 && km < 0.45);
        assertEquals(60_000L, TrackGeometry.pathDurationMs(path));
        assertEquals(0.0, TrackGeometry.pathLengthKm(Arrays.asList(p(1L, LAT, -2.0))), 1e-9);
    }

    @Test
    public void recentPathKeepsTheLatestWindowAndCapsThePoints() {
        List<AprsPosition> path = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            path.add(p(i * 600_000L, LAT + i * 0.001, -2.0)); // un punto cada 10 min
        }
        List<AprsPosition> half = TrackGeometry.recentPath(path, 30 * 60_000L, 250);
        assertEquals(4, half.size());
        assertSame(path.get(9), half.get(half.size() - 1));
        // La ventana temporal puede recortarse más por número máximo de puntos.
        assertEquals(3, TrackGeometry.recentPath(path, 10 * 60 * 60_000L, 3).size());
        assertEquals(10, TrackGeometry.recentPath(path, 10 * 60 * 60_000L, 250).size());
        assertTrue(TrackGeometry.recentPath(null, 60_000L, 10).isEmpty());
        // Sin marcas de tiempo no se filtra por antigüedad.
        List<AprsPosition> undated = Arrays.asList(p(0L, LAT, -2.0), p(0L, LAT + 0.001, -2.0));
        assertEquals(2, TrackGeometry.recentPath(undated, 60_000L, 250).size());
    }

    @Test
    public void normalizeCourseWrapsAndRejectsGarbage() {
        assertEquals(0.0, TrackGeometry.normalizeCourse(360.0), 1e-9);
        assertEquals(270.0, TrackGeometry.normalizeCourse(-90.0), 1e-9);
        assertEquals(45.0, TrackGeometry.normalizeCourse(405.0), 1e-9);
        assertNull(TrackGeometry.normalizeCourse(null));
        assertNull(TrackGeometry.normalizeCourse(Double.POSITIVE_INFINITY));
        // Con trayectoria clara, el rumbo del paquete APRS no manda.
        TrackGeometry.Heading heading = TrackGeometry.effectiveHeading(Arrays.asList(
                p(1L, LAT, -2.0), p(2L, LAT, -1.99)), 10.0);
        assertTrue(heading.fromTrack);
        assertEquals(90.0, heading.degrees, 2.0);
    }
}
