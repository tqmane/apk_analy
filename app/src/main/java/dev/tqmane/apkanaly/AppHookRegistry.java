package dev.tqmane.apkanaly;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Registry of all per-app hook handlers bundled into the single apk_analy module. */
public final class AppHookRegistry {
    private static final List<AppHookHandler> HANDLERS = Collections.unmodifiableList(Arrays.<AppHookHandler>asList(
            // Managed automatically by scripts/scaffold_app.py (sorted by slug).
    ));

    private AppHookRegistry() {
    }

    public static List<AppHookHandler> handlers() {
        return HANDLERS;
    }

    public static AppHookHandler findByPackage(String packageName) {
        if (packageName == null || packageName.isEmpty()) {
            return null;
        }
        for (AppHookHandler handler : HANDLERS) {
            if (packageName.equals(handler.targetPackage())) {
                return handler;
            }
        }
        return null;
    }

    public static AppHookHandler findBySlug(String slug) {
        if (slug == null || slug.isEmpty()) {
            return null;
        }
        for (AppHookHandler handler : HANDLERS) {
            if (slug.equals(handler.slug())) {
                return handler;
            }
        }
        return null;
    }
}
