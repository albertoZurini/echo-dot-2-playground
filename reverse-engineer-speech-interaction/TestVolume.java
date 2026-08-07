import java.lang.reflect.Method;
import android.os.IBinder;

public class TestVolume {
    public static void main(String[] args) {
        try {
            Class<?> serviceManagerClass = Class.forName("android.os.ServiceManager");
            Method getServiceMethod = serviceManagerClass.getMethod("getService", String.class);
            IBinder audioBinder = (IBinder) getServiceMethod.invoke(null, "audio");

            Class<?> iAudioServiceStubClass = Class.forName("android.media.IAudioService$Stub");
            Method asInterfaceMethod = iAudioServiceStubClass.getMethod("asInterface", IBinder.class);
            Object iAudioService = asInterfaceMethod.invoke(null, audioBinder);

            Method setStreamVolumeMethod = null;
            for (Method m : iAudioService.getClass().getMethods()) {
                if (m.getName().equals("setStreamVolume")) {
                    setStreamVolumeMethod = m;
                    break;
                }
            }
            
            if (setStreamVolumeMethod != null) {
                System.out.println("Found setStreamVolume: " + setStreamVolumeMethod);
                // Try calling it! 3 = STREAM_MUSIC, 15 = volume, 0 = flags, "com.amazon.speech.sim" = package
                setStreamVolumeMethod.invoke(iAudioService, 3, 15, 0, "com.amazon.speech.sim");
                System.out.println("Volume set successfully!");
            } else {
                System.err.println("setStreamVolume not found!");
            }
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }
}
