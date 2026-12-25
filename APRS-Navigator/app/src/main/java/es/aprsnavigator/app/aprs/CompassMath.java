package es.aprsnavigator.app.aprs;

/** Cálculos de la brújula de «Rastreo», sin dependencias de Android. */
public final class CompassMath {
    private CompassMath() {
    }

    /**
     * Hacia dónde apunta el usuario, en grados desde el norte magnético. Combina el borde superior
     * de la pantalla (teléfono plano) con la dirección de la cámara trasera (teléfono vertical),
     * de modo que no hay saltos al levantarlo.
     *
     * @param r              matriz de rotación 3x3 (teléfono a mundo: este, norte, arriba)
     * @param screenRotation 0, 1, 2 o 3 (Surface.ROTATION_*)
     * @return grados 0..360, o NaN si la postura no define un rumbo
     */
    public static float heading(float[] r, int screenRotation) {
        int axis = screenRotation == 1 || screenRotation == 3 ? 0 : 1;
        float sign = screenRotation == 2 || screenRotation == 3 ? -1f : 1f;
        float east = sign * r[axis] - r[2];
        float north = sign * r[3 + axis] - r[5];
        if (Math.hypot(east, north) < 0.3) return Float.NaN;
        return normalize((float) Math.toDegrees(Math.atan2(east, north)));
    }

    public static float normalize(float degrees) {
        float d = degrees % 360f;
        return d < 0 ? d + 360f : d;
    }

    /** Giro más corto de {@code from} a {@code to}: -180..180, positivo a la derecha. */
    public static float turn(float from, float to) {
        float d = normalize(to - from);
        return d > 180f ? d - 360f : d;
    }

    /** Suavizado que respeta el paso por el norte. */
    public static float smooth(float previous, float next, float factor) {
        if (Float.isNaN(previous)) return next;
        return normalize(previous + turn(previous, next) * factor);
    }
}
