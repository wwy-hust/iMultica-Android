package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

public final class SettingsActivity extends BaseActivity {
    private static final int LOGIN = 53;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        load();
    }

    private void load() {
        page("账号设置");
        if (!AuthStore.has(this)) {
            statePanel("尚未登录", "", "重新登录", this::openLogin);
            return;
        }
        heading("个人资料");
        TextView status = label("正在读取个人资料…", 14, R.color.muted);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(status);
        showAccountActions();
        run(() -> Api.object(api.get("/api/me")), this::showProfile, failure -> {
            body.removeAllViews();
            statePanel("个人资料暂时无法读取", "", "重试", this::load);
            showAccountActions();
            error(failure);
        });
    }

    private void showProfile(JSONObject user) {
        body.removeAllViews();
        heading("个人资料");
        String email = Api.first(user, "email");
        if (!email.isEmpty()) text(email);
        TextView nameLabel = label("姓名", 14, R.color.ink);
        nameLabel.setPadding(0, dp(8), 0, dp(4));
        body.addView(nameLabel);
        EditText name = field("姓名", Api.first(user, "name"), false);
        name.setId(View.generateViewId());
        nameLabel.setLabelFor(name.getId());
        Button save = actionButton("保存姓名", true, null);
        save.setOnClickListener(view -> saveName(name, save));
        body.addView(save);
        showAccountActions();
        focusPage();
    }

    private void saveName(EditText name, Button save) {
        String value = name.getText().toString().trim();
        if (value.isEmpty()) {
            name.setError("请输入姓名");
            return;
        }
        save.setText("正在保存…");
        save.setEnabled(false);
        name.setEnabled(false);
        run(() -> api.send("PATCH", "/api/me", new JSONObject().put("name", value)),
                ignored -> {
                    Toast.makeText(this, "姓名已保存", Toast.LENGTH_SHORT).show();
                    load();
                }, failure -> {
                    save.setText("保存姓名");
                    save.setEnabled(true);
                    name.setEnabled(true);
                    error(failure);
                });
    }

    private void showAccountActions() {
        heading("登录与退出");
        row("重新登录", "", this::openLogin);
        row("退出登录", "", () -> new AlertDialog.Builder(this).setTitle("退出当前账号")
                .setMessage("将清除这台手机保存的登录凭据和任务、对话草稿。")
                .setNegativeButton("返回", null)
                .setPositiveButton("退出", (dialog, which) -> {
                    AuthStore.clear(this);
                    setResult(RESULT_OK);
                    finish();
                }).show());
    }

    private void openLogin() {
        startActivityForResult(new Intent(this, LoginActivity.class), LOGIN);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == LOGIN && result == RESULT_OK) {
            setResult(RESULT_OK);
            load();
        }
    }
}
