package es.aprsnavigator.app.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.text.Html;
import android.text.method.LinkMovementMethod;
import android.view.View;
import android.widget.PopupMenu;
import android.widget.TextView;

import java.lang.ref.WeakReference;

import es.aprsnavigator.app.AprsApp;
import es.aprsnavigator.app.data.AppPrefs;

/** Entradas del menú ☰ (Instrucciones, Acerca de, Cerrar aplicación) y el aviso del sonido. */
public final class AppMenu {
    private static final long SOUND_INFO_MS = 5000L;
    private static WeakReference<AlertDialog> soundDialog = new WeakReference<>(null);

    private AppMenu() {
    }

    /** Añade las entradas comunes al final del menú principal del mapa. */
    public static void extend(PopupMenu menu, View anchor) {
        Activity activity = activityOf(anchor.getContext());
        if (activity == null) return;
        menu.getMenu().add("Instrucciones").setOnMenuItemClickListener(item -> {
            instructions(activity);
            return true;
        });
        menu.getMenu().add("Acerca de").setOnMenuItemClickListener(item -> {
            about(activity);
            return true;
        });
        menu.getMenu().add("Cerrar aplicación").setOnMenuItemClickListener(item -> {
            confirmExit(activity);
            return true;
        });
    }

    /** Ventana de 5 segundos con el significado de los tonos, tras pulsar el botón de sonido. */
    public static void soundInfo(View anchor) {
        Activity activity = activityOf(anchor.getContext());
        if (activity == null || activity.isFinishing()) return;
        dismiss(soundDialog.get());
        AlertDialog dialog = builder(activity,
                AppPrefs.isSoundEnabled(activity) ? "Sonido activado" : "Sonido desactivado")
                .setMessage(Html.fromHtml("<b><u>Modo normal</u></b><br>"
                        + "<b>Agudo corto</b>: tu baliza o mensaje enviado<br>"
                        + "<b>Grave corto</b>: trama o acuse recibido<br><br>"
                        + "<b><u>Modo Rastreo</u></b><br>"
                        + "<b>Agudo largo</b>: consulta de posición enviada<br>"
                        + "<b>Grave largo</b>: respuesta a tu consulta", Html.FROM_HTML_MODE_LEGACY))
                .create();
        dialog.show();
        soundDialog = new WeakReference<>(dialog);
        new Handler(Looper.getMainLooper()).postDelayed(() -> dismiss(dialog), SOUND_INFO_MS);
    }

    private static void instructions(Activity activity) {
        builder(activity, "Instrucciones").setMessage(Html.fromHtml(
                "<b>1. Conectar</b><br>Enciende el tracker y el Bluetooth. Al abrir la app salen los trackers visibles: "
                        + "a los 10 s conecta con el último usado, o toca otro. La primera vez se pide tu indicativo y SSID.<br><br>"
                        + "<b>2. Indicadores (arriba)</b><br>Verde: funciona. Rojo: sin señal. Gris: desactivado.<br>"
                        + "Indicativo: abre la configuración Bluetooth.<br>GPS APRS: datos del GPS del tracker.<br>"
                        + "GPS móvil y Brújula: datos y botón para desactivar.<br><br>"
                        + "<b>3. Mapa</b><br>Toca una estación para ver su ficha. Mantén pulsado el mapa para poner una chincheta. "
                        + "Botones: zoom, centrar en tu estación y sonido.<br><br>"
                        + "<b>4. Navegar</b><br>Sigue tu estación, con rumbo y ruta reciente.<br><br>"
                        + "<b>5. Rastreo</b><br>Elige una estación y la app indica distancia y dirección. "
                        + "Mientras está abierta transmite por radio consultas de posición.<br><br>"
                        + "<b>6. Mensajes</b><br>Hasta 67 caracteres. Para enviar hace falta un tracker compatible por Bluetooth LE.<br><br>"
                        + "<b>7. Menú</b><br>Tráfico (estaciones oídas), Mapas (descarga para usar sin internet), "
                        + "Configuración y Cerrar aplicación.<br><br>"
                        + "<b>Importante</b><br>Al conectar, la app puede enviar una baliza por radio. "
                        + "Transmitir requiere licencia de radioaficionado.<br>"
                        + "Si sales sin usar <i>Cerrar aplicación</i>, sigue recibiendo en segundo plano.",
                Html.FROM_HTML_MODE_LEGACY)).setPositiveButton("Cerrar", null).show();
    }

    private static void about(Activity activity) {
        String version;
        try {
            version = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            version = "?";
        }
        AlertDialog dialog = builder(activity, "Acerca de").setMessage(Html.fromHtml(
                "<b>APRS Navigator</b><br>Versión " + version + "<br>Navegador APRS sin conexión para radioaficionados.<br><br>"
                        + "<b>Autor</b><br>miguelleonmanzano · EA5KGJ<br><br>"
                        + "<b>Proyecto</b><br><a href=\"https://github.com/miguelleonmanzano/APRS\">github.com/miguelleonmanzano/APRS</a><br><br>"
                        + "<b>Licencia MIT</b><br>Copyright © 2026 miguelleonmanzano (EA5KGJ)<br><br>"
                        + "<small>Permission is hereby granted, free of charge, to any person obtaining a copy of this software "
                        + "and associated documentation files (the \"Software\"), to deal in the Software without restriction, "
                        + "including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, "
                        + "and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, "
                        + "subject to the following conditions:<br><br>The above copyright notice and this permission notice shall "
                        + "be included in all copies or substantial portions of the Software.<br><br>THE SOFTWARE IS PROVIDED "
                        + "\"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE "
                        + "WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT "
                        + "SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER "
                        + "IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE "
                        + "OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.</small><br><br>"
                        + "<b>Terceros</b><br>Cartografía © Instituto Geográfico Nacional de España (CC BY 4.0).<br>"
                        + "osmdroid (Apache 2.0).", Html.FROM_HTML_MODE_LEGACY))
                .setPositiveButton("Cerrar", null).show();
        TextView message = dialog.findViewById(android.R.id.message);
        if (message != null) message.setMovementMethod(LinkMovementMethod.getInstance());
    }

    private static void confirmExit(Activity activity) {
        builder(activity, "Cerrar aplicación")
                .setMessage("Se desconectará el tracker y la app no quedará funcionando en segundo plano: "
                        + "no recibirá tramas ni mensajes hasta que la vuelvas a abrir.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Cerrar", (d, w) -> exit(activity))
                .show();
    }

    private static void exit(Activity activity) {
        ((AprsApp) activity.getApplication()).getConnectionController().disconnect();
        activity.finishAndRemoveTask();
        new Handler(Looper.getMainLooper()).postDelayed(() -> Process.killProcess(Process.myPid()), 400L);
    }

    private static AlertDialog.Builder builder(Activity activity, String title) {
        return new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert).setTitle(title);
    }

    private static void dismiss(AlertDialog dialog) {
        if (dialog == null || !dialog.isShowing()) return;
        try {
            dialog.dismiss();
        } catch (IllegalArgumentException ignored) {
            // La ventana ya se había cerrado.
        }
    }

    private static Activity activityOf(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }
}
