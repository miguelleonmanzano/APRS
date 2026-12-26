package es.aprsnavigator.app.aprs;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reglas de los mensajes APRS de texto: limpieza, acuses y avisos del firmware Chirptenna. */
public final class MessageRules {
    public static final int MAX_TEXT = 67;

    // La especificación APRS escribe «ack» y «rej» en minúsculas. Sin distinguir mayúsculas,
    // palabras corrientes como «rejected» o «ackok» se tomaban por acuses y cerraban un
    // mensaje que nunca se había enviado.
    private static final Pattern ACK = Pattern.compile(
            "^(ack|rej)([A-Za-z0-9]{1,5})(\\}[A-Za-z0-9]{0,5})?$");
    private static final Pattern INCOMING_LOG =
            Pattern.compile("^(?:Mensaje de|Message from) ([A-Za-z0-9-]{1,9}): (.+)$");
    private static final Pattern NO_ACK_LOG =
            Pattern.compile("^(?:Sin acuse de|No ack from) ([A-Za-z0-9-]{1,9}) \\{([A-Za-z0-9]{1,5})\\}");
    private static final Pattern LOG_ID = Pattern.compile("\\{([A-Za-z0-9]{1,5})\\}\\s*$");
    // Indicativo con el que se puede abrir una conversación. Se admiten bases de hasta 7
    // caracteres (SV2ABCD, LZ1ABCD…) y SSID de 0 a 15, para no dejar fuera a estaciones
    // legítimas que sí aparecen en el mapa.
    private static final Pattern CALLSIGN =
            Pattern.compile("^[A-Z0-9]{3,7}(-([0-9]|1[0-5]))?$");

    private MessageRules() {
    }

    /** Deja el texto como puede viajar por APRS: ASCII sin tildes, sin «|~{» y de 67 como máximo. */
    public static String sanitize(String text) {
        if (text == null) return "";
        String plain = Normalizer.normalize(text, Normalizer.Form.NFD);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < plain.length(); i++) {
            char c = plain.charAt(i);
            if (c == '\n' || c == '\t') c = ' ';
            if (c >= 32 && c <= 126 && c != '|' && c != '~' && c != '{') out.append(c);
        }
        String clean = out.toString().trim();
        return clean.length() > MAX_TEXT ? clean.substring(0, MAX_TEXT).trim() : clean;
    }

    public static boolean isValidCallsign(String callsign) {
        return callsign != null && callsign.length() <= 9 && CALLSIGN.matcher(callsign).matches();
    }

    /** Número de mensaje sin el acuse incrustado («12}34» es «12»). */
    public static String cleanId(String id) {
        if (id == null) return "";
        int brace = id.indexOf('}');
        return (brace >= 0 ? id.substring(0, brace) : id).trim();
    }

    /** Número acusado si el texto es «ackNN» o «rejNN»; null si es un mensaje normal. */
    public static String ackedId(String text) {
        if (text == null) return null;
        Matcher m = ACK.matcher(text.trim());
        return m.matches() ? m.group(2) : null;
    }

    public static boolean isReject(String text) {
        return ackedId(text) != null && text.trim().toLowerCase(Locale.ROOT).startsWith("rej");
    }

    /** {remitente, texto} del aviso «Mensaje de X: texto», o null. */
    public static String[] incomingFromLog(String log) {
        if (log == null) return null;
        Matcher m = INCOMING_LOG.matcher(log.trim());
        return m.matches() ? new String[]{m.group(1).toUpperCase(Locale.ROOT), m.group(2).trim()} : null;
    }

    /** {destino, número} del aviso «Sin acuse de X {n}», o null. */
    public static String[] noAckFromLog(String log) {
        if (log == null) return null;
        Matcher m = NO_ACK_LOG.matcher(log.trim());
        return m.find() ? new String[]{m.group(1).toUpperCase(Locale.ROOT), m.group(2)} : null;
    }

    /** Número entre llaves al final de un aviso del firmware, o cadena vacía. */
    public static String idFromLog(String log) {
        if (log == null) return "";
        Matcher m = LOG_ID.matcher(log);
        return m.find() ? m.group(1) : "";
    }
}
