package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;

public final class InboxActivity extends BaseActivity {
    private static final String[] SECTIONS = {"收件箱", "已归档", "稍后处理"};
    private int section;
    private boolean unreadOnly;
    private boolean applying;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            unreadOnly = state.getBoolean("unread");
            section = state.getInt("section");
        }
        load(null);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("unread", unreadOnly);
        state.putInt("section", section);
        super.onSaveInstanceState(state);
    }

    private void load(String cursor) {
        if (applying) return;
        page(SECTIONS[section]);
        workspaceNavigation("inbox");
        button("切换收件箱视图", () -> new AlertDialog.Builder(this).setTitle("收件箱视图")
                .setSingleChoiceItems(SECTIONS, section, (dialog, which) -> {
                    dialog.dismiss();
                    section = which;
                    load(null);
                }).setNegativeButton("返回", null).show());
        button("刷新", () -> load(null));
        button("通知偏好", () -> startActivity(workspaceScreen(NotificationActivity.class)));
        switch (section) {
            case 1:
                run(() -> Api.object(api.get("/api/inbox/archived/page", "cursor", cursor, "limit", "50")), page -> {
                    showItems(Api.array(page, "items"), true);
                    String next = Api.first(page, "next_cursor");
                    if (page.optBoolean("has_more") && !next.isEmpty()) {
                        button("下一页", () -> load(next));
                    }
                    if (cursor != null) button("回到第一页", () -> load(null));
                });
                break;
            case 2:
                run(() -> Api.array(api.get("/api/inbox/snoozed"), "items"), this::showSnoozed);
                break;
            default:
                button(unreadOnly ? "显示全部通知" : "只显示未读", () -> {
                    unreadOnly = !unreadOnly;
                    load(null);
                });
                button("全部标为已读", () -> new AlertDialog.Builder(this).setTitle("全部标为已读？")
                        .setNegativeButton("返回", null).setPositiveButton("标为已读",
                                (dialog, which) -> apply("/mark-all-read", new JSONObject())).show());
                run(() -> Api.array(api.get("/api/inbox"), "items"), items -> showItems(items, false));
        }
    }

    private void showItems(JSONArray items, boolean archived) {
        int count = 0;
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.optJSONObject(index);
            if (item == null) continue;
            boolean unread = !item.optBoolean("read");
            if (!archived && unreadOnly && !unread) continue;
            String title = Api.first(item, "title", "issue_identifier");
            String detail = Api.first(item, "body", "issue_identifier");
            row(title.isEmpty() ? "通知" : title, (unread ? "未读　" : "") + detail, () -> open(item, archived));
            count++;
        }
        if (count == 0) text(!archived && unreadOnly ? "暂无未读通知。" : "这里还没有通知。");
    }

    private void open(JSONObject item, boolean archived) {
        String title = Api.first(item, "title", "issue_identifier");
        String id = Api.segment(Api.first(item, "id"));
        String issue = Api.first(item, "issue_id");
        ArrayList<String> actions = new ArrayList<>();
        ArrayList<Runnable> handlers = new ArrayList<>();
        if (!issue.isEmpty()) {
            actions.add("查看任务");
            handlers.add(() -> openIssue(issue));
        }
        boolean read = item.optBoolean("read");
        actions.add(read ? "标为未读" : "标为已读");
        handlers.add(() -> apply("/" + id + (read ? "/unread" : "/read"), new JSONObject()));
        actions.add(archived ? "移回收件箱" : "归档");
        handlers.add(() -> apply("/" + id + (archived ? "/unarchive" : "/archive"), new JSONObject()));
        if (!archived && !issue.isEmpty()) {
            actions.add("稍后处理");
            handlers.add(() -> snooze(id));
        }
        new AlertDialog.Builder(this).setTitle(title.isEmpty() ? "通知" : title)
                .setItems(actions.toArray(new String[0]), (dialog, which) -> handlers.get(which).run())
                .setNegativeButton("返回", null).show();
    }

    private void showSnoozed(JSONArray items) {
        if (items.length() == 0) text("暂无稍后处理的任务。");
        for (int index = 0; index < items.length(); index++) {
            JSONObject item = items.optJSONObject(index);
            String issue = Api.first(item, "issue_id");
            String id = Api.segment(Api.first(item, "item_id"));
            if (issue.isEmpty() || id.isEmpty()) continue;
            String title = Api.first(item, "issue_title", "issue_identifier");
            row(title, "恢复时间  " + IssueText.date(Api.first(item, "snoozed_until")), () ->
                    new AlertDialog.Builder(this).setTitle(title)
                            .setItems(new String[]{"查看任务", "移回收件箱"}, (dialog, which) -> {
                                if (which == 0) openIssue(issue);
                                else apply("/" + id + "/unsnooze", new JSONObject());
                            }).setNegativeButton("返回", null).show());
        }
    }

    private void openIssue(String issue) {
        startActivity(workspaceScreen(IssueDetailActivity.class).putExtra("issue_id", issue));
    }

    private void snooze(String id) {
        long[] hours = {1, 24, 72};
        new AlertDialog.Builder(this).setTitle("多久后提醒？")
                .setItems(new String[]{"1 小时", "1 天", "3 天"}, (dialog, which) -> {
                    JSONObject body = new JSONObject();
                    try {
                        body.put("until", Instant.now().truncatedTo(ChronoUnit.SECONDS)
                                .plus(hours[which], ChronoUnit.HOURS).toString());
                    } catch (org.json.JSONException failure) {
                        error(failure);
                        return;
                    }
                    apply("/" + id + "/snooze", body);
                }).setNegativeButton("返回", null).show();
    }

    private void apply(String path, JSONObject data) {
        if (applying) return;
        applying = true;
        run(() -> api.send("POST", "/api/inbox" + path, data), ignored -> {
            applying = false;
            load(null);
        }, failure -> {
            applying = false;
            error(failure);
        });
    }
}
