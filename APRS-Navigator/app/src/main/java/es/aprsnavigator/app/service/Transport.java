package es.aprsnavigator.app.service;

import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.model.ParsedPacket;
import es.aprsnavigator.app.model.TrackerGpsStatus;

/** Fuente de paquetes APRS (tracker Bluetooth SPP o LE, digipeater o iGate por TCP). */
public interface Transport {
    interface Callback {
        void onState(ConnectionSnapshot.State state, String detail);

        void onPacket(ParsedPacket packet);

        /**
         * Aviso de texto del firmware del tracker (evento NUS «evt=log»), por ejemplo
         * «Acuse (ack) de EA5HIR-10 {18}». Sirve de respaldo cuando la trama del ACK
         * no llega como evento «evt=rx».
         */
        default void onFirmwareLog(String message) {
        }

        /**
         * Indicativo propio del tracker conectado y de dónde lo ha sacado la app: estado del
         * firmware, sus propias transmisiones, el nombre que anuncia, una característica GATT
         * o la deducción por balizas repetidas (ver {@link es.aprsnavigator.app.data.AppPrefs}).
         */
        default void onOwnCallsign(String callsign, String source) {
        }

        /**
         * Estado del GPS del tracker recibido por el canal NUS (evento «status», p. ej.
         * Chirptenna): fijación y número de satélites. Los equipos solo BLE-KISS no lo envían.
         */
        default void onTrackerGps(TrackerGpsStatus gps) {
        }
    }

    /** Inicia la recepción. No debe bloquear el hilo llamante. */
    void start(Callback callback);

    /** Cierra la fuente y libera sus recursos. */
    void close();

    /**
     * Envía un mensaje APRS de texto al indicativo indicado, si la fuente lo permite.
     * Por defecto las fuentes son solo de recepción y devuelven false.
     */
    default boolean sendMessage(String to, String text) {
        return false;
    }

    /**
     * true si el propio equipo tiene mensajería: construye la trama, la repite hasta recibir el
     * acuse y acusa por su cuenta lo que recibe. Con el resto de trackers la app hace todo eso
     * ella misma mandando tramas con {@link #sendRawFrame(String)}.
     */
    default boolean supportsChat() {
        return false;
    }

    /** Envía un mensaje de texto del usuario; el acuse y los reintentos los lleva el equipo. */
    default boolean sendChat(String to, String text) {
        return false;
    }

    /** true si la fuente puede transmitir tramas por radio (baliza, consulta ?APRSP). */
    default boolean canSendRaw() {
        return false;
    }

    /** Pide al equipo su estado (indicativo y GPS con su posición); sin efecto si no lo admite. */
    default void requestStatus() {
    }

    /**
     * Fija el indicativo propio confirmado o corregido por el usuario. Manda sobre lo que la
     * fuente haya aprendido por su cuenta y es el que se usa como origen de lo que se transmita.
     */
    default void applyOwnCallsign(String callsign, String source) {
    }

    /** Transmite por radio una trama TNC2 tal cual (por ejemplo una baliza); false si la fuente no puede. */
    default boolean sendRawFrame(String tnc2) {
        return false;
    }
}
