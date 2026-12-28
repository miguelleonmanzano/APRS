package es.aprsnavigator.app.service;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothStatusCodes;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import es.aprsnavigator.app.aprs.AprsStreamDecoder;
import es.aprsnavigator.app.aprs.ChirptennaEventParser;
import es.aprsnavigator.app.aprs.NmeaGpsParser;
import es.aprsnavigator.app.aprs.OwnCallsign;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.model.ParsedPacket;
import es.aprsnavigator.app.model.TrackerGpsStatus;

/**
 * Transporte Bluetooth Low Energy. Prioriza el servicio BLE-KISS
 * (00000001-ba2a-46c9-ae49-01b0961f68bb, RX 00000003-…), que entrega las tramas
 * APRS como KISS/AX.25, y lo usa si existe. En ese caso también se suscribe, solo
 * en lectura, al canal NUS de eventos del firmware Chirptenna: sus avisos JSON
 * «evt=rx» permiten recibir paquetes que el conversor AX.25 del tracker descarta
 * (por ejemplo, rutas con SSID mayor que 15).
 *
 * Si el dispositivo no ofrece BLE-KISS, usa Nordic UART (NUS), HM-10 o cualquier
 * característica notificable genérica. Solo se escribe en el canal NUS de control del
 * Chirptenna para pedir su estado (indicativo propio) y para enviar las consultas de
 * posición ?APRSP como tramas «raw» que el tracker transmite por RF con ruta WIDE1-1
 * (la app nunca usa TCP-IP ni internet; los iGate pueden repetirlas si quieren).
 */
public class BleTransport implements Transport {
    private static final String TAG = "AprsBle";
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final UUID NUS_SERVICE = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID NUS_TX_NOTIFY = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID NUS_RX_WRITE = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID HM10_SERVICE = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb");
    private static final UUID HM10_NOTIFY = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb");
    // BLE-KISS (github.com/hessu/aprs-specs): 0001 servicio, 0002 app -> TNC, 0003 TNC -> app.
    private static final UUID KISS_SERVICE = UUID.fromString("00000001-ba2a-46c9-ae49-01b0961f68bb");
    private static final UUID KISS_TX_WRITE = UUID.fromString("00000002-ba2a-46c9-ae49-01b0961f68bb");
    private static final UUID KISS_RX_NOTIFY = UUID.fromString("00000003-ba2a-46c9-ae49-01b0961f68bb");
    // Identidad del equipo: textos del perfil Device Information (el nombre GAP no es legible
    // por GATT en Android; para eso se usa el nombre que anuncia el dispositivo).
    private static final UUID DIS_MODEL_NUMBER = UUID.fromString("00002a24-0000-1000-8000-00805f9b34fb");
    private static final UUID DIS_SERIAL_NUMBER = UUID.fromString("00002a25-0000-1000-8000-00805f9b34fb");
    private static final UUID DIS_FIRMWARE = UUID.fromString("00002a26-0000-1000-8000-00805f9b34fb");
    private static final UUID DIS_HARDWARE = UUID.fromString("00002a27-0000-1000-8000-00805f9b34fb");
    private static final UUID DIS_SOFTWARE = UUID.fromString("00002a28-0000-1000-8000-00805f9b34fb");
    private static final UUID DIS_MANUFACTURER = UUID.fromString("00002a29-0000-1000-8000-00805f9b34fb");
    private static final int STAGE_NONE = 0;
    private static final int STAGE_PRIMARY = 1;
    private static final int STAGE_AUX = 2;
    /** Cada cuánto se pide el estado al firmware con canal NUS (incluye el GPS del tracker). */
    private static final long STATUS_POLL_MS = 10_000L;
    /** Espaciado mínimo entre peticiones de estado (evita duplicados). */
    private static final long STATUS_REQUEST_MIN_INTERVAL_MS = 8_000L;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean closed;
    private volatile BluetoothGatt gatt;
    private volatile Callback callback;
    /**
     * Identificador de la conexión en curso. Los avisos de GATT llegan en hilos del sistema y
     * pueden aparecer después de cerrar o de reconectar: los que no traigan la sesión vigente
     * se descartan en vez de tocar el estado de la conexión nueva.
     */
    private volatile int session;
    private volatile BluetoothGattCharacteristic primaryNotify;
    private volatile BluetoothGattCharacteristic auxNotify;
    private volatile BluetoothGattCharacteristic auxWriteCharacteristic;
    /** Canal de escritura de texto (UART) para los equipos que no ofrecen BLE-KISS. */
    private volatile BluetoothGattCharacteristic textWriteCharacteristic;
    /** Canal KISS de escritura (app -> tracker) del servicio BLE-KISS: transmite por radio las tramas que se le escriben. */
    private volatile BluetoothGattCharacteristic kissWriteCharacteristic;
    private volatile AprsStreamDecoder decoder;
    private volatile NmeaGpsParser nmeaParser;
    private static final int PREFERRED_MTU = 247;
    private static final long MTU_TIMEOUT_MS = 2000L;
    /** Tamaño máximo de carga útil por escritura, según el MTU negociado (3 bytes de cabecera). */
    private volatile int writeChunk = 20;
    private volatile boolean servicesRequested;
    /** La línea «status» en curso ya se ha procesado. */
    private boolean auxStatusHandled;
    private volatile ByteArrayOutputStream auxLineBuffer;
    private volatile boolean connectedEmitted;
    private volatile int awaitingStage = STAGE_NONE;
    /** Intentos de conexión ya realizados: el primer connectGatt falla a menudo con el código 133. */
    private int connectAttempts;
    private volatile BluetoothDevice device;
    /** Número máximo de intentos antes de dar la conexión por fallida. */
    private static final int MAX_CONNECT_ATTEMPTS = 3;
    /** Indicativo propio del tracker, aprendido de su estado, sus tramas, su nombre o su GATT. */
    private volatile String ownCallsign = "";
    /** De donde sale el indicativo propio actual (vease AppPrefs.CALL_FROM_*). */
    private volatile String ownCallsignSource = "";
    /** Direccion y nombre del equipo conectado, clave para recordar su indicativo. */
    private volatile String deviceAddress = "";
    private volatile String deviceName = "";
    /** ultima lectura de identidad entregada, para no procesarla dos veces. */
    private UUID lastReadUuid;
    private long lastReadAt;
    /** Caracteristicas de identidad pendientes de leer (el GATT admite una lectura cada vez). */
    private final List<BluetoothGattCharacteristic> identityQueue = new ArrayList<>();
    private int nextMessageId = 0;
    private long lastStatusRequestAt;

