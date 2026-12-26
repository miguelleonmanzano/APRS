package es.aprsnavigator.app.service;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import es.aprsnavigator.app.aprs.AprsStreamDecoder;
import es.aprsnavigator.app.aprs.NmeaGpsParser;
import es.aprsnavigator.app.aprs.OwnCallsign;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.model.ParsedPacket;
import es.aprsnavigator.app.model.TrackerGpsStatus;

/** Transporte Bluetooth Classic SPP (RFCOMM), habitual en trackers LoRa APRS. */
public class SppTransport implements Transport {
    private static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private final Context context;
    private volatile boolean closed;
    private volatile BluetoothSocket socket;
    private volatile OutputStream output;
    /** true si el flujo del equipo resultó ser KISS; determina cómo se le transmite. */
    private volatile boolean kissMode;

    public SppTransport(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public void start(Callback callback) {
        Thread thread = new Thread(() -> run(callback), "aprs-spp");
        thread.setDaemon(true);
        thread.start();
    }

    private void run(Callback callback) {
        String mac = AppPrefs.getSppMac(context);
        String savedName = AppPrefs.getSppName(context);
        if (mac.isEmpty()) {
            callback.onState(ConnectionSnapshot.State.ERROR, "Selecciona un dispositivo Bluetooth SPP");
            return;
        }
        try {
            BluetoothManager manager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null) {
                callback.onState(ConnectionSnapshot.State.ERROR, "Este teléfono no tiene Bluetooth");
                return;
            }
            if (!adapter.isEnabled()) {
                callback.onState(ConnectionSnapshot.State.ERROR, "Activa el Bluetooth del teléfono");
                return;
            }
            BluetoothDevice device = adapter.getRemoteDevice(mac);
            String name = savedName;
            if (name == null || name.isEmpty()) {
                try {
                    name = device.getName();
                } catch (SecurityException ignored) {
                    name = null;
                }
            }
            final String deviceLabel = (name == null || name.isEmpty() ? "Tracker" : name) + " · " + mac;
            try {
                adapter.cancelDiscovery();
            } catch (SecurityException ignored) {
                // sin permiso para cancelar descubrimiento; no es crítico
            }

            BluetoothSocket s;
            try {
                s = device.createRfcommSocketToServiceRecord(SPP_UUID);
                s.connect();
            } catch (IOException first) {
                try {
                    s = device.createInsecureRfcommSocketToServiceRecord(SPP_UUID);
                    s.connect();
                } catch (IOException second) {
                    callback.onState(ConnectionSnapshot.State.ERROR,
                            "No se pudo conectar con " + deviceLabel + ". Comprueba que el tracker está encendido y emparejado.");
                    return;
                }
            }
            if (closed) {
                closeQuietly(s);
                return;
            }
            socket = s;
            try {
                output = s.getOutputStream();
            } catch (IOException ignored) {
                output = null;                 // equipo de solo lectura
            }
            callback.onState(ConnectionSnapshot.State.CONNECTED, deviceLabel);
            // Muchos trackers SPP llevan su indicativo en el nombre emparejado (p. ej. «EA5XXX-7»).
            String fromName = OwnCallsign.fromText(name);
            if (fromName != null) callback.onOwnCallsign(fromName, AppPrefs.CALL_FROM_NAME);

            InputStream in = s.getInputStream();
            byte[] buffer = new byte[1024];
            // Los trackers SPP pueden reenviar NMEA intercalado con KISS o texto APRS.
            NmeaGpsParser nmeaParser = new NmeaGpsParser();
            AprsStreamDecoder decoder = new AprsStreamDecoder((line, now) -> {
                TrackerGpsStatus status = nmeaParser.feed(line, now);
                if (status != null) callback.onTrackerGps(status);
            });
            List<ParsedPacket> out = new ArrayList<>();
            while (!closed) {
                int n = in.read(buffer);
                if (n < 0) break;
                if (n > 0) {
                    out.clear();
                    decoder.feed(buffer, n, System.currentTimeMillis(), out);
                    kissMode = decoder.getMode() == AprsStreamDecoder.Mode.KISS;
                    for (ParsedPacket p : out) callback.onPacket(p);
                }
            }
            if (!closed) {
                callback.onState(ConnectionSnapshot.State.ERROR, "El tracker cerró la conexión Bluetooth");
            }
        } catch (SecurityException se) {
            if (!closed) callback.onState(ConnectionSnapshot.State.ERROR, "Permiso de Bluetooth denegado");
        } catch (IOException ioe) {
            if (!closed) callback.onState(ConnectionSnapshot.State.ERROR, "Conexión SPP perdida: " + ioe.getMessage());
        } catch (IllegalArgumentException iae) {
            if (!closed) callback.onState(ConnectionSnapshot.State.ERROR, "Dirección Bluetooth no válida");
        } finally {
            output = null;
            closeQuietly(socket);
            socket = null;
        }
    }

    /**
     * Transmite una trama TNC2 por radio a través del tracker. Los trackers LoRa con puerto
     * serie aceptan la línea de texto tal cual; los que esperan KISS reciben la trama AX.25
     * envuelta, así que se envían ambas formas no es posible: se usa la que el equipo entiende
     * según cómo esté llegando su flujo de datos.
     */
    @Override
    public boolean sendRawFrame(String tnc2) {
        OutputStream out = output;
        if (closed || out == null || tnc2 == null || tnc2.isEmpty()) return false;
        try {
            byte[] payload = kissMode
                    ? es.aprsnavigator.app.aprs.Ax25Kiss.encodeTnc2(tnc2)
                    : (tnc2 + "\r\n").getBytes(StandardCharsets.ISO_8859_1);
            if (payload == null) return false;
            out.write(payload);
            out.flush();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    @Override
    public boolean canSendRaw() {
        return !closed && output != null;
    }

    @Override
    public void close() {
        closed = true;
        output = null;
        closeQuietly(socket);
    }

    private static void closeQuietly(BluetoothSocket s) {
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
                // nada
            }
        }
    }
}
