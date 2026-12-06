package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class BoardActivity extends BaseActivity {
    private static final int PAGE_SIZE = 20;
    private static final int ISSUE_DETAIL = 101;
    private final List<Column> columns = new ArrayList<>();
    private HorizontalScrollView horizontal;
    private String project;
    private String projectTitle;
    private int savedHorizontal;
    private boolean moving;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        project = getIntent().getStringExtra("project_id");
        projectTitle = getIntent().getStringExtra("project_title");
        if (state != null) savedHorizontal = state.getInt("board_scroll");
        loadBoard();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("board_scroll", horizontal == null ? savedHorizontal : horizontal.getScrollX());
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == ISSUE_DETAIL && resultCode == RESULT_OK) loadBoard();
    }

    private void loadBoard() {
        if (horizontal != null) savedHorizontal = horizontal.getScrollX();
        horizontal = null;
        columns.clear();
        page(projectTitle == null || projectTitle.isEmpty() ? "任务看板" : projectTitle + "看板");
        toolbarAction("刷新", () -> {
            if (!moving) loadBoard();
        });
        TextView loading = label("正在载入看板…", 14, R.color.muted);
        loading.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(loading);
        run(() -> array(api.get("/api/issue-statuses"), "statuses"), statuses -> {
            body.removeView(loading);
            showColumns(statuses);
        }, failure -> {
            loading.setText("看板暂时无法载入。");
            body.addView(quietButton("重试", this::loadBoard));
            error(failure);
        });
    }

    private void showColumns(JSONArray statuses) {
        HorizontalScrollView board = new HorizontalScrollView(this);
        horizontal = board;
        board.setFillViewport(true);
        board.setHorizontalScrollBarEnabled(true);
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        board.addView(track);
        int columnWidth = Math.max(dp(220), Math.min(dp(330),
                getResources().getDisplayMetrics().widthPixels - dp(72)));
        for (int i = 0; i < statuses.length(); i++) {
            JSONObject status = statuses.optJSONObject(i);
            String key = Api.first(status, "key");
            if (key.isEmpty() || !Api.first(status, "archived_at").isEmpty()) continue;
            Column column = new Column(key, IssueText.statusOption(status));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(columnWidth, -2);
            params.setMarginEnd(dp(10));
            track.addView(column.panel, params);
            columns.add(column);
        }
        if (columns.isEmpty()) {
            text("工作区没有可显示的任务状态。");
            return;
        }
        if (columns.size() > 1) {
            TextView hint = label("左右滑动切换状态列", 13, R.color.muted);
            hint.setPadding(0, 0, 0, dp(8));
            body.addView(hint);
        }
        body.addView(board, new LinearLayout.LayoutParams(-1, -2));
        board.setOnScrollChangeListener((view, x, y, previousX, previousY) -> loadVisible(board));
        board.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (horizontal != board) return;
            if (oldRight == oldLeft) board.scrollTo(savedHorizontal, 0);
            loadVisible(board);
        });
    }

    private void loadVisible(HorizontalScrollView board) {
        if (horizontal != board || board.getWidth() == 0) return;
        int left = board.getScrollX();
        int right = left + board.getWidth() + dp(48);
        for (Column column : columns) {
            if (column.panel.getRight() > left && column.panel.getLeft() < right && !column.started) {
                loadColumn(column);
            }
        }
    }

    private void loadColumn(Column column) {
        if (column.loading) return;
        column.started = true;
        column.loading = true;
        column.footer.setText("正在加载…");
        column.footer.setEnabled(false);
        int offset = column.offset;
        run(() -> object(api.get("/api/issues", "status", column.key, "project_id", project,
                "include_closed", "true", "limit", String.valueOf(PAGE_SIZE),
                "offset", String.valueOf(offset))), page -> {
            column.loading = false;
            JSONArray issues = page.optJSONArray("issues");
            if (issues == null) {
                showColumnError(column, "服务返回了无法识别的任务列表");
                return;
            }
            int total = page.optInt("total", -1);
            if (total >= 0) column.heading.setText(column.name + " · " + total);
            for (int i = 0; i < issues.length(); i++) {
                JSONObject issue = issues.optJSONObject(i);
                String id = Api.first(issue, "id");
                if (!id.isEmpty() && column.displayed.add(id)) column.entries.addView(card(column, issue, id));
            }
            if (offset == 0 && issues.length() == 0) column.entries.addView(label("暂无任务", 14, R.color.muted));
            column.offset = offset + issues.length();
            column.notice.setVisibility(View.GONE);
            boolean hasMore = issues.length() > 0 && (total >= 0 ? column.offset < total : issues.length() == PAGE_SIZE);
            column.footer.setVisibility(hasMore ? View.VISIBLE : View.GONE);
            column.footer.setText("加载更多");
            column.footer.setEnabled(hasMore);
        }, failure -> showColumnError(column, failure.getMessage()));
    }

    private void showColumnError(Column column, String message) {
        column.loading = false;
        column.notice.setText(message == null || message.isEmpty() ? "加载失败" : message);
        column.notice.setVisibility(View.VISIBLE);
        column.footer.setText("重试");
        column.footer.setVisibility(View.VISIBLE);
        column.footer.setEnabled(true);
    }

    private LinearLayout card(Column column, JSONObject issue, String id) {
        String title = Api.first(issue, "title");
        String identifier = Api.first(issue, "identifier");
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(shape(R.color.surface, R.color.line, 12));
        card.setPadding(dp(4), dp(4), dp(4), 0);
        Button view = quietButton(title, () -> {
            if (!moving) startActivityForResult(workspaceScreen(IssueDetailActivity.class)
                    .putExtra("issue_id", id), ISSUE_DETAIL);
        });
        view.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setTextColor(getColor(R.color.ink));
        view.setTextSize(16);
        if (!identifier.isEmpty()) {
            SpannableString heading = new SpannableString(title + "\n" + identifier);
            int start = title.length() + 1;
            heading.setSpan(new RelativeSizeSpan(0.8f), start, heading.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            heading.setSpan(new ForegroundColorSpan(getColor(R.color.muted)), start, heading.length(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            view.setText(heading);
        }
        card.addView(view, new LinearLayout.LayoutParams(-1, -2));
        Button change = quietButton("移动任务", () -> selectStatus(column, issue, id));
        change.setContentDescription("移动任务 " + identifier + " " + title);
        LinearLayout.LayoutParams action = new LinearLayout.LayoutParams(-2, -2);
        action.gravity = Gravity.END;
        card.addView(change, action);
        LinearLayout.LayoutParams spacing = new LinearLayout.LayoutParams(-1, -2);
        spacing.bottomMargin = dp(8);
        card.setLayoutParams(spacing);
        return card;
    }

    private void selectStatus(Column source, JSONObject issue, String id) {
        if (moving) return;
        ArrayList<Column> destinations = new ArrayList<>();
        ArrayList<String> labels = new ArrayList<>();
        for (Column candidate : columns) {
            if (candidate == source) continue;
            destinations.add(candidate);
            labels.add(candidate.name);
        }
        if (labels.isEmpty()) {
            Toast.makeText(this, "没有其他可选状态。", Toast.LENGTH_SHORT).show();
            return;
        }
        showActionSheet("移动到", labels.toArray(new String[0]),
                which -> confirmMove(source, destinations.get(which), issue, id));
    }

    private void confirmMove(Column source, Column target, JSONObject issue, String id) {
        new AlertDialog.Builder(this)
                .setTitle("移到「" + target.name + "」")
                .setMessage(Api.first(issue, "title") + "\n\n按工作流移动可能立即启动智能体。仅改状态会暂缓启动。")
                .setPositiveButton("仅改状态", (dialog, which) -> updateStatus(source, target, id, true))
                .setNeutralButton("按工作流", (dialog, which) -> updateStatus(source, target, id, false))
                .setNegativeButton("取消", null).show();
    }

    private void updateStatus(Column source, Column target, String id, boolean suppress) {
        if (moving) return;
        moving = true;
        String path = "/api/issues/" + Api.segment(id);
        run(() -> {
            JSONObject current = object(api.get(path));
            if (!source.key.equals(Api.first(current, "status"))) {
                throw new IllegalStateException("任务状态已变化，请刷新看板后再移动。");
            }
            return api.send("PUT", path, new JSONObject().put("status", target.key).put("suppress_run", suppress));
        }, changed -> {
            moving = false;
            Toast.makeText(this, "已移到「" + target.name + "」", Toast.LENGTH_SHORT).show();
            loadBoard();
        }, failure -> {
            moving = false;
            error(failure);
        });
    }

    private static JSONObject object(Object value) {
        if (value instanceof JSONObject) return (JSONObject) value;
        throw new IllegalStateException("服务返回了无法识别的看板数据");
    }

    private static JSONArray array(Object value, String key) {
        JSONArray array = object(value).optJSONArray(key);
        if (array != null) return array;
        throw new IllegalStateException("服务返回了无法识别的状态列表");
    }

    private final class Column {
        final String key;
        final String name;
        final LinearLayout panel = new LinearLayout(BoardActivity.this);
        final LinearLayout entries = new LinearLayout(BoardActivity.this);
        final TextView heading;
        final TextView notice = label("", 14, R.color.muted);
        final Button footer;
        final Set<String> displayed = new HashSet<>();
        boolean started;
        boolean loading;
        int offset;

        Column(String key, String name) {
            this.key = key;
            this.name = name;
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(dp(8), dp(8), dp(8), dp(8));
            panel.setBackground(shape(R.color.page_background, R.color.line, 12));
            heading = label(name, 16, R.color.ink);
            heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            heading.setPadding(dp(2), dp(4), dp(2), dp(10));
            entries.setOrientation(LinearLayout.VERTICAL);
            notice.setVisibility(View.GONE);
            footer = quietButton("加载任务", () -> loadColumn(this));
            panel.addView(heading);
            panel.addView(entries);
            panel.addView(notice);
            panel.addView(footer, new LinearLayout.LayoutParams(-1, -2));
        }
    }
}
