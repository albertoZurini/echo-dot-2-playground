package amazon.speech.wakewordmanager;

import java.util.EnumSet;

public class TestWakeWord {
    public static void main(String[] args) {
        System.out.println("Starting TestWakeWord...");
        try {
            System.load("/system/priv-app/SpeechInteractionManager/lib/arm/libwakewordmanageraudiostream.so");
            System.load("/system/priv-app/SpeechInteractionManager/lib/arm/libwakewordmanager.so");
            System.out.println("Successfully loaded native libraries!");
        } catch (Throwable t) {
            System.err.println("Failed to load libraries: " + t);
        }
    }
}
