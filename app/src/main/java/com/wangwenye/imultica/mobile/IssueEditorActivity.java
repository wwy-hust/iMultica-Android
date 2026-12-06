package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;

public final class IssueEditorActivity extends BaseActivity {
    private static final Executor SAVES = Executors.newSingleThreadExecutor();
    private String issue;
    private String project;
    private String projectTitle;
    private String agentId = "";
    private String agentName = "";
    private String agentModel = "";
    private String runtimeState = "";
    private EditText title;
    private EditText description;
    private Button agentButton;
    private Button submitButton;
    private TextView assignmentNote;
    private LinearLayout creationRecovery;
    private boolean creationUncertain;
    private String submittedTitle = "";
    private String recoveryTitle = "";
    private boolean loadingAgents;
    private FutureTask<Object> submission;
    private String titleBase = "";
    private String descriptionBase = "";
    private long descriptionRevision = -1;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        issue = getIntent().getStringExtra("issue_id");
        project = getIntent().getStringExtra("project_id");
        projectTitle = getIntent().getStringExtra("project_title");
        Object retained = getLastNonConfigurationInstance();
        page(issue == null ? "新建任务" : "编辑任务");
        if (state != null && state.containsKey("title")) {
            titleBase = state.getString("title_base", "");
            descriptionBase = state.getString("description_base", "");
            descriptionRevision = state.getLong("description_revision", -1);
            agentId = state.getString("agent_id", "");
            agentName = state.getString("agent_name", "");
            agentModel = state.getString("agent_model", "");
            runtimeState = state.getString("runtime_state", "");
            creationUncertain = state.getBoolean("creation_uncertain");
            submittedTitle = state.getString("submitted_title", "");
            recoveryTitle = state.getString("recovery_title", "");
            if (issue == null && state.getBoolean("create_submitting") && !(retained instanceof FutureTask<?>)) {
                creationUncertain = true;
                if (recoveryTitle.isEmpty()) recoveryTitle = submittedTitle;
            }
            form(state.getString("title", ""), state.getString("description", ""));
        } else if (issue == null) {
            form("", "");
        } else {
            button("重新加载", this::recreate);
            run(() -> Api.object(api.get(issuePath())), value -> {
                body.removeAllViews();
                titleBase = Api.first(value, "title");
                descriptionBase = Api.first(value, "description");
                descriptionRevision = value.optLong("description_revision", -1);
                form(titleBase, descriptionBase);
            });
        }
        if (retained instanceof FutureTask<?>) {
            @SuppressWarnings("unchecked")
            FutureTask<Object> pending = (FutureTask<Object>) retained;
            watch(pending);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        if (title != null) {
            state.putString("title", title.getText().toString());
            state.putString("description", description.getText().toString());
            state.putString("title_base", titleBase);
            state.putString("description_base", descriptionBase);
            state.putLong("description_revision", descriptionRevision);
            state.putString("agent_id", agentId);
            state.putString("agent_name", agentName);
            state.putString("agent_model", agentModel);
            state.putString("runtime_state", runtimeState);
            state.putBoolean("creation_uncertain", creationUncertain);
            state.putBoolean("create_submitting", issue == null && submission != null);
            state.putString("submitted_title", submittedTitle);
            state.putString("recovery_title", recoveryTitle);
        }
        super.onSaveInstanceState(state);
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return submission;
    }

    private String issuePath() {
        return "/api/issues/" + Api.segment(issue);
    }

    private void form(String initialTitle, String initialDescription) {
        if (issue == null && project != null && !project.isEmpty()) {
            text(projectTitle == null || projectTitle.isEmpty() ? "创建到当前项目" : "项目 · " + projectTitle);
        }
        title = labeledField("任务标题", "输入任务标题", initialTitle, false);
        description = labeledField("任务说明（选填）", "写下目标、约束或验收要求", initialDescription, true);
        if (issue == null) {
            heading("执行对象");
            agentButton = actionButton("指派智能体", false, this::pickAgent);
            agentButton.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            body.addView(agentButton, new LinearLayout.LayoutParams(-1, -2));
            assignmentNote = label("", 13, R.color.muted);
            assignmentNote.setPadding(dp(2), dp(2), dp(2), dp(8));
            body.addView(assignmentNote);
            updateAssignment();
            creationRecovery = new LinearLayout(this);
            creationRecovery.setOrientation(LinearLayout.VERTICAL);
            creationRecovery.setPadding(dp(12), dp(12), dp(12), dp(4));
            creationRecovery.setBackground(shape(R.color.accent_soft, 0, 12));
            TextView pending = label("创建结果待确认，已保留你填写的内容。", 14, R.color.ink);
            pending.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            creationRecovery.addView(pending, new LinearLayout.LayoutParams(-1, -2));
            creationRecovery.addView(quietButton("核对同名任务", this::checkCreatedIssue), new LinearLayout.LayoutParams(-2, -2));
            body.addView(creationRecovery, new LinearLayout.LayoutParams(-1, -2));
            creationRecovery.setVisibility(creationUncertain ? View.VISIBLE : View.GONE);
        }
        LinearLayout footer = new LinearLayout(this);
        footer.setPadding(dp(16), dp(8), dp(16), dp(8));
        footer.setBackgroundColor(getColor(R.color.surface));
        submitButton = actionButton(submitLabel(), true, this::save);
        footer.addView(submitButton, new LinearLayout.LayoutParams(-1, -2));
        dock(footer);
        focusPage();
    }

