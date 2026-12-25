package es.aprsnavigator.app.ui;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;

import androidx.core.content.ContextCompat;

import es.aprsnavigator.app.aprs.CompassMath;

/** Brújula del teléfono a partir del sensor de rotación. Entrega rumbos magnéticos suavizados. */
final class CompassSensor implements SensorEventListener {
    interface Listener {
        void onCompass(float magneticHeading, boolean needsCalibration);
    }

    private static final float SMOOTHING = 0.2f;

    private final Context context;
    private final SensorManager manager;
    private final Sensor sensor;
    private final Listener listener;
    private final float[] rotation = new float[9];
    private float heading = Float.NaN;
    private float reported = Float.NaN;
    private boolean needsCalibration;
    private boolean reportedCalibration;
    private long lastEventAt;

    CompassSensor(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
        manager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        Sensor s = manager == null ? null : manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (s == null && manager != null) s = manager.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR);
        sensor = s;
    }

    Sensor sensor() {
        return sensor;
    }

    float heading() {
        return heading;
    }

    boolean needsCalibration() {
        return needsCalibration;
    }

    void start() {
        if (sensor != null && ChipActions.compassEnabled(context)) manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI);
    }

    void stop() {
        if (sensor != null) manager.unregisterListener(this);
        heading = Float.NaN;
        reported = Float.NaN;
        lastEventAt = 0L;
    }

    /** true si el sensor está entregando datos fiables. */
    boolean isWorking() {
        return lastEventAt > 0 && !needsCalibration
                && SystemClock.elapsedRealtime() - lastEventAt < 3000L;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        SensorManager.getRotationMatrixFromVector(rotation, event.values);
        float raw = CompassMath.heading(rotation,
                ContextCompat.getDisplayOrDefault(context).getRotation());
        if (Float.isNaN(raw)) return;
        lastEventAt = SystemClock.elapsedRealtime();
        heading = CompassMath.smooth(heading, raw, SMOOTHING);
        // Solo se avisa de cambios apreciables, para no repintar sin parar.
        if (Float.isNaN(reported) || Math.abs(CompassMath.turn(reported, heading)) >= 2f
                || needsCalibration != reportedCalibration) {
            reported = heading;
            reportedCalibration = needsCalibration;
            listener.onCompass(heading, needsCalibration);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor s, int accuracy) {
        needsCalibration = accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE
                || accuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW;
    }
}
