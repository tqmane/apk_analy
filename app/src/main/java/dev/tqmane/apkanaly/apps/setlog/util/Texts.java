package dev.tqmane.apkanaly.apps.setlog.util;

import java.util.Locale;

/** User-facing labels with a Japanese/English fallback. */
public final class Texts {
    private Texts() {
    }

    private static boolean japanese() {
        return Locale.getDefault().getLanguage().toLowerCase(Locale.ROOT).startsWith("ja");
    }

    public static String gallery() {
        return japanese() ? "ギャラリーから投稿" : "Post from gallery";
    }

    public static String saveToGallery() {
        return japanese() ? "ギャラリーに保存" : "Save to gallery";
    }

    public static String share() {
        return japanese() ? "共有" : "Share";
    }

    public static String savedToGallery() {
        return japanese() ? "ギャラリーに保存しました" : "Saved to gallery";
    }

    public static String saveFailed() {
        return japanese() ? "メディアを保存できませんでした" : "Couldn't save media";
    }

    public static String importing() {
        return japanese() ? "ギャラリーから読み込み中…" : "Importing from gallery…";
    }

    public static String importFailed() {
        return japanese() ? "メディアを読み込めませんでした" : "Couldn't import that media";
    }

    public static String galleryUnavailable() {
        return japanese() ? "ギャラリーを開けませんでした" : "Couldn't open the gallery";
    }

    public static String shareFailed() {
        return japanese() ? "メディアを共有できませんでした" : "Couldn't share that media";
    }

    public static String shareChooser() {
        return japanese() ? "メディアを共有" : "Share media";
    }
}