    private EditText labeledField(String name, String hint, String value, boolean multiline) {
        TextView caption = label(name, 14, R.color.ink);
        caption.setPadding(0, dp(8), 0, dp(4));
        body.addView(caption);
        EditText edit = field(hint, value, multiline);
        edit.setId(View.generateViewId());
        caption.setLabelFor(edit.getId());
        return edit;
    }

    private String submitLabel() {
        if (issue != null) return "保存修改";
        if (creationUncertain) return "再次提交";
        return agentId.isEmpty() ? "创建任务" : "创建并指派";
    }

    private void updateAssignment() {
        if (agentButton == null) return;
        agentButton.setText(agentId.isEmpty() ? "指派智能体（选填）" : "智能体 · " + agentName);
        boolean hasProject = project != null && !project.isEmpty();
        assignmentNote.setVisibility(agentId.isEmpty() && !hasProject ? View.GONE : View.VISIBLE);
        if (agentId.isEmpty()) {
            assignmentNote.setText(hasProject ? "项目工作流可能自动指派并启动智能体。" : "");
        } else {
            String note;
            switch (runtimeState) {
                case "offline":
                    note = "运行时当前离线。符合执行条件的任务会在运行时连接后执行。";
                    break;
                case "unbound":
                    note = "该智能体尚未绑定运行时，绑定后才能执行任务。";
                    break;
                case "blocked":
                    note = "该运行时需要在执行主机上修复，修复后才能执行。";
                    break;
                default:
                    note = runtimeLabel(runtimeState) + "。符合条件时，服务会按任务状态和工作流调度。可在任务详情查看运行。";
            }
            assignmentNote.setText(agentModel.isEmpty() ? note : "模型 · " + agentModel + "\n" + note);
        }
        if (submitButton != null) submitButton.setText(submitLabel());
    }

    private void pickAgent() {
        if (loadingAgents || submission != null) return;
        loadingAgents = true;
        agentButton.setEnabled(false);
        agentButton.setText("正在载入智能体…");
        if (submitButton != null) submitButton.setEnabled(false);
        run(this::loadAgents, choices -> {
            loadingAgents = false;
            if (submission != null) return;
            agentButton.setEnabled(true);
            if (submitButton != null) submitButton.setEnabled(true);
            updateAssignment();
            if (choices.isEmpty() && agentId.isEmpty()) {
                new AlertDialog.Builder(this).setTitle("暂无可指派的智能体")
                        .setMessage("可以先创建任务，之后再指派。")
                        .setPositiveButton("确定", null).show();
                return;
            }
            showAgentPicker(choices);
        }, failure -> {
            loadingAgents = false;
            if (submission != null) return;
            agentButton.setEnabled(true);
            if (submitButton != null) submitButton.setEnabled(true);
            updateAssignment();
            error(failure);
        });
    }

