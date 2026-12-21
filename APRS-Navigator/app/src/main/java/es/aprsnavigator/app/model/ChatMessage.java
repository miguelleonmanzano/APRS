package es.aprsnavigator.app.model;

/** Un mensaje APRS de texto, enviado o recibido. */
public class ChatMessage {
    /** Enviado y a la espera de acuse. */
    public static final int SENDING = 0;
    public static final int ACKED = 1;
    public static final int REJECTED = 2;
    public static final int NO_ACK = 3;
    /** El tracker solo sigue un envío: se mandó otro antes de llegar el acuse. */
    public static final int SUPERSEDED = 4;
    public static final int RECEIVED = 5;

    public long id;
    /** La otra estación. */
    public String peer = "";
    public String text = "";
    public String msgId = "";
    public boolean outgoing;
    public boolean read = true;
    public int state;
    public long time;
}
