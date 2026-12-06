package com.wangwenye.imultica.mobile;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

abstract class BaseActivity extends Activity {
    private static final ExecutorService NETWORK = Executors.newFixedThreadPool(4);
    private static final int REAUTHENTICATE = 57;
    protected LinearLayout body;
    protected ScrollView scroll;
    protected Api api;
    private MessageImages messageImages;
    private LinearLayout root;
    private LinearLayout toolbar;
    private LinearLayout toolbarTitles;
    private TextView toolbarTitle;
    private String currentTab;
    private Button inboxTab;
    private boolean resumed;
    private int unreadRequest;
    private ProgressBar loading;
    private int viewGeneration;
    private int pending;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        api = new Api(this, workspaceId());
    }

    protected MessageImages messageImages() {
        if (messageImages == null) messageImages = new MessageImages(this, api);
        return messageImages;
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        refreshInboxBadge();
    }

    @Override
    protected void onPause() {
        resumed = false;
        super.onPause();
    }

    protected String workspaceId() {
        String value = getIntent().getStringExtra("workspace_id");
        return value == null ? "" : value;
    }

    protected String workspaceName() {
        String value = getIntent().getStringExtra("workspace_name");
        return value == null ? "" : value;
    }

    protected boolean isWorkspaceRoot() {
        return getIntent().getBooleanExtra("workspace_root", false);
    }

    protected void page(String title) {
        page(title, !(this instanceof MainActivity) && !isWorkspaceRoot());
    }

    protected void page(String title, boolean backVisible) {
        viewGeneration++;
        pending = 0;
        currentTab = null;
        inboxTab = null;
        setTitle(title);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.page_background));
        LinearLayout top = new LinearLayout(this);
        toolbar = top;
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        int gutter = pageGutter();
        top.setMinimumHeight(dp(isWorkspaceRoot() && !backVisible ? 64 : 56));
        top.setPaddingRelative(dp(backVisible ? 4 : gutter), dp(4), dp(backVisible ? 4 : gutter), dp(4));
        top.setBackgroundColor(getColor(R.color.surface));
        if (backVisible) {
            Button back = quietButton("‹", this::onBackPressed);
            back.setTextSize(30);
            back.setPadding(0, 0, 0, 0);
            back.setContentDescription("返回");
            top.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        LinearLayout titleGroup = new LinearLayout(this);
        toolbarTitles = titleGroup;
        titleGroup.setOrientation(LinearLayout.VERTICAL);
        if (isWorkspaceRoot() && !backVisible && !workspaceName().isEmpty()) {
            TextView workspace = label(workspaceName(), 12, R.color.muted);
            workspace.setMaxLines(1);
            workspace.setEllipsize(android.text.TextUtils.TruncateAt.END);
            titleGroup.addView(workspace);
        }
        TextView name = label(title, isWorkspaceRoot() && !backVisible ? 24 : 20, R.color.ink);
        toolbarTitle = name;
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (Build.VERSION.SDK_INT >= 28) name.setAccessibilityHeading(true);
        titleGroup.addView(name);
        top.addView(titleGroup, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(top, new LinearLayout.LayoutParams(-1, -2));
        divider(root);
        loading = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        loading.setIndeterminate(true);
        loading.setIndeterminateTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        loading.setVisibility(View.INVISIBLE);
        root.addView(loading, new LinearLayout.LayoutParams(-1, dp(3)));
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPaddingRelative(dp(gutter), dp(12), dp(gutter), dp(24));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    protected void focusPage() {
        root.setFocusableInTouchMode(true);
        root.requestFocus();
    }

    protected void animatePageChange() {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        root.setAlpha(0);
        root.animate().alpha(1).setDuration(140).start();
    }

    protected void toolbarAction(String title, Runnable action) {
        toolbar.addView(quietButton(title, action));
    }

    protected TextView toolbarSubtitle() {
        TextView subtitle = label("", 12, R.color.muted);
        subtitle.setMaxLines(1);
        subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        toolbarTitles.addView(subtitle, new LinearLayout.LayoutParams(-1, -2));
        return subtitle;
    }

    protected void toolbarIdentity(String identifier, String title) {
        if (identifier.isEmpty() && title.isEmpty()) return;
        if (!identifier.isEmpty()) {
            TextView code = label(identifier, 12, R.color.accent);
            code.setMaxLines(1);
            code.setEllipsize(android.text.TextUtils.TruncateAt.END);
            code.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            toolbarTitles.addView(code, 0);
        }
        if (!title.isEmpty()) toolbarTitle.setText(title);
        toolbarTitle.setTextSize(18);
        toolbarTitle.setMaxLines(1);
        toolbarTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        toolbarTitle.setContentDescription(getTitle()
                + (identifier.isEmpty() ? "" : "，" + identifier)
                + (title.isEmpty() ? "" : "，" + title));
    }

    protected void toolbarOverflow(String description, Runnable action) {
        Button button = quietButton("⋯", action);
        button.setTextSize(22);
        button.setPadding(0, 0, 0, 0);
        button.setContentDescription(description);
        toolbar.addView(button, new LinearLayout.LayoutParams(dp(48), dp(48)));
    }

    protected void toolbarIcon(int icon, String description, Runnable action) {
        ImageButton button = new ImageButton(this);
        TypedValue ripple = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true);
        button.setBackgroundResource(ripple.resourceId);
        button.setImageResource(icon);
        button.setImageTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        button.setContentDescription(description);
        button.setOnClickListener(view -> action.run());
        toolbar.addView(button, new LinearLayout.LayoutParams(dp(48), dp(48)));
    }

    protected TextView label(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(getColor(color));
        view.setLineSpacing(dp(2), 1);
        return view;
    }

    protected void heading(String value) {
        TextView view = label(value, 17, R.color.ink);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 28) view.setAccessibilityHeading(true);
        view.setPadding(0, dp(16), 0, dp(8));
        body.addView(view, new LinearLayout.LayoutParams(-1, -2));
    }

    protected void text(String value) {
        TextView view = label(value, 15, R.color.ink);
        view.setTextIsSelectable(true);
        view.setPadding(0, dp(8), 0, dp(8));
        body.addView(view, new LinearLayout.LayoutParams(-1, -2));
    }

    protected void statePanel(String title, String detail, String actionLabel, Runnable action) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16), dp(16), dp(16), dp(16));
        panel.setBackground(shape(R.color.surface, R.color.line, 12));
        TextView name = label(title, 17, R.color.ink);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 28) name.setAccessibilityHeading(true);
        panel.addView(name);
        if (!detail.isEmpty()) {
            TextView message = label(detail, 14, R.color.muted);
            message.setPadding(0, dp(4), 0, 0);
            panel.addView(message);
        }
        if (action != null) {
            LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(-2, -2);
            position.topMargin = dp(8);
            panel.addView(actionButton(actionLabel, false, action), position);
        }
        body.addView(panel, new LinearLayout.LayoutParams(-1, -2));
    }

    protected void button(String title, Runnable action) {
        addFormAction(actionButton(title, false, action));
    }

    protected void primaryButton(String title, Runnable action) {
        addFormAction(actionButton(title, true, action));
    }

    private void addFormAction(Button entry) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(8);
        body.addView(entry, params);
    }

    protected Button actionButton(String title, boolean primary, Runnable action) {
        Button entry = new Button(this, null, android.R.attr.borderlessButtonStyle);
        entry.setAllCaps(false);
        entry.setText(title);
        entry.setTextSize(15);
        entry.setMinHeight(dp(48));
        entry.setMinimumHeight(dp(48));
        entry.setMinWidth(0);
        entry.setPadding(dp(14), dp(9), dp(14), dp(9));
        entry.setTypeface(Typeface.DEFAULT, primary ? Typeface.BOLD : Typeface.NORMAL);
        entry.setTextColor(controlText(primary ? R.color.on_accent : R.color.ink));
        StateListDrawable fill = new StateListDrawable();
        fill.addState(new int[]{-android.R.attr.state_enabled}, shape(R.color.surface, R.color.line, 12));
        fill.addState(new int[]{}, shape(primary ? R.color.accent : R.color.surface,
                primary ? 0 : R.color.line, 12));
        entry.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(
                primary ? R.color.primary_ripple : R.color.ripple)), fill, null));
        if (action != null) entry.setOnClickListener(view -> action.run());
        return entry;
    }

    protected Button quietButton(String title, Runnable action) {
        Button entry = new Button(this, null, android.R.attr.borderlessButtonStyle);
        entry.setAllCaps(false);
        entry.setText(title);
        entry.setTextSize(14);
        entry.setMinHeight(dp(48));
        entry.setMinimumHeight(dp(48));
        entry.setMinWidth(dp(48));
        entry.setPadding(dp(9), dp(6), dp(9), dp(6));
        entry.setTextColor(controlText(R.color.accent));
        entry.setBackground(buttonRipple(0, 12));
        if (action != null) entry.setOnClickListener(view -> action.run());
        return entry;
    }

    protected void setFilterSelected(Button button, boolean selected) {
        button.setSelected(selected);
        button.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
        button.setTextColor(controlText(selected ? R.color.accent : R.color.muted));
        button.setBackground(buttonRipple(selected ? R.color.accent_soft : 0, 12));
    }

    private ColorStateList controlText(int color) {
        return new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{getColor(R.color.muted), getColor(color)});
    }

    private RippleDrawable buttonRipple(int fill, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(getColor(R.color.ripple)), shape(fill, 0, radius),
                shape(R.color.surface, 0, radius));
    }

    protected GradientDrawable shape(int fill, int line, float radius) {
        GradientDrawable result = new GradientDrawable();
        result.setColor(fill == 0 ? Color.TRANSPARENT : getColor(fill));
        result.setCornerRadius(dp(radius));
        if (line != 0) result.setStroke(dp(1), getColor(line));
        return result;
    }

    protected void row(String title, String subtitle, Runnable action) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        card.setMinimumHeight(dp(48));
        card.setBackground(shape(R.color.surface, R.color.line, 12));
        if (action != null) {
            card.setFocusable(true);
            card.setClickable(true);
            card.setForeground(buttonRipple(0, 12));
            card.setOnClickListener(view -> action.run());
        }
        TextView primary = label(title, 16, R.color.ink);
        primary.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        card.addView(primary);
        if (!subtitle.isEmpty()) {
            TextView detail = label(subtitle, 13, R.color.muted);
            detail.setPadding(0, dp(4), 0, 0);
            card.addView(detail);
        }
        LinearLayout.LayoutParams margin = new LinearLayout.LayoutParams(-1, -2);
        margin.bottomMargin = dp(8);
        body.addView(card, margin);
    }

    protected EditText field(String hint, String initial, boolean multiline) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setSingleLine(!multiline);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        if (multiline) {
            edit.setMinLines(3);
            edit.setGravity(Gravity.TOP);
        }
        edit.setText(initial);
        styleField(edit);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(8);
        body.addView(edit, params);
        return edit;
    }

    protected void styleField(EditText edit) {
        edit.setTextSize(16);
        edit.setTextColor(getColor(R.color.ink));
        edit.setHintTextColor(getColor(R.color.muted));
        edit.setMinimumHeight(dp(48));
        edit.setPaddingRelative(dp(12), dp(8), dp(12), dp(8));
        StateListDrawable background = new StateListDrawable();
        GradientDrawable focused = shape(R.color.surface, 0, 12);
        focused.setStroke(dp(2), getColor(R.color.accent));
        background.addState(new int[]{android.R.attr.state_focused}, focused);
        background.addState(new int[]{}, shape(R.color.surface, R.color.line, 12));
        edit.setBackgroundTintList(null);
        edit.setBackground(background);
    }

    protected void showActionSheet(String title, String[] entries, IntConsumer selected) {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View previousFocus = getCurrentFocus();
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16), dp(12), dp(16), dp(8));
        GradientDrawable surface = shape(R.color.surface, 0, 0);
        float corner = dp(20);
        surface.setCornerRadii(new float[]{corner, corner, corner, corner, 0, 0, 0, 0});
        panel.setBackground(surface);
        TextView name = label(title, 18, R.color.ink);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setPadding(dp(8), dp(4), dp(8), dp(8));
        if (Build.VERSION.SDK_INT >= 28) {
            name.setAccessibilityHeading(true);
            panel.setAccessibilityPaneTitle(title);
        }
        panel.addView(name, new LinearLayout.LayoutParams(-1, -2));
        ScrollView options = new ScrollView(this) {
            @Override
            protected void onMeasure(int width, int height) {
                int maximum = dp(Math.round(getResources().getConfiguration().screenHeightDp * 0.62f));
                int offered = MeasureSpec.getMode(height) == MeasureSpec.UNSPECIFIED
                        ? maximum : Math.min(maximum, MeasureSpec.getSize(height));
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(offered, MeasureSpec.AT_MOST));
            }
        };
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int index = 0; index < entries.length; index++) {
            int option = index;
            Button button = quietButton(entries[index], () -> {
                dialog.dismiss();
                selected.accept(option);
            });
            button.setTextColor(controlText(R.color.ink));
            button.setTextSize(15);
            button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            list.addView(button, new LinearLayout.LayoutParams(-1, -2));
        }
        options.addView(list);
        panel.addView(options, new LinearLayout.LayoutParams(-1, -2));
        divider(panel);
        Button close = quietButton("关闭", dialog::dismiss);
        panel.addView(close, new LinearLayout.LayoutParams(-1, -2));
        dialog.setContentView(panel);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(ignored -> {
            if (previousFocus != null && previousFocus.isAttachedToWindow()
                    && !previousFocus.isInTouchMode() && resumed) previousFocus.requestFocus();
        });
        Window window = dialog.getWindow();
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.setGravity(Gravity.BOTTOM);
        window.setWindowAnimations(R.style.AppSheetTransitions);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.setTitle(title);
        dialog.show();
        window.setLayout(-1, -2);
    }

    private int pageGutter() {
        return getResources().getConfiguration().screenWidthDp <= 360 ? 12 : 16;
    }

    private void divider(LinearLayout container) {
        View line = new View(this);
        line.setBackgroundColor(getColor(R.color.line));
        container.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
    }

    protected Intent workspaceScreen(Class<? extends Activity> activity) {
        return new Intent(this, activity).putExtra("workspace_id", workspaceId())
                .putExtra("workspace_name", workspaceName());
    }

    protected void workspaceNavigation(String section) {
        if (!isWorkspaceRoot() || currentTab != null) return;
        currentTab = section;
        Button more = quietButton("更多", () -> startActivity(workspaceScreen(WorkspaceMoreActivity.class)));
        more.setMinWidth(dp(48));
        more.setMinimumWidth(dp(48));
        toolbar.addView(more);
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.setPadding(dp(8), dp(5), dp(8), dp(6));
        nav.setBackgroundColor(getColor(R.color.surface));
        navTab(nav, section, "tasks", "任务", IssueListActivity.class);
        navTab(nav, section, "chat", "对话", ChatActivity.class);
        inboxTab = navTab(nav, section, "inbox", "收件箱", InboxActivity.class);
        dock(nav);
        refreshInboxBadge();
    }

    protected void dock(View view) {
        divider(root);
        root.addView(view, new LinearLayout.LayoutParams(-1, -2));
    }

    private Button navTab(LinearLayout nav, String current, String key, String name,
                          Class<? extends Activity> destination) {
        boolean active = key.equals(current);
        Button control = quietButton(name, () -> {
            if (!active) switchWorkspaceTab(destination);
        });
        control.setTextSize(15);
        control.setPadding(0, dp(6), 0, dp(6));
        setFilterSelected(control, active);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMarginStart(dp(3));
        params.setMarginEnd(dp(3));
        nav.addView(control, params);
        return control;
    }

    protected void refreshInboxBadge() {
        Button tab = inboxTab;
        if (!resumed || tab == null || workspaceId().isEmpty()) return;
        int request = ++unreadRequest;
        NETWORK.execute(() -> {
            long count = inboxUnreadCount();
            runOnUiThread(() -> {
                if (resumed && tab == inboxTab && request == unreadRequest) showInboxBadge(tab, count);
            });
        });
    }

    private long inboxUnreadCount() {
        try {
            Object count = Api.object(api.get("/api/inbox/unread-count")).opt("count");
            return count instanceof Integer || count instanceof Long ? ((Number) count).longValue() : -1;
        } catch (Exception unavailable) {
            return -1;
        }
    }

    private void showInboxBadge(Button tab, long count) {
        if (count <= 0) {
            tab.setText("收件箱");
            tab.setContentDescription(null);
            return;
        }
        String label = "收件箱\n";
        SpannableString text = new SpannableString(label + (count > 99 ? "99+" : Long.toString(count)));
        text.setSpan(new RelativeSizeSpan(0.75f), label.length(), text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        tab.setText(text);
        tab.setContentDescription("收件箱，" + count + " 条未读通知");
    }

    private void switchWorkspaceTab(Class<? extends Activity> destination) {
        if (isFinishing()) return;
        Intent tab = workspaceScreen(destination).putExtra("workspace_root", true)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        // Older Android versions can apply a default transition when reordering an existing tab.
        startActivity(tab, ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle());
    }

    @Override
    public void onBackPressed() {
        if (currentTab != null) {
            if (!"tasks".equals(currentTab)) {
                switchWorkspaceTab(IssueListActivity.class);
                return;
            }
            if (moveTaskToBack(true)) return;
        }
        super.onBackPressed();
    }

    protected <T> void run(Callable<T> task, Consumer<T> success) {
        run(task, success, this::error);
    }

    protected <T> void run(Callable<T> task, Consumer<T> success, Consumer<Throwable> failure) {
        int generation = viewGeneration;
        if (loading != null) {
            pending++;
            loading.setVisibility(View.VISIBLE);
        }
        NETWORK.execute(() -> {
            T value;
            try {
                value = task.call();
            } catch (Exception exception) {
                deliver(generation, () -> failure.accept(exception));
                return;
            }
            deliver(generation, () -> success.accept(value));
        });
    }

    private void deliver(int generation, Runnable completion) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || generation != viewGeneration) return;
            if (loading != null && --pending <= 0) {
                pending = 0;
                loading.setVisibility(View.INVISIBLE);
            }
            completion.run();
        });
    }

    protected void error(Throwable failure) {
        String message = failure instanceof UnknownHostException || failure instanceof SocketTimeoutException
                ? "无法连接 iMultica。请确认手机已接入内网，再重试。"
                : failure.getMessage();
        if (message == null || message.trim().isEmpty()) message = "操作暂时无法完成，请重试。";
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("请求未完成")
                .setMessage(message).setPositiveButton("确定", null);
        if (failure instanceof Api.HttpError && ((Api.HttpError) failure).status == 401) {
            dialog.setNeutralButton("重新登录", (view, which) -> startActivityForResult(
                    new Intent(this, LoginActivity.class), REAUTHENTICATE));
        }
        dialog.show();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REAUTHENTICATE && result == RESULT_OK) {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        }
    }

    protected int dp(float densityIndependent) {
        return Math.round(densityIndependent * getResources().getDisplayMetrics().density);
    }
}
