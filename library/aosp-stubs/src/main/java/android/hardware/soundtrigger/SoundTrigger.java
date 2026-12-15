package android.hardware.soundtrigger;

import java.util.Locale;
import java.util.UUID;

/**
 * Compile-only stub of the {@code @SystemApi}
 * {@code android.hardware.soundtrigger.SoundTrigger} model classes used
 * to build a keyphrase sound model for enrollment. Only the members
 * OpenAssistant's wake-word enrollment constructs are declared. Not
 * packaged; the framework provides the real class at runtime.
 *
 * <p>Constant values are AOSP ABI and are inlined by javac, so they must
 * match frameworks/base exactly.
 */
public class SoundTrigger {

    /** Trigger on recognition of a key phrase. */
    public static final int RECOGNITION_MODE_VOICE_TRIGGER = 0x1;

    /** A keyphrase within a {@link KeyphraseSoundModel}. */
    public static class Keyphrase {
        public Keyphrase(int id, int recognitionModes, Locale locale, String text, int[] users) {
            throw new RuntimeException("Stub!");
        }
    }

    /** A sound model carrying one or more keyphrases. */
    public static class KeyphraseSoundModel {
        public KeyphraseSoundModel(UUID uuid, UUID vendorUuid, byte[] data, Keyphrase[] keyphrases) {
            throw new RuntimeException("Stub!");
        }
    }
}
