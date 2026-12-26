package es.aprsnavigator.app.ui;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.NumberFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.R;
import es.aprsnavigator.app.aprs.GeoUtils;
import es.aprsnavigator.app.data.NodeRepository;
import es.aprsnavigator.app.data.ProvinceCatalog;
import es.aprsnavigator.app.databinding.DialogDownloadRegionBinding;
import es.aprsnavigator.app.databinding.FragmentMapsBinding;
import es.aprsnavigator.app.map.IgnTileSource;
import es.aprsnavigator.app.map.OfflineMapManager;
import es.aprsnavigator.app.map.TileMath;
import es.aprsnavigator.app.model.DownloadProgress;
import es.aprsnavigator.app.model.MapRegion;
import es.aprsnavigator.app.model.Province;

/**
 * Gestor de mapas offline: almacenamiento, descarga de la zona visible, provincias
 * de España con distinto nivel de detalle y zonas guardadas.
 */
public class MapsFragment extends Fragment {
    private static final int LARGE_DOWNLOAD_TILES = 8000;
    /** Límite por descarga para proteger el almacenamiento del teléfono y el servidor de mapas. */
    private static final int MAX_DOWNLOAD_TILES = 60000;

    private static final class ProvinceRow {
        final TextView status;
        final ImageButton download;

        ProvinceRow(TextView status, ImageButton download) {
            this.status = status;
            this.download = download;
        }
    }

    private FragmentMapsBinding binding;
    private OfflineMapManager mapManager;
    private NodeRepository repository;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, ProvinceRow> provinceRows = new HashMap<>();
    private boolean rowsCreated;
    private boolean refreshScheduled;
    private int visibleMaxZoom = 16;
    private boolean cancelRequested;
    private boolean visibleZoneAllowed = true;

