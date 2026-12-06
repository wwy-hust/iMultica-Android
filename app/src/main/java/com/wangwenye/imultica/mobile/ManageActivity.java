package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

public final class ManageActivity extends BaseActivity {
    private static final String[] PROJECT_STATUS = {"planned", "in_progress", "paused", "completed", "cancelled"};
    private static final String[] PROJECT_PRIORITY = {"none", "low", "medium", "high", "urgent"};

    private enum Section {
        AGENTS("agents", "智能体", "/api/agents"),
        RUNTIMES("runtimes", "运行时", "/api/runtimes"),
        PROJECTS("projects", "项目", "/api/projects"),
        SQUADS("squads", "小队", "/api/squads"),
        SKILLS("skills", "技能", "/api/skills"),
        AUTOPILOTS("autopilots", "自动化", "/api/autopilots"),
        WORKFLOWS("workflows", "工作流", "/api/issue-workflows"),
        MEMBERS("members", "成员", "");

        final String key;
        final String label;
        final String endpoint;

        Section(String key, String label, String endpoint) {
            this.key = key;
            this.label = label;
            this.endpoint = endpoint;
        }

        static Section fromKey(String key) {
            for (Section section : values()) {
                if (section.key.equals(key)) return section;
            }
            return null;
        }
    }

