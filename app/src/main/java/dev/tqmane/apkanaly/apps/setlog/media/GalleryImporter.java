package dev.tqmane.apkanaly.apps.setlog.media;

import android.annotation.SuppressLint;
import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.BitmapFactory;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.UUID;

/** Copies a gallery URI into app cache and extracts metadata for the collection camera result. */
@SuppressLint("ExifInterface")
public final class GalleryImporter {
    private GalleryImporter() {
    }

    public static final class Result {
        public final File file;
        public final String mimeType;
        public final long durationMs;
        public final int width;
        public final int height;
        public final boolean hasAudio;

        Result(File file, String mimeType, long durationMs, int width, int height, boolean hasAudio) {
            this.file = file;
            this.mimeType = mimeType;
            this.durationMs = durationMs;
            this.width = width;
            this.height = height;
            this.hasAudio = hasAudio;
        }
    }

    public static Result importUri(Context context, Uri uri) {
        if (context == null || uri == null) {
            return null;
        }
        ContentResolver resolver = context.getContentResolver();
        String displayName = queryDisplayName(resolver, uri);
        String mimeType = resolver.getType(uri);
        if (mimeType != null) {
            mimeType = mimeType.trim().toLowerCase(Locale.ROOT);
        }
        if (mimeType == null || mimeType.trim().isEmpty()) {
            mimeType = mimeFromName(displayName);
        }
        if (mimeType == null) {
            mimeType = mimeFromName(uri.getLastPathSegment());
        }
        if (mimeType == null || !(mimeType.startsWith("image/") || mimeType.startsWith("video/"))) {
            mimeType = "image/jpeg";
        }
        mimeType = mimeType.toLowerCase(Locale.ROOT);
        if ("image/*".equals(mimeType)) {
            mimeType = "image/jpeg";
        } else if ("video/*".equals(mimeType)) {
            mimeType = "video/mp4";
        }

        File cacheDir = context.getCacheDir();
        if (cacheDir == null) {
            return null;
        }
        File directory = new File(cacheDir, "setlog-gallery");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            return null;
        }
        String extension = extensionFor(mimeType, displayName, uri.getLastPathSegment());
        File destination = new File(directory, "gallery-" + System.currentTimeMillis() + "-"
                + UUID.randomUUID().toString().substring(0, 8) + "." + extension);
        try (InputStream input = resolver.openInputStream(uri);
             OutputStream output = new FileOutputStream(destination)) {
            if (input == null) {
                destination.delete();
                return null;
            }
            byte[] buffer = new byte[32 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            output.flush();
        } catch (Throwable throwable) {
            destination.delete();
            return null;
        }
        if (!destination.isFile() || destination.length() <= 0) {
            destination.delete();
            return null;
        }

        if (mimeType.startsWith("video/")) {
            VideoMetadata metadata = readVideoMetadata(destination);
            return new Result(destination, mimeType, metadata.durationMs,
                    Math.max(0, metadata.width), Math.max(0, metadata.height), metadata.hasAudio);
        }
        ImageMetadata metadata = readImageMetadata(destination);
        return new Result(destination, mimeType, 0L,
                Math.max(0, metadata.width), Math.max(0, metadata.height), false);
    }

    private static String queryDisplayName(ContentResolver resolver, Uri uri) {
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    return cursor.getString(index);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static ImageMetadata readImageMetadata(File file) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        int width = options.outWidth;
        int height = options.outHeight;
        try {
            int orientation = new ExifInterface(file.getAbsolutePath()).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            if (orientation == ExifInterface.ORIENTATION_ROTATE_90
                    || orientation == ExifInterface.ORIENTATION_ROTATE_270
                    || orientation == ExifInterface.ORIENTATION_TRANSPOSE
                    || orientation == ExifInterface.ORIENTATION_TRANSVERSE) {
                int swap = width;
                width = height;
                height = swap;
            }
        } catch (Throwable ignored) {
        }
        return new ImageMetadata(width, height);
    }

    private static VideoMetadata readVideoMetadata(File file) {
        int width = 0;
        int height = 0;
        long durationMs = 0L;
        boolean hasAudio = false;
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            width = parseInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            height = parseInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            int rotation = parseInt(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION));
            if (rotation == 90 || rotation == 270) {
                int swap = width;
                width = height;
                height = swap;
            }
            durationMs = parseLong(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            String audio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO);
            hasAudio = "yes".equalsIgnoreCase(audio) || "1".equals(audio);
        } catch (Throwable ignored) {
        } finally {
            try {
                retriever.release();
            } catch (Throwable ignored) {
            }
        }
        return new VideoMetadata(width, height, durationMs, hasAudio);
    }

    private static String extensionFor(String mimeType, String displayName, String uriSegment) {
        String extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType);
        if (extension == null || extension.isEmpty()) {
            extension = extensionFromName(displayName);
        }
        if (extension == null || extension.isEmpty()) {
            extension = extensionFromName(uriSegment);
        }
        if (extension == null || !extension.matches("[A-Za-z0-9]{1,5}")) {
            if (mimeType.startsWith("video/")) {
                extension = "mp4";
            } else {
                extension = "jpg";
            }
        }
        return extension.toLowerCase(Locale.ROOT);
    }

    private static String extensionFromName(String name) {
        if (name == null) {
            return null;
        }
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return null;
        }
        String extension = name.substring(dot + 1);
        return extension.matches("[A-Za-z0-9]{1,5}") ? extension : null;
    }

    private static String mimeFromName(String name) {
        String extension = extensionFromName(name);
        if (extension == null) {
            return null;
        }
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.toLowerCase(Locale.ROOT));
    }

    private static int parseInt(String value) {
        try {
            return value == null ? 0 : Integer.parseInt(value);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static long parseLong(String value) {
        try {
            return value == null ? 0L : Long.parseLong(value);
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static final class ImageMetadata {
        final int width;
        final int height;

        ImageMetadata(int width, int height) {
            this.width = width;
            this.height = height;
        }
    }

    private static final class VideoMetadata {
        final int width;
        final int height;
        final long durationMs;
        final boolean hasAudio;

        VideoMetadata(int width, int height, long durationMs, boolean hasAudio) {
            this.width = width;
            this.height = height;
            this.durationMs = durationMs;
            this.hasAudio = hasAudio;
        }
    }
}
