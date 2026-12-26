package es.aprsnavigator.app.aprs;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

import es.aprsnavigator.app.model.TrackerGpsStatus;

/**
 * Intérprete del flujo NMEA que algunos firmware (LoRa_APRS_Tracker con
 * {@code bluetooth.sendNMEA}) reenvían al teléfono. Resume las sentencias en el
 * estado GPS del tracker (fijación y satélites) que pinta el chip «GPS APRS»:
 *  - GGA: calidad de la fijación y número de satélites usados (es el valor que
 *    muestra la pantalla del tracker, {@code gps.satellites} de TinyGPS++).
 *  - RMC: estado de la fijación (A/V) si GGA aún no ha llegado.
 *  - GSA: tipo de fijación (1 sin fijación, 2/3 con fijación) y satélites usados.
 *  - GSV: satélites a la vista por constelación (respaldo si no hay GGA/GSA).
 *
 * No necesita Android: se puede probar con JUnit en la JVM.
 */
public final class NmeaGpsParser {
    /** Intervalo mínimo para reenviar un estado que no ha cambiado (mantiene viva la frescura). */
    public static final long REFRESH_INTERVAL_MS = 1000L;
    /** Tiempo que se recuerda una constelación GSV para sumar los satélites a la vista. */
    public static final long GSV_TALKER_TTL_MS = 5000L;

    private boolean hasFix;
    private double lat = Double.NaN;
    private double lon = Double.NaN;
    private int ggaSats = -1;
    private int gsaSats = -1;
    /** Fijación afirmada por GGA o RMC, que son la fuente autoritativa. */
    private boolean ggaFix;
    /** Fijación y satélites en uso declarados por cada constelación en sus sentencias GSA. */
    private final Map<String, Boolean> gsaFix = new HashMap<>();
    private final Map<String, Integer> gsaUsed = new HashMap<>();
    private final Map<String, GsvTalker> gsvTalkers = new HashMap<>();
    private TrackerGpsStatus lastEmitted;
    private long lastEmitAt = Long.MIN_VALUE;

    private static final class GsvTalker {
        int visible;
        long at;
    }

    public synchronized void reset() {
        hasFix = false;
        lat = Double.NaN;
        lon = Double.NaN;
        ggaSats = -1;
        gsaSats = -1;
        ggaFix = false;
        gsaFix.clear();
        gsaUsed.clear();
        gsvTalkers.clear();
        lastEmitted = null;
        lastEmitAt = Long.MIN_VALUE;
    }

    /**
     * Procesa una sentencia NMEA. Devuelve el estado a publicar o null si la
     * sentencia no es válida, no aporta estado GPS o repite el último estado
     * dentro de {@link #REFRESH_INTERVAL_MS}.
     */
    public synchronized TrackerGpsStatus feed(String line, long now) {
        if (line == null) return null;
        String s = line.trim();
        if (s.length() < 7 || s.charAt(0) != '$') return null;
        String payload = payloadWithValidChecksum(s);
        if (payload == null) return null;
        String[] f = payload.split(",", -1);
        if (f.length < 2) return null;
        String type = f[0].toUpperCase(Locale.ROOT);
        if (type.length() < 5) return null;
        String kind = type.substring(type.length() - 3);
        boolean updated;
        switch (kind) {
            case "GGA":
                updated = applyGga(f);
                break;
            case "RMC":
                updated = applyRmc(f);
                break;
            case "GSA":
                updated = applyGsa(f, type);
                break;
            case "GSV":
                updated = applyGsv(f, type, now);
                break;
            default:
                return null;
        }
        if (!updated) return null;

        int sats;
        if (ggaSats >= 0) sats = ggaSats;
        else if (gsaSats >= 0) sats = gsaSats;
        else sats = visibleSats(now);

        TrackerGpsStatus status = new TrackerGpsStatus(true, hasFix, sats, hasFix ? lat : Double.NaN, hasFix ? lon : Double.NaN);
        if (lastEmitted != null && lastEmitAt != Long.MIN_VALUE
                && now >= lastEmitAt && now - lastEmitAt < REFRESH_INTERVAL_MS
                && lastEmitted.present == status.present
                && lastEmitted.fix == status.fix
                && lastEmitted.sats == status.sats
                && Double.compare(lastEmitted.lat, status.lat) == 0
                && Double.compare(lastEmitted.lon, status.lon) == 0) {
            return null;
        }
        lastEmitted = status;
        lastEmitAt = now;
        return status;
    }

    private void setPosition(String latText, String ns, String lonText, String ew) {
        double la = nmeaDegrees(latText, 2);
        double lo = nmeaDegrees(lonText, 3);
        if (Double.isNaN(la) || Double.isNaN(lo)) return;
        lat = "S".equalsIgnoreCase(ns.trim()) ? -la : la;
        lon = "W".equalsIgnoreCase(ew.trim()) ? -lo : lo;
    }

