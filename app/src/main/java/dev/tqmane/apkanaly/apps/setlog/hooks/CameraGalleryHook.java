package dev.tqmane.apkanaly.apps.setlog.hooks;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

import dev.tqmane.apkanaly.apps.setlog.media.GalleryImporter;
import dev.tqmane.apkanaly.apps.setlog.symbols.SetlogSymbols;
import dev.tqmane.apkanaly.apps.setlog.util.Reflection;
import dev.tqmane.apkanaly.apps.setlog.util.Texts;
import dev.tqmane.apkanaly.apps.setlog.util.ViewUtils;
import io.github.libxposed.api.XposedInterface;

/** Adds a gallery import button to the collection camera and feeds the selected media into the editor. */
public final class CameraGalleryHook {
    private static final String TAG = "SetlogCamera";
    private static final int REQUEST_CODE = 0x5E70;
    private static final String BUTTON_TAG = "setlog_gallery_button";
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "setlog-gallery-import");
            thread.setDaemon(true);
            return thread;
        }
    });

    private CameraGalleryHook() {
    }

    public static void install(XposedInterface xposed, SetlogSymbols symbols,
                               List<XposedInterface.HookHandle> handles) {
        if (!symbols.hasCamera()) {
            Log.w(TAG, "Camera symbols unavailable; skipping gallery posting hook");
            return;
        }
        try {
            handles.add(xposed.hook(symbols.cameraOnViewCreatedMethod)
                    .setId("setlog.camera.on_view_created")
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object fragment = chain.getThisObject();
                            Object viewArg = chain.getArg(0);
                            if (viewArg instanceof View && symbols.cameraClass.isInstance(fragment)) {
                                injectGalleryButton((View) viewArg, fragment, symbols);
                            }
                        } catch (Throwable throwable) {
                            Log.w(TAG, "Unable to inject gallery button", throwable);
                        }
                        return result;
                    }));
        } catch (Throwable throwable) {
            Log.w(TAG, "Unable to hook camera onViewCreated", throwable);
        }

        try {
            handles.add(xposed.hook(symbols.fragmentOnActivityResultMethod)
                    .setId("setlog.fragment.on_activity_result")
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            int requestCode = (Integer) chain.getArg(0);
                            int resultCode = (Integer) chain.getArg(1);
                            Object data = chain.getArg(2);
                            Object fragment = chain.getThisObject();
                            if (requestCode == REQUEST_CODE
                                    && resultCode == Activity.RESULT_OK
                                    && data instanceof Intent
                                    && symbols.cameraClass.isInstance(fragment)) {
                                handlePickerResult(fragment, (Intent) data, symbols);
                            }
                        } catch (Throwable throwable) {
                            Log.w(TAG, "Unable to handle gallery picker result", throwable);
                        }
                        return result;
                    }));
        } catch (Throwable throwable) {
            Log.w(TAG, "Unable to hook fragment onActivityResult", throwable);
        }
    }

    @SuppressLint("DiscouragedApi")
    private static void injectGalleryButton(View root, Object fragment, SetlogSymbols symbols) {
        Context context = root.getContext();
        if (context == null) {
            return;
        }
        View target = null;
        int clusterId = context.getResources().getIdentifier(
                "capture_cluster", "id", context.getPackageName());
        if (clusterId != 0) {
            target = root.findViewById(clusterId);
        }
        if (target == null) {
            int rowId = context.getResources().getIdentifier(
                    "capture_row", "id", context.getPackageName());
            if (rowId != 0) {
                target = root.findViewById(rowId);
            }
        }
        if (!(target instanceof ViewGroup)) {
            target = root instanceof ViewGroup ? root : null;
        }
        if (!(target instanceof ViewGroup)) {
            return;
        }
        ViewGroup parent = (ViewGroup) target;
        if (parent.findViewWithTag(BUTTON_TAG) != null) {
            return;
        }

        ImageButton button = ViewUtils.circleButton(
                context, android.R.drawable.ic_menu_gallery, Texts.gallery());
        button.setTag(BUTTON_TAG);
        button.setOnClickListener(view -> launchGalleryPicker(fragment, context, symbols));
        int size = ViewUtils.dp(context, 48);
        if (parent instanceof FrameLayout) {
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    size, size, Gravity.BOTTOM | Gravity.START);
            params.setMarginStart(ViewUtils.dp(context, 28));
            params.bottomMargin = ViewUtils.dp(context, 88);
            parent.addView(button, params);
        } else {
            parent.addView(button, new ViewGroup.LayoutParams(size, size));
        }
    }

    private static void launchGalleryPicker(Object fragment, Context context, SetlogSymbols symbols) {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Reflection.invoke(symbols.fragmentStartActivityForResultMethod,
                    fragment, intent, REQUEST_CODE);
        } catch (Throwable throwable) {
            Log.w(TAG, "Unable to open gallery picker", throwable);
            ViewUtils.toast(context, Texts.galleryUnavailable());
        }
    }

    private static void handlePickerResult(Object fragment, Intent data, SetlogSymbols symbols) {
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        Context context = Reflection.findContext(fragment);
        if (context == null) {
            return;
        }
        final Context applicationContext = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        ViewUtils.toast(applicationContext, Texts.importing());
        EXECUTOR.execute(() -> {
            try {
                GalleryImporter.Result imported = GalleryImporter.importUri(context, uri);
                if (imported == null) {
                    ViewUtils.toast(applicationContext, Texts.importFailed());
                    return;
                }
                Object cameraResult = buildCameraResult(imported, symbols);
                if (cameraResult == null) {
                    ViewUtils.toast(applicationContext, Texts.importFailed());
                    return;
                }
                new Handler(Looper.getMainLooper()).post(() -> {
                    try {
                        Reflection.invoke(symbols.cameraSubmitResultMethod, fragment, cameraResult);
                    } catch (Throwable throwable) {
                        Log.w(TAG, "Unable to submit imported gallery media", throwable);
                        ViewUtils.toast(applicationContext, Texts.importFailed());
                    }
                });
            } catch (Throwable throwable) {
                Log.w(TAG, "Unable to import gallery media", throwable);
                ViewUtils.toast(applicationContext, Texts.importFailed());
            }
        });
    }

    private static Object buildCameraResult(GalleryImporter.Result imported, SetlogSymbols symbols) {
        Constructor<?> constructor = symbols.cameraResultCtor;
        if (constructor == null || imported == null || imported.file == null) {
            return null;
        }
        try {
            Class<?>[] params = constructor.getParameterTypes();
            Uri localUri = Uri.fromFile(imported.file);
            long now = System.currentTimeMillis();
            Integer utcOffset = TimeZone.getDefault().getOffset(now) / 1000;
            if (params.length == 11
                    && params[0] == Uri.class
                    && params[1] == String.class
                    && params[2] == long.class
                    && params[3] == int.class
                    && params[4] == int.class
                    && params[5] == int.class
                    && params[6] == boolean.class
                    && params[7] == Long.class
                    && params[8] == Integer.class
                    && params[9] == String.class
                    && params[10] == String.class) {
                return constructor.newInstance(localUri, imported.mimeType, imported.durationMs,
                        imported.width, imported.height, 0, imported.hasAudio,
                        Long.valueOf(now), utcOffset, null, null);
            }
            if (params.length == 11) {
                Object[] args = new Object[11];
                int stringIndex = 0;
                int intIndex = 0;
                for (int index = 0; index < params.length; index++) {
                    Class<?> type = params[index];
                    if (type == Uri.class) {
                        args[index] = localUri;
                    } else if (type == String.class) {
                        args[index] = stringIndex++ == 0 ? imported.mimeType : null;
                    } else if (type == long.class) {
                        args[index] = imported.durationMs;
                    } else if (type == int.class) {
                        int currentInt = intIndex++;
                        if (currentInt == 0) {
                            args[index] = imported.width;
                        } else if (currentInt == 1) {
                            args[index] = imported.height;
                        } else {
                            args[index] = 0;
                        }
                    } else if (type == boolean.class) {
                        args[index] = imported.hasAudio;
                    } else if (type == Long.class) {
                        args[index] = Long.valueOf(now);
                    } else if (type == Integer.class) {
                        args[index] = utcOffset;
                    }
                }
                return constructor.newInstance(args);
            }
        } catch (Throwable throwable) {
            Log.w(TAG, "Unable to build camera result", throwable);
        }
        return null;
    }
}
