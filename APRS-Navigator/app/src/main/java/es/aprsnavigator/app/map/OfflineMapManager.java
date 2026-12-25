package es.aprsnavigator.app.map;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import es.aprsnavigator.app.model.DownloadProgress;
import es.aprsnavigator.app.model.MapRegion;

/**
 * Gestiona la base de mapas offline (formato MBTiles + tabla de regiones).
 *
 * - Al primer arranque copia el paquete incluido de Albacete desde assets.
 * - La lectura de teselas es exclusivamente local.
 * - Las descargas de nuevas secciones solo se ejecutan cuando el usuario lo pide
 *   expresamente desde la pestaña «Mapas».
 */
public class OfflineMapManager {
    private static final String TAG = "OfflineMapManager";
    private static final String ASSET_PATH = "maps/albacete.mbtiles";
    private static final String DB_NAME = "offline.mbtiles";
    private static final int DOWNLOAD_THREADS = 6;
    /** Estilo y versión del paquete incluido; si la base guardada no coincide, se regenera. */
    private static final String EXPECTED_MAP_STYLE = "callejero";
    private static final String EXPECTED_BUNDLE_VERSION = "2";

    public interface Listener {
        /** Cambian las regiones o se han añadido teselas nuevas. */
        void onMapDataChanged();

        /** Progreso de la descarga activa. */
        void onDownloadProgress(DownloadProgress progress);
    }

    private static final class Job {
        final long regionId;
        final MapRegion region;
        final DownloadProgress progress = new DownloadProgress();
        volatile boolean cancel;
        volatile Thread thread;
        volatile ExecutorService pool;

        Job(long regionId, MapRegion region) {
            this.regionId = regionId;
            this.region = region;
            this.progress.regionId = regionId;
            this.progress.name = region.name;
            this.progress.total = 0;
        }
    }

    private static final class FetchResult {
        final int z;
        final int x;
        final int y;
        final byte[] data;
        final String error;

