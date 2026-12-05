package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.widget.EditText;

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
        button("重新登录", () -> startActivityForResult(new Intent(this, LoginActivity.class), LOGIN));
        button("退出登录", () -> new AlertDialog.Builder(this).setTitle("退出当前账号")
                .setMessage("清除这台手机保存的登录凭据。")
                .setNegativeButton("返回", null)
                .setPositiveButton("退出", (dialog, which) -> {
                    AuthStore.clear(this);
                    setResult(RESULT_OK);
                    finish();
                }).show());
        if (!AuthStore.has(this)) return;
        run(() -> Api.object(api.get("/api/me")), user -> {
            heading("个人资料");
            text(Api.first(user, "email"));
            EditText name = field("姓名", Api.first(user, "name"), false);
            button("保存姓名", () -> {
                String value = name.getText().toString().trim();
                if (value.isEmpty()) {
                    name.setError("请输入姓名");
                    return;
                }
                run(() -> api.send("PATCH", "/api/me", new JSONObject().put("name", value)),
                        ignored -> load());
            });
        });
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
