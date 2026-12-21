package es.aprsnavigator.app.model;

/** Progreso de una descarga de teselas. */
public class DownloadProgress {
    public long regionId;
    public String name = "";
    public int done;
    public int total;
    public int failed;
    public long bytes;
    public boolean finished;
    public boolean canceled;
    public String error = "";

    public int percent() {
        if (total <= 0) return 0;
        return Math.min(100, (int) Math.round(done * 100.0 / total));
    }
}
