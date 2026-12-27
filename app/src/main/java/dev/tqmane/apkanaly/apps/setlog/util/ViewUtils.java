package dev.tqmane.apkanaly.apps.setlog.util;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.Toast;

/** Shared view helpers for injected controls. */
public final class ViewUtils {
    private ViewUtils() {
    }

    public static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public static ImageButton circleButton(Context context, int iconResource, String description) {
        ImageButton button = new ImageButton(context);
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.OVAL);
        background.setColor(0x99000000);
        background.setStroke(dp(context, 1), 0x33FFFFFF);
        button.setBackground(background);
        button.setImageResource(iconResource);
        button.setColorFilter(Color.WHITE);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int padding = dp(context, 11);
        button.setPadding(padding, padding, padding, padding);
        button.setContentDescription(description);
        button.setTooltipText(description);
        button.setElevation(dp(context, 4));
        return button;
    }

    public static void toast(Context context, String message) {
        if (context == null || message == null) {
            return;
        }
        Context applicationContext = context.getApplicationContext();
        final Context toastContext = applicationContext != null ? applicationContext : context;
        new Handler(Looper.getMainLooper()).post(
                () -> Toast.makeText(toastContext, message, Toast.LENGTH_SHORT).show());
    }

    public static View findViewByClass(View root, Class<?> type) {
        if (root == null || type == null) {
            return null;
        }
        if (type.isInstance(root)) {
            return root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = findViewByClass(group.getChildAt(index), type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    public static View findParentByClass(View view, Class<?> type) {
        if (view == null || type == null) {
            return null;
        }
        android.view.ViewParent parent = view.getParent();
        while (parent != null) {
            if (type.isInstance(parent)) {
                return (View) parent;
            }
            parent = parent.getParent();
        }
        return null;
    }
}
