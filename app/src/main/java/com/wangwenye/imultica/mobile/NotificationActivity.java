package com.wangwenye.imultica.mobile;

import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

public final class NotificationActivity extends BaseActivity {
    private static final String ENDPOINT = "/api/notification-preferences";
    private static final String ON = "all";
    private static final String OFF = "muted";

    private final Map<String, Preference> preferences = new LinkedHashMap<>();
    private Button save;
    private boolean saving;
    private boolean applying;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        load();
    }

    private void load() {
        page("通知设置");
        if (workspaceId().isEmpty()) {
            text("请先选择工作区。");
            return;
        }
        text("正在读取工作区的通知设置…");
        run(() -> readPreferences(api.get(ENDPOINT)), this::showPreferences, failure -> {
            page("通知设置");
            text("无法读取工作区的通知设置。");
            button("重试", this::load);
            error(failure);
        });
    }

    private void showPreferences(JSONObject response) {
        page("通知设置");
        preferences.clear();

        heading("收件箱");
        text("选择要在此工作区的收件箱中接收的动态。");
        toggle("assignments", "任务分配", true);
        toggle("mentions", "提及我", true);
        toggle("reactions", "回应", true);
        toggle("status_changes", "任务状态变更", false);
        toggle("comments", "任务评论", true);
        toggle("squad_handoffs", "小队交接评论", true);
        toggle("updates", "任务变更", true);
        toggle("new_issues", "项目中的新任务", true);
        toggle("agent_activity", "智能体动态", true);
        toggle("others_issues", "接收他人任务的全部动态", false, "key_updates");
        text("适用于你因提交、评论或被提及而订阅的他人任务。关闭后仍接收提及、讨论串回复和交接。");

        heading("自动归档");
        text("你对任务执行以下操作时，可自动归档收件箱中该任务的通知。");
        toggle("auto_archive_completed", "将任务标为完成或关闭", true);
        toggle("auto_archive_on_agent_trigger", "触发智能体执行", true);
        toggle("auto_archive_on_comment", "添加评论", false);
        toggle("auto_archive_on_status", "将任务移至进行中的状态", false);
        toggle("auto_archive_on_assignee", "更改负责人", false);
        toggle("auto_archive_on_priority", "更改优先级", false);
        toggle("auto_archive_on_project", "更改项目", false);
        toggle("auto_archive_on_dates", "更改日期", false);
        toggle("auto_archive_on_labels", "更改标签", false);

        heading("系统通知");
        text("以下设置适用于支持系统通知的其他客户端。此 Android 版目前在收件箱内显示通知。");
        toggle("system_notifications", "允许弹出系统通知", true);
        toggle("chat_replies", "聊天回复的系统通知", true);

        save = new Button(this, null, android.R.attr.buttonStyle);
        save.setAllCaps(false);
        save.setText("保存更改");
        save.setTextSize(15);
        save.setMinHeight(dp(48));
        save.setOnClickListener(view -> savePreferences());
        body.addView(save, new LinearLayout.LayoutParams(-1, -2));
        applyPreferences(response);
    }

    private void toggle(String key, String label, boolean enabledByDefault) {
        toggle(key, label, enabledByDefault, OFF);
    }

    private void toggle(String key, String label, boolean enabledByDefault, String disabledValue) {
        Switch control = new Switch(this);
        control.setText(label);
        control.setTextSize(16);
        control.setTextColor(getColor(R.color.ink));
        control.setMinimumHeight(dp(48));
        control.setPadding(dp(2), dp(4), dp(2), dp(4));
        body.addView(control, new LinearLayout.LayoutParams(-1, -2));
        preferences.put(key, new Preference(label, enabledByDefault, disabledValue, control));
        control.setOnCheckedChangeListener((button, checked) -> {
            if (!applying) updateControls();
        });
    }

    private JSONObject readPreferences(Object response) throws IOException {
        JSONObject result = Api.object(response);
        JSONObject values = result.optJSONObject("preferences");
        if (values == null || !workspaceId().equalsIgnoreCase(result.optString("workspace_id"))) {
            throw new IOException("返回的通知设置与当前工作区不符。");
        }
        return values;
    }

    private void applyPreferences(JSONObject response) {
        applying = true;
        for (Map.Entry<String, Preference> entry : preferences.entrySet()) {
            Preference preference = entry.getValue();
            Object value = response.opt(entry.getKey());
            if (value == null || value == JSONObject.NULL) preference.saved = preference.enabledByDefault;
            else if (ON.equals(value)) preference.saved = true;
            else if (preference.disabledValue.equals(value)) preference.saved = false;
            else preference.saved = null;
            preference.control.setChecked(Boolean.TRUE.equals(preference.saved));
            preference.control.setText(preference.saved == null
                    ? preference.label + "（此版本无法编辑）" : preference.label);
        }
        applying = false;
        updateControls();
    }

    private void updateControls() {
        for (Preference preference : preferences.values()) {
            preference.control.setEnabled(!saving && preference.saved != null);
        }
        updateDependent("squad_handoffs", "comments");
        updateDependent("chat_replies", "system_notifications");
        save.setText(saving ? "正在保存…" : "保存更改");
        save.setEnabled(!saving && !changes().isEmpty());
    }

    private void updateDependent(String key, String parentKey) {
        Switch control = preferences.get(key).control;
        Switch parent = preferences.get(parentKey).control;
        control.setEnabled(control.isEnabled() && parent.isEnabled() && parent.isChecked());
    }

    private Map<String, String> changes() {
        Map<String, String> edits = new LinkedHashMap<>();
        for (Map.Entry<String, Preference> entry : preferences.entrySet()) {
            Preference preference = entry.getValue();
            boolean enabled = preference.control.isChecked();
            if (preference.saved != null && preference.saved != enabled) {
                edits.put(entry.getKey(), enabled ? ON : preference.disabledValue);
            }
        }
        return edits;
    }

    private void savePreferences() {
        Map<String, String> edits = changes();
        if (saving || edits.isEmpty()) return;
        saving = true;
        updateControls();
        run(() -> {
            // PATCH applies just the changed keys, including when another client edits this account.
            JSONObject request = new JSONObject().put("preferences", new JSONObject(edits));
            return readPreferences(api.send("PATCH", ENDPOINT, request));
        }, values -> {
            saving = false;
            applyPreferences(values);
            Toast.makeText(this, "通知设置已保存", Toast.LENGTH_SHORT).show();
        }, failure -> {
            saving = false;
            updateControls();
            error(failure);
        });
    }

    private static final class Preference {
        final String label;
        final boolean enabledByDefault;
        final String disabledValue;
        final Switch control;
        Boolean saved;

        Preference(String label, boolean enabledByDefault, String disabledValue, Switch control) {
            this.label = label;
            this.enabledByDefault = enabledByDefault;
            this.disabledValue = disabledValue;
            this.control = control;
        }
    }
}
