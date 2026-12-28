package es.aprsnavigator.app.service;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import es.aprsnavigator.app.aprs.AprsParser;
import es.aprsnavigator.app.aprs.AprsSoundRules;
import es.aprsnavigator.app.aprs.MessageFrame;
import es.aprsnavigator.app.aprs.MessageRules;
import es.aprsnavigator.app.aprs.OwnStationInference;
import es.aprsnavigator.app.data.AppPrefs;
import es.aprsnavigator.app.data.MessageRepository;
import es.aprsnavigator.app.data.NodeRepository;
import es.aprsnavigator.app.model.AprsNode;
import es.aprsnavigator.app.model.ChatMessage;
import es.aprsnavigator.app.model.ConnectionSnapshot;
import es.aprsnavigator.app.model.ParsedPacket;
import es.aprsnavigator.app.model.TrackerGpsStatus;

/**
 * Controlador único de la conexión APRS. Vive en la clase Application, de modo que
 * la interfaz y el servicio en primer plano comparten el mismo estado.
 */
public class ConnectionController {
    public interface Listener {
        void onConnectionChanged(ConnectionSnapshot snapshot);

        void onLog(String line);
    }

    private static final long RECONNECT_DELAY_MS = 3000L;
    private static final int MAX_LOG_LINES = 40;
    /** Ventana para no avisar dos veces del mismo ACK (evento «evt=rx» y aviso «evt=log»). */
    private static final long ACK_DEDUP_MS = 6000L;
    /** Margen antes de deducir «nuestro nodo»: da tiempo al equipo a responder por la via formal. */
    private static final long DEDUCE_DELAY_MS = 5 * 60_000L;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final Context context;
    private final NodeRepository repository;
    private final BeepPlayer beepPlayer;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ArrayDeque<String> logLines = new ArrayDeque<>();
    /** Consultas ?APRSP enviadas y pendientes de respuesta: indicativo -> instante de envío. */
    private final Map<String, Long> pendingPositionQueries = new HashMap<>();
    /** Último ACK visto como trama «evt=rx» por indicativo, para deduplicar con el aviso del firmware. */
    private final Map<String, Long> ackRxSeenAt = new HashMap<>();
    /** Último «Acuse (ack) de …» visto en «evt=log» por indicativo. */
    private final Map<String, Long> ackLogSeenAt = new HashMap<>();
    /** Última recepción que sonó, para no repetir el tono con un eco de otro digipeater. */
    private String lastRxSoundSource = "";
    private boolean lastRxSoundHasPosition;
    private double lastRxSoundLat;
    private double lastRxSoundLon;
    private long lastRxSoundAt;
    /** true si el equipo conectado ya informa de sus transmisiones (evento «tx» del NUS). */
    private boolean txEventsSeen;
    /** Indicativo propio del tracker (nuestro nodo) y de dónde lo ha sacado la app. */
    private String ownCallsign = "";
    private String ownCallsignSource = "";
    /** Clave del equipo conectado (dirección Bluetooth o destino) para recordar su indicativo. */
    private String deviceKey = "";
    /** Candidato a «esta estación somos nosotros» cuando el equipo no lo dice explícitamente. */
    private final OwnStationInference ownGuess = new OwnStationInference();
    /** Búsqueda automática de trackers BLE al abrir la app (solo la inicia la interfaz). */
    private BleScanner autoScanner;
    private boolean autoScanning;
    /** Conexión automática al abrir la app: trackers conocidos que quedan por probar. */
    private final List<String> autoQueue = new ArrayList<>();
    private boolean autoAttempt;
    private int autoFailures;
    private String autoFirst = "";
    private String autoFirstName = "";
    private String autoFailure;
    /** Lista de items capturados durante el último escaneo automático. */
    private final List<BleScanner.Item> autoScanItems = new ArrayList<>();

    /** Devuelve la lista de items BLE descubiertos en el último escaneo (puede estar vacía). */
    public List<BleScanner.Item> getDiscoveredItems() {
        return new ArrayList<>(autoScanItems);
    }

    private volatile ConnectionSnapshot snapshot = new ConnectionSnapshot();
    private Transport transport;
    private Runnable reconnectRunnable;
    private int generation;
    private boolean desired;

    private final MessageRepository messages;

    public ConnectionController(Context context, NodeRepository repository, MessageRepository messages,
                                BeepPlayer beepPlayer) {
        this.context = context.getApplicationContext();
        this.repository = repository;
        this.messages = messages;
        this.beepPlayer = beepPlayer;
        String type = AppPrefs.getSourceType(this.context);
        snapshot.sourceType = type;
        snapshot.sourceLabel = AppPrefs.sourceLabel(type);
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public ConnectionSnapshot getSnapshot() {
        return new ConnectionSnapshot(snapshot);
    }

    public boolean isDesired() {
        return desired;
    }

    /**
     * Nuestro nodo: indicativo propio averiguado para el equipo conectado o recordado para la
     * fuente activa (estado del firmware, tramas propias, nombre Bluetooth, GATT o deducción).
     */
    public String getOwnCallsign() {
        if (!ownCallsign.isEmpty()) return ownCallsign;
        return AppPrefs.getOwnCallsign(context, deviceKeyFor(AppPrefs.getSourceType(context)));
    }

    /**
     * Indicativo propio fijado por el usuario: confirmación de uno deducido o corrección a
     * mano. Se guarda para ese equipo, se propaga al transporte conectado (para que sea el
     * origen de lo que se transmita) y se refleja al momento en la interfaz.
     */
    public void setOwnCallsignManually(String callsign) {
        String call = callsign == null ? "" : callsign.trim().toUpperCase(Locale.ROOT);
        if (call.isEmpty()) return;
        String key = deviceKey.isEmpty() ? deviceKeyFor(AppPrefs.getSourceType(context)) : deviceKey;
        deviceKey = key;
        ownCallsign = call;
        ownCallsignSource = AppPrefs.CALL_FROM_MANUAL;
        AppPrefs.setOwnCallsign(context, key, call, AppPrefs.CALL_FROM_MANUAL);
        Transport t = transport;
        if (t != null) t.applyOwnCallsign(call, AppPrefs.CALL_FROM_MANUAL);
        log("Indicativo propio: " + call + " · " + ownCallsignLabel(AppPrefs.CALL_FROM_MANUAL));
        ConnectionSnapshot s = new ConnectionSnapshot(snapshot);
        s.ownCallsign = call;
        s.ownCallsignSource = AppPrefs.CALL_FROM_MANUAL;
        s.trackerOwnPositionAt = 0L;
        seedOwnPosition(s);
        snapshot = s;
        notifyConnection();
    }

    /** De donde sale el indicativo propio que devuelve {@link #getOwnCallsign()}. */
    public String getOwnCallsignSource() {
        if (!ownCallsign.isEmpty()) return ownCallsignSource;
        String key = deviceKeyFor(AppPrefs.getSourceType(context));
        return AppPrefs.getOwnCallsignSource(context, key);
    }

    public synchronized List<String> getLogs() {
        return new ArrayList<>(logLines);
    }

    // ------------------------------------------------------------------
    // API pública (siempre desde el hilo principal)
    // ------------------------------------------------------------------

    public void connect() {
        runOnMain(() -> {
            autoAttempt = false;
            autoFailure = null;
            doConnect();
        });
    }

    public void disconnect() {
        runOnMain(this::doDisconnect);
    }

    /** El sistema reinició el servicio en primer plano: reconectar si estaba activo. */
    public void reconnectFromService() {
        runOnMain(this::doReconnectFromService);
    }

    private void runOnMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else main.post(r);
    }

