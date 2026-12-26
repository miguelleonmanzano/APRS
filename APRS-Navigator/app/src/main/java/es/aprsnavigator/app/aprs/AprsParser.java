package es.aprsnavigator.app.aprs;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import es.aprsnavigator.app.model.ParsedPacket;

/**
 * Decodificador de paquetes APRS (formato TNC2), posiciones comprimidas y sin comprimir,
 * paquetes de terceros y sentencias NMEA de posición.
 *
 * No necesita Android: se puede probar con JUnit en la JVM.
 */
public final class AprsParser {
    // En texto APRS se admiten indicativos algo más largos que los 6 caracteres de AX.25
    // (por ejemplo, indicativos de demostración o pasarelas con nombres largos).
    private static final Pattern CALLSIGN = Pattern.compile("^[A-Z0-9]{1,9}(-[0-9]{1,2})?$");
    private static final Pattern GENERIC_PATH = Pattern.compile(
            "^(WIDE[0-9](-[0-9])?|RELAY|TRACE|TRACE[0-9](-[0-9])?|GATE|GATEWAY|TCPIP\\*?|TCPXX\\*?"
                    + "|RFONLY|NOGATE|NOCALL|Q[A-Z]{2})$");
    // Extensión de datos APRS «CSE/SPD» (rumbo/velocidad), que va justo detrás del símbolo y
    // puede ir pegada a la altitud «/A=» o al resto del comentario, sin espacio en medio.
    private static final Pattern CSE_SPD = Pattern.compile("^([0-9]{3})/([0-9]{3})");
    // Extensiones que ocupan el sitio de CSE/SPD: potencia-altura-ganancia, alcance y DF.
    private static final Pattern PHG_RNG_DFS = Pattern.compile("^(PHG[0-9]{4}[0-9A-Z]?|RNG[0-9]{4}|DFS[0-9]{4})");
    private static final Pattern ALTITUDE = Pattern.compile("/A=(\\d{6})");
    private static final double B91_LAT = 380926.0;
    private static final double B91_LON = 190463.0;

    private AprsParser() {
    }

    /** Punto de entrada para una línea recibida del tracker (APRS de texto o NMEA). */
    public static ParsedPacket parseLine(String rawLine, long now) {
        if (rawLine == null) return null;
        String line = sanitize(rawLine);
        if (line.isEmpty()) return null;
        if (line.charAt(0) == '$') {
            return parseNmea(line, now);
        }
        return parseTnc2(line, now, 0);
    }