    /** Sondeo periódico del estado del tracker mientras hay conexión con canal NUS. */
    private final Runnable statusPoll = new Runnable() {
        @Override
        public void run() {
            if (closed || auxWriteCharacteristic == null || !connectedEmitted) return;
            requestOwnCallsign();
            main.postDelayed(this, STATUS_POLL_MS);
        }
    };

    private final Runnable descriptorTimeout = () -> {
        if (closed || awaitingStage == STAGE_NONE) return;
        awaitingStage = STAGE_NONE;
        Log.w(TAG, "Tiempo agotado esperando la confirmación del CCCD");
        fail("El dispositivo BLE no confirmó la suscripción a notificaciones");
    };

    public BleTransport(Context context) {
        this.context = context.getApplicationContext();
    }

    @Override
    public void start(Callback callback) {
        this.session++;
        this.closed = false;
        this.connectAttempts = 0;
        this.writeChunk = 20;
        this.callback = callback;
        // Las sentencias NMEA que el firmware reenvía intercaladas con KISS alimentan el GPS
        // del tracker (nº de satélites); no se guardan como nodo ni suenan.
        this.nmeaParser = new NmeaGpsParser();
        this.decoder = new AprsStreamDecoder(this::handleNmeaLine);
        this.auxLineBuffer = new ByteArrayOutputStream(256);
        this.connectedEmitted = false;
        this.awaitingStage = STAGE_NONE;
        this.primaryNotify = null;
        this.auxNotify = null;
        this.auxWriteCharacteristic = null;
        this.textWriteCharacteristic = null;
        this.kissWriteCharacteristic = null;
        this.identityQueue.clear();
        this.deviceAddress = AppPrefs.getBleMac(context);
        this.deviceName = AppPrefs.getBleName(context);
        // Para transmitir hay que estar seguros: un valor solo deducido no se usa como origen
        // de las tramas ?APRSP (podria ser el indicativo de una estacion vecina).
        String stored = AppPrefs.getOwnCallsign(context, deviceAddress);
        String storedFrom = AppPrefs.getOwnCallsignSource(context, deviceAddress);
        this.ownCallsign = AppPrefs.CALL_FROM_DEDUCTED.equals(storedFrom) ? "" : stored;
        this.ownCallsignSource = AppPrefs.CALL_FROM_DEDUCTED.equals(storedFrom) ? "" : storedFrom;
        this.nextMessageId = 0;
        this.lastStatusRequestAt = 0;
        main.removeCallbacksAndMessages(null);

        String mac = deviceAddress;
        if (mac.isEmpty()) {
            callback.onState(ConnectionSnapshot.State.ERROR, "Selecciona un dispositivo Bluetooth LE");
            return;
        }
        try {
            BluetoothManager manager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null) {
                callback.onState(ConnectionSnapshot.State.ERROR, "Este teléfono no tiene Bluetooth LE");
                return;
            }
            if (!adapter.isEnabled()) {
                callback.onState(ConnectionSnapshot.State.ERROR, "Activa el Bluetooth del teléfono");
                return;
            }
            this.device = adapter.getRemoteDevice(mac);
            callback.onState(ConnectionSnapshot.State.CONNECTING, "Conectando Bluetooth LE…");
            connectAttempts = 1;
            gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) {
                callback.onState(ConnectionSnapshot.State.ERROR, "No se pudo iniciar la conexión Bluetooth LE");
            }
        } catch (SecurityException se) {
            callback.onState(ConnectionSnapshot.State.ERROR, "Permiso de Bluetooth denegado");
        } catch (IllegalArgumentException iae) {
            callback.onState(ConnectionSnapshot.State.ERROR, "Dirección Bluetooth LE no válida");
        }
    }

    /** Cierra el GATT actual y vuelve a conectar tras una pausa corta. */
    @SuppressLint("MissingPermission")
    private void retryConnect() {
        final int gen = session;
        closeGatt();
        main.postDelayed(() -> {
            if (closed || gen != session || device == null) return;
            servicesRequested = false;
            connectAttempts++;
            try {
                gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
                if (gatt == null) fail("No se pudo iniciar la conexión Bluetooth LE");
            } catch (SecurityException e) {
                fail("Permiso de Bluetooth denegado");
            }
        }, 700L);
    }

    /** Descubre los servicios una sola vez, tras negociar el MTU o agotar la espera. */
    private synchronized void discoverServicesOnce(BluetoothGatt g) {
        if (closed || servicesRequested) return;
        servicesRequested = true;
        try {
            g.discoverServices();
        } catch (SecurityException e) {
            fail("Permiso de Bluetooth denegado");
        }
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int newState) {
            if (closed || g != gatt) return;
            if (newState == BluetoothProfile.STATE_DISCONNECTED
                    && status != BluetoothGatt.GATT_SUCCESS && !connectedEmitted
                    && connectAttempts < MAX_CONNECT_ATTEMPTS) {
                // Error típico al primer intento con equipos no emparejados (código 133):
                // hay que cerrar el GATT y volver a conectar en vez de darlo por perdido.
                Log.w(TAG, "conexión BLE fallida (código " + status + "), reintento "
                        + (connectAttempts + 1) + " de " + MAX_CONNECT_ATTEMPTS);
                retryConnect();
                return;
            }
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                if (callback != null) callback.onState(ConnectionSnapshot.State.CONNECTING, "Descubriendo servicios BLE…");
                // Con el MTU por defecto (23) cada aviso lleva solo 20 bytes y las respuestas
                // largas del tracker (estado con GPS) llegan cortadas. Se negocia uno mayor
                // antes de descubrir los servicios.
                servicesRequested = false;
                try {
                    if (g.requestMtu(PREFERRED_MTU)) {
                        main.postDelayed(() -> discoverServicesOnce(g), MTU_TIMEOUT_MS);
                    } else {
                        discoverServicesOnce(g);
                    }
                } catch (SecurityException e) {
                    fail("Permiso de Bluetooth denegado");
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (!closed) fail("La conexión Bluetooth LE se ha cerrado");
            }
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            Log.d(TAG, "MTU=" + mtu + " status=" + status);
            if (status == BluetoothGatt.GATT_SUCCESS && mtu > 23) {
                writeChunk = mtu - 3;
            }
            discoverServicesOnce(g);
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (closed) return;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail("No se pudieron descubrir los servicios BLE (código " + status + ")");
                return;
            }
            BluetoothGattCharacteristic rx = findNotifyCharacteristic(g);
            if (rx == null) {
                fail("El dispositivo BLE no tiene una característica de notificación");
                return;
            }
            primaryNotify = rx;
            connectedEmitted = false;
            // En Chirptenna (y otros equipos con BLE-KISS + NUS) el NUS es un canal de
            // eventos en solo lectura; se activa además del KISS para no perder tramas.
            auxNotify = KISS_RX_NOTIFY.equals(rx.getUuid()) ? findCharacteristic(g, NUS_TX_NOTIFY) : null;
            // El canal NUS de escritura (app -> tracker) solo se usa para la consulta de
            // posición ?APRSP mientras la pantalla «Rastreo» está activa.
            auxWriteCharacteristic = auxNotify != null ? findCharacteristic(g, NUS_RX_WRITE) : null;
            kissWriteCharacteristic = KISS_RX_NOTIFY.equals(rx.getUuid()) ? findCharacteristic(g, KISS_TX_WRITE) : null;
            // Equipos con UART de texto (LoRa APRS Tracker, HM-10): su canal de escritura
            // permite entregarles tramas TNC2 para que las transmitan por radio.
            textWriteCharacteristic = KISS_RX_NOTIFY.equals(rx.getUuid()) ? null : findTextWrite(g, rx);
            collectIdentityCharacteristics(g);
            try {
                if (!beginNotification(g, rx, STAGE_PRIMARY)) {
                    fail("No se pudo activar la suscripción BLE-KISS");
                }
            } catch (SecurityException e) {
                fail("Permiso de Bluetooth denegado");
            }
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int status) {
            if (closed) return;
            if (descriptor == null || !CCCD.equals(descriptor.getUuid())) return;
            Log.d(TAG, "onDescriptorWrite stage=" + awaitingStage + " status=" + status);
            if (awaitingStage == STAGE_NONE) return;
            if (status != BluetoothGatt.GATT_SUCCESS) {
                main.removeCallbacks(descriptorTimeout);
                awaitingStage = STAGE_NONE;
                fail("El tracker rechazó la suscripción BLE (código " + status + ")");
                return;
            }
            try {
                if (awaitingStage == STAGE_PRIMARY && auxNotify != null) {
                    main.removeCallbacks(descriptorTimeout);
                    if (!beginNotification(g, auxNotify, STAGE_AUX)) {
                        auxNotify = null;
                        awaitingStage = STAGE_NONE;
                        emitConnectedOnce(primaryNotify);
                    }
                } else {
                    main.removeCallbacks(descriptorTimeout);
                    awaitingStage = STAGE_NONE;
                    emitConnectedOnce(primaryNotify);
                }
            } catch (SecurityException e) {
                fail("Permiso de Bluetooth denegado");
            }
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic) {
            if (closed || primaryNotify == null) return;
            //noinspection deprecation
            byte[] value = characteristic.getValue();
            processNotification(characteristic, value);
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic characteristic, byte[] value) {
            if (closed || primaryNotify == null) return;
            processNotification(characteristic, value);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic characteristic, int status) {
            // En Android 13+ este rellamada llega desde la variante con bytes; se ignora si
            // la version moderna ya ha entregado el valor.
            if (closed || characteristic == null || lastReadUuid != null && lastReadAt > System.currentTimeMillis() - 1500L
                    && lastReadUuid.equals(characteristic.getUuid())) return;
            //noinspection deprecation
            handleIdentityValue(characteristic.getUuid(), characteristic.getValue());
        }

        @Override
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic characteristic, byte[] value, int status) {
            if (closed || characteristic == null) return;
            handleIdentityValue(characteristic.getUuid(), value);
        }
    };

    /**
     * Activa notificaciones en una característica y programa el tiempo máximo de espera.
     * Devuelve false si no hay descriptor CCCD o si el sistema rechaza la escritura.
     */
    @SuppressLint("MissingPermission")
    private boolean beginNotification(BluetoothGatt g, BluetoothGattCharacteristic ch, int stage) {
        boolean localOk = g.setCharacteristicNotification(ch, true);
        BluetoothGattDescriptor descriptor = ch.getDescriptor(CCCD);
        Log.d(TAG, "activar notificaciones " + ch.getUuid() + " local=" + localOk + " cccd=" + (descriptor != null));
        if (descriptor == null) return false;
        // Hay equipos cuya característica solo admite indicaciones (con confirmación) en vez de
        // notificaciones: si se les pide el valor equivocado, se conectan pero no envían nada.
        boolean notifies = (ch.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0;
        byte[] enable = notifies
                ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                : BluetoothGattDescriptor.ENABLE_INDICATION_VALUE;
        int result;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            result = g.writeDescriptor(descriptor, enable);
        } else {
            //noinspection deprecation
            descriptor.setValue(enable);
            //noinspection deprecation
            result = g.writeDescriptor(descriptor) ? BluetoothStatusCodes.SUCCESS : -1;
        }
        Log.d(TAG, "writeDescriptor CCCD -> " + result);
        if (result != BluetoothStatusCodes.SUCCESS) return false;
        awaitingStage = stage;
        main.removeCallbacks(descriptorTimeout);
        main.postDelayed(descriptorTimeout, 5000L);
        return true;
    }

    private void emitConnectedOnce(BluetoothGattCharacteristic rx) {
        if (connectedEmitted || closed || rx == null) return;
        connectedEmitted = true;
        String name = AppPrefs.getBleName(context);
        String mac = AppPrefs.getBleMac(context);
        boolean bleKiss = KISS_RX_NOTIFY.equals(rx.getUuid());
        String suffix;
        if (bleKiss) {
            suffix = auxNotify != null ? " · BLE-KISS + eventos" : " · BLE-KISS";
        } else {
            suffix = " · UART";
        }
        if (callback != null) {
            callback.onState(ConnectionSnapshot.State.CONNECTED,
                    (name == null || name.isEmpty() ? "BLE UART" : name) + " · " + mac + suffix);
        }
        // 1) El nombre que anuncia el equipo suele llevar el indicativo (o el nombre del preset).
        String fromName = OwnCallsign.fromText(name);
        if (fromName != null) setOwnCallsign(fromName, AppPrefs.CALL_FROM_NAME);
        // 2) El evento «status» del firmware es la fuente autoritativa cuando hay canal NUS
        //    (indicativo propio y estado del GPS del tracker). Se repite periódicamente.
        requestOwnCallsign();
        main.removeCallbacks(statusPoll);
        if (auxWriteCharacteristic != null) main.postDelayed(statusPoll, STATUS_POLL_MS);
        // 3) Si no hay canal de comandos, quedan las cadenas de identidad del GATT.
        readNextIdentityCharacteristic();
    }

    private void processNotification(BluetoothGattCharacteristic characteristic, byte[] value) {
        if (characteristic != null) {
            Log.d(TAG, "datos BLE de " + characteristic.getUuid() + ": " + (value == null ? 0 : value.length) + " bytes");
        }
        Callback cb = callback;
        BluetoothGattCharacteristic primary = primaryNotify;
        AprsStreamDecoder dec = decoder;
        if (value == null || value.length == 0 || cb == null || characteristic == null) return;
        UUID uuid = characteristic.getUuid();
        if (primary != null && dec != null && primary.getUuid().equals(uuid)) {
            // La lista es local: las notificaciones llegan en hilos del sistema y una lista
            // compartida mezclaría los paquetes de dos avisos simultáneos.
            List<ParsedPacket> packets = new ArrayList<>(4);
            long now = System.currentTimeMillis();
            synchronized (this) {
                dec.feed(value, value.length, now, packets);
                // En un canal UART cada notificación es un mensaje completo: hay equipos que no
                // terminan la trama con CR/LF y, sin este cierre, se concatenaría con la siguiente.
                if (!KISS_RX_NOTIFY.equals(uuid)) dec.flushPendingLine(now, packets);
            }
            Log.d(TAG, "notificación BLE-KISS/UART: " + value.length + " bytes, modo="
                    + dec.getMode() + ", paquetes=" + packets.size());
            for (ParsedPacket p : packets) cb.onPacket(p);
        } else if (auxNotify != null && auxNotify.getUuid().equals(uuid)) {
            feedAuxEvents(value);
        }
    }

    private void handleNmeaLine(String line, long now) {
        NmeaGpsParser parser = nmeaParser;
        if (parser == null) return;
        TrackerGpsStatus status = parser.feed(line, now);
        if (status != null && callback != null) {
            Log.d(TAG, "NMEA tracker: fix=" + status.fix + " sats=" + status.sats);
            callback.onTrackerGps(status);
        }
    }

    /** Acumula el canal NUS de eventos (líneas JSON) y extrae los avisos «evt=rx». */
    private synchronized void feedAuxEvents(byte[] value) {
        if (auxLineBuffer == null) return;
        // Cada evento empieza en un aviso nuevo: si quedaba una línea sin terminar (el
        // firmware la cortó), se cierra aquí para que no se trague el evento siguiente.
        if (auxLineBuffer.size() > 0 && new String(value, StandardCharsets.UTF_8).startsWith("{\"evt\":")) {
            flushAuxLine();
        }
        for (byte raw : value) {
            if (raw == '\n') {
                flushAuxLine();
            } else if (raw != '\r') {
                if (auxLineBuffer.size() > 16384) auxLineBuffer.reset();
                auxLineBuffer.write(raw);
            }
        }
        // El estado se aprovecha en cuanto está entero el bloque GPS, llegue o no el resto.
        if (!auxStatusHandled && auxLineBuffer.size() > 0) {
            String status = ChirptennaEventParser.repairStatus(
                    new String(auxLineBuffer.toByteArray(), StandardCharsets.UTF_8));
            if (status != null) {
                auxStatusHandled = true;
                handleAuxEvent(status);
            }
        }
    }

    private void flushAuxLine() {
        if (auxLineBuffer.size() > 0 && !auxStatusHandled) {
            handleAuxEvent(new String(auxLineBuffer.toByteArray(), StandardCharsets.UTF_8).trim());
        }
        auxLineBuffer.reset();
        auxStatusHandled = false;
    }

    private void handleAuxEvent(String line) {
        if (line.isEmpty() || line.charAt(0) != '{' || callback == null) return;
        String evt = ChirptennaEventParser.eventName(line);
        if ("status".equals(evt)) {
            try {
                String call = new JSONObject(line).optString("call", "").trim().toUpperCase(Locale.ROOT);
                if (!call.isEmpty()) setOwnCallsign(call, AppPrefs.CALL_FROM_STATUS);
            } catch (Exception ignored) {
                // respuesta de estado ilegible
            }
            TrackerGpsStatus gps = ChirptennaEventParser.parseStatusGps(line);
            if (gps != null) {
                Log.d(TAG, "estado NUS: gps present=" + gps.present + " fix=" + gps.fix + " sats=" + gps.sats);
                callback.onTrackerGps(gps);
            }
            return;
        }
        if ("rx".equals(evt) || "tx".equals(evt)) {
            ParsedPacket parsed = "rx".equals(evt)
                    ? ChirptennaEventParser.parseRxEvent(line, System.currentTimeMillis())
                    : ChirptennaEventParser.parseTxEvent(line, System.currentTimeMillis());
            if (parsed != null) {
                // Solo las tramas que el tracker origina delatan su indicativo propio: las
                // repeticiones de digipeater («kind=digi» o ruta con '*') llevan el de otra estación.
                if ("tx".equals(evt) && ChirptennaEventParser.isOwnTransmission(parsed)) {
                    setOwnCallsign(parsed.source.trim().toUpperCase(Locale.ROOT), AppPrefs.CALL_FROM_TX);
                }
                StringBuilder detail = new StringBuilder();
                detail.append(parsed.source).append(" tipo=").append(parsed.type);
                if (!parsed.trackerTxKind.isEmpty()) detail.append(" kind=").append(parsed.trackerTxKind);
                if (!parsed.messageText.isEmpty()) detail.append(" msg=").append(parsed.messageText);
                detail.append(" posición=").append(parsed.hasPosition);
                Log.d(TAG, "evento NUS " + evt + ": " + detail);
                callback.onPacket(parsed);
            } else {
                Log.d(TAG, "evento NUS " + evt + ": no APRS");
            }
        } else if (!evt.isEmpty()) {
            String extra = "";
            String logMsg = null;
            if ("log".equals(evt)) {
                // Avisos del firmware: «Acuse (ack) de EA5HIR-10 {1}», «Sin acuse de ...», etc.
                try {
                    logMsg = new JSONObject(line).optString("msg", "");
                } catch (Exception ignored) {
                    logMsg = "";
                }
                extra = ": " + logMsg;
            }
            Log.d(TAG, "evento NUS " + evt + extra + " (" + line.length() + " bytes)");
            if (logMsg != null && !logMsg.isEmpty()) callback.onFirmwareLog(logMsg);
        }
    }

    /**
     * Reune las caracteristicas de identidad legibles (textos del perfil Device Information,
     * tambien si un fabricante los replica dentro de su propio servicio) y vuelca el mapa de
     * servicios al registro: con equipos de otros fabricantes es lo que permite ver donde
     * publican su indicativo. El nombre GAP no se incluye: Android no lo deja leer por GATT.
     */
    private void collectIdentityCharacteristics(BluetoothGatt g) {
        identityQueue.clear();
        List<BluetoothGattService> services = g.getServices();
        if (services == null) return;
        StringBuilder dump = new StringBuilder();
        for (BluetoothGattService service : services) {
            UUID suuid = service.getUuid();
            dump.append(suuid).append("[");
            for (BluetoothGattCharacteristic ch : service.getCharacteristics()) {
                int props = ch.getProperties();
                boolean readable = (props & BluetoothGattCharacteristic.PROPERTY_READ) != 0;
                dump.append(ch.getUuid()).append(readable ? "r" : "-").append(",");
                if (!readable || !isIdentityCharacteristic(ch.getUuid())) continue;
                boolean known = false;
                for (BluetoothGattCharacteristic q : identityQueue) {
                    if (q.getUuid().equals(ch.getUuid())) {
                        known = true;
                        break;
                    }
                }
                if (!known) identityQueue.add(ch);
            }
            dump.append("] ");
        }
        Log.d(TAG, "servicios BLE: " + dump);
    }

    /** true si la caracteristica puede contener una cadena con el indicativo del equipo. */
    private boolean isIdentityCharacteristic(UUID charUuid) {
        return DIS_MODEL_NUMBER.equals(charUuid) || DIS_SERIAL_NUMBER.equals(charUuid)
                || DIS_FIRMWARE.equals(charUuid) || DIS_HARDWARE.equals(charUuid)
                || DIS_SOFTWARE.equals(charUuid) || DIS_MANUFACTURER.equals(charUuid);
    }

    @SuppressLint("MissingPermission")
    private void readNextIdentityCharacteristic() {
        BluetoothGatt g = gatt;
        if (closed || g == null) return;
        while (!identityQueue.isEmpty()) {
            BluetoothGattCharacteristic ch = identityQueue.remove(0);
            boolean ok;
            try {
                ok = g.readCharacteristic(ch);
            } catch (Exception e) {
                ok = false;
            }
            if (ok) return;
            Log.d(TAG, "lectura GATT no iniciada " + ch.getUuid());
        }
    }

    private void handleIdentityValue(UUID uuid, byte[] value) {
        lastReadUuid = uuid;
        lastReadAt = System.currentTimeMillis();
        if (value == null || value.length == 0) {
            readNextIdentityCharacteristic();
            return;
        }
        String text = new String(value, StandardCharsets.UTF_8).replace('\0', ' ').trim();
        if (text.isEmpty()) {
            readNextIdentityCharacteristic();
            return;
        }
        String found = OwnCallsign.fromText(text);
        Log.d(TAG, "lectura GATT " + uuid + " = \"" + text + "\"" + (found == null ? "" : " -> " + found));
        if (found != null) setOwnCallsign(found, AppPrefs.CALL_FROM_GATT);
        readNextIdentityCharacteristic();
    }

    /**
     * Fija el indicativo propio respetando la jerarquia de fuentes: el estado del firmware y sus
     * propias transmisiones mandan sobre el nombre GATT, y este sobre el nombre anunciado.
     */
    private void setOwnCallsign(String call, String source) {
        if (call == null || call.isEmpty()) return;
        String clean = call.trim().toUpperCase(Locale.ROOT);
        int rank = rank(source);
        if (!ownCallsign.isEmpty() && rank < rank(ownCallsignSource) && !clean.equals(ownCallsign)) return;
        boolean changed = !clean.equals(ownCallsign);
        ownCallsign = clean;
        ownCallsignSource = source;
        if (changed) {
            AppPrefs.setOwnCallsign(context, deviceAddress, clean, source);
            Log.d(TAG, "indicativo propio " + clean + " (" + source + ") para " + deviceAddress);
            if (callback != null) callback.onOwnCallsign(clean, source);
        }
    }

    /**
     * Indicativo puesto por el usuario (confirmación de una deducción o corrección a mano): se
     * acepta sin discutir y pasa a ser el origen de las tramas que transmita la app.
     */
    @Override
    public void applyOwnCallsign(String callsign, String source) {
        if (callsign == null) return;
        String clean = callsign.trim().toUpperCase(Locale.ROOT);
        if (clean.isEmpty()) return;
        boolean changed = !clean.equals(ownCallsign);
        ownCallsign = clean;
        ownCallsignSource = source == null || source.isEmpty() ? AppPrefs.CALL_FROM_MANUAL : source;
        if (changed && callback != null) callback.onOwnCallsign(clean, ownCallsignSource);
    }

    private static int rank(String source) {
        if (AppPrefs.CALL_FROM_MANUAL.equals(source)) return 6;
        if (AppPrefs.CALL_FROM_STATUS.equals(source)) return 5;
        if (AppPrefs.CALL_FROM_TX.equals(source)) return 4;
        if (AppPrefs.CALL_FROM_GATT.equals(source)) return 3;
        if (AppPrefs.CALL_FROM_NAME.equals(source)) return 2;
        return 1;
    }

    /** Pide al firmware su estado: indicativo propio y estado del GPS. */
    private void requestOwnCallsign() {
        if (auxWriteCharacteristic == null) return;
        long now = System.currentTimeMillis();
        if (now - lastStatusRequestAt < STATUS_REQUEST_MIN_INTERVAL_MS) return;
        lastStatusRequestAt = now;
        try {
            JSONObject cmd = new JSONObject();
            cmd.put("cmd", "status");
            boolean ok = writeNus(cmd);
            Log.d(TAG, "estado del tracker solicitado por NUS: " + (ok ? "ok" : "error"));
        } catch (Exception e) {
            Log.w(TAG, "No se pudo pedir el estado del tracker", e);
        }
    }

    private boolean writeNus(JSONObject cmd) {
        return writeBytes(auxWriteCharacteristic, (cmd.toString() + "\n").getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Escribe el payload troceándolo según el MTU negociado. Con el MTU por defecto solo caben
     * 20 bytes por escritura, así que una trama larga hay que partirla o se pierde.
     */
    private boolean writeBytes(BluetoothGattCharacteristic writeChar, byte[] payload) {
        if (payload == null) return false;
        int chunk = Math.max(20, writeChunk);
        if (payload.length <= chunk) return writeChunkBytes(writeChar, payload);
        boolean ok = true;
        for (int offset = 0; offset < payload.length && ok; offset += chunk) {
            int size = Math.min(chunk, payload.length - offset);
            byte[] part = new byte[size];
            System.arraycopy(payload, offset, part, 0, size);
            ok = writeChunkBytes(writeChar, part);
        }
        return ok;
    }

    @SuppressLint("MissingPermission")
    private boolean writeChunkBytes(BluetoothGattCharacteristic writeChar, byte[] payload) {
        BluetoothGatt g = gatt;
        if (closed || g == null || writeChar == null) return false;
        try {
            int result;
            // Si el canal solo admite escritura sin respuesta, se usa ese tipo.
            int props = writeChar.getProperties();
            int writeType = (props & BluetoothGattCharacteristic.PROPERTY_WRITE) == 0
                    && (props & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                    ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result = g.writeCharacteristic(writeChar, payload, writeType);
            } else {
                //noinspection deprecation
                writeChar.setWriteType(writeType);
                //noinspection deprecation
                writeChar.setValue(payload);
                //noinspection deprecation
                result = g.writeCharacteristic(writeChar) ? BluetoothStatusCodes.SUCCESS : -1;
            }
            return result == BluetoothStatusCodes.SUCCESS;
        } catch (Exception e) {
            Log.w(TAG, "No se pudo escribir en el canal BLE", e);
            return false;
        }
    }

    /**
     * Envía una consulta de posición como trama APRS «raw» a través del tracker
     * (Chirptenna: {"cmd":"raw","tnc2":"..."}), que la transmite por RF con ruta
     * WIDE1-1. La app y el tracker nunca usan TCP-IP ni internet para la consulta;
     * si un iGate que la oye decide repetirla por APRS-IS/TCP-IP, es cosa suya.
     */
    @Override
    public boolean sendMessage(String to, String text) {
        if (!canSendRaw()) return false;
        if (ownCallsign.isEmpty() && auxWriteCharacteristic == null) {
            Log.w(TAG, "consulta APRS RF: aún no se conoce el indicativo propio, no se transmite");
            return false;
        }
        if (ownCallsign.isEmpty()) {
            // Aún no conocemos el indicativo propio (primer uso): pedirlo y usar el comando
            // «msg» del firmware, que también transmite por RF con la ruta configurada
            // (WIDE1-1). El evento «evt=tx» de esa transmisión nos enseñará el indicativo.
            requestOwnCallsign();
            try {
                JSONObject cmd = new JSONObject();
                cmd.put("cmd", "msg");
                cmd.put("to", to);
                cmd.put("text", text);
                boolean ok = writeNus(cmd);
                Log.d(TAG, "consulta APRS RF -> " + to + " [" + text + "]: cmd msg del tracker ("
                        + (ok ? "escrita en NUS" : "error") + ")");
                return ok;
            } catch (Exception e) {
                Log.w(TAG, "No se pudo enviar la consulta APRS por NUS", e);
                return false;
            }
        }
        try {
            nextMessageId++;
            if (nextMessageId > 999) nextMessageId = 1;
            String dest = to == null ? "" : to.trim().toUpperCase(Locale.ROOT);
            String addressee = String.format(Locale.ROOT, "%-9s", dest);
            // La consulta sale siempre por RF desde el tracker; la app nunca usa TCP-IP ni
            // internet. Sin RFONLY/NOGATE: si un iGate quiere repetirla por APRS-IS, es libre.
            String tnc2 = ownCallsign + ">APZCHT,WIDE1-1::" + addressee + ":" + text + "{" + nextMessageId;
            boolean ok = transmitTnc2(tnc2);
            Log.d(TAG, "consulta APRS RF -> " + dest + " [" + text + "]: " + tnc2
                    + " (" + (ok ? "escrita en NUS" : "error") + ")");
            return ok;
        } catch (Exception e) {
            Log.w(TAG, "No se pudo enviar la consulta APRS por NUS", e);
            return false;
        }
    }

    /** true si el equipo puede transmitir tramas por radio (NUS de Chirptenna, BLE-KISS o UART). */
    @Override
    public boolean canSendRaw() {
        return !closed && gatt != null && connectedEmitted
                && (auxWriteCharacteristic != null || kissWriteCharacteristic != null
                    || textWriteCharacteristic != null);
    }

    @Override
    public boolean supportsChat() {
        return !closed && gatt != null && connectedEmitted && auxWriteCharacteristic != null
                && primaryNotify != null && primaryNotify.getUuid().equals(KISS_RX_NOTIFY);
    }

    /**
     * Orden «msg» del firmware Chirptenna: transmite por RF, repite hasta el acuse y acusa
     * por su cuenta los mensajes que recibe (la app no debe acusarlos también).
     */
    @Override
    public boolean sendChat(String to, String text) {
        if (!supportsChat()) return false;
        try {
            JSONObject cmd = new JSONObject();
            cmd.put("cmd", "msg");
            cmd.put("to", to);
            cmd.put("text", text);
            boolean ok = writeNus(cmd);
            Log.d(TAG, "mensaje -> " + to + (ok ? " (escrito en NUS)" : " (error)"));
            return ok;
        } catch (Exception e) {
            Log.w(TAG, "No se pudo enviar el mensaje por NUS", e);
            return false;
        }
    }

    @Override
    public void requestStatus() {
        requestOwnCallsign();
    }

    @Override
    public boolean sendRawFrame(String tnc2) {
        if (closed || tnc2 == null || tnc2.isEmpty()) return false;
        boolean ok = transmitTnc2(tnc2);
        Log.d(TAG, "trama RF -> " + tnc2 + (ok ? " (escrita)" : " (error)"));
        return ok;
    }

    /**
     * Transmite una trama TNC2 por radio a través del tracker: como «raw» por el canal NUS de
     * Chirptenna o, si el equipo solo tiene BLE-KISS (LoRa APRS Tracker), como trama AX.25/KISS
     * escrita en su canal de transmisión.
     */
    private boolean transmitTnc2(String tnc2) {
        try {
            if (auxWriteCharacteristic != null) {
                JSONObject cmd = new JSONObject();
                cmd.put("cmd", "raw");
                cmd.put("tnc2", tnc2);
                return writeNus(cmd);
            }
            if (kissWriteCharacteristic != null) {
                byte[] kiss = es.aprsnavigator.app.aprs.Ax25Kiss.encodeTnc2(tnc2);
                return kiss != null && writeBytes(kissWriteCharacteristic, kiss);
            }
            if (textWriteCharacteristic != null) {
                // Equipos con UART de texto (LoRa APRS Tracker y similares): se les entrega la
                // línea TNC2 tal cual, terminada en salto de línea.
                return writeBytes(textWriteCharacteristic,
                        (tnc2 + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
            }
        } catch (Exception e) {
            Log.w(TAG, "No se pudo transmitir la trama", e);
        }
        return false;
    }

    private BluetoothGattCharacteristic findNotifyCharacteristic(BluetoothGatt g) {
        List<BluetoothGattService> services = g.getServices();
        if (services == null) return null;
        BluetoothGattCharacteristic preferred = null;
        BluetoothGattCharacteristic fallback = null;
        for (BluetoothGattService service : services) {
            for (BluetoothGattCharacteristic ch : service.getCharacteristics()) {
                UUID uuid = ch.getUuid();
                int props = ch.getProperties();
                boolean notifies = (props & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0
                        || (props & BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0;
                if (!notifies) continue;
                // Prioridad máxima: flujo APRS binario KISS (Chirptenna, PocketPacket...).
                if (KISS_RX_NOTIFY.equals(uuid)) return ch;
                if (NUS_TX_NOTIFY.equals(uuid) || HM10_NOTIFY.equals(uuid)) {
                    // Nordic UART / HM-10: en Chirptenna el NUS es el canal de configuración;
                    // solo se usa como flujo APRS si el equipo no ofrece BLE-KISS.
                    if (preferred == null) preferred = ch;
                } else if (fallback == null && !isStandardProfile(service.getUuid())) {
                    // Último recurso: una característica propietaria. Se descartan los perfiles
                    // estándar (nivel de batería, hora, etc.), que no llevan tramas APRS.
                    fallback = ch;
                }
            }
        }
        return preferred != null ? preferred : fallback;
    }

    /**
     * true si el UUID pertenece al rango de perfiles estándar de Bluetooth SIG
     * (0000xxxx-0000-1000-8000-00805f9b34fb), salvo el HM-10, que sí lleva un UART.
     */
    private static boolean isStandardProfile(UUID uuid) {
        if (uuid == null) return false;
        if (HM10_SERVICE.equals(uuid)) return false;
        return uuid.getLeastSignificantBits() == 0x800000805f9b34fbL
                && (uuid.getMostSignificantBits() & 0xFFFF00000000FFFFL) == 0x0000000000001000L;
    }

    /**
     * Canal de escritura de texto que acompaña al flujo UART: el RX de Nordic UART, la propia
     * característica del HM-10 (que es de lectura y escritura) o, si no, cualquier característica
     * escribible del mismo servicio.
     */
    private BluetoothGattCharacteristic findTextWrite(BluetoothGatt g, BluetoothGattCharacteristic rx) {
        BluetoothGattCharacteristic nus = findCharacteristic(g, NUS_RX_WRITE);
        if (nus != null) return nus;
        if (isWritable(rx)) return rx;
        List<BluetoothGattService> services = g.getServices();
        if (services == null) return null;
        for (BluetoothGattService service : services) {
            if (!service.getCharacteristics().contains(rx)) continue;
            for (BluetoothGattCharacteristic ch : service.getCharacteristics()) {
                if (isWritable(ch)) return ch;
            }
        }
        return null;
    }

    private static boolean isWritable(BluetoothGattCharacteristic ch) {
        if (ch == null) return false;
        int props = ch.getProperties();
        return (props & BluetoothGattCharacteristic.PROPERTY_WRITE) != 0
                || (props & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0;
    }

    private BluetoothGattCharacteristic findCharacteristic(BluetoothGatt g, UUID uuid) {
        List<BluetoothGattService> services = g.getServices();
        if (services == null) return null;
        for (BluetoothGattService service : services) {
            for (BluetoothGattCharacteristic ch : service.getCharacteristics()) {
                if (uuid.equals(ch.getUuid())) return ch;
            }
        }
        return null;
    }

    private void fail(String message) {
        Log.w(TAG, "fallo BLE: " + message);
        awaitingStage = STAGE_NONE;
        main.removeCallbacks(statusPoll);
        main.removeCallbacks(descriptorTimeout);
        if (callback != null) callback.onState(ConnectionSnapshot.State.ERROR, message);
        closeGatt();
    }

    @SuppressLint("MissingPermission")
    private void closeGatt() {
        BluetoothGatt g = gatt;
        gatt = null;
        if (g != null) {
            try {
                g.disconnect();
            } catch (Exception ignored) {
                // nada
            }
            try {
                g.close();
            } catch (Exception ignored) {
                // nada
            }
        }
    }

    @Override
    public void close() {
        closed = true;
        session++;
        awaitingStage = STAGE_NONE;
        main.removeCallbacks(statusPoll);
        main.removeCallbacksAndMessages(null);
        closeGatt();
        // Se sueltan las referencias de la sesión bajo el mismo cerrojo que usa la recepción,
        // para que una notificación tardía no siga alimentando el decodificador ya cerrado.
        synchronized (this) {
            decoder = null;
            nmeaParser = null;
            auxLineBuffer = null;
            primaryNotify = null;
            auxNotify = null;
            auxWriteCharacteristic = null;
            textWriteCharacteristic = null;
            kissWriteCharacteristic = null;
            connectedEmitted = false;
            callback = null;
            device = null;
        }
    }
}
