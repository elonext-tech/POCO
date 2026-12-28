package tech.elonext.ai.app;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.HandlerThread;
import java.util.function.Consumer;
import tech.elonext.ai.sensors.SensorHub;

/** The phone's sensors for {@link SensorHub}: SensorManager at the slow interface rate, on a thread that lives with the reading. */
final class AndroidSensors implements SensorHub.Source {
    private final Core core;
    private final Context context;

    AndroidSensors(Core core, Context c) { this.core = core; context = c.getApplicationContext(); }

    private static int type(SensorHub.Kind k) {
        switch (k) {
            case ACCELEROMETER: return Sensor.TYPE_ACCELEROMETER;
            case GYROSCOPE: return Sensor.TYPE_GYROSCOPE;
            case PROXIMITY: return Sensor.TYPE_PROXIMITY;
            case LIGHT: return Sensor.TYPE_LIGHT;
            case ORIENTATION: return Sensor.TYPE_ROTATION_VECTOR;
            default: return -1;
        }
    }

    @Override public SensorHub.Access access(SensorHub.Kind k) {
        switch (k) {
            case LOCATION: return SensorHub.Access.NOT_USED;
            case BATTERY: case TEMPERATURE: return SensorHub.Access.READY;
            case MICROPHONE: return permission(PackageManager.FEATURE_MICROPHONE, Manifest.permission.RECORD_AUDIO);
            case CAMERA: return permission(PackageManager.FEATURE_CAMERA_ANY, Manifest.permission.CAMERA);
            default: {
                SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
                return sm != null && sm.getDefaultSensor(type(k)) != null ? SensorHub.Access.READY : SensorHub.Access.MISSING;
            }
        }
    }

    private SensorHub.Access permission(String feature, String permission) {
        if (!context.getPackageManager().hasSystemFeature(feature)) return SensorHub.Access.MISSING;
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED ? SensorHub.Access.READY : SensorHub.Access.ASK;
    }

    @Override public boolean inUse(SensorHub.Kind k) {
        return k == SensorHub.Kind.MICROPHONE ? core.microphoneOpen() : k == SensorHub.Kind.CAMERA && VisionActivity.open != null;
    }

    @Override public AutoCloseable open(SensorHub.Kind k, Consumer<float[]> out) {
        if (k == SensorHub.Kind.BATTERY || k == SensorHub.Kind.TEMPERATURE) {
            Intent b = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b == null) return null;
            int v = b.getIntExtra(k == SensorHub.Kind.BATTERY ? BatteryManager.EXTRA_LEVEL : BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
            if (v == Integer.MIN_VALUE) return null;
            out.accept(new float[] {k == SensorHub.Kind.BATTERY ? v * 100f / Math.max(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100)) : v / 10f});
            return () -> { };
        }
        SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        Sensor s = sm == null ? null : sm.getDefaultSensor(type(k));
        if (s == null) return null;
        HandlerThread thread = new HandlerThread("elx-sensor-" + k.name().toLowerCase(java.util.Locale.ROOT));
        thread.start();
        SensorEventListener l = new SensorEventListener() {
            @Override public void onSensorChanged(SensorEvent e) {
                if (e.accuracy == SensorManager.SENSOR_STATUS_NO_CONTACT) return;
                // Proximity carries its maximum too: "near" is any value below it.
                out.accept(k == SensorHub.Kind.PROXIMITY ? new float[] {e.values[0], s.getMaximumRange()} : e.values);
            }
            @Override public void onAccuracyChanged(Sensor x, int accuracy) { }
        };
        if (!sm.registerListener(l, s, SensorManager.SENSOR_DELAY_UI, new Handler(thread.getLooper()))) { thread.quitSafely(); return null; }
        return () -> { sm.unregisterListener(l); thread.quitSafely(); };
    }
}
