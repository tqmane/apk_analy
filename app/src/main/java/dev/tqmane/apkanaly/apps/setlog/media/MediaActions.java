package dev.tqmane.apkanaly.apps.setlog.media;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

import dev.tqmane.apkanaly.apps.setlog.symbols.SetlogSymbols;
import dev.tqmane.apkanaly.apps.setlog.util.ApplicationGraph;
import dev.tqmane.apkanaly.apps.setlog.util.Reflection;
import dev.tqmane.apkanaly.apps.setlog.util.Texts;
import dev.tqmane.apkanaly.apps.setlog.util.ViewUtils;

/** Downloads original media to the gallery and shares media through the system share sheet. */
public final class MediaActions {
    private static final String TAG = "SetlogMedia";
    private static final long DOWNLOAD_TIMEOUT_MS = 120_000L;
    private static final Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2, new ThreadFactory() {
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "setlog-media");
            thread.setDaemon(true);
            return thread;
        }
    });

    private MediaActions() {
    }

    public static void downloadCurrentMessage(Context context, SetlogSymbols symbols, Object messageViewer) {
        if (context == null || symbols == null || messageViewer == null
                || symbols.bw3ConversationField == null) {
            return;
        }
        Object conversation = Reflection.get(symbols.bw3ConversationField, messageViewer);
        Object message = currentMessageFromViewer(messageViewer, symbols);
        Object media = mediaFromMessage(message, symbols);
        if (conversation == null || message == null || media == null) {
            return;
        }
        download(context, symbols, null, conversation, message, media);
    }

    public static void shareCurrentMessage(Context context, SetlogSymbols symbols, Object messageViewer) {
        if (context == null || symbols == null || messageViewer == null
                || symbols.bw3ConversationField == null) {
            return;
        }
        Object conversation = Reflection.get(symbols.bw3ConversationField, messageViewer);
        Object message = currentMessageFromViewer(messageViewer, symbols);
        Object media = mediaFromMessage(message, symbols);
        if (conversation == null || message == null || media == null) {
            return;
        }
        share(context, symbols, null, conversation, message, media);
    }

    public static void downloadViewerMedia(Context context, SetlogSymbols symbols, Object mediaViewer) {
        Object[] current = currentViewerMedia(mediaViewer, symbols);
        if (context == null || symbols == null || current == null) {
            return;
        }
        download(context, symbols, null, current[0], current[1], current[2]);
    }

    public static void shareViewerMedia(Context context, SetlogSymbols symbols, Object mediaViewer) {
        Object[] current = currentViewerMedia(mediaViewer, symbols);
        if (context == null || symbols == null || current == null) {
            return;
        }
        share(context, symbols, null, current[0], current[1], current[2]);
    }

    private static void download(final Context context, final SetlogSymbols symbols,
                                 Object repository, Object conversation, Object message, Object media) {
        if (context == null || symbols == null || message == null || media == null
                || symbols.jw3Class == null) {
            return;
        }
        final String key = "download:" + System.identityHashCode(message) + ":"
                + System.identityHashCode(media);
        if (!IN_FLIGHT.add(key)) {
            return;
        }
        final Context applicationContext = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        EXECUTOR.execute(() -> {
            try {
                Object finalRepository = repository != null
                        ? repository : ApplicationGraph.findY51(applicationContext, symbols);
                if (finalRepository == null) {
                    ViewUtils.toast(applicationContext, Texts.saveFailed());
                    return;
                }
                File file = CoroutineBridge.awaitFile(finalRepository, symbols,
                        conversation, message, media, DOWNLOAD_TIMEOUT_MS);
                if (file == null || !file.isFile() || file.length() <= 0) {
                    ViewUtils.toast(applicationContext, Texts.saveFailed());
                    return;
                }
                String mime = MediaStoreSaver.extractMime(media, symbols.jw3Class);
                Uri saved = MediaStoreSaver.save(applicationContext, file, mime);
                ViewUtils.toast(applicationContext,
                        saved != null ? Texts.savedToGallery() : Texts.saveFailed());
            } catch (Throwable throwable) {
                Log.w(TAG, "Media download failed", throwable);
                ViewUtils.toast(applicationContext, Texts.saveFailed());
            } finally {
                IN_FLIGHT.remove(key);
            }
        });
    }

    private static void share(final Context context, final SetlogSymbols symbols,
                              Object repository, Object conversation, Object message, Object media) {
        if (context == null || symbols == null || message == null || media == null
                || symbols.jw3Class == null) {
            return;
        }
        final String key = "share:" + System.identityHashCode(message) + ":"
                + System.identityHashCode(media);
        if (!IN_FLIGHT.add(key)) {
            return;
        }
        final Context applicationContext = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        EXECUTOR.execute(() -> {
            try {
                Object finalRepository = repository != null
                        ? repository : ApplicationGraph.findY51(applicationContext, symbols);
                if (finalRepository == null) {
                    ViewUtils.toast(applicationContext, Texts.shareFailed());
                    return;
                }
                File file = CoroutineBridge.awaitFile(finalRepository, symbols,
                        conversation, message, media, DOWNLOAD_TIMEOUT_MS);
                if (file == null || !file.isFile() || file.length() <= 0) {
                    ViewUtils.toast(applicationContext, Texts.shareFailed());
                    return;
                }
                String mime = MediaStoreSaver.extractMime(media, symbols.jw3Class);
                Uri uri = MediaStoreSaver.shareUri(applicationContext, file, mime);
                if (uri == null) {
                    ViewUtils.toast(applicationContext, Texts.shareFailed());
                    return;
                }
                final String shareMime = mime;
                final Uri shareUri = uri;
                new Handler(Looper.getMainLooper()).post(() -> startShareChooser(
                        context, shareMime, shareUri));
            } catch (Throwable throwable) {
                Log.w(TAG, "Media share failed", throwable);
                ViewUtils.toast(applicationContext, Texts.shareFailed());
            } finally {
                IN_FLIGHT.remove(key);
            }
        });
    }

    private static void startShareChooser(Context context, String mime, Uri uri) {
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType(mime);
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.setClipData(ClipData.newRawUri("setlog", uri));
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(send, Texts.shareChooser());
            chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (!(context instanceof Activity)) {
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(chooser);
        } catch (Throwable throwable) {
            Log.w(TAG, "Unable to open share sheet", throwable);
            ViewUtils.toast(context, Texts.shareFailed());
        }
    }

    private static Object[] currentViewerMedia(Object mediaViewer, SetlogSymbols symbols) {
        if (mediaViewer == null || symbols == null || !symbols.hasMediaViewer()
                || !symbols.hasMediaPipeline()) {
            return null;
        }
        int index = 0;
        Object indexValue = Reflection.get(symbols.mediaViewerIndexField, mediaViewer);
        if (indexValue instanceof Integer) {
            index = (Integer) indexValue;
        }
        List<?> items = null;
        Field messageField = null;
        Field mediaField = null;
        for (Field field : symbols.mediaViewerListFields) {
            Object value = Reflection.get(field, mediaViewer);
            if (!(value instanceof List) || ((List<?>) value).isEmpty()) {
                continue;
            }
            Object first = ((List<?>) value).get(0);
            if (first == null) {
                continue;
            }
            Field candidateMessage = Reflection.fieldOfType(first.getClass(), symbols.ew3Class);
            Field candidateMedia = Reflection.fieldOfType(first.getClass(), symbols.jw3Class);
            if (candidateMessage != null && candidateMedia != null) {
                items = (List<?>) value;
                messageField = candidateMessage;
                mediaField = candidateMedia;
                break;
            }
        }
        if (items == null || messageField == null || mediaField == null) {
            return null;
        }
        if (index < 0) {
            index = 0;
        }
        if (index >= items.size()) {
            index = items.size() - 1;
        }
        Object item = items.get(index);
        Object message = Reflection.get(messageField, item);
        Object media = Reflection.get(mediaField, item);
        Object conversation = Reflection.get(symbols.mediaViewerN91Field, mediaViewer);
        if (conversation == null || message == null || media == null) {
            return null;
        }
        return new Object[]{conversation, message, media};
    }

    private static Object currentMessageFromViewer(Object messageViewer, SetlogSymbols symbols) {
        if (messageViewer == null || symbols == null || symbols.bw3CurrentMessageMethods == null) {
            return null;
        }
        for (Method method : symbols.bw3CurrentMessageMethods) {
            try {
                Object value = Reflection.invoke(method, messageViewer);
                if (value != null) {
                    return value;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static Object mediaFromMessage(Object message, SetlogSymbols symbols) {
        if (message == null || symbols == null || symbols.jw3Class == null) {
            return null;
        }
        for (Field field : Reflection.allFields(message.getClass())) {
            if (!List.class.isAssignableFrom(field.getType())) {
                continue;
            }
            Object value = Reflection.get(field, message);
            if (!(value instanceof List)) {
                continue;
            }
            for (Object item : (List<?>) value) {
                if (symbols.jw3Class.isInstance(item)) {
                    return item;
                }
            }
        }
        return null;
    }
}
