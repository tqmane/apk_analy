package dev.tqmane.apkanaly.common;

import android.annotation.SuppressLint;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.util.Log;

import org.luckypray.dexkit.DexKitBridge;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Shared native library loader and DexKitBridge factory for the unified LSPosed module. */
public final class DexKitLoader {
    private static final String TAG = "ApkAnalyDexKit";
    private static final Object LOCK = new Object();
    private static volatile boolean loaded;

    private DexKitLoader() {
    }

    public static boolean ensureLoaded(String moduleApkPath, ApplicationInfo targetAppInfo) {
        if (loaded) {
            return true;
        }
        synchronized (LOCK) {
            if (loaded) {
                return true;
            }
            try {
                System.loadLibrary("dexkit");
                loaded = true;
                Log.i(TAG, "Loaded libdexkit via System.loadLibrary");
                return true;
            } catch (Throwable first) {
                Log.w(TAG, "System.loadLibrary(dexkit) failed; trying module APK extraction", first);
            }
            if (extractAndLoad(moduleApkPath, targetAppInfo)) {
                loaded = true;
                return true;
            }
            return false;
        }
    }

    public static DexKitBridge open(ClassLoader loader) {
        return DexKitBridge.create(loader, true);
    }

    public static DexKitBridge open(String apkPath) {
        return DexKitBridge.create(apkPath);
    }

    @SuppressLint("UnsafeDynamicallyLoadedCode")
    private static boolean extractAndLoad(String moduleApkPath, ApplicationInfo targetAppInfo) {
        if (moduleApkPath == null || moduleApkPath.isEmpty()
                || targetAppInfo == null || targetAppInfo.dataDir == null) {
            return false;
        }
        try (ZipFile zip = new ZipFile(moduleApkPath)) {
            String entryName = findEntry(zip);
            if (entryName == null) {
                Log.w(TAG, "No libdexkit.so found in module APK: " + moduleApkPath);
                return false;
            }
            String[] parts = entryName.split("/");
            if (parts.length < 3) {
                return false;
            }
            String abi = parts[1];
            File outDir = new File(new File(targetAppInfo.dataDir, "cache"), "apkanaly-dexkit/" + abi);
            if (!outDir.isDirectory() && !outDir.mkdirs()) {
                Log.w(TAG, "Unable to create DexKit native directory: " + outDir);
                return false;
            }
            File outFile = new File(outDir, "libdexkit.so");
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) {
                return false;
            }
            if (!outFile.isFile() || outFile.length() != entry.getSize()) {
                try (InputStream in = zip.getInputStream(entry);
                     OutputStream out = new FileOutputStream(outFile)) {
                    byte[] buffer = new byte[16 * 1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
            }
            System.load(outFile.getAbsolutePath());
            Log.i(TAG, "Loaded libdexkit from " + outFile.getAbsolutePath());
            return true;
        } catch (Throwable throwable) {
            Log.e(TAG, "Unable to extract and load libdexkit", throwable);
            return false;
        }
    }

    private static String findEntry(ZipFile zip) {
        for (String abi : Build.SUPPORTED_ABIS) {
            String name = "lib/" + abi + "/libdexkit.so";
            if (zip.getEntry(name) != null) {
                return name;
            }
        }
        for (String abi : new String[]{"arm64-v8a", "armeabi-v7a", "x86_64", "x86"}) {
            String name = "lib/" + abi + "/libdexkit.so";
            if (zip.getEntry(name) != null) {
                return name;
            }
        }
        return null;
    }
}
