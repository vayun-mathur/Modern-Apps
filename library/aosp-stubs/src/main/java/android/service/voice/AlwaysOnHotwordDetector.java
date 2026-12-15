package android.service.voice;

/**
 * Compile-only stub of the {@code @SystemApi}
 * {@code android.service.voice.AlwaysOnHotwordDetector} (DSP/SoundTrigger
 * always-on keyphrase detection). Only the members OpenAssistant's wake-word
 * integration calls are declared. Not packaged; the framework provides the
 * real class (the active voice-interaction service is the only caller the
 * platform hands one to).
 *
 * <p>Constant values are AOSP ABI and are inlined by javac, so they must
 * match frameworks/base exactly.
 */
public class AlwaysOnHotwordDetector {

    public static final int STATE_HARDWARE_UNAVAILABLE = -2;
    public static final int STATE_KEYPHRASE_UNSUPPORTED = -1;
    public static final int STATE_KEYPHRASE_UNENROLLED = 1;
    public static final int STATE_KEYPHRASE_ENROLLED = 2;
    public static final int STATE_ERROR = 3;

    public static final int RECOGNITION_FLAG_NONE = 0;
    public static final int RECOGNITION_FLAG_CAPTURE_TRIGGER_AUDIO = 0x1;
    public static final int RECOGNITION_FLAG_ALLOW_MULTIPLE_TRIGGERS = 0x2;

    /** Detection payload handed to {@link Callback#onDetected}. Opaque here. */
    public static class EventPayload {
    }

    /** Listener for availability and detection events. */
    public abstract static class Callback {
        public abstract void onAvailabilityChanged(int status);

        public abstract void onDetected(EventPayload eventPayload);

        public abstract void onError();

        public abstract void onRecognitionPaused();

        public abstract void onRecognitionResumed();
    }

    /** Enrollment intents: built by the framework from KeyphraseEnrollmentInfo. */
    public android.content.Intent createEnrollIntent() {
        throw new RuntimeException("Stub!");
    }

    public android.content.Intent createReEnrollIntent() {
        throw new RuntimeException("Stub!");
    }

    public android.content.Intent createUnEnrollIntent() {
        throw new RuntimeException("Stub!");
    }

    public boolean startRecognition(int recognitionFlags) {
        throw new RuntimeException("Stub!");
    }

    public boolean stopRecognition() {
        throw new RuntimeException("Stub!");
    }

    public void destroy() {
        throw new RuntimeException("Stub!");
    }
}
