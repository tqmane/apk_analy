package dev.tqmane.apkanaly.apps.setlog;

import android.util.Log;

import org.luckypray.dexkit.DexKitBridge;

import java.util.ArrayList;
import java.util.List;

import dev.tqmane.apkanaly.AppHookHandler;
import dev.tqmane.apkanaly.apps.setlog.hooks.CameraGalleryHook;
import dev.tqmane.apkanaly.apps.setlog.hooks.MediaViewerHook;
import dev.tqmane.apkanaly.apps.setlog.hooks.MessageDownloadHook;
import dev.tqmane.apkanaly.apps.setlog.hooks.ScreenshotHook;
import dev.tqmane.apkanaly.apps.setlog.symbols.SetlogResolver;
import dev.tqmane.apkanaly.apps.setlog.symbols.SetlogSymbols;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/** Per-app hook handler for com.newchat.setlog inside the unified apk_analy module. */
public final class SetlogHandler implements AppHookHandler {
    private static final String TAG = "ApkAnaly:setlog";
    private static final String TARGET_PACKAGE = "com.newchat.setlog";
    private final List<XposedInterface.HookHandle> hookHandles = new ArrayList<>();

    @Override
    public String slug() {
        return "setlog";
    }

    @Override
    public String targetPackage() {
        return TARGET_PACKAGE;
    }

    @Override
    public void onPackageLoaded(XposedModule module, XposedModuleInterface.PackageLoadedParam param) {
        SetlogSymbols symbols = SetlogResolver.resolve(param.getDefaultClassLoader());
        ScreenshotHook.install(module, symbols, hookHandles);
        CameraGalleryHook.install(module, symbols, hookHandles);
        MessageDownloadHook.install(module, symbols, hookHandles);
        MediaViewerHook.install(module, symbols, hookHandles);
        Log.i(TAG, "Installed setlog hooks: " + hookHandles.size());
    }

    @Override
    public boolean verifyDexKitResolution(DexKitBridge bridge) {
        return SetlogResolver.verifyDexKit(bridge);
    }
}
