package es.aprsnavigator.app.aprs;

import java.util.Locale;

/** Construye la trama TNC2 de una baliza de posición APRS (sin marca de tiempo). Sin dependencias de Android. */
public final class BeaconFrame {
    private BeaconFrame() {
    }

    /**
     * {@code ORIGEN>APZCHT,WIDE1-1:!DDMM.mmN/DDDMM.mmE>comentario}
     *
     * @param table símbolo: tabla ('/' o '\\'); si es nula o vacía se usa '/'
     * @param code  símbolo: código; si es nulo o vacío se usa '>' (coche)
     */
    public static String build(String source, double lat, double lon, String table, String code, String comment) {
        char t = table == null || table.isEmpty() ? '/' : table.charAt(0);
        char c = code == null || code.isEmpty() ? '>' : code.charAt(0);
        String text = comment == null ? "" : comment.replace('\n', ' ').replace('\r', ' ');
        return source + ">APZCHT,WIDE1-1:!" + latitude(lat) + t + longitude(lon) + c + text;
    }

    static String latitude(double lat) {
        return coordinate(Math.abs(lat), 2, lat >= 0 ? 'N' : 'S');
    }

    static String longitude(double lon) {
        return coordinate(Math.abs(lon), 3, lon >= 0 ? 'E' : 'W');
    }

    private static String coordinate(double value, int degreeDigits, char hemisphere) {
        int degrees = (int) value;
        double minutes = (value - degrees) * 60.0;
        // Redondeo a centésimas de minuto sin llegar a 60,00.
        long hundredths = Math.round(minutes * 100.0);
        if (hundredths >= 6000) {
            hundredths = 0;
            degrees += 1;
        }
        return String.format(Locale.ROOT, "%0" + degreeDigits + "d%02d.%02d%c",
                degrees, hundredths / 100, hundredths % 100, hemisphere);
    }
}