    private void showAgentPicker(List<AgentChoice> choices) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(16), dp(8), dp(16), 0);
        panel.setMinimumHeight(dp(Math.min(380, getResources().getConfiguration().screenHeightDp / 2)));
        panel.setFocusableInTouchMode(true);
        EditText query = new EditText(this);
        query.setSingleLine();
        query.setHint("搜索智能体名称");
        query.setImeOptions(EditorInfo.IME_ACTION_DONE);
        styleField(query);
        panel.addView(query, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout results = new FrameLayout(this);
        ListView rows = new ListView(this);
        rows.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_single_choice);
        rows.setAdapter(adapter);
        results.addView(rows, new FrameLayout.LayoutParams(-1, -1));
        TextView empty = label("", 14, R.color.muted);
        empty.setGravity(Gravity.CENTER);
        empty.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        results.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        panel.addView(results, new LinearLayout.LayoutParams(-1, 0, 1));

        List<AgentChoice> matches = new ArrayList<>();
        Runnable update = () -> {
            String term = query.getText().toString().trim().toLowerCase(Locale.ROOT);
            matches.clear();
            List<String> labels = new ArrayList<>();
            int checked = -1;
            for (AgentChoice agent : choices) {
                if (!agent.name.toLowerCase(Locale.ROOT).contains(term)) continue;
                if (agent.id.equals(agentId)) checked = matches.size();
                matches.add(agent);
                labels.add(agent.name + "\n" + runtimeLabel(agent.runtime)
                        + (agent.model.isEmpty() ? "" : " · " + agent.model));
            }
            adapter.setNotifyOnChange(false);
            adapter.clear();
            adapter.addAll(labels);
            rows.clearChoices();
            if (checked >= 0) rows.setItemChecked(checked, true);
            adapter.notifyDataSetChanged();
            rows.setSelection(0);
            empty.setText(term.isEmpty() ? "暂无可指派的智能体" : "没有找到匹配的智能体");
            empty.setVisibility(matches.isEmpty() ? View.VISIBLE : View.GONE);
        };
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable value) { update.run(); }
        });
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("选择智能体").setView(panel)
                .setNeutralButton("暂不指派", (window, which) -> selectAgent(new AgentChoice("", "", "", "")))
                .setNegativeButton("取消", null).create();
        rows.setOnItemClickListener((parent, row, position, id) -> {
            selectAgent(matches.get(position));
            dialog.dismiss();
        });
        dialog.setOnDismissListener(ignored -> agentButton.requestFocus());
        if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                        | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        panel.requestFocus();
        update.run();
        dialog.show();
    }

    private void selectAgent(AgentChoice agent) {
        agentId = agent.id;
        agentName = agent.name;
        agentModel = agent.model;
        runtimeState = agent.runtime;
        updateAssignment();
    }

    private List<AgentChoice> loadAgents() throws Exception {
        String userId = Api.first(Api.object(api.get("/api/me")), "id");
        if (userId.isEmpty()) throw new IllegalStateException("无法确认当前账号，请重新登录后再选择。");
        JSONArray agents = Api.array(api.get("/api/agents"), "agents");
        Map<String, JSONObject> runtimeById = new HashMap<>();
        try {
            JSONArray runtimes = Api.array(api.get("/api/runtimes"), "runtimes");
            for (int i = 0; i < runtimes.length(); i++) {
                JSONObject runtime = runtimes.optJSONObject(i);
                String id = Api.first(runtime, "id");
                if (!id.isEmpty()) runtimeById.put(id, runtime);
            }
        } catch (Exception ignored) {
            // An inaccessible runtime list must not hide the known agent grants.
        }
        List<AgentChoice> choices = new ArrayList<>();
        for (int i = 0; i < agents.length(); i++) {
            JSONObject agent = agents.optJSONObject(i);
            String id = Api.first(agent, "id");
            String name = Api.first(agent, "name");
            if (id.isEmpty() || name.isEmpty() || !Api.first(agent, "archived_at").isEmpty() || !canAssign(agent, userId)) {
                continue;
            }
            String current = availability(agent, runtimeById.get(Api.first(agent, "runtime_id")));
            choices.add(new AgentChoice(id, name, current, Api.first(agent, "model")));
        }
        choices.sort(Comparator
                .comparing((AgentChoice choice) -> !"online".equals(choice.runtime))
                .thenComparing(choice -> choice.name, String.CASE_INSENSITIVE_ORDER));
        return choices;
    }

    private static boolean canAssign(JSONObject agent, String userId) {
        if (userId.equals(Api.first(agent, "owner_id"))) return true;
        if (!"public_to".equals(Api.first(agent, "permission_mode"))) return false;
        JSONArray targets = agent.optJSONArray("invocation_targets");
        if (targets == null) return false;
        for (int i = 0; i < targets.length(); i++) {
            JSONObject target = targets.optJSONObject(i);
            String type = Api.first(target, "target_type");
            if ("workspace".equals(type) || "member".equals(type) && userId.equals(Api.first(target, "target_id"))) {
                return true;
            }
        }
        return false;
    }

    private static String availability(JSONObject agent, JSONObject runtime) {
        if (!agent.isNull("runtime_bound") && !agent.optBoolean("runtime_bound")) return "unbound";
        String reported = Api.first(runtime, "status");
        if (reported.isEmpty()) return Api.first(agent, "runtime_availability");
        JSONObject metadata = runtime.optJSONObject("metadata");
        JSONObject offlineReason = metadata == null ? null : metadata.optJSONObject("offline_reason");
        if ("offline".equals(reported) && "not_executable".equals(Api.first(offlineReason, "code"))) return "blocked";
        return reported;
    }

    private static String runtimeLabel(String state) {
        switch (state) {
            case "online": return "运行时在线";
            case "offline": return "运行时离线";
            case "unstable": return "运行时连接不稳定";
            case "unbound": return "未绑定运行时";
            case "blocked": return "运行时需修复";
            default: return "运行时状态未知";
        }
    }

    private static final class AgentChoice {
        final String id;
        final String name;
        final String runtime;
        final String model;

        AgentChoice(String id, String name, String runtime, String model) {
            this.id = id;
            this.name = name;
            this.runtime = runtime;
            this.model = model;
        }
    }

    private void save() {
        if (submission != null) return;
        if (creationUncertain) {
            new AlertDialog.Builder(this).setTitle("再次提交任务？")
                    .setMessage("上一次请求可能已经创建了任务。可以先核对原来的标题，搜索结果也可能有短暂延迟。")
                    .setNegativeButton("取消", null).setNeutralButton("去核对", (dialog, which) -> checkCreatedIssue())
                    .setPositiveButton("再次提交", (dialog, which) -> submit()).show();
            return;
        }
        submit();
    }

    private void checkCreatedIssue() {
        startActivity(workspaceScreen(IssueListActivity.class).putExtra("project_id", project)
                .putExtra("project_title", projectTitle).putExtra("initial_query", recoveryTitle));
    }

    private void submit() {
        if (submission != null) return;
        String titleValue = title.getText().toString().trim();
        String detail = description.getText().toString();
        if (titleValue.isEmpty()) {
            title.setError("请输入任务标题");
            return;
        }
        if (issue != null && titleValue.equals(titleBase) && detail.equals(descriptionBase)) {
            Toast.makeText(this, "没有需要保存的改动。", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            JSONObject values = new JSONObject();
            String method;
            String path;
            if (issue != null) {
                if (!titleValue.equals(titleBase)) values.put("title", titleValue).put("title_base", titleBase);
                if (!detail.equals(descriptionBase)) {
                    values.put("description", detail).put("description_base", descriptionBase);
                    if (descriptionRevision >= 0) values.put("description_base_revision", descriptionRevision);
                }
                method = "PUT";
                path = issuePath();
            } else {
                values.put("title", titleValue).put("description", detail);
                values.put("workspace_id", workspaceId());
                if (project != null && !project.isEmpty()) values.put("project_id", project);
                if (!agentId.isEmpty()) values.put("assignee_type", "agent").put("assignee_id", agentId);
                submittedTitle = titleValue;
                method = "POST";
                path = "/api/issues";
            }
            Api client = api;
            FutureTask<Object> request = new FutureTask<>(() -> client.send(method, path, values));
            SAVES.execute(request);
            watch(request);
        } catch (org.json.JSONException failure) {
            error(failure);
        }
    }

    private void watch(FutureTask<Object> request) {
        submission = request;
        setSaving(true);
        run(() -> {
            try {
                return request.get();
            } catch (ExecutionException failure) {
                if (failure.getCause() instanceof Exception) throw (Exception) failure.getCause();
                throw failure;
            }
        }, value -> {
            submission = null;
            if (issue == null) {
                JSONObject created = Api.object(value);
                String id = Api.first(created, "id");
                if (id.isEmpty()) {
                    showCreationUncertain();
                    return;
                }
                String identifier = Api.first(created, "identifier");
                String confirmation = identifier.isEmpty() ? "任务已创建" : "已创建 " + identifier;
                Toast.makeText(this, confirmation, Toast.LENGTH_SHORT).show();
                startActivity(workspaceScreen(IssueDetailActivity.class).putExtra("issue_id", id));
            }
            setResult(RESULT_OK);
            finish();
        }, failure -> {
            submission = null;
            if (issue == null && mayHaveCreated(failure)) {
                showCreationUncertain();
                return;
            }
            setSaving(false);
            error(failure);
        });
    }

    private void showCreationUncertain() {
        creationUncertain = true;
        if (recoveryTitle.isEmpty()) recoveryTitle = submittedTitle;
        creationRecovery.setVisibility(View.VISIBLE);
        setSaving(false);
    }

    private static boolean mayHaveCreated(Throwable failure) {
        if (!(failure instanceof Api.HttpError)) return true;
        int status = ((Api.HttpError) failure).status;
        return status == 408 || status >= 500;
    }

    private void setSaving(boolean saving) {
        if (title != null) title.setEnabled(!saving);
        if (description != null) description.setEnabled(!saving);
        if (agentButton != null) agentButton.setEnabled(!saving && !loadingAgents);
        if (creationRecovery != null) creationRecovery.setVisibility(creationUncertain && !saving ? View.VISIBLE : View.GONE);
        if (submitButton != null) {
            submitButton.setEnabled(!saving);
            submitButton.setText(saving ? "正在保存…" : submitLabel());
        }
    }

    @Override
    public void onBackPressed() {
        if (submission != null) return;
        if (title == null || (title.getText().toString().equals(titleBase)
                && description.getText().toString().equals(descriptionBase) && agentId.isEmpty())) {
            super.onBackPressed();
            return;
        }
        new AlertDialog.Builder(this).setTitle("放弃未保存的编辑？")
                .setNegativeButton("继续编辑", null)
                .setPositiveButton("放弃", (dialog, which) -> finish())
                .show();
    }
}
