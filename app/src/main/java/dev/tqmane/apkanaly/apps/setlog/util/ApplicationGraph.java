package dev.tqmane.apkanaly.apps.setlog.util;

import android.content.Context;
import android.util.Log;

import java.lang.reflect.Method;

import dev.tqmane.apkanaly.apps.setlog.symbols.SetlogSymbols;

/** Navigates the application's DI graph to the media repository without obfuscated names. */
public final class ApplicationGraph {
    private static final String TAG = "SetlogGraph";
    private static volatile Method cachedApplicationMethod;
    private static volatile Class<?> cachedApplicationClass;

    private ApplicationGraph() {
    }

    public static Object findY51(Context context, SetlogSymbols symbols) {
        if (context == null || symbols == null || !symbols.hasMediaGraph()) {
            return null;
        }
        Context applicationContext = context.getApplicationContext();
        if (applicationContext == null) {
            applicationContext = context;
        }
        try {
            Class<?> applicationClass = applicationContext.getClass();
            Method method = cachedApplicationMethod;
            if (method == null || cachedApplicationClass != applicationClass) {
                method = Reflection.findMethodByReturnType(applicationClass, symbols.graphClass);
                if (method == null) {
                    return null;
                }
                cachedApplicationClass = applicationClass;
                cachedApplicationMethod = method;
            }
            Object graph = method.invoke(applicationContext);
            if (graph == null) {
                return null;
            }
            Object mediaCache = symbols.graphToUu0Method.invoke(graph);
            if (mediaCache == null) {
                return null;
            }
            Object mediaRepository = Reflection.get(symbols.uu0ToZs1Field, mediaCache);
            if (mediaRepository == null) {
                return null;
            }
            return Reflection.get(symbols.zs1ToY51Field, mediaRepository);
        } catch (Throwable throwable) {
            Log.w(TAG, "Unable to reach media repository from Application", throwable);
            return null;
        }
    }
}
