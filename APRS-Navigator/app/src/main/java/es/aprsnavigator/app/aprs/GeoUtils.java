package es.aprsnavigator.app.aprs;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Utilidades geográficas y de formato. */
public final class GeoUtils {
    private static final double EARTH_RADIUS_KM = 6371.0088;
    private static final Pattern COORD_PATTERN = Pattern.compile(
            "^\\s*(-?\\d{1,2}(?:[.,]\\d+)?)\\s*[,; ]\\s*(-?\\d{1,3}(?:[.,]\\d+)?)\\s*$");

    private GeoUtils() {
    }

    public static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH_RADIUS_KM * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    /** Rumbo inicial en grados (0-360) desde el punto 1 al punto 2. */
    public static double bearingDeg(double lat1, double lon1, double lat2, double lon2) {
        double phi1 = Math.toRadians(lat1);
        double phi2 = Math.toRadians(lat2);
        double dLon = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dLon) * Math.cos(phi2);
        double x = Math.cos(phi1) * Math.sin(phi2) - Math.sin(phi1) * Math.cos(phi2) * Math.cos(dLon);
        return (Math.toDegrees(Math.atan2(y, x)) + 360.0) % 360.0;
    }

    public static boolean isValidPosition(double lat, double lon) {
        return !Double.isNaN(lat) && !Double.isNaN(lon) && !Double.isInfinite(lat) && !Double.isInfinite(lon)
                && lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180;
    }

    /**
     * Posición utilizable: además de válida, descarta el (0, 0) del golfo de Guinea, que es lo
     * que transmiten estos trackers cuando su GPS todavía no tiene fijación. Guardarlo mueve la
     * estación miles de kilómetros y estropea el historial y la clasificación del nodo.
     */
    public static boolean isUsablePosition(double lat, double lon) {
        return isValidPosition(lat, lon) && (Math.abs(lat) > 1e-4 || Math.abs(lon) > 1e-4);
    }

    public static String formatCoord(double lat, double lon) {
        return String.format(Locale.getDefault(), "%.5f°, %.5f°", lat, lon);
    }

    public static String formatLat(double lat) {
        return String.format(Locale.getDefault(), "%.5f° %s", Math.abs(lat), lat >= 0 ? "N" : "S");
    }

    public static String formatLon(double lon) {
        return String.format(Locale.getDefault(), "%.5f° %s", Math.abs(lon), lon >= 0 ? "E" : "O");
    }

    public static String formatDistance(double km) {
        if (km < 1.0) {
            return String.format(Locale.getDefault(), "%.0f m", km * 1000.0);
        }
        if (km < 10.0) {
            return String.format(Locale.getDefault(), "%.1f km", km);
        }
        return String.format(Locale.getDefault(), "%.0f km", km);
    }

    /** Interpreta «lat, lon» en grados decimales; devuelve null si no es válido. */
    public static double[] parseCoordinates(String text) {
        if (text == null) return null;
        Matcher m = COORD_PATTERN.matcher(text.trim());
        if (!m.matches()) return null;
        try {
            double lat = Double.parseDouble(m.group(1).replace(',', '.'));
            double lon = Double.parseDouble(m.group(2).replace(',', '.'));
            if (!isValidPosition(lat, lon)) return null;
            return new double[]{lat, lon};
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    public static String compassPoint(double bearing) {
        String[] points = {"N", "NE", "E", "SE", "S", "SO", "O", "NO"};
        int idx = (int) Math.round(((bearing % 360) + 360) % 360 / 45.0) % 8;
        return points[idx];
    }
}