    private Section entry;
    private Section section;
    private String detailId = "";
    private Runnable backAction;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        entry = Section.fromKey(getIntent().getStringExtra("section"));
        if (state == null) {
            if (entry == null) showMenu();
            else showList(entry);
            return;
        }
        Section previous = Section.fromKey(state.getString("section"));
        String id = state.getString("detail", "");
        if (previous == null) showMenu();
        else if (id.isEmpty()) showList(previous);
        else showDetail(previous, id);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (section != null) state.putString("section", section.key);
        state.putString("detail", detailId);
    }

    @Override
    public void onBackPressed() {
        if (backAction == null) super.onBackPressed();
        else navigate(backAction);
    }

    private void navigate(Runnable target) {
        target.run();
        animatePageChange();
    }

    private void openPage(String title, Runnable back) {
        backAction = back;
        page(title);
    }

    private void showMenu() {
        section = null;
        detailId = "";
        openPage("工作区管理", null);
        heading("协作");
        sectionLink(Section.PROJECTS, "项目进度与任务");
        sectionLink(Section.MEMBERS, "工作区成员与角色");
        sectionLink(Section.SQUADS, "小队与成员分工");
        heading("智能体与运行");
        sectionLink(Section.AGENTS, "可指派的执行对象");
        sectionLink(Section.RUNTIMES, "执行设备与并发");
        sectionLink(Section.SKILLS, "工作区技能");
        heading("流程");
        sectionLink(Section.WORKFLOWS, "任务状态与执行规则");
        sectionLink(Section.AUTOPILOTS, "自动化与运行记录");
    }

    private void sectionLink(Section selected, String subtitle) {
        row(selected.label, subtitle, () -> navigate(() -> showList(selected)));
    }

    private void showList(Section selected) {
        section = selected;
        detailId = "";
        openPage(selected.label, entry == selected ? null : this::showMenu);
        toolbarAction("刷新", () -> showList(selected));
        if (selected == Section.AGENTS) primaryButton("新建智能体", this::createAgent);
        if (selected == Section.PROJECTS) primaryButton("新建项目", () -> editProject(null));
        TextView status = loadingText("正在载入" + selected.label + "…");
        run(() -> getList(selected), rows -> {
            body.removeView(status);
            if (rows.length() == 0) statePanel("暂无" + selected.label, "", null, null);
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                String name = displayName(selected, row);
                String subtitle = describe(selected, row);
                String id = get(row, "id");
                Runnable action = id.isEmpty() || selected == Section.MEMBERS
                        ? null : () -> navigate(() -> showDetail(selected, id));
                row(name, subtitle, action);
            }
        }, failure -> displayFailure(status, "无法载入" + selected.label, () -> showList(selected), failure));
    }

    private JSONArray getList(Section selected) throws Exception {
        if (selected == Section.MEMBERS) return requestList(membersPath(), "members");
        if (selected == Section.AGENTS || selected == Section.PROJECTS) {
            return requestList(selected.endpoint, selected.key, "include_archived", "true");
        }
        return requestList(selected.endpoint, selected.key);
    }

    private void showDetail(Section selected, String id) {
        section = selected;
        detailId = id;
        openPage(selected.label, () -> showList(selected));
        TextView status = loadingText("正在载入详情…");
        run(() -> fetchDetail(selected, id), row -> {
            body.removeView(status);
            heading(displayName(selected, row));
            present(describe(selected, row));
            field("说明", get(row, "description"));
            String path = selected.endpoint + "/" + Uri.encode(id);
            switch (selected) {
                case AGENTS:
                    field("模型", get(row, "model"));
                    field("连接状态", row.has("runtime_bound") && !row.optBoolean("runtime_bound")
                            ? "未绑定运行时" : status(get(row, "runtime_availability")));
                    field("智能体指令", get(row, "instructions"));
                    primaryButton("编辑智能体", () -> editAgent(row, ""));
                    heading("相关内容");
                    row("更换运行时", "", () -> chooseRuntime(runtime -> rebindAgent(id, runtime)));
                    row("近期运行", "", () -> navigate(() -> showRelated(selected, id, "近期运行",
                            path + "/tasks", "tasks", this::showAgentRun, "limit", "50")));
                    row("已配置技能", "", () -> navigate(() -> showRelated(selected, id, "已配置技能",
                            path + "/skills", "skills", skill -> row(get(skill, "name"), get(skill, "description"), null))));
                    break;
                case RUNTIMES:
                    field("执行位置", status(get(row, "runtime_mode")));
                    field("最近在线", date(row, "last_seen_at"));
                    String cap = get(row, "max_concurrent_tasks");
                    field("并发上限", cap.isEmpty() ? "不限" : cap);
                    field("可用范围", status(get(row, "visibility")));
                    primaryButton("编辑显示名称与并发", () -> editRuntime(row));
                    break;
                case PROJECTS:
                    field("开始日期", get(row, "start_date"));
                    field("截止日期", get(row, "due_date"));
                    field("可见范围", status(get(row, "visibility")));
                    if (row.has("issue_count")) field("任务数量", get(row, "issue_count"));
                    primaryButton("查看项目任务", () -> startActivity(workspaceScreen(IssueListActivity.class).putExtra("project_id", id)));
                    heading("项目管理");
                    row("编辑项目", "", () -> editProject(row));
                    row("项目资源", "", () -> navigate(() -> showRelated(selected, id, "项目资源",
                            path + "/resources", "resources", this::showResource)));
                    if ("private".equals(get(row, "visibility"))) {
                        row("项目成员", "", () -> navigate(() -> showRelated(selected, id, "项目成员",
                                path + "/members", "members", member -> row(displayName(Section.MEMBERS, member),
                                        status(get(member, "workspace_role")), null))));
                    }
                    break;
                case SQUADS:
                    field("小队指令", get(row, "instructions"));
                    primaryButton("小队成员", () -> navigate(() -> showSquadMembers(id)));
                    break;
                case SKILLS:
                    field("更新时间", date(row, "updated_at"));
                    present(get(row, "content"));
                    break;
                case AUTOPILOTS:
                    field("执行方式", status(get(row, "execution_mode")));
                    field("上次运行", date(row, "last_run_at"));
                    primaryButton("历史运行", () -> navigate(() -> showRelated(selected, id, "历史运行",
                            path + "/runs", "runs", this::showAutopilotRun, "limit", "50")));
                    break;
                case WORKFLOWS:
                    JSONArray steps = row.optJSONArray("steps");
                    if (steps != null) {
                        for (int i = 0; i < steps.length(); i++) {
                            JSONObject step = steps.optJSONObject(i);
                            if (step != null) field(status(get(step, "status_key")), get(step, "instructions"));
                        }
                    }
                    break;
                case MEMBERS:
                    break;
            }
        }, failure -> displayFailure(status, "无法载入详情", () -> showDetail(selected, id), failure));
    }

    private TextView loadingText(String message) {
        TextView status = label(message, 14, R.color.muted);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(status);
        return status;
    }

    private void displayFailure(TextView status, String title, Runnable retry, Throwable failure) {
        body.removeView(status);
        statePanel(title, "", "重试", retry);
        error(failure);
    }

    private JSONObject fetchDetail(Section selected, String id) throws Exception {
        if (selected != Section.RUNTIMES) {
            return requireObject(api.get(selected.endpoint + "/" + Uri.encode(id)));
        }
        JSONArray rows = getList(selected);
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (id.equals(get(row, "id"))) return row;
        }
        throw new IllegalStateException("运行时已移除或当前账号无权查看");
    }

    private void showRelated(Section parent, String id, String title, String path, String key,
                             Consumer<JSONObject> draw, String... query) {
        openPage(title, () -> showDetail(parent, id));
        Runnable retry = () -> showRelated(parent, id, title, path, key, draw, query);
        toolbarAction("刷新", retry);
        TextView status = loadingText("正在载入…");
        run(() -> requestList(path, key, query), rows -> {
            body.removeView(status);
            showRows(rows, draw);
        }, failure -> displayFailure(status, "暂时无法载入", retry, failure));
    }

    private void showSquadMembers(String id) {
        openPage("小队成员", () -> showDetail(Section.SQUADS, id));
        run(() -> {
            JSONArray members = requestList("/api/squads/" + Uri.encode(id) + "/members", "members");
            if (members.length() == 0) return new JSONArray[] {members, new JSONArray(), new JSONArray()};
            return new JSONArray[] {members, getList(Section.AGENTS), getList(Section.MEMBERS)};
        }, data -> showRows(data[0], member -> {
            boolean agent = "agent".equals(get(member, "member_type"));
            JSONArray directory = data[agent ? 1 : 2];
            String memberId = get(member, "member_id");
            Section memberSection = agent ? Section.AGENTS : Section.MEMBERS;
            for (int i = 0; i < directory.length(); i++) {
                JSONObject person = directory.optJSONObject(i);
                if (memberId.equals(get(person, agent ? "id" : "user_id"))) {
                    text(brief(displayName(memberSection, person), status(get(member, "role"))));
                    return;
                }
            }
            text(brief(agent ? "智能体" : "成员", status(get(member, "role"))));
        }));
    }

    private void showAgentRun(JSONObject task) {
        String title = first(get(task, "issue_title"), get(task, "thread_name"), "智能体运行");
        String detail = brief(status(get(task, "status")), date(task, "created_at"));
        String id = get(task, "id");
        Runnable open = id.isEmpty() || task.optBoolean("restricted") ? null
                : () -> startActivity(workspaceScreen(RunActivity.class).putExtra("task_id", id));
        row(title, detail, open);
    }

    private void showAutopilotRun(JSONObject row) {
        String title = brief(status(get(row, "status")), date(row, "triggered_at"));
        String taskId = get(row, "task_id");
        String issueId = get(row, "issue_id");
        if (!taskId.isEmpty()) {
            button(title, () -> startActivity(workspaceScreen(RunActivity.class).putExtra("task_id", taskId)));
        } else if (!issueId.isEmpty()) {
            button(title, () -> startActivity(workspaceScreen(IssueDetailActivity.class).putExtra("issue_id", issueId)));
        } else {
            text(title);
        }
    }

    private void showResource(JSONObject row) {
        JSONObject ref = row.optJSONObject("resource_ref");
        String kind = get(row, "resource_type");
        String target = first(get(ref, "url"), get(ref, "local_path"));
        text(brief(first(get(row, "label"), status(kind), "项目资源"), target));
    }

    private void createAgent() {
        chooseRuntime(runtime -> editAgent(null, get(runtime, "id")));
    }

    private void chooseRuntime(Consumer<JSONObject> select) {
        run(() -> getList(Section.RUNTIMES), rows -> {
            List<JSONObject> choices = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (get(row, "id").isEmpty()) continue;
                choices.add(row);
                labels.add(brief(displayName(Section.RUNTIMES, row), describe(Section.RUNTIMES, row)));
            }
            if (choices.isEmpty()) {
                new AlertDialog.Builder(this)
                        .setMessage("工作区还没有可选运行时。")
                        .setPositiveButton("关闭", null).show();
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle("选择运行时")
                    .setItems(labels.toArray(new String[0]), (dialog, which) -> select.accept(choices.get(which)))
                    .setNegativeButton("取消", null).show();
        });
    }

    private void editAgent(JSONObject existing, String runtimeId) {
        String id = get(existing, "id");
        Form form = new Form();
        EditText name = form.input("智能体名称", get(existing, "name"), false);
        EditText description = form.input("说明", get(existing, "description"), true);
        EditText instructions = form.input("指令", get(existing, "instructions"), true);
        form.dialog(id.isEmpty() ? "新建智能体" : "编辑智能体", editor -> {
            if (!required(name, "请输入智能体名称")) return;
            String agentName = value(name);
            String agentDescription = value(description);
            String agentInstructions = instructions.getText().toString();
            save(Section.AGENTS, id, id.isEmpty() ? "POST" : "PUT", editor, () -> {
                JSONObject payload = new JSONObject()
                        .put("name", agentName).put("description", agentDescription).put("instructions", agentInstructions);
                if (id.isEmpty()) payload.put("runtime_id", runtimeId);
                return payload;
            });
        });
    }

    private void rebindAgent(String id, JSONObject runtime) {
        new AlertDialog.Builder(this)
                .setTitle("更换运行时")
                .setMessage("今后的运行将交给 " + displayName(Section.RUNTIMES, runtime) + "。")
                .setPositiveButton("更换", (dialog, which) ->
                        save(Section.AGENTS, id, "PUT", null, () -> new JSONObject().put("runtime_id", get(runtime, "id"))))
                .setNegativeButton("取消", null).show();
    }

    private void editRuntime(JSONObject row) {
        Form form = new Form();
        EditText name = form.input("显示名称（留空恢复默认）", get(row, "custom_name"), false);
        EditText cap = form.input("并发上限（1–50，留空表示不限）", get(row, "max_concurrent_tasks"), false);
        cap.setInputType(InputType.TYPE_CLASS_NUMBER);
        form.dialog("编辑运行时", editor -> {
            String limit = value(cap);
            Integer count = null;
            if (!limit.isEmpty()) {
                try {
                    count = Integer.parseInt(limit);
                } catch (NumberFormatException ignored) {
                    cap.setError("请输入 1–50");
                    return;
                }
                if (count < 1 || count > 50) {
                    cap.setError("请输入 1–50");
                    return;
                }
            }
            Object maximum = count == null ? JSONObject.NULL : count;
            String customName = value(name);
            save(Section.RUNTIMES, get(row, "id"), "PATCH", editor, () -> new JSONObject()
                    .put("custom_name", customName).put("max_concurrent_tasks", maximum));
        });
    }

    private void editProject(JSONObject row) {
        String id = get(row, "id");
        Form form = new Form();
        EditText title = form.input("项目名称", get(row, "title"), false);
        EditText description = form.input("说明", get(row, "description"), true);
        Spinner projectStatus = form.choice("状态", PROJECT_STATUS, get(row, "status"));
        Spinner priority = form.choice("优先级", PROJECT_PRIORITY, get(row, "priority"));
        EditText start = form.input("开始日期（YYYY-MM-DD）", get(row, "start_date"), false);
        EditText due = form.input("截止日期（YYYY-MM-DD）", get(row, "due_date"), false);
        form.dialog(id.isEmpty() ? "新建项目" : "编辑项目", editor -> {
            if (!required(title, "请输入项目名称") || !validDate(start) || !validDate(due)) return;
            String projectTitle = value(title);
            String projectDescription = value(description);
            String selectedStatus = PROJECT_STATUS[projectStatus.getSelectedItemPosition()];
            String selectedPriority = PROJECT_PRIORITY[priority.getSelectedItemPosition()];
            String startsOn = value(start);
            String endsOn = value(due);
            save(Section.PROJECTS, id, id.isEmpty() ? "POST" : "PUT", editor, () -> {
                JSONObject payload = new JSONObject().put("title", projectTitle).put("description", projectDescription)
                        .put("status", selectedStatus).put("priority", selectedPriority);
                if (!id.isEmpty() || !startsOn.isEmpty()) payload.put("start_date", startsOn);
                if (!id.isEmpty() || !endsOn.isEmpty()) payload.put("due_date", endsOn);
                return payload;
            });
        });
    }

    private void save(Section target, String id, String method, AlertDialog editor, Callable<JSONObject> payload) {
        String endpoint = target.endpoint + (id.isEmpty() ? "" : "/" + Uri.encode(id));
        if (editor != null) setSaving(editor, true);
        run(() -> api.send(method, endpoint, payload.call()), result -> {
            if (editor != null) editor.dismiss();
            String resultId = result instanceof JSONObject ? get((JSONObject) result, "id") : "";
            String updatedId = first(id, resultId);
            if (updatedId.isEmpty()) showList(target);
            else showDetail(target, updatedId);
        }, failure -> {
            if (editor != null) setSaving(editor, false);
            error(failure);
        });
    }

    private static void setSaving(AlertDialog editor, boolean saving) {
        Button save = editor.getButton(AlertDialog.BUTTON_POSITIVE);
        save.setText(saving ? "正在保存…" : "保存");
        save.setEnabled(!saving);
        editor.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(!saving);
        editor.setCancelable(!saving);
    }

    private void showRows(JSONArray rows, Consumer<JSONObject> draw) {
        if (rows.length() == 0) statePanel("暂无记录", "", null, null);
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null) draw.accept(row);
        }
    }

    private JSONArray requestList(String endpoint, String key, String... query) throws Exception {
        Object data = api.get(endpoint, query);
        if (data instanceof JSONArray) return Api.array(data);
        if (data instanceof JSONObject && ((JSONObject) data).optJSONArray(key) != null) {
            return Api.array(data, key);
        }
        throw new IllegalStateException("服务返回了无法识别的列表");
    }

    private String membersPath() {
        return "/api/workspaces/" + Uri.encode(workspaceId()) + "/members";
    }

    private void present(String value) {
        if (!value.isEmpty()) text(value);
    }

    private void field(String name, String value) {
        if (!value.isEmpty()) text(name + " · " + value);
    }

    private static String displayName(Section selected, JSONObject row) {
        return first(get(row, "custom_name"), get(row, "name"), get(row, "title"),
                get(row, "email"), selected.label);
    }

    private static String describe(Section selected, JSONObject row) {
        if (!get(row, "archived_at").isEmpty()) return "已归档";
        switch (selected) {
            case AGENTS:
                return brief(status(get(row, "status")), get(row, "model"));
            case RUNTIMES:
                return brief(status(get(row, "status")), get(row, "provider"));
            case PROJECTS:
                return brief(status(get(row, "status")), status(get(row, "priority")));
            case SQUADS:
                return row.has("member_count") ? get(row, "member_count") + " 位成员" : "";
            case AUTOPILOTS:
                return status(get(row, "status"));
            case MEMBERS:
                return status(get(row, "role"));
            case WORKFLOWS:
                return row.optBoolean("is_default") ? "默认工作流" : "";
            default:
                return "";
        }
    }

    private static JSONObject requireObject(Object value) {
        if (value instanceof JSONObject) return (JSONObject) value;
        throw new IllegalStateException("服务返回了无法识别的详情");
    }

    private static String get(JSONObject object, String key) {
        return object == null || object.isNull(key) ? "" : object.optString(key, "");
    }

    private static String first(String... values) {
        for (String value : values) {
            if (!value.isEmpty()) return value;
        }
        return "";
    }

    private static String brief(String left, String right) {
        if (left.isEmpty() || right.isEmpty()) return left + right;
        return left + " · " + right;
    }

    private static String date(JSONObject object, String key) {
        String raw = get(object, key);
        try {
            java.time.OffsetDateTime timestamp = java.time.OffsetDateTime.parse(raw);
            return timestamp.atZoneSameInstant(java.time.ZoneId.systemDefault()).format(
                    java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        } catch (java.time.format.DateTimeParseException ignored) {
            return raw;
        }
    }

    private static String status(String key) {
        switch (key) {
            case "online": return "在线";
            case "offline": return "离线";
            case "unstable": return "连接不稳定";
            case "idle": return "空闲";
            case "busy": return "忙碌";
            case "planned": return "待开始";
            case "todo": return "待处理";
            case "in_progress":
            case "running": return "进行中";
            case "in_review": return "待审阅";
            case "paused": return "已暂停";
            case "completed":
            case "succeeded":
            case "done": return "已完成";
            case "cancelled":
            case "canceled": return "已取消";
            case "queued":
            case "pending": return "排队中";
            case "failed": return "失败";
            case "skipped": return "已跳过";
            case "active": return "已启用";
            case "archived": return "已归档";
            case "urgent": return "紧急";
            case "high": return "高优先级";
            case "medium": return "中优先级";
            case "low": return "低优先级";
            case "none": return "无优先级";
            case "local": return "执行主机本地";
            case "cloud": return "云端";
            case "private": return "私有";
            case "public":
            case "workspace": return "工作区";
            case "owner": return "所有者";
            case "admin": return "管理员";
            case "member": return "成员";
            case "guest": return "访客";
            case "leader": return "队长";
            case "create_issue": return "创建任务";
            case "run_only": return "直接运行";
            case "github_repo": return "代码仓库";
            case "local_directory": return "执行主机目录";
            default: return key;
        }
    }

    private static boolean required(EditText input, String message) {
        if (!value(input).isEmpty()) return true;
        input.setError(message);
        return false;
    }

    private static boolean validDate(EditText input) {
        if (value(input).isEmpty()) return true;
        try {
            java.time.LocalDate.parse(value(input));
            return true;
        } catch (java.time.format.DateTimeParseException failure) {
            input.setError("请输入有效日期，例如 2026-12-05");
            return false;
        }
    }

    private static String value(EditText input) {
        return input.getText().toString().trim();
    }

    private final class Form {
        private final LinearLayout fields = new LinearLayout(ManageActivity.this);
        private final ScrollView scroll = new ScrollView(ManageActivity.this);

        Form() {
            fields.setOrientation(LinearLayout.VERTICAL);
            int horizontal = dp(24);
            fields.setPadding(horizontal, 0, horizontal, 0);
            scroll.addView(fields);
        }

        EditText input(String label, String initial, boolean multiline) {
            EditText input = new EditText(ManageActivity.this);
            input.setId(View.generateViewId());
            label(label, input);
            input.setInputType(InputType.TYPE_CLASS_TEXT | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
            input.setMaxLines(multiline ? 7 : 1);
            input.setText(initial);
            styleField(input);
            fields.addView(input);
            return input;
        }

        Spinner choice(String label, String[] values, String initial) {
            Spinner spinner = new Spinner(ManageActivity.this);
            spinner.setId(View.generateViewId());
            spinner.setMinimumHeight(dp(48));
            label(label, spinner);
            List<String> labels = new ArrayList<>();
            for (String value : values) labels.add(status(value));
            ArrayAdapter<String> adapter = new ArrayAdapter<>(ManageActivity.this,
                    android.R.layout.simple_spinner_item, labels);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            spinner.setAdapter(adapter);
            spinner.setSelection(Math.max(0, Arrays.asList(values).indexOf(initial)));
            fields.addView(spinner);
            return spinner;
        }

        private void label(String title, View control) {
            TextView label = ManageActivity.this.label(title, 14, R.color.ink);
            label.setPadding(0, dp(12), 0, dp(4));
            label.setLabelFor(control.getId());
            fields.addView(label);
        }

        void dialog(String title, Consumer<AlertDialog> submit) {
            AlertDialog dialog = new AlertDialog.Builder(ManageActivity.this)
                    .setTitle(title).setView(scroll)
                    .setPositiveButton("保存", null)
                    .setNegativeButton("取消", null).create();
            dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                    .setOnClickListener(view -> submit.accept(dialog)));
            dialog.show();
        }
    }
}
