package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.function.Consumer;

final class MessageImageView extends FrameLayout {
    interface Loader {
        void load(int maxEdgePx, boolean inline, Consumer<Bitmap> ready, Runnable unavailable);
    }

    private final BaseActivity activity;
    private final String name;
    private final Loader loader;
    private final Runnable save;
    private final ImageView image;
    private final LinearLayout status;
    private final Rect visible = new Rect();
    private final ViewTreeObserver.OnPreDrawListener visibilityCheck = () -> {
        loadIfVisible();
        return true;
    };
    private ViewTreeObserver observedTree;
    private Bitmap preview;
    private boolean loadingImage;
    private boolean failed;
    private int attempt;

    static void add(BaseActivity activity, LinearLayout container, String name, Loader loader, Runnable save) {
        MessageImageView card = new MessageImageView(activity, name, loader, save);
        LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(-1, -2);
        position.topMargin = activity.dp(8);
        container.addView(card, position);
    }

    private MessageImageView(BaseActivity activity, String name, Loader loader, Runnable save) {
        super(activity);
        this.activity = activity;
        this.name = TextUtils.isEmpty(name) ? "图片" : name;
        this.loader = loader;
        this.save = save;
        setBackground(activity.shape(R.color.page_background, R.color.line, 12));
        setClipToOutline(true);

        image = new ImageView(activity);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription("查看图片，" + this.name);
        image.setOnClickListener(view -> openPreview());
        image.setVisibility(View.GONE);
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(-1, -1);
        int border = activity.dp(1);
        position.setMargins(border, border, border, border);
        addView(image, position);

        status = new LinearLayout(activity);
        status.setOrientation(LinearLayout.VERTICAL);
        status.setGravity(Gravity.CENTER);
        status.setPadding(activity.dp(8), activity.dp(4), activity.dp(8), activity.dp(4));
        addView(status, new FrameLayout.LayoutParams(-1, -1));
    }

    @Override
    protected void onMeasure(int width, int height) {
        int expected = Math.round(MeasureSpec.getSize(width) * 0.64f);
        int reserved = Math.max(activity.dp(120), Math.min(activity.dp(240), expected));
        super.onMeasure(width, MeasureSpec.makeMeasureSpec(resolveSize(reserved, height), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (preview == null && !failed) {
            observedTree = getViewTreeObserver();
            observedTree.addOnPreDrawListener(visibilityCheck);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopWatching();
        ++attempt;
        loadingImage = false;
        super.onDetachedFromWindow();
    }

    private void loadIfVisible() {
        if (getWindowVisibility() != View.VISIBLE || !isShown() || !getGlobalVisibleRect(visible)) return;
        stopWatching();
        requestPreview();
    }

    private void stopWatching() {
        if (observedTree != null && observedTree.isAlive()) {
            observedTree.removeOnPreDrawListener(visibilityCheck);
        }
        observedTree = null;
    }

    private void requestPreview() {
        if (loadingImage || preview != null) return;
        loadingImage = true;
        failed = false;
        int expected = ++attempt;
        showStatus(false);
        int edge = Math.min(1024, Math.max(256, getWidth()));
        loader.load(edge, true, bitmap -> {
            if (!isAttachedToWindow() || attempt != expected) return;
            loadingImage = false;
            preview = bitmap;
            image.setImageBitmap(bitmap);
            status.setVisibility(View.GONE);
            image.setVisibility(View.VISIBLE);
        }, () -> {
            if (!isAttachedToWindow() || attempt != expected) return;
            loadingImage = false;
            failed = true;
            showStatus(true);
        });
    }

    private void showStatus(boolean unavailable) {
        status.removeAllViews();
        if (!unavailable) {
            ProgressBar progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleSmall);
            progress.setIndeterminateTintList(ColorStateList.valueOf(activity.getColor(R.color.accent)));
            progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            int size = activity.dp(24);
            status.addView(progress, new LinearLayout.LayoutParams(size, size));
        }
        TextView label = activity.label(unavailable ? "图片加载失败" : "正在加载图片…", 13, R.color.muted);
        label.setContentDescription(label.getText() + "，" + name);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(2);
        status.addView(label, new LinearLayout.LayoutParams(-1, -2));
        if (unavailable) {
            LinearLayout actions = new LinearLayout(activity);
            actions.setGravity(Gravity.CENTER);
            actions.addView(activity.quietButton("重试", this::requestPreview));
            if (save != null) actions.addView(activity.quietButton("保存", save));
            status.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private void openPreview() {
        if (preview == null || activity.isFinishing() || activity.isDestroyed()) return;
        ImageView larger = new ImageView(activity);
        larger.setScaleType(ImageView.ScaleType.FIT_CENTER);
        larger.setContentDescription(name);
        larger.setImageBitmap(preview);
        FrameLayout panel = new FrameLayout(activity);
        int screenHeight = activity.getResources().getConfiguration().screenHeightDp;
        int previewHeight = activity.dp(Math.max(120, Math.min(560, screenHeight * 2 / 3)));
        panel.addView(larger, new FrameLayout.LayoutParams(-1, previewHeight, Gravity.CENTER));
        AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle(name)
                .setView(panel).setPositiveButton("关闭", null);
        if (save != null) builder.setNeutralButton("保存", (dialog, which) -> save.run());
        AlertDialog dialog = builder.show();
        int edge = Math.min(2048, activity.getResources().getDisplayMetrics().heightPixels);
        if (edge > Math.max(preview.getWidth(), preview.getHeight())) {
            loader.load(edge, false, bitmap -> {
                if (dialog.isShowing()) larger.setImageBitmap(bitmap);
            }, () -> { });
        }
    }
}
