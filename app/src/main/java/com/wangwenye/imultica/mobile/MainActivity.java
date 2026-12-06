package com.wangwenye.imultica.mobile;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

public final class MainActivity extends BaseActivity {
    private static final int LOGIN = 51;
    private static final int SETTINGS = 52;
    private boolean chooseWorkspace;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        chooseWorkspace = getIntent().getBooleanExtra("choose_workspace", false);
        if (AuthStore.has(this)) loadWorkspaces();
        else showSignedOut();
    }

    private void showSignedOut() {
        page("iMultica");
        heading("登录工作区");
        text("接入内网后，就可以从手机给远程智能体派任务。");
        primaryButton("登录", () -> startActivityForResult(new Intent(this, LoginActivity.class), LOGIN));
    }

    private void loadWorkspaces() {
        page(chooseWorkspace ? "切换工作区" : "工作区", chooseWorkspace);
        TextView status = label("正在载入工作区…", 14, R.color.muted);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(status);
        run(() -> Api.array(api.get("/api/workspaces"), "workspaces"), this::choose,
                failure -> {
                    body.removeView(status);
                    statePanel("工作区暂时无法载入", "", "重新加载工作区", this::loadWorkspaces);
                    showWorkspaceOptions(false);
                    error(failure);
                });
    }

    private void choose(JSONArray workspaces) {
        JSONObject remembered = remembered(workspaces);
        if (!chooseWorkspace) {
            if (remembered != null) {
                enter(remembered);
                return;
            }
            JSONObject only = workspaces.length() == 1 ? workspaces.optJSONObject(0) : null;
            if (!Api.first(only, "id").isEmpty()) {
                enter(only);
                return;
            }
        }
        body.removeAllViews();
        if (remembered != null) {
            heading("当前工作区");
            showWorkspace(remembered);
        }
        boolean hasOtherWorkspaces = false;
        for (int index = 0; index < workspaces.length(); index++) {
            JSONObject workspace = workspaces.optJSONObject(index);
            if (workspace == remembered || Api.first(workspace, "id").isEmpty()) continue;
            if (!hasOtherWorkspaces) heading(remembered == null ? "可访问的工作区" : "其他工作区");
            hasOtherWorkspaces = true;
            showWorkspace(workspace);
        }
        boolean hasWorkspaces = remembered != null || hasOtherWorkspaces;
        if (!hasWorkspaces) {
            statePanel("该账号没有可访问的工作区", "", "刷新工作区", this::loadWorkspaces);
        }
        showWorkspaceOptions(hasWorkspaces);
    }

    private void showWorkspace(JSONObject workspace) {
        row(Api.first(workspace, "name", "slug"), "", () -> enter(workspace));
    }

    private void showWorkspaceOptions(boolean showRefresh) {
        toolbarOverflow("工作区选项", () -> {
            String[] actions = showRefresh ? new String[]{"刷新工作区", "账号设置"} : new String[]{"账号设置"};
            showActionSheet("工作区选项", actions, which -> {
                if (showRefresh && which == 0) loadWorkspaces();
                else openSettings();
            });
        });
    }

    private JSONObject remembered(JSONArray workspaces) {
        String expected = getPreferences(MODE_PRIVATE).getString("workspace", "");
        if (expected.isEmpty()) return null;
        for (int index = 0; index < workspaces.length(); index++) {
            JSONObject workspace = workspaces.optJSONObject(index);
            if (expected.equals(Api.first(workspace, "id"))) return workspace;
        }
        return null;
    }

    private void enter(JSONObject workspace) {
        String id = Api.first(workspace, "id");
        if (id.isEmpty()) return;
        getPreferences(MODE_PRIVATE).edit().putString("workspace", id).apply();
        startActivity(new Intent(this, IssueListActivity.class).putExtra("workspace_id", id)
                .putExtra("workspace_name", Api.first(workspace, "name", "slug"))
                .putExtra("workspace_root", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        finish();
    }

    private void openSettings() {
        startActivityForResult(new Intent(this, SettingsActivity.class), SETTINGS);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK) return;
        if (request == LOGIN || request == SETTINGS) {
            if (AuthStore.has(this)) loadWorkspaces();
            else {
                getPreferences(MODE_PRIVATE).edit().remove("workspace").apply();
                showSignedOut();
            }
        }
    }
}
