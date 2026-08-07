import java.lang.reflect.Method;
import android.os.IBinder;

public class TestVolumeRead {
    public static void main(String[] args) {
        try {
            Class<?> serviceManagerClass = Class.forName("android.os.ServiceManager");
            Method getServiceMethod = serviceManagerClass.getMethod("getService", String.class);
            IBinder audioBinder = (IBinder) getServiceMethod.invoke(null, "audio");

            Class<?> iAudioServiceStubClass = Class.forName("android.media.IAudioService$Stub");
            Method asInterfaceMethod = iAudioServiceStubClass.getMethod("asInterface", IBinder.class);
            Object iAudioService = asInterfaceMethod.invoke(null, audioBinder);

            Method getStreamVolumeMethod = null;
            for (Method m : iAudioService.getClass().getMethods()) {
                if (m.getName().equals("getStreamVolume")) {
                    getStreamVolumeMethod = m;
                    break;
                }
            }
            
            if (getStreamVolumeMethod != null) {
                System.out.println("Found getStreamVolume!");
                int vol = (Integer) getStreamVolumeMethod.invoke(iAudioService, 3);
                System.out.println("Current Volume: " + vol);
            } else {
                System.err.println("getStreamVolume not found!");
            }
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }
}
