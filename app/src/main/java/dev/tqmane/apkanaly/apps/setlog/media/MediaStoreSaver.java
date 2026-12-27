package dev.tqmane.apkanaly.apps.setlog.media;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import dev.tqmane.apkanaly.apps.setlog.util.Reflection;

/** Saves decrypted app media into the public Pictures/Movies/Music collections. */
public final class MediaStoreSaver {
    private static final Random RANDOM = new Random();

    private MediaStoreSaver() {
    }

    public static String extractMime(Object media, Class<?> mediaClass) {
        if (media == null || mediaClass == null) {
            return "image/jpeg";
        }
        List<Field> fields = Reflection.allFields(mediaClass);
        for (Field field : fields) {
            Object value = Reflection.get(field, media);
            if (value instanceof String) {
                String text = (String) value;
                String lower = text.toLowerCase(Locale.ROOT);
                if (lower.startsWith("image/") || lower.startsWith("video/") || lower.startsWith("audio/")) {
                    return lower;
                }
            } else if (value instanceof Enum) {
                String name = ((Enum<?>) value).name().toUpperCase(Locale.ROOT);
                if (name.contains("VIDEO")) {
                    return "video/mp4";
                }
                if (name.contains("AUDIO")) {
                    return "audio/mp4";
                }
                if (name.contains("IMAGE")) {
                    return "image/jpeg";
                }
            }
        }
        for (Field field : fields) {
            Object value = Reflection.get(field, media);
            if (value instanceof String) {
                String inferred = mimeFromPath((String) value);
                if (inferred != null && (inferred.startsWith("image/")
                        || inferred.startsWith("video/") || inferred.startsWith("audio/"))) {
                    return inferred;
                }
            }
        }
        return "image/jpeg";
    }

    public static Uri save(Context context, File source, String mimeType) {
        if (context == null || source == null || !source.isFile() || source.length() <= 0) {
            return null;
        }
        String mime = normalizeMime(mimeType, source);
        boolean video = mime.startsWith("video/");
        boolean audio = mime.startsWith("audio/");
        Uri collection;
        String relativePath;
        if (video) {
            collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            relativePath = Environment.DIRECTORY_MOVIES + "/Setlog";
        } else if (audio) {
            collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            relativePath = Environment.DIRECTORY_MUSIC + "/Setlog";
        } else {
            collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            relativePath = Environment.DIRECTORY_PICTURES + "/Setlog";
        }

        String extension = extensionFor(mime, source);
        String timestamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        String displayName = "setlog-" + timestamp + "-"
                + Integer.toHexString(RANDOM.nextInt(0xFFFF)) + "." + extension;

        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);

        ContentResolver resolver = context.getContentResolver();
        Uri uri = null;
        try {
            uri = resolver.insert(collection, values);
            if (uri == null) {
                return null;
            }
            try (InputStream in = new FileInputStream(source);
                 OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null) {
                    throw new IllegalStateException("Missing MediaStore output stream");
                }
                byte[] buffer = new byte[32 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                out.flush();
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(uri, done, null, null);
            return uri;
        } catch (Throwable throwable) {
            if (uri != null) {
                try {
                    resolver.delete(uri, null, null);
                } catch (Throwable ignored) {
                }
            }
            return null;
        }
    }

    public static Uri shareUri(Context context, File source, String mimeType) {
        Uri cacheUri = buildCacheUri(context, source);
        if (cacheUri != null) {
            return cacheUri;
        }
        return save(context, source, mimeType);
    }

    private static Uri buildCacheUri(Context context, File source) {
        if (context == null || source == null) {
            return null;
        }
        try {
            File cacheDir = context.getCacheDir();
            if (cacheDir == null) {
                return null;
            }
            String cachePath = cacheDir.getCanonicalPath();
            String filePath = source.getCanonicalPath();
            if (!filePath.startsWith(cachePath + File.separator)) {
                return null;
            }
            String relative = filePath.substring(cachePath.length() + 1);
            String authority = findFileProviderAuthority(context);
            if (authority == null) {
                return null;
            }
            Uri.Builder builder = new Uri.Builder()
                    .scheme("content")
                    .authority(authority)
                    .appendPath("cache");
            for (String segment : relative.split("/")) {
                if (!segment.isEmpty()) {
                    builder.appendPath(segment);
                }
            }
            return builder.build();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String findFileProviderAuthority(Context context) {
        try {
            PackageInfo packageInfo = context.getPackageManager().getPackageInfo(
                    context.getPackageName(), PackageManager.GET_PROVIDERS);
            if (packageInfo.providers != null) {
                for (ProviderInfo provider : packageInfo.providers) {
                    if (provider.name == null || provider.authority == null) {
                        continue;
                    }
                    if ("androidx.core.content.FileProvider".equals(provider.name)
                            || provider.name.endsWith(".FileProvider")) {
                        return provider.authority;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return context.getPackageName() + ".fileprovider";
    }

    private static String normalizeMime(String mimeType, File source) {
        String mime = mimeType == null ? "" : mimeType.trim().toLowerCase(Locale.ROOT);
        if ("image/*".equals(mime)) {
            return "image/jpeg";
        }
        if ("video/*".equals(mime)) {
            return "video/mp4";
        }
        if ("audio/*".equals(mime)) {
            return "audio/mp4";
        }
        if (mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("audio/")) {
            return mime;
        }
        String fromSource = mimeFromPath(source.getName());
        if (fromSource != null && (fromSource.startsWith("image/")
                || fromSource.startsWith("video/") || fromSource.startsWith("audio/"))) {
            return fromSource;
        }
        return "image/jpeg";
    }

    private static String extensionFor(String mime, File source) {
        String extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
        if (extension == null || extension.isEmpty()) {
            extension = MimeTypeMap.getFileExtensionFromUrl(source.getName());
        }
        if (extension == null || !extension.matches("[A-Za-z0-9]{1,5}")) {
            if (mime.startsWith("video/")) {
                extension = "mp4";
            } else if (mime.startsWith("audio/")) {
                extension = "m4a";
            } else {
                extension = "jpg";
            }
        }
        return extension.toLowerCase(Locale.ROOT);
    }

    private static String mimeFromPath(String path) {
        if (path == null) {
            return null;
        }
        int dot = path.lastIndexOf('.');
        if (dot < 0 || dot == path.length() - 1) {
            return null;
        }
        String extension = path.substring(dot + 1).toLowerCase(Locale.ROOT);
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
    }
}
