package tech.elonext.ai.app;

import android.content.ComponentName;
import android.content.Context;
import android.speech.SpeechRecognizer;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowSpeechRecognizer;

/** Robolectric's own only knows the on-device recognizer from Android 13 on; Android 12 has it and cannot say its languages. */
@Implements(SpeechRecognizer.class)
public class Android12Recognizer extends ShadowSpeechRecognizer {
    @Implementation protected static boolean isOnDeviceRecognitionAvailable(Context c) { return true; }
    @Implementation protected static SpeechRecognizer createOnDeviceSpeechRecognizer(Context c) { return createSpeechRecognizer(c, new ComponentName("android", "NoAparelho")); }
}
