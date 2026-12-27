package dev.tqmane.apkanaly;

import org.luckypray.dexkit.DexKitBridge;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/** Per-app hook handler registered inside the unified apk_analy LSPosed module. */
public interface AppHookHandler {
    /** App slug matching apps/&lt;slug&gt;. */
    String slug();

    /** Target Android application package name. */
    String targetPackage();

    /** Invoked by ApkAnalyModule when LSPosed loads the target application package. */
    void onPackageLoaded(XposedModule module, XposedModuleInterface.PackageLoadedParam param) throws Throwable;

    /**
     * Runtime symbol-resolution self-check executed on the Android Emulator against the target APK.
     * App handlers should override this to validate that required DexKit queries resolve cleanly.
     */
    default boolean verifyDexKitResolution(DexKitBridge bridge) throws Throwable {
        return bridge != null && bridge.getDexNum() > 0;
    }
}
