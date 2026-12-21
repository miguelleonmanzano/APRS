package es.aprsnavigator.app.aprs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class CompassMathTest {
    /** Plano, pantalla arriba, borde superior al este. */
    private static final float[] FLAT_EAST = {0, 1, 0, -1, 0, 0, 0, 0, 1};
    /** Vertical, pantalla hacia el usuario, cámara trasera al este. */
    private static final float[] UPRIGHT_EAST = {0, 0, -1, -1, 0, 0, 0, 1, 0};

    @Test
    public void sameHeadingFlatOrUpright() {
        assertEquals(90f, CompassMath.heading(FLAT_EAST, 0), 0.01f);
        assertEquals(90f, CompassMath.heading(UPRIGHT_EAST, 0), 0.01f);
    }

    @Test
    public void screenRotationMovesTheTopEdge() {
        // Plano y en apaisado: el borde superior de la pantalla es el eje X del teléfono.
        assertEquals(180f, CompassMath.heading(FLAT_EAST, 1), 0.01f);
        assertEquals(270f, CompassMath.heading(FLAT_EAST, 2), 0.01f);
        assertEquals(0f, CompassMath.heading(FLAT_EAST, 3), 0.01f);
    }

    @Test
    public void undefinedPostureGivesNoHeading() {
        float[] vertical = {1, 0, 0, 0, 0, 0, 0, 1, -1};
        assertTrue(Float.isNaN(CompassMath.heading(vertical, 0)));
    }

    @Test
    public void turnsAndSmoothingCrossNorth() {
        assertEquals(20f, CompassMath.turn(350f, 10f), 0.01f);
        assertEquals(-20f, CompassMath.turn(10f, 350f), 0.01f);
        assertEquals(0f, CompassMath.smooth(350f, 10f, 0.5f), 0.01f);
        assertEquals(42f, CompassMath.smooth(Float.NaN, 42f, 0.2f), 0.01f);
    }
}
