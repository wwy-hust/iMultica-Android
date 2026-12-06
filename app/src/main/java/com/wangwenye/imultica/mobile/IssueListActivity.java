package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

public final class IssueListActivity extends BaseActivity {
    private static final int PAGE_SIZE = 50;
    private static final int CHANGED = 61;
    private static final int BOARD_RETURN = 62;
    private String query = "";
    private String searchDraft = "";
    private String status = "";
    private String statusName = "";
    private boolean mine;
    private boolean recentFirst = true;
    private int offset;
    private String project;
    private String projectTitle;
    private EditText search;
    private JSONObject lastResult;
    private int restoreScroll = -1;
    private ConversationDrafts localDrafts;
    private final Map<String, TextView> draftMarkers = new LinkedHashMap<>();

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        localDrafts = ConversationDrafts.open(this, workspaceId());
        project = getIntent().getStringExtra("project_id");
        projectTitle = getIntent().getStringExtra("project_title");
        String initialQuery = getIntent().getStringExtra("initial_query");
        if (initialQuery != null) query = searchDraft = initialQuery;
        if (state != null) {
            query = state.getString("query", "");
            searchDraft = state.getString("search_draft", query);
            status = state.getString("status", "");
            statusName = state.getString("status_name", "");
            mine = state.getBoolean("mine");
            recentFirst = state.getBoolean("recent_first", true);
            offset = state.getInt("offset");
            restoreScroll = state.getInt("scroll", -1);
        }
        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        draftMarkers.forEach(this::updateDraftMarker);
    }

    private void updateDraftMarker(String id, TextView marker) {
        marker.setVisibility(localDrafts.has("task", id) ? View.VISIBLE : View.GONE);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putString("query", query);
        state.putString("search_draft", search == null ? searchDraft : search.getText().toString());
        state.putString("status", status);
        state.putString("status_name", statusName);
        state.putBoolean("mine", mine);
        state.putBoolean("recent_first", recentFirst);
        state.putInt("offset", offset);
        state.putInt("scroll", restoreScroll >= 0 ? restoreScroll : scroll.getScrollY());
        super.onSaveInstanceState(state);
    }

    private void load() {
        load(null);
    }

    private void load(JSONObject fallback) {
        lastResult = null;
        draftMarkers.clear();
        if (search != null) searchDraft = search.getText().toString();
        page(project == null ? "任务" : "项目任务");
        if (projectTitle != null && !projectTitle.isEmpty()) heading(projectTitle);
        searchBar();
        if (isWorkspaceRoot()) workspaceNavigation("tasks");
        focusPage();
        if (query.isEmpty()) {
            showStatusChips();
        } else {
            LinearLayout searchScope = new LinearLayout(this);
            searchScope.setGravity(Gravity.CENTER_VERTICAL);
            searchScope.addView(label("任务搜索 · 按相关度", 13, R.color.muted), new LinearLayout.LayoutParams(0, -2, 1));
            addQuietButton(searchScope, "清除搜索", () -> {
                search.setText("");
                submitSearch();
            });
            body.addView(searchScope, new LinearLayout.LayoutParams(-1, -2));
        }
        String activeQuery = query;
        String activeStatus = status;
        int activeOffset = offset;
        boolean assignedToMe = mine;
        boolean byActivity = recentFirst;
        TextView loading = statusMessage("正在载入任务…");
        run(() -> fetch(activeQuery, activeStatus, activeOffset, assignedToMe, byActivity), result -> {
            body.removeView(loading);
            results(result);
        }, failure -> {
            body.removeView(loading);
            failed(failure, fallback);
        });
    }

    private void createIssue() {
        startActivityForResult(workspaceScreen(IssueEditorActivity.class)
                .putExtra("project_id", project)
                .putExtra("project_title", projectTitle), CHANGED);
    }

    private void searchBar() {
        LinearLayout controls = new LinearLayout(this);
        android.content.res.Configuration configuration = getResources().getConfiguration();
        boolean stacked = configuration.screenWidthDp <= 360 || configuration.fontScale >= 1.25f;
        search = field(stacked ? "搜标题或编号" : "搜索任务标题或编号", searchDraft, false);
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
        Button create = actionButton("新建任务", true, this::createIssue);
        create.setPadding(dp(9), dp(8), dp(9), dp(8));
        if (!stacked) controls.addView(create, new LinearLayout.LayoutParams(-2, -2));
        controls.setGravity(Gravity.CENTER_VERTICAL);
        toolbarOverflow("任务选项", this::showMore);
        body.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        if (stacked) {
            LinearLayout.LayoutParams below = new LinearLayout.LayoutParams(-1, -2);
            below.topMargin = dp(8);
            body.addView(create, below);
        }
    }

    private void submitSearch() {
        query = search.getText().toString().trim();
        offset = 0;
        restoreScroll = -1;
        InputMethodManager keyboard = getSystemService(InputMethodManager.class);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(search.getWindowToken(), 0);
        load();
    }

    private void showStatusChips() {
        android.content.res.Configuration configuration = getResources().getConfiguration();
        boolean stacked = configuration.screenWidthDp <= 320 || configuration.fontScale >= 1.45f;
        LinearLayout first = new LinearLayout(this);
        LinearLayout second = stacked ? new LinearLayout(this) : first;
        LinearLayout compact = new LinearLayout(this);
        compact.setOrientation(LinearLayout.VERTICAL);
        Button allChip = addQuietButton(first, "全部任务", this::clearFilters);
        setFilterSelected(allChip, status.isEmpty() && !mine);
        statusChip(first, "in_progress", "进行中");
        statusChip(second, "in_review", "待审核");
        Button mineChip = addQuietButton(second, "指派给我", () -> {
            mine = !mine;
            offset = 0;
            restoreScroll = -1;
            load();
        });
        setFilterSelected(mineChip, mine);
        if (stacked) {
            addFilterRow(compact, first);
            addFilterRow(compact, second);
        }
        if (!status.isEmpty() && !"in_progress".equals(status) && !"in_review".equals(status)) {
            statusChip(stacked ? compact : first, status, statusName.isEmpty() ? status : statusName);
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(4);
        params.bottomMargin = dp(8);
        if (stacked) {
            body.addView(compact, params);
        } else {
            HorizontalScrollView rail = new HorizontalScrollView(this);
            rail.setHorizontalScrollBarEnabled(false);
            rail.addView(first);
            body.addView(rail, params);
        }
    }

    private void addFilterRow(LinearLayout block, LinearLayout row) {
        for (int index = 0; index < row.getChildCount(); index++) {
            row.getChildAt(index).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        }
        block.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void statusChip(LinearLayout row, String key, String label) {
        Button chip = addQuietButton(row, label, () -> selectStatus(key, label));
        setFilterSelected(chip, status.equals(key));
    }

    private void clearFilters() {
        if (!mine && status.isEmpty() && offset == 0) return;
        mine = false;
        selectStatus("", "");
    }

    private Button addQuietButton(LinearLayout container, String label, Runnable action) {
        Button button = quietButton(label, action);
        container.addView(button, new LinearLayout.LayoutParams(-2, -2));
        return button;
    }

    private void showMore() {
        String[] labels = query.isEmpty() ? new String[] {"看板", "其他状态", "列表排序", "刷新"}
                : new String[] {"看板", "刷新"};
        showActionSheet("任务选项", labels, which -> {
            if ("看板".equals(labels[which])) {
                startActivityForResult(workspaceScreen(BoardActivity.class)
                        .putExtra("project_id", project).putExtra("project_title", projectTitle), BOARD_RETURN);
            } else if ("其他状态".equals(labels[which])) chooseStatus();
            else if ("列表排序".equals(labels[which])) chooseSort();
            else reloadAtPosition();
        });
    }

    private void chooseSort() {
        new AlertDialog.Builder(this).setTitle("任务列表排序")
                .setSingleChoiceItems(new String[]{"最近活动优先", "看板顺序"}, recentFirst ? 0 : 1, (dialog, which) -> {
                    recentFirst = which == 0;
                    offset = 0;
                    restoreScroll = -1;
                    dialog.dismiss();
                    load();
                }).setNegativeButton("关闭", null).show();
    }

    private JSONObject fetch(String query, String status, int offset, boolean mine, boolean recent) throws Exception {
        Object result;
        if (!query.isEmpty()) {
            result = api.get("/api/issues/search", "q", query, "project_id", project,
                    "include_closed", "true", "limit", String.valueOf(PAGE_SIZE), "offset", String.valueOf(offset));
        } else {
            String member = mine ? Api.first(Api.object(api.get("/api/me")), "id") : null;
            if (mine && member.isEmpty()) throw new IllegalStateException("暂时无法识别当前账号");
            result = api.get("/api/issues", "project_id", project, "status", status.isEmpty() ? null : status,
                    "assignee_id", member, "assignee_types", mine ? "member" : null,
                    "sort", recent ? "last_activity" : null,
                    "include_closed", "true", "limit", String.valueOf(PAGE_SIZE), "offset", String.valueOf(offset));
        }
        JSONObject page = Api.object(result);
        if (page.optJSONArray("issues") == null) throw new IllegalStateException("服务返回了无法识别的任务列表");
        return page;
    }

    private void results(JSONObject result) {
        lastResult = result;
        JSONArray issues = result.optJSONArray("issues");
        if (issues.length() == 0) {
            if (offset > 0) statusMessage("已到列表末尾。");
            else if (!query.isEmpty()) statusMessage("没有找到匹配的任务。");
            else if (mine || !status.isEmpty()) {
                if (mine) statusMessage(status.isEmpty() ? "暂无直接指派给你的任务。" : "此状态下暂无直接指派给你的任务。");
                else statusMessage("此状态暂无任务。");
                addQuietButton(body, "查看全部任务", this::clearFilters);
            } else statusMessage("这里还没有任务。");
        }
        Map<JSONObject, TextView> pendingOwners = new LinkedHashMap<>();
        for (int index = 0; index < issues.length(); index++) {
            JSONObject issue = issues.optJSONObject(index);
            String id = Api.first(issue, "id");
            if (id.isEmpty()) continue;
            String identifier = Api.first(issue, "identifier");
            String currentStatus = IssueText.status(issue);
            String subtitle = identifier.isEmpty() ? currentStatus : identifier + " · " + currentStatus;
            row(Api.first(issue, "title"), "",
                    () -> startActivityForResult(workspaceScreen(IssueDetailActivity.class)
                            .putExtra("issue_id", id), CHANGED));
            LinearLayout taskRow = (LinearLayout) body.getChildAt(body.getChildCount() - 1);
            LinearLayout taskState = new LinearLayout(this);
            taskState.setGravity(Gravity.CENTER_VERTICAL);
            taskState.setPadding(0, dp(4), 0, 0);
            taskState.addView(label(subtitle, 13, R.color.muted), new LinearLayout.LayoutParams(0, -2, 1));
            TextView draftMarker = label("草稿", 13, R.color.accent);
            draftMarker.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            LinearLayout.LayoutParams draftPosition = new LinearLayout.LayoutParams(-2, -2);
            draftPosition.setMarginStart(dp(8));
            draftMarkers.put(id, draftMarker);
            updateDraftMarker(id, draftMarker);
            taskState.addView(draftMarker, draftPosition);
            taskRow.addView(taskState, new LinearLayout.LayoutParams(-1, -2));
            TextView metadata = label(issueMetadata(issue, ""), 13, R.color.muted);
            metadata.setPadding(0, dp(3), 0, 0);
            taskRow.addView(metadata);
            if ("agent".equals(Api.first(issue, "assignee_type"))
                    && !Api.first(issue, "assignee_id").isEmpty()) pendingOwners.put(issue, metadata);
        }
        if (!pendingOwners.isEmpty()) resolveAgentNames(pendingOwners);
        if (offset > 0) addQuietButton(body, "上一页", () -> changePage(-PAGE_SIZE));
        int total = result.optInt("total", -1);
        if (total < 0 ? issues.length() == PAGE_SIZE : offset + issues.length() < total) {
            addQuietButton(body, "下一页", () -> changePage(PAGE_SIZE));
        }
        if (restoreScroll >= 0) {
            int position = restoreScroll;
            restoreScroll = -1;
            ScrollView current = scroll;
            current.post(() -> { if (current == scroll) current.scrollTo(0, position); });
        }
    }

    private String issueMetadata(JSONObject issue, String agentName) {
        ArrayList<String> parts = new ArrayList<>();
        switch (Api.first(issue, "assignee_type")) {
            case "agent": parts.add(agentName.isEmpty() ? "已指派智能体" : agentName); break;
            case "member": parts.add(query.isEmpty() && mine ? "指派给我" : "已指派成员"); break;
            case "squad": parts.add("已指派小队"); break;
            default: if (Api.first(issue, "assignee_id").isEmpty()) parts.add("未指派"); break;
        }
        String activity = Api.first(issue, "last_activity_at");
        if (!activity.isEmpty()) parts.add("活动 " + IssueText.date(activity));
        String due = Api.first(issue, "due_date");
        if (!due.isEmpty()) parts.add("截止 " + due);
        int dependencies = issue.optInt("blocked_count");
        if (dependencies > 0) parts.add("等待 " + dependencies + " 项依赖");
        return String.join(" · ", parts);
    }

    private void resolveAgentNames(Map<JSONObject, TextView> rows) {
        run(() -> Api.array(api.get("/api/agents", "include_archived", "true"), "agents"), agents -> {
            Map<String, String> names = new HashMap<>();
            for (int index = 0; index < agents.length(); index++) {
                JSONObject agent = agents.optJSONObject(index);
                String id = Api.first(agent, "id");
                String name = Api.first(agent, "name");
                if (!id.isEmpty() && !name.isEmpty()) names.put(id, name);
            }
            rows.forEach((issue, target) -> target.setText(issueMetadata(issue,
                    names.getOrDefault(Api.first(issue, "assignee_id"), ""))));
        }, failure -> {
            // Keep the confirmed assignee type if the workspace directory is unavailable.
        });
    }

    private TextView statusMessage(String message) {
        TextView statusView = label(message, 14, R.color.muted);
        statusView.setPadding(dp(12), dp(10), dp(12), dp(10));
        statusView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(statusView, new LinearLayout.LayoutParams(-1, -2));
        return statusView;
    }

    private void failed(Throwable failure, JSONObject fallback) {
        int statusCode = failure instanceof Api.HttpError ? ((Api.HttpError) failure).status : 0;
        if (statusCode == 401) {
            statusMessage("登录已失效，请重新登录。");
            addQuietButton(body, "重新登录", () -> startActivityForResult(new Intent(this, LoginActivity.class), CHANGED));
        } else if (statusCode == 403 || statusCode == 404) {
            statusMessage("当前账号无法查看任务列表。");
        } else {
            statusMessage(fallback == null ? "任务暂时无法加载。" : "任务暂时无法更新，正在显示上次结果。");
            addQuietButton(body, "重试", this::reloadAtPosition);
            if (fallback != null) results(fallback);
        }
    }

    private void changePage(int delta) {
        offset = Math.max(0, offset + delta);
        restoreScroll = -1;
        load();
    }

    private void reloadAtPosition() {
        restoreScroll = scroll.getScrollY();
        load(lastResult);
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
            showActionSheet("筛选状态", names.toArray(new String[0]), which -> selectStatus(keys.get(which), names.get(which)));
        });
    }

    private void selectStatus(String key, String label) {
        status = key;
        statusName = key.isEmpty() ? "" : label;
        offset = 0;
        restoreScroll = -1;
        load();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == BOARD_RETURN || request == CHANGED && result == RESULT_OK) reloadAtPosition();
    }
}
