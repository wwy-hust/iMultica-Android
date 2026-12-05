package com.wangwenye.imultica.mobile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class IssueContext {
    private IssueContext() {}

    static final class Updates {
        JSONArray comments;
        JSONArray runs;
        String progressTask = "";
        String progress = "";
        boolean commentsUnavailable;
        boolean runsUnavailable;
    }

    static Updates fetch(Api api, String path) {
        Updates updates = new Updates();
        try {
            updates.comments = comments(api, path);
        } catch (Exception failure) {
            updates.commentsUnavailable = true;
        }
        try {
            updates.runs = entries(api.get(path + "/task-runs", "view", "timeline"), "tasks", "runs");
        } catch (Exception failure) {
            updates.runsUnavailable = true;
        }
        if (updates.runs != null) {
            JSONObject latest = null;
            for (int i = 0; i < updates.runs.length(); i++) {
                JSONObject item = updates.runs.optJSONObject(i);
                if (item == null || item.optBoolean("restricted")
                        || !"running".equals(Api.first(item, "status"))) continue;
                if (latest == null || time(Api.first(item, "created_at"))
                        .isAfter(time(Api.first(latest, "created_at")))) latest = item;
            }
            updates.progressTask = Api.first(latest, "id", "task_id");
            if (!updates.progressTask.isEmpty()) {
                try {
                    updates.progress = latestProgress(entries(
                            api.get("/api/tasks/" + Api.segment(updates.progressTask) + "/messages"), "messages"));
                } catch (Exception ignored) {
                    // The run state remains visible when its transcript is unavailable.
                }
            }
        }
        return updates;
    }

    private static JSONArray entries(Object response, String... keys) throws IOException {
        if (response instanceof JSONArray) return (JSONArray) response;
        JSONObject value = Api.object(response);
        for (String key : keys) {
            JSONArray result = value.optJSONArray(key);
            if (result != null) return result;
        }
        throw new IOException("无法识别任务上下文的返回格式。");
    }

    private static JSONArray comments(Api api, String path) throws Exception {
        try {
            return entries(api.get(path + "/timeline"), "timeline", "entries");
        } catch (Api.HttpError failure) {
            if (failure.status != 404 && failure.status != 405 && failure.status != 501) throw failure;
            JSONArray older = entries(api.get(path + "/comments"), "comments");
            JSONArray result = new JSONArray();
            for (int index = 0; index < older.length(); index++) {
                JSONObject comment = older.optJSONObject(index);
                if (comment == null) continue;
                result.put(toTimelineComment(comment, Api.first(comment, "author_name")));
            }
            return result;
        }
    }

    static JSONObject toTimelineComment(JSONObject comment, String name) throws org.json.JSONException {
        return new JSONObject(comment.toString())
                .put("comment_type", Api.first(comment, "type")).put("type", "comment")
                .put("actor_type", Api.first(comment, "author_type"))
                .put("actor_id", Api.first(comment, "author_id")).put("actor_name", name);
    }

    static final class Item {
        final JSONObject data;
        final boolean run;
        final String content;
        final String when;

        Item(JSONObject data, boolean run, String content, String when) {
            this.data = data;
            this.run = run;
            this.content = content;
            this.when = when;
        }

        String taskId() {
            return run ? Api.first(data, "id", "task_id") : Api.first(data, "source_task_id");
        }
    }

    static List<Item> combine(JSONArray comments, JSONArray runs) {
        List<Item> items = new ArrayList<>();
        Set<String> published = new HashSet<>();
        for (int i = 0; comments != null && i < comments.length(); i++) {
            JSONObject item = comments.optJSONObject(i);
            if (item == null || !"comment".equals(Api.first(item, "type"))) continue;
            String source = Api.first(item, "source_task_id");
            if (!source.isEmpty() && "agent".equals(Api.first(item, "actor_type"))) published.add(source);
            if (!item.isNull("deleted_at")) continue;
            String content = Api.first(item, "content");
            JSONArray attachments = item.optJSONArray("attachments");
            if (content.isEmpty() && (attachments == null || attachments.length() == 0)) continue;
            items.add(new Item(item, false, content, Api.first(item, "created_at")));
        }
        for (int i = 0; runs != null && i < runs.length(); i++) {
            JSONObject task = runs.optJSONObject(i);
            if (task == null || task.optBoolean("restricted") || "quick_create".equals(Api.first(task, "kind"))) continue;
            String id = Api.first(task, "id", "task_id");
            String state = Api.first(task, "status");
            if (id.isEmpty()) continue;
            boolean active = isActive(state);
            if (!active && (published.contains(id) || !"completed".equals(state))) continue;
            String result = active ? "" : Api.first(task.optJSONObject("result"), "comment");
            if (!active && result.trim().isEmpty()) continue;
            String when = active ? Api.first(task, "created_at", "started_at")
                    : Api.first(task, "completed_at", "created_at");
            items.add(new Item(task, true, result, when));
        }
        items.sort(Comparator.comparing((Item item) -> item.run && isActive(Api.first(item.data, "status")))
                .thenComparing(item -> time(item.when)));
        return items;
    }

    static boolean isActive(String status) {
        return "queued".equals(status) || "dispatched".equals(status)
                || "waiting_local_directory".equals(status) || "running".equals(status)
                || "starting".equals(status) || "pending".equals(status);
    }

    private static String latestProgress(JSONArray messages) {
        JSONObject latest = null;
        long sequence = -1;
        for (int i = 0; i < messages.length(); i++) {
            JSONObject message = messages.optJSONObject(i);
            if (message == null || message.optBoolean("details_hidden")) continue;
            String kind = Api.first(message, "type");
            if (!"text".equals(kind) && !"thinking".equals(kind) && !"error".equals(kind)) continue;
            if (Api.first(message, "content").trim().isEmpty()) continue;
            long next = message.optLong("seq", i);
            if (next < sequence) continue;
            latest = message;
            sequence = next;
        }
        String value = Api.first(latest, "content").trim();
        for (String line : value.split("\\R")) {
            if (!line.trim().isEmpty()) {
                String summary = line.trim();
                int length = summary.codePointCount(0, summary.length());
                return length > 180 ? summary.substring(0, summary.offsetByCodePoints(0, 180)) + "…" : summary;
            }
        }
        return "";
    }

    private static Instant time(String text) {
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException invalid) {
            return Instant.MIN;
        }
    }
}