    /** «ddmm.mmmm» (o «dddmm.mmmm») a grados decimales; NaN si no se puede leer. */
    static double nmeaDegrees(String value, int degreeDigits) {
        try {
            String v = value.trim();
            if (v.length() <= degreeDigits) return Double.NaN;
            double degrees = Double.parseDouble(v.substring(0, degreeDigits));
            double minutes = Double.parseDouble(v.substring(degreeDigits));
            return degrees + minutes / 60.0;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    private boolean applyGga(String[] f) {
        if (f.length < 8) return false;
        int quality = parseInt(f[6], 0);
        int sats = parseInt(f[7], -1);
        if (sats >= 0) ggaSats = Math.min(99, sats);
        // TinyGPS++ da por buena la posición con calidad > 0 y coordenadas válidas.
        hasFix = quality > 0 && validCoords(f[2], f[3], f[4], f[5]);
        ggaFix = hasFix;
        if (hasFix) setPosition(f[2], f[3], f[4], f[5]);
        return true;
    }

    private boolean applyRmc(String[] f) {
        if (f.length < 7) return false;
        String status = f[2].trim();
        if (status.isEmpty()) return false;
        hasFix = "A".equalsIgnoreCase(status) && validCoords(f[3], f[4], f[5], f[6]);
        ggaFix = hasFix;
        if (hasFix) setPosition(f[3], f[4], f[5], f[6]);
        return true;
    }

    /**
     * Los receptores multiconstelación de estos equipos envían una GSA por constelación
     * ($GPGSA, $GLGSA, $GAGSA…) y las que no tienen satélites llegan con modo 1. Si la última
     * mandara, una constelación vacía anularía la fijación que acaba de dar otra o la GGA.
     */
    private boolean applyGsa(String[] f, String type) {
        if (f.length < 3) return false;
        int mode = parseInt(f[2], -1);
        if (mode < 0) return false;
        String talker = type.length() >= 2 ? type.substring(0, 2) : "GN";
        gsaFix.put(talker, mode >= 2);
        boolean any = ggaFix;
        int used = 0;
        for (Boolean fix : gsaFix.values()) {
            if (Boolean.TRUE.equals(fix)) any = true;
        }
        int end = Math.min(f.length, 15);
        for (int i = 3; i < end; i++) {
            if (parseInt(f[i], -1) > 0) used++;
        }
        if (mode >= 2) gsaUsed.put(talker, used);
        else gsaUsed.remove(talker);
        int total = 0;
        for (Integer n : gsaUsed.values()) total += n;
        hasFix = any;
        gsaSats = total;
        return true;
    }

    private boolean applyGsv(String[] f, String type, long now) {
        if (f.length < 4) return false;
        int numSv = parseInt(f[3], -1);
        if (numSv < 0) return false;
        String talker = type.substring(0, 2);
        if (talker.isEmpty()) talker = "GN";
        GsvTalker entry = gsvTalkers.get(talker);
        if (entry == null) {
            entry = new GsvTalker();
            gsvTalkers.put(talker, entry);
        }
        entry.visible = numSv;
        entry.at = now;
        return true;
    }

    private int visibleSats(long now) {
        int total = 0;
        boolean any = false;
        Iterator<Map.Entry<String, GsvTalker>> it = gsvTalkers.entrySet().iterator();
        while (it.hasNext()) {
            GsvTalker entry = it.next().getValue();
            if (now < entry.at || now - entry.at > GSV_TALKER_TTL_MS) {
                it.remove();
                continue;
            }
            total += entry.visible;
            any = true;
        }
        return any ? total : -1;
    }

    /** Devuelve la carga de la sentencia (sin '$' ni '*HH') si el checksum es válido. */
    private static String payloadWithValidChecksum(String s) {
        int star = s.indexOf('*');
        if (star < 0) return s.substring(1);
        if (star + 3 > s.length()) return null;
        String payload = s.substring(1, star);
        String expected = s.substring(star + 1, star + 3);
        int checksum = 0;
        for (int i = 0; i < payload.length(); i++) {
            checksum ^= payload.charAt(i);
        }
        String actual = String.format(Locale.ROOT, "%02X", checksum);
        return actual.equalsIgnoreCase(expected) ? payload : null;
    }

    private static boolean validCoords(String lat, String ns, String lon, String ew) {
        if (lat.isEmpty() || lon.isEmpty()) return false;
        if (!"N".equalsIgnoreCase(ns) && !"S".equalsIgnoreCase(ns)) return false;
        if (!"E".equalsIgnoreCase(ew) && !"W".equalsIgnoreCase(ew)) return false;
        try {
            double la = nmeaCoord(lat, "S".equalsIgnoreCase(ns));
            double lo = nmeaCoord(lon, "W".equalsIgnoreCase(ew));
            return GeoUtils.isValidPosition(la, lo);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static double nmeaCoord(String value, boolean negative) {
        double v = Double.parseDouble(value);
        double deg = Math.floor(v / 100.0);
        double min = v - deg * 100.0;
        if (min >= 60.0) throw new NumberFormatException("minutos");
        double result = deg + min / 60.0;
        return negative ? -result : result;
    }

    private static int parseInt(String s, int fallback) {
        if (s == null) return fallback;
        String t = s.trim();
        if (t.isEmpty()) return fallback;
        try {
            return Integer.parseInt(t);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
