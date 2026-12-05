package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

public final class IssueListActivity extends BaseActivity {
    private static final int PAGE_SIZE = 50;
    private static final int CHANGED = 61;
    private static final int BOARD_RETURN = 62;
    private String query = "";
    private String searchDraft = "";
    private String status = "";
    private String statusName = "";
    private int offset;
    private String project;
    private String projectTitle;
    private EditText search;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        project = getIntent().getStringExtra("project_id");
        projectTitle = getIntent().getStringExtra("project_title");
        if (state != null) {
            query = state.getString("query", "");
            searchDraft = state.getString("search_draft", query);
            status = state.getString("status", "");
            statusName = state.getString("status_name", "");
            offset = state.getInt("offset");
        }
        load();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putString("query", query);
        state.putString("search_draft", search == null ? searchDraft : search.getText().toString());
        state.putString("status", status);
        state.putString("status_name", statusName);
        state.putInt("offset", offset);
        super.onSaveInstanceState(state);
    }

    private void load() {
        if (search != null) searchDraft = search.getText().toString();
        page(project == null ? "任务" : "项目任务");
        if (isWorkspaceRoot()) workspaceNavigation("tasks");
        if (projectTitle != null && !projectTitle.isEmpty()) heading(projectTitle);
        primaryButton("新建任务", this::createIssue);
        searchBar();
        if (query.isEmpty()) {
            showStatusChips();
        } else {
            addQuietButton(body, "清除搜索", () -> {
                search.setText("");
                submitSearch();
            });
        }
        String activeQuery = query;
        String activeStatus = status;
        int activeOffset = offset;
        run(() -> fetch(activeQuery, activeStatus, activeOffset), this::results, this::failed);
    }

    private void createIssue() {
        startActivityForResult(workspaceScreen(IssueEditorActivity.class)
                .putExtra("project_id", project)
                .putExtra("project_title", projectTitle), CHANGED);
    }

    private void searchBar() {
        LinearLayout controls = new LinearLayout(this);
        search = field("搜索任务标题或编号", searchDraft, false);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.setOnEditorActionListener((view, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH || event != null
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN) {
                submitSearch();
                return true;
            }
            return false;
        });
        body.removeView(search);
        controls.addView(search, new LinearLayout.LayoutParams(0, -2, 1));
        addQuietButton(controls, "搜索", this::submitSearch);
        Button options = addQuietButton(controls, "选项", this::showMore);
        options.setContentDescription("任务选项");
        body.addView(controls, new LinearLayout.LayoutParams(-1, -2));
    }

    private void submitSearch() {
        query = search.getText().toString().trim();
        status = "";
        statusName = "";
        offset = 0;
        load();
    }

    private void showStatusChips() {
        HorizontalScrollView rail = new HorizontalScrollView(this);
        rail.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        rail.addView(chips);
        statusChip(chips, "", "全部");
        statusChip(chips, "in_progress", "进行中");
        statusChip(chips, "in_review", "待审核");
        if (!status.isEmpty() && !"in_progress".equals(status) && !"in_review".equals(status)) {
            statusChip(chips, status, statusName.isEmpty() ? status : statusName);
        }
        body.addView(rail, new LinearLayout.LayoutParams(-1, -2));
    }

    private void statusChip(LinearLayout row, String key, String label) {
        Button chip = addQuietButton(row, label, () -> selectStatus(key, label));
        if (status.equals(key)) {
            chip.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            chip.setBackground(shape(R.color.accent_soft, 0, 14));
            chip.setSelected(true);
            chip.setContentDescription(label + "，已选中");
        }
    }

    private Button addQuietButton(LinearLayout container, String label, Runnable action) {
        Button button = quietButton(label, action);
        container.addView(button, new LinearLayout.LayoutParams(-2, -2));
        return button;
    }

    private void showMore() {
        String[] labels = query.isEmpty()
                ? new String[] {"看板", "其他状态", "刷新"}
                : new String[] {"看板", "刷新"};
        new AlertDialog.Builder(this).setTitle("任务选项")
                .setItems(labels, (dialog, which) -> {
                    if ("看板".equals(labels[which])) {
                        startActivityForResult(workspaceScreen(BoardActivity.class)
                                .putExtra("project_id", project).putExtra("project_title", projectTitle), BOARD_RETURN);
                    } else if ("其他状态".equals(labels[which])) chooseStatus();
                    else load();
                })
                .setNegativeButton("关闭", null).show();
    }

    private JSONObject fetch(String query, String status, int offset) throws Exception {
        Object result;
        if (!query.isEmpty()) {
            result = api.get("/api/issues/search", "q", query, "project_id", project,
                    "include_closed", "true", "limit", String.valueOf(PAGE_SIZE), "offset", String.valueOf(offset));
        } else {
            result = api.get("/api/issues", "project_id", project, "status", status.isEmpty() ? null : status,
                    "include_closed", "true", "limit", String.valueOf(PAGE_SIZE), "offset", String.valueOf(offset));
        }
        JSONObject page = Api.object(result);
        if (page.optJSONArray("issues") == null) throw new IllegalStateException("服务返回了无法识别的任务列表");
        return page;
    }

    private void results(JSONObject result) {
        JSONArray issues = result.optJSONArray("issues");
        if (issues.length() == 0) {
            if (offset > 0) text("已到列表末尾。");
            else if (!query.isEmpty()) text("没有找到匹配的任务。");
            else if (!status.isEmpty()) text("此状态暂无任务。");
            else text("这里还没有任务。");
        }
        for (int index = 0; index < issues.length(); index++) {
            JSONObject issue = issues.optJSONObject(index);
            String id = Api.first(issue, "id");
            if (id.isEmpty()) continue;
            String identifier = Api.first(issue, "identifier");
            String currentStatus = IssueText.status(issue);
            String subtitle = identifier.isEmpty() ? currentStatus : identifier + " · " + currentStatus;
            row(Api.first(issue, "title"), subtitle,
                    () -> startActivityForResult(workspaceScreen(IssueDetailActivity.class)
                            .putExtra("issue_id", id), CHANGED));
        }
        if (offset > 0) addQuietButton(body, "上一页", () -> changePage(-PAGE_SIZE));
        int total = result.optInt("total", -1);
        if (total < 0 ? issues.length() == PAGE_SIZE : offset + issues.length() < total) {
            addQuietButton(body, "下一页", () -> changePage(PAGE_SIZE));
        }
    }

    private void failed(Throwable failure) {
        text("任务加载失败。");
        addQuietButton(body, "重试", this::load);
        if (failure instanceof Api.HttpError && ((Api.HttpError) failure).status == 401) {
            addQuietButton(body, "重新登录", () -> startActivityForResult(new Intent(this, LoginActivity.class), CHANGED));
        }
    }

    private void changePage(int delta) {
        offset = Math.max(0, offset + delta);
        load();
    }

    private void chooseStatus() {
        run(() -> Api.array(api.get("/api/issue-statuses"), "statuses"), statuses -> {
            ArrayList<String> keys = new ArrayList<>();
            ArrayList<String> names = new ArrayList<>();
            keys.add("");
            names.add("全部状态");
            for (int index = 0; index < statuses.length(); index++) {
                JSONObject item = statuses.optJSONObject(index);
                String key = Api.first(item, "key");
                if (key.isEmpty()) continue;
                keys.add(key);
                names.add(IssueText.statusOption(item));
            }
            new AlertDialog.Builder(this).setTitle("筛选状态")
                    .setItems(names.toArray(new String[0]), (dialog, which) -> selectStatus(keys.get(which), names.get(which)))
                    .setNegativeButton("关闭", null).show();
        });
    }

    private void selectStatus(String key, String label) {
        status = key;
        statusName = key.isEmpty() ? "" : label;
        offset = 0;
        load();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == BOARD_RETURN || request == CHANGED && result == RESULT_OK) load();
    }
}
