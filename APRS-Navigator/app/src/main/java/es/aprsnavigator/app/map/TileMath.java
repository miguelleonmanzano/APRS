package es.aprsnavigator.app.map;

/** Cálculos puros de teselas Web Mercator (esquema XYZ y TMS). */
public final class TileMath {
    /** Metros por píxel en el ecuador a zoom 0, con teselas de 256 px sin escalar por dpi. */
    public static final double EQUATOR_METERS_PER_PIXEL = 156543.0339286047;
    /** Límite práctico de latitud del proyector Web Mercator. */
    private static final double MAX_LAT = 85.0;

    private TileMath() {
    }

    public static int lonToTileX(double lon, int z) {
        int n = 1 << z;
        int x = (int) Math.floor((lon + 180.0) / 360.0 * n);
        return Math.max(0, Math.min(n - 1, x));
    }

    public static int latToTileY(double lat, int z) {
        int n = 1 << z;
        double clamped = Math.max(-85.05112878, Math.min(85.05112878, lat));
        double rad = Math.toRadians(clamped);
        double y = (1.0 - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad)) / Math.PI) / 2.0 * n;
        return Math.max(0, Math.min(n - 1, (int) Math.floor(y)));
    }

    /** Devuelve {xMin, xMax, yMin, yMax} para el rectángulo geográfico y un zoom. */
    public static int[] tileRange(double minLat, double minLon, double maxLat, double maxLon, int z) {
        return new int[]{
                lonToTileX(minLon, z),
                lonToTileX(maxLon, z),
                latToTileY(maxLat, z),
                latToTileY(minLat, z)
        };
    }

    public static int countTiles(double minLat, double minLon, double maxLat, double maxLon, int minZoom, int maxZoom) {
        long total = 0;
        for (int z = Math.max(0, minZoom); z <= Math.min(22, maxZoom); z++) {
            int[] r = tileRange(minLat, minLon, maxLat, maxLon, z);
            total += (long) (r[1] - r[0] + 1) * (r[3] - r[2] + 1);
            if (total > Integer.MAX_VALUE) return Integer.MAX_VALUE;
        }
        return (int) total;
    }

    /** Latitud y longitud de la esquina noroeste de la tesela XYZ. */
    public static double[] tileNorthWest(int z, int x, int y) {
        int n = 1 << z;
        double lon = x / (double) n * 360.0 - 180.0;
        double lat = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1.0 - 2.0 * y / n))));
        return new double[]{lat, lon};
    }

    /** Fila TMS usada por MBTiles a partir de la fila XYZ. */
    public static int tmsRow(int z, int y) {
        return ((1 << z) - 1) - y;
    }

    /** Metros por píxel del mapa en una latitud y zoom (con decimales) dados. */
    public static double metersPerPixel(double zoom, double lat) {
        double clamped = Math.max(-MAX_LAT, Math.min(MAX_LAT, lat));
        return EQUATOR_METERS_PER_PIXEL * Math.cos(Math.toRadians(clamped)) / Math.pow(2.0, zoom);
    }

    /** Anchura del mapa, en metros, para un zoom, una latitud y un ancho de pantalla en píxeles. */
    public static double viewWidthMeters(double zoom, double lat, int widthPx) {
        if (widthPx <= 0) return Double.NaN;
        return metersPerPixel(zoom, lat) * widthPx;
    }

    /**
     * Zoom (admite decimales) necesario para que el mapa abarque {@code meters} metros de
     * anchura. Devuelve NaN si los datos no son válidos.
     */
    public static double zoomForViewWidth(double meters, double lat, int widthPx) {
        if (meters <= 0 || widthPx <= 0) return Double.NaN;
        double clamped = Math.max(-MAX_LAT, Math.min(MAX_LAT, lat));
        double cos = Math.cos(Math.toRadians(clamped));
        if (cos <= 0.01) cos = 0.01;
        return Math.log(EQUATOR_METERS_PER_PIXEL * cos * widthPx / meters) / Math.log(2.0);
    }

    /** Ordenada Web Mercator normalizada (0 arriba, 1 abajo). */
    private static double mercatorY(double lat) {
        double rad = Math.toRadians(Math.max(-MAX_LAT, Math.min(MAX_LAT, lat)));
        return (1.0 - Math.log(Math.tan(rad) + 1.0 / Math.cos(rad)) / Math.PI) / 2.0;
    }

    /**
     * Mayor zoom (con decimales) en el que el rectángulo geográfico cabe en la parte libre de
     * la vista (descontando los márgenes en píxeles), y centro que hay que dar al mapa para
     * que quede en medio de esa parte libre. Devuelve {zoom, latitud, longitud} o null.
     */
    public static double[] fitBounds(double minLat, double minLon, double maxLat, double maxLon,
                                     int viewWidth, int viewHeight, int left, int top, int right,
                                     int bottom, double maxZoom) {
        int width = viewWidth - left - right;
        int height = viewHeight - top - bottom;
        if (width <= 0 || height <= 0) return null;
        double yTop = mercatorY(maxLat);
        double yBottom = mercatorY(minLat);
        double spanX = Math.max(1e-12, (maxLon - minLon) / 360.0);
        double spanY = Math.max(1e-12, yBottom - yTop);
        double zoom = Math.min(maxZoom, Math.min(
                Math.log(width / (256.0 * spanX)) / Math.log(2.0),
                Math.log(height / (256.0 * spanY)) / Math.log(2.0)));
        double worldPx = 256.0 * Math.pow(2.0, zoom);
        double lon = (minLon + maxLon) / 2.0 - (left - right) / 2.0 / worldPx * 360.0;
        double y = (yTop + yBottom) / 2.0 - (top - bottom) / 2.0 / worldPx;
        double lat = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1.0 - 2.0 * y))));
        return new double[]{zoom, lat, lon};
    }

    /**
     * Rectángulo {left, top, right, bottom} que ocupa un hijo dentro de la tesela madre
     * ampliada. {@code scale} es cuántos hijos cubre la madre por un lado (2, 4, 8…).
     */
    public static int[] childCropRect(int parentWidth, int parentHeight, int scale, int childCol, int childRow) {
        if (scale < 2 || childCol < 0 || childRow < 0 || childCol >= scale || childRow >= scale) return null;
        int cropWidth = parentWidth / scale;
        int cropHeight = parentHeight / scale;
        if (cropWidth < 1 || cropHeight < 1) return null;
        int left = childCol * cropWidth;
        int top = childRow * cropHeight;
        int right = childCol == scale - 1 ? parentWidth : left + cropWidth;
        int bottom = childRow == scale - 1 ? parentHeight : top + cropHeight;
        return new int[]{left, top, right, bottom};
    }

    /** Estimación orientativa de tamaño (15 KB por tesela rural del IGN). */
    public static long estimateBytes(int tileCount) {
        return tileCount * 15_000L;
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(java.util.Locale.getDefault(), "%.0f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(java.util.Locale.getDefault(), "%.1f MB", mb);
        return String.format(java.util.Locale.getDefault(), "%.2f GB", mb / 1024.0);
    }
}
