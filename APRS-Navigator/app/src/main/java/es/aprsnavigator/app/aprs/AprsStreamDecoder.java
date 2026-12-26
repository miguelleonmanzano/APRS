package es.aprsnavigator.app.aprs;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import es.aprsnavigator.app.model.ParsedPacket;

/**
 * Decodificador de flujo para un tracker APRS. Detecta automáticamente:
 *  - texto APRS TNC2 terminado en salto de línea,
 *  - sentencias NMEA ($GPRMC/$GPGGA...),
 *  - tramas KISS/AX.25 (delimitadores 0xC0).
 *
 * El flujo puede alternar tramas KISS y líneas NMEA/texto en cualquier momento: algunos
 * firmware (LoRa_APRS_Tracker con {@code bluetooth.sendNMEA}) envían las sentencias NMEA
 * crudas entre las tramas KISS por la misma característica. Si se proporciona un
 * {@link NmeaListener}, las líneas NMEA se le entregan a él (no se crea un paquete
 * {@code NMEAGPS} ni suena nada); sin listener se mantiene el comportamiento clásico de
 * TCP, donde las sentencias NMEA se convierten en paquetes de posición.
 */
public class AprsStreamDecoder {
    public enum Mode { UNKNOWN, TEXT, KISS }

    /** Receptor de líneas NMEA crudas ($...). */
    public interface NmeaListener {
        void onNmea(String line, long now);
    }

    private static final int MAX_TEXT_LINE = 1024;
    private static final int MAX_KISS_FRAME = 2048;
    private static final int FEND = 0xC0;
    private static final int FESC = 0xDB;
    private static final int TFEND = 0xDC;
    private static final int TFESC = 0xDD;

    private final NmeaListener nmeaListener;
    private Mode mode = Mode.UNKNOWN;
    private final ByteArrayOutputStream textBuffer = new ByteArrayOutputStream(256);
    private final ByteArrayOutputStream kissBuffer = new ByteArrayOutputStream(256);
    private boolean kissInFrame;
    private boolean kissEscape;

    public AprsStreamDecoder() {
        this(null);
    }

    public AprsStreamDecoder(NmeaListener nmeaListener) {
        this.nmeaListener = nmeaListener;
    }

    public Mode getMode() {
        return mode;
    }

    public void reset() {
        mode = Mode.UNKNOWN;
        textBuffer.reset();
        kissBuffer.reset();
        kissInFrame = false;
        kissEscape = false;
    }

    /** Alimenta bytes recibidos y añade los paquetes decodificados a {@code out}. */
    public void feed(byte[] data, int length, long now, List<ParsedPacket> out) {
        if (data == null) return;
        int limit = Math.min(length, data.length);
        for (int i = 0; i < limit; i++) {
            int b = data[i] & 0xFF;
            switch (mode) {
                case UNKNOWN:
                    handleUnknown(b, now, out);
                    break;
                case TEXT:
                    handleText(b, now, out);
                    break;
                case KISS:
                    handleKiss(b, now, out);
                    break;
                default:
                    break;
            }
        }
    }

    public void feed(byte[] data, List<ParsedPacket> out, long now) {
        feed(data, data == null ? 0 : data.length, now, out);
    }

    private void handleUnknown(int b, long now, List<ParsedPacket> out) {
        if (b == FEND) {
            mode = Mode.KISS;
            kissInFrame = true;
            kissEscape = false;
            kissBuffer.reset();
            return;
        }
        if (b == '\r' || b == '\n' || b == ' ' || b == '\t' || b == 0) {
            return;
        }
        // Cualquier otro byte se considera texto APRS/NMEA.
        mode = Mode.TEXT;
        textBuffer.reset();
        handleText(b, now, out);
    }

    private void handleText(int b, long now, List<ParsedPacket> out) {
        // Un delimitador KISS (0xC0) no es texto válido: descarta la línea incompleta y
        // devuelve el flujo al modo KISS (p. ej. NMEA seguido de una trama KISS).
        if (b == FEND) {
            textBuffer.reset();
            mode = Mode.KISS;
            kissInFrame = true;
            kissEscape = false;
            kissBuffer.reset();
            return;
        }
        if (b == '\r' || b == '\n') {
            emitTextLine(now, out);
            return;
        }
        if (b == 0) return;
        if (textBuffer.size() >= MAX_TEXT_LINE) {
            textBuffer.reset();
        }
        textBuffer.write(b);
    }

