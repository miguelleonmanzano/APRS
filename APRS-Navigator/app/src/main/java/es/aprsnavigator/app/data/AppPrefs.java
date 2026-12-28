package es.aprsnavigator.app.data;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/** Preferencias de conexión y comportamiento de la app. */
public final class AppPrefs {
    public static final String SOURCE_SPP = "spp";
    public static final String SOURCE_BLE = "ble";
    public static final String SOURCE_TCP = "tcp";

    private static final String FILE = "aprs_navigator_prefs";
    private static final String KEY_SOURCE = "source_type";
    private static final String KEY_SPP_MAC = "spp_mac";
    private static final String KEY_SPP_NAME = "spp_name";
    private static final String KEY_BLE_MAC = "ble_mac";
    private static final String KEY_BLE_NAME = "ble_name";
    private static final String KEY_TCP_HOST = "tcp_host";
    private static final String KEY_TCP_PORT = "tcp_port";
    private static final String KEY_AUTO_RECONNECT = "auto_reconnect";
    private static final String KEY_AUTO_FOLLOW = "auto_follow";
    private static final String KEY_SHOULD_RECONNECT = "should_reconnect";
    private static final String KEY_NODE_MAX_AGE_HOURS = "node_max_age_hours";
    private static final String KEY_SOUND_ENABLED = "sound_enabled";
    private static final String KEY_LOCATION_PERMISSION_ASKED = "location_permission_asked";
    static final String KEY_TRACKER_CALLSIGN = "tracker_callsign";
    static final String KEY_TRACKER_CALLSIGN_MAC = "tracker_callsign_mac";
    static final String KEY_TRACKER_CALLSIGN_FROM = "tracker_callsign_from";
    private static final String KEY_KNOWN_BLE = "known_ble";
    private static final String KEY_ALWAYS_CONNECT = "always_connect";
    private static final String KNOWN_NAME_PREFIX = "known_name_";
    static final String OWN_CALL_PREFIX = "own_call_";
    private static final String OWN_CALL_FROM_PREFIX = "own_call_from_";
    static final String KEY_OWN_CALL_MIGRATED = "own_call_migrated";
    public static final int DEFAULT_NODE_MAX_AGE_HOURS = 24;

    /** Origen del indicativo propio: de dónde lo ha sacado la app. */
    public static final String CALL_FROM_STATUS = "status";
    public static final String CALL_FROM_TX = "tx";
    public static final String CALL_FROM_GATT = "gatt";
    public static final String CALL_FROM_NAME = "nombre";
    public static final String CALL_FROM_DEDUCTED = "deducido";
    public static final String CALL_FROM_STORED = "guardado";
    public static final String CALL_FROM_MANUAL = "manual";

    private AppPrefs() {
    }

