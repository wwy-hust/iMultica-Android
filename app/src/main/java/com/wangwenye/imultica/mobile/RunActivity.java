package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;

public final class RunActivity extends BaseActivity {
    private static final Executor ACTIONS = Executors.newSingleThreadExecutor();
    private String task;
    private String issue;
    private String agentName;
    private String receipt = "";
    private PendingAction actionPending;
    private boolean inTranscript;
    private boolean changed;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        task = getIntent().getStringExtra("task_id");
        issue = getIntent().getStringExtra("issue_id");
        agentName = getIntent().getStringExtra("run_agent_name");
        if (state != null) {
            task = state.getString("task", task);
            receipt = state.getString("receipt", "");
            changed = state.getBoolean("changed");
            if (changed) setResult(RESULT_OK);
        }
        Object retained = getLastNonConfigurationInstance();
        if (retained instanceof PendingAction) {
            page("执行详情");
            text("正在确认执行操作…");
            watch((PendingAction) retained);
        } else if (state != null && state.getBoolean("in_transcript")) {
            transcript();
        } else {
            load();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putString("task", task);
        state.putString("receipt", actionPending == null ? receipt : "执行操作结果待确认");
        state.putBoolean("in_transcript", inTranscript);
        state.putBoolean("changed", changed);
        super.onSaveInstanceState(state);
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return actionPending;
    }

    private String path() {
        return "/api/tasks/" + Api.segment(task);
    }

    private void load() {
        if (actionPending != null) return;
        inTranscript = false;
        page("执行详情");
        button("刷新", this::load);
        if (!receipt.isEmpty()) text(receipt);
        if (task == null || task.isEmpty()) {
            text("缺少执行记录标识。");
            return;
        }
        if (issue == null || issue.isEmpty()) {
            text("可查看这次执行的日志。");
            primaryButton("查看执行日志", this::transcript);
            return;
        }
        run(() -> IssueContext.entries(api.get("/api/issues/" + Api.segment(issue) + "/task-runs",
                "view", "timeline"), "tasks", "runs"), tasks -> {
            for (int i = 0; i < tasks.length(); i++) {
                JSONObject item = tasks.optJSONObject(i);
                if (!task.equals(IssueContext.runId(item))) continue;
                if (IssueContext.canShowRun(item)) showRun(item);
                else text("此执行记录不可查看。");
                return;
            }
            text(receipt.isEmpty() ? "当前列表中没有这条执行记录。" : "执行记录暂未更新，可稍后刷新。");
        }, failure -> {
            if (isRestricted(failure)) text("此执行记录不可查看。");
            else error(failure);
        });
        button("查看关联任务", () -> startActivity(workspaceScreen(IssueDetailActivity.class)
                .putExtra("issue_id", issue)));
    }

    private void showRun(JSONObject record) {
        String status = Api.first(record, "status");
        heading(IssueContext.runState(status));
        String name = IssueContext.agentName(record);
        if (name.isEmpty()) name = agentName;
        if (name != null && !name.isEmpty()) text("智能体 · " + name);
        String time = IssueText.date(IssueContext.runTime(record));
        if (!time.isEmpty()) text(time);
        primaryButton("查看执行日志", this::transcript);
        if (IssueContext.isActive(status)) {
            button("取消执行", () -> confirm(false));
        } else if ("failed".equals(status) || "cancelled".equals(status)
                || "canceled".equals(status) || "completed".equals(status)) {
            button("重新执行", () -> confirm(true));
        }
    }

    private void transcript() {
        if (actionPending != null || task == null || task.isEmpty()) return;
        inTranscript = true;
        page("执行日志");
        button("刷新日志", this::transcript);
        run(() -> IssueContext.entries(api.get(path() + "/messages"), "messages"), items -> {
            boolean visible = false;
            for (int index = 0; index < items.length(); index++) {
                JSONObject item = items.optJSONObject(index);
                if (item == null) continue;
                String kind = Api.first(item, "type");
                boolean hidden = item.optBoolean("details_hidden");
                String content = hidden ? "当前账号无法查看工具调用详情。" : Api.first(item, "content", "output");
                if (content.isEmpty()) content = Api.first(item, "tool");
                if (content.isEmpty()) continue;
                String date = IssueText.date(Api.first(item, "created_at"));
                heading(logKind(kind) + (date.isEmpty() ? "" : " · " + date));
                text(content);
                if (!hidden && item.optBoolean("output_truncated")) text("输出已截断。");
                visible = true;
            }
            if (!visible) text("暂无执行日志。");
        }, failure -> {
            if (isRestricted(failure)) text("此执行日志不可查看。");
            else error(failure);
        });
    }

    private static String logKind(String kind) {
        switch (kind) {
            case "text": return "智能体输出";
            case "tool_use": return "调用工具";
            case "tool_result": return "工具结果";
            case "error": return "执行错误";
            default: return "执行日志";
        }
    }

    private static boolean isRestricted(Throwable failure) {
        if (!(failure instanceof Api.HttpError)) return false;
        int code = ((Api.HttpError) failure).status;
        return code == 403 || code == 404;
    }

    private void confirm(boolean rerun) {
        if (actionPending != null) return;
        String label = rerun ? "重新执行" : "取消执行";
        new AlertDialog.Builder(this).setTitle(label + "？")
                .setMessage(rerun ? "服务会按权限和任务状态判断是否允许再次执行。" : "取消将影响当前这次执行。")
                .setNegativeButton("返回", null)
                .setPositiveButton(label, (dialog, which) -> apply(rerun)).show();
    }

    private void apply(boolean rerun) {
        if (actionPending != null) return;
        Api client = api;
        String endpoint = path() + (rerun ? "/rerun" : "/cancel");
        FutureTask<Object> result = new FutureTask<>(() -> client.send("POST", endpoint, new JSONObject()));
        PendingAction request = new PendingAction(rerun, result);
        ACTIONS.execute(result);
        watch(request);
    }

    private void watch(PendingAction request) {
        actionPending = request;
        run(() -> {
            try {
                return request.result.get();
            } catch (ExecutionException failure) {
                if (failure.getCause() instanceof Exception) throw (Exception) failure.getCause();
                throw failure;
            }
        }, value -> {
            actionPending = null;
            changed = true;
            setResult(RESULT_OK);
            JSONObject result = Api.object(value);
            String next = IssueContext.runId(result);
            if (request.rerun && !next.isEmpty()) task = next;
            String status = Api.first(result, "status");
            receipt = status.isEmpty() ? "执行操作已提交，状态待确认"
                    : (request.rerun ? "重新执行 · " : "取消请求 · ") + IssueContext.runState(status);
            load();
        }, failure -> {
            actionPending = null;
            int code = failure instanceof Api.HttpError ? ((Api.HttpError) failure).status : 0;
            if (code == 0 || code == 408 || code == 409 || code >= 500) {
                receipt = "执行操作结果待确认，请查看执行记录。";
            }
            load();
            error(failure);
        });
    }

    private static final class PendingAction {
        final boolean rerun;
        final FutureTask<Object> result;

        PendingAction(boolean rerun, FutureTask<Object> result) {
            this.rerun = rerun;
            this.result = result;
        }
    }

    @Override
    public void onBackPressed() {
        if (actionPending != null) return;
        if (inTranscript) load();
        else super.onBackPressed();
    }
}
