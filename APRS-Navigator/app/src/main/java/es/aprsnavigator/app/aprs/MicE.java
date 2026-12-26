package es.aprsnavigator.app.aprs;

import java.util.Locale;

import es.aprsnavigator.app.model.ParsedPacket;

/**
 * Decodificador de posiciones Mic-E (tipos de trama «'» y «`»).
 *
 * En Mic-E la posición no va entera en el campo de información: la latitud, el hemisferio y el
 * desplazamiento de longitud viajan codificados en el campo de destino de AX.25 (por ejemplo
 * {@code S32U6T} = 33°25,64' N), y la longitud, el rumbo, la velocidad y el símbolo van en los
 * primeros bytes del campo de información.
 *
 * En LoRa APRS no es el formato habitual (los firmwares envían texto TNC2 con posición
 * comprimida), pero sí aparece cuando un iGate reenvía tráfico de otras bandas.
 *
 * No necesita Android: se puede probar con JUnit en la JVM.
 */
final class MicE {

    private MicE() {
    }

    /**
     * Rellena {@code packet} con la posición Mic-E. Devuelve false si la trama no es Mic-E
     * válida, en cuyo caso el llamante la trata como paquete genérico.
     */
    static boolean parse(String destination, String info, ParsedPacket packet) {
        if (destination == null || info == null) return false;
        String dest = destination.toUpperCase(Locale.ROOT);
        int dash = dest.indexOf('-');
        if (dash >= 0) dest = dest.substring(0, dash);
        if (dest.length() != 6 || info.length() < 9) return false;

        int[] digits = new int[6];
        int[] bits = new int[6];
        for (int i = 0; i < 6; i++) {
            char c = dest.charAt(i);
            if (c >= '0' && c <= '9') {
                digits[i] = c - '0';
                bits[i] = 0;
            } else if (c >= 'A' && c <= 'J') {
                digits[i] = c - 'A';
                bits[i] = 1;
            } else if (c >= 'P' && c <= 'Y') {
                digits[i] = c - 'P';
                bits[i] = 1;
            } else if (c == 'K' || c == 'Z') {
                digits[i] = 0;              // dígito omitido por ambigüedad de posición
                bits[i] = 1;
            } else if (c == 'L') {
                digits[i] = 0;
                bits[i] = 0;
            } else {
                return false;
            }
        }

        int latDeg = digits[0] * 10 + digits[1];
        double latMin = digits[2] * 10 + digits[3] + (digits[4] * 10 + digits[5]) / 100.0;
        if (latDeg > 90 || latMin >= 60.0) return false;
        double lat = latDeg + latMin / 60.0;
        if (bits[3] == 0) lat = -lat;        // el cuarto bit marca norte (1) o sur (0)

        boolean lonOffset = bits[4] == 1;
        boolean west = bits[5] == 1;

        int lonDeg = (info.charAt(1) & 0xFF) - 28;
        if (lonOffset) lonDeg += 100;
        if (lonDeg >= 180 && lonDeg <= 189) lonDeg -= 80;
        else if (lonDeg >= 190 && lonDeg <= 199) lonDeg -= 190;
        int lonMin = (info.charAt(2) & 0xFF) - 28;
        if (lonMin >= 60) lonMin -= 60;
        int lonHundredths = (info.charAt(3) & 0xFF) - 28;
        if (lonDeg < 0 || lonDeg > 179 || lonMin < 0 || lonMin > 59
                || lonHundredths < 0 || lonHundredths > 99) {
            return false;
        }
        double lon = lonDeg + (lonMin + lonHundredths / 100.0) / 60.0;
        if (west) lon = -lon;
        if (!GeoUtils.isValidPosition(lat, lon)) return false;

        int sp = (info.charAt(4) & 0xFF) - 28;
        int dc = (info.charAt(5) & 0xFF) - 28;
        int se = (info.charAt(6) & 0xFF) - 28;
        if (sp < 0 || dc < 0 || se < 0) return false;
        int speed = sp * 10 + dc / 10;
        int course = (dc % 10) * 100 + se;
        if (speed >= 800) speed -= 800;
        if (course >= 400) course -= 400;

        packet.hasPosition = true;
        packet.lat = round6(lat);
        packet.lon = round6(lon);
        packet.symbolCode = String.valueOf(info.charAt(7));
        packet.symbolTable = String.valueOf(info.charAt(8));
        if (speed > 0 && speed < 1000) packet.speedKnots = (double) speed;
        if (course > 0 && course <= 360) packet.course = (double) course;
        packet.type = ParsedPacket.Type.POSITION;

        String rest = info.length() > 9 ? info.substring(9) : "";
        packet.comment = AprsParser.printable(extractAltitude(rest, packet));
        return true;
    }

    /**
     * La altitud Mic-E viaja en el comentario como tres caracteres en base 91 seguidos de «}»,
     * en metros sobre -10000. Se extrae y se quita del texto visible.
     */
    private static String extractAltitude(String rest, ParsedPacket packet) {
        int brace = rest.indexOf('}');
        if (brace < 3) return rest;
        String encoded = rest.substring(brace - 3, brace);
        int value = 0;
        for (int i = 0; i < 3; i++) {
            int c = encoded.charAt(i) - 33;
            if (c < 0 || c > 90) return rest;
            value = value * 91 + c;
        }
        double meters = value - 10000.0;
        if (meters < -500 || meters > 60000) return rest;
        packet.altitudeMeters = meters;
        return rest.substring(0, brace - 3) + rest.substring(brace + 1);
    }

    private static double round6(double v) {
        return Math.round(v * 1_000_000.0) / 1_000_000.0;
    }
}
