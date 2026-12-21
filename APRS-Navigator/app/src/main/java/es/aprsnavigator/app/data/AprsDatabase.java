package es.aprsnavigator.app.data;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/** Base de datos SQLite de nodos, historial de posiciones y paquetes recientes. */
public class AprsDatabase extends SQLiteOpenHelper {
    public static final String DB_NAME = "aprs_nodes.db";
    public static final int DB_VERSION = 1;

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
        db.execSQL("CREATE TABLE packets ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "ts INTEGER NOT NULL, source TEXT, raw TEXT, type TEXT, origin TEXT,"
                + "has_position INTEGER, lat REAL, lon REAL)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Versión 1: sin migraciones todavía.
    }
}
