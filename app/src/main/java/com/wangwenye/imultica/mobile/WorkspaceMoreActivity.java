package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;

public final class WorkspaceMoreActivity extends BaseActivity {
    private static final int SETTINGS = 83;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        show();
    }

    private void show() {
        page("更多");
        heading("工作区");
        row("项目", "项目进度与规划", () -> manage("projects"));
        row("知识库", "工作区文档", () -> startActivity(workspaceScreen(DocsActivity.class)));
        row("智能体与运行时", "管理智能体和执行设备", this::agentSettings);
        row("工作区管理", "成员、工作流和自动化", () -> manage(null));
        row("通知偏好", "收件箱通知与自动归档", () -> startActivity(workspaceScreen(NotificationActivity.class)));
        heading("账号");
        row("切换工作区", "", () -> startActivity(
                new Intent(this, MainActivity.class).putExtra("choose_workspace", true)));
        row("账号设置", "", () -> startActivityForResult(
                workspaceScreen(SettingsActivity.class), SETTINGS));
    }

    private void agentSettings() {
        new AlertDialog.Builder(this).setTitle("智能体与运行时")
                .setItems(new String[]{"智能体", "运行时"}, (dialog, which) ->
                        manage(which == 0 ? "agents" : "runtimes"))
                .setNegativeButton("返回", null).show();
    }

    private void manage(String section) {
        Intent intent = workspaceScreen(ManageActivity.class);
        if (section != null) intent.putExtra("section", section);
        startActivity(intent);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != SETTINGS || result != RESULT_OK) return;
        startActivity(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }
}