    private void doConnect() {
        cancelAutoScan();
        String type = AppPrefs.getSourceType(context);
        String error = validateConfig(type);
        if (error != null) {
            setTerminalError(type, error);
            return;
        }
        desired = true;
        generation++;
        final int gen = generation;
        cancelReconnect();
        closeTransport();
        cancelPendingPositionQueries();
        AppPrefs.setShouldReconnect(context, true);

        ConnectionSnapshot s = new ConnectionSnapshot();
        s.state = ConnectionSnapshot.State.CONNECTING;
        s.sourceType = type;
        s.sourceLabel = AppPrefs.sourceLabel(type);
        s.detail = "Iniciando conexión…";
        snapshot = s;
        notifyConnection();
        log("Conectando: " + s.sourceLabel);

        try {
            AprsService.start(context);
        } catch (Exception e) {
            desired = false;
            AppPrefs.setShouldReconnect(context, false);
            setTerminalError(type, "No se pudo iniciar el servicio en segundo plano");
            return;
        }
        launchTransport(gen, type);
    }

    private void doDisconnect() {
        cancelAutoScan();
        autoAttempt = false;
        desired = false;
        generation++;
        cancelReconnect();
        closeTransport();
        cancelPendingPositionQueries();
        AppPrefs.setShouldReconnect(context, false);

        String type = AppPrefs.getSourceType(context);
        ConnectionSnapshot s = new ConnectionSnapshot();
        s.state = ConnectionSnapshot.State.DISCONNECTED;
        s.sourceType = type;
        s.sourceLabel = AppPrefs.sourceLabel(type);
        snapshot = s;
        notifyConnection();
        log("Desconectado");
        AprsService.stop(context);
    }

    private void doReconnectFromService() {
        if (desired || snapshot.isActive()) return;
        if (!AppPrefs.shouldReconnect(context) || !AppPrefs.isAutoReconnect(context)) return;
        String type = AppPrefs.getSourceType(context);
        if (validateConfig(type) != null) return;
        desired = true;
        generation++;
        final int gen = generation;
        ConnectionSnapshot s = new ConnectionSnapshot();
        s.state = ConnectionSnapshot.State.CONNECTING;
        s.sourceType = type;
        s.sourceLabel = AppPrefs.sourceLabel(type);
        s.detail = "Reconectando tras reinicio del servicio…";
        snapshot = s;
        notifyConnection();
        log("Reconectando tras reinicio del servicio");
        launchTransport(gen, type);
    }

    // ------------------------------------------------------------------
    // Búsqueda automática de trackers BLE (solo desde la interfaz al abrir la app)
    // ------------------------------------------------------------------

