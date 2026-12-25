package es.aprsnavigator.app.ui;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;

import es.aprsnavigator.app.model.GpsIndicatorState;
import es.aprsnavigator.app.model.GpsStatusLogic;

/**
 * Monitor del GPS del teléfono («GPS móvil») para los indicadores de la interfaz: escucha las
 * posiciones del proveedor GPS y el estado de la constelación GNSS (satélites usados en la
 * fijación y satélites a la vista). Solo está activo mientras la pantalla que lo usa está visible.
 */
public class MobileGpsMonitor {
    public interface Listener {
        void onMobileGpsChanged();
    }

    private final Context context;
    private final LocationManager locationManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Listener listener;
    private boolean started;

    /** Instante (elapsedRealtime) de la última posición recibida del proveedor GPS. */
    private long lastFixElapsed = -1L;
    private int usedSats;
    private int visibleSats;
    /** Respaldo: algunos proveedores incluyen el número de satélites en los extras. */
    private int fallbackSats;

    public MobileGpsMonitor(Context context) {
        this.context = context.getApplicationContext();
        this.locationManager = (LocationManager) this.context.getSystemService(Context.LOCATION_SERVICE);
    }

    public void start(Listener listener) {
        this.listener = listener;
        unregister();
        started = true;
        lastFixElapsed = -1L;
        usedSats = 0;
        visibleSats = 0;
        fallbackSats = 0;
        if (hasPermission()) register();
        notifyListener();
    }

    public void stop() {
        started = false;
        listener = null;
        unregister();
        lastFixElapsed = -1L;
        usedSats = 0;
        visibleSats = 0;
        fallbackSats = 0;
    }

    public boolean hasPermission() {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** true si el usuario concedió solo ubicación aproximada (sin ubicación precisa). */
    public boolean hasApproximatePermissionOnly() {
        if (hasPermission()) return false;
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    public boolean isGpsEnabled() {
        if (locationManager == null) return false;
        try {
            return locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER);
        } catch (Exception e) {
            return false;
        }
    }

    /** Estado actual para el indicador «GPS móvil». */
    public GpsIndicatorState getState() {
        boolean permission = hasPermission();
        boolean enabled = isGpsEnabled();
        long ageMs = lastFixElapsed < 0 ? Long.MAX_VALUE
                : Math.max(0L, SystemClock.elapsedRealtime() - lastFixElapsed);
        int used = usedSats > 0 ? usedSats : fallbackSats;
        return GpsStatusLogic.mobile(permission, enabled, ageMs, used, visibleSats);
    }

    @SuppressLint("MissingPermission")
    int usedSats() {
        return usedSats;
    }

    int visibleSats() {
        return visibleSats;
    }

    private void register() {
        if (!ChipActions.mobileEnabled(context) || locationManager == null || !started) return;
        try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f,
                    gpsListener, Looper.getMainLooper());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                locationManager.registerGnssStatusCallback(command -> handler.post(command), gnssCallback);
            } else {
                //noinspection deprecation
                locationManager.registerGnssStatusCallback(gnssCallback, handler);
            }
            Location last = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (last != null) {
                long age = (SystemClock.elapsedRealtimeNanos() - last.getElapsedRealtimeNanos()) / 1_000_000L;
                if (age >= 0 && age <= GpsStatusLogic.MOBILE_FIX_FRESH_MS) {
                    lastFixElapsed = SystemClock.elapsedRealtime() - age;
                    fallbackSats = satsFromExtras(last);
                }
            }
        } catch (SecurityException | IllegalArgumentException ignored) {
            // sin permiso efectivo o proveedor no disponible: el indicador queda en rojo
        }
    }

    private void unregister() {
        if (locationManager == null) return;
        try {
            locationManager.removeUpdates(gpsListener);
        } catch (Exception ignored) {
            // nada
        }
        try {
            locationManager.unregisterGnssStatusCallback(gnssCallback);
        } catch (Exception ignored) {
            // nada
        }
    }

    private void notifyListener() {
        if (listener != null) listener.onMobileGpsChanged();
    }

    private static int satsFromExtras(Location location) {
        if (location == null) return 0;
        Bundle extras = location.getExtras();
        if (extras == null) return 0;
        int sats = extras.getInt("satellites", 0);
        return Math.max(0, sats);
    }

    private final LocationListener gpsListener = new LocationListener() {
        @Override
        public void onLocationChanged(@NonNull Location location) {
            if (!started || location == null) return;
            // Solo cuenta como fijación del GPS del teléfono la del proveedor GPS.
            if (!LocationManager.GPS_PROVIDER.equals(location.getProvider())) return;
            lastFixElapsed = SystemClock.elapsedRealtime();
            // En algunos Samsung el número de satélites viaja en los extras de la posición;
            // se usa como respaldo si GnssStatus no informa de satélites usados.
            fallbackSats = satsFromExtras(location);
            notifyListener();
        }

        @Override
        public void onProviderEnabled(@NonNull String provider) {
            if (LocationManager.GPS_PROVIDER.equals(provider)) notifyListener();
        }

        @Override
        public void onProviderDisabled(@NonNull String provider) {
            if (LocationManager.GPS_PROVIDER.equals(provider)) {
                lastFixElapsed = -1L;
                usedSats = 0;
                visibleSats = 0;
                fallbackSats = 0;
                notifyListener();
            }
        }
    };

    private final GnssStatus.Callback gnssCallback = new GnssStatus.Callback() {
        @Override
        public void onStarted() {
            notifyListener();
        }

        @Override
        public void onStopped() {
            usedSats = 0;
            visibleSats = 0;
            fallbackSats = 0;
            notifyListener();
        }

        @Override
        public void onFirstFix(int ttffMillis) {
            notifyListener();
        }

        @Override
        public void onSatelliteStatusChanged(@NonNull GnssStatus status) {
            if (!started || status == null) return;
            int count = status.getSatelliteCount();
            int used = 0;
            for (int i = 0; i < count; i++) {
                if (status.usedInFix(i)) used++;
            }
            visibleSats = Math.max(0, count);
            usedSats = used;
            notifyListener();
        }
    };
}
