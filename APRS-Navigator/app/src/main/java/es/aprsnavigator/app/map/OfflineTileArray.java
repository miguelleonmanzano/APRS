package es.aprsnavigator.app.map;

import android.graphics.drawable.Drawable;

import org.osmdroid.tileprovider.MapTileProviderArray;
import org.osmdroid.tileprovider.modules.MapTileModuleProviderBase;

/** Contenedor de proveedores de osmdroid con un único proveedor offline. */
public class OfflineTileArray extends MapTileProviderArray {
    private final OfflineTileProvider provider;

    public OfflineTileArray(OfflineTileProvider provider, Drawable placeholder) {
        super(new IgnTileSource(), null, new MapTileModuleProviderBase[]{provider});
        this.provider = provider;
        setUseDataConnection(false);
        setTileLoadFailureImage(placeholder);
    }

    /** Descarta también las teselas madres reescaladas tras descargar o borrar una zona. */
    public void clearParentCache() {
        provider.clearParentCache();
    }
}
