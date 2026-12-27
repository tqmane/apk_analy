package dev.tqmane.apkanaly;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.result.ClassData;
import org.luckypray.dexkit.result.ClassDataList;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import dev.tqmane.apkanaly.common.DexKitLoader;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Android Emulator instrumented test suite verifying arm64-v8a execution,
 * native libdexkit.so dynamic symbol resolution, unified Xposed metadata,
 * and optional installed Google Play arm64 target APK inspection.
 */
public final class ApkAnalyEmulatorTest {
    private static final String TAG = "ApkAnalyEmulatorTest";

    @Test
    public void arm64RuntimeAndNativeDexKitResolutionWork() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ApplicationInfo appInfo = context.getApplicationInfo();
        List<String> supportedAbis = Arrays.asList(Build.SUPPORTED_ABIS);
        Log.i(TAG, "Device SUPPORTED_ABIS=" + supportedAbis
                + " nativeLibraryDir=" + appInfo.nativeLibraryDir
                + " sourceDir=" + appInfo.sourceDir);

        assertTrue(
                "Emulator must support arm64-v8a ABI (got " + supportedAbis + ")",
                supportedAbis.contains("arm64-v8a")
        );

        Bundle args = InstrumentationRegistry.getArguments();
        if ("true".equalsIgnoreCase(args.getString("expectArm64Process", "false"))) {
            assertNotNull(appInfo.nativeLibraryDir);
            assertTrue(
                    "Expected arm64 process nativeLibraryDir, got: " + appInfo.nativeLibraryDir,
                    appInfo.nativeLibraryDir.endsWith("/arm64")
                            || appInfo.nativeLibraryDir.contains("/arm64-")
            );
        }

        assertTrue(
                "Failed to load native libdexkit.so in emulator process",
                DexKitLoader.ensureLoaded(appInfo.sourceDir, appInfo)
        );

        try (DexKitBridge bridge = DexKitLoader.open(appInfo.sourceDir)) {
            assertNotNull("DexKitBridge.create returned null", bridge);
            assertTrue("Expected at least 1 DEX in module APK", bridge.getDexNum() > 0);

            ClassDataList matches = bridge.findClass(
                    FindClass.create().matcher(
                            ClassMatcher.create().usingStrings(ApkAnalyModule.TAG)
                    )
            );
            boolean foundUnifiedEntry = false;
            for (ClassData candidate : matches) {
                if (ApkAnalyModule.class.getName().equals(candidate.getName())) {
                    foundUnifiedEntry = true;
                    break;
                }
            }
            assertTrue(
                    "DexKit failed to dynamically resolve ApkAnalyModule via anchor string",
                    foundUnifiedEntry
            );
        }
    }

    @Test
    public void packagedXposedMetadataAndHandlersAreConsistent() throws IOException {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String apkPath = context.getApplicationInfo().sourceDir;
        assertNotNull(apkPath);
        assertTrue(new File(apkPath).isFile());

        try (ZipFile zip = new ZipFile(apkPath)) {
            Properties props = new Properties();
            ZipEntry propEntry = zip.getEntry("META-INF/xposed/module.prop");
            assertNotNull("APK missing META-INF/xposed/module.prop", propEntry);
            props.load(zip.getInputStream(propEntry));
            assertEquals("102", props.getProperty("minApiVersion"));
            assertEquals("102", props.getProperty("targetApiVersion"));
            assertEquals("true", props.getProperty("staticScope"));

            List<String> initList = readZipLines(zip, "META-INF/xposed/java_init.list");
            assertEquals(1, initList.size());
            assertEquals(ApkAnalyModule.class.getName(), initList.get(0));

            Set<String> scopes = new HashSet<>(readZipLines(zip, "META-INF/xposed/scope.list"));
            for (AppHookHandler handler : AppHookRegistry.handlers()) {
                assertFalse(handler.slug().trim().isEmpty());
                assertTrue(
                        "Packaged scope.list missing " + handler.targetPackage(),
                        scopes.contains(handler.targetPackage())
                );
            }
        }
    }

    @Test
    public void installedTargetArm64ApkResolvesWithDexKitWhenProvided() throws Throwable {
        Bundle args = InstrumentationRegistry.getArguments();
        String targetPackage = args.getString("targetPackage", "").trim();
        String targetSlug = args.getString("targetSlug", "").trim();
        if (targetPackage.isEmpty()) {
            Log.i(TAG, "No targetPackage instrumentation arg supplied; skipping target APK check");
            return;
        }

        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String targetApkPath = args.getString("targetApkPath", "").trim();
        if (targetApkPath.isEmpty()) {
            PackageManager pm = context.getPackageManager();
            ApplicationInfo targetInfo = pm.getApplicationInfo(targetPackage, 0);
            assertNotNull("Target package not installed: " + targetPackage, targetInfo);
            assertNotNull("Target sourceDir is null", targetApkPath);
            targetApkPath = targetApkPath;
        }
        assertTrue("Target base APK not readable: " + targetApkPath, new File(targetApkPath).isFile());

        ApplicationInfo selfInfo = context.getApplicationInfo();
        assertTrue(DexKitLoader.ensureLoaded(selfInfo.sourceDir, selfInfo));

        try (DexKitBridge bridge = DexKitLoader.open(targetApkPath)) {
            assertNotNull("DexKitBridge failed to open target APK: " + targetApkPath, bridge);
            int dexCount = bridge.getDexNum();
            Log.i(TAG, "Opened target APK " + targetPackage + " (" + targetApkPath + ") dexNum=" + dexCount);
            assertTrue("Target APK contains no DEX files", dexCount > 0);

            AppHookHandler handler = !targetSlug.isEmpty()
                    ? AppHookRegistry.findBySlug(targetSlug)
                    : AppHookRegistry.findByPackage(targetPackage);
            if (handler != null) {
                Log.i(TAG, "Running verifyDexKitResolution for handler " + handler.getClass().getName());
                assertTrue(
                        "Handler verifyDexKitResolution returned false for " + targetPackage,
                        handler.verifyDexKitResolution(bridge)
                );
            }
        }
    }

    private static List<String> readZipLines(ZipFile zip, String entryName) throws IOException {
        ZipEntry entry = zip.getEntry(entryName);
        assertNotNull("APK missing " + entryName, entry);
        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(zip.getInputStream(entry), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                    lines.add(trimmed);
                }
            }
        }
        return lines;
    }
}
