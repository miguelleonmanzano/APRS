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

/** Lista de todos los nodos descubiertos con filtros por rol y texto. */
public class NodesFragment extends Fragment {
    private FragmentNodesBinding binding;
    private NodeRepository repository;
    private NodeAdapter adapter;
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
        binding.nodesList.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.nodesList.setAdapter(adapter);
        binding.nodesMenu.setOnClickListener(v -> NodeFilterMenu.show(requireContext(), v, repository));
        binding.roleChips.setOnCheckedStateChangeListener((group, checkedIds) -> refresh());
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