    private final Runnable refreshRunnable = this::refresh;
    private final OfflineMapManager.Listener mapListener = new OfflineMapManager.Listener() {
        @Override
        public void onMapDataChanged() {
            scheduleRefresh();
        }

        @Override
        public void onDownloadProgress(DownloadProgress progress) {
            if (binding == null) return;
            if (progress.finished) {
                if (!progress.canceled && (progress.error == null || progress.error.isEmpty()) && isAdded()) {
                    Toast.makeText(requireContext(), getString(R.string.zone_downloaded, progress.name), Toast.LENGTH_SHORT).show();
                }
                onDownloadFinished(progress);
                scheduleRefresh();
            } else {
                updateDownloadCard(progress);
            }
        }
    };

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AprsApp app = (AprsApp) requireActivity().getApplication();
        mapManager = app.getMapManager();
        repository = app.getNodeRepository();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = FragmentMapsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        createProvinceRows();
        binding.zoomChips.setOnCheckedStateChangeListener((group, checkedIds) -> {
            int id = binding.zoomChips.getCheckedChipId();
            if (id == R.id.chip_z14) visibleMaxZoom = 14;
            else if (id == R.id.chip_z17) visibleMaxZoom = 17;
            else visibleMaxZoom = 16;
            updateVisibleZoneInfo();
        });
        binding.btnCancelDownload.setOnClickListener(v -> {
            if (cancelRequested) return;
            cancelRequested = true;
            binding.btnCancelDownload.setEnabled(false);
            binding.downloadDetail.setText("Cancelando…");
            mapManager.cancelDownload();
        });
        binding.btnDownloadVisible.setOnClickListener(v -> confirmVisibleZoneDownload());
        refresh();
    }

    private void createProvinceRows() {
        binding.provincesContainer.removeAllViews();
        provinceRows.clear();
        LayoutInflater inflater = LayoutInflater.from(requireContext());
        for (Province p : ProvinceCatalog.all()) {
            View row = inflater.inflate(R.layout.item_province, binding.provincesContainer, false);
            TextView name = row.findViewById(R.id.province_name);
            TextView status = row.findViewById(R.id.province_status);
            ImageButton button = row.findViewById(R.id.province_download);
            name.setText(p.name);
            View.OnClickListener click = v -> showDownloadDialog(p);
            row.setOnClickListener(click);
            button.setOnClickListener(click);
            binding.provincesContainer.addView(row);
            provinceRows.put(p.name, new ProvinceRow(status, button));
        }
        rowsCreated = true;
    }

    public void onTabShown() {
        refresh();
    }

    private void scheduleRefresh() {
        if (refreshScheduled || binding == null) return;
        refreshScheduled = true;
        handler.postDelayed(refreshRunnable, 140);
    }

    private void refresh() {
        refreshScheduled = false;
        if (binding == null || mapManager == null) return;
        Context ctx = requireContext();

        long bytes = mapManager.getStoredBytes();
        int tiles = mapManager.getStoredTileCount();
        int userZones = 0;
        boolean hasBundled = false;
        for (MapRegion r : mapManager.getRegions()) {
            if (r.isBundled()) hasBundled = true;
            else userZones++;
        }
        // El paquete incluido de Albacete cuenta como una zona más.
        int zones = userZones + (hasBundled ? 1 : 0);
        String count = NumberFormat.getIntegerInstance(Locale.getDefault()).format(tiles);
        String zonesText = getResources().getQuantityString(R.plurals.zones_count, zones, zones);
        binding.mapsStorageSummary.setText(getString(R.string.storage_summary,
                TileMath.formatBytes(bytes), count, zonesText));
        binding.mapsStorageDetail.setText(R.string.maps_attribution);
        String initError = mapManager.getInitError();
        if (initError != null && !initError.isEmpty()) {
            binding.mapsInitError.setVisibility(View.VISIBLE);
            binding.mapsInitError.setText(getString(R.string.maps_init_error, initError));
        } else {
            binding.mapsInitError.setVisibility(View.GONE);
        }

        if (!rowsCreated) createProvinceRows();
        updateProvinceRows();
        rebuildSavedRegions();
        updateVisibleZoneInfo();
        refreshDownloadCard();
    }

    private void updateProvinceRows() {
        if (binding == null) return;
        Context ctx = requireContext();
        for (Province p : ProvinceCatalog.all()) {
            ProvinceRow row = provinceRows.get(p.name);
            if (row == null) continue;
            MapRegion best = mapManager.getBestRegionByName(p.name);
            if (best == null) {
                row.status.setText(R.string.province_pending_status);
                row.status.setTextColor(ContextCompat.getColor(ctx, R.color.on_surface_variant));
                row.download.setColorFilter(ContextCompat.getColor(ctx, R.color.primary));
                row.download.setContentDescription(getString(R.string.btn_download_region) + ": " + p.name);
            } else if (best.isBundled()) {
                row.status.setText(R.string.province_included_status);
                row.status.setTextColor(ContextCompat.getColor(ctx, R.color.status_green));
                row.download.setColorFilter(ContextCompat.getColor(ctx, R.color.primary));
                row.download.setContentDescription(getString(R.string.btn_download_region) + ": " + p.name);
            } else {
                row.status.setText(getString(R.string.province_downloaded_status, best.maxZoom));
                row.status.setTextColor(ContextCompat.getColor(ctx, R.color.primary));
                row.download.setColorFilter(ContextCompat.getColor(ctx, R.color.status_green));
                row.download.setContentDescription(getString(R.string.btn_download_region) + ": " + p.name);
            }
        }
    }

    private void rebuildSavedRegions() {
        binding.savedRegionsContainer.removeAllViews();
        List<MapRegion> regions = mapManager.getRegions();
        LayoutInflater inflater = LayoutInflater.from(requireContext());
        int added = 0;
        for (int i = regions.size() - 1; i >= 0; i--) {
            MapRegion region = regions.get(i);
            if (region.isBundled()) continue;
            View row = inflater.inflate(R.layout.item_saved_region, binding.savedRegionsContainer, false);
            TextView name = row.findViewById(R.id.saved_region_name);
            TextView details = row.findViewById(R.id.saved_region_details);
            ImageButton delete = row.findViewById(R.id.saved_region_delete);
            name.setText(region.name);
            String size = TileMath.formatBytes(region.bytes > 0 ? region.bytes : TileMath.estimateBytes(region.expectedTiles));
            String state = region.done ? getString(R.string.region_downloaded) : getString(R.string.region_pending);
            details.setText(getString(R.string.region_details,
                    getString(R.string.region_zoom_range, region.minZoom, region.maxZoom), state, size));
            delete.setOnClickListener(v -> confirmDeleteRegion(region));
            binding.savedRegionsContainer.addView(row);
            added++;
        }
        binding.savedRegionsEmpty.setVisibility(added == 0 ? View.VISIBLE : View.GONE);
        binding.savedRegionsContainer.setVisibility(added == 0 ? View.GONE : View.VISIBLE);
    }

    private void updateVisibleZoneInfo() {
        if (binding == null) return;
        MapFragment mapFragment = getMapFragment();
        MapFragment.VisibleZone zone;
        if (mapFragment != null) {
            zone = mapFragment.getVisibleZone();
        } else {
            Province p = ProvinceCatalog.albacete();
            zone = new MapFragment.VisibleZone();
            zone.minLat = p.minLat;
            zone.minLon = p.minLon;
            zone.maxLat = p.maxLat;
            zone.maxLon = p.maxLon;
            zone.zoom = 9.0;
        }
        int maxZoom = visibleMaxZoom;
        int minZoom = Math.min(maxZoom, Math.max(IgnTileSource.MIN_ZOOM, (int) Math.floor(zone.zoom) - 2));
        int tiles = TileMath.countTiles(zone.minLat, zone.minLon, zone.maxLat, zone.maxLon, minZoom, maxZoom);
        double centerLat = (zone.minLat + zone.maxLat) / 2.0;
        double centerLon = (zone.minLon + zone.maxLon) / 2.0;
        double widthKm = GeoUtils.haversineKm(centerLat, Math.min(zone.minLon, zone.maxLon),
                centerLat, Math.max(zone.minLon, zone.maxLon));
        double heightKm = GeoUtils.haversineKm(Math.max(zone.minLat, zone.maxLat), centerLon,
                Math.min(zone.minLat, zone.maxLat), centerLon);
        binding.visibleZoneInfo.setText(getString(R.string.visible_zone_current,
                GeoUtils.formatLat(centerLat), GeoUtils.formatLon(centerLon), zone.zoom,
                GeoUtils.formatDistance(widthKm), GeoUtils.formatDistance(heightKm)));
        NumberFormat fmt = NumberFormat.getIntegerInstance(Locale.getDefault());
        String tileText = fmt.format(tiles);
        visibleZoneAllowed = tiles <= MAX_DOWNLOAD_TILES;
        String estimate = getString(R.string.map_zone_estimate,
                tileText, TileMath.formatBytes(TileMath.estimateBytes(tiles)))
                + "  (zoom " + minZoom + "–" + maxZoom + ")";
        if (!visibleZoneAllowed) {
            estimate += "\n" + getString(R.string.zone_too_large, fmt.format(MAX_DOWNLOAD_TILES));
        }
        binding.visibleZoneEstimate.setText(estimate);
        binding.btnDownloadVisible.setEnabled(!mapManager.isDownloading() && visibleZoneAllowed);
    }

    private void refreshDownloadCard() {
        DownloadProgress p = mapManager.getActiveProgress();
        if (p != null && !p.finished && mapManager.isDownloading()) {
            updateDownloadCard(p);
        } else {
            binding.downloadCard.setVisibility(View.GONE);
        }
        if (binding.btnDownloadVisible != null) {
            binding.btnDownloadVisible.setEnabled(!mapManager.isDownloading() && visibleZoneAllowed);
        }
    }

    private void updateDownloadCard(DownloadProgress p) {
        if (binding == null || p == null) return;
        if (p.finished) {
            binding.downloadCard.setVisibility(View.GONE);
            return;
        }
        binding.downloadCard.setVisibility(View.VISIBLE);
        binding.downloadTitle.setText("Descargando · " + p.name);
        if (p.total > 0) {
            binding.downloadProgress.setIndeterminate(false);
            binding.downloadProgress.setProgressCompat(p.percent(), true);
            NumberFormat fmt = NumberFormat.getIntegerInstance(Locale.getDefault());
            binding.downloadDetail.setText(getString(R.string.download_progress_detail,
                    fmt.format(p.done), fmt.format(p.total), p.percent(), TileMath.formatBytes(p.bytes)));
        } else {
            binding.downloadProgress.setIndeterminate(true);
            binding.downloadDetail.setText("Preparando la descarga…");
        }
        if (!cancelRequested) {
            binding.btnCancelDownload.setEnabled(true);
            binding.btnCancelDownload.setText(R.string.btn_cancel);
        }
        binding.btnDownloadVisible.setEnabled(false);
    }

    private static int maxZoomForDialog(int checkedId) {
        if (checkedId == R.id.dialog_zoom_14) return 14;
        if (checkedId == R.id.dialog_zoom_15) return 15;
        if (checkedId == R.id.dialog_zoom_17) return 17;
        return 16;
    }

    private void onDownloadFinished(DownloadProgress p) {
        if (binding == null) return;
        cancelRequested = false;
        binding.btnCancelDownload.setEnabled(true);
        binding.btnCancelDownload.setText(R.string.btn_cancel);
        binding.downloadCard.setVisibility(View.GONE);
        if (p.canceled) {
            if (isAdded()) {
                Toast.makeText(requireContext(), R.string.download_canceled, Toast.LENGTH_SHORT).show();
            }
        } else if (p.error != null && !p.error.isEmpty()) {
            if (isAdded()) {
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.download_incomplete_title)
                        .setMessage(p.error)
                        .setPositiveButton(R.string.button_ok, null)
                        .show();
            }
        }
    }

    // ------------------------------------------------------------------
    // Descarga de provincias
    // ------------------------------------------------------------------

    private void showDownloadDialog(Province province) {
        Context ctx = requireContext();
        DialogDownloadRegionBinding dialogBinding = DialogDownloadRegionBinding.inflate(LayoutInflater.from(ctx));
        dialogBinding.dialogRegionName.setText(province.name);
        dialogBinding.dialogRegionBounds.setText(getString(R.string.province_bbox,
                province.minLat, province.maxLat, province.minLon, province.maxLon));

        MapRegion existing = mapManager.getBestRegionByName(province.name);
        if (existing != null && !existing.isBundled()) {
            if (existing.maxZoom <= 14) dialogBinding.dialogZoomGroup.check(R.id.dialog_zoom_14);
            else if (existing.maxZoom == 15) dialogBinding.dialogZoomGroup.check(R.id.dialog_zoom_15);
            else if (existing.maxZoom >= 17) dialogBinding.dialogZoomGroup.check(R.id.dialog_zoom_17);
            else dialogBinding.dialogZoomGroup.check(R.id.dialog_zoom_16);
        } else {
            dialogBinding.dialogZoomGroup.check(R.id.dialog_zoom_15);
        }

        final AlertDialog[] holder = new AlertDialog[1];
        Runnable updateEstimate = () -> {
            int maxZoom = maxZoomForDialog(dialogBinding.dialogZoomGroup.getCheckedRadioButtonId());
            int tiles = TileMath.countTiles(province.minLat, province.minLon, province.maxLat, province.maxLon,
                    IgnTileSource.MIN_ZOOM, maxZoom);
            NumberFormat fmt = NumberFormat.getIntegerInstance(Locale.getDefault());
            dialogBinding.dialogEstimate.setText(getString(R.string.map_zone_estimate,
                    fmt.format(tiles), TileMath.formatBytes(TileMath.estimateBytes(tiles))));
            boolean tooLarge = tiles > MAX_DOWNLOAD_TILES;
            boolean warn = tooLarge || tiles >= LARGE_DOWNLOAD_TILES;
            dialogBinding.dialogWarning.setVisibility(warn ? View.VISIBLE : View.GONE);
            dialogBinding.dialogWarning.setText(tooLarge
                    ? getString(R.string.dialog_too_large, fmt.format(MAX_DOWNLOAD_TILES))
                    : getString(R.string.dialog_warning_large));
            AlertDialog dlg = holder[0];
            if (dlg != null && dlg.isShowing()) {
                android.widget.Button positive = dlg.getButton(AlertDialog.BUTTON_POSITIVE);
                if (positive != null) positive.setEnabled(!tooLarge);
            }
        };
        dialogBinding.dialogZoomGroup.setOnCheckedChangeListener((group, checkedId) -> updateEstimate.run());

        AlertDialog dialog = new MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.dialog_download_title)
                .setView(dialogBinding.getRoot())
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.btn_download_region, (d, which) -> {
                    int maxZoom = maxZoomForDialog(dialogBinding.dialogZoomGroup.getCheckedRadioButtonId());
                    startRegionDownload(province.name, province.minLat, province.minLon,
                            province.maxLat, province.maxLon, IgnTileSource.MIN_ZOOM, maxZoom, "Descarga");
                })
                .create();
        holder[0] = dialog;
        dialog.setOnShowListener(d -> updateEstimate.run());
        dialog.show();
    }

    private void startRegionDownload(String name, double minLat, double minLon, double maxLat, double maxLon,
                                     int minZoom, int maxZoom, String source) {
        if (mapManager.isDownloading()) {
            Toast.makeText(requireContext(), R.string.download_already_running, Toast.LENGTH_SHORT).show();
            return;
        }
        long id = mapManager.registerRegion(name, minLat, minLon, maxLat, maxLon, minZoom, maxZoom, source);
        if (id < 0 || !mapManager.startDownload(id)) {
            Toast.makeText(requireContext(), R.string.download_not_started, Toast.LENGTH_SHORT).show();
            return;
        }
        cancelRequested = false;
        binding.btnCancelDownload.setEnabled(true);
        binding.downloadCard.setVisibility(View.VISIBLE);
        binding.downloadTitle.setText("Preparando · " + name);
        binding.downloadProgress.setIndeterminate(true);
        binding.downloadDetail.setText("Preparando la descarga…");
        binding.btnDownloadVisible.setEnabled(false);
        refresh();
    }

    // ------------------------------------------------------------------
    // Zona visible
    // ------------------------------------------------------------------

    private void confirmVisibleZoneDownload() {
        if (mapManager.isDownloading()) {
            Toast.makeText(requireContext(), R.string.download_already_running, Toast.LENGTH_SHORT).show();
            return;
        }
        MapFragment mapFragment = getMapFragment();
        MapFragment.VisibleZone zone;
        if (mapFragment != null) {
            zone = mapFragment.getVisibleZone();
        } else {
            Province p = ProvinceCatalog.albacete();
            zone = new MapFragment.VisibleZone();
            zone.minLat = p.minLat;
            zone.minLon = p.minLon;
            zone.maxLat = p.maxLat;
            zone.maxLon = p.maxLon;
            zone.zoom = 9.0;
        }
        int maxZoom = visibleMaxZoom;
        int minZoom = Math.min(maxZoom, Math.max(IgnTileSource.MIN_ZOOM, (int) Math.floor(zone.zoom) - 2));
        final int finalMinZoom = minZoom;
        final int finalMaxZoom = maxZoom;
        final double minLat = zone.minLat;
        final double minLon = zone.minLon;
        final double maxLat = zone.maxLat;
        final double maxLon = zone.maxLon;
        int tiles = TileMath.countTiles(minLat, minLon, maxLat, maxLon, finalMinZoom, finalMaxZoom);
        if (tiles <= 0) {
            Toast.makeText(requireContext(), R.string.download_not_started, Toast.LENGTH_SHORT).show();
            return;
        }
        NumberFormat nf = NumberFormat.getIntegerInstance(Locale.getDefault());
        if (tiles > MAX_DOWNLOAD_TILES) {
            Toast.makeText(requireContext(), getString(R.string.zone_too_large, nf.format(MAX_DOWNLOAD_TILES)), Toast.LENGTH_LONG).show();
            return;
        }
        String count = nf.format(tiles);
        String warning = tiles >= LARGE_DOWNLOAD_TILES ? getString(R.string.dialog_warning_large) : "";
        String message = getString(R.string.dialog_visible_message,
                finalMinZoom, finalMaxZoom, count, TileMath.formatBytes(TileMath.estimateBytes(tiles)), warning).trim();
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.dialog_visible_title)
                .setMessage(message)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.btn_download_visible, (d, which) -> {
                    String name = getString(R.string.zone_name_visible,
                            LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM HH:mm")));
                    startRegionDownload(name, minLat, minLon, maxLat, maxLon, finalMinZoom, finalMaxZoom, "Zona visible");
                })
                .show();
    }

    // ------------------------------------------------------------------
    // Borrado de zonas
    // ------------------------------------------------------------------

    private void confirmDeleteRegion(MapRegion region) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.dialog_delete_title)
                .setMessage(getString(R.string.dialog_delete_message, region.name))
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.btn_delete, (d, which) -> deleteRegionInBackground(region))
                .show();
    }

    /**
     * Borrar una zona recorre todas las teselas guardadas para ver cuáles no necesita ninguna
     * otra zona: con un mapa grande eso son decenas de miles de filas y bloqueaba la pantalla
     * varios segundos (y Android llegaba a mostrar «la aplicación no responde»).
     */
    private void deleteRegionInBackground(MapRegion region) {
        Context ctx = requireContext().getApplicationContext();
        Toast.makeText(ctx, getString(R.string.zone_deleting, region.name), Toast.LENGTH_SHORT).show();
        Thread worker = new Thread(() -> {
            boolean ok = mapManager.deleteRegion(region.id);
            handler.post(() -> {
                if (!isAdded()) return;
                if (!ok) Toast.makeText(ctx, R.string.zone_delete_failed, Toast.LENGTH_SHORT).show();
                refresh();
            });
        }, "map-delete-region");
        worker.setDaemon(true);
        worker.start();
    }

    private MapFragment getMapFragment() {
        if (getActivity() instanceof MainActivity) {
            return ((MainActivity) getActivity()).getMapFragment();
        }
        return null;
    }

    @Override
    public void onResume() {
        super.onResume();
        mapManager.addListener(mapListener);
        refresh();
    }

    @Override
    public void onPause() {
        super.onPause();
        mapManager.removeListener(mapListener);
        handler.removeCallbacks(refreshRunnable);
        refreshScheduled = false;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        handler.removeCallbacksAndMessages(null);
        binding = null;
        rowsCreated = false;
    }
}