        FetchResult(int z, int x, int y, byte[] data, String error) {
            this.z = z;
            this.x = x;
            this.y = y;
            this.data = data;
            this.error = error;
        }
    }

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();
    private final ExecutorService jobExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "map-download-job");
        t.setDaemon(true);
        return t;
    });

    private SQLiteDatabase db;
    private String initError = "";
    private volatile Job activeJob;
    private volatile DownloadProgress activeProgress;

    public OfflineMapManager(Context context) {
        this.context = context.getApplicationContext();
        openDatabase();
    }

    private synchronized void openDatabase() {
        try {
            File dir = new File(context.getFilesDir(), "maps");
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IOException("No se pudo crear el directorio de mapas");
            }
            File dbFile = new File(dir, DB_NAME);
            boolean copiedNow = false;
            if (!dbFile.exists() || dbFile.length() == 0) {
                copyBundledMap(dbFile);
                copiedNow = true;
            }
            try {
                db = SQLiteDatabase.openOrCreateDatabase(dbFile, null);
                ensureSchema();
                migrateRegionNames();
                if (!copiedNow && bundledMapOutdated()) {
                    // La app cambió de estilo de mapa (p. ej. MTN -> Callejero): se sustituye
                    // el paquete base por el nuevo. Las zonas de usuario antiguas dejan de ser
                    // válidas para el nuevo estilo y deberán descargarse de nuevo.
                    Log.i(TAG, "Paquete de mapa incluido desactualizado; se regenera con el estilo actual");
                    db.close();
                    deleteDatabaseFiles(dbFile);
                    copyBundledMap(dbFile);
                    db = SQLiteDatabase.openOrCreateDatabase(dbFile, null);
                    ensureSchema();
                    migrateRegionNames();
                }
            } catch (Exception broken) {
                Log.w(TAG, "La base de mapas estaba dañada; se regenera", broken);
                if (db != null) db.close();
                deleteDatabaseFiles(dbFile);
                copyBundledMap(dbFile);
                db = SQLiteDatabase.openOrCreateDatabase(dbFile, null);
                ensureSchema();
                migrateRegionNames();
            }
        } catch (Exception e) {
            initError = e.getMessage() == null ? e.toString() : e.getMessage();
            Log.e(TAG, "No se pudo inicializar la base de mapas", e);
            try {
                File fallback = new File(context.getFilesDir(), "offline_fallback.mbtiles");
                db = SQLiteDatabase.openOrCreateDatabase(fallback, null);
                ensureSchema();
            } catch (Exception ignored) {
                db = null;
            }
        }
    }

    private void copyBundledMap(File dbFile) throws IOException {
        File tmp = new File(dbFile.getParentFile(), DB_NAME + ".tmp");
        try (InputStream in = context.getAssets().open(ASSET_PATH);
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
            out.flush();
        }
        if (dbFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dbFile.delete();
        }
        if (!tmp.renameTo(dbFile)) {
            try (InputStream in = new java.io.FileInputStream(tmp);
                 OutputStream out = new FileOutputStream(dbFile)) {
                byte[] buffer = new byte[64 * 1024];
                int n;
                while ((n = in.read(buffer)) > 0) {
                    out.write(buffer, 0, n);
                }
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private void ensureSchema() {
        db.execSQL("CREATE TABLE IF NOT EXISTS metadata (name TEXT, value TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS tiles ("
                + "zoom_level INTEGER NOT NULL, tile_column INTEGER NOT NULL, tile_row INTEGER NOT NULL,"
                + "tile_data BLOB NOT NULL, PRIMARY KEY (zoom_level, tile_column, tile_row))");
        db.execSQL("CREATE TABLE IF NOT EXISTS regions ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL,"
                + "min_lat REAL NOT NULL, min_lon REAL NOT NULL, max_lat REAL NOT NULL, max_lon REAL NOT NULL,"
                + "min_zoom INTEGER NOT NULL, max_zoom INTEGER NOT NULL,"
                + "expected_tiles INTEGER NOT NULL, done INTEGER NOT NULL DEFAULT 0,"
                + "bytes INTEGER NOT NULL DEFAULT 0, source TEXT NOT NULL DEFAULT 'Descarga',"
                + "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)");
    }

    /** Compatibilidad con versiones iniciales del paquete de Albacete. */
    private void migrateRegionNames() {
        db.execSQL("UPDATE regions SET name = 'Albacete' WHERE source = 'Incluido' AND name = 'Albacete (provincia)'");
    }

    /**
     * Comprueba si la base guardada contiene el paquete incluido del estilo y versión
     * actuales. Las bases antiguas (solo MTN) se consideran desactualizadas.
     */
    private boolean bundledMapOutdated() {
        String style = readMetadata("map_style");
        String version = readMetadata("bundle_version");
        return !EXPECTED_MAP_STYLE.equals(style) || !EXPECTED_BUNDLE_VERSION.equals(version);
    }

    private String readMetadata(String name) {
        try (Cursor c = db.rawQuery("SELECT value FROM metadata WHERE name = ?", new String[]{name})) {
            return c.moveToFirst() ? c.getString(0) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private void deleteDatabaseFiles(File dbFile) {
        //noinspection ResultOfMethodCallIgnored
        dbFile.delete();
        //noinspection ResultOfMethodCallIgnored
        new File(dbFile.getPath() + "-journal").delete();
        //noinspection ResultOfMethodCallIgnored
        new File(dbFile.getPath() + "-wal").delete();
        //noinspection ResultOfMethodCallIgnored
        new File(dbFile.getPath() + "-shm").delete();
    }

    public String getInitError() {
        return initError;
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    private void notifyDataChanged() {
        Runnable r = () -> {
            for (Listener l : new ArrayList<>(listeners)) l.onMapDataChanged();
        };
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else mainHandler.post(r);
    }

    private void notifyProgress(DownloadProgress progress) {
        final DownloadProgress copy = copy(progress);
        Runnable r = () -> {
            for (Listener l : new ArrayList<>(listeners)) l.onDownloadProgress(copy);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else mainHandler.post(r);
    }

    private static DownloadProgress copy(DownloadProgress p) {
        DownloadProgress c = new DownloadProgress();
        c.regionId = p.regionId;
        c.name = p.name;
        c.done = p.done;
        c.total = p.total;
        c.failed = p.failed;
        c.bytes = p.bytes;
        c.finished = p.finished;
        c.canceled = p.canceled;
        c.error = p.error;
        return c;
    }

    // ---------------------------------------------------------------------
    // Lectura de teselas
    // ---------------------------------------------------------------------

    /** Devuelve la imagen JPEG/PNG de una tesela XYZ o null si no está guardada. */
    public byte[] getTile(int z, int x, int y) {
        SQLiteDatabase database = db;
        if (database == null) return null;
        try (Cursor c = database.rawQuery(
                "SELECT tile_data FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ?",
                new String[]{String.valueOf(z), String.valueOf(x), String.valueOf(TileMath.tmsRow(z, y))})) {
            if (c.moveToFirst()) return c.getBlob(0);
        } catch (Exception e) {
            Log.w(TAG, "Error leyendo tesela " + z + "/" + x + "/" + y, e);
        }
        return null;
    }

    /**
     * Comprueba si todas las teselas de un encuadre a un zoom están guardadas.
     * Se usa para que la vista «Rastreo» no elija un zoom sin cartografía offline.
     */
    public synchronized boolean hasFullCoverage(double minLat, double minLon, double maxLat, double maxLon, int z) {
        if (db == null || z < IgnTileSource.MIN_ZOOM || z > IgnTileSource.MAX_ZOOM) return false;
        int[] r = TileMath.tileRange(minLat, minLon, maxLat, maxLon, z);
        long count = (long) (r[1] - r[0] + 1) * (r[3] - r[2] + 1);
        if (count > 400) return false;
        for (int x = r[0]; x <= r[1]; x++) {
            for (int y = r[2]; y <= r[3]; y++) {
                if (!tileExists(z, x, y)) return false;
            }
        }
        return true;
    }

    /** Mayor zoom (17-7) con todas las teselas de un encuadre guardadas; -1 si no hay ninguna. */
    public synchronized int maxFullCoverageZoom(double minLat, double minLon, double maxLat, double maxLon) {
        if (db == null) return -1;
        for (int z = IgnTileSource.MAX_ZOOM; z >= IgnTileSource.MIN_ZOOM; z--) {
            if (hasFullCoverage(minLat, minLon, maxLat, maxLon, z)) return z;
        }
        return -1;
    }

    /**
     * Máximo zoom guardado justo en un punto. Se usa para avisar cuando el navegador tiene
     * que ampliar una tesela madre porque no existe el detalle pedido en esa zona.
     */
    public synchronized int getMaxStoredZoom(double lat, double lon) {
        if (db == null) return -1;
        for (int z = IgnTileSource.MAX_ZOOM; z >= IgnTileSource.MIN_ZOOM; z--) {
            if (tileExists(z, TileMath.lonToTileX(lon, z), TileMath.latToTileY(lat, z))) return z;
        }
        return -1;
    }

    public synchronized long getStoredBytes() {
        if (db == null) return 0;
        try (Cursor c = db.rawQuery("SELECT COALESCE(SUM(LENGTH(tile_data)), 0) FROM tiles", null)) {
            return c.moveToFirst() ? c.getLong(0) : 0;
        }
    }

    public synchronized int getStoredTileCount() {
        if (db == null) return 0;
        try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM tiles", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    // ---------------------------------------------------------------------
    // Regiones
    // ---------------------------------------------------------------------

    public synchronized List<MapRegion> getRegions() {
        List<MapRegion> out = new ArrayList<>();
        if (db == null) return out;
        try (Cursor c = db.rawQuery("SELECT * FROM regions ORDER BY (source = 'Incluido') DESC, created_at ASC, id ASC", null)) {
            while (c.moveToNext()) out.add(readRegion(c));
        }
        return out;
    }

    public synchronized MapRegion getRegion(long id) {
        if (db == null) return null;
        try (Cursor c = db.rawQuery("SELECT * FROM regions WHERE id = ?", new String[]{String.valueOf(id)})) {
            if (c.moveToFirst()) return readRegion(c);
        }
        return null;
    }

    /** Mejor región registrada para un nombre (prioriza descargas de mayor zoom sobre la incluida). */
    public synchronized MapRegion getBestRegionByName(String name) {
        if (db == null) return null;
        try (Cursor c = db.rawQuery(
                "SELECT * FROM regions WHERE name = ? ORDER BY (source = 'Incluido') ASC, max_zoom DESC, id DESC LIMIT 1",
                new String[]{name})) {
            if (c.moveToFirst()) return readRegion(c);
        }
        return null;
    }

    /**
     * Registra una sección o actualiza la existente con el mismo nombre (si no es la incluida).
     * Devuelve el id de la región.
     */
    public synchronized long registerRegion(String name, double minLat, double minLon, double maxLat,
                                            double maxLon, int minZoom, int maxZoom, String source) {
        if (db == null) return -1;
        double lat1 = Math.max(-85.0, Math.min(minLat, maxLat));
        double lat2 = Math.min(85.0, Math.max(minLat, maxLat));
        double lon1 = Math.max(-180.0, Math.min(minLon, maxLon));
        double lon2 = Math.min(180.0, Math.max(minLon, maxLon));
        int z1 = Math.max(IgnTileSource.MIN_ZOOM, Math.min(minZoom, maxZoom));
        int z2 = Math.min(IgnTileSource.MAX_ZOOM, Math.max(minZoom, maxZoom));
        int expected = TileMath.countTiles(lat1, lon1, lat2, lon2, z1, z2);
        long now = System.currentTimeMillis();
        String safeName = name == null || name.trim().isEmpty() ? "Zona sin nombre" : name.trim();

        Long existingId = null;
        try (Cursor c = db.rawQuery(
                "SELECT id FROM regions WHERE name = ? AND source <> 'Incluido' ORDER BY id DESC LIMIT 1",
                new String[]{safeName})) {
            if (c.moveToFirst()) existingId = c.getLong(0);
        }
        ContentValues cv = new ContentValues();
        cv.put("name", safeName);
        cv.put("min_lat", lat1);
        cv.put("min_lon", lon1);
        cv.put("max_lat", lat2);
        cv.put("max_lon", lon2);
        cv.put("min_zoom", z1);
        cv.put("max_zoom", z2);
        cv.put("expected_tiles", expected);
        cv.put("done", 0);
        cv.put("bytes", 0);
        cv.put("source", source == null ? "Descarga" : source);
        cv.put("updated_at", now);
        long id;
        if (existingId != null) {
            db.update("regions", cv, "id = ?", new String[]{String.valueOf(existingId)});
            id = existingId;
        } else {
            cv.put("created_at", now);
            id = db.insertOrThrow("regions", null, cv);
        }
        notifyDataChanged();
        return id;
    }

    /** Elimina una región de usuario y libera las teselas que ninguna otra región necesita. */
    public synchronized boolean deleteRegion(long regionId) {
        if (db == null) return false;
        MapRegion target = getRegion(regionId);
        if (target == null || target.isBundled()) return false;

        List<MapRegion> remaining = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT * FROM regions WHERE id <> ?", new String[]{String.valueOf(regionId)})) {
            while (c.moveToNext()) remaining.add(readRegion(c));
        }
        List<String[]> toDelete = new ArrayList<>();
        try (Cursor c = db.rawQuery("SELECT zoom_level, tile_column, tile_row FROM tiles", null)) {
            while (c.moveToNext()) {
                int z = c.getInt(0);
                int x = c.getInt(1);
                int tmsRow = c.getInt(2);
                int y = ((1 << z) - 1) - tmsRow;
                boolean covered = false;
                for (MapRegion r : remaining) {
                    if (r.covers(z, x, y)) {
                        covered = true;
                        break;
                    }
                }
                if (!covered) {
                    toDelete.add(new String[]{String.valueOf(z), String.valueOf(x), String.valueOf(tmsRow)});
                }
            }
        }
        db.beginTransaction();
        try {
            db.delete("regions", "id = ?", new String[]{String.valueOf(regionId)});
            for (String[] t : toDelete) {
                db.delete("tiles", "zoom_level = ? AND tile_column = ? AND tile_row = ?", t);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        notifyDataChanged();
        return true;
    }

    private MapRegion readRegion(Cursor c) {
        MapRegion r = new MapRegion();
        r.id = c.getLong(c.getColumnIndexOrThrow("id"));
        r.name = c.getString(c.getColumnIndexOrThrow("name"));
        r.minLat = c.getDouble(c.getColumnIndexOrThrow("min_lat"));
        r.minLon = c.getDouble(c.getColumnIndexOrThrow("min_lon"));
        r.maxLat = c.getDouble(c.getColumnIndexOrThrow("max_lat"));
        r.maxLon = c.getDouble(c.getColumnIndexOrThrow("max_lon"));
        r.minZoom = c.getInt(c.getColumnIndexOrThrow("min_zoom"));
        r.maxZoom = c.getInt(c.getColumnIndexOrThrow("max_zoom"));
        r.expectedTiles = c.getInt(c.getColumnIndexOrThrow("expected_tiles"));
        r.done = c.getInt(c.getColumnIndexOrThrow("done")) == 1;
        r.bytes = c.getLong(c.getColumnIndexOrThrow("bytes"));
        r.source = c.getString(c.getColumnIndexOrThrow("source"));
        r.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
        r.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"));
        return r;
    }

    // ---------------------------------------------------------------------
    // Descargas
    // ---------------------------------------------------------------------

    public boolean isDownloading() {
        Job j = activeJob;
        return j != null && !j.progress.finished;
    }

    public DownloadProgress getActiveProgress() {
        DownloadProgress p = activeProgress;
        return p == null ? null : copy(p);
    }

    public boolean startDownload(long regionId) {
        MapRegion region = getRegion(regionId);
        if (region == null) return false;
        synchronized (this) {
            Job current = activeJob;
            if (current != null && !current.progress.finished) return false;
            Job job = new Job(regionId, region);
            activeJob = job;
            activeProgress = job.progress;
            jobExecutor.execute(() -> runJob(job));
            return true;
        }
    }

    public void cancelDownload() {
        Job job = activeJob;
        if (job != null && !job.progress.finished) {
            job.cancel = true;
            ExecutorService pool = job.pool;
            if (pool != null) pool.shutdownNow();
            Thread t = job.thread;
            if (t != null) t.interrupt();
        }
    }

    private void runJob(Job job) {
        job.thread = Thread.currentThread();
        try {
            MapRegion region = getRegion(job.regionId);
            if (region == null) {
                finishWithError(job, "La región ya no existe");
                return;
            }
            List<int[]> missing = new ArrayList<>();
            int existing = 0;
            int total = 0;
            for (int z = region.minZoom; z <= region.maxZoom; z++) {
                int[] r = TileMath.tileRange(region.minLat, region.minLon, region.maxLat, region.maxLon, z);
                for (int x = r[0]; x <= r[1]; x++) {
                    for (int y = r[2]; y <= r[3]; y++) {
                        total++;
                        if (tileExists(z, x, y)) existing++;
                        else missing.add(new int[]{z, x, y});
                    }
                }
            }
            job.progress.total = total;
            job.progress.done = existing;
            notifyProgress(job.progress);

            if (job.cancel || Thread.currentThread().isInterrupted()) {
                finishCanceled(job);
                return;
            }
            if (missing.isEmpty()) {
                updateRegionResult(job.regionId, true, 0);
                job.progress.finished = true;
                activeJob = null;
                activeProgress = job.progress;
                notifyProgress(job.progress);
                notifyDataChanged();
                return;
            }

            final AtomicInteger poolIndex = new AtomicInteger();
            ExecutorService pool = Executors.newFixedThreadPool(DOWNLOAD_THREADS, r -> {
                Thread t = new Thread(r, "map-tile-" + poolIndex.incrementAndGet());
                t.setDaemon(true);
                return t;
            });
            job.pool = pool;
            CompletionService<FetchResult> completion = new ExecutorCompletionService<>(pool);
            for (int[] t : missing) {
                final int z = t[0], x = t[1], y = t[2];
                completion.submit(() -> fetchTile(job, z, x, y));
            }

            int remaining = missing.size();
            long lastNotify = 0;
            long downloadedBytes = 0;
            int failed = 0;
            while (remaining > 0) {
                Future<FetchResult> future;
                try {
                    future = completion.take();
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    pool.shutdownNow();
                    finishCanceled(job);
                    return;
                }
                remaining--;
                FetchResult result;
                try {
                    result = future.get();
                } catch (Exception e) {
                    failed++;
                    continue;
                }
                if (job.cancel) {
                    pool.shutdownNow();
                    finishCanceled(job);
                    return;
                }
                if (result.data != null) {
                    if (writeTile(result.z, result.x, result.y, result.data)) {
                        job.progress.done++;
                        job.progress.bytes += result.data.length;
                        downloadedBytes += result.data.length;
                    } else {
                        failed++;
                    }
                } else {
                    failed++;
                }
                job.progress.failed = failed;
                long now = System.currentTimeMillis();
                if (now - lastNotify >= 140 || remaining == 0) {
                    lastNotify = now;
                    activeProgress = copyProgress(job.progress);
                    notifyProgress(job.progress);
                }
            }
            pool.shutdown();
            try {
                pool.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }

            job.progress.failed = failed;
            if (job.cancel) {
                finishCanceled(job);
                return;
            }
            boolean ok = failed == 0 && job.progress.done >= total;
            updateRegionResult(job.regionId, ok, downloadedBytes);
            job.progress.finished = true;
            job.progress.canceled = false;
            job.progress.error = ok ? "" : ("No se pudieron descargar " + failed + " teselas. Pulsa de nuevo para reanudar.");
            activeJob = null;
            activeProgress = copyProgress(job.progress);
            notifyProgress(job.progress);
            notifyDataChanged();
        } catch (Throwable t) {
            Log.e(TAG, "Fallo en la descarga de mapas", t);
            finishWithError(job, "Error inesperado: " + (t.getMessage() == null ? t.toString() : t.getMessage()));
        }
    }

    private static DownloadProgress copyProgress(DownloadProgress p) {
        return copy(p);
    }

    private void finishCanceled(Job job) {
        job.pool = null;
        updateRegionResult(job.regionId, false, job.progress.bytes);
        job.progress.finished = true;
        job.progress.canceled = true;
        job.progress.error = "";
        activeJob = null;
        activeProgress = copyProgress(job.progress);
        notifyProgress(job.progress);
        notifyDataChanged();
    }

    private void finishWithError(Job job, String message) {
        updateRegionResult(job.regionId, false, job.progress.bytes);
        job.progress.finished = true;
        job.progress.canceled = false;
        job.progress.error = message;
        activeJob = null;
        activeProgress = copyProgress(job.progress);
        notifyProgress(job.progress);
        notifyDataChanged();
    }

    private void updateRegionResult(long regionId, boolean done, long bytes) {
        if (db == null) return;
        synchronized (this) {
            ContentValues cv = new ContentValues();
            cv.put("done", done ? 1 : 0);
            cv.put("bytes", bytes);
            cv.put("updated_at", System.currentTimeMillis());
            db.update("regions", cv, "id = ?", new String[]{String.valueOf(regionId)});
        }
    }

    private FetchResult fetchTile(Job job, int z, int x, int y) {
        if (job.cancel) return new FetchResult(z, x, y, null, "cancelado");
        String url = IgnTileSource.tileUrl(z, x, y);
        String lastError = "";
        for (int attempt = 0; attempt < 2; attempt++) {
            if (job.cancel) return new FetchResult(z, x, y, null, "cancelado");
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(12_000);
                conn.setReadTimeout(20_000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", IgnTileSource.USER_AGENT);
                conn.setRequestProperty("Accept", "image/jpeg,image/*;q=0.8");
                int code = conn.getResponseCode();
                String contentType = conn.getContentType() == null ? "" : conn.getContentType().toLowerCase(Locale.ROOT);
                if (code == 200 && contentType.startsWith("image/")) {
                    try (InputStream in = conn.getInputStream()) {
                        byte[] data = readAll(in, 2 * 1024 * 1024);
                        if (data.length > 200) {
                            return new FetchResult(z, x, y, data, "");
                        }
                        lastError = "tesela vacía";
                    }
                } else {
                    lastError = "HTTP " + code;
                }
            } catch (Exception e) {
                lastError = e.getClass().getSimpleName() + ": " + e.getMessage();
            } finally {
                if (conn != null) conn.disconnect();
            }
            if (attempt == 0) {
                try {
                    Thread.sleep(450);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return new FetchResult(z, x, y, null, "cancelado");
                }
            }
        }
        return new FetchResult(z, x, y, null, lastError);
    }

    private static byte[] readAll(InputStream in, int max) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(16 * 1024);
        byte[] buf = new byte[16 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > max) throw new IOException("tesela demasiado grande");
        }
        return out.toByteArray();
    }

    private synchronized boolean tileExists(int z, int x, int y) {
        if (db == null) return false;
        try (Cursor c = db.rawQuery("SELECT 1 FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ? LIMIT 1",
                new String[]{String.valueOf(z), String.valueOf(x), String.valueOf(TileMath.tmsRow(z, y))})) {
            return c.moveToFirst();
        }
    }

    private synchronized boolean writeTile(int z, int x, int y, byte[] data) {
        if (db == null) return false;
        try {
            ContentValues cv = new ContentValues();
            cv.put("zoom_level", z);
            cv.put("tile_column", x);
            cv.put("tile_row", TileMath.tmsRow(z, y));
            cv.put("tile_data", data);
            return db.insertWithOnConflict("tiles", null, cv, SQLiteDatabase.CONFLICT_REPLACE) != -1;
        } catch (Exception e) {
            Log.w(TAG, "No se pudo guardar la tesela " + z + "/" + x + "/" + y, e);
            return false;
        }
    }
}
