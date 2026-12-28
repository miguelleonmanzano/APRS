package es.aprsnavigator.app.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import es.aprsnavigator.app.R;
import es.aprsnavigator.app.aprs.SignalQuality;
import es.aprsnavigator.app.model.PacketLog;

/**
 * Registro de tramas: cada fila deja claro de un vistazo si la trama salió de nuestro equipo
 * (TX) o la recibió (RX), de quién a quién va y por qué digipeaters pasó.
 */
public class PacketAdapter extends RecyclerView.Adapter<PacketAdapter.VH> {
    public interface Listener {
        void onPacketClicked(PacketLog packet);
    }

    private final List<PacketLog> items = new ArrayList<>();
    private final Listener listener;

    public PacketAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submit(List<PacketLog> packets) {
        items.clear();
        if (packets != null) items.addAll(packets);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new VH(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_packet, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        PacketLog p = items.get(position);
        Context ctx = h.itemView.getContext();
        // TX en azul; RX en gris pizarra para que el verde, ámbar y rojo signifiquen solo calidad.
        int color = ContextCompat.getColor(ctx, p.tx ? R.color.primary : R.color.on_surface_variant);

        h.direction.setText(p.tx ? R.string.packet_tx : R.string.packet_rx);
        h.direction.setTextColor(color);
        h.direction.setBackground(UiUtils.badgeBackground(color));
        UiUtils.tintBackground(h.stripe, color);

        String destination = p.destination == null || p.destination.isEmpty() ? "?" : p.destination;
        h.route.setText(ctx.getString(R.string.packet_route, p.source, destination));
        h.time.setText(UiUtils.formatClockTime(p.ts));
        h.kind.setText(kindLabel(ctx, p));
        h.path.setText(pathLabel(ctx, p));
        String signal = signalLabel(ctx, p);
        h.signal.setVisibility(signal.isEmpty() ? View.GONE : View.VISIBLE);
        h.signal.setText(signal);
        // Calidad de recepción en color: verde buena, ámbar regular, rojo mala. Las transmitidas
        // no tienen señal que valorar y se quedan con el azul de TX.
        if (!p.tx) {
            SignalQuality.Level level = SignalQuality.rate(p.snrDb, p.rssiDbm);
            int quality = qualityColor(ctx, level);
            UiUtils.tintBackground(h.stripe, quality);
            h.signal.setTextColor(quality);
            h.signal.setText(signal + "  ·  " + qualityLabel(ctx, level));
        } else {
            h.signal.setTextColor(ContextCompat.getColor(ctx, R.color.on_surface_variant));
        }
        String info = p.info == null || p.info.trim().isEmpty() ? p.raw : p.info;
        h.info.setText(info == null ? "" : info.trim());
        h.itemView.setOnClickListener(v -> listener.onPacketClicked(p));
    }

    /** Qué lleva la trama, en palabras: baliza, mensaje, estado… */
    static String kindLabel(Context ctx, PacketLog p) {
        String kind = p.txKind == null ? "" : p.txKind.trim().toLowerCase(Locale.ROOT);
        switch (kind) {
            case "beacon":
                return ctx.getString(R.string.packet_kind_beacon);
            case "msg":
                return ctx.getString(R.string.packet_kind_message);
            case "ack":
                return ctx.getString(R.string.packet_kind_ack);
            case "digi":
                return ctx.getString(R.string.packet_kind_digi);
            case "telem":
                return ctx.getString(R.string.packet_kind_telemetry);
            case "sos":
                return ctx.getString(R.string.packet_kind_sos);
            default:
                break;
        }
        String type = p.type == null ? "" : p.type;
        switch (type) {
            case "POSITION":
                return ctx.getString(R.string.packet_kind_position);
            case "MESSAGE":
                return ctx.getString(R.string.packet_kind_message);
            case "STATUS":
                return ctx.getString(R.string.packet_kind_status);
            default:
                return ctx.getString(R.string.packet_kind_other);
        }
    }

    /**
     * La ruta en cristiano. Lo que de verdad importa es si llegó directa o la repitió alguien,
     * así que eso va primero; después, los saltos que la trama declaraba.
     */
    static String pathLabel(Context ctx, PacketLog p) {
        StringBuilder sb = new StringBuilder();
        if (p.routeUnknown()) {
            return ctx.getString(R.string.packet_path_unknown);
        }
        if (p.usedDigis.isEmpty()) {
            sb.append(ctx.getString(p.tx ? R.string.packet_path_direct_tx : R.string.packet_path_direct));
        } else {
            sb.append(ctx.getString(R.string.packet_path_repeated, join(p.usedDigis, " ▸ ")));
        }
        if (!p.path.isEmpty()) {
            sb.append('\n').append(ctx.getString(R.string.packet_path_full, join(p.path, " ▸ ")));
        }
        return sb.toString();
    }

    /** Verde buena, ámbar regular, rojo mala; gris si el equipo no informa de la señal. */
    static int qualityColor(Context ctx, SignalQuality.Level level) {
        switch (level) {
            case GOOD:
                return ContextCompat.getColor(ctx, R.color.status_green);
            case FAIR:
                return ContextCompat.getColor(ctx, R.color.status_amber);
            case POOR:
                return ContextCompat.getColor(ctx, R.color.status_red);
            default:
                return ContextCompat.getColor(ctx, R.color.status_gray);
        }
    }

    static String qualityLabel(Context ctx, SignalQuality.Level level) {
        switch (level) {
            case GOOD:
                return ctx.getString(R.string.signal_quality_good);
            case FAIR:
                return ctx.getString(R.string.signal_quality_fair);
            case POOR:
                return ctx.getString(R.string.signal_quality_poor);
            default:
                return ctx.getString(R.string.signal_quality_unknown);
        }
    }

    private static String signalLabel(Context ctx, PacketLog p) {
        if (!p.hasSignal()) return "";
        StringBuilder sb = new StringBuilder();
        if (!Double.isNaN(p.rssiDbm)) {
            sb.append(ctx.getString(R.string.packet_rssi, (int) Math.round(p.rssiDbm)));
        }
        if (!Double.isNaN(p.snrDb)) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(ctx.getString(R.string.packet_snr, p.snrDb));
        }
        return sb.toString();
    }

    private static String join(List<String> values, String separator) {
        StringBuilder sb = new StringBuilder();
        for (String v : values) {
            if (sb.length() > 0) sb.append(separator);
            sb.append(v);
        }
        return sb.toString();
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final View stripe;
        final TextView direction;
        final TextView route;
        final TextView time;
        final TextView kind;
        final TextView path;
        final TextView signal;
        final TextView info;

        VH(@NonNull View itemView) {
            super(itemView);
            stripe = itemView.findViewById(R.id.packet_stripe);
            direction = itemView.findViewById(R.id.packet_direction);
            route = itemView.findViewById(R.id.packet_route);
            time = itemView.findViewById(R.id.packet_time);
            kind = itemView.findViewById(R.id.packet_kind);
            path = itemView.findViewById(R.id.packet_path);
            signal = itemView.findViewById(R.id.packet_signal);
            info = itemView.findViewById(R.id.packet_info);
        }
    }
}
