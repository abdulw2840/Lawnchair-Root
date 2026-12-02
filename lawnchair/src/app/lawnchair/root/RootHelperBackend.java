package app.lawnchair.root;

import android.content.Context;
import android.media.AudioManager;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import androidx.core.content.ContextCompat;

import org.chickenhook.restrictionbypass.RestrictionBypass;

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

    private static Method findMethod(Class<?> targetClass, String name, Class<?>... parameterTypes) {
        try {
            return targetClass.getMethod(name, parameterTypes);
        } catch (Throwable ignored) {
        }
        try {
            Method method = RestrictionBypass.getDeclaredMethod(targetClass, name, parameterTypes);
            method.setAccessible(true);
            return method;
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Override
    public boolean setRingerModeInternal(int mode) {
        try {
            AudioManager audioManager = ContextCompat.getSystemService(mContext, AudioManager.class);
            if (audioManager != null) {
                Method setInternal = findMethod(AudioManager.class, "setRingerModeInternal", int.class);
                if (setInternal != null) {
                    setInternal.invoke(audioManager, mode);
                    if (audioManager.getRingerMode() == mode) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> smClass = Class.forName("android.os.ServiceManager");
            Method getService = findMethod(smClass, "getService", String.class);
            IBinder audioBinder = getService != null
                    ? (IBinder) getService.invoke(null, Context.AUDIO_SERVICE)
                    : null;
            if (audioBinder != null) {
                Class<?> stubClass = Class.forName("android.media.IAudioService$Stub");
                Method asInterface = findMethod(stubClass, "asInterface", IBinder.class);
                Object audioService = asInterface != null
                        ? asInterface.invoke(null, audioBinder)
                        : null;
                Method setInternal = audioService != null
                        ? findMethod(audioService.getClass(), "setRingerModeInternal", int.class, String.class)
                        : null;
                if (setInternal != null) {
                    String[] callers = { "android", "com.android.shell", mContext.getPackageName() };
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
            }
        } catch (Throwable ignored) {
        }
        return false;
    }
}
