package es.aprsnavigator.app.aprs;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Indicativo propio del tracker leido de su propia informacion: el evento {@code status} del
 * firmware, el origen de sus tramas transmitidas ({@code evt=tx}), el nombre que anuncia por
 * Bluetooth o las cadenas que expone el perfil GATT (Device Name, Model Number, Serial Number…).
 * Así la app puede saber «quién somos» con cualquier tracker, no solo con Chirptenna.
 */
public final class OwnCallsign {
    /**
     * Indicativo amateur: prefijo de 1-2 caracteres (que puede empezar por dígito, como 9A1ABC
     * o 2E0ABC), dígito de región, 1-4 letras de sufijo y SSID opcional de 0 a 15. Los bordes
     * evitan capturar piezas de nombres de producto.
     */
    private static final Pattern SHAPE = Pattern.compile(
            "(?<![A-Z0-9-])([A-Z0-9]{1,2}[0-9][A-Z]{1,4})(?:-([0-9]|1[0-5]))?(?![A-Z0-9-])");

    /** Indicativos de ejemplo que traen de fábrica algunos firmwares: no son el del usuario. */
    private static final java.util.Set<String> PLACEHOLDERS = new java.util.HashSet<>(
            java.util.Arrays.asList("N0CALL", "NOCALL", "MYCALL", "NOCALL-0", "N0CALL-0",
                    "A0AAA", "AB0CDE", "CALLSIGN"));

    private OwnCallsign() {
    }

    /**
     * Primer indicativo válido encontrado en un texto libre. Devuelve null si el texto no parece
     * llevar ninguno (nombres como {@code LoRaTracker5} o {@code Chirptenna APRS-43E4} no lo son).
     */
    public static String fromText(String text) {
        if (text == null || text.isEmpty()) return null;
        Matcher m = SHAPE.matcher(text.toUpperCase(Locale.ROOT));
        while (m.find()) {
            String base = m.group(1);
            String ssid = m.group(2);
            String call = ssid == null ? base : base + "-" + ssid;
            if (!AprsParser.isValidCallsign(call)) continue;
            if (PLACEHOLDERS.contains(base) || PLACEHOLDERS.contains(call)) continue;
            return call;
        }
        return null;
    }

    /** true si el texto parece llevar un indicativo. */
    public static boolean hasCallsign(String text) {
        return fromText(text) != null;
    }
}
