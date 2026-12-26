package es.aprsnavigator.app.service;

import java.util.List;
import java.util.Locale;

/**
 * Decide qué dispositivos BLE anunciados son trackers APRS compatibles con la app y elige
 * el mejor candidato para la conexión automática.
 *
 * Se considera tracker compatible al que anuncia el servicio BLE-KISS, Nordic UART (NUS)
 * o HM-10, o cuyo nombre lo identifica claramente como tracker APRS/LoRa (Chirptenna,
 * APRS, LoRa Tracker…). El tracker recordado en preferencias tiene siempre prioridad.
 *
 * Sin dependencias de Android para poder probarlo con JUnit en la JVM.
 */
public final class TrackerSelector {
    public static final String UUID_KISS_SERVICE = "00000001-ba2a-46c9-ae49-01b0961f68bb";
    public static final String UUID_NUS_SERVICE = "6e400001-b5a3-f393-e0a9-e50e24dcca9e";
    public static final String UUID_HM10_SERVICE = "0000ffe0-0000-1000-8000-00805f9b34fb";

    // Nombres con los que se anuncian los trackers e iGates LoRa más habituales.
    private static final String[] NAME_HINTS = {
            "chirptenna", "aprs", "loraprs", "lora tracker", "lora tnc", "aprs tracker",
            "lora", "tracker", "igate", "t-beam", "tbeam", "heltec", "ttgo", "lilygo", "rak"
    };
    private static final int SCORE_SAVED = 10000;
    private static final int SCORE_KISS = 4000;
    private static final int SCORE_NUS = 3000;
    private static final int SCORE_HM10 = 2000;
    private static final int SCORE_NAME = 1000;

    public static final class Device {
        public final String address;
        public final String name;
        public final int rssi;
        public final List<String> serviceUuids;

        public Device(String address, String name, int rssi, List<String> serviceUuids) {
            this.address = address == null ? "" : address.trim();
            this.name = name == null ? "" : name.trim();
            this.rssi = rssi;
            this.serviceUuids = serviceUuids;
        }
    }

    private TrackerSelector() {
    }

    public static boolean isSaved(Device d, String savedMac) {
        if (d == null || d.address.isEmpty() || savedMac == null) return false;
        return d.address.equalsIgnoreCase(savedMac.trim());
    }

    /** Puntuación de compatibilidad (0 = no parece un tracker APRS compatible). */
    public static int score(Device d, String savedMac) {
        if (d == null || d.address.isEmpty()) return 0;
        int score = 0;
        if (hasUuid(d.serviceUuids, UUID_KISS_SERVICE)) score = SCORE_KISS;
        else if (hasUuid(d.serviceUuids, UUID_NUS_SERVICE)) score = SCORE_NUS;
        else if (hasUuid(d.serviceUuids, UUID_HM10_SERVICE)) score = SCORE_HM10;
        if (score == 0 && hasNameHint(d.name)) score = SCORE_NAME;
        // El tracker recordado siempre es candidato aunque su anuncio no traiga nombre ni UUID.
        if (isSaved(d, savedMac)) return SCORE_SAVED + Math.max(score, 1);
        return score;
    }

    public static boolean isSupported(Device d, String savedMac) {
        return score(d, savedMac) > 0;
    }

    /**
     * Mejor candidato: primero el tracker recordado, después BLE-KISS > NUS > HM-10 >
     * nombre reconocible y, a igualdad de prioridad, el de mayor RSSI.
     */
    public static Device chooseBest(List<Device> devices, String savedMac) {
        if (devices == null) return null;
        Device best = null;
        int bestScore = 0;
        for (Device d : devices) {
            int s = score(d, savedMac);
            if (s == 0) continue;
            if (best == null || s > bestScore || (s == bestScore && d.rssi > best.rssi)) {
                best = d;
                bestScore = s;
            }
        }
        return best;
    }

    private static boolean hasUuid(List<String> uuids, String wanted) {
        if (uuids == null) return false;
        for (String u : uuids) {
            if (u == null) continue;
            if (shortToFull(u).equals(wanted)) return true;
        }
        return false;
    }

    // ParcelUuid.toString() suele devolver el UUID de 128 bits completo; por si algún
    // anuncio usa la forma corta (p. ej. «ffe0»), se normaliza a la base Bluetooth.
    private static String shortToFull(String uuid) {
        String u = uuid.trim().toLowerCase(Locale.ROOT);
        if (u.length() == 4) return "0000" + u + "-0000-1000-8000-00805f9b34fb";
        if (u.length() == 8) return u + "-0000-1000-8000-00805f9b34fb";
        return u;
    }

    private static boolean hasNameHint(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT);
        for (String hint : NAME_HINTS) {
            if (n.contains(hint)) return true;
        }
        return false;
    }
}
