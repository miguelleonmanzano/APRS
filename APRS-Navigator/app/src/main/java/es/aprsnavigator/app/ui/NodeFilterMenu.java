package es.aprsnavigator.app.ui;

import android.content.Context;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.PopupMenu;
import android.widget.Toast;

import es.aprsnavigator.app.R;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.data.NodeRepository;

/** Menú emergente para elegir la antigüedad máxima de los nodos visibles (24 h por defecto). */
public final class NodeFilterMenu {
    public static final int[] HOURS = {1, 3, 6, 12, 24, 48, 168, 720};

    private NodeFilterMenu() {
    }

    public static String label(Context context, int hours) {
        switch (hours) {
            case 1:
                return context.getString(R.string.node_age_1h);
            case 3:
                return context.getString(R.string.node_age_3h);
            case 6:
                return context.getString(R.string.node_age_6h);
            case 12:
                return context.getString(R.string.node_age_12h);
            case 24:
                return context.getString(R.string.node_age_24h);
            case 48:
                return context.getString(R.string.node_age_48h);
            case 168:
                return context.getString(R.string.node_age_7d);
            case 720:
                return context.getString(R.string.node_age_30d);
            default:
                return hours + " h";
        }
    }

    public static void show(Context context, View anchor, NodeRepository repository) {
        PopupMenu popup = new PopupMenu(context, anchor);
        Menu menu = popup.getMenu();
        int current = repository.getMaxAgeHours();
        menu.add(0, 0, 0, context.getString(R.string.node_filter_title)).setEnabled(false);
        for (int i = 0; i < HOURS.length; i++) {
            int h = HOURS[i];
            MenuItem item = menu.add(1, h, i + 1, label(context, h));
            item.setCheckable(true);
            item.setChecked(h == current);
        }
        menu.setGroupCheckable(1, true, true);
        popup.setOnMenuItemClickListener(item -> {
            int hours = item.getItemId();
            if (hours <= 0) return false;
            AppPrefs.setNodeMaxAgeHours(context, hours);
            repository.setMaxAgeHours(hours);
            Toast.makeText(context, context.getString(R.string.node_filter_changed, label(context, hours)),
                    Toast.LENGTH_SHORT).show();
            return true;
        });
        popup.show();
    }
}
