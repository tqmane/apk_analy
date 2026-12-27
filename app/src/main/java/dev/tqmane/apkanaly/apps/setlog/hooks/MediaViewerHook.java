package dev.tqmane.apkanaly.apps.setlog.hooks;

import android.content.Context;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;

import java.util.List;

import dev.tqmane.apkanaly.apps.setlog.media.MediaActions;
import dev.tqmane.apkanaly.apps.setlog.symbols.SetlogSymbols;
import dev.tqmane.apkanaly.apps.setlog.util.Texts;
import dev.tqmane.apkanaly.apps.setlog.util.ViewUtils;
import io.github.libxposed.api.XposedInterface;

/** Adds download and share actions to the full-screen collection media viewer. */
public final class MediaViewerHook {
    private static final String TAG = "SetlogMediaViewer";
    private static final String ACTIONS_TAG = "setlog_media_actions";

    private MediaViewerHook() {
    }

    public static void install(XposedInterface xposed, SetlogSymbols symbols,
                               List<XposedInterface.HookHandle> handles) {
        if (!symbols.hasMediaViewer()) {
            Log.w(TAG, "Media viewer symbols unavailable; skipping viewer actions hook");
            return;
        }
        try {
            handles.add(xposed.hook(symbols.mediaViewerOnViewCreatedMethod)
                    .setId("setlog.media_viewer.on_view_created")
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object viewer = chain.getThisObject();
                            Object viewArg = chain.getArg(0);
                            if (viewArg instanceof View
                                    && symbols.mediaViewerClass.isInstance(viewer)) {
                                injectActions((View) viewArg, viewer, symbols);
                            }
                        } catch (Throwable throwable) {
                            Log.w(TAG, "Unable to inject media viewer actions", throwable);
                        }
                        return result;
                    }));
        } catch (Throwable throwable) {
            Log.w(TAG, "Unable to hook media viewer onViewCreated", throwable);
        }
    }

    private static void injectActions(View root, Object viewer, SetlogSymbols symbols) {
        Context context = root.getContext();
        if (context == null || !(root instanceof ViewGroup)) {
            return;
        }
        ViewGroup rootGroup = (ViewGroup) root;
        if (rootGroup.findViewWithTag(ACTIONS_TAG) != null) {
            return;
        }

        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setTag(ACTIONS_TAG);

        ImageButton download = ViewUtils.circleButton(
                context, android.R.drawable.ic_menu_save, Texts.saveToGallery());
        download.setOnClickListener(view -> MediaActions.downloadViewerMedia(context, symbols, viewer));
        LinearLayout.LayoutParams downloadParams = new LinearLayout.LayoutParams(
                ViewUtils.dp(context, 44), ViewUtils.dp(context, 44));
        actions.addView(download, downloadParams);

        ImageButton share = ViewUtils.circleButton(
                context, android.R.drawable.ic_menu_share, Texts.share());
        share.setOnClickListener(view -> MediaActions.shareViewerMedia(context, symbols, viewer));
        LinearLayout.LayoutParams shareParams = new LinearLayout.LayoutParams(
                ViewUtils.dp(context, 44), ViewUtils.dp(context, 44));
        shareParams.setMarginStart(ViewUtils.dp(context, 8));
        actions.addView(share, shareParams);

        if (rootGroup instanceof FrameLayout) {
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END);
            params.topMargin = ViewUtils.dp(context, 12);
            params.setMarginEnd(ViewUtils.dp(context, 20));
            rootGroup.addView(actions, params);
        } else {
            rootGroup.addView(actions, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }
}
