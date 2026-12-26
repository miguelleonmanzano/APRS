package es.aprsnavigator.app.data;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import android.content.SharedPreferences;
import android.content.SharedPreferences.Editor;

import java.util.HashMap;
import java.util.Map;

/**
 * Prueba de regresión para el fallo EA5XXX: al instalar la APK otra persona y conectar su
 * tracker, la app nunca debe mostrar el indicativo del autor ({@code tracker_callsign} legacy)
 * como indicativo propio de un equipo distinto. Cada tracker tiene su propio
 * {@code own_call_<MAC>}.
 */
public class AppPrefsTest {

    private static final String MAC_A = "AA:BB:CC:DD:EE:01";
    private static final String MAC_B = "AA:BB:CC:DD:EE:02";

    /** SharedPreferences falso respaldado por un mapa, para tests JVM sin Context de Android. */
    private static SharedPreferences fakePrefs(Map<String, Object> values) {
        return new SharedPreferences() {
            @Override public Map<String, ?> getAll() { return new HashMap<>(values); }
            @Override public String getString(String key, String defValue) {
                Object v = values.get(key);
                return v instanceof String ? (String) v : defValue;
            }
            @Override public int getInt(String key, int defValue) { return defValue; }
            @Override public long getLong(String key, long defValue) { return defValue; }
            @Override public float getFloat(String key, float defValue) { return defValue; }
            @Override public boolean getBoolean(String key, boolean defValue) {
                Object v = values.get(key);
                return v instanceof Boolean ? (Boolean) v : defValue;
            }
            @Override public boolean contains(String key) { return values.containsKey(key); }
            @Override public java.util.Set<String> getStringSet(String key, java.util.Set<String> defValue) {
                return defValue;
            }
            @Override public Editor edit() {
                return new Editor() {
                    @Override public Editor putString(String key, String value) {
                        values.put(key, value); return this;
                    }
                    @Override public Editor putBoolean(String key, boolean value) {
                        values.put(key, value); return this;
                    }
                    @Override public Editor putStringSet(String key, java.util.Set<String> value) {
                        values.put(key, value); return this;
                    }
                    @Override public Editor putInt(String key, int value) {
                        throw new UnsupportedOperationException();
                    }
                    @Override public Editor putLong(String key, long value) {
                        throw new UnsupportedOperationException();
                    }
                    @Override public Editor putFloat(String key, float value) {
                        throw new UnsupportedOperationException();
                    }
                    @Override public Editor remove(String key) { values.remove(key); return this; }
                    @Override public Editor clear() { values.clear(); return this; }
                    @Override public boolean commit() { return true; }
                    @Override public void apply() {}
                };
            }
            @Override
            public void registerOnSharedPreferenceChangeListener(
                    OnSharedPreferenceChangeListener listener) {}
            @Override
            public void unregisterOnSharedPreferenceChangeListener(
                    OnSharedPreferenceChangeListener listener) {}
        };
    }

    @Test
    public void macVaciaNoDevuelveLegacyGeneral() {
        Map<String, Object> values = new HashMap<>();
        values.put(AppPrefs.KEY_TRACKER_CALLSIGN, "EA5XXX"); // legacy general del autor
        SharedPreferences prefs = fakePrefs(values);
        // Clave vacía (sin MAC): nunca debe devolver el legacy general.
        assertEquals("", AppPrefs.resolveOwnCallsign(prefs, "",
                AppPrefs.SOURCE_BLE, "", ""));
    }

    @Test
    public void trackerDistintoNoHeredaIndicativoDelOtro() {
        Map<String, Object> values = new HashMap<>();
        // Equipo A ya tiene su indicativo guardado.
        values.put(AppPrefs.OWN_CALL_PREFIX + macKey(MAC_A), "EA5XXX-7");
        // El equipo B no tiene indicativo propio.
        SharedPreferences prefs = fakePrefs(values);
        String forB = AppPrefs.resolveOwnCallsign(prefs, MAC_B,
                AppPrefs.SOURCE_BLE, MAC_B, "");
        assertEquals("", forB); // no hereda EA5XXX-7 del equipo A
    }

    @Test
    public void legacyGeneralNoSePropagaATrackerDiferente() {
        Map<String, Object> values = new HashMap<>();
        // tracker_callsign legacy del autor (EA5XXX) y migración aún no hecha.
        values.put(AppPrefs.KEY_TRACKER_CALLSIGN, "EA5XXX");
        values.put(AppPrefs.KEY_OWN_CALL_MIGRATED, false);
        SharedPreferences prefs = fakePrefs(values);
        // Consultamos el equipo B (MAC distinto al recordado MAC_A): no debe heredar EA5XXX.
        String forB = AppPrefs.resolveOwnCallsign(prefs, MAC_B,
                AppPrefs.SOURCE_BLE, MAC_A, "");
        assertEquals("", forB);
        // La migración no debe haberse aplicado al equipo B.
        assertNull(values.get(AppPrefs.OWN_CALL_PREFIX + macKey(MAC_B)));
    }

    @Test
    public void legadoSoloAlEquipoRecordado() {
        Map<String, Object> values = new HashMap<>();
        values.put(AppPrefs.KEY_TRACKER_CALLSIGN, "EA5XXX");
        values.put(AppPrefs.KEY_OWN_CALL_MIGRATED, false);
        SharedPreferences prefs = fakePrefs(values);
        // El equipo recordado (BLE) es MAC_A: la migración le asigna EA5XXX.
        String forA = AppPrefs.resolveOwnCallsign(prefs, MAC_A,
                AppPrefs.SOURCE_BLE, MAC_A, "");
        assertEquals("EA5XXX", forA);
        assertEquals("EA5XXX", values.get(AppPrefs.OWN_CALL_PREFIX + macKey(MAC_A)));
        // Ya marcada como migrada: no se reintenta.
        assertEquals(true, values.get(AppPrefs.KEY_OWN_CALL_MIGRATED));
    }

    @Test
    public void yaMigradoNoDevuelveLegacy() {
        Map<String, Object> values = new HashMap<>();
        values.put(AppPrefs.KEY_TRACKER_CALLSIGN, "EA5XXX");
        values.put(AppPrefs.KEY_OWN_CALL_MIGRATED, true);
        SharedPreferences prefs = fakePrefs(values);
        assertEquals("", AppPrefs.resolveOwnCallsign(prefs, MAC_A,
                AppPrefs.SOURCE_BLE, MAC_A, ""));
    }

    private static String macKey(String mac) {
        return mac == null ? "" : mac.trim().toUpperCase().replace(" ", "");
    }
}
