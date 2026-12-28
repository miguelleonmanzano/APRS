package es.aprsnavigator.app.ui;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;

import java.util.ArrayList;
import java.util.List;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.R;
import es.aprsnavigator.app.data.NodeRepository;
import es.aprsnavigator.app.data.ProvinceCatalog;
import es.aprsnavigator.app.databinding.FragmentNodesBinding;
import es.aprsnavigator.app.model.AprsNode;
import es.aprsnavigator.app.model.NodeRole;
import es.aprsnavigator.app.model.PacketLog;

/**
 * Tráfico APRS en dos vistas que se alternan con el conmutador de arriba:
 *
 * <ul>
 *   <li><b>Estaciones</b>: los nodos descubiertos, con filtros por rol y texto.</li>
 *   <li><b>Tramas</b>: el registro en vivo de lo que entra y sale, con TX o RX bien visible
 *       y la ruta por la que pasó cada trama.</li>
 * </ul>
 */
public class NodesFragment extends Fragment {
    /** Cuántas tramas se enseñan como mucho; las más antiguas se van purgando de la base. */
    private static final int PACKET_LIMIT = 400;

    private FragmentNodesBinding binding;
    private NodeRepository repository;
    private NodeAdapter adapter;
    private PacketAdapter packetAdapter;
    /** false = lista de estaciones; true = registro de tramas. */
    private boolean showingPackets;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refreshRunnable = this::refresh;
    private boolean refreshScheduled;
    private String filter = "";

