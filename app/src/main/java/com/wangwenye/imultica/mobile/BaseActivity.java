package com.wangwenye.imultica.mobile;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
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

abstract class BaseActivity extends Activity {
    private static final ExecutorService NETWORK = Executors.newFixedThreadPool(4);
    private static final int REAUTHENTICATE = 57;
    protected LinearLayout body;
    protected ScrollView scroll;
    protected Api api;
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
        top.setMinimumHeight(dp(isWorkspaceRoot() && !backVisible ? 68 : 56));
        top.setPadding(dp(backVisible ? 4 : 18), dp(6), dp(18), dp(6));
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
        TextView name = label(title, isWorkspaceRoot() && !backVisible ? 25 : 21, R.color.ink);
        toolbarTitle = name;
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 28) name.setAccessibilityHeading(true);
        titleGroup.addView(name);
        top.addView(titleGroup, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(top, new LinearLayout.LayoutParams(-1, -2));
        loading = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        loading.setIndeterminate(true);
        loading.setIndeterminateTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        loading.setVisibility(View.INVISIBLE);
        root.addView(loading, new LinearLayout.LayoutParams(-1, dp(3)));
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(14), dp(16), dp(24));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    protected void focusPage() {
        root.setFocusableInTouchMode(true);
        root.requestFocus();
    }

    protected void toolbarAction(String title, Runnable action) {
        toolbar.addView(quietButton(title, action));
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
        view.setPadding(0, dp(16), 0, dp(6));
        body.addView(view, new LinearLayout.LayoutParams(-1, -2));
    }

    protected void text(String value) {
        TextView view = label(value, 15, R.color.ink);
        view.setTextIsSelectable(true);
        view.setPadding(dp(2), dp(7), dp(2), dp(7));
        body.addView(view, new LinearLayout.LayoutParams(-1, -2));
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
        entry.setTextColor(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{getColor(R.color.muted), getColor(primary ? R.color.on_accent : R.color.ink)}));
        GradientDrawable fill = shape(primary ? R.color.accent : R.color.surface,
                primary ? 0 : R.color.line, 13);
        entry.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(
                primary ? R.color.primary_ripple : R.color.ripple)), fill, null));
        entry.setOnClickListener(view -> action.run());
        return entry;
    }

    protected Button quietButton(String title, Runnable action) {
        Button entry = new Button(this, null, android.R.attr.borderlessButtonStyle);
        entry.setAllCaps(false);
        entry.setText(title);
        entry.setTextSize(14);
        entry.setMinHeight(dp(48));
        entry.setMinimumHeight(dp(48));
        entry.setMinWidth(0);
        entry.setPadding(dp(9), dp(6), dp(9), dp(6));
        entry.setTextColor(getColor(R.color.accent));
        if (action != null) entry.setOnClickListener(view -> action.run());
        return entry;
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
        card.setPadding(dp(15), dp(13), dp(15), dp(13));
        card.setBackground(shape(R.color.surface, R.color.line, 14));
        if (action != null) {
            card.setFocusable(true);
            card.setClickable(true);
            TypedValue ripple = new TypedValue();
            getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
            card.setForeground(getDrawable(ripple.resourceId));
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
        edit.setTextSize(16);
        edit.setHint(hint);
        edit.setSingleLine(!multiline);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        if (multiline) {
            edit.setMinLines(3);
            edit.setGravity(Gravity.TOP);
        }
        edit.setText(initial);
        body.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        return edit;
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
        View divider = new View(this);
        divider.setBackgroundColor(getColor(R.color.line));
        root.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        root.addView(view, new LinearLayout.LayoutParams(-1, -2));
    }

    private Button navTab(LinearLayout nav, String current, String key, String name,
                          Class<? extends Activity> destination) {
        boolean active = key.equals(current);
        Button control = quietButton(name, () -> {
            if (!active) switchWorkspaceTab(destination);
        });
        control.setSelected(active);
        control.setTextSize(15);
        control.setPadding(0, dp(6), 0, dp(6));
        control.setTextColor(getColor(active ? R.color.accent : R.color.muted));
        control.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
        GradientDrawable background = shape(active ? R.color.accent_soft : 0, 0, 14);
        control.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(R.color.ripple)),
                background, shape(R.color.surface, 0, 14)));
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
