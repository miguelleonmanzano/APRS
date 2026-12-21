package es.aprsnavigator.app.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import es.aprsnavigator.app.R;
import es.aprsnavigator.app.aprs.GeoUtils;
import es.aprsnavigator.app.model.AprsNode;
import es.aprsnavigator.app.model.NodeRole;

/** Lista de nodos APRS descubiertos. */
public class NodeAdapter extends RecyclerView.Adapter<NodeAdapter.VH> {
    public interface Listener {
        void onNodeClicked(AprsNode node);
    }

    private final List<AprsNode> items = new ArrayList<>();
    private final Listener listener;

    public NodeAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submit(List<AprsNode> nodes) {
        items.clear();
        if (nodes != null) items.addAll(nodes);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_node, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        AprsNode n = items.get(position);
        android.content.Context ctx = h.itemView.getContext();
        int color = UiUtils.roleColor(ctx, n.role);
        NodeRole role = n.role == null ? NodeRole.UNKNOWN : n.role;

        h.callsign.setText(n.callsign);
        h.demo.setVisibility(n.isDemo() ? View.VISIBLE : View.GONE);
        h.badge.setText(role.shortLabel);
        h.badge.setTextColor(color);
        h.badge.setBackground(UiUtils.badgeBackground(color));
        UiUtils.tintBackground(h.dot, color);

        long now = System.currentTimeMillis();
        h.lastTime.setText(ctx.getString(R.string.last_packet_time,
                UiUtils.formatLastPacketTime(ctx, n.lastSeen, now)));
        h.comment.setText(n.comment == null || n.comment.isEmpty() ? role.label : n.comment);
        if (n.isPositioned()) {
            h.coords.setText(GeoUtils.formatLat(n.lat) + " · " + GeoUtils.formatLon(n.lon) + " · "
                    + UiUtils.timeAgo(ctx, n.lastSeen, now));
        } else {
            h.coords.setText(R.string.node_no_position);
        }
        StringBuilder meta = new StringBuilder();
        if (n.isPositioned() && n.speedKnots != null) {
            meta.append(UiUtils.speedKmh(n.speedKnots)).append(" km/h · ");
        }
        meta.append(n.packetCount).append(n.packetCount == 1 ? " paquete" : " paquetes");
        h.meta.setText(meta.toString());
        h.itemView.setOnClickListener(v -> listener.onNodeClicked(n));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final View dot;
        final TextView callsign;
        final TextView demo;
        final TextView badge;
        final TextView lastTime;
        final TextView comment;
        final TextView coords;
        final TextView meta;

        VH(@NonNull View itemView) {
            super(itemView);
            dot = itemView.findViewById(R.id.node_dot);
            callsign = itemView.findViewById(R.id.node_callsign);
            demo = itemView.findViewById(R.id.node_demo);
            badge = itemView.findViewById(R.id.node_badge);
            lastTime = itemView.findViewById(R.id.node_last_time);
            comment = itemView.findViewById(R.id.node_comment);
            coords = itemView.findViewById(R.id.node_coords);
            meta = itemView.findViewById(R.id.node_meta);
        }
    }
}
