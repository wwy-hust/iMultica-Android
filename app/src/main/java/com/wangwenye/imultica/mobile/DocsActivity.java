package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

public final class DocsActivity extends BaseActivity {
    private static final String DOCS = "/api/docs";
    private static final String FOLDERS = "/api/doc-folders";
    private static final int SEARCH_PAGE = 30;
    private static final int TEXT_PAGE = 24_000;
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private JSONObject tree;
    private String folderId = "";
    private String docId = "";
    private String searchQuery = "";
    private boolean searching;
    private Runnable backAction;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            folderId = state.getString("folder", "");
            docId = state.getString("doc", "");
            searchQuery = state.getString("query", "");
            searching = state.getBoolean("searching");
        }
        if (!docId.isEmpty()) showDoc(docId);
        else if (searching) showSearch();
        else showFolder(folderId);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("folder", folderId);
        state.putString("doc", docId);
        state.putString("query", searchQuery);
        state.putBoolean("searching", searching);
    }

    @Override
    public void onBackPressed() {
        if (backAction == null) super.onBackPressed();
        else navigate(backAction);
    }

    private void navigate(Runnable target) {
        target.run();
        animatePageChange();
    }

    private void screen(String title, Runnable back) {
        backAction = back;
        page(title);
    }

    private void showFolder(String id) {
        folderId = id;
        docId = "";
        searching = false;
        if (tree != null) {
            renderFolder(id);
            return;
        }
        screen("知识库", id.isEmpty() ? null : () -> showFolder(""));
        fetchFolder(id);
    }

    private void fetchFolder(String id) {
        TextView waiting = tree == null ? label("正在载入知识库…", 14, R.color.muted) : null;
        if (waiting != null) {
            waiting.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            body.addView(waiting);
        }
        run(() -> {
            JSONObject result = record(api.get(DOCS));
            collection(result, "folders");
            collection(result, "docs");
            return result;
        }, result -> {
            tree = result;
            renderFolder(id);
        }, failure -> {
            if (waiting != null) {
                body.removeView(waiting);
                statePanel("知识库暂时无法载入", "", "重试", () -> showFolder(id));
            }
            error(failure);
        });
    }

    private void renderFolder(String id) {
        JSONArray folders = tree.optJSONArray("folders");
        JSONArray docs = tree.optJSONArray("docs");
        JSONObject folder = find(folders, id);
        if (!id.isEmpty() && folder == null) {
            showFolder("");
            text("该文件夹已移动或移除。");
            return;
        }
        String parent = value(folder, "parent_id");
        screen(folder == null ? "知识库" : titleOf(folder), folder == null ? null : () -> showFolder(parent));
        toolbarIcon(R.drawable.ic_search, "查找文档", () -> navigate(this::showSearch));
        toolbarOverflow("知识库选项", () -> openFolderOptions(id, folder));
        primaryButton("新建文档", () -> editDoc(null));
        boolean hasFolders = false;
        for (int i = 0; i < folders.length(); i++) {
            JSONObject child = folders.optJSONObject(i);
            String childId = value(child, "id");
            if (childId.isEmpty() || !id.equals(value(child, "parent_id"))) continue;
            if (!hasFolders) heading("文件夹");
            hasFolders = true;
            row(titleOf(child), "", () -> navigate(() -> showFolder(childId)));
        }
        boolean hasDocs = false;
        for (int i = 0; i < docs.length(); i++) {
            JSONObject document = docs.optJSONObject(i);
            String childId = value(document, "id");
            if (childId.isEmpty() || !id.equals(value(document, "folder_id"))) continue;
            if (!hasDocs) heading("文档");
            hasDocs = true;
            row(titleOf(document), when(document, "updated_at"), () -> navigate(() -> showDoc(childId)));
        }
        if (!hasFolders && !hasDocs) statePanel("此处还没有文档或文件夹", "", null, null);
    }

    private void openFolderOptions(String id, JSONObject folder) {
        String[] actions = folder == null ? new String[]{"新建文件夹", "刷新"}
                : new String[]{"新建文件夹", "重命名文件夹", "刷新"};
        showActionSheet("知识库选项", actions, which -> {
            if (which == 0) editFolder(null);
            else if (folder != null && which == 1) editFolder(folder);
            else fetchFolder(id);
        });
    }

    private void showSearch() {
        searching = true;
        docId = "";
        screen("查找文档", () -> showFolder(folderId));
        EditText field = field("搜索标题和正文", searchQuery, false);
        Runnable search = () -> {
            String query = field.getText().toString().trim();
            if (query.isEmpty()) {
                field.setError("请输入搜索词");
                return;
            }
            searchQuery = query;
            showSearch();
        };
        field.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        field.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return false;
            search.run();
            return true;
        });
        primaryButton("搜索", search);
        if (!searchQuery.isEmpty()) appendSearchResults(searchQuery, 0, null);
    }

    private void appendSearchResults(String query, int offset, Button previous) {
        TextView waiting = offset == 0 ? label("正在搜索文档…", 14, R.color.muted) : null;
        if (waiting != null) {
            waiting.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            body.addView(waiting);
        }
        run(() -> collection(api.get(DOCS + "/search", "q", query,
                "limit", String.valueOf(SEARCH_PAGE), "offset", String.valueOf(offset)), "docs"), hits -> {
            if (waiting != null) body.removeView(waiting);
            if (previous != null) body.removeView(previous);
            if (hits.length() == 0) {
                statePanel(offset == 0 ? "未找到匹配的文档" : "已显示全部结果", "", null, null);
            }
            for (int i = 0; i < hits.length(); i++) {
                JSONObject hit = hits.optJSONObject(i);
                String id = value(hit, "id");
                if (id.isEmpty()) continue;
                row(titleOf(hit), Api.first(hit, "matched_snippet", "updated_at"), () -> navigate(() -> showDoc(id)));
            }
            if (hits.length() == SEARCH_PAGE) {
                Button more = quietButton("加载更多", null);
                more.setOnClickListener(view -> {
                    more.setEnabled(false);
                    appendSearchResults(query, offset + SEARCH_PAGE, more);
                });
                body.addView(more);
            }
        }, failure -> {
            if (waiting != null) {
                body.removeView(waiting);
                statePanel("搜索暂时不可用", "", null, null);
            } else {
                previous.setEnabled(true);
            }
            error(failure);
        });
    }

    private void backToList() {
        if (searching) showSearch();
        else showFolder(folderId);
    }

    private void showDoc(String id) {
        docId = id;
        screen("文档", this::backToList);
        TextView waiting = label("正在载入文档…", 14, R.color.muted);
        waiting.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(waiting);
        run(() -> document(api.get(docPath(id))), this::renderDoc, failure -> {
            body.removeView(waiting);
            statePanel("文档暂时无法载入", "", "重试", () -> showDoc(id));
            error(failure);
        });
    }

    private void renderDoc(JSONObject document) {
        String id = value(document, "id");
        docId = id;
        screen(titleOf(document), this::backToList);
        toolbarAction("讨论", () -> navigate(() -> showDiscussion(id)));
        toolbarOverflow("文档选项", () -> showActionSheet("文档选项",
                new String[]{"编辑文档", "历史版本", "刷新"}, which -> {
                    if (which == 0) editDoc(document);
                    else if (which == 1) navigate(() -> showVersions(document));
                    else run(() -> document(api.get(docPath(id))), this::renderDoc);
                }));
        TextView metadata = label("更新于 " + when(document, "updated_at") + " · 修订 "
                + document.optLong("revision"), 13, R.color.muted);
        metadata.setPadding(0, 0, 0, dp(12));
        body.addView(metadata);
        showMarkdown(value(document, "content"));
    }

    private void showMarkdown(String markdown) {
        if (markdown.isEmpty()) {
            statePanel("正文为空", "", null, null);
            return;
        }
        TextView reading = label("", 15, R.color.ink);
        reading.setTextIsSelectable(true);
        reading.setPadding(dp(12), dp(12), dp(12), dp(12));
        reading.setBackground(shape(R.color.surface, R.color.line, 12));
        if (markdown.length() <= TEXT_PAGE) {
            reading.setText(IssueMarkdown.render(markdown, getColor(R.color.accent_soft)));
            body.addView(reading, new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        TextView index = label("", 13, R.color.muted);
        index.setGravity(Gravity.CENTER);
        index.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Button previous = quietButton("上一段", null);
        Button next = quietButton("下一段", null);
        LinearLayout nav = new LinearLayout(this);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.addView(previous, new LinearLayout.LayoutParams(0, -2, 1));
        nav.addView(index, new LinearLayout.LayoutParams(0, -2, 1));
        nav.addView(next, new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(nav);
        body.addView(reading);
        int pages = (markdown.length() - 1) / TEXT_PAGE + 1;
        int[] current = {0};
        Runnable render = () -> {
            int from = boundary(markdown, current[0] * TEXT_PAGE);
            int to = boundary(markdown, Math.min(markdown.length(), (current[0] + 1) * TEXT_PAGE));
            reading.setText(markdown.substring(from, to));
            index.setText((current[0] + 1) + " / " + pages);
            previous.setEnabled(current[0] > 0);
            next.setEnabled(current[0] + 1 < pages);
        };
        previous.setOnClickListener(view -> {
            current[0]--;
            render.run();
        });
        next.setOnClickListener(view -> {
            current[0]++;
            render.run();
        });
        render.run();
    }

    private static int boundary(String text, int index) {
        return index > 0 && index < text.length() && Character.isLowSurrogate(text.charAt(index))
                && Character.isHighSurrogate(text.charAt(index - 1)) ? index - 1 : index;
    }

    private void editDoc(JSONObject document) {
        String id = value(document, "id");
        long revision = document == null ? 0 : document.optLong("revision");
        Form form = new Form();
        EditText title = form.input("标题", value(document, "title"), false);
        EditText markdown = form.input("Markdown 正文", value(document, "content"), true);
        EditText message = form.input("更新说明（选填）", "", false);
        String parent = folderId;
        form.show(id.isEmpty() ? "新建文档" : "编辑文档", "保存", editor -> {
            String submittedTitle = title.getText().toString().trim();
            if (!within(title, submittedTitle, 1, 300, "标题长度为 1–300 字")) return;
            String submittedMarkdown = markdown.getText().toString();
            if (submittedMarkdown.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 2 * 1024 * 1024) {
                markdown.setError("正文上限为 2 MB");
                return;
            }
            String submittedMessage = message.getText().toString().trim();
            if (!within(message, submittedMessage, 0, 500, "更新说明最多 500 字")) return;
            boolean creating = id.isEmpty();
            submit(editor, () -> {
                JSONObject payload = new JSONObject().put("title", submittedTitle)
                        .put("content", submittedMarkdown).put("message", submittedMessage);
                if (creating && !parent.isEmpty()) payload.put("folder_id", parent);
                if (!creating) payload.put("base_revision", revision);
                return document(api.send(creating ? "POST" : "PATCH", creating ? DOCS : docPath(id), payload));
            }, saved -> {
                tree = null;
                renderDoc(saved);
            }, failure -> showEditFailure(id, failure));
        });
    }

    private void showEditFailure(String id, Throwable failure) {
        if (failure instanceof Api.HttpError && ((Api.HttpError) failure).status == 409 && !id.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("文档已更新")
                    .setMessage("其他编辑已先保存。你的草稿仍在编辑框中。可以查看最新正文，比较并保留需要的改动。")
                    .setPositiveButton("查看最新版", (dialog, which) -> run(() -> document(api.get(docPath(id))), this::previewLatest))
                    .setNegativeButton("返回草稿", null).show();
        } else {
            error(failure);
        }
    }

    private void previewLatest(JSONObject current) {
        ScrollView pane = new ScrollView(this);
        TextView content = label(value(current, "content"), 15, R.color.ink);
        content.setPadding(dp(20), dp(12), dp(20), dp(12));
        content.setTextIsSelectable(true);
        pane.addView(content);
        new AlertDialog.Builder(this)
                .setTitle(titleOf(current) + " · 修订 " + current.optLong("revision"))
                .setView(pane)
                .setPositiveButton("返回草稿", null).show();
    }

    private void editFolder(JSONObject folder) {
        String id = value(folder, "id");
        String parent = folderId;
        Form form = new Form();
        EditText title = form.input("文件夹名称", value(folder, "title"), false);
        form.show(id.isEmpty() ? "新建文件夹" : "重命名文件夹", "保存", editor -> {
            String submitted = title.getText().toString().trim();
            if (!within(title, submitted, 1, 200, "名称长度为 1–200 字")) return;
            submit(editor, () -> {
                JSONObject payload = new JSONObject().put("title", submitted);
                if (id.isEmpty() && !parent.isEmpty()) payload.put("parent_id", parent);
                return record(api.send(id.isEmpty() ? "POST" : "PATCH",
                        id.isEmpty() ? FOLDERS : FOLDERS + "/" + Api.segment(id), payload));
            }, saved -> {
                tree = null;
                showFolder(parent);
            }, this::error);
        });
    }

    private void showDiscussion(String id) {
        screen("文档讨论", () -> showDoc(id));
        toolbarAction("刷新", () -> showDiscussion(id));
        primaryButton("发起讨论", () -> comment(id, ""));
        run(() -> collection(api.get(docPath(id) + "/comments"), "comments"), comments -> {
            if (comments.length() == 0) {
                statePanel("暂无讨论", "", null, null);
                return;
            }
            Map<String, List<JSONObject>> replies = new HashMap<>();
            List<JSONObject> roots = new ArrayList<>();
            for (int i = 0; i < comments.length(); i++) {
                JSONObject entry = comments.optJSONObject(i);
                if (entry == null) continue;
                String parent = value(entry, "parent_id");
                if (parent.isEmpty()) roots.add(entry);
                else replies.computeIfAbsent(parent, key -> new ArrayList<>()).add(entry);
            }
            for (JSONObject root : roots) {
                String rootId = value(root, "id");
                boolean resolved = !value(root, "resolved_at").isEmpty();
                heading(resolved ? "已解决的讨论" : "讨论");
                String quote = value(root, "anchor_quote");
                if (!quote.isEmpty()) text("引文 · " + quote);
                showComment(root);
                List<JSONObject> answers = replies.get(rootId);
                if (answers != null) {
                    for (JSONObject answer : answers) showComment(answer);
                }
                button("回复讨论", () -> comment(id, rootId));
                button(resolved ? "重新打开讨论" : "标为已解决", () -> {
                    String path = docPath(id) + "/comments/" + Api.segment(rootId);
                    run(() -> api.send("POST", path + (resolved ? "/reopen" : "/resolve"), null),
                            ignored -> showDiscussion(id));
                });
            }
        });
    }

    private void showComment(JSONObject comment) {
        String author = "agent".equals(value(comment, "author_type")) ? "智能体" : "成员";
        row(author + " · " + when(comment, "created_at"), value(comment, "content"), null);
    }

    private void comment(String id, String parent) {
        Form form = new Form();
        EditText message = form.input("讨论内容", "", true);
        form.show(parent.isEmpty() ? "发起讨论" : "回复讨论", "发布", editor -> {
            String submitted = message.getText().toString().trim();
            if (!within(message, submitted, 1, 20_000, "请输入 1–20,000 字")) return;
            submit(editor, () -> {
                JSONObject payload = new JSONObject().put("content", submitted);
                if (!parent.isEmpty()) payload.put("parent_id", parent);
                return record(api.send("POST", docPath(id) + "/comments", payload));
            }, saved -> showDiscussion(id), this::error);
        });
    }

    private void showVersions(JSONObject document) {
        String id = value(document, "id");
        screen("历史版本", () -> showDoc(id));
        toolbarAction("刷新", () -> showVersions(document));
        run(() -> collection(api.get(docPath(id) + "/versions"), "versions"), versions -> {
            if (versions.length() == 0) statePanel("暂无历史版本", "", null, null);
            for (int i = 0; i < versions.length(); i++) {
                JSONObject version = versions.optJSONObject(i);
                int number = version == null ? 0 : version.optInt("number");
                if (number <= 0) continue;
                String description = value(version, "message");
                row("第 " + number + " 版 · " + when(version, "created_at"),
                        description, () -> navigate(() -> showVersion(document, number)));
            }
        });
    }

    private void showVersion(JSONObject document, int number) {
        String id = value(document, "id");
        screen("第 " + number + " 版", () -> showVersions(document));
        run(() -> record(api.get(docPath(id) + "/versions/" + number)), version -> {
            heading(titleOf(version));
            String message = value(version, "message");
            if (!message.isEmpty()) text(message);
            toolbarOverflow("历史版本选项", () -> showActionSheet("历史版本选项",
                    new String[]{"恢复为新版本"}, which -> confirmRestore(document, number)));
            showMarkdown(value(version, "content"));
        });
    }

    private void confirmRestore(JSONObject document, int number) {
        String id = value(document, "id");
        new AlertDialog.Builder(this)
                .setTitle("恢复第 " + number + " 版")
                .setMessage("恢复会把历史内容保存为一个新版本，并保留现有历史。")
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复", (dialog, which) -> run(() -> document(api.send("PATCH", docPath(id),
                                new JSONObject().put("action", "restore").put("action_ref", number)
                                        .put("base_revision", document.optLong("revision")))),
                        saved -> {
                            tree = null;
                            renderDoc(saved);
                        }, failure -> {
                            if (failure instanceof Api.HttpError && ((Api.HttpError) failure).status == 409) {
                                new AlertDialog.Builder(this).setTitle("文档已更新")
                                        .setMessage("请查看最新内容后，再决定是否恢复历史版本。")
                                        .setPositiveButton("查看最新版", (notice, action) -> showDoc(id))
                                        .setNegativeButton("取消", null).show();
                            } else {
                                error(failure);
                            }
                        }))
                .show();
    }

    private <T> void submit(AlertDialog editor, Callable<T> operation, Consumer<T> success,
                            Consumer<Throwable> failure) {
        Button save = editor.getButton(AlertDialog.BUTTON_POSITIVE);
        Button cancel = editor.getButton(AlertDialog.BUTTON_NEGATIVE);
        save.setEnabled(false);
        cancel.setEnabled(false);
        editor.setCancelable(false);
        run(operation, result -> {
            editor.dismiss();
            success.accept(result);
        }, problem -> {
            save.setEnabled(true);
            cancel.setEnabled(true);
            editor.setCancelable(true);
            failure.accept(problem);
        });
    }

    private static boolean within(EditText field, String value, int lo, int hi, String message) {
        int count = value.codePointCount(0, value.length());
        if (count >= lo && count <= hi) return true;
        field.setError(message);
        return false;
    }

    private static String docPath(String id) {
        return DOCS + "/" + Api.segment(id);
    }

    private static JSONArray collection(Object result, String key) {
        JSONArray values = record(result).optJSONArray(key);
        if (values != null) return values;
        throw new IllegalStateException("服务返回了无法识别的列表");
    }

    private static JSONObject record(Object result) {
        if (result instanceof JSONObject) return (JSONObject) result;
        throw new IllegalStateException("服务返回了无法识别的记录");
    }

    private static JSONObject document(Object result) {
        JSONObject document = record(result);
        if (!value(document, "id").isEmpty() && document.optLong("revision") > 0 && document.has("content")) {
            return document;
        }
        throw new IllegalStateException("服务返回的文档缺少必要字段");
    }

    private static JSONObject find(JSONArray rows, String id) {
        if (id.isEmpty()) return null;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (id.equals(value(row, "id"))) return row;
        }
        return null;
    }

    private static String value(JSONObject row, String key) {
        return row == null || row.isNull(key) ? "" : row.optString(key);
    }

    private static String titleOf(JSONObject row) {
        String title = value(row, "title");
        return title.isEmpty() ? "未命名" : title;
    }

    private static String when(JSONObject row, String key) {
        String timestamp = value(row, key);
        if (timestamp.isEmpty()) return "时间未知";
        try {
            return OffsetDateTime.parse(timestamp).atZoneSameInstant(ZoneId.systemDefault()).format(TIMESTAMP);
        } catch (DateTimeParseException ignored) {
            return timestamp;
        }
    }

    private final class Form {
        private final LinearLayout fields = new LinearLayout(DocsActivity.this);
        private final ScrollView area = new ScrollView(DocsActivity.this);

        Form() {
            fields.setOrientation(LinearLayout.VERTICAL);
            fields.setPadding(dp(22), 0, dp(22), dp(8));
            area.addView(fields);
        }

        EditText input(String hint, String initial, boolean multiline) {
            EditText input = new EditText(DocsActivity.this);
            input.setId(View.generateViewId());
            input.setHint(hint);
            input.setTextSize(16);
            input.setInputType(InputType.TYPE_CLASS_TEXT | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
            if (multiline) {
                input.setGravity(Gravity.TOP);
                input.setMinLines(5);
                input.setMaxLines(12);
            } else {
                input.setSingleLine(true);
            }
            input.setText(initial);
            styleField(input);
            TextView label = DocsActivity.this.label(hint, 14, R.color.ink);
            label.setPadding(0, dp(12), 0, dp(4));
            label.setLabelFor(input.getId());
            fields.addView(label);
            fields.addView(input);
            return input;
        }

        void show(String title, String action, Consumer<AlertDialog> listener) {
            AlertDialog editor = new AlertDialog.Builder(DocsActivity.this)
                    .setTitle(title).setView(area)
                    .setPositiveButton(action, null).setNegativeButton("取消", null).create();
            editor.setOnShowListener(dialog -> editor.getButton(AlertDialog.BUTTON_POSITIVE)
                    .setOnClickListener(view -> listener.accept(editor)));
            editor.show();
        }
    }
}
