package com.wangwenye.imultica.mobile;

import android.content.Intent;
import android.os.Bundle;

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
        page("工作区", chooseWorkspace);
        text("正在载入工作区…");
        run(() -> Api.array(api.get("/api/workspaces"), "workspaces"), this::choose,
                failure -> {
                    body.removeAllViews();
                    primaryButton("重新加载工作区", this::loadWorkspaces);
                    button("账号设置", this::openSettings);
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
        if (workspaces.length() == 0) text("该账号没有可访问的工作区。");
        for (int index = 0; index < workspaces.length(); index++) {
            JSONObject workspace = workspaces.optJSONObject(index);
            if (Api.first(workspace, "id").isEmpty()) continue;
            row(Api.first(workspace, "name", "slug"), workspace == remembered ? "当前工作区" : "",
                    () -> enter(workspace));
        }
        button("刷新工作区", this::loadWorkspaces);
        button("账号设置", this::openSettings);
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