    private final NodeRepository.Listener repositoryListener = this::scheduleRefresh;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        repository = ((AprsApp) requireActivity().getApplication()).getNodeRepository();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = FragmentNodesBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        adapter = new NodeAdapter(node -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).openNodeOnMap(node.callsign);
            }
        });
        packetAdapter = new PacketAdapter(this::showPacketDetail);
        binding.nodesList.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.nodesList.setAdapter(adapter);
        binding.nodesMenu.setOnClickListener(v -> NodeFilterMenu.show(requireContext(), v, repository));
        binding.roleChips.setOnCheckedStateChangeListener((group, checkedIds) -> refresh());
        binding.packetChips.setOnCheckedStateChangeListener((group, checkedIds) -> refresh());
        binding.viewToggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            showingPackets = checkedId == R.id.btn_view_packets;
            binding.nodesList.setAdapter(showingPackets ? packetAdapter : adapter);
            binding.roleChipsScroll.setVisibility(showingPackets ? View.GONE : View.VISIBLE);
            binding.packetChipsScroll.setVisibility(showingPackets ? View.VISIBLE : View.GONE);
            binding.nodesFilter.setHint(showingPackets
                    ? R.string.packets_search_hint : R.string.nodes_search_hint);
            refresh();
        });
        binding.nodesFilter.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                filter = s.toString().trim();
                refresh();
            }
        });
        refresh();
    }

    private void scheduleRefresh() {
        if (refreshScheduled || binding == null) return;
        refreshScheduled = true;
        handler.postDelayed(refreshRunnable, 180);
    }

    private void refresh() {
        refreshScheduled = false;
        if (binding == null || repository == null) return;
        if (showingPackets) {
            refreshPackets();
            return;
        }
        refreshNodes();
    }

    // ------------------------------------------------------------------
    // Registro de tramas
    // ------------------------------------------------------------------

    private void refreshPackets() {
        List<PacketLog> all = repository.getRecentPackets(PACKET_LIMIT);
        int tx = 0;
        for (PacketLog p : all) if (p.tx) tx++;
        binding.nodesSummary.setText(getString(R.string.packets_summary, all.size(), tx, all.size() - tx));

        int chipId = binding.packetChips.getCheckedChipId();
        String q = ProvinceCatalog.normalize(filter);
        List<PacketLog> filtered = new ArrayList<>();
        for (PacketLog p : all) {
            if (chipId == R.id.chip_packets_tx && !p.tx) continue;
            if (chipId == R.id.chip_packets_rx && p.tx) continue;
            if (!q.isEmpty()) {
                // Se busca también por la ruta: así se ve de un vistazo todo lo que pasó por un digi.
                String haystack = p.source + " " + p.destination + " " + p.path + " " + p.usedDigis
                        + " " + p.info;
                if (!ProvinceCatalog.normalize(haystack).contains(q)) continue;
            }
            filtered.add(p);
        }
        packetAdapter.submit(filtered);

        boolean empty = filtered.isEmpty();
        binding.nodesEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) {
            binding.nodesEmptyTitle.setText(all.isEmpty()
                    ? R.string.packets_empty_title : R.string.nodes_no_matches_title);
            binding.nodesEmptyHint.setText(all.isEmpty()
                    ? R.string.packets_empty_hint : R.string.nodes_no_matches_hint);
        }
    }

    /** La trama completa, tal cual pasó por la radio. */
    private void showPacketDetail(PacketLog p) {
        if (!isAdded()) return;
        String raw = p.raw == null || p.raw.trim().isEmpty() ? p.info : p.raw;
        String text = PacketAdapter.kindLabel(requireContext(), p)
                + "\n" + PacketAdapter.pathLabel(requireContext(), p)
                + "\n\n" + (raw == null ? "" : raw.trim());
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setTitle(getString(R.string.packet_detail_title,
                        getString(p.tx ? R.string.packet_tx : R.string.packet_rx), p.source))
                .setMessage(text)
                .setPositiveButton(R.string.btn_close, null)
                .setNeutralButton(R.string.btn_see_on_map, p.hasPosition ? (d, w) -> {
                    if (getActivity() instanceof MainActivity) {
                        ((MainActivity) getActivity()).openNodeOnMap(p.source);
                    }
                } : null)
                .show();
    }

    // ------------------------------------------------------------------
    // Lista de estaciones
    // ------------------------------------------------------------------

    private void refreshNodes() {
        List<AprsNode> all = repository.getAllNodes();
        int positioned = 0;
        for (AprsNode n : all) if (n.hasPosition) positioned++;
        binding.nodesSummary.setText(getString(R.string.nodes_summary, all.size(), positioned));

        int chipId = binding.roleChips.getCheckedChipId();
        String q = ProvinceCatalog.normalize(filter);
        List<AprsNode> filtered = new ArrayList<>();
        for (AprsNode n : all) {
            NodeRole role = n.role == null ? NodeRole.UNKNOWN : n.role;
            boolean roleOk;
            if (chipId == R.id.chip_trackers) {
                roleOk = role == NodeRole.TRACKER;
            } else if (chipId == R.id.chip_digis) {
                roleOk = role == NodeRole.DIGI;
            } else if (chipId == R.id.chip_fixed) {
                roleOk = role != NodeRole.TRACKER && role != NodeRole.DIGI;
            } else {
                roleOk = true;
            }
            if (!roleOk) continue;
            if (!q.isEmpty()) {
                boolean textOk = ProvinceCatalog.normalize(n.callsign).contains(q)
                        || ProvinceCatalog.normalize(n.comment == null ? "" : n.comment).contains(q)
                        || ProvinceCatalog.normalize(role.label).contains(q);
                if (!textOk) continue;
            }
            filtered.add(n);
        }
        adapter.submit(filtered);

        boolean empty = filtered.isEmpty();
        binding.nodesEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (empty) {
            boolean noData = all.isEmpty();
            if (noData) {
                binding.nodesEmptyTitle.setText(R.string.nodes_empty_window_title);
                binding.nodesEmptyHint.setText(getString(R.string.nodes_empty_window_hint,
                        NodeFilterMenu.label(requireContext(), repository.getMaxAgeHours())));
            } else {
                binding.nodesEmptyTitle.setText(R.string.nodes_no_matches_title);
                binding.nodesEmptyHint.setText(R.string.nodes_no_matches_hint);
            }
        }
    }

    public void onTabShown() {
        refresh();
    }

    @Override
    public void onResume() {
        super.onResume();
        repository.addListener(repositoryListener);
        refresh();
    }

    @Override
    public void onPause() {
        super.onPause();
        repository.removeListener(repositoryListener);
        handler.removeCallbacks(refreshRunnable);
        refreshScheduled = false;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        handler.removeCallbacksAndMessages(null);
        binding = null;
    }
}
