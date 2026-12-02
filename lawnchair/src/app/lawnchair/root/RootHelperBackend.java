package app.lawnchair.root;

import android.content.Context;
import android.media.AudioManager;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import androidx.core.content.ContextCompat;
import java.lang.reflect.Method;

public class RootHelperBackend extends IRootHelper.Stub {
    private final Context mContext;

    public RootHelperBackend(Context context) {
        mContext = context;
    }

    private PowerManager getPowerManager() {
        return ContextCompat.getSystemService(mContext, PowerManager.class);
    }

    @Override
    public void goToSleep() {
        getPowerManager().goToSleep(SystemClock.uptimeMillis());
    }

    @Override
    public boolean setRingerModeInternal(int mode) {
        try {
            AudioManager audioManager = ContextCompat.getSystemService(mContext, AudioManager.class);
            if (audioManager != null) {
                Method setInternal = AudioManager.class.getMethod("setRingerModeInternal", int.class);
                setInternal.invoke(audioManager, mode);
                return audioManager.getRingerMode() == mode;
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> smClass = Class.forName("android.os.ServiceManager");
            IBinder audioBinder = (IBinder) smClass
                    .getMethod("getService", String.class)
                    .invoke(null, Context.AUDIO_SERVICE);
            if (audioBinder != null) {
                Class<?> stubClass = Class.forName("android.media.IAudioService$Stub");
                Object audioService = stubClass
                        .getMethod("asInterface", IBinder.class)
                        .invoke(null, audioBinder);
                Method setInternal = audioService.getClass()
                        .getMethod("setRingerModeInternal", int.class, String.class);
                String[] callers = { "android", mContext.getPackageName() };
                for (String caller : callers) {
                    try {
                        setInternal.invoke(audioService, mode, caller);
                        AudioManager am = ContextCompat.getSystemService(mContext, AudioManager.class);
                        if (am == null || am.getRingerMode() == mode) {
                            return true;
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }
}
