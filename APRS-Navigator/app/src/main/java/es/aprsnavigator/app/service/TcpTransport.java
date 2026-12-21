package es.aprsnavigator.app.service;

import android.content.Context;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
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
            callback.onState(ConnectionSnapshot.State.CONNECTED, label);

            InputStream in = s.getInputStream();
            byte[] buffer = new byte[1024];
            AprsStreamDecoder decoder = new AprsStreamDecoder();
            List<ParsedPacket> out = new ArrayList<>();
            while (!closed) {
                int n = in.read(buffer);
                if (n < 0) break;
                if (n > 0) {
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
            closeQuietly(socket);
            socket = null;
        }
    }

    @Override
    public void close() {
        closed = true;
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
