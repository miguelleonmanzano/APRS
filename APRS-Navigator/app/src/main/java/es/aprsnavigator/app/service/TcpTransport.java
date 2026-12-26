package es.aprsnavigator.app.service;

import android.content.Context;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import es.aprsnavigator.app.aprs.AprsStreamDecoder;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.model.ParsedPacket;

/**
 * Fuente TCP para alimentarse de un digipeater/iGate de la red local que exponga
 * el flujo APRS (texto TNC2, KISS o NMEA). Solo recepción.
 */
public class TcpTransport implements Transport {
    private final Context context;
    private volatile boolean closed;
    private volatile Socket socket;
    private volatile OutputStream output;

    public TcpTransport(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public void start(Callback callback) {
        Thread thread = new Thread(() -> run(callback), "aprs-tcp");
        thread.setDaemon(true);
        thread.start();
    }

    private void run(Callback callback) {
        String host = AppPrefs.getTcpHost(context);
        int port = AppPrefs.getTcpPort(context);
        if (host == null || host.trim().isEmpty()) {
            callback.onState(ConnectionSnapshot.State.ERROR, "Indica la dirección del digipeater o iGate");
            return;
        }
        String label = host.trim() + ":" + port;
        try {
            Socket s = new Socket();
            s.connect(new InetSocketAddress(host.trim(), port), 8000);
            s.setTcpNoDelay(true);
            s.setKeepAlive(true);
            if (closed) {
                closeQuietly(s);
                return;
            }
            socket = s;
            output = s.getOutputStream();
            callback.onState(ConnectionSnapshot.State.CONNECTED, label);

            InputStream in = s.getInputStream();
            byte[] buffer = new byte[1024];
            AprsStreamDecoder decoder = new AprsStreamDecoder();
            List<ParsedPacket> out = new ArrayList<>();
            StringBuilder greeting = new StringBuilder();
            boolean loggedIn = false;
            while (!closed) {
                int n = in.read(buffer);
                if (n < 0) break;
                if (n > 0) {
                    // Un servidor APRS-IS (aprsc, javAPRSSrvr) saluda con una línea que empieza
                    // por «#» y no envía nada hasta recibir el login. Un iGate o TNC que expone
                    // su flujo en crudo no saluda, y a ese no se le escribe nada.
                    if (!loggedIn && greeting.length() < 256) {
                        for (int i = 0; i < n; i++) greeting.append((char) (buffer[i] & 0xFF));
                        if (looksLikeAprsIs(greeting.toString())) {
                            loggedIn = sendLogin();
                            if (loggedIn) callback.onState(ConnectionSnapshot.State.CONNECTED,
                                    label + " · APRS-IS");
                        }
                    }
                    out.clear();
                    decoder.feed(buffer, n, System.currentTimeMillis(), out);
                    for (ParsedPacket p : out) callback.onPacket(p);
                }
            }
            if (!closed) {
                callback.onState(ConnectionSnapshot.State.ERROR, "La fuente TCP cerró la conexión");
            }
        } catch (IOException ioe) {
            if (!closed) {
                callback.onState(ConnectionSnapshot.State.ERROR,
                        "No se pudo conectar a " + label + ". " + (ioe.getMessage() == null ? "" : ioe.getMessage()));
            }
        } catch (IllegalArgumentException iae) {
            if (!closed) callback.onState(ConnectionSnapshot.State.ERROR, "Dirección o puerto TCP no válido");
        } finally {
            output = null;
            closeQuietly(socket);
            socket = null;
        }
    }

    /** Saludo típico de un servidor APRS-IS: línea de comentario con el nombre del servidor. */
    static boolean looksLikeAprsIs(String greeting) {
        String g = greeting.trim();
        if (!g.startsWith("#")) return false;
        String lower = g.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("aprsc") || lower.contains("javaprssrvr") || lower.contains("aprs server")
                || lower.contains("logresp") || lower.contains("verified");
    }

    /**
     * Login de solo lectura en un servidor APRS-IS. Con {@code pass -1} el servidor acepta la
     * conexión pero no deja transmitir, que es justo lo que quiere la app: por internet solo
     * escucha, y todo lo que transmite sale por radio desde el tracker.
     */
    private boolean sendLogin() {
        OutputStream out = output;
        if (out == null) return false;
        String key = "tcp:" + AppPrefs.getTcpHost(context) + ":" + AppPrefs.getTcpPort(context);
        String call = AppPrefs.getOwnCallsign(context, key);
        // Sin indicativo propio todavía, el servidor admite igualmente una conexión de escucha.
        if (call == null || call.trim().isEmpty()) call = "N0CALL";
        String line = "user " + call.trim().toUpperCase(java.util.Locale.ROOT)
                + " pass -1 vers APRS-Navigator " + es.aprsnavigator.app.BuildConfig.VERSION_NAME + "\r\n";
        try {
            out.write(line.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public void close() {
        closed = true;
        output = null;
        closeQuietly(socket);
    }

    private static void closeQuietly(Socket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
                // nada
            }
        }
    }
}
