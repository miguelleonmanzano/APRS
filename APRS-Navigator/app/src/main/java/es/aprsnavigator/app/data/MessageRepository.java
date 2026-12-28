package es.aprsnavigator.app.data;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

import es.aprsnavigator.app.model.ChatMessage;

/** Mensajes guardados en el teléfono. Todas las llamadas se hacen desde el hilo principal. */
public class MessageRepository {
    public interface Listener {
        void onMessagesChanged();
    }

    /** El firmware reintenta unos 7,5 minutos; pasado este plazo ya no habrá acuse. */
    private static final long PENDING_MS = 10 * 60 * 1000L;
    /** Repetición del firmware con el mismo número de mensaje: no es un mensaje nuevo. */
    private static final long DUPLICATE_MS = 30 * 60 * 1000L;
    /**
     * Sin número de mensaje solo se descartan las copias inmediatas (los ecos de dos
     * digipeaters). Con una ventana larga se perdían mensajes repetidos a propósito, que en
     * APRS son de lo más normal («ok», «?», «recibido»).
     */
    private static final long DUPLICATE_NO_ID_MS = 90 * 1000L;
    /** Lo que se conserva en disco. */
    private static final long RETENTION_MS = 90L * 24 * 3_600_000L;
    private static final String COLUMNS = "id, peer, text, msg_id, outgoing, read, state, ts";

