package dev.tqmane.apkanaly;

import android.content.pm.ApplicationInfo;
import android.util.Log;

import java.io.File;
import java.net.URL;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import dev.tqmane.apkanaly.common.DexKitLoader;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/** Unified libxposed API 102 entry point dispatching hooks for all registered target apps. */
public final class ApkAnalyModule extends XposedModule {
    public static final String TAG = "ApkAnalyUnifiedModule";
    private final Set<String> initializedPackages = ConcurrentHashMap.newKeySet();

    @Override
    public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) {
        String packageName = param.getPackageName();
        AppHookHandler handler = AppHookRegistry.findByPackage(packageName);
        if (handler == null || !initializedPackages.add(packageName)) {
            return;
        }
        try {
            DexKitLoader.ensureLoaded(resolveModuleApkPath(), param.getApplicationInfo());
            Log.i(TAG, "Initializing hooks for " + packageName + " (" + handler.slug() + ")");
            handler.onPackageLoaded(this, param);
        } catch (Throwable throwable) {
            Log.e(TAG, "Failed to initialize hooks for " + packageName, throwable);
        }
    }

    private String resolveModuleApkPath() {
        try {
            ApplicationInfo moduleInfo = getModuleApplicationInfo();
            if (moduleInfo != null && moduleInfo.sourceDir != null) {
                return moduleInfo.sourceDir;
            }
        } catch (Throwable ignored) {
        }
        try {
            URL location = ApkAnalyModule.class.getProtectionDomain().getCodeSource().getLocation();
            if (location != null) {
                if ("file".equals(location.getProtocol())) {
                    return new File(location.toURI()).getAbsolutePath();
                }
                return location.getPath();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
