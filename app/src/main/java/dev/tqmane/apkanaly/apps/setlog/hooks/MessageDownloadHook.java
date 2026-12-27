package dev.tqmane.apkanaly.apps.setlog.hooks;

import android.annotation.SuppressLint;
import android.content.Context;
import android.util.Log;
import android.view.View;

import java.util.List;

import dev.tqmane.apkanaly.apps.setlog.media.MediaActions;
import dev.tqmane.apkanaly.apps.setlog.symbols.SetlogSymbols;
import dev.tqmane.apkanaly.apps.setlog.util.Reflection;
import dev.tqmane.apkanaly.apps.setlog.util.ViewUtils;
import io.github.libxposed.api.XposedInterface;

/** Adds gallery download on the message save button and share on its long press. */
public final class MessageDownloadHook {
    private static final String TAG = "SetlogMessage";

    private MessageDownloadHook() {
    }

    public static void install(XposedInterface xposed, SetlogSymbols symbols,
                               List<XposedInterface.HookHandle> handles) {
        if (!symbols.hasMessageViewer()) {
            Log.w(TAG, "Message viewer symbols unavailable; skipping media download hook");
            return;
        }
        try {
            handles.add(xposed.hook(symbols.rv3OnClickMethod)
                    .setId("setlog.message.save_click")
                    .intercept(chain -> {
                        Object listener = chain.getThisObject();
                        Object viewArg = chain.getArg(0);
                        boolean saveButton = viewArg instanceof View
                                && isSaveButton((View) viewArg, symbols);
                        Object result = chain.proceed();
                        if (saveButton) {
                            try {
                                View view = (View) viewArg;
                                Object messageViewer = Reflection.get(symbols.rv3Bw3Field, listener);
                                if (messageViewer != null) {
                                    MediaActions.downloadCurrentMessage(
                                            view.getContext(), symbols, messageViewer);
                                }
                            } catch (Throwable throwable) {
                                Log.w(TAG, "Unable to download media from message viewer", throwable);
                            }
                        }
                        return result;
                    }));
        } catch (Throwable throwable) {
            Log.w(TAG, "Unable to hook message save button", throwable);
        }

        if (symbols.bw3OnViewCreatedMethod != null
                && symbols.messageFooterViewClass != null
                && symbols.messageFooterGetSaveButtonMethod != null) {
            try {
                handles.add(xposed.hook(symbols.bw3OnViewCreatedMethod)
                        .setId("setlog.message.on_view_created")
                        .intercept(chain -> {
                            Object result = chain.proceed();
                            try {
                                Object viewArg = chain.getArg(0);
                                Object messageViewer = chain.getThisObject();
                                if (viewArg instanceof View) {
                                    View footer = ViewUtils.findViewByClass(
                                            (View) viewArg, symbols.messageFooterViewClass);
                                    if (footer != null) {
                                        Object button = Reflection.invoke(
                                                symbols.messageFooterGetSaveButtonMethod, footer);
                                        if (button instanceof View) {
                                            ((View) button).setOnLongClickListener(view -> {
                                                MediaActions.shareCurrentMessage(
                                                        view.getContext(), symbols, messageViewer);
                                                return true;
                                            });
                                        }
                                    }
                                }
                            } catch (Throwable throwable) {
                                Log.w(TAG, "Unable to install message share long press", throwable);
                            }
                            return result;
                        }));
            } catch (Throwable throwable) {
                Log.w(TAG, "Unable to hook message viewer onViewCreated", throwable);
            }
        }
    }

    private static boolean isSaveButton(View view, SetlogSymbols symbols) {
        Context context = view.getContext();
        if (context == null) {
            return false;
        }
        boolean insideFooter = symbols.messageFooterViewClass == null
                || ViewUtils.findParentByClass(view, symbols.messageFooterViewClass) != null;
        if (!insideFooter) {
            return false;
        }
        String label = appString(context, "message_save");
        CharSequence description = view.getContentDescription();
        if (label != null && description != null) {
            return label.contentEquals(description);
        }
        if (symbols.messageFooterViewClass != null
                && symbols.messageFooterGetSaveButtonMethod != null) {
            View footer = ViewUtils.findParentByClass(view, symbols.messageFooterViewClass);
            if (footer != null) {
                try {
                    Object saveButton = Reflection.invoke(
                            symbols.messageFooterGetSaveButtonMethod, footer);
                    return saveButton == view;
                } catch (Throwable ignored) {
                    return false;
                }
            }
        }
        return false;
    }

    @SuppressLint("DiscouragedApi")
    private static String appString(Context context, String name) {
        int id = context.getResources().getIdentifier(name, "string", context.getPackageName());
        return id != 0 ? context.getString(id) : null;
    }
}
