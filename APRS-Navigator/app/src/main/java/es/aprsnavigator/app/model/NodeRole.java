package es.aprsnavigator.app.model;

/** Papel Estimado de un nodo APRS dentro de la red. */
public enum NodeRole {
    TRACKER("Tracker", "Móvil"),
    STATION("Estación fija", "Fija"),
    DIGI("Digipeater", "Digi"),
    IGATE("iGate", "iGate"),
    WEATHER("Meteo", "Meteo"),
    UNKNOWN("Sin clasificar", "Nodo");

    public final String label;
    public final String shortLabel;

    NodeRole(String label, String shortLabel) {
        this.label = label;
        this.shortLabel = shortLabel;
    }

    public static NodeRole fromStored(String value) {
        if (value == null) return UNKNOWN;
        try {
            return NodeRole.valueOf(value);
        } catch (IllegalArgumentException ex) {
            return UNKNOWN;
        }
    }
}
