package es.aprsnavigator.app.ui;

import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import es.aprsnavigator.app.R;
import es.aprsnavigator.app.aprs.MessageRules;
import es.aprsnavigator.app.model.AprsNode;

/** Buscador de estaciones de «Rastreo» y «Nuevo mensaje»: por indicativo o comentario. */
final class StationPicker {
    private static final class Row {
        final String callsign;
        final String title;
        final String detail;

        Row(String callsign, String title, String detail) {
            this.callsign = callsign;
            this.title = title;
            this.detail = detail;
        }
    }

    private StationPicker() {
    }

    /**
     * @param allowTyped permite elegir un indicativo escrito aunque no se haya oído
     */
    static void show(Context context, int title, List<AprsNode> stations, boolean allowTyped,
                     Consumer<String> onPick) {
        show(context, title, stations, 0, allowTyped, onPick);
    }

    /**
     * @param maxStations máximo de estaciones recientes que se listan sin filtrar (0 = sin límite)
     */
    static void show(Context context, int title, List<AprsNode> stations, int maxStations,
                     boolean allowTyped, Consumer<String> onPick) {
        List<AprsNode> sorted = new ArrayList<>(stations);
        sorted.sort((a, b) -> Long.compare(b.lastSeen, a.lastSeen));
        List<Row> rows = new ArrayList<>();

        EditText input = new EditText(context);
        input.setSingleLine();
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setHint(R.string.picker_hint);

        ArrayAdapter<Row> adapter = new ArrayAdapter<Row>(context,
                android.R.layout.simple_list_item_2, android.R.id.text1, rows) {
            @NonNull
            @Override
            public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
                View view = super.getView(position, convertView, parent);
                Row row = getItem(position);
                ((TextView) view.findViewById(android.R.id.text1)).setText(row.title);
                ((TextView) view.findViewById(android.R.id.text2)).setText(row.detail);
                return view;
            }
        };
        ListView list = new ListView(context);
        list.setAdapter(adapter);
        TextView empty = new TextView(context);
        empty.setText(R.string.picker_empty);
        int pad = UiUtils.dp(context, 22);
        empty.setPadding(0, pad, 0, pad);

        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);
        box.addView(empty);
        box.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiUtils.dp(context, 220)));

        Runnable filter = () -> {
            String query = input.getText().toString().trim().toUpperCase(Locale.ROOT);
            rows.clear();
            boolean exact = false;
            int shown = 0;
            for (AprsNode n : sorted) {
                // Sin búsqueda se muestran solo las últimas «maxStations» estaciones escuchadas;
                // al escribir, se puede buscar en toda la ventana de estaciones recientes.
                if (query.isEmpty() && maxStations > 0 && shown >= maxStations) break;
                String comment = n.comment == null ? "" : n.comment.trim();
                if (!query.isEmpty() && !n.callsign.toUpperCase(Locale.ROOT).contains(query)
                        && !comment.toUpperCase(Locale.ROOT).contains(query)) {
                    continue;
                }
                exact |= n.callsign.equalsIgnoreCase(query);
                String heard = UiUtils.formatLastPacketTime(context, n.lastSeen, System.currentTimeMillis());
                String detail = context.getString(R.string.picker_last_heard, heard);
                rows.add(new Row(n.callsign, n.callsign,
                        comment.isEmpty() ? detail : detail + " \u00b7 " + comment));
                shown++;
            }
            if (allowTyped && !exact && MessageRules.isValidCallsign(query)) {
                rows.add(0, new Row(query, context.getString(R.string.picker_typed, query), ""));
            }
            adapter.notifyDataSetChanged();
            empty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
        };

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setView(box)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        list.setOnItemClickListener((parent, view, position, id) -> {
            dialog.dismiss();
            onPick.accept(rows.get(position).callsign);
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                filter.run();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        filter.run();
        dialog.show();
    }
}
