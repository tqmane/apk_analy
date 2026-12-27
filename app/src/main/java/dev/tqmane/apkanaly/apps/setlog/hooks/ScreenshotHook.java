package dev.tqmane.apkanaly.apps.setlog.hooks;

import android.util.Log;
import android.view.WindowManager;

import java.lang.reflect.Method;
import java.util.List;

import dev.tqmane.apkanaly.apps.setlog.symbols.SetlogSymbols;
import io.github.libxposed.api.XposedInterface;

/** Removes FLAG_SECURE before it reaches PhoneWindow so app screenshots are allowed. */
public final class ScreenshotHook {
    private static final String TAG = "SetlogScreenshot";
    private static final int FLAG_SECURE = WindowManager.LayoutParams.FLAG_SECURE;

    private ScreenshotHook() {
    }

    public static void install(XposedInterface xposed, SetlogSymbols symbols,
                               List<XposedInterface.HookHandle> handles) {
        Method addFlags = symbols.phoneWindowAddFlagsMethod;
        if (addFlags != null) {
            try {
                handles.add(xposed.hook(addFlags)
                        .setId("setlog.allow_screenshots.add_flags")
                        .intercept(chain -> {
                            try {
                                int flags = (Integer) chain.getArg(0);
                                if ((flags & FLAG_SECURE) != 0) {
                                    return chain.proceedWith(flags & ~FLAG_SECURE);
                                }
                            } catch (Throwable throwable) {
                                Log.w(TAG, "addFlags hook failed", throwable);
                            }
                            return chain.proceed();
                        }));
            } catch (Throwable throwable) {
                Log.w(TAG, "Unable to hook PhoneWindow.addFlags", throwable);
            }
        }

        Method setFlags = symbols.phoneWindowSetFlagsMethod;
        if (setFlags != null) {
            try {
                handles.add(xposed.hook(setFlags)
                        .setId("setlog.allow_screenshots.set_flags")
                        .intercept(chain -> {
                            try {
                                int flags = (Integer) chain.getArg(0);
                                int mask = (Integer) chain.getArg(1);
                                int newFlags = flags & ~FLAG_SECURE;
                                int newMask = mask & ~FLAG_SECURE;
                                if (newFlags != flags || newMask != mask) {
                                    return chain.proceed(new Object[]{newFlags, newMask});
                                }
                            } catch (Throwable throwable) {
                                Log.w(TAG, "setFlags hook failed", throwable);
                            }
                            return chain.proceed();
                        }));
            } catch (Throwable throwable) {
                Log.w(TAG, "Unable to hook PhoneWindow.setFlags", throwable);
            }
        }
    }
}
