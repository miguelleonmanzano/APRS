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
import es.aprsnavigator.app.model.AprsNode;
import es.aprsnavigator.app.model.Province;

/** Sugerencias del buscador del mapa: nodos APRS, provincias y coordenadas. */
public class SearchAdapter extends RecyclerView.Adapter<SearchAdapter.VH> {
    public enum Kind { NODE, PROVINCE, COORDS }

    public static class Suggestion {
        public final Kind kind;
        public final String title;
        public final String subtitle;
        public final int color;
        public final AprsNode node;
        public final Province province;
        public final double lat;
        public final double lon;

        public Suggestion(Kind kind, String title, String subtitle, int color,
                          AprsNode node, Province province, double lat, double lon) {
            this.kind = kind;
            this.title = title;
            this.subtitle = subtitle;
            this.color = color;
            this.node = node;
            this.province = province;
            this.lat = lat;
            this.lon = lon;
        }
    }

    public interface Listener {
        void onSuggestionSelected(Suggestion suggestion);
    }

    private final List<Suggestion> items = new ArrayList<>();
    private final Listener listener;

    public SearchAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submit(List<Suggestion> suggestions) {
        items.clear();
        if (suggestions != null) items.addAll(suggestions);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_search_suggestion, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        Suggestion s = items.get(position);
        holder.title.setText(s.title);
        holder.subtitle.setText(s.subtitle);
        UiUtils.tintBackground(holder.dot, s.color);
        holder.itemView.setOnClickListener(v -> listener.onSuggestionSelected(s));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final View dot;
        final TextView title;
        final TextView subtitle;

        VH(@NonNull View itemView) {
            super(itemView);
            dot = itemView.findViewById(R.id.suggestion_dot);
            title = itemView.findViewById(R.id.suggestion_title);
            subtitle = itemView.findViewById(R.id.suggestion_subtitle);
        }
    }
}
