package es.aprsnavigator.app.service;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.util.Log;

import es.aprsnavigator.app.R;

/**
 * Avisos sonoros del tracker, con timbre de sonar/radar (ping + ecos):
 *  - Transmisiones (ping agudo, 1568 Hz):
 *      · baliza periódica  -> ping corto con eco (~0,28 s)
 *      · consulta ?APRSP   -> ping largo con cola de ecos (~1,08 s)
 *  - Recepciones (tono grave, 659 Hz):
 *      · trama cualquiera (otras estaciones, digis…) -> tono corto con eco (~0,28 s)
 *      · respuesta del destino a nuestra consulta ?APRSP (ACK/REJ, posición o mensaje)
 *        -> tono largo con cola de ecos (~1,08 s)
 * Los WAV se generan con tools/build_sounds.py y se cargan una sola vez con
 * SoundPool para tener baja latencia.
 */
public class BeepPlayer {
    private static final String TAG = "AprsBeep";

    private final SoundPool soundPool;
    private final int txShortId;
    private final int txLongId;
    private final int rxShortId;
    private final int rxLongId;
    private volatile boolean txShortReady;
    private volatile boolean txLongReady;
    private volatile boolean rxShortReady;
    private volatile boolean rxLongReady;

    public BeepPlayer(Context context) {
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        soundPool = new SoundPool.Builder()
                .setMaxStreams(4)
                .setAudioAttributes(attrs)
                .build();
        txShortId = soundPool.load(context.getApplicationContext(), R.raw.tx_ping_short, 1);
        txLongId = soundPool.load(context.getApplicationContext(), R.raw.tx_ping_long, 1);
        rxShortId = soundPool.load(context.getApplicationContext(), R.raw.rx_low_short, 1);
        rxLongId = soundPool.load(context.getApplicationContext(), R.raw.rx_low_long, 1);
        soundPool.setOnLoadCompleteListener((pool, sampleId, status) -> {
            if (status != 0) return;
            if (sampleId == txShortId) txShortReady = true;
            else if (sampleId == txLongId) txLongReady = true;
            else if (sampleId == rxShortId) rxShortReady = true;
            else if (sampleId == rxLongId) rxLongReady = true;
        });
    }

    /** Transmisión: baliza periódica (ping agudo corto con eco). */
    public void playTxShort() {
        play(txShortId, txShortReady, "tx_ping_corto");
    }

    /** Transmisión: solicitud de posición ?APRSP (ping agudo largo con ecos). */
    public void playTxLong() {
        play(txLongId, txLongReady, "tx_ping_largo");
    }

    /** Recepción: trama cualquiera o ACK (tono grave corto con eco). */
    public void playRxShort() {
        play(rxShortId, rxShortReady, "rx_grave_corto");
    }

    /** Recepción: respuesta a nuestra consulta (tono grave largo con ecos). */
    public void playRxLong() {
        play(rxLongId, rxLongReady, "rx_grave_largo");
    }

    private void play(int id, boolean ready, String name) {
        if (!ready) {
            Log.d(TAG, "sonido " + name + " aún cargando, se omite");
            return;
        }
        try {
            soundPool.play(id, 0.75f, 0.75f, 1, 0, 1.0f);
            Log.d(TAG, "suena " + name);
        } catch (Exception e) {
            // si el sistema de audio no está disponible, no se interrumpe la recepción
            Log.w(TAG, "no se pudo reproducir " + name, e);
        }
    }
}
