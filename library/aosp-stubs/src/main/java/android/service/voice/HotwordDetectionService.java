package android.service.voice;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/**
 * Compile-only stub of the {@code @SystemApi}
 * {@code android.service.voice.HotwordDetectionService} — the isolated
 * detection service the platform binds to verify DSP hotword detections for
 * the active voice-interaction service. Only the members OpenAssistant
 * overrides/calls are declared. Not packaged; the framework provides the
 * real class (including the final {@code onBind}).
 */
public abstract class HotwordDetectionService extends Service {

    /** Intent action the platform binds this service with. */
    public static final String SERVICE_INTERFACE =
            "android.service.voice.HotwordDetectionService";

    /** Result sink for a detection-verification request. */
    public interface Callback {
        void onDetected(HotwordDetectedResult result);
    }

    @Override
    public final IBinder onBind(Intent intent) {
        throw new RuntimeException("Stub!");
    }

    /**
     * Verify a DSP detection before the voice-interaction service is told.
     * The platform default throws; subclasses confirm via {@code callback}.
     */
    public void onDetect(
            AlwaysOnHotwordDetector.EventPayload eventPayload,
            long timeoutMillis,
            Callback callback) {
        throw new RuntimeException("Stub!");
    }
}
