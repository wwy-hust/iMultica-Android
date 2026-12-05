package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

public final class RunActivity extends BaseActivity {
    private String task;
    private String status;
    private String issue;
    private boolean actionPending;
    private boolean inTranscript;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        task = getIntent().getStringExtra("task_id");
        issue = getIntent().getStringExtra("issue_id");
        status = getIntent().getStringExtra("run_status");
        load();
    }

    private String path() {
        return "/api/tasks/" + Api.segment(task);
    }

    private void load() {
        if (actionPending) return;
        inTranscript = false;
        page("执行记录");
        button("刷新", this::load);
        if (task == null || task.isEmpty()) {
            text("缺少执行记录标识。");
            return;
        }
        if (issue == null || issue.isEmpty()) {
            showActions();
        } else {
            run(() -> Api.array(api.get("/api/issues/" + Api.segment(issue) + "/task-runs"), "tasks"), tasks -> {
                for (int i = 0; i < tasks.length(); i++) {
                    JSONObject item = tasks.optJSONObject(i);
                    if (!task.equals(Api.first(item, "id", "task_id"))) continue;
                    status = Api.first(item, "status");
                    break;
                }
                showActions();
            });
        }
        button("查看执行日志", this::transcript);
        if (issue != null && !issue.isEmpty()) {
            button("查看关联任务", () -> startActivity(workspaceScreen(IssueDetailActivity.class)
                    .putExtra("issue_id", issue)));
        }
    }

    private void showActions() {
        if (status == null || status.isEmpty()) return;
        heading(IssueText.runStatus(status));
        switch (status) {
            case "queued":
            case "pending":
            case "running":
                button("取消执行", () -> confirm("取消执行", "/cancel"));
                break;
            case "failed":
            case "cancelled":
            case "canceled":
            case "completed":
                button("重新执行", () -> confirm("重新执行", "/rerun"));
                break;
            default:
                break;
        }
    }

    private void transcript() {
        if (actionPending) return;
        inTranscript = true;
        page("执行日志");
        button("刷新日志", this::transcript);
        run(() -> Api.array(api.get(path() + "/messages"), "messages"), items -> {
            if (items.length() == 0) text("暂无执行日志。");
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.optJSONObject(index);
                String content = Api.first(item, "content", "output");
                String kind = Api.first(item, "type");
                String tool = Api.first(item, "tool");
                if (content.isEmpty() && !tool.isEmpty()) content = tool;
                if (content.isEmpty()) continue;
                heading(kind + "  " + IssueText.date(Api.first(item, "created_at")));
                text(content);
                if (item.optBoolean("output_truncated")) text("输出已截断。");
            }
        });
    }

    private void confirm(String title, String action) {
        new AlertDialog.Builder(this).setTitle(title + "？").setNegativeButton("返回", null)
                .setPositiveButton(title, (dialog, which) -> {
                    if (actionPending) return;
                    actionPending = true;
                    run(() -> api.send("POST", path() + action, new JSONObject()), value -> {
                        actionPending = false;
                        setResult(RESULT_OK);
                        String next = Api.first(Api.object(value), "id", "task_id");
                        if (action.equals("/rerun") && !next.isEmpty()) task = next;
                        String nextStatus = Api.first(Api.object(value), "status");
                        if (!nextStatus.isEmpty()) status = nextStatus;
                        load();
                    }, failure -> {
                        actionPending = false;
                        error(failure);
                    });
                }).show();
    }

    @Override
    public void onBackPressed() {
        if (actionPending) return;
        if (inTranscript) load();
        else super.onBackPressed();
    }
}