    /**
     * Al abrir la app o pulsar Conectar: busca el último tracker BLE usado y se conecta a él.
     * Nunca elige otro. Si no lo consigue queda un aviso para la interfaz
     * ({@link #consumeAutoConnectFailure()}), que abre el emparejamiento.
     */
    public void autoConnectTracker() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(this::autoConnectTracker);
            return;
        }
        if (autoScanning || desired || snapshot.isActive()) return;
        autoAttempt = false;
        autoQueue.clear();
        autoFirst = "";
        BluetoothManager manager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) {
            giveUpAutoConnect("Este teléfono no tiene Bluetooth LE.");
            return;
        }
        try {
            if (!adapter.isEnabled()) {
                giveUpAutoConnect("El Bluetooth del teléfono está apagado.");
                return;
            }
        } catch (SecurityException e) {
            giveUpAutoConnect("Falta el permiso de Bluetooth.");
            return;
        }
        // Solo se busca el último dispositivo al que se conectó (o el último elegido).
        final String last = AppPrefs.getBleMac(context);
        if (last.isEmpty()) {
            giveUpAutoConnect("No hay ningún tracker guardado.");
            return;
        }
        final List<String> known = java.util.Collections.singletonList(last);
        if (autoScanner == null) autoScanner = new BleScanner(context);
        autoScanning = true;
        autoScanItems.clear();
        ConnectionSnapshot s = new ConnectionSnapshot(snapshot);
        s.state = ConnectionSnapshot.State.CONNECTING;
        s.sourceType = AppPrefs.SOURCE_BLE;
        s.sourceLabel = AppPrefs.sourceLabel(AppPrefs.SOURCE_BLE);
        s.detail = "Buscando tus trackers.";
        s.lastError = "";
        resetTrackerGps(s);
        snapshot = s;
        notifyConnection();
        log("Buscando tus trackers Bluetooth LE.");
        autoScanner.start(new BleScanner.Listener() {
            @Override
            public void onScanResults(List<BleScanner.Item> items) {
                if (!autoScanning) return;
                autoScanItems.clear();
                autoScanItems.addAll(items);
                // Si aparece el último usado no hace falta esperar al final de la búsqueda.
                String savedMac = AppPrefs.getBleMac(context);
                for (BleScanner.Item item : items) {
                    if (savedMac.equalsIgnoreCase(item.address)) {
                        List<String> queue = new ArrayList<>(known);
                        cancelAutoScan();
                        startAutoQueue(queue);
                        return;
                    }
                }
            }

            @Override
            public void onScanFinished(String error) {
                if (!autoScanning) return;
                autoScanning = false;
                if (error != null && !error.isEmpty()) {
                    giveUpAutoConnect(error);
                    return;
                }
                List<String> queue = new ArrayList<>();
                for (String mac : known) {
                    for (BleScanner.Item item : autoScanItems) {
                        if (mac.equalsIgnoreCase(item.address)) {
                            queue.add(mac);
                            break;
                        }
                    }
                }
                if (queue.isEmpty()) giveUpAutoConnect("No se encuentra tu último tracker.");
                else startAutoQueue(queue);
            }
        });
    }

    /** Aviso pendiente de que no se pudo conectar al abrir; null si no hay. Se entrega una vez. */
    public String consumeAutoConnectFailure() {
        String message = autoFailure;
        autoFailure = null;
        return message;
    }

    private void startAutoQueue(List<String> queue) {
        autoQueue.clear();
        autoQueue.addAll(queue);
        autoFirst = AppPrefs.getBleMac(context);
        autoFirstName = AppPrefs.getBleName(context);
        autoAttempt = true;
        connectNextKnown();
    }

    private void connectNextKnown() {
        String mac = autoQueue.get(0);
        autoFailures = 0;
        AppPrefs.setBleDevice(context, mac, AppPrefs.getKnownBleName(context, mac));
        AppPrefs.setSourceType(context, AppPrefs.SOURCE_BLE);
        doConnect();
    }

    private void giveUpAutoConnect(String reason) {
        autoAttempt = false;
        autoQueue.clear();
        generation++;
        closeTransport();
        AppPrefs.setShouldReconnect(context, false);
        // Los intentos con otros equipos no cambian cuál es el último usado.
        if (!autoFirst.isEmpty()) {
            AppPrefs.setBleDevice(context, autoFirst, autoFirstName);
            ownCallsign = "";
            ownCallsignSource = "";
        }
        autoFailure = reason;
        failAutoDiscovery(reason);
    }

    private void cancelAutoScan() {
        autoScanning = false;
        if (autoScanner != null) autoScanner.stop();
        autoScanItems.clear();
    }

    private void failAutoDiscovery(String message) {
        cancelAutoScan();
        desired = false;
        cancelReconnect();
        String detail = message == null || message.isEmpty()
                ? "No se encontró ningún tracker Bluetooth LE disponible" : message;
        ConnectionSnapshot s = new ConnectionSnapshot(snapshot);
        s.state = ConnectionSnapshot.State.ERROR;
        s.sourceType = AppPrefs.SOURCE_BLE;
        s.sourceLabel = AppPrefs.sourceLabel(AppPrefs.SOURCE_BLE);
        s.detail = detail;
        s.lastError = detail;
        resetTrackerGps(s);
        snapshot = s;
        notifyConnection();
        log("Sin tracker: " + detail);
        Log.d("AprsBle", "auto: " + detail);
        // Si quedara un servicio en primer plano huérfano (reinicio del sistema), se detiene.
        AprsService.stop(context);
    }

    // ------------------------------------------------------------------
    // Transporte
    // ------------------------------------------------------------------

    private String validateConfig(String type) {
        switch (type) {
            case AppPrefs.SOURCE_SPP:
                return AppPrefs.getSppMac(context).isEmpty()
                        ? "Selecciona un tracker Bluetooth SPP emparejado" : null;
            case AppPrefs.SOURCE_BLE:
                return AppPrefs.getBleMac(context).isEmpty()
                        ? "Busca y selecciona un dispositivo Bluetooth LE" : null;
            case AppPrefs.SOURCE_TCP:
                if (AppPrefs.getTcpHost(context).trim().isEmpty()) {
                    return "Indica la dirección IP o nombre del digipeater/iGate";
                }
                int port = AppPrefs.getTcpPort(context);
                if (port < 1 || port > 65535) return "El puerto TCP debe estar entre 1 y 65535";
                return null;
            default:
                return "Fuente APRS no válida";
        }
    }

    private void launchTransport(final int gen, String type) {
        prepareOwnCallsign(type);
        final Transport t;
        switch (type) {
            case AppPrefs.SOURCE_BLE:
                t = new BleTransport(context);
                break;
            case AppPrefs.SOURCE_TCP:
                t = new TcpTransport(context);
                break;
            case AppPrefs.SOURCE_SPP:
            default:
                t = new SppTransport(context);
                break;
        }
        transport = t;
        t.start(new Transport.Callback() {
            @Override
            public void onState(ConnectionSnapshot.State state, String detail) {
                main.post(() -> handleState(t, gen, state, detail));
            }

            @Override
            public void onPacket(ParsedPacket packet) {
                main.post(() -> handlePacket(t, gen, packet));
            }

            @Override
            public void onFirmwareLog(String message) {
                main.post(() -> handleFirmwareLog(t, gen, message));
            }

            @Override
            public void onOwnCallsign(String callsign, String source) {
                main.post(() -> handleOwnCallsign(t, gen, callsign, source));
            }

            @Override
            public void onTrackerGps(TrackerGpsStatus gps) {
                main.post(() -> handleTrackerGps(t, gen, gps));
            }
        });
    }

    /**
     * Acepta un indicativo propio segun su jerarquia de origen: el estado del firmware manda
     * sobre las tramas transmitidas, estas sobre las cadenas del GATT y estas sobre el nombre
     * anunciado. Se guarda por equipo para poder alternar entre varios trackers.
     */
    private void handleOwnCallsign(Transport source, int gen, String callsign, String from) {
        if (source != transport || gen != generation) return;
        String call = callsign == null ? "" : callsign.trim().toUpperCase(Locale.ROOT);
        if (call.isEmpty()) return;
        String origin = from == null || from.isEmpty() ? AppPrefs.CALL_FROM_NAME : from;
        if (call.equals(ownCallsign) && origin.equals(ownCallsignSource)) return;
        if (!ownCallsign.isEmpty() && !call.equals(ownCallsign) && rank(origin) < rank(ownCallsignSource)) return;
        boolean changed = !call.equals(ownCallsign);
        ownCallsign = call;
        ownCallsignSource = origin;
        AppPrefs.setOwnCallsign(context, deviceKey, call, origin);
        if (changed) {
            Log.d("AprsBle", "nuestro nodo: " + call + " (" + ownCallsignLabel(origin) + ")");
            log("Indicativo propio: " + call + " · " + ownCallsignLabel(origin));
        }
        ConnectionSnapshot s = new ConnectionSnapshot(snapshot);
        s.ownCallsign = ownCallsign;
        s.ownCallsignSource = ownCallsignSource;
        if (changed) {
            s.trackerOwnPositionAt = 0L;
            seedOwnPosition(s);
        }
        snapshot = s;
        notifyConnection();
    }

    /** Estado GPS del tracker recibido por NUS o por las sentencias NMEA reenviadas. */
    private static final long TRACKER_POSITION_MIN_INTERVAL_MS = 15_000L;
    private long lastTrackerPositionAt;

    /** Pide al tracker su estado actual (con su posición GPS si la tiene); al pulsar Navegar. */
    public void requestTrackerStatus() {
        Transport t = transport;
        if (t != null && snapshot.state == ConnectionSnapshot.State.CONNECTED) t.requestStatus();
    }

    private void handleTrackerGps(Transport source, int gen, TrackerGpsStatus gps) {
        if (source != transport || gen != generation || gps == null) return;
        ConnectionSnapshot prev = snapshot;
        boolean changed = !prev.trackerGpsHasStatus
                || prev.trackerGpsFix != gps.fix
                || prev.trackerGpsSats != gps.sats;
        ConnectionSnapshot s = new ConnectionSnapshot(prev);
        s.trackerGpsHasStatus = true;
        s.trackerGpsStatusAt = System.currentTimeMillis();
        s.trackerGpsFix = gps.fix;
        s.trackerGpsSats = gps.sats;
        // La posición que el GPS del tracker tiene en memoria sirve aunque la estación no la haya
        // transmitido: se guarda como la de nuestro nodo (como mucho cada 15 s).
        long nowMs = System.currentTimeMillis();
        if (gps.hasPosition() && !ownCallsign.isEmpty() && repository != null
                && nowMs - lastTrackerPositionAt >= TRACKER_POSITION_MIN_INTERVAL_MS) {
            lastTrackerPositionAt = nowMs;
            s.trackerOwnPositionAt = nowMs;
            repository.recordTrackerPosition(ownCallsign, gps.lat, gps.lon, nowMs);
        }
        snapshot = s;
        // Las sentencias NMEA renuevan el estado cada segundo; solo se avisa a la interfaz
        // cuando cambia la fijación o el número de satélites.
        if (changed) notifyConnection();
    }

    private static int rank(String source) {
        if (AppPrefs.CALL_FROM_MANUAL.equals(source)) return 6;
        if (AppPrefs.CALL_FROM_STATUS.equals(source)) return 5;
        if (AppPrefs.CALL_FROM_TX.equals(source)) return 4;
        if (AppPrefs.CALL_FROM_GATT.equals(source)) return 3;
        if (AppPrefs.CALL_FROM_NAME.equals(source)) return 2;
        if (AppPrefs.CALL_FROM_DEDUCTED.equals(source)) return 1;
        return 0;
    }

    /** Texto del origen del indicativo propio, para el registro de actividad. */
    public static String ownCallsignLabel(String source) {
        if (AppPrefs.CALL_FROM_MANUAL.equals(source)) return "introducido manualmente";
        if (AppPrefs.CALL_FROM_STATUS.equals(source)) return "estado del tracker";
        if (AppPrefs.CALL_FROM_TX.equals(source)) return "sus tramas transmitidas";
        if (AppPrefs.CALL_FROM_GATT.equals(source)) return "caracteristica GATT";
        if (AppPrefs.CALL_FROM_NAME.equals(source)) return "nombre del dispositivo";
        if (AppPrefs.CALL_FROM_DEDUCTED.equals(source)) return "deduccion por balizas";
        return "ajuste de la app";
    }

    /** Clave con la que se recuerda el indicativo propio de cada fuente o equipo. */
    private String deviceKeyFor(String type) {
        switch (type) {
            case AppPrefs.SOURCE_BLE:
                return AppPrefs.getBleMac(context);
            case AppPrefs.SOURCE_SPP:
                return AppPrefs.getSppMac(context);
            case AppPrefs.SOURCE_TCP:
                return "tcp:" + AppPrefs.getTcpHost(context) + ":" + AppPrefs.getTcpPort(context);
            default:
                return "";
        }
    }

    /** Recupera el indicativo guardado para la fuente activa y limpia las deducciones. */
    private void prepareOwnCallsign(String type) {
        deviceKey = deviceKeyFor(type);
        ownCallsign = AppPrefs.getOwnCallsign(context, deviceKey);
        ownCallsignSource = ownCallsign.isEmpty() ? "" : AppPrefs.getOwnCallsignSource(context, deviceKey);
        ownGuess.reset();
        clearRxSoundBurst();
        txEventsSeen = false;
        ConnectionSnapshot s = new ConnectionSnapshot(snapshot);
        s.ownCallsign = ownCallsign;
        s.ownCallsignSource = ownCallsignSource;
        resetTrackerGps(s);
        seedOwnPosition(s);
        snapshot = s;
    }

    /**
     * Al empezar una conexión no se arrastra el estado GPS del tracker anterior. Si la base
     * local ya tiene una posición reciente de nuestro nodo (p. ej. de la sesión previa) se usa
     * como punto de partida para el indicador GPS APRS de los equipos solo BLE-KISS.
     */
    private static void resetTrackerGps(ConnectionSnapshot s) {
        s.trackerGpsHasStatus = false;
        s.trackerGpsStatusAt = 0L;
        s.trackerGpsFix = false;
        s.trackerGpsSats = -1;
        s.trackerOwnPositionAt = 0L;
    }

    private void seedOwnPosition(ConnectionSnapshot s) {
        if (ownCallsign == null || ownCallsign.isEmpty() || repository == null) return;
        AprsNode own = repository.getNode(ownCallsign);
        if (own != null && own.isPositioned() && own.lastPositionTime > 0) {
            s.trackerOwnPositionAt = Math.max(s.trackerOwnPositionAt, own.lastPositionTime);
        }
    }

    private void handleState(Transport source, int gen, ConnectionSnapshot.State state, String detail) {
        if (source != transport || gen != generation) return;
        String safeDetail = detail == null ? "" : detail;
        switch (state) {
            case CONNECTED: {
                ConnectionSnapshot s = new ConnectionSnapshot(snapshot);
                boolean wasConnected = s.state == ConnectionSnapshot.State.CONNECTED;
                s.state = ConnectionSnapshot.State.CONNECTED;
                s.detail = safeDetail;
                s.lastError = "";
                if (!wasConnected || s.connectedSince == 0) s.connectedSince = System.currentTimeMillis();
                snapshot = s;
                if (!wasConnected) armStartupBeacon();
                autoAttempt = false;
                if (AppPrefs.SOURCE_BLE.equals(s.sourceType)) {
                    AppPrefs.addKnownBleTracker(context, AppPrefs.getBleMac(context),
                            AppPrefs.getBleName(context));
                }
                log("Conectado: " + safeDetail);
                notifyConnection();
                break;
            }
            case CONNECTING: {
                if (!safeDetail.equals(snapshot.detail) || snapshot.state != ConnectionSnapshot.State.CONNECTING) {
                    ConnectionSnapshot s = new ConnectionSnapshot(snapshot);
                    s.state = ConnectionSnapshot.State.CONNECTING;
                    s.detail = safeDetail;
                    snapshot = s;
                    notifyConnection();
                }
                break;
            }
            case ERROR:
            default:
                handleTransportError(gen, safeDetail.isEmpty() ? "Error de conexión" : safeDetail);
                break;
        }
    }

    private void handleTransportError(int gen, String detail) {
        log("Error: " + detail);
        cancelPendingPositionQueries();
        Transport dead = transport;
        transport = null;
        if (dead != null) {
            try {
                dead.close();
            } catch (Exception ignored) {
                // nada
            }
        }
        ConnectionSnapshot s = new ConnectionSnapshot(snapshot);
        s.lastError = detail;
        resetTrackerGps(s);
        if (autoAttempt && desired && gen == generation) {
            // Al último usado se le da un segundo intento; a los demás, uno.
            autoFailures++;
            boolean saved = autoQueue.get(0).equalsIgnoreCase(autoFirst);
            if (!(saved && autoFailures < 2 && AppPrefs.isAutoReconnect(context))) {
                autoQueue.remove(0);
                snapshot = s;
                if (autoQueue.isEmpty()) giveUpAutoConnect("Tu último tracker no responde.");
                else connectNextKnown();
                return;
            }
        }
        if (desired && gen == generation && AppPrefs.isAutoReconnect(context)) {
            s.state = ConnectionSnapshot.State.RECONNECTING;
            s.detail = detail + " · Reintentando en 3 s";
            snapshot = s;
            notifyConnection();
            scheduleReconnect(gen);
        } else {
            desired = false;
            AppPrefs.setShouldReconnect(context, false);
            s.state = ConnectionSnapshot.State.ERROR;
            s.detail = detail;
            snapshot = s;
            notifyConnection();
            AprsService.stop(context);
        }
    }

    private void scheduleReconnect(final int gen) {
        cancelReconnect();
        reconnectRunnable = () -> {
            reconnectRunnable = null;
            if (!desired || gen != generation) return;
            String type = AppPrefs.getSourceType(context);
            String error = validateConfig(type);
            if (error != null) {
                handleTransportError(gen, error);
                return;
            }
            if (!AppPrefs.isAutoReconnect(context)) {
                handleTransportError(gen, "Reconexión automática desactivada");
                return;
            }
            ConnectionSnapshot s = new ConnectionSnapshot(snapshot);
            s.state = ConnectionSnapshot.State.RECONNECTING;
            s.sourceType = type;
            s.sourceLabel = AppPrefs.sourceLabel(type);
            s.detail = "Reintentando conexión con " + s.sourceLabel + "…";
            snapshot = s;
            notifyConnection();
            log("Reintentando conexión…");
            try {
                AprsService.start(context);
            } catch (Exception e) {
                handleTransportError(gen, "No se pudo mantener el servicio en segundo plano");
                return;
            }
            closeTransport();
            launchTransport(gen, type);
        };
        main.postDelayed(reconnectRunnable, RECONNECT_DELAY_MS);
    }

    private void cancelReconnect() {
        if (reconnectRunnable != null) {
            main.removeCallbacks(reconnectRunnable);
            reconnectRunnable = null;
        }
    }

    private void closeTransport() {
        Transport t = transport;
        transport = null;
        if (t != null) {
            try {
                t.close();
            } catch (Exception ignored) {
                // nada
            }
        }
    }

    /**
     * Envía un mensaje APRS de texto al indicativo indicado a través del transporte activo.
     * Solo lo usan las consultas de posición (?APRSP) mientras la pantalla «Rastreo» está abierta;
     * los mensajes del usuario van por {@link #sendChatMessage}.
     * Debe llamarse desde el hilo principal.
     */
    public boolean sendAprsMessage(String to, String text) {
        if (Looper.myLooper() != Looper.getMainLooper()) return false;
        Transport t = transport;
        if (t == null || snapshot.state != ConnectionSnapshot.State.CONNECTED) {
            log("Sin conexión APRS: no se pudo enviar " + text + " a " + to);
            return false;
        }
        boolean ok = t.sendMessage(to, text);
        log((ok ? "TX consulta a " : "No se pudo enviar ") + to + ": " + text);
        if (ok && AprsParser.isPositionQuery(text)) {
            String key = to.trim().toUpperCase(Locale.ROOT);
            synchronized (pendingPositionQueries) {
                // La consulta queda pendiente hasta que se repita (cada 5 min), se salga de
                // «Rastreo» o se pierda la conexión. El firmware reintenta durante minutos y la
                // respuesta puede tardar en volver por los digipeaters.
                pendingPositionQueries.put(key, System.currentTimeMillis());
            }
            if (!txEventsSeen) {
                // Sin avisos «tx» del tracker no hay tono de transmisión: el ping sale al enviar.
                ConnectionSnapshot s = new ConnectionSnapshot(snapshot);
                s.queryPingAt = System.currentTimeMillis();
                snapshot = s;
                if (beepPlayer != null && AppPrefs.isSoundEnabled(context)) beepPlayer.playTxLong();
                notifyConnection();
            }
        }
        return ok;
    }

    // ------------------------------------------------------------------
    // Mensajes de texto
    // ------------------------------------------------------------------

    /** Indicativo con el que se envían y reciben mensajes; vacío si aún no se conoce. */
    public String getMessageCallsign() {
        return getOwnCallsign().trim().toUpperCase(Locale.ROOT);
    }

    public boolean canSendMessages() {
        Transport t = transport;
        if (t == null || snapshot.state != ConnectionSnapshot.State.CONNECTED) return false;
        // Con mensajería propia del equipo, o transmitiendo la trama nosotros mismos, que es lo
        // que permite chatear también con los trackers LoRa de firmware abierto.
        return t.supportsChat() || (t.canSendRaw() && !getMessageCallsign().isEmpty());
    }

    /** Envía un mensaje escrito por el usuario. Debe llamarse desde el hilo principal. */
    public boolean sendChatMessage(String to, String text) {
        if (Looper.myLooper() != Looper.getMainLooper() || !canSendMessages()) return false;
        String peer = to == null ? "" : to.trim().toUpperCase(Locale.ROOT);
        String clean = MessageRules.sanitize(text);
        if (!MessageRules.isValidCallsign(peer) || clean.isEmpty()) return false;
        Transport t = transport;
        if (t.supportsChat()) {
            boolean ok = t.sendChat(peer, clean);
            log((ok ? "TX mensaje a " : "No se pudo enviar el mensaje a ") + peer);
            if (ok) messages.addOutgoing(peer, clean, messageOrigin());
            return ok;
        }
        return sendChatOurselves(t, peer, clean);
    }

    // ------------------------------------------------------------------
    // Mensajería propia de la app (trackers sin orden de «mensaje»)
    // ------------------------------------------------------------------

    /** Número de mensaje, de 1 a 99, que se reinicia en cada arranque. */
    private int nextChatId = (int) (System.currentTimeMillis() % 90) + 1;
    /** Reintentos de un mensaje sin acuse, como hacen los firmwares de mensajería. */
    private static final int CHAT_RETRIES = 3;
    private static final long CHAT_RETRY_MS = 45_000L;

    private boolean sendChatOurselves(Transport t, String peer, String clean) {
        String own = getMessageCallsign();
        String id = String.valueOf(nextChatId);
        String frame = MessageFrame.build(own, peer, clean, id);
        if (frame == null) return false;
        boolean ok = t.sendRawFrame(frame);
        log((ok ? "TX mensaje a " : "No se pudo enviar el mensaje a ") + peer + ": " + frame);
        if (!ok) return false;
        if (++nextChatId > 99) nextChatId = 1;
        messages.addOutgoing(peer, clean, id, messageOrigin());
        if (beepPlayer != null && AppPrefs.isSoundEnabled(context)) beepPlayer.playTxShort();
        scheduleChatRetry(generation, peer, clean, id, frame, 1);
        return true;
    }

    /**
     * Repite la trama mientras siga sin acuse. En APRS se pierden paquetes con normalidad y los
     * equipos con mensajería propia también reintentan; sin esto, un mensaje perdido se daba por
     * enviado y nunca llegaba.
     */
    private void scheduleChatRetry(int gen, String peer, String text, String id, String frame, int attempt) {
        if (attempt > CHAT_RETRIES) return;
        main.postDelayed(() -> {
            Transport t = transport;
            if (gen != generation || t == null || snapshot.state != ConnectionSnapshot.State.CONNECTED) return;
            if (!messages.isPending(peer, text, id)) return;   // ya hay acuse, rechazo o caducó
            boolean ok = t.sendRawFrame(frame);
            log((ok ? "TX mensaje (reintento " + attempt + ") a " : "Reintento fallido a ") + peer);
            scheduleChatRetry(gen, peer, text, id, frame, attempt + 1);
        }, CHAT_RETRY_MS);
    }

    /**
     * Acusa un mensaje recibido cuando el equipo no lo hace por su cuenta. Sin este acuse el
     * corresponsal ve «sin acuse» aunque su mensaje se haya leído.
     */
    private void ackIncomingIfNeeded(String from, String id) {
        Transport t = transport;
        if (t == null || t.supportsChat() || !t.canSendRaw()) return;
        if (id == null || id.isEmpty()) return;             // sin número no hay acuse que mandar
        String frame = MessageFrame.buildAck(getMessageCallsign(), from, id);
        if (frame == null) return;
        boolean ok = t.sendRawFrame(frame);
        log((ok ? "TX acuse a " : "No se pudo acusar a ") + from + " {" + id + "}");
    }

    private String messageOrigin() {
        return NodeRepository.ORIGIN_LIVE;
    }

    private void handleMessagePacket(ParsedPacket packet) {
        if (packet.type != ParsedPacket.Type.MESSAGE) return;
        String own = getMessageCallsign();
        String text = packet.messageText == null ? "" : packet.messageText.trim();
        String acked = MessageRules.ackedId(text);
        if (packet.transmittedByTracker) {
            if ("msg".equals(packet.trackerTxKind) && acked == null && !text.startsWith("?")) {
                messages.onTransmitted(packet.addressee, text,
                        MessageRules.cleanId(packet.messageId), messageOrigin());
            }
            return;
        }
        String from = packet.source == null ? "" : packet.source.trim().toUpperCase(Locale.ROOT);
        if (own.isEmpty() || !own.equalsIgnoreCase(packet.addressee) || own.equals(from)) return;
        if (acked != null) {
            messages.onResult(from, acked,
                    MessageRules.isReject(text) ? ChatMessage.REJECTED : ChatMessage.ACKED);
        } else if (!text.isEmpty() && !text.startsWith("?")) {
            receiveMessage(from, text, MessageRules.cleanId(packet.messageId));
        }
    }

    private void receiveMessage(String from, String text, String id) {
        boolean isNew = messages.addIncoming(from, text, id, messageOrigin());
        // El acuse se manda también en las repeticiones: si el remitente insiste es porque no le
        // ha llegado el anterior.
        ackIncomingIfNeeded(from, id);
        if (isNew) MessageNotifier.show(context, from, text);
    }

    /** Cancela las consultas pendientes (al salir de «Rastreo» o al perder la conexión). */
    public void cancelPendingPositionQueries() {
        synchronized (pendingPositionQueries) {
            pendingPositionQueries.clear();
        }
    }

    private void handlePacket(Transport source, int gen, ParsedPacket packet) {
        if (source != transport || gen != generation) return;
        long now = System.currentTimeMillis();
        // Algunas estaciones (iGate/digi LoRa) contestan a ?APRSP con un mensaje de texto
        // «iGate QTH: <lat> <lon>» en vez de una trama de posición. Si llega por RF, se usa
        // como posición válida del nodo.
        if (!packet.transmittedByTracker && !packet.hasPosition
                && packet.type == ParsedPacket.Type.MESSAGE) {
            double[] qth = AprsParser.parseQthPosition(packet.messageText);
            if (qth != null) {
                packet.hasPosition = true;
                packet.lat = qth[0];
                packet.lon = qth[1];
                packet.comment = "QTH: " + String.format(Locale.ROOT, "%.4f, %.4f", qth[0], qth[1]);
            }
        }
        boolean stored = repository.record(packet, now);
        handleMessagePacket(packet);
        if (packet.transmittedByTracker) txEventsSeen = true;

        // Indicativo propio: las tramas que el propio tracker transmite lo delatan.
        if (packet.transmittedByTracker && packet.source != null && !packet.source.trim().isEmpty()) {
            handleOwnCallsign(source, gen, packet.source, AppPrefs.CALL_FROM_TX);
        }
        // Con trackers Bluetooth que no publican su indicativo (ni estado, ni nombre, ni GATT)
        // se deduce por el patrón «baliza directa + eco repetido por un digipeater». Se espera a
        // DEDUCE_DELAY_MS porque la vía autoritativa puede tardar (baliza cada 15 min) y una
        // deducción prematura no debe tapar la respuesta real del equipo.
        ownGuess.feed(packet, now);
        String type = snapshot.sourceType;
        boolean bluetooth = AppPrefs.SOURCE_BLE.equals(type) || AppPrefs.SOURCE_SPP.equals(type);
        if (ownCallsign.isEmpty() && bluetooth && snapshot.connectedSince > 0
                && now - snapshot.connectedSince >= DEDUCE_DELAY_MS) {
            String guess = ownGuess.best();
            if (guess != null) handleOwnCallsign(source, gen, guess, AppPrefs.CALL_FROM_DEDUCTED);
        }
        // Cada reintento real de la consulta por radio renueva la espera de respuesta.
        if (packet.transmittedByTracker && packet.positionQueryMessage && packet.addressee != null) {
            String key = packet.addressee.trim().toUpperCase(Locale.ROOT);
            synchronized (pendingPositionQueries) {
                if (pendingPositionQueries.containsKey(key)) {
                    pendingPositionQueries.put(key, now);
                }
            }
        }

        boolean queryReply = false;
        boolean ackReceived = false;
        boolean isAckMsg = false;
        boolean ackAlreadyAnnounced = false;
        if (stored && !packet.transmittedByTracker) {
            String src = packet.source == null ? "" : packet.source.trim().toUpperCase(Locale.ROOT);
            String msgText = packet.messageText == null ? "" : packet.messageText.trim().toLowerCase(Locale.ROOT);
            boolean isMessage = packet.type == ParsedPacket.Type.MESSAGE;
            isAckMsg = isMessage && msgText.startsWith("ack");
            ackReceived = isMessage && (isAckMsg || msgText.startsWith("rej"));
            synchronized (pendingPositionQueries) {
                if (pendingPositionQueries.containsKey(src) && (packet.hasPosition || isMessage)) {
                    // Respuesta a nuestra consulta ?APRSP mientras está pendiente: el ACK/REJ
                    // del destino (acuse de recibo del mensaje ?APRSP), su posición o un mensaje
                    // de respuesta (algunas estaciones contestan con un texto, p. ej. su QTH).
                    queryReply = true;
                }
            }
            if (ackReceived) {
                synchronized (ackRxSeenAt) {
                    Long logAt = ackLogSeenAt.get(src);
                    if (logAt != null && now - logAt <= ACK_DEDUP_MS) ackAlreadyAnnounced = true;
                    ackRxSeenAt.put(src, now);
                }
            }
        }

        if (stored && !ackAlreadyAnnounced && beepPlayer != null && AppPrefs.isSoundEnabled(context)) {
            playPacketSound(packet, queryReply, now);
        }

        ConnectionSnapshot s = new ConnectionSnapshot(snapshot);
        s.packetCount += 1;
        // Ping: el tono largo agudo y la etiqueta PING salen en el mismo instante.
        if (stored && AprsSoundRules.forPacket(packet, false) == AprsSoundRules.Sound.TX_QUERY_LONG) {
            s.queryPingAt = now;
        }
        if (queryReply && packet.source != null) {
            s.queryReplyFrom = packet.source.trim().toUpperCase(Locale.ROOT);
            s.queryReplyAt = now;
            s.queryReplyRssi = packet.rssiDbm;
            s.queryReplySnr = packet.snrDb;
        }
        // Baliza (o posición) de nuestro propio indicativo: señal de vida del GPS del tracker
        // en equipos que no publican estado por NUS (BLE-KISS, SPP...).
        String own = ownCallsign == null ? "" : ownCallsign.trim();
        if (packet.hasPosition && !own.isEmpty() && packet.source != null
                && own.equalsIgnoreCase(packet.source.trim())) {
            s.trackerOwnPositionAt = now;
        }
        snapshot = s;
        if (stored) {
            // Si el aviso «Acuse (ack)…» del firmware ya sonó y se registró, solo falta el RX.
            if (!ackAlreadyAnnounced) {
                if (ackReceived) {
                    log((isAckMsg ? "ACK recibido de " : "REJ recibido de ") + packet.source);
                } else if (queryReply) {
                    log("Respuesta a la consulta de " + packet.source);
                }
            }
            String raw = packet.rawLine == null ? "" : packet.rawLine;
            if (raw.length() > 150) raw = raw.substring(0, 150) + "…";
            log("RX " + raw);
        }
        notifyConnection();
    }

    /**
     * Respaldo para los ACK: el firmware avisa por «evt=log» («Acuse (ack) de X {id}»)
     * aunque la trama del ACK no llegue como «evt=rx» (a veces se pierde en BLE).
     * Si la consulta al destino está pendiente, suena el tono grave largo; si no, el corto.
     */
    private void handleFirmwareLog(Transport source, int gen, String message) {
        if (source != transport || gen != generation) return;
        // Respaldos por si la trama no llega: mensaje recibido y envío sin acuse.
        String[] incoming = MessageRules.incomingFromLog(message);
        if (incoming != null && !incoming[1].startsWith("?")) receiveMessage(incoming[0], incoming[1], "");
        String[] lost = MessageRules.noAckFromLog(message);
        if (lost != null) messages.onResult(lost[0], lost[1], ChatMessage.NO_ACK);
        AprsSoundRules.FirmwareAck ack = AprsSoundRules.parseFirmwareAck(message);
        if (ack == null) return;
        messages.onResult(ack.callsign, MessageRules.idFromLog(message),
                ack.kind == AprsSoundRules.AckKind.ACK ? ChatMessage.ACKED : ChatMessage.REJECTED);
        long now = System.currentTimeMillis();
        synchronized (ackRxSeenAt) {
            Long rxAt = ackRxSeenAt.get(ack.callsign);
            if (rxAt != null && now - rxAt <= ACK_DEDUP_MS) return; // ya avisado por la trama evt=rx
            Long logAt = ackLogSeenAt.get(ack.callsign);
            if (logAt != null && now - logAt <= ACK_DEDUP_MS) return; // aviso repetido del firmware
            ackLogSeenAt.put(ack.callsign, now);
            ackRxSeenAt.remove(ack.callsign);
        }
        boolean queryReply;
        synchronized (pendingPositionQueries) {
            queryReply = pendingPositionQueries.containsKey(ack.callsign);
        }
        if (queryReply) {
            ConnectionSnapshot s = new ConnectionSnapshot(snapshot);
            s.queryReplyFrom = ack.callsign.trim().toUpperCase(Locale.ROOT);
            s.queryReplyAt = now;
            s.queryReplyRssi = Double.NaN;
            s.queryReplySnr = Double.NaN;
            snapshot = s;
        }
        if (beepPlayer != null && AppPrefs.isSoundEnabled(context)) {
            if (queryReply) beepPlayer.playRxLong();
            else beepPlayer.playRxShort();
        }
        log((ack.kind == AprsSoundRules.AckKind.ACK ? "ACK recibido de " : "REJ recibido de ") + ack.callsign);
        notifyConnection();
    }

    /**
     * Sonidos:
     *  - tx baliza periódica (beacon): ping agudo corto.
     *  - tx solicitud de posición (?APRSP): ping agudo largo.
     *  - rx trama cualquiera (otras estaciones, digis, tramas propias repetidas…): tono grave corto.
     *  - rx respuesta del destino a nuestra consulta ?APRSP mientras está pendiente
     *    (ACK/REJ, posición o mensaje de respuesta): tono grave largo.
     * Otras transmisiones del tracker (ack, digi, telem, msg normal) no suenan.
     */
    private void playPacketSound(ParsedPacket packet, boolean queryReply, long now) {
        String type = snapshot.sourceType;
        if (!txEventsSeen
                && (AppPrefs.SOURCE_BLE.equals(type) || AppPrefs.SOURCE_SPP.equals(type))
                && AprsSoundRules.isOwnDirectBeacon(packet, ownCallsign)) {
            beepPlayer.playTxShort();
            return;
        }
        AprsSoundRules.Sound sound = AprsSoundRules.forPacket(packet, queryReply);
        if (sound == AprsSoundRules.Sound.NONE) return;
        if (!packet.transmittedByTracker) {
            // Un eco de la misma baliza repetida por otro digipeater (o una copia truncada)
            // casi simultáneo no debe hacer sonar dos veces el mismo tono.
            if (AprsSoundRules.isBurstDuplicate(lastRxSoundSource, lastRxSoundHasPosition,
                    lastRxSoundLat, lastRxSoundLon, lastRxSoundAt, packet, now)) {
                return;
            }
            lastRxSoundSource = packet.source == null ? "" : packet.source.trim();
            lastRxSoundHasPosition = packet.hasPosition;
            lastRxSoundLat = packet.lat;
            lastRxSoundLon = packet.lon;
            lastRxSoundAt = now;
        }
        switch (sound) {
            case TX_BEACON_SHORT:
                beepPlayer.playTxShort();
                break;
            case TX_QUERY_LONG:
                beepPlayer.playTxLong();
                break;
            case RX_LONG:
                beepPlayer.playRxLong();
                break;
            case RX_SHORT:
                beepPlayer.playRxShort();
                break;
            default:
                break;
        }
    }

    private void clearRxSoundBurst() {
        lastRxSoundSource = "";
        lastRxSoundHasPosition = false;
        lastRxSoundLat = 0.0;
        lastRxSoundLon = 0.0;
        lastRxSoundAt = 0L;
    }

    private void setTerminalError(String type, String detail) {
        desired = false;
        AppPrefs.setShouldReconnect(context, false);
        ConnectionSnapshot s = new ConnectionSnapshot();
        s.state = ConnectionSnapshot.State.ERROR;
        s.sourceType = type;
        s.sourceLabel = AppPrefs.sourceLabel(type);
        s.detail = detail;
        s.lastError = detail;
        snapshot = s;
        notifyConnection();
        log("Error: " + detail);
    }

    // ------------------------------------------------------------------
    // Notificaciones a la interfaz / registro
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // Baliza de posición al iniciar o cambiar de dispositivo
    // ------------------------------------------------------------------

    private static final long STARTUP_BEACON_FIRST_MS = 4000L;
    private static final long STARTUP_BEACON_RETRY_MS = 5000L;
    private static final long STARTUP_BEACON_GIVE_UP_MS = 3 * 60 * 1000L;
    /** Una posición propia más vieja que esto no se emite como «actual». */
    private static final long STARTUP_POSITION_MAX_AGE_MS = 5 * 60 * 1000L;
    private boolean startupBeaconPending;
    private long startupBeaconDeadline;

    /** Cada conexión nueva (al abrir la app o cambiar de tracker) transmite una baliza en cuanto hay posición. */
    private void armStartupBeacon() {
        startupBeaconPending = true;
        startupBeaconDeadline = System.currentTimeMillis() + STARTUP_BEACON_GIVE_UP_MS;
        final int gen = generation;
        main.postDelayed(() -> startupBeaconTick(gen), STARTUP_BEACON_FIRST_MS);
    }

    private void startupBeaconTick(int gen) {
        if (!startupBeaconPending || gen != generation
                || snapshot.state != ConnectionSnapshot.State.CONNECTED) {
            return;
        }
        if (trySendStartupBeacon()) {
            startupBeaconPending = false;
            return;
        }
        if (System.currentTimeMillis() >= startupBeaconDeadline) {
            startupBeaconPending = false;
            log("Sin posición: no se envió la baliza de inicio");
            return;
        }
        main.postDelayed(() -> startupBeaconTick(gen), STARTUP_BEACON_RETRY_MS);
    }

    private boolean trySendStartupBeacon() {
        return sendBeacon("baliza de inicio") == BeaconResult.SENT;
    }

    /** Resultado de intentar transmitir una baliza, para poder explicárselo al usuario. */
    public enum BeaconResult {
        /** Transmitida por radio. */
        SENT,
        /** No hay tracker conectado o la fuente es solo de recepción. */
        NO_TRANSPORT,
        /** Todavía no se conoce el indicativo propio, o solo está deducido y sin confirmar. */
        NO_CALLSIGN,
        /** Ni el tracker ni el teléfono tienen una posición reciente. */
        NO_POSITION,
        /** El equipo rechazó la trama. */
        FAILED
    }

    /** Baliza pedida por el usuario con el botón «TX baliza». */
    public BeaconResult sendBeaconNow() {
        return sendBeacon("baliza");
    }

    /**
     * Transmite una baliza de posición con nuestro indicativo. Usa la última posición del
     * tracker y, si no la hay, la del teléfono. Un indicativo solo deducido no se usa: podría
     * ser el de una estación vecina, así que hay que confirmarlo antes en Configuración.
     */
    private BeaconResult sendBeacon(String what) {
        Transport t = transport;
        if (t == null || snapshot.state != ConnectionSnapshot.State.CONNECTED || !t.canSendRaw()) {
            return BeaconResult.NO_TRANSPORT;
        }
        String own = ownCallsign == null ? "" : ownCallsign.trim().toUpperCase(Locale.ROOT);
        if (own.isEmpty() || AppPrefs.CALL_FROM_DEDUCTED.equals(ownCallsignSource)) {
            return BeaconResult.NO_CALLSIGN;
        }
        double lat;
        double lon;
        String table = "";
        String code = "";
        long now = System.currentTimeMillis();
        AprsNode node = repository == null ? null : repository.getNode(own);
        if (node != null && node.isPositioned() && node.lastPositionTime > 0
                && now - node.lastPositionTime <= STARTUP_POSITION_MAX_AGE_MS) {
            lat = node.lat;
            lon = node.lon;
            table = node.symbolTable;
            code = node.symbolCode;
        } else {
            Location phone = freshPhoneLocation(now);
            if (phone == null) return BeaconResult.NO_POSITION;
            lat = phone.getLatitude();
            lon = phone.getLongitude();
        }
        String frame = es.aprsnavigator.app.aprs.BeaconFrame.build(own, lat, lon, table, code, "APRS Navigator");
        boolean ok = t.sendRawFrame(frame);
        log((ok ? "TX " + what + ": " : "No se pudo enviar la " + what + ": ") + frame);
        if (ok && beepPlayer != null && AppPrefs.isSoundEnabled(context)) beepPlayer.playTxShort();
        return ok ? BeaconResult.SENT : BeaconResult.FAILED;
    }

    /** Última posición del GPS del teléfono si es reciente y hay permiso; si no, null. */
    private Location freshPhoneLocation(long now) {
        if (androidx.core.content.ContextCompat.checkSelfPermission(context,
                Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        try {
            LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return null;
            Location best = null;
            for (String provider : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                Location l = lm.getLastKnownLocation(provider);
                if (l != null && now - l.getTime() <= 2 * 60 * 1000L
                        && (best == null || l.getTime() > best.getTime())) {
                    best = l;
                }
            }
            return best;
        } catch (SecurityException | IllegalArgumentException e) {
            return null;
        }
    }

    private void notifyConnection() {
        ConnectionSnapshot copy = new ConnectionSnapshot(snapshot);
        for (Listener l : listeners) l.onConnectionChanged(copy);
    }

    private synchronized void log(String message) {
        String line = LocalTime.now().format(TIME_FORMAT) + "  " + message;
        logLines.addLast(line);
        while (logLines.size() > MAX_LOG_LINES) logLines.removeFirst();
        for (Listener l : listeners) l.onLog(line);
    }
}
