package es.aprsnavigator.app.aprs;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Convierte una trama TNC2 ({@code ORIGEN>DESTINO,DIGI1,DIGI2:informacion}) en una trama AX.25 UI
 * envuelta en KISS, que es lo que acepta por Bluetooth un tracker con BLE-KISS para transmitirla por
 * radio. Sin dependencias de Android.
 */
public final class Ax25Kiss {
    private static final int FEND = 0xC0;
    private static final int FESC = 0xDB;
    private static final int TFEND = 0xDC;
    private static final int TFESC = 0xDD;

    private Ax25Kiss() {
    }

    /** Trama KISS (puerto 0) lista para escribir en el tracker, o null si el TNC2 no es válido. */
    public static byte[] encodeTnc2(String tnc2) {
        byte[] ax25 = toAx25(tnc2);
        return ax25 == null ? null : kiss(ax25);
    }

    /** AX.25 UI (control 0x03, PID 0xF0) a partir de una línea TNC2; null si algún indicativo no es válido. */
    static byte[] toAx25(String tnc2) {
        if (tnc2 == null) return null;
        int gt = tnc2.indexOf('>');
        int colon = tnc2.indexOf(':');
        if (gt <= 0 || colon < gt) return null;
        String source = tnc2.substring(0, gt);
        String[] route = tnc2.substring(gt + 1, colon).split(",");
        byte[] info = tnc2.substring(colon + 1).getBytes(StandardCharsets.ISO_8859_1);
        if (route.length == 0 || route.length > 9) return null;

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        // Destino, origen y repetidores; solo el último campo de dirección lleva el bit de fin.
        String[] addresses = new String[route.length + 1];
        addresses[0] = route[0];
        addresses[1] = source;
        System.arraycopy(route, 1, addresses, 2, route.length - 1);
        for (int i = 0; i < addresses.length; i++) {
            if (!address(out, addresses[i].trim(), i == addresses.length - 1)) return null;
        }
        out.write(0x03);
        out.write(0xF0);
        out.write(info, 0, info.length);
        return out.toByteArray();
    }

    private static boolean address(ByteArrayOutputStream out, String text, boolean last) {
        String call = text.toUpperCase(Locale.ROOT);
        int ssid = 0;
        int dash = call.indexOf('-');
        if (dash >= 0) {
            try {
                ssid = Integer.parseInt(call.substring(dash + 1));
            } catch (NumberFormatException e) {
                return false;
            }
            call = call.substring(0, dash);
        }
        if (call.isEmpty() || call.length() > 6 || ssid < 0 || ssid > 15) return false;
        for (int i = 0; i < 6; i++) {
            char c = i < call.length() ? call.charAt(i) : ' ';
            if (!(c == ' ' || (c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z'))) return false;
            out.write(c << 1);
        }
        out.write(0x60 | (ssid << 1) | (last ? 1 : 0));
        return true;
    }

    private static byte[] kiss(byte[] frame) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(FEND);
        out.write(0x00);
        for (byte b : frame) {
            int v = b & 0xFF;
            if (v == FEND) {
                out.write(FESC);
                out.write(TFEND);
            } else if (v == FESC) {
                out.write(FESC);
                out.write(TFESC);
            } else {
                out.write(v);
            }
        }
        out.write(FEND);
        return out.toByteArray();
    }
}