    private static SharedPreferences p(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static String sourceLabel(String type) {
        if (type == null) return "Sin conexión";
        switch (type) {
            case SOURCE_SPP:
                return "Bluetooth SPP";
            case SOURCE_BLE:
                return "Bluetooth LE";
            case SOURCE_TCP:
                return "Red local (TCP)";
            default:
                return "Sin conexión";
        }
    }

    public static String getSourceType(Context c) {
        String v = p(c).getString(KEY_SOURCE, SOURCE_SPP);
        // Cualquier valor desconocido (incluida la antigua fuente "demo", ya retirada) vuelve a SPP.
        if (!SOURCE_SPP.equals(v) && !SOURCE_BLE.equals(v) && !SOURCE_TCP.equals(v)) {
            return SOURCE_SPP;
        }
        return v;
    }

    public static void setSourceType(Context c, String type) {
        p(c).edit().putString(KEY_SOURCE, type).apply();
    }

    public static String getSppMac(Context c) {
        return p(c).getString(KEY_SPP_MAC, "");
    }

    public static String getSppName(Context c) {
        return p(c).getString(KEY_SPP_NAME, "");
    }

    public static void setSppDevice(Context c, String mac, String name) {
        p(c).edit().putString(KEY_SPP_MAC, mac == null ? "" : mac)
                .putString(KEY_SPP_NAME, name == null ? "" : name).apply();
    }

    public static String getBleMac(Context c) {
        return p(c).getString(KEY_BLE_MAC, "");
    }

    public static String getBleName(Context c) {
        return p(c).getString(KEY_BLE_NAME, "");
    }

    public static void setBleDevice(Context c, String mac, String name) {
        p(c).edit().putString(KEY_BLE_MAC, mac == null ? "" : mac)
                .putString(KEY_BLE_NAME, name == null ? "" : name).apply();
    }

    public static String getTcpHost(Context c) {
        return p(c).getString(KEY_TCP_HOST, "192.168.1.50");
    }

    public static int getTcpPort(Context c) {
        return p(c).getInt(KEY_TCP_PORT, 8001);
    }

    public static void setTcp(Context c, String host, int port) {
        p(c).edit().putString(KEY_TCP_HOST, host == null ? "" : host.trim())
                .putInt(KEY_TCP_PORT, port).apply();
    }

    public static boolean isAutoReconnect(Context c) {
        return p(c).getBoolean(KEY_AUTO_RECONNECT, true);
    }

    public static void setAutoReconnect(Context c, boolean value) {
        p(c).edit().putBoolean(KEY_AUTO_RECONNECT, value).apply();
    }

    public static boolean isAutoFollow(Context c) {
        return p(c).getBoolean(KEY_AUTO_FOLLOW, true);
    }

    public static void setAutoFollow(Context c, boolean value) {
        p(c).edit().putBoolean(KEY_AUTO_FOLLOW, value).apply();
    }

    /** Indica que había una conexión activa (para reintentar si el sistema reinicia el servicio). */
    public static boolean shouldReconnect(Context c) {
        return p(c).getBoolean(KEY_SHOULD_RECONNECT, false);
    }

    public static void setShouldReconnect(Context c, boolean value) {
        p(c).edit().putBoolean(KEY_SHOULD_RECONNECT, value).apply();
    }

    /** Ventana de tiempo (en horas) para mostrar nodos. Por defecto, 6 horas. */
    public static int getNodeMaxAgeHours(Context c) {
        int value = p(c).getInt(KEY_NODE_MAX_AGE_HOURS, DEFAULT_NODE_MAX_AGE_HOURS);
        return value < 1 ? DEFAULT_NODE_MAX_AGE_HOURS : value;
    }

    public static void setNodeMaxAgeHours(Context c, int hours) {
        p(c).edit().putInt(KEY_NODE_MAX_AGE_HOURS, Math.max(1, hours)).apply();
    }

    /** Aviso sonoro corto al recibir una posición o baliza. Activado por defecto. */
    public static boolean isSoundEnabled(Context c) {
        return p(c).getBoolean(KEY_SOUND_ENABLED, true);
    }

    public static void setSoundEnabled(Context c, boolean value) {
        p(c).edit().putBoolean(KEY_SOUND_ENABLED, value).apply();
    }

    /** true si ya se pidió automáticamente el permiso de ubicación al mostrar el mapa. */
    public static boolean isLocationPermissionAsked(Context c) {
        return p(c).getBoolean(KEY_LOCATION_PERMISSION_ASKED, false);
    }

    public static void setLocationPermissionAsked(Context c, boolean value) {
        p(c).edit().putBoolean(KEY_LOCATION_PERMISSION_ASKED, value).apply();
    }

    // ---------------------------------------------------------------------
    // Indicativo propio del tracker (nuestro nodo), guardado por dispositivo
    // ---------------------------------------------------------------------

    /** Indicativo propio de último momento (retrocompatible con las versiones anteriores). */
    public static String getTrackerCallsign(Context c) {
        return p(c).getString(KEY_TRACKER_CALLSIGN, "");
    }

    public static void setTrackerCallsign(Context c, String callsign) {
        p(c).edit().putString(KEY_TRACKER_CALLSIGN, callsign == null ? "" : callsign.trim()).apply();
    }

    /**
     * Indicativo propio guardado para un equipo concreto. Si ese equipo aún no lo ha dado se
     * devuelve vacío: nunca se hereda el de otro tracker ni el valor legacy general de una
     * versión anterior. Cada tracker tiene su propio `own_call_<MAC>`.
     */
    public static String getOwnCallsign(Context c, String mac) {
        return resolveOwnCallsign(p(c), mac,
                getSourceType(c), getBleMac(c), getSppMac(c));
    }

    /**
     * Lógica pura de decisión del indicativo propio. Recibe las preferencias ya resueltas para
     * poder probarla sin un {@link Context} de Android.
     */
    static String resolveOwnCallsign(SharedPreferences prefs, String mac,
            String sourceType, String bleMac, String sppMac) {
        String key = macKey(mac);
        if (key.isEmpty()) return "";
        String stored = prefs.getString(OWN_CALL_PREFIX + key, "");
        if (!stored.isEmpty()) return stored;
        if (prefs.getBoolean(KEY_OWN_CALL_MIGRATED, false)) return "";
        // Migración única: versiones antiguas guardaban un solo indicativo general en
        // tracker_callsign. Se asigna solo al equipo recordado (la fuente activa), nunca a
        // otro tracker, y solo si ese equipo es realmente quien se está consultando.
        String legacy = prefs.getString(KEY_TRACKER_CALLSIGN, "");
        String remembered = SOURCE_SPP.equals(sourceType) ? macKey(sppMac) : macKey(bleMac);
        SharedPreferences.Editor editor = prefs.edit().putBoolean(KEY_OWN_CALL_MIGRATED, true);
        if (!legacy.isEmpty() && !remembered.isEmpty() && remembered.equals(key)) {
            editor.putString(OWN_CALL_PREFIX + key, legacy);
            editor.putString(OWN_CALL_FROM_PREFIX + key, CALL_FROM_STORED);
            editor.putString(KEY_TRACKER_CALLSIGN_MAC, key);
            editor.putString(KEY_TRACKER_CALLSIGN_FROM, CALL_FROM_STORED);
            editor.apply();
            return legacy;
        }
        editor.apply();
        return "";
    }

    /** Dirección (normalizada) del equipo recordado para la fuente activa. */
    public static String rememberedMac(Context c) {
        String type = getSourceType(c);
        String mac = SOURCE_SPP.equals(type) ? getSppMac(c) : getBleMac(c);
        return macKey(mac);
    }

    /** De dónde salió el indicativo propio de ese equipo ({@link #CALL_FROM_STATUS}, etc.). */
    public static String getOwnCallsignSource(Context c, String mac) {
        String key = macKey(mac);
        if (key.isEmpty()) return "";
        return p(c).getString(OWN_CALL_FROM_PREFIX + key, "");
    }

    /** Guarda el indicativo propio de un tracker concreto y lo deja como vigente. */
    public static void setOwnCallsign(Context c, String mac, String callsign, String source) {
        String clean = callsign == null ? "" : callsign.trim().toUpperCase(Locale.ROOT);
        String key = macKey(mac);
        String from = source == null ? "" : source;
        SharedPreferences.Editor editor = p(c).edit()
                .putString(KEY_TRACKER_CALLSIGN, clean)
                .putString(KEY_TRACKER_CALLSIGN_MAC, key)
                .putString(KEY_TRACKER_CALLSIGN_FROM, from);
        if (!key.isEmpty()) {
            editor.putString(OWN_CALL_PREFIX + key, clean);
            editor.putString(OWN_CALL_FROM_PREFIX + key, from);
        }
        editor.apply();
    }

    /**
     * Trackers BLE a los que la app se ha conectado, con el último usado primero. Incluye los
     * configurados en versiones anteriores (tienen SSID o indicativo guardado).
     */
    public static Set<String> getKnownBleTrackers(Context c) {
        Set<String> known = new LinkedHashSet<>();
        String last = macKey(getBleMac(c));
        if (!last.isEmpty()) known.add(last);
        for (String mac : p(c).getStringSet(KEY_KNOWN_BLE, new HashSet<>())) known.add(macKey(mac));
        String spp = macKey(getSppMac(c));
        for (String name : p(c).getAll().keySet()) {
            String mac = name.startsWith(KEY_TRACKER_SSID) ? name.substring(KEY_TRACKER_SSID.length())
                    : name.startsWith(OWN_CALL_PREFIX) ? name.substring(OWN_CALL_PREFIX.length()) : "";
            if (mac.matches("([0-9A-F]{2}:){5}[0-9A-F]{2}") && !mac.equals(spp)) known.add(mac);
        }
        return known;
    }

    /**
     * true si el usuario pidió conectar siempre con su equipo al abrir la app. Entonces no se
     * busca ni se pregunta nada: se va directo a él.
     */
    public static boolean isAlwaysConnect(Context c) {
        return p(c).getBoolean(KEY_ALWAYS_CONNECT, false);
    }

    public static void setAlwaysConnect(Context c, boolean always) {
        p(c).edit().putBoolean(KEY_ALWAYS_CONNECT, always).apply();
    }

    public static void addKnownBleTracker(Context c, String mac, String name) {
        String key = macKey(mac);
        if (key.isEmpty()) return;
        Set<String> known = new HashSet<>(p(c).getStringSet(KEY_KNOWN_BLE, new HashSet<>()));
        known.add(key);
        SharedPreferences.Editor editor = p(c).edit().putStringSet(KEY_KNOWN_BLE, known);
        if (name != null && !name.isEmpty()) editor.putString(KNOWN_NAME_PREFIX + key, name);
        editor.apply();
    }

    public static String getKnownBleName(Context c, String mac) {
        String key = macKey(mac);
        if (key.equals(macKey(getBleMac(c)))) return getBleName(c);
        return p(c).getString(KNOWN_NAME_PREFIX + key, "");
    }

    private static String key(String value) {
        return value == null ? "" : value;
    }

    private static String macKey(String mac) {
        return key(mac).trim().toUpperCase(Locale.ROOT).replace(" ", "");
    }

    /** SSID (número de estación auxiliar) guardado por dirección Bluetooth. */
    public static final String KEY_TRACKER_SSID = "tracker_ssid_";

    public static String getTrackerSsid(Context c, String mac) {
        String key = KEY_TRACKER_SSID + macKey(mac);
        return p(c).getString(key, "0");
    }

    public static void setTrackerSsid(Context c, String mac, String ssid) {
        String key = KEY_TRACKER_SSID + macKey(mac);
        p(c).edit().putString(key, ssid == null ? "0" : ssid).apply();
    }
}