    private final AprsDatabase helper;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());

    public MessageRepository(AprsDatabase helper) {
        this.helper = helper;
    }

    public void addListener(Listener l) {
        if (l != null && !listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    private void changed() {
        // La limpieza periódica corre en un hilo de fondo; la interfaz solo se puede tocar
        // desde el hilo principal.
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            for (Listener l : listeners) l.onMessagesChanged();
        } else {
            main.post(() -> {
                for (Listener l : listeners) l.onMessagesChanged();
            });
        }
    }

    private SQLiteDatabase db() {
        return helper.getWritableDatabase();
    }

    private static String call(String callsign) {
        return callsign == null ? "" : callsign.trim().toUpperCase(Locale.ROOT);
    }

    private long insert(String peer, String text, String msgId, boolean outgoing, int state, String origin) {
        ContentValues v = new ContentValues();
        v.put("peer", call(peer));
        v.put("text", text);
        v.put("msg_id", msgId);
        v.put("outgoing", outgoing ? 1 : 0);
        v.put("read", outgoing ? 1 : 0);
        v.put("state", state);
        v.put("ts", System.currentTimeMillis());
        v.put("origin", origin);
        long id = db().insert("messages", null, v);
        changed();
        return id;
    }

    private void supersedePending() {
        ContentValues v = new ContentValues();
        v.put("state", ChatMessage.SUPERSEDED);
        db().update("messages", v, "outgoing = 1 AND state = " + ChatMessage.SENDING, null);
    }

    public void addOutgoing(String peer, String text, String origin) {
        addOutgoing(peer, text, "", origin);
    }

    /** Mensaje enviado por la propia app, que ya conoce el número con el que lo ha transmitido. */
    public void addOutgoing(String peer, String text, String msgId, String origin) {
        supersedePending();
        insert(peer, text, msgId == null ? "" : msgId, true, ChatMessage.SENDING, origin);
    }

    /** El tracker ha transmitido un mensaje: completa el número o anota uno enviado desde él. */
    public void onTransmitted(String peer, String text, String msgId, String origin) {
        ContentValues v = new ContentValues();
        v.put("msg_id", msgId);
        int updated = db().update("messages", v,
                "outgoing = 1 AND peer = ? AND text = ? AND msg_id = '' AND state = " + ChatMessage.SENDING,
                new String[]{call(peer), text});
        if (updated > 0) {
            changed();
            return;
        }
        if (exists(peer, text, msgId, true)) return; // reintento del firmware
        supersedePending();
        insert(peer, text, msgId, true, ChatMessage.SENDING, origin);
    }

    /** true si ese mensaje enviado sigue esperando acuse (lo usan los reintentos). */
    public boolean isPending(String peer, String text, String msgId) {
        expirePending();
        try (Cursor c = db().rawQuery("SELECT 1 FROM messages WHERE outgoing = 1 AND peer = ? AND text = ? "
                        + "AND msg_id = ? AND state = " + ChatMessage.SENDING + " LIMIT 1",
                new String[]{call(peer), text == null ? "" : text, msgId == null ? "" : msgId})) {
            return c.moveToFirst();
        }
    }

    /** Devuelve true si es un mensaje nuevo (no una repetición). */
    public boolean addIncoming(String peer, String text, String msgId, String origin) {
        if (exists(peer, text, msgId, false)) return false;
        insert(peer, text, msgId, false, ChatMessage.RECEIVED, origin);
        return true;
    }

    private boolean exists(String peer, String text, String msgId, boolean outgoing) {
        boolean hasId = msgId != null && !msgId.isEmpty();
        long window = hasId ? DUPLICATE_MS : DUPLICATE_NO_ID_MS;
        try (Cursor c = db().rawQuery("SELECT 1 FROM messages WHERE peer = ? AND text = ? "
                        + "AND (msg_id = ? OR msg_id = '' OR ? = '') AND outgoing = ? AND ts > ? LIMIT 1",
                new String[]{call(peer), text, msgId == null ? "" : msgId, msgId == null ? "" : msgId,
                        outgoing ? "1" : "0",
                        String.valueOf(System.currentTimeMillis() - window)})) {
            return c.moveToFirst();
        }
    }

    /** Acuse, rechazo o abandono del envío a {@code peer}; admite acuses tardíos. */
    public void onResult(String peer, String msgId, int state) {
        ContentValues v = new ContentValues();
        v.put("state", state);
        String open = state == ChatMessage.NO_ACK
                ? "state = " + ChatMessage.SENDING
                : "state IN (" + ChatMessage.SENDING + "," + ChatMessage.NO_ACK + ","
                + ChatMessage.SUPERSEDED + ")";
        // Sin número en alguno de los dos lados, el acuse solo puede aplicarse al envío en curso
        // más reciente: de otro modo cerraría un mensaje distinto del que lo provocó.
        String where = "outgoing = 1 AND peer = ? AND " + open;
        String[] args;
        if (msgId == null || msgId.isEmpty()) {
            where += " AND state = " + ChatMessage.SENDING
                    + " AND id = (SELECT MAX(id) FROM messages WHERE outgoing = 1 AND peer = ? AND state = "
                    + ChatMessage.SENDING + ")";
            args = new String[]{call(peer), call(peer)};
        } else {
            where += " AND (msg_id = ? OR (msg_id = '' AND state = " + ChatMessage.SENDING
                    + " AND id = (SELECT MAX(id) FROM messages WHERE outgoing = 1 AND peer = ? AND state = "
                    + ChatMessage.SENDING + ")))";
            args = new String[]{call(peer), msgId, call(peer)};
        }
        int updated = db().update("messages", v, where, args);
        if (updated > 0) changed();
    }

    private void expirePending() {
        ContentValues v = new ContentValues();
        v.put("state", ChatMessage.NO_ACK);
        int updated = db().update("messages", v,
                "outgoing = 1 AND state = " + ChatMessage.SENDING + " AND ts < ?",
                new String[]{String.valueOf(System.currentTimeMillis() - PENDING_MS)});
        // Sin este aviso la conversación seguía mostrando «enviando…» hasta el siguiente cambio.
        if (updated > 0) changed();
    }

    /** Borra las conversaciones más antiguas que la retención. Llamar desde un hilo de fondo. */
    public int purgeOlderThan(long now) {
        int deleted = db().delete("messages", "ts < ?", new String[]{String.valueOf(now - RETENTION_MS)});
        if (deleted > 0) changed();
        return deleted;
    }

    /** Último mensaje de cada conversación, la más reciente primero. */
    public List<ChatMessage> conversations() {
        expirePending();
        return query("SELECT " + COLUMNS + " FROM messages WHERE id IN "
                + "(SELECT MAX(id) FROM messages GROUP BY peer) ORDER BY id DESC", null);
    }

    public List<ChatMessage> with(String peer) {
        expirePending();
        return query("SELECT " + COLUMNS + " FROM messages WHERE peer = ? ORDER BY id", new String[]{call(peer)});
    }

    private List<ChatMessage> query(String sql, String[] args) {
        List<ChatMessage> out = new ArrayList<>();
        try (Cursor c = db().rawQuery(sql, args)) {
            while (c.moveToNext()) {
                ChatMessage m = new ChatMessage();
                m.id = c.getLong(0);
                m.peer = c.getString(1);
                m.text = c.getString(2);
                m.msgId = c.getString(3);
                m.outgoing = c.getInt(4) == 1;
                m.read = c.getInt(5) == 1;
                m.state = c.getInt(6);
                m.time = c.getLong(7);
                out.add(m);
            }
        }
        return out;
    }

    public int unreadCount() {
        try (Cursor c = db().rawQuery("SELECT COUNT(*) FROM messages WHERE read = 0", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    public void markRead(String peer) {
        ContentValues v = new ContentValues();
        v.put("read", 1);
        if (db().update("messages", v, "read = 0 AND peer = ?", new String[]{call(peer)}) > 0) changed();
    }

    public void deleteConversation(String peer) {
        db().delete("messages", "peer = ?", new String[]{call(peer)});
        changed();
    }

    /** Borra los mensajes que dejó la antigua demostración; en una base nueva no hay ninguno. */
    public void deleteLegacyDemoData() {
        if (db().delete("messages", "origin = 'demo'", null) > 0) changed();
    }
}
