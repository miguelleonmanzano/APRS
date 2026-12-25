package es.aprsnavigator.app.ui;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import es.aprsnavigator.app.R;
import es.aprsnavigator.app.data.AppPrefs;

/** Añade a Rastreo y Navegar el botón de sonido y deja el rumbo junto al indicativo. */
public final class ScreenExtras {
    private ScreenExtras() {
    }

    public static void foxHunt(Activity activity) {
        addSoundButton(activity, R.id.nav_controls);
    }

    public static void navigator(Activity activity) {
        headingBesideCallsign(activity);
        addSoundButton(activity, R.id.navigator_controls);
    }

    /** Separador y botón de sonido al final de la columna de controles de la derecha. */
    private static void addSoundButton(Activity activity, int controlsId) {
        LinearLayout column = (LinearLayout) ((ViewGroup) activity.findViewById(controlsId)).getChildAt(0);
        View divider = new View(activity);
        divider.setBackgroundColor(activity.getColor(R.color.outline_variant));
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(dp(activity, 24), dp(activity, 1));
        dividerParams.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        column.addView(divider, dividerParams);

        ImageButton button = new ImageButton(activity);
        TypedValue ripple = new TypedValue();
        activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true);
        button.setBackgroundResource(ripple.resourceId);
        int pad = dp(activity, 10);
        button.setPadding(pad, pad, pad, pad);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        column.addView(button, new LinearLayout.LayoutParams(dp(activity, 44), dp(activity, 44)));
        paint(activity, button);
        button.setOnClickListener(v -> {
            AppPrefs.setSoundEnabled(activity, !AppPrefs.isSoundEnabled(activity));
            paint(activity, button);
            AppMenu.soundInfo(v);
        });
    }

    private static void paint(Activity activity, ImageButton button) {
        boolean on = AppPrefs.isSoundEnabled(activity);
        button.setImageResource(on ? R.drawable.ic_volume_up : R.drawable.ic_volume_off);
        button.setImageTintList(ColorStateList.valueOf(activity.getColor(on ? R.color.primary : R.color.outline)));
        button.setContentDescription(activity.getString(on ? R.string.sound_toggle_on : R.string.sound_toggle_off));
    }

    /** En Navegar el rumbo va en la misma línea que el indicativo, a su derecha. */
    private static void headingBesideCallsign(Activity activity) {
        TextView callsign = activity.findViewById(R.id.navigator_callsign);
        TextView heading = activity.findViewById(R.id.navigator_heading);
        ViewGroup parent = (ViewGroup) callsign.getParent();
        int index = parent.indexOfChild(callsign);
        parent.removeView(callsign);
        parent.removeView(heading);
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBaselineAligned(true);
        row.addView(callsign, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        headingParams.setMarginStart(dp(activity, 10));
        heading.setMaxLines(1);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(heading, headingParams);
        parent.addView(row, index, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
