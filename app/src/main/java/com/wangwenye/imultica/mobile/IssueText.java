package com.wangwenye.imultica.mobile;

import org.json.JSONObject;

final class IssueText {
    private IssueText() {}

    static String status(JSONObject issue) {
        String override = Api.first(issue, "status_name");
        return override.isEmpty() ? statusName(Api.first(issue, "status")) : override;
    }

    static String statusOption(JSONObject status) {
        String name = Api.first(status, "name");
        return status.optBoolean("is_system") || name.isEmpty()
                ? statusName(Api.first(status, "key")) : name;
    }

    private static String statusName(String status) {
        switch (status) {
            case "triage":
            case "backlog": return "待规划";
            case "todo": return "待办";
            case "in_progress": return "进行中";
            case "in_review": return "审核中";
            case "done": return "已完成";
            case "blocked": return "阻塞";
            case "cancelled":
            case "canceled": return "已取消";
            case "duplicate": return "重复";
            default: return status;
        }
    }

    static String runStatus(String status) {
        switch (status) {
            case "queued":
            case "pending": return "排队中";
            case "starting": return "启动中";
            case "running": return "运行中";
            case "completed": return "已完成";
            case "failed": return "失败";
            case "canceled":
            case "cancelled": return "已取消";
            default: return status;
        }
    }

    static String date(String time) {
        if (time.isEmpty()) return "";
        try {
            java.time.Instant instant = java.time.Instant.parse(time);
            return java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm")
                    .withZone(java.time.ZoneId.systemDefault()).format(instant);
        } catch (java.time.DateTimeException invalid) {
            return time;
        }
    }
}
