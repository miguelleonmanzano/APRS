package es.aprsnavigator.app.map;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.LruCache;

import org.osmdroid.tileprovider.modules.CantContinueException;
import org.osmdroid.tileprovider.modules.MapTileModuleProviderBase;
import org.osmdroid.tileprovider.tilesource.ITileSource;
import org.osmdroid.util.MapTileIndex;

/**
 * Proveedor de teselas 100 % local: lee la base SQLite de mapas offline y nunca hace
 * peticiones de red. Cuando no existe la tesela pedida, reescala el trozo que le toca de
 * la tesela madre guardada más cercana: así el navegador puede acercar hasta unos 800 m
 * aunque la zona solo esté descargada hasta zoom 13 (se ve el mapa ampliado en lugar de un
 * mosaico de avisos). Si tampoco hay ninguna madre a mano, la tesela se marca como ausente.
 */
public class OfflineTileProvider extends MapTileModuleProviderBase {
    /** Niveles máximo que se amplía una tesela madre (2^5 = 32 veces lineal). */
    private static final int MAX_UPSCALE_LEVELS = 5;
    /** Memoria usada por las teselas madres ya decodificadas. */
    private static final int PARENT_CACHE_BYTES = 4 * 1024 * 1024;

    private final Context context;
    private final OfflineMapManager mapManager;
    private final LruCache<Long, Bitmap> parentCache = new LruCache<Long, Bitmap>(PARENT_CACHE_BYTES) {
        @Override
        protected int sizeOf(Long key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private ITileSource tileSource;

    public OfflineTileProvider(Context context, OfflineMapManager mapManager) {
        super(2, 8);
        this.context = context.getApplicationContext();
        this.mapManager = mapManager;
        this.tileSource = new IgnTileSource();
    }

    @Override
    protected String getName() {
        return "APRS-Offline-SQLite";
    }

    @Override
    protected String getThreadGroupName() {
        return "aprs-offline-tiles";
    }

    @Override
    public TileLoader getTileLoader() {
        return new TileLoader();
    }

    @Override
    public boolean getUsesDataConnection() {
        return false;
    }

    @Override
    public int getMinimumZoomLevel() {
        return IgnTileSource.MIN_ZOOM;
    }

    @Override
    public int getMaximumZoomLevel() {
        return IgnTileSource.MAX_ZOOM;
    }

    @Override
    public void setTileSource(ITileSource tileSource) {
        this.tileSource = tileSource;
    }

    /** Vacía las teselas madres guardadas en memoria tras descargar o borrar una zona. */
    public void clearParentCache() {
        parentCache.evictAll();
    }

    private class TileLoader extends MapTileModuleProviderBase.TileLoader {
        @Override
        public Drawable loadTile(long pMapTileIndex) throws CantContinueException {
            int z = MapTileIndex.getZoom(pMapTileIndex);
            int x = MapTileIndex.getX(pMapTileIndex);
            int y = MapTileIndex.getY(pMapTileIndex);
            Drawable exact = loadExact(z, x, y);
            if (exact != null) return exact;
            return loadUpscaled(z, x, y);
        }
    }

    private Drawable loadExact(int z, int x, int y) {
        byte[] data = mapManager.getTile(z, x, y);
        if (data == null) return null;
        Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (bitmap == null) return null;
        return new BitmapDrawable(context.getResources(), bitmap);
    }

    /** Tesela construida a partir de una madre guardada a menor zoom, o null si no la hay. */
    private Drawable loadUpscaled(int z, int x, int y) {
        for (int step = 1; step <= MAX_UPSCALE_LEVELS; step++) {
            int parentZoom = z - step;
            if (parentZoom < IgnTileSource.MIN_ZOOM) break;
            int parentX = x >> step;
            int parentY = y >> step;
            Bitmap parent = parentTile(parentZoom, parentX, parentY);
            if (parent == null) continue;
            int[] crop = TileMath.childCropRect(parent.getWidth(), parent.getHeight(), 1 << step,
                    x - (parentX << step), y - (parentY << step));
            if (crop == null) continue;
            Bitmap out = upscale(parent, crop);
            if (out == null) continue;
            return new BitmapDrawable(context.getResources(), out);
        }
        return null;
    }

    private Bitmap upscale(Bitmap parent, int[] crop) {
        Bitmap out = Bitmap.createBitmap(IgnTileSource.TILE_SIZE, IgnTileSource.TILE_SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        paint.setDither(true);
        canvas.drawBitmap(parent,
                new Rect(crop[0], crop[1], crop[2], crop[3]),
                new Rect(0, 0, IgnTileSource.TILE_SIZE, IgnTileSource.TILE_SIZE), paint);
        return out;
    }

    private Bitmap parentTile(int z, int x, int y) {
        long key = MapTileIndex.getTileIndex(z, x, y);
        Bitmap cached = parentCache.get(key);
        if (cached != null) return cached;
        byte[] data = mapManager.getTile(z, x, y);
        if (data == null) return null;
        Bitmap decoded = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (decoded == null) return null;
        parentCache.put(key, decoded);
        return decoded;
    }
}