    static String sanitize(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= 32 && c != 127) {
                sb.append(c);
            } else if (c == '\t') {
                sb.append(' ');
            }
        }
        return sb.toString().trim();
    }

    /** Parsea una línea TNC2: SRC>DEST,HOP1*,HOP2:info */
    public static ParsedPacket parseTnc2(String line, long now, int depth) {
        if (line == null) return null;
        int colon = line.indexOf(':');
        if (colon <= 0) return null;
        String header = line.substring(0, colon).trim();
        String info = line.substring(colon + 1).replace("\u0000", "");
        int arrow = header.indexOf('>');
        if (arrow <= 0 || arrow >= header.length() - 1) return null;

        String source = header.substring(0, arrow).trim().toUpperCase(Locale.ROOT);
        if (!isValidCallsign(source)) {
            // Algunos equipos entregan el payload de radio con basura delante (por ejemplo el
            // framing de LoRa APRS «<» 0xFF 0x01, del que sobrevive el 0xFF al limpiar la línea).
            // Se recorta lo que no puede formar parte de un indicativo antes de descartar la trama.
            source = trimLeadingJunk(source);
            if (source == null) return null;
        }

        String[] parts = header.substring(arrow + 1).split(",");
        if (parts.length == 0) return null;
        String destination = parts[0].trim().toUpperCase(Locale.ROOT);
        // El destino puede llevar SSID (por ejemplo en algunas tramas Mic-E y de AX.25 puro).
        if (!destination.matches("^[A-Z0-9]{1,9}(-[0-9]{1,2})?$")) return null;

        ParsedPacket packet = new ParsedPacket();
        packet.source = source;
        packet.destination = destination;
        packet.info = info;
        packet.rawLine = line;

        for (int i = 1; i < parts.length; i++) {
            String hop = parts[i].trim().toUpperCase(Locale.ROOT);
            if (hop.isEmpty()) continue;
            packet.path.add(hop);
            boolean used = hop.endsWith("*");
            String base = used ? hop.substring(0, hop.length() - 1) : hop;
            if (used && isValidCallsign(base) && !GENERIC_PATH.matcher(base).matches()) {
                if (!packet.usedDigis.contains(base)) {
                    packet.usedDigis.add(base);
                }
            }
        }

        // Paquete de terceros: }SRC>DEST,PATH:info
        if (info.startsWith("}")) {
            if (depth < 3) {
                String inner = info.substring(1).trim();
                ParsedPacket innerPacket = parseTnc2(inner, now, depth + 1);
                if (innerPacket != null) {
                    innerPacket.thirdPartyVia = source;
                    innerPacket.rawLine = line;
                    return innerPacket;
                }
            }
            packet.type = ParsedPacket.Type.OTHER;
            packet.comment = printable(info);
            return packet;
        }

        if (info.isEmpty()) {
            packet.type = ParsedPacket.Type.OTHER;
            return packet;
        }

        char lead = info.charAt(0);
        switch (lead) {
            case '!':
            case '=':
                parsePosition(info.substring(1), packet);
                break;
            case '/':
            case '@':
                if (info.length() > 8) {
                    parsePosition(info.substring(8), packet);
                }
                break;
            case '>':
                packet.type = ParsedPacket.Type.STATUS;
                packet.comment = printable(info.substring(1));
                break;
            case ':':
                packet.type = ParsedPacket.Type.MESSAGE;
                parseMessage(info, packet);
                break;
            case ';':
                parseObject(info, packet);
                break;
            case ')':
                parseItem(info, packet);
                break;
            case '\'':
            case '`':
                // Mic-E: la posición va repartida entre el destino y el campo de información.
                if (!MicE.parse(destination, info, packet)) {
                    packet.type = ParsedPacket.Type.OTHER;
                    packet.comment = printable(info);
                }
                break;
            case '$':
                // Algunos equipos envían la sentencia NMEA tal cual como campo de información.
                parseNmeaInfo(info, packet);
                break;
            case '_':
                // Informe meteorológico sin posición.
                packet.type = ParsedPacket.Type.OTHER;
                packet.comment = printable(info.substring(1));
                break;
            default:
                packet.type = ParsedPacket.Type.OTHER;
                packet.comment = printable(info);
                break;
        }
        if (packet.type == ParsedPacket.Type.OTHER && !packet.hasPosition) {
            packet.comment = printable(info);
        }
        return packet;
    }

    /**
     * Objeto APRS: {@code ;NOMBRE   *DDHHMMz} seguido de la posición. Lo anuncia una estación
     * (por ejemplo un iGate que publica un repetidor), así que el nombre del objeto se guarda
     * aparte y {@link ParsedPacket#source} sigue siendo quien lo transmite.
     */
    private static void parseObject(String info, ParsedPacket packet) {
        if (info.length() < 19) {
            packet.type = ParsedPacket.Type.OTHER;
            packet.comment = printable(info);
            return;
        }
        String name = info.substring(1, 10).trim();
        char state = info.charAt(10);
        if (name.isEmpty() || (state != '*' && state != '_')) {
            packet.type = ParsedPacket.Type.OTHER;
            packet.comment = printable(info);
            return;
        }
        packet.objectName = name.toUpperCase(Locale.ROOT);
        packet.objectKilled = state == '_';
        // Tras el nombre y el estado van 7 caracteres de marca de tiempo.
        parsePosition(info.substring(18), packet);
        if (packet.type != ParsedPacket.Type.POSITION) {
            packet.comment = printable(info.substring(18));
        }
    }

    /**
     * Ítem APRS: {@code )NOMBRE!} seguido de la posición, sin marca de tiempo. El nombre tiene
     * entre 3 y 9 caracteres y termina en «!» (activo) o «_» (retirado).
     */
    private static void parseItem(String info, ParsedPacket packet) {
        int end = -1;
        for (int i = 4; i < info.length() && i <= 10; i++) {
            char c = info.charAt(i);
            if (c == '!' || c == '_') {
                end = i;
                break;
            }
        }
        if (end < 0) {
            packet.type = ParsedPacket.Type.OTHER;
            packet.comment = printable(info);
            return;
        }
        packet.objectName = info.substring(1, end).trim().toUpperCase(Locale.ROOT);
        packet.objectKilled = info.charAt(end) == '_';
        parsePosition(info.substring(end + 1), packet);
        if (packet.type != ParsedPacket.Type.POSITION) {
            packet.comment = printable(info.substring(end + 1));
        }
    }

    /** Sentencia NMEA entregada como campo de información de una trama APRS. */
    private static void parseNmeaInfo(String info, ParsedPacket packet) {
        ParsedPacket nmea = parseNmea(info, 0L);
        if (nmea == null || !nmea.hasPosition) {
            packet.type = ParsedPacket.Type.OTHER;
            packet.comment = printable(info);
            return;
        }
        packet.hasPosition = true;
        packet.lat = nmea.lat;
        packet.lon = nmea.lon;
        packet.symbolTable = nmea.symbolTable;
        packet.symbolCode = nmea.symbolCode;
        packet.speedKnots = nmea.speedKnots;
        packet.course = nmea.course;
        packet.altitudeMeters = nmea.altitudeMeters;
        packet.comment = nmea.comment;
        packet.type = ParsedPacket.Type.POSITION;
    }

    private static void parseMessage(String info, ParsedPacket packet) {
        if (info.length() < 11) {
            packet.type = ParsedPacket.Type.OTHER;
            packet.comment = printable(info);
            return;
        }
        packet.addressee = info.substring(1, 10).trim().toUpperCase(Locale.ROOT);
        String text = info.substring(10);
        if (text.startsWith(":")) {
            text = text.substring(1);
        }
        int ack = text.lastIndexOf('{');
        if (ack >= 0) {
            packet.messageId = text.substring(ack + 1).trim();
            text = text.substring(0, ack);
        }
        text = printable(text);
        packet.messageText = text;
        packet.positionQueryMessage = isPositionQuery(text);
        packet.comment = "→ " + packet.addressee + ": " + text;
    }

    /** Consulta APRS dirigida de posición: ?APRSP (con o sin interrogación final). */
    public static boolean isPositionQuery(String text) {
        if (text == null) return false;
        String t = text.trim().toUpperCase(Locale.ROOT);
        return t.equals("?APRSP") || t.equals("?APRSP?");
    }

    // Coordenadas dentro de un mensaje de texto tras «QTH:», p. ej. «iGate QTH: 38.89 -2.15».
    // Acepta punto o coma decimal y separador espacio, coma, punto y coma o barra.
    private static final Pattern QTH_TEXT = Pattern.compile(
            "QTH\\s*:?\\s*(-?\\d{1,2}(?:[.,]\\d+)?)\\s*(?:[,;/]\\s*|\\s+)(-?\\d{1,3}(?:[.,]\\d+)?)",
            Pattern.CASE_INSENSITIVE);

    /**
     * Extrae una posición {lat, lon} del texto de un mensaje de respuesta a una consulta
     * de posición, como «iGate QTH: 38.89 -2.15» o «iGate QTH: 39.010 -1.887».
     * Devuelve null si el texto no contiene unas coordenadas QTH válidas.
     */
    public static double[] parseQthPosition(String text) {
        if (text == null) return null;
        Matcher m = QTH_TEXT.matcher(text);
        if (!m.find()) return null;
        try {
            double lat = Double.parseDouble(m.group(1).replace(',', '.'));
            double lon = Double.parseDouble(m.group(2).replace(',', '.'));
            if (!GeoUtils.isValidPosition(lat, lon)) return null;
            return new double[]{lat, lon};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void parsePosition(String body, ParsedPacket packet) {
        if (body == null || body.isEmpty()) return;

        // Si la trama tiene la estructura de una posición sin comprimir, no se intenta
        // interpretarla como comprimida aunque sus valores sean imposibles (minutos >= 60).
        if (hasUncompressedSyntax(body)) {
            if (parseUncompressed(body, packet)) {
                packet.type = ParsedPacket.Type.POSITION;
            } else {
                packet.type = ParsedPacket.Type.OTHER;
                packet.comment = printable(body);
            }
            return;
        }
        if (parseCompressed(body, packet)) {
            packet.type = ParsedPacket.Type.POSITION;
            return;
        }
        packet.type = ParsedPacket.Type.OTHER;
        packet.comment = printable(body);
    }

    private static boolean hasUncompressedSyntax(String body) {
        if (body.length() < 19) return false;
        return isDigit(body.charAt(0)) && isDigit(body.charAt(1)) && isDigit(body.charAt(2))
                && isDigit(body.charAt(3)) && body.charAt(4) == '.' && isDigit(body.charAt(5))
                && isDigit(body.charAt(6)) && (body.charAt(7) == 'N' || body.charAt(7) == 'S')
                && isDigit(body.charAt(9)) && isDigit(body.charAt(10)) && isDigit(body.charAt(11))
                && isDigit(body.charAt(12)) && isDigit(body.charAt(13)) && body.charAt(14) == '.'
                && isDigit(body.charAt(15)) && isDigit(body.charAt(16))
                && (body.charAt(17) == 'E' || body.charAt(17) == 'W');
    }

    /** Posición APRS sin comprimir: DDMM.mmN/DDDMM.mmW>comentario */
    static boolean parseUncompressed(String body, ParsedPacket packet) {
        if (body.length() < 19) return false;
        if (!isDigit(body.charAt(0)) || !isDigit(body.charAt(1)) || !isDigit(body.charAt(2))
                || !isDigit(body.charAt(3)) || body.charAt(4) != '.' || !isDigit(body.charAt(5))
                || !isDigit(body.charAt(6))) {
            return false;
        }
        char hemi = body.charAt(7);
        if (hemi != 'N' && hemi != 'S') return false;
        if (!isDigit(body.charAt(9)) || !isDigit(body.charAt(10)) || !isDigit(body.charAt(11))
                || !isDigit(body.charAt(12)) || !isDigit(body.charAt(13)) || body.charAt(14) != '.'
                || !isDigit(body.charAt(15)) || !isDigit(body.charAt(16))) {
            return false;
        }
        char lonHemi = body.charAt(17);
        if (lonHemi != 'E' && lonHemi != 'W') return false;

        int latDeg = Integer.parseInt(body.substring(0, 2));
        double latMin = Double.parseDouble(body.substring(2, 7));
        int lonDeg = Integer.parseInt(body.substring(9, 12));
        double lonMin = Double.parseDouble(body.substring(12, 17));
        if (latDeg > 90 || lonDeg > 180 || latMin >= 60.0 || lonMin >= 60.0) return false;

        double lat = latDeg + latMin / 60.0;
        if (hemi == 'S') lat = -lat;
        double lon = lonDeg + lonMin / 60.0;
        if (lonHemi == 'W') lon = -lon;
        if (!GeoUtils.isValidPosition(lat, lon)) return false;

        packet.hasPosition = true;
        packet.lat = round6(lat);
        packet.lon = round6(lon);
        packet.symbolTable = String.valueOf(body.charAt(8));
        packet.symbolCode = String.valueOf(body.charAt(18));
        String comment = body.substring(19);
        applyExtensions(packet, comment);
        return true;
    }

    /** Posición APRS comprimida (base-91). */
    static boolean parseCompressed(String body, ParsedPacket packet) {
        if (body.length() < 10) return false;
        int latVal;
        int lonVal;
        try {
            latVal = base91(body, 1, 5);
            lonVal = base91(body, 5, 9);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        double lat = 90.0 - latVal / B91_LAT;
        double lon = lonVal / B91_LON - 180.0;
        if (lat < -90.0 || lat > 90.0 || lon < -180.0 || lon > 180.0) return false;

        String comment = "";
        packet.hasPosition = true;
        packet.lat = round6(lat);
        packet.lon = round6(lon);
        packet.symbolTable = String.valueOf(body.charAt(0));
        packet.symbolCode = String.valueOf(body.charAt(9));

        if (body.length() >= 13) {
            // Dos bytes «cs» y un tercero «T» que indica cómo hay que interpretarlos.
            applyCompressedCs(packet, body.charAt(10), body.charAt(11), body.charAt(12));
            comment = body.substring(13);
        }
        applyExtensions(packet, comment);
        return true;
    }

    /**
     * Interpreta los dos bytes «cs» de una posición comprimida según el byte de tipo T:
     * rumbo y velocidad, alcance de radio, o altitud. La velocidad va codificada como
     * {@code 1,08^s - 1} nudos y la altitud como {@code 1,002^(c*91+s)} pies.
     */
    static void applyCompressedCs(ParsedPacket packet, char c, char s, char t) {
        if (c == ' ') return;                       // el equipo no envía datos de movimiento
        int cv = c - 33;
        int sv = s - 33;
        if (cv < 0 || sv < 0 || sv > 90) return;
        if (c == '{') {                             // alcance de radio precalculado, en millas
            double miles = 2.0 * Math.pow(1.08, sv);
            if (miles > 0 && miles < 10000) packet.rangeKm = Math.round(miles * 1.609344 * 10.0) / 10.0;
            return;
        }
        int type = (t - 33) & 0x18;
        if (type == 0x10) {                         // los bits de origen NMEA indican altitud
            double feet = Math.pow(1.002, cv * 91 + sv);
            if (feet > 0 && feet < 200000) {
                packet.altitudeMeters = Math.round(feet * 0.3048 * 10.0) / 10.0;
            }
            return;
        }
        if (cv > 90) return;
        double course = cv * 4.0;
        double speed = Math.pow(1.08, sv) - 1.0;
        if (cv > 0 && course <= 360.0) packet.course = course;
        if (speed >= 0.5 && speed < 1000) packet.speedKnots = Math.round(speed * 10.0) / 10.0;
    }

    /**
     * Extrae rumbo/velocidad (ddd/ddd), altitud (/A=pie) y limpia el comentario.
     * La velocidad APRS se expresa en nudos y la altitud en pies.
     */
    static void applyExtensions(ParsedPacket packet, String rawComment) {
        String comment = rawComment == null ? "" : rawComment;
        // En una estación meteorológica (símbolo «_») los tres dígitos iniciales son la
        // dirección y la velocidad del viento, no el rumbo y la velocidad de la estación.
        boolean weather = "_".equals(packet.symbolCode);
        Matcher cs = weather ? null : CSE_SPD.matcher(comment);
        if (cs != null && cs.find()) {
            try {
                int course = Integer.parseInt(cs.group(1));
                int speed = Integer.parseInt(cs.group(2));
                // 000 significa «desconocido»; 360 es el norte.
                if (course > 0 && course <= 360) packet.course = (double) course;
                if (speed > 0 && speed < 1000) packet.speedKnots = (double) speed;
            } catch (NumberFormatException ignored) {
                // se deja el comentario tal cual
            }
            comment = comment.substring(cs.end());
        } else {
            Matcher phg = PHG_RNG_DFS.matcher(comment);
            if (phg.find()) {
                if (comment.startsWith("RNG")) {
                    try {
                        int miles = Integer.parseInt(comment.substring(3, 7));
                        if (miles > 0) packet.rangeKm = Math.round(miles * 1.609344 * 10.0) / 10.0;
                    } catch (NumberFormatException ignored) {
                        // sin alcance
                    }
                }
                comment = comment.substring(phg.end());
            }
        }
        comment = comment.trim();
        Matcher alt = ALTITUDE.matcher(comment);
        if (alt.find()) {
            try {
                packet.altitudeMeters = Integer.parseInt(alt.group(1)) * 0.3048;
            } catch (NumberFormatException ignored) {
                // sin altitud
            }
            comment = (comment.substring(0, alt.start()) + comment.substring(alt.end())).trim();
        }
        while (comment.startsWith("/") || comment.startsWith("-")) {
            comment = comment.substring(1).trim();
        }
        packet.comment = printable(comment);
    }

    private static int base91(String s, int from, int to) {
        if (to > s.length()) throw new IllegalArgumentException("longitud");
        int value = 0;
        for (int i = from; i < to; i++) {
            int c = s.charAt(i) - 33;
            if (c < 0 || c > 90) throw new IllegalArgumentException("base91");
            value = value * 91 + c;
        }
        return value;
    }

    /** Indicativo ficticio con el que se guardan las sentencias NMEA si no hay listener NMEA. */
    public static final String NMEA_SOURCE = "NMEAGPS";

    /** true si el texto es el indicativo ficticio de las sentencias NMEA. */
    public static boolean isNmeaSource(String source) {
        return source != null && NMEA_SOURCE.equalsIgnoreCase(source.trim());
    }

    /** Sentencias NMEA de posición: GGA y RMC. */
    public static ParsedPacket parseNmea(String line, long now) {
        if (line == null) return null;
        String s = line.trim();
        if (!s.startsWith("$")) return null;
        int star = s.indexOf('*');
        String payload = star >= 0 ? s.substring(0, star) : s;
        if (star >= 0) {
            if (star + 3 > s.length()) return null;
            String expected = s.substring(star + 1, star + 3);
            int checksum = 0;
            for (int i = 1; i < payload.length(); i++) {
                checksum ^= payload.charAt(i);
            }
            String actual = String.format(Locale.ROOT, "%02X", checksum);
            if (!actual.equalsIgnoreCase(expected)) return null;
        }
        String[] f = payload.split(",", -1);
        if (f.length < 7) return null;
        String type = f[0];
        ParsedPacket packet = new ParsedPacket();
        // Indicativo válido para la base de nodos (sin guion, que está reservado al SSID).
        packet.source = NMEA_SOURCE;
        packet.destination = "NMEA";
        packet.rawLine = s;

        try {
            if (type.endsWith("RMC")) {
                if (f.length < 9 || !"A".equalsIgnoreCase(f[2])) return null;
                double lat = nmeaCoord(f[3], f[4], true);
                double lon = nmeaCoord(f[5], f[6], false);
                if (!GeoUtils.isValidPosition(lat, lon)) return null;
                packet.hasPosition = true;
                packet.lat = round6(lat);
                packet.lon = round6(lon);
                packet.symbolTable = "/";
                packet.symbolCode = ">";
                if (!f[7].isEmpty()) packet.speedKnots = Double.parseDouble(f[7]);
                if (!f[8].isEmpty()) packet.course = Double.parseDouble(f[8]);
                packet.comment = "GPS NMEA (RMC)";
                packet.type = ParsedPacket.Type.POSITION;
                return packet;
            }
            if (type.endsWith("GGA")) {
                if (f.length < 10 || f[6].isEmpty() || "0".equals(f[6])) return null;
                double lat = nmeaCoord(f[2], f[3], true);
                double lon = nmeaCoord(f[4], f[5], false);
                if (!GeoUtils.isValidPosition(lat, lon)) return null;
                packet.hasPosition = true;
                packet.lat = round6(lat);
                packet.lon = round6(lon);
                packet.symbolTable = "/";
                packet.symbolCode = ">";
                if (!f[9].isEmpty()) packet.altitudeMeters = Double.parseDouble(f[9]);
                packet.comment = "GPS NMEA (GGA)";
                packet.type = ParsedPacket.Type.POSITION;
                return packet;
            }
            // GLL: solo posición y validez, pero la especificación APRS la admite igual que las
            // anteriores y algún firmware la usa por ser la sentencia más corta.
            if (type.endsWith("GLL")) {
                if (f.length < 7 || !"A".equalsIgnoreCase(f[6].trim())) return null;
                double lat = nmeaCoord(f[1], f[2], true);
                double lon = nmeaCoord(f[3], f[4], false);
                if (!GeoUtils.isValidPosition(lat, lon)) return null;
                packet.hasPosition = true;
                packet.lat = round6(lat);
                packet.lon = round6(lon);
                packet.symbolTable = "/";
                packet.symbolCode = ">";
                packet.comment = "GPS NMEA (GLL)";
                packet.type = ParsedPacket.Type.POSITION;
                return packet;
            }
        } catch (NumberFormatException ex) {
            return null;
        }
        return null;
    }

    private static double nmeaCoord(String value, String hemi, boolean latitude) {
        double v = Double.parseDouble(value);
        double deg = Math.floor(v / 100.0);
        double min = v - deg * 100.0;
        if (min >= 60.0) throw new NumberFormatException("minutos");
        double result = deg + min / 60.0;
        if (latitude && "S".equalsIgnoreCase(hemi)) result = -result;
        if (!latitude && "W".equalsIgnoreCase(hemi)) result = -result;
        return result;
    }

    public static boolean isValidCallsign(String callsign) {
        return callsign != null && CALLSIGN.matcher(callsign).matches();
    }

    /**
     * Recorta los caracteres iniciales que no pueden formar parte de un indicativo y devuelve
     * el indicativo resultante, o null si aun así no hay ninguno válido. Sirve para las tramas
     * que llegan con el framing de radio delante (LoRa APRS antepone «&lt;» 0xFF 0x01).
     */
    static String trimLeadingJunk(String source) {
        if (source == null || source.isEmpty()) return null;
        int start = -1;
        for (int i = source.length() - 1; i >= 0; i--) {
            char c = source.charAt(i);
            boolean valid = (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-';
            if (!valid) {
                start = i + 1;
                break;
            }
        }
        if (start <= 0 || start >= source.length()) return null;
        String candidate = source.substring(start);
        return isValidCallsign(candidate) ? candidate : null;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static double round6(double v) {
        return Math.round(v * 1_000_000.0) / 1_000_000.0;
    }

    static String printable(String s) {
        if (s == null) return "";
        String clean = sanitize(s);
        return clean.length() > 200 ? clean.substring(0, 200) : clean;
    }

    /** Convierte una lista de saltos en la ruta que se muestra al usuario. */
    public static String formatPath(List<String> path) {
        return path == null ? "" : String.join(",", new ArrayList<>(path));
    }
}
