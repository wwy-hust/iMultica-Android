package com.wangwenye.imultica.mobile;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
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
    private LinearLayout switches;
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
            statePanel("请先选择工作区", "", null, null);
            return;
        }
        TextView loading = label("正在读取工作区的通知设置…", 14, R.color.muted);
        loading.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(loading);
        run(() -> readPreferences(api.get(ENDPOINT)), this::showPreferences, failure -> {
            body.removeView(loading);
            statePanel("无法读取工作区的通知设置", "", "重试", this::load);
            error(failure);
        });
    }

    private void showPreferences(JSONObject response) {
        page("通知设置");
        preferences.clear();

        String workspace = workspaceName();
        startGroup("收件箱", workspace.isEmpty()
                ? "选择此工作区的收件箱通知。" : "适用于 " + workspace + " 的收件箱通知。");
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
        groupNote("适用于你因提交、评论或被提及而订阅的他人任务。关闭后仍接收提及、讨论串回复和交接。");

        startGroup("自动归档", "选择哪些任务操作会自动归档相关通知。");
        toggle("auto_archive_completed", "将任务标为完成或关闭", true);
        toggle("auto_archive_on_agent_trigger", "触发智能体执行", true);
        toggle("auto_archive_on_comment", "添加评论", false);
        toggle("auto_archive_on_status", "将任务移至进行中的状态", false);
        toggle("auto_archive_on_assignee", "更改负责人", false);
        toggle("auto_archive_on_priority", "更改优先级", false);
        toggle("auto_archive_on_project", "更改项目", false);
        toggle("auto_archive_on_dates", "更改日期", false);
        toggle("auto_archive_on_labels", "更改标签", false);

        startGroup("系统通知", "适用于支持系统通知的客户端。当前安卓客户端在收件箱内显示通知。");
        toggle("system_notifications", "允许弹出系统通知", true);
        toggle("chat_replies", "聊天回复的系统通知", true);

        save = actionButton("保存更改", true, this::savePreferences);
        LinearLayout actions = new LinearLayout(this);
        actions.setPadding(dp(16), dp(8), dp(16), dp(8));
        actions.setBackgroundColor(getColor(R.color.surface));
        actions.addView(save, new LinearLayout.LayoutParams(-1, -2));
        dock(actions);
        applyPreferences(response);
    }

    private void startGroup(String title, String description) {
        heading(title);
        TextView intro = label(description, 13, R.color.muted);
        intro.setPadding(0, 0, 0, dp(8));
        body.addView(intro);
        switches = new LinearLayout(this);
        switches.setOrientation(LinearLayout.VERTICAL);
        switches.setPadding(dp(12), 0, dp(12), 0);
        switches.setBackground(shape(R.color.surface, R.color.line, 12));
        body.addView(switches, new LinearLayout.LayoutParams(-1, -2));
    }

    private void groupNote(String message) {
        TextView note = label(message, 13, R.color.muted);
        note.setPadding(0, dp(4), 0, dp(12));
        switches.addView(note);
    }

    private void toggle(String key, String label, boolean enabledByDefault) {
        toggle(key, label, enabledByDefault, OFF);
    }

    private void toggle(String key, String label, boolean enabledByDefault, String disabledValue) {
        Switch control = new Switch(this);
        control.setText(label);
        control.setTextSize(16);
        control.setMinimumHeight(dp(48));
        control.setPadding(0, dp(8), 0, dp(8));
        control.setSwitchPadding(dp(12));
        if (switches.getChildCount() > 0) {
            View divider = new View(this);
            divider.setBackgroundColor(getColor(R.color.line));
            switches.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        }
        switches.addView(control, new LinearLayout.LayoutParams(-1, -2));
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
