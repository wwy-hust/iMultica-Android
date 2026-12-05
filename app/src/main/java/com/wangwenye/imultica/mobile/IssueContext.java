package com.wangwenye.imultica.mobile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class IssueContext {
    private IssueContext() {}

    static final class Updates {
        JSONArray comments;
        JSONArray runs;
        JSONObject execution;
        String progressTask = "";
        String progress = "";
        boolean progressUnavailable;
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
        updates.execution = preferredRun(updates.runs);
        if ("running".equals(Api.first(updates.execution, "status"))) {
            updates.progressTask = runId(updates.execution);
            if (!updates.progressTask.isEmpty()) {
                try {
                    updates.progress = latestProgress(entries(
                            api.get("/api/tasks/" + Api.segment(updates.progressTask) + "/messages"), "messages"));
                } catch (Exception ignored) {
                    updates.progressUnavailable = true;
                }
            }
        }
        return updates;
    }

    static JSONArray entries(Object response, String... keys) throws IOException {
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
            String id = runId(task);
            String reply = completedReply(task);
            if (!reply.isEmpty() && !published.contains(id)) {
                items.add(new Item(task, true, reply, Api.first(task, "completed_at", "created_at")));
            }
        }
        items.sort(Comparator.comparing((Item item) -> time(item.when))
                .thenComparing(item -> Api.first(item.data, "id", "task_id")));
        return items;
    }

    static boolean sameCompletedReplies(JSONArray first, JSONArray second) {
        return completedReplyKeys(first).equals(completedReplyKeys(second));
    }

    private static List<List<String>> completedReplyKeys(JSONArray runs) {
        List<List<String>> keys = new ArrayList<>();
        for (int i = 0; runs != null && i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            String reply = completedReply(run);
            if (!reply.isEmpty()) keys.add(Arrays.asList(runId(run), reply,
                    Api.first(run, "agent_id"), Api.first(run, "completed_at", "created_at")));
        }
        keys.sort(Comparator.comparing(key -> key.get(0)));
        return keys;
    }

    private static String completedReply(JSONObject run) {
        if (!isDialogueRun(run) || !"completed".equals(Api.first(run, "status"))) return "";
        String reply = Api.first(run.optJSONObject("result"), "comment");
        return reply.trim().isEmpty() ? "" : reply;
    }

    static JSONObject preferredRun(JSONArray runs) {
        JSONObject preferred = null;
        for (int i = 0; runs != null && i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (isDialogueRun(run) && (preferred == null || compareRuns(run, preferred) > 0)) preferred = run;
        }
        return preferred;
    }

    static String supplementRun(JSONArray runs, String agent) {
        JSONObject selected = null;
        for (int i = 0; runs != null && i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (isDialogueRun(run) && run.optBoolean("can_supplement")
                    && "running".equals(Api.first(run, "status")) && agent.equals(Api.first(run, "agent_id"))
                    && (selected == null || compareRuns(run, selected) > 0)) {
                selected = run;
            }
        }
        return runId(selected);
    }

    static boolean canShowRun(JSONObject run) {
        return run != null && !run.optBoolean("restricted") && !runId(run).isEmpty();
    }

    private static boolean isDialogueRun(JSONObject run) {
        return canShowRun(run) && !"quick_create".equals(Api.first(run, "kind"));
    }

    static String runId(JSONObject run) {
        return Api.first(run, "id", "task_id");
    }

    static String runTime(JSONObject run) {
        String status = Api.first(run, "status");
        return isActive(status) ? Api.first(run, "started_at", "dispatched_at", "created_at")
                : Api.first(run, "completed_at", "created_at");
    }

    static String runState(String status) {
        if ("dispatched".equals(status)) return "已派发";
        if ("waiting_local_directory".equals(status)) return "等待运行目录";
        return status.isEmpty() ? "状态待确认" : IssueText.runStatus(status);
    }

    static String agentName(JSONObject run) {
        return run == null ? "" : Api.first(run.optJSONObject("agent"), "name");
    }

    private static int compareRuns(JSONObject one, JSONObject two) {
        int comparison = Integer.compare(runRank(one), runRank(two));
        if (comparison != 0) return comparison;
        comparison = time(runTime(one)).compareTo(time(runTime(two)));
        return comparison != 0 ? comparison : runId(one).compareTo(runId(two));
    }

    private static int runRank(JSONObject run) {
        String status = Api.first(run, "status");
        if ("running".equals(status)) return 3;
        return isActive(status) ? 2 : 1;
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
            if (!"text".equals(kind) && !"error".equals(kind)) continue;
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