    /**
     * Cierra la línea de texto pendiente aunque no haya llegado el salto de línea. En BLE cada
     * notificación es un mensaje completo, así que los equipos que no terminan la trama con
     * CR/LF (habitual en los firmwares LoRa) se quedarían si no con la trama a medias en el
     * buffer y acabarían concatenando la siguiente.
     */
    public void flushPendingLine(long now, List<ParsedPacket> out) {
        if (mode == Mode.TEXT && textBuffer.size() > 0) {
            emitTextLine(now, out);
        }
    }

    private void emitTextLine(long now, List<ParsedPacket> out) {
        if (textBuffer.size() == 0) return;
        byte[] raw = textBuffer.toByteArray();
        int start = loraPrefixLength(raw, raw.length);
        String line = new String(raw, start, raw.length - start, StandardCharsets.ISO_8859_1);
        textBuffer.reset();
        String trimmed = line.trim();
        if (trimmed.isEmpty()) return;
        if (trimmed.charAt(0) == '$' && nmeaListener != null) {
            nmeaListener.onNmea(trimmed, now);
            return;
        }
        ParsedPacket packet = AprsParser.parseLine(line, now);
        if (packet != null) {
            out.add(packet);
        }
    }

    /** Longitud del framing de radio de LoRa APRS («&lt;» 0xFF 0x01) al principio, o 0. */
    private static int loraPrefixLength(byte[] data, int length) {
        if (length > 3 && (data[0] & 0xFF) == 0x3C && (data[1] & 0xFF) == 0xFF
                && (data[2] & 0xFF) == 0x01) {
            return 3;
        }
        return 0;
    }

    private void handleKiss(int b, long now, List<ParsedPacket> out) {
        if (b == FEND) {
            if (kissInFrame && kissBuffer.size() > 0) {
                byte[] frame = kissBuffer.toByteArray();
                String line = KissDecoder.decodeKissFrame(frame, frame.length);
                if (line == null) {
                    // Algunos equipos intercalan líneas TNC2 en texto entre las tramas KISS;
                    // si no es AX.25 válido pero sí texto imprimible, se intenta como texto.
                    line = asPlainText(frame);
                }
                if (line != null) {
                    ParsedPacket packet = AprsParser.parseTnc2(line, now, 0);
                    if (packet != null) out.add(packet);
                }
            }
            kissBuffer.reset();
            kissEscape = false;
            kissInFrame = true;
            return;
        }
        if (!kissInFrame) return;
        // Al principio de una trama KISS puede llegar una línea NMEA cruda intercalada
        // (el firmware la envía sin FEND por la misma característica que el flujo KISS).
        if (kissBuffer.size() == 0 && !kissEscape && b == '$') {
            mode = Mode.TEXT;
            textBuffer.reset();
            handleText(b, now, out);
            return;
        }
        if (b == FESC) {
            kissEscape = true;
            return;
        }
        int value = b;
        if (kissEscape) {
            if (b == TFEND) value = FEND;
            else if (b == TFESC) value = FESC;
            kissEscape = false;
        }
        if (kissBuffer.size() >= MAX_KISS_FRAME) {
            kissBuffer.reset();
            kissEscape = false;
            return;
        }
        kissBuffer.write(value);
    }

    /**
     * Devuelve el contenido como línea TNC2 si la trama resultó no ser AX.25 pero es texto
     * imprimible con la forma «ORIGEN&gt;DESTINO:información»; en caso contrario, null.
     */
    private static String asPlainText(byte[] frame) {
        int start = loraPrefixLength(frame, frame.length);
        for (int i = start; i < frame.length; i++) {
            int c = frame[i] & 0xFF;
            if (c != '\r' && c != '\n' && c != '\t' && (c < 32 || c > 126)) return null;
        }
        String text = new String(frame, start, frame.length - start, StandardCharsets.ISO_8859_1).trim();
        int gt = text.indexOf('>');
        int colon = text.indexOf(':');
        return gt > 0 && colon > gt ? text : null;
    }
}
