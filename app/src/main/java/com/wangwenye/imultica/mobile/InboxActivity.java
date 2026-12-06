package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Layout;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.regex.Pattern;

public final class InboxActivity extends BaseActivity {
    private static final int INBOX = 0;
    private static final int ARCHIVED = 1;
    private static final int SNOOZED = 2;
    private static final int ALL = 0;
    private static final int UNREAD = 1;
    private static final int ACTIONABLE = 2;
    private static final String[] SECTIONS = {"收件箱", "已归档", "稍后处理"};
    private static final String[] FILTERS = {"全部通知", "未读", "待我处理"};
    private static final int[] FILTER_ORDER = {UNREAD, ACTIONABLE, ALL};
    private static final Pattern TARGET_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");

    private int section = INBOX;
    private int filter = UNREAD;
    private String cursor;
    private String nextCursor = "";
    private JSONArray items;
    private LinearLayout feed;
    private LinearLayout statusPanel;
    private TextView status;
    private LinearLayout empty;
    private Button retry;
    private final Button[] filters = new Button[FILTERS.length];
    private boolean loading;
    private boolean stale;
    private boolean applying;
    private boolean openingRun;
    private int runLookup;
    private int restoreScroll;
    private int inboxScroll;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            section = state.getInt("section");
            int defaultFilter = state.containsKey("unread") && !state.getBoolean("unread") ? ALL : UNREAD;
            filter = state.getInt("filter", defaultFilter);
            cursor = state.getString("cursor");
            restoreScroll = state.getInt("scroll");
            inboxScroll = state.getInt("inbox_scroll");
        }
        show();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putInt("section", section);
        state.putInt("filter", filter);
        state.putString("cursor", cursor);
        state.putInt("scroll", items == null ? restoreScroll : scroll.getScrollY());
        state.putInt("inbox_scroll", inboxScroll);
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onPause() {
        openingRun = false;
        runLookup++;
        super.onPause();
    }

    private void show() {
        loading = false;
        stale = false;
        openingRun = false;
        empty = null;
        items = null;
        nextCursor = "";
        page(SECTIONS[section], section != INBOX || !isWorkspaceRoot());
        toolbarOverflow("收件箱选项", this::showOptions);
        if (section == INBOX) workspaceNavigation("inbox");
        if (section == INBOX) addFilters();
        statusPanel = new LinearLayout(this);
        statusPanel.setOrientation(LinearLayout.VERTICAL);
        statusPanel.setPadding(dp(12), dp(8), dp(12), dp(8));
        statusPanel.setBackground(shape(R.color.surface, R.color.line, 12));
        statusPanel.setVisibility(View.GONE);
        status = label("", 14, R.color.muted);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusPanel.addView(status, new LinearLayout.LayoutParams(-1, -2));
        retry = quietButton("重试", this::refresh);
        retry.setVisibility(View.GONE);
        statusPanel.addView(retry, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams panelSize = new LinearLayout.LayoutParams(-1, -2);
        panelSize.bottomMargin = dp(8);
        body.addView(statusPanel, panelSize);
        feed = new LinearLayout(this);
        feed.setOrientation(LinearLayout.VERTICAL);
        body.addView(feed, new LinearLayout.LayoutParams(-1, -2));
        refresh();
    }

    private void addFilters() {
        LinearLayout strip = new LinearLayout(this);
        strip.setBaselineAligned(false);
        android.content.res.Configuration configuration = getResources().getConfiguration();
        boolean compact = configuration.screenWidthDp <= 360 || configuration.fontScale >= 1.35f;
        for (int selection : FILTER_ORDER) {
            Button button = quietButton(FILTERS[selection], () -> selectFilter(selection));
            filters[selection] = button;
            button.setPadding(dp(3), dp(6), dp(3), dp(6));
            button.setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED);
            if (compact) {
                button.setLetterSpacing(0f);
                button.setMinimumWidth(dp(48));
            }
            LinearLayout.LayoutParams size = compact && selection == UNREAD
                    ? new LinearLayout.LayoutParams(-2, -1) : new LinearLayout.LayoutParams(0, -1, 1);
            if (selection != ALL) size.setMarginEnd(dp(4));
            strip.addView(button, size);
        }
        LinearLayout.LayoutParams stripSize = new LinearLayout.LayoutParams(-1, -2);
        stripSize.bottomMargin = dp(8);
        body.addView(strip, stripSize);
        updateFilters();
    }

    private void selectFilter(int selection) {
        if (filter == selection) return;
        filter = selection;
        updateFilters();
        renderFeed(0);
    }

    private void updateFilters() {
        for (int i = 0; i < filters.length; i++) {
            setFilterSelected(filters[i], filter == i);
        }
    }

    private void showOptions() {
        ArrayList<String> actions = new ArrayList<>();
        ArrayList<Runnable> handlers = new ArrayList<>();
        actions.add("刷新");
        handlers.add(this::refresh);
        if (section != INBOX) {
            actions.add("返回收件箱");
            handlers.add(() -> openSection(INBOX, null));
        }
        if (section != ARCHIVED) {
            actions.add("已归档");
            handlers.add(() -> openSection(ARCHIVED, null));
        }
        if (section != SNOOZED) {
            actions.add("稍后处理");
            handlers.add(() -> openSection(SNOOZED, null));
        }
        if (section == INBOX) {
            actions.add("全部标为已读");
            handlers.add(() -> new AlertDialog.Builder(this).setTitle("全部标为已读？")
                    .setNegativeButton("返回", null).setPositiveButton("标为已读",
                            (dialog, which) -> apply("/mark-all-read", new JSONObject())).show());
        }
        actions.add("通知偏好");
        handlers.add(() -> startActivity(workspaceScreen(NotificationActivity.class)));
        options("收件箱选项", actions, handlers);
    }

    private void openSection(int destination, String pageCursor) {
        if (applying) return;
        if (section == INBOX) inboxScroll = items == null ? restoreScroll : scroll.getScrollY();
        boolean changedSection = section != destination;
        section = destination;
        cursor = pageCursor;
        restoreScroll = destination == INBOX ? inboxScroll : 0;
        show();
        if (changedSection) animatePageChange();
    }

    private void refresh() {
        if (loading || applying) return;
        loading = true;
        if (items == null) setStatus("正在载入通知…");
        retry.setVisibility(View.GONE);
        int requestedSection = section;
        String requestedCursor = cursor;
        run(() -> fetch(requestedSection, requestedCursor), result -> {
            loading = false;
            int offset = items == null ? restoreScroll : scroll.getScrollY();
            boolean changed = items == null || !items.toString().equals(result.items.toString())
                    || !nextCursor.equals(result.next);
            items = result.items;
            nextCursor = result.next;
            restoreScroll = 0;
            stale = false;
            setStatus("");
            if (changed) renderFeed(offset);
            else if (empty != null) empty.setVisibility(View.VISIBLE);
        }, failure -> {
            loading = false;
            int code = failure instanceof Api.HttpError ? ((Api.HttpError) failure).status : 0;
            if (code == 401 || code == 403) {
                items = null;
                feed.removeAllViews();
                empty = null;
                setStatus(code == 401 ? "登录已失效。" : "当前账号无法访问此收件箱。");
                if (code == 401) error(failure);
            } else {
                stale = items != null;
                if (empty != null) empty.setVisibility(View.GONE);
                setStatus(items == null ? "通知暂时无法载入。" : "通知暂时无法更新，正在显示上次结果。");
            }
            retry.setVisibility(View.VISIBLE);
        });
    }

    private InboxPage fetch(int requestedSection, String requestedCursor) throws Exception {
        Object value;
        if (requestedSection == ARCHIVED) {
            value = api.get("/api/inbox/archived/page", "cursor", requestedCursor, "limit", "50");
        } else {
            value = api.get(requestedSection == SNOOZED ? "/api/inbox/snoozed" : "/api/inbox");
        }
        JSONObject payload = value instanceof JSONObject ? (JSONObject) value : null;
        JSONArray rows = payload == null ? null : payload.optJSONArray("items");
        if (requestedSection != ARCHIVED && value instanceof JSONArray) rows = (JSONArray) value;
        if (rows == null) throw new IOException("无法识别收件箱响应。");
        for (int index = 0; index < rows.length(); index++) {
            JSONObject item = rows.optJSONObject(index);
            if (item == null) throw new IOException("无法识别通知条目。");
        }
        String next = payload != null && payload.optBoolean("has_more") ? Api.first(payload, "next_cursor") : "";
        return new InboxPage(rows, next);
    }

    private void setStatus(String value) {
        status.setText(value);
        statusPanel.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void renderFeed(int offset) {
        if (items == null) return;
        feed.removeAllViews();
        empty = null;
        int count = 0;
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.optJSONObject(index);
            String itemWorkspace = Api.first(item, "workspace_id");
            if (!itemWorkspace.isEmpty() && !itemWorkspace.equals(workspaceId())) continue;
            if (section == INBOX && !matchesFilter(item)) continue;
            if (section == SNOOZED) addSnoozed(item);
            else addNotification(item);
            count++;
        }
        if (count == 0) {
            String message;
            if (section == ARCHIVED) message = "暂无已归档通知。";
            else if (section == SNOOZED) message = "暂无稍后处理的任务。";
            else if (filter == UNREAD) message = "暂无未读通知。";
            else if (filter == ACTIONABLE) message = "暂无待处理通知。";
            else message = "这里还没有通知。";
            empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setPadding(dp(12), dp(14), dp(12), dp(8));
            empty.setBackground(shape(R.color.surface, R.color.line, 12));
            empty.addView(label(message, 15, R.color.muted));
            if (section == INBOX && filter != ALL) {
                empty.addView(quietButton("查看全部通知", () -> selectFilter(ALL)),
                        new LinearLayout.LayoutParams(-2, -2));
            }
            empty.setVisibility(stale ? View.GONE : View.VISIBLE);
            feed.addView(empty);
        }
        if (section == ARCHIVED) {
            if (!nextCursor.isEmpty()) feed.addView(quietButton("下一页", () -> openSection(ARCHIVED, nextCursor)));
            if (cursor != null) feed.addView(quietButton("回到第一页", () -> openSection(ARCHIVED, null)));
        }
        ScrollView expected = scroll;
        expected.post(() -> {
            if (scroll == expected) expected.scrollTo(0, offset);
        });
    }

    private boolean matchesFilter(JSONObject item) {
        if (item.optBoolean("archived")) return false;
        if (filter == UNREAD) return Boolean.FALSE.equals(item.opt("read"));
        if (filter == ACTIONABLE) return actionable(item);
        return true;
    }

    private static boolean actionable(JSONObject item) {
        if (!"action_required".equals(Api.first(item, "severity"))) return false;
        switch (Api.first(item, "type")) {
            case "app_action_requested":
            case "app_action_reminder":
            case "app_connect_requested":
            case "review_requested":
            case "task_failed":
            case "agent_blocked":
                return true;
            default:
                return false;
        }
    }

    private void addNotification(JSONObject item) {
        String id = targetId(item, "id");
        String issue = targetId(item, "issue_id");
        String title = notificationTitle(item, issue);
        String issueTitle = Api.first(item, "issue_title");
        if (issueTitle.isEmpty() && !issue.isEmpty()) {
            issueTitle = Api.first(item, "title");
        }
        if (issueTitle.equals(title)) issueTitle = "";
        String task = taskLabel(Api.first(item, "issue_identifier"), issueTitle);
        String description = task.isEmpty() ? title : title + " · " + task;
        boolean archived = section == ARCHIVED;
        boolean unread = Boolean.FALSE.equals(item.opt("read"));
        ArrayList<String> metadata = new ArrayList<>();
        if (unread) metadata.add("未读");
        if (actionable(item)) metadata.add("待处理");
        String time = IssueText.date(Api.first(item, "created_at"));
        if (!time.isEmpty()) metadata.add(time);
        String preview = Api.first(item, "body");
        if (preview.equals(title) || preview.equals(issueTitle) || preview.equals(task)) preview = "";
        addEventRow(title, preview, task, TextUtils.join(" · ", metadata), description, unread,
                () -> openNotification(item, description, issue),
                id.isEmpty() ? null : () -> showItemOptions(item, description, id, issue, archived));
    }

    private void addSnoozed(JSONObject item) {
        String issue = targetId(item, "issue_id");
        String id = targetId(item, "item_id");
        String task = taskLabel(Api.first(item, "issue_identifier"), Api.first(item, "issue_title"));
        String title = "稍后处理";
        String description = task.isEmpty() ? title : title + " · " + task;
        String time = IssueText.date(Api.first(item, "snoozed_until"));
        addEventRow(title, "", task, time.isEmpty() ? "" : "恢复时间 · " + time, description, false,
                () -> openNotification(item, description, issue), id.isEmpty() ? null : () ->
                        new AlertDialog.Builder(this).setTitle(description)
                                .setItems(new String[]{"移回收件箱"}, (dialog, which) ->
                                        apply("/" + id + "/unsnooze", new JSONObject()))
                                .setNegativeButton("返回", null).show());
    }

    private static String taskLabel(String identifier, String title) {
        if (identifier.isEmpty() || identifier.equals(title)) return title;
        if (title.isEmpty()) return identifier;
        return identifier + "  " + title;
    }

    private void addEventRow(String title, String preview, String task, String metadata, String description,
                             boolean unread, Runnable open, Runnable showActions) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.TOP);
        row.setBaselineAligned(false);
        row.setBackgroundColor(getColor(R.color.surface));
        LinearLayout main = new LinearLayout(this);
        main.setOrientation(LinearLayout.VERTICAL);
        main.setPadding(dp(12), dp(12), showActions == null ? dp(12) : dp(4), dp(12));
        main.setMinimumHeight(dp(48));
        main.setFocusable(true);
        main.setOnClickListener(view -> open.run());
        TypedValue ripple = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true) && ripple.resourceId != 0) {
            main.setForeground(getDrawable(ripple.resourceId));
        }
        TextView name = label(title, 16, unread ? R.color.accent : R.color.ink);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        main.addView(name);
        if (!preview.isEmpty()) {
            addEventText(main, preview, 14, R.color.ink, 2);
        }
        if (!task.isEmpty()) addEventText(main, task, 13, R.color.muted, 2);
        if (!metadata.isEmpty()) addEventText(main, metadata, 12, R.color.muted, 0);
        row.addView(main, new LinearLayout.LayoutParams(0, -2, 1));
        if (showActions != null) {
            Button options = quietButton("⋯", showActions);
            options.setTextSize(20);
            options.setPadding(0, 0, 0, 0);
            options.setContentDescription("通知选项 · " + description);
            row.addView(options, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        if (feed.getChildCount() != 0) {
            View divider = new View(this);
            divider.setBackgroundColor(getColor(R.color.line));
            feed.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        }
        feed.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void addEventText(LinearLayout target, String text, int size, int color, int maxLines) {
        TextView view = label(text, size, color);
        view.setPadding(0, dp(4), 0, 0);
        if (maxLines > 0) {
            view.setMaxLines(maxLines);
            view.setEllipsize(TextUtils.TruncateAt.END);
        }
        target.addView(view);
    }

    private static String notificationTitle(JSONObject item, String issue) {
        switch (Api.first(item, "type")) {
            case "new_comment":
            case "doc_comment": return "收到回复";
            case "mentioned":
            case "doc_mentioned": return "有人提及你";
            case "task_failed": return "执行失败";
            case "task_completed":
            case "agent_completed": return "执行完成";
            case "agent_blocked": return "执行受阻";
            case "review_requested": return "审核请求";
            case "app_action_requested":
            case "app_action_reminder": return "操作确认请求";
            case "app_connect_requested": return "应用连接请求";
            case "issue_assigned": return "任务指派";
            case "status_changed": return "任务状态变更";
            case "reaction_added": return "收到回应";
            default:
                String title = Api.first(item, "title");
                String task = Api.first(item, "issue_title");
                if (title.isEmpty() || title.equals(task) || (!issue.isEmpty() && task.isEmpty())) return "通知";
                return title;
        }
    }

    private void openNotification(JSONObject item, String title, String issue) {
        if (openingRun) return;
        if (issue.isEmpty()) {
            String summary = Api.first(item, "body");
            new AlertDialog.Builder(this).setTitle(title)
                    .setMessage(summary.isEmpty() ? "此通知没有可打开的任务。" : summary)
                    .setPositiveButton("关闭", null).show();
            return;
        }
        Intent intent = workspaceScreen(IssueDetailActivity.class).putExtra("issue_id", issue);
        JSONObject details = item.optJSONObject("details");
        String comment = targetId(details, "comment_id");
        if (!comment.isEmpty()) {
            intent.putExtra(IssueDetailActivity.INBOX_ANCHOR, "comment/" + comment);
        } else if ("task_failed".equals(Api.first(item, "type"))) {
            String run = targetId(details, "task_id", "failed_task_id");
            if (!run.isEmpty()) {
                openVerifiedRun(issue, run, intent);
                return;
            }
        }
        startActivity(intent);
    }

    private void openVerifiedRun(String issue, String task, Intent fallback) {
        openingRun = true;
        int request = ++runLookup;
        fallback.putExtra(IssueDetailActivity.INBOX_ANCHOR, "run/" + task);
        run(() -> runStatusForIssue(issue, task), status -> {
            if (request != runLookup) return;
            openingRun = false;
            startActivity(status.isEmpty() ? fallback : workspaceScreen(RunActivity.class)
                    .putExtra("task_id", task).putExtra("issue_id", issue).putExtra("run_status", status));
        }, failure -> {
            if (request != runLookup) return;
            openingRun = false;
            startActivity(fallback);
        });
    }

    private String runStatusForIssue(String issue, String task) throws Exception {
        JSONArray runs = Api.array(api.get("/api/issues/" + Api.segment(issue) + "/task-runs",
                "view", "timeline"), "tasks", "runs");
        for (int index = 0; index < runs.length(); index++) {
            JSONObject run = runs.optJSONObject(index);
            if (run == null || run.optBoolean("restricted") || !task.equals(Api.first(run, "id", "task_id"))) continue;
            String parent = Api.first(run, "issue_id");
            if (parent.isEmpty() || issue.equals(parent)) return Api.first(run, "status");
        }
        return "";
    }

    private static String targetId(JSONObject item, String... keys) {
        if (item == null) return "";
        for (String key : keys) {
            Object value = item.opt(key);
            if (value instanceof String && TARGET_ID.matcher((String) value).matches()) return (String) value;
        }
        return "";
    }

    private void showItemOptions(JSONObject item, String title, String id, String issue, boolean archived) {
        ArrayList<String> actions = new ArrayList<>();
        ArrayList<Runnable> handlers = new ArrayList<>();
        boolean read = Boolean.TRUE.equals(item.opt("read"));
        actions.add(read ? "标为未读" : "标为已读");
        handlers.add(() -> apply("/" + id + (read ? "/unread" : "/read"), new JSONObject()));
        actions.add(archived ? "移回收件箱" : "归档");
        handlers.add(() -> apply("/" + id + (archived ? "/unarchive" : "/archive"), new JSONObject()));
        if (!archived && !issue.isEmpty()) {
            actions.add("稍后处理");
            handlers.add(() -> snooze(id));
        }
        options(title, actions, handlers);
    }

    private void options(String title, ArrayList<String> actions, ArrayList<Runnable> handlers) {
        showActionSheet(title, actions.toArray(new String[0]), which -> handlers.get(which).run());
    }

    private void snooze(String id) {
        long[] hours = {1, 24, 72};
        new AlertDialog.Builder(this).setTitle("多久后提醒？")
                .setItems(new String[]{"1 小时", "1 天", "3 天"}, (dialog, which) -> {
                    JSONObject data = new JSONObject();
                    try {
                        data.put("until", Instant.now().truncatedTo(ChronoUnit.SECONDS)
                                .plus(hours[which], ChronoUnit.HOURS).toString());
                    } catch (org.json.JSONException failure) {
                        error(failure);
                        return;
                    }
                    apply("/" + id + "/snooze", data);
                }).setNegativeButton("返回", null).show();
    }

    private void apply(String path, JSONObject data) {
        if (applying || loading) return;
        applying = true;
        run(() -> api.send("POST", "/api/inbox" + path, data), ignored -> {
            applying = false;
            refreshInboxBadge();
            refresh();
        }, failure -> {
            applying = false;
            error(failure);
        });
    }

    @Override
    public void onBackPressed() {
        if (applying) return;
        if (section != INBOX) openSection(INBOX, null);
        else super.onBackPressed();
    }

    private static final class InboxPage {
        final JSONArray items;
        final String next;

        InboxPage(JSONArray items, String next) {
            this.items = items;
            this.next = next;
        }
    }
}
