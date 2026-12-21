package es.aprsnavigator.app.aprs;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Decodificador de tramas KISS + AX.25 (UI) a una línea APRS TNC2.
 * Se usa con trackers TNC/KISS que envían la trama binaria por Bluetooth o TCP.
 */
public final class KissDecoder {
    private KissDecoder() {
    }

    /**
     * @param frame bytes de una trama KISS sin los delimitadores FEND (incluye el byte de comando)
     * @return línea TNC2 «SRC>DEST,HOP:info» o null si no es una trama de datos AX.25 válida
     */
    public static String decodeKissFrame(byte[] frame, int length) {
        if (length < 2) return null;
        int command = frame[0] & 0xFF;
        if ((command & 0x0F) != 0) return null; // solo tramas de datos del puerto 0
        return decodeAx25(frame, 1, length);
    }

    static String decodeAx25(byte[] frame, int offset, int length) {
        int pos = offset;
        if (length - pos < 16) return null; // destino + origen + control + PID

        Address destination = readAddress(frame, pos, length);
        if (destination == null) return null;
        pos += 7;
        Address source = readAddress(frame, pos, length);
        if (source == null) return null;
        pos += 7;
        if (!AprsParser.isValidCallsign(source.text)) return null;

        List<String> hops = new ArrayList<>();
        boolean moreAddresses = hasMoreAddresses(frame, pos - 7);
        int safety = 0;
        while (moreAddresses && safety++ < 8 && length - pos >= 7) {
            Address hop = readAddress(frame, pos, length);
            if (hop == null) break;
            boolean hasMore = hasMoreAddresses(frame, pos);
            pos += 7;
            if (hop.text.isEmpty()) break;
            hops.add(hop.text + (hop.repeated ? "*" : ""));
            moreAddresses = hasMore;
            if (hop.repeated) {
                // En AX.25 el bit H marca el último repetidor que procesó la trama.
                break;
            }
        }
        if (length - pos < 2) return null;
        int control = frame[pos] & 0xFF;
        int pid = frame[pos + 1] & 0xFF;
        pos += 2;
        if (control != 0x03) return null; // solo UI
        if (pid != 0xF0 && pid != 0xCF) return null; // sin capa 3 / texto
        if (pos > length) return null;
        String info = new String(frame, pos, length - pos, StandardCharsets.ISO_8859_1);
        // Algunos TNC añaden relleno al final.
        info = info.replace("\u0000", "");
        if (info.trim().isEmpty()) return null;

        StringBuilder out = new StringBuilder();
        out.append(source.text).append('>').append(destination.text);
        for (String hop : hops) {
            out.append(',').append(hop);
        }
        out.append(':').append(info);
        return out.toString();
    }

    private static boolean hasMoreAddresses(byte[] frame, int ssidPos) {
        return ssidPos + 6 < frame.length && (frame[ssidPos + 6] & 0x80) == 0;
    }

    private static Address readAddress(byte[] frame, int pos, int length) {
        if (length - pos < 7) return null;
        StringBuilder call = new StringBuilder(6);
        for (int i = 0; i < 6; i++) {
            int c = (frame[pos + i] & 0xFF) >> 1;
            if (c == 0x20) continue;
            if (!((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9'))) {
                return null;
            }
            call.append((char) c);
        }
        if (call.length() == 0) return null;
        int ssidByte = frame[pos + 6] & 0xFF;
        int ssid = (ssidByte >> 1) & 0x0F;
        boolean repeated = (ssidByte & 0x80) != 0;
        String text = call.toString().toUpperCase(Locale.ROOT) + (ssid > 0 ? "-" + ssid : "");
        return new Address(text, repeated);
    }

    private static final class Address {
        final String text;
        final boolean repeated;

        Address(String text, boolean repeated) {
            this.text = text;
            this.repeated = repeated;
        }
    }
}
