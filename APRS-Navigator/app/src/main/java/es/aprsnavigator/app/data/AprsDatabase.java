package es.aprsnavigator.app.data;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/** Base de datos SQLite de nodos, historial de posiciones y paquetes recientes. */
public class AprsDatabase extends SQLiteOpenHelper {
    public static final String DB_NAME = "aprs_nodes.db";
    public static final int DB_VERSION = 4;

    public AprsDatabase(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE nodes ("
                + "callsign TEXT PRIMARY KEY,"
                + "first_seen INTEGER NOT NULL,"
                + "last_seen INTEGER NOT NULL,"
                + "last_position_time INTEGER NOT NULL DEFAULT 0,"
                + "lat REAL, lon REAL,"
                + "has_position INTEGER NOT NULL DEFAULT 0,"
                + "symbol_table TEXT, symbol_code TEXT, comment TEXT,"
                + "speed_knots REAL, course REAL, altitude_m REAL,"
                + "packet_count INTEGER NOT NULL DEFAULT 0,"
                + "role TEXT NOT NULL DEFAULT 'UNKNOWN',"
                + "last_path TEXT,"
                + "origin TEXT NOT NULL DEFAULT 'live')");
        db.execSQL("CREATE INDEX idx_nodes_pos ON nodes(has_position, last_seen)");
        db.execSQL("CREATE TABLE positions ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "callsign TEXT NOT NULL,"
                + "ts INTEGER NOT NULL,"
                + "lat REAL NOT NULL, lon REAL NOT NULL,"
                + "speed_knots REAL, course REAL, altitude_m REAL)");
        db.execSQL("CREATE INDEX idx_positions_call_ts ON positions(callsign, ts)");
        createPackets(db);
        createMessages(db);
        createIndexes(db);
    }

    /**
     * Registro de tramas. Guarda lo que hace falta para enseñarlas tal cual pasaron por la
     * radio: si salieron o entraron, por dónde fueron y con qué señal llegaron.
     */
    private void createPackets(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE packets ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "ts INTEGER NOT NULL, source TEXT, raw TEXT, type TEXT, origin TEXT,"
                + "has_position INTEGER, lat REAL, lon REAL,"
                + "tx INTEGER NOT NULL DEFAULT 0,"
                + "destination TEXT, path TEXT, used_digis TEXT, info TEXT,"
                + "tx_kind TEXT, rssi REAL, snr REAL)");
    }

    /** Columnas añadidas en la versión 4 para el registro de tramas. */
    private void upgradePackets(SQLiteDatabase db) {
        String[] columns = {
                "tx INTEGER NOT NULL DEFAULT 0", "destination TEXT", "path TEXT",
                "used_digis TEXT", "info TEXT", "tx_kind TEXT", "rssi REAL", "snr REAL"
        };
        for (String column : columns) {
            try {
                db.execSQL("ALTER TABLE packets ADD COLUMN " + column);
            } catch (android.database.SQLException ignored) {
                // La columna ya existe: nada que hacer.
            }
        }
    }

    /**
     * Índices de las consultas que hace la app. Sin el de last_seen, listar los nodos o contarlos
     * obliga a recorrer la tabla entera y ordenarla, que es justo lo que ocurre al refrescar el
     * mapa y la lista de tráfico.
     */
    private void createIndexes(SQLiteDatabase db) {
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_nodes_last_seen ON nodes(last_seen)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_nodes_origin ON nodes(origin, last_seen)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_nodes_role ON nodes(role, has_position, last_position_time)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_packets_ts ON packets(ts)");
    }

    private void createMessages(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE messages ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "peer TEXT NOT NULL, text TEXT NOT NULL, msg_id TEXT NOT NULL DEFAULT '',"
                + "outgoing INTEGER NOT NULL, read INTEGER NOT NULL, state INTEGER NOT NULL,"
                + "ts INTEGER NOT NULL, origin TEXT NOT NULL DEFAULT 'live')");
        db.execSQL("CREATE INDEX idx_messages_peer ON messages(peer, id)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) createMessages(db);
        if (oldVersion < 3) createIndexes(db);
        if (oldVersion < 4) upgradePackets(db);
    }

    /**
     * Instalar una versión anterior de la app no debe impedir que arranque: el esquema antiguo
     * es compatible hacia atrás, así que basta con aceptar la base tal cual.
     */
    @Override
    public void onDowngrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // sin cambios: las versiones anteriores saben leer este esquema
    }
}
