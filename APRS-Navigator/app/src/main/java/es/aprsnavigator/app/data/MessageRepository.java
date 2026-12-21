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
    /** Una repetición del mismo mensaje dentro de este plazo no es un mensaje nuevo. */
    private static final long DUPLICATE_MS = 30 * 60 * 1000L;
    private static final String COLUMNS = "id, peer, text, msg_id, outgoing, read, state, ts";

    private final AprsDatabase helper;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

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
        for (Listener l : listeners) l.onMessagesChanged();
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
        supersedePending();
        insert(peer, text, "", true, ChatMessage.SENDING, origin);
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

    /** Devuelve true si es un mensaje nuevo (no una repetición). */
    public boolean addIncoming(String peer, String text, String msgId, String origin) {
        if (exists(peer, text, msgId, false)) return false;
        insert(peer, text, msgId, false, ChatMessage.RECEIVED, origin);
        return true;
    }

    private boolean exists(String peer, String text, String msgId, boolean outgoing) {
        try (Cursor c = db().rawQuery("SELECT 1 FROM messages WHERE peer = ? AND text = ? "
                        + "AND (msg_id = ? OR msg_id = '' OR ? = '') AND outgoing = ? AND ts > ? LIMIT 1",
                new String[]{call(peer), text, msgId, msgId, outgoing ? "1" : "0",
                        String.valueOf(System.currentTimeMillis() - DUPLICATE_MS)})) {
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
        // Sin número en alguno de los dos lados, el acuse solo vale para el envío en curso.
        int updated = db().update("messages", v, "outgoing = 1 AND peer = ? AND " + open
                        + " AND (msg_id = ? OR ((msg_id = '' OR ? = '') AND state = " + ChatMessage.SENDING + "))",
                new String[]{call(peer), msgId, msgId});
        if (updated > 0) changed();
    }

    private void expirePending() {
        ContentValues v = new ContentValues();
        v.put("state", ChatMessage.NO_ACK);
        db().update("messages", v, "outgoing = 1 AND state = " + ChatMessage.SENDING + " AND ts < ?",
                new String[]{String.valueOf(System.currentTimeMillis() - PENDING_MS)});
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

    public void deleteDemo() {
        db().delete("messages", "origin = 'demo'", null);
        changed();
    }
}
