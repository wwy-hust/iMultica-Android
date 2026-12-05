package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class ChatActivity extends BaseActivity {
    private static final String SESSIONS = "/api/chat/sessions";
    private static final int PAGE_SIZE = 40;
    private static final int PICK_ATTACHMENT = 31;
    private static final int SAVE_ATTACHMENT = 32;
    private static final long ROSTER_TTL_MS = 30_000;
    private static final long DRAFT_DELAY_MS = 350;
    private static final String DRAFT_KIND = "chat";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = () -> refreshThread(false);
    private final Runnable persistDraft = this::flushDraft;
    private final Map<String, JSONObject> unsavedDrafts = new LinkedHashMap<>();
    private final List<JSONObject> history = new ArrayList<>();
    private final Map<String, AgentSummary> agents = new LinkedHashMap<>();
    private final Map<String, View> messageRows = new LinkedHashMap<>();
    private final Set<String> unseenReplies = new LinkedHashSet<>();

    private JSONObject session;
    private ConversationDrafts draftStore;
    private JSONArray draftAttachments = new JSONArray();
    private String submissionFingerprint = "";
    private String submissionId = "";
    private boolean draftDirty;
    private boolean draftSaveFailed;
    private JSONObject pending = new JSONObject();
    private JSONObject olderCursor;
    private JSONArray latest = new JSONArray();
    private boolean foreground;
    private boolean archivedList;
    private boolean refreshing;
    private boolean refreshingRun;
    private boolean refreshAgain;
    private boolean loadingOlder;
    private boolean sending;
    private boolean uploading;
    private boolean mutating;
    private boolean listLoading;
    private boolean threadLoaded;
    private boolean messagesUnavailable;
    private boolean runUnavailable;
    private boolean renderingMessages;
    private int messageRenderPass;
    private ReadingPosition renderAnchor;
    private JSONObject deferredTail;
    private boolean readRequestPending;
    private String lastReadMessageId = "";
    private boolean pendingAgentPicker;
    private int rosterScreen = -1;
    private long rosterFetchedAt = -1;
    private int screen;
    private String uploadSession;
    private String downloadId;
    private EditText input;
    private JSONArray conversations;
    private LinearLayout recent;
    private TextView threadAgent;
    private LinearLayout transcript;
    private HorizontalScrollView attachmentsScroll;
    private LinearLayout attachmentList;
    private TextView activityStatus;
    private Button attachButton;
    private Button sendButton;
    private Button stopButton;
    private Button latestButton;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        draftStore = ConversationDrafts.open(this, workspaceId());
        if (state != null && draftStore.isCurrent() && draftStore.scopeToken().equals(state.getString("draft_scope"))) {
            uploadSession = state.getString("uploadSession");
            downloadId = state.getString("downloadId");
            archivedList = state.getBoolean("archivedList");
            String savedSession = state.getString("session");
            if (savedSession != null) {
                try {
                    openThread(new JSONObject(savedSession));
                    return;
                } catch (org.json.JSONException ignored) {
                    // A stale local snapshot can fall back to the server's conversation list.
                }
            }
        }
        showList();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        flushDraft();
        state.putString("draft_scope", draftStore.scopeToken());
        state.putString("uploadSession", uploadSession);
        state.putString("downloadId", downloadId);
        state.putBoolean("archivedList", archivedList);
        if (session != null) state.putString("session", session.toString());
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
        if (!draftStore.isCurrent()) {
            ConversationDrafts current = ConversationDrafts.open(this, workspaceId());
            if (!draftStore.scopeToken().equals(current.scopeToken())) {
                unsavedDrafts.clear();
                session = null;
                input = null;
                uploadSession = null;
                downloadId = null;
                archivedList = false;
                draftDirty = false;
                agents.clear();
                rosterFetchedAt = -1;
                draftStore = current;
                showList();
                return;
            }
            draftStore = current;
        }
        if (session != null) refreshThread(false);
    }

    @Override
    protected void onPause() {
        foreground = false;
        handler.removeCallbacks(poll);
        flushDraft();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (session != null) {
            showList();
        } else if (archivedList) {
            archivedList = false;
            showList();
        } else {
            super.onBackPressed();
        }
    }

    private void showList() {
        flushDraft();
        handler.removeCallbacks(poll);
        session = null;
        input = null;
        listLoading = false;
        pendingAgentPicker = false;
        conversations = null;
        int requestScreen = ++screen;
        if (archivedList) page("已归档对话", true);
        else {
            page("对话");
            primaryButton("新对话", () -> loadAgents(true));
        }
        addSectionHeader(archivedList ? "归档记录" : "最近对话", this::showListOptions);
        recent = new LinearLayout(this);
        recent.setOrientation(LinearLayout.VERTICAL);
        body.addView(recent, new LinearLayout.LayoutParams(-1, -2));
        if (!archivedList && isWorkspaceRoot()) workspaceNavigation("chat");
        TextView status = label(recent, "正在加载对话…");
        String workspace = workspaceId();
        if (workspace == null || workspace.isEmpty()) {
            status.setText("请先选择工作区");
            return;
        }
        run(() -> Api.array(api.get(SESSIONS, "workspace_id", workspace, "status", "all"), "sessions"),
                data -> {
                    if (screen != requestScreen) return;
                    conversations = data;
                    renderConversations();
                }, failure -> {
                    if (screen != requestScreen) return;
                    status.setText("暂时无法加载对话");
                    recent.addView(quietButton("重试", this::showList));
                    if (failure instanceof Api.HttpError && ((Api.HttpError) failure).status == 401) error(failure);
                });
        loadAgents(false);
    }

    private void addSectionHeader(String title, Runnable options) {
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading = label(title, 17, R.color.ink);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(quietButton("更多操作", options));
        body.addView(header, new LinearLayout.LayoutParams(-1, -2));
    }

    private void showListOptions() {
        String archiveAction = archivedList ? "返回最近对话" : "已归档对话";
        new AlertDialog.Builder(this).setTitle("对话操作").setItems(new String[]{archiveAction, "刷新对话"},
                (dialog, selected) -> {
                    if (selected == 0) archivedList = !archivedList;
                    else rosterFetchedAt = -1;
                    showList();
                }).show();
    }

    private void renderConversations() {
        if (conversations == null) return;
        recent.removeAllViews();
        for (int i = 0; i < conversations.length(); i++) {
            JSONObject item = conversations.optJSONObject(i);
            if (item == null || value(item, "id").isEmpty()) continue;
            if (archivedList == "archived".equals(value(item, "status"))) addConversationCard(item);
        }
        if (recent.getChildCount() == 0) label(recent, archivedList ? "没有已归档的对话" : "还没有对话");
    }

    private void addConversationCard(JSONObject item) {
        LinearLayout card = card(recent, false);
        TypedValue ripple = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true) && ripple.resourceId != 0) {
            card.setForeground(getDrawable(ripple.resourceId));
        }
        card.setFocusable(true);
        card.setOnClickListener(view -> openThread(item));
        LinearLayout headline = new LinearLayout(this);
        headline.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = singleLine(title(item), 16, R.color.ink);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        headline.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        String state = item.optBoolean("pinned") ? "置顶" : "";
        if (item.optBoolean("has_unread")) state = join(state, "未读");
        if (hasDraft(value(item, "id"))) state = join(state, "草稿");
        if (!state.isEmpty()) {
            TextView marker = singleLine(state, 12, R.color.muted);
            marker.setPadding(dp(8), 0, 0, 0);
            headline.addView(marker);
        }
        card.addView(headline, new LinearLayout.LayoutParams(-1, -2));
        JSONObject last = item.optJSONObject("last_message");
        String time = Api.first(last, "created_at");
        if (time.isEmpty()) time = value(item, "updated_at");
        String subtitle = join(agentName(item), IssueText.date(time));
        if (!subtitle.isEmpty()) card.addView(singleLine(subtitle, 13, R.color.muted));
        String preview = value(last, "content");
        if (!preview.isEmpty()) {
            if ("user".equals(value(last, "role"))) preview = "你 · " + preview;
            TextView excerpt = singleLine(preview, 14, R.color.muted);
            excerpt.setPadding(0, dp(4), 0, 0);
            card.addView(excerpt);
        }
    }

    private void loadAgents(boolean showPicker) {
        if (workspaceId().isEmpty() || showPicker && listLoading) return;
        if (rosterFetchedAt >= 0 && SystemClock.elapsedRealtime() - rosterFetchedAt < ROSTER_TTL_MS) {
            if (showPicker) showAgentPicker();
            return;
        }
        if (showPicker) pendingAgentPicker = true;
        if (rosterScreen == screen) return;
        int requestScreen = screen;
        rosterScreen = requestScreen;
        String workspace = workspaceId();
        run(() -> Api.array(api.get("/api/agents", "workspace_id", workspace, "include_archived", "true"),
                "agents"), roster -> {
            if (screen != requestScreen) return;
            rosterScreen = -1;
            rosterFetchedAt = SystemClock.elapsedRealtime();
            agents.clear();
            for (int i = 0; i < roster.length(); i++) {
                JSONObject item = roster.optJSONObject(i);
                if (item != null && !value(item, "id").isEmpty()) {
                    AgentSummary summary = new AgentSummary(item);
                    agents.put(summary.id, summary);
                }
            }
            if (session == null) renderConversations();
            else {
                updateThreadAgent();
                if (threadLoaded) renderMessages(false);
            }
            if (pendingAgentPicker) {
                pendingAgentPicker = false;
                showAgentPicker();
            }
        }, failure -> {
            if (screen != requestScreen) return;
            rosterScreen = -1;
            if (pendingAgentPicker) {
                pendingAgentPicker = false;
                error(failure);
            }
        });
    }

    private void showAgentPicker() {
        List<AgentSummary> selectable = new ArrayList<>();
        for (AgentSummary agent : agents.values()) if (!agent.archived) selectable.add(agent);
        selectable.sort(Comparator.comparingInt(agent -> agent.order));
        AlertDialog.Builder chooser = new AlertDialog.Builder(this).setTitle("选择智能体");
        if (selectable.isEmpty()) {
            chooser.setMessage("当前工作区没有可选的智能体").setPositiveButton("关闭", null);
        } else {
            String[] labels = new String[selectable.size()];
            for (int i = 0; i < labels.length; i++) {
                AgentSummary agent = selectable.get(i);
                labels[i] = agent.details.isEmpty() ? agent.name : agent.name + "\n" + agent.details;
            }
            chooser.setItems(labels, (dialog, index) -> createSession(selectable.get(index).id));
        }
        chooser.show();
    }

    private void createSession(String agentId) {
        if (listLoading) return;
        int requestScreen = screen;
        String workspace = workspaceId();
        listLoading = true;
        run(() -> requireObject(api.send("POST", SESSIONS,
                        new JSONObject().put("agent_id", agentId), "workspace_id", workspace)),
                created -> {
                    listLoading = false;
                    if (screen == requestScreen) openThread(created);
                }, failure -> {
                    listLoading = false;
                    if (screen == requestScreen) error(failure);
                });
    }

    private void openThread(JSONObject item) {
        flushDraft();
        handler.removeCallbacks(poll);
        session = item;
        pendingAgentPicker = false;
        recent = null;
        conversations = null;
        ++screen;
        refreshing = false;
        refreshingRun = false;
        refreshAgain = false;
        loadingOlder = false;
        sending = false;
        uploading = false;
        mutating = false;
        threadLoaded = false;
        messagesUnavailable = false;
        runUnavailable = false;
        renderingMessages = false;
        renderAnchor = null;
        deferredTail = null;
        readRequestPending = false;
        lastReadMessageId = "";
        unseenReplies.clear();
        messageRows.clear();
        olderCursor = null;
        history.clear();
        latest = new JSONArray();
        pending = new JSONObject();
        page(title(item), true);
        LinearLayout context = new LinearLayout(this);
        context.setGravity(Gravity.CENTER_VERTICAL);
        threadAgent = singleLine("", 14, R.color.muted);
        context.addView(threadAgent, new LinearLayout.LayoutParams(0, -2, 1));
        context.addView(quietButton("更多操作", this::showOptions));
        body.addView(context, new LinearLayout.LayoutParams(-1, -2));
        updateThreadAgent();
        transcript = new LinearLayout(this);
        transcript.setOrientation(LinearLayout.VERTICAL);
        body.addView(transcript);
        label(transcript, "正在加载消息…");
        buildComposer();
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> updateReadingPosition());
        focusPage();
        refreshThread(true);
        loadAgents(false);
    }

    private String agentName(JSONObject item) {
        AgentSummary agent = agents.get(value(item, "agent_id"));
        return agent == null ? value(item, "agent_name") : agent.name;
    }

    private void updateThreadAgent() {
        AgentSummary agent = agents.get(value(session, "agent_id"));
        String name = agentName(session);
        threadAgent.setText(agent == null ? (name.isEmpty() ? "智能体" : name)
                : join(name, agent.archived ? "已归档" : agent.details));
    }

    private void buildComposer() {
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setBackgroundColor(getColor(R.color.surface));
        footer.setPadding(dp(12), dp(5), dp(12), dp(8));
        dock(footer);
        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        activityStatus = label("", 13, R.color.muted);
        activityStatus.setPadding(dp(4), dp(5), dp(4), dp(5));
        activityStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        controls.addView(activityStatus, new LinearLayout.LayoutParams(0, -2, 1));
        stopButton = quietButton("停止", this::confirmStop);
        controls.addView(stopButton);
        footer.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        latestButton = quietButton("最新消息", this::jumpToLatest);
        latestButton.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        latestButton.setVisibility(View.GONE);
        LinearLayout.LayoutParams latestLayout = new LinearLayout.LayoutParams(-2, -2);
        latestLayout.gravity = Gravity.END;
        footer.addView(latestButton, latestLayout);
        attachmentsScroll = new HorizontalScrollView(this);
        attachmentsScroll.setHorizontalScrollBarEnabled(false);
        attachmentList = new LinearLayout(this);
        attachmentsScroll.addView(attachmentList);
        footer.addView(attachmentsScroll);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.BOTTOM);
        footer.addView(row);
        input = new EditText(this);
        input.setHint("输入消息");
        input.setTextSize(16);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setMaxLines(5);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(24000)});
        JSONObject restored = restoreDraft(sessionId());
        input.setText(value(restored, "text"));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable value) {
                draftChanged();
                updateComposer();
            }
        });
        attachButton = quietButton("＋", this::chooseAttachment);
        attachButton.setContentDescription("添加附件");
        row.addView(attachButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        row.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        sendButton = actionButton("发送", true, this::sendMessage);
        row.addView(sendButton, new LinearLayout.LayoutParams(-2, dp(48)));
        renderDraftAttachments();
        updateComposer();
    }

    private void refreshThread(boolean manual) {
        if (session == null || !manual && !foreground) return;
        refreshMessages(manual);
        refreshRunStatus();
    }

    private void refreshMessages(boolean manual) {
        if (refreshing) {
            if (manual) refreshAgain = true;
            return;
        }
        refreshing = true;
        handler.removeCallbacks(poll);
        int requestScreen = screen;
        String path = sessionPath();
        String workspace = workspaceId();
        run(() -> requireObject(api.get(path + "/messages/page", "limit", Integer.toString(PAGE_SIZE),
                "workspace_id", workspace)), page -> {
            if (screen != requestScreen) return;
            boolean recovering = messagesUnavailable;
            messagesUnavailable = false;
            JSONArray messages = page.optJSONArray("messages");
            if (messages == null) {
                onMessagesUnavailable();
            } else if (!threadLoaded || recovering || !latest.toString().equals(messages.toString())) {
                acceptMessages(page, messages);
            } else if (deferredTail != null) {
                deferredTail = null;
            }
            finishMessageRefresh();
        }, failure -> {
            if (screen != requestScreen) return;
            onMessagesUnavailable();
            if (manual && failure instanceof Api.HttpError && ((Api.HttpError) failure).status == 401) error(failure);
            finishMessageRefresh();
        });
    }

    private void refreshRunStatus() {
        if (refreshingRun) return;
        refreshingRun = true;
        int requestScreen = screen;
        String path = sessionPath();
        String workspace = workspaceId();
        run(() -> requireObject(api.get(path + "/pending-task", "workspace_id", workspace)), result -> {
            if (screen != requestScreen) return;
            pending = result;
            runUnavailable = false;
            refreshingRun = false;
            updateComposer();
        }, failure -> {
            if (screen != requestScreen) return;
            runUnavailable = true;
            refreshingRun = false;
            updateComposer();
        });
    }

    private void acceptMessages(JSONObject page, JSONArray messages) {
        boolean atEnd = !threadLoaded || deferredTail == null && !scroll.canScrollVertically(1);
        if (!atEnd && latest.length() > 0 && messages.length() == PAGE_SIZE && lastOverlap(messages) < 0) {
            deferredTail = page;
            return;
        }
        deferredTail = null;
        if (threadLoaded && !atEnd) recordNewReplies(messages);
        appendPreviousTail(messages);
        latest = messages;
        if (history.isEmpty()) olderCursor = page.optJSONObject("next_cursor");
        threadLoaded = true;
        renderMessages(atEnd);
    }

    private void onMessagesUnavailable() {
        messagesUnavailable = true;
        if (threadLoaded) return;
        transcript.removeAllViews();
        label(transcript, "暂时无法载入消息");
        action(transcript, "重试消息", () -> refreshThread(true));
    }

    private void finishMessageRefresh() {
        updateComposer();
        updateReadingPosition();
        refreshing = false;
        if (refreshAgain) {
            refreshAgain = false;
            refreshMessages(true);
        } else {
            schedulePoll();
        }
    }

    private int lastOverlap(JSONArray messages) {
        Set<String> previous = new LinkedHashSet<>();
        for (int i = 0; i < latest.length(); i++) previous.add(value(latest.optJSONObject(i), "id"));
        previous.remove("");
        for (int i = messages.length() - 1; i >= 0; i--) {
            if (previous.contains(value(messages.optJSONObject(i), "id"))) return i;
        }
        return -1;
    }

    private void recordNewReplies(JSONArray messages) {
        int boundary = lastOverlap(messages);
        if (boundary < 0) return;
        for (int i = boundary + 1; i < messages.length(); i++) {
            JSONObject item = messages.optJSONObject(i);
            String id = value(item, "id");
            if (!id.isEmpty() && isReply(item)) unseenReplies.add(id);
        }
    }

    private static boolean isReply(JSONObject item) {
        if (item == null || !"assistant".equals(value(item, "role"))
                || !value(item, "failure_reason").isEmpty()) return false;
        String kind = value(item, "message_kind");
        if ("wakeup".equals(kind) || "no_response".equals(kind)) return false;
        JSONArray files = item.optJSONArray("attachments");
        return !value(item, "content").trim().isEmpty() || files != null && files.length() > 0;
    }

    private void appendPreviousTail(JSONArray next) {
        if (next.length() < PAGE_SIZE) return;
        JSONObject first = next.optJSONObject(0);
        if (first == null) return;
        String firstId = value(first, "id");
        List<JSONObject> moved = new ArrayList<>();
        for (int i = 0; i < latest.length(); i++) {
            JSONObject old = latest.optJSONObject(i);
            if (old == null) continue;
            if (value(old, "id").equals(firstId)) {
                history.addAll(moved);
                return;
            }
            moved.add(old);
        }
        // A poll can miss an entire page if many messages arrive between requests.
        history.clear();
    }

    private void schedulePoll() {
        handler.removeCallbacks(poll);
        if (foreground) handler.postDelayed(poll, value(pending, "task_id").isEmpty() ? 14000 : 4500);
    }

    private void renderMessages(boolean scrollToEnd) {
        renderAnchor = scrollToEnd ? null : renderingMessages ? renderAnchor : readingPosition();
        int pass = ++messageRenderPass;
        renderingMessages = true;
        transcript.removeAllViews();
        messageRows.clear();
        if (olderCursor != null) action(transcript, "加载更早的消息", this::loadOlder);
        if (history.isEmpty() && latest.length() == 0) label(transcript, "还没有消息");
        for (JSONObject message : history) renderMessage(message, false);
        for (int i = 0; i < latest.length(); i++) {
            JSONObject message = latest.optJSONObject(i);
            if (message != null) renderMessage(message, i == latest.length() - 1);
        }
        ScrollView current = scroll;
        ViewTreeObserver observer = current.getViewTreeObserver();
        observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                (observer.isAlive() ? observer : current.getViewTreeObserver()).removeOnPreDrawListener(this);
                if (session != null && current == scroll && pass == messageRenderPass) {
                    if (renderAnchor == null) current.scrollTo(0, body.getBottom());
                    else applyReadingPosition(renderAnchor);
                    renderingMessages = false;
                    updateReadingPosition();
                }
                return true;
            }
        });
        current.invalidate();
    }

    private ReadingPosition readingPosition() {
        int y = scroll.getScrollY();
        for (Map.Entry<String, View> row : messageRows.entrySet()) {
            int top = transcript.getTop() + row.getValue().getTop();
            if (y < top + row.getValue().getHeight()) return new ReadingPosition(row.getKey(), y - top, y);
        }
        return new ReadingPosition("", 0, y);
    }

    private void applyReadingPosition(ReadingPosition position) {
        View anchor = messageRows.get(position.id);
        int y = anchor == null ? position.scrollY : transcript.getTop() + anchor.getTop()
                + Math.min(position.offset, Math.max(0, anchor.getHeight() - 1));
        scroll.scrollTo(0, y);
    }

    private void jumpToLatest() {
        if (deferredTail != null) {
            latest = deferredTail.optJSONArray("messages");
            olderCursor = deferredTail.optJSONObject("next_cursor");
            history.clear();
            deferredTail = null;
            unseenReplies.clear();
            renderMessages(true);
            return;
        }
        scroll.scrollTo(0, body.getBottom());
        updateReadingPosition();
    }

    private void updateReadingPosition() {
        if (renderingMessages || !threadLoaded || session == null) return;
        if (deferredTail == null && !scroll.canScrollVertically(1)) {
            unseenReplies.clear();
            markLatestRead();
        }
        updateLatestButton();
    }

    private void updateLatestButton() {
        String label = deferredTail != null ? "有新消息" : unseenReplies.isEmpty() ? "最新消息" : unseenReplies.size() + " 条新回复";
        if (!TextUtils.equals(latestButton.getText(), label)) latestButton.setText(label);
        latestButton.setVisibility(threadLoaded && (deferredTail != null || scroll.canScrollVertically(1) || !unseenReplies.isEmpty())
                ? View.VISIBLE : View.GONE);
    }

    private void markLatestRead() {
        if (archived() || messagesUnavailable || !foreground || readRequestPending || latest.length() == 0) return;
        String id = value(latest.optJSONObject(latest.length() - 1), "id");
        if (id.isEmpty() || id.equals(lastReadMessageId)) return;
        readRequestPending = true;
        String path = sessionPath();
        String workspace = workspaceId();
        run(() -> api.send("POST", path + "/read", new JSONObject(), "workspace_id", workspace), ignored -> {
            lastReadMessageId = id;
            readRequestPending = false;
        }, failure -> readRequestPending = false);
    }

    private void renderMessage(JSONObject message, boolean isLast) {
        boolean userMessage = "user".equals(value(message, "role"));
        String name = agentName(session);
        String author = userMessage ? "你" : (name.isEmpty() ? "智能体" : name);
        if ("wakeup".equals(value(message, "message_kind"))) author = "会话唤醒";
        LinearLayout bubble = card(transcript, userMessage);
        String messageId = value(message, "id");
        if (!messageId.isEmpty()) messageRows.put(messageId, bubble);
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = singleLine(author, 13, R.color.ink);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        line.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        String when = IssueText.date(value(message, "created_at"));
        if (!when.isEmpty()) line.addView(singleLine(when, 12, R.color.muted));
        bubble.addView(line, new LinearLayout.LayoutParams(-1, -2));
        String content = value(message, "content");
        if (!content.isEmpty()) {
            TextView messageBody = label(bubble, "");
            messageBody.setText(IssueMarkdown.render(content, getColor(R.color.page_background)));
            messageBody.setTextIsSelectable(true);
        }
        String failure = value(message, "failure_reason");
        if (!failure.isEmpty()) label(bubble, "执行失败 · " + failure);
        JSONArray attachments = message.optJSONArray("attachments");
        if (attachments != null) {
            for (int i = 0; i < attachments.length(); i++) {
                JSONObject attachment = attachments.optJSONObject(i);
                if (attachment != null && !value(attachment, "id").isEmpty()) {
                    action(bubble, "下载 · " + value(attachment, "filename"),
                            () -> downloadAttachment(attachment));
                }
            }
        }
        JSONArray suggestions = message.optJSONArray("quick_actions");
        if (isLast && suggestions != null && !archived()) {
            for (int i = 0; i < suggestions.length(); i++) {
                JSONObject suggestion = suggestions.optJSONObject(i);
                if (suggestion != null && !value(suggestion, "prompt").isEmpty()) {
                    action(bubble, value(suggestion, "label"), () -> insertDraft(value(suggestion, "prompt")));
                }
            }
        }
    }

    private void loadOlder() {
        if (loadingOlder || olderCursor == null) return;
        loadingOlder = true;
        int requestScreen = screen;
        String path = sessionPath();
        String workspace = workspaceId();
        JSONObject cursor = olderCursor;
        run(() -> requireObject(api.get(path + "/messages/page", "limit", Integer.toString(PAGE_SIZE),
                        "before_created_at", value(cursor, "created_at"), "before_id", value(cursor, "id"),
                        "workspace_id", workspace)), result -> {
            if (screen != requestScreen) return;
            loadingOlder = false;
            if (olderCursor != cursor) return;
            JSONArray messages = Api.array(result, "messages");
            List<JSONObject> page = new ArrayList<>();
            for (int i = 0; i < messages.length(); i++) {
                JSONObject message = messages.optJSONObject(i);
                if (message != null) page.add(message);
            }
            history.addAll(0, page);
            olderCursor = result.optJSONObject("next_cursor");
            renderMessages(false);
        }, failure -> {
            if (screen != requestScreen) return;
            loadingOlder = false;
            error(failure);
        });
    }

    private void sendMessage() {
        if (sending || uploading || archived()) return;
        String draft = input.getText().toString();
        JSONArray attachments = draftAttachments;
        JSONArray attachmentIds = attachmentIds();
        if (draft.trim().isEmpty() && attachmentIds.length() == 0) {
            input.setError("请输入消息或添加附件");
            return;
        }
        String content = draft.trim().isEmpty() ? "附件" : draft;
        int requestScreen = screen;
        String workspace = workspaceId();
        String path = sessionPath();
        String fingerprint = fingerprint(content, attachmentIds);
        if (submissionId.isEmpty() || !fingerprint.equals(submissionFingerprint)) {
            submissionFingerprint = fingerprint;
            submissionId = UUID.randomUUID().toString();
        }
        String submission = submissionId;
        draftDirty = true;
        flushDraft(true);
        if (draftSaveFailed || !draftStore.isCurrent()) {
            error(new IOException("手机未能保存发送标识，草稿仍在输入区，可重试。"));
            return;
        }
        sending = true;
        updateComposer();
        ConversationDrafts store = draftStore;
        run(() -> {
            JSONObject receipt = requireObject(draftApi(store).send("POST", path + "/messages",
                    new JSONObject().put("content", content).put("steer", true).put("submission_id", submission)
                            .put("attachment_ids", attachmentIds),
                    "workspace_id", workspace));
            if (value(receipt, "message_id").isEmpty()
                    || attachmentIds.length() > 0 && receipt.optJSONArray("attachment_ids") == null) {
                throw new IOException("发送结果待确认，可重试。");
            }
            return receipt;
        }, receipt -> {
            if (screen != requestScreen || !store.isCurrent()) return;
            JSONArray unsent = new JSONArray();
            JSONArray accepted = receipt.optJSONArray("attachment_ids");
            if (accepted != null) {
                for (int i = 0; i < attachments.length(); i++) {
                    JSONObject file = attachments.optJSONObject(i);
                    if (!contains(accepted, value(file, "id"))) unsent.put(file);
                }
            }
            sending = false;
            if (submission.equals(submissionId)) {
                clearSubmission();
                draftAttachments = unsent;
                if (input.getText().toString().equals(draft)) input.setText("");
                draftDirty = true;
                flushDraft();
            }
            renderDraftAttachments();
            updateComposer();
            refreshThread(true);
            if (unsent.length() != 0) {
                error(new IllegalStateException("消息已发送，部分附件未发送，仍保留在输入区"));
            }
        }, failure -> {
            if (screen != requestScreen || !store.isCurrent()) return;
            sending = false;
            updateComposer();
            error(failure);
        });
    }

    private Api draftApi(ConversationDrafts store) throws Exception {
        String token = AuthStore.load(this);
        if (token.isEmpty() || !store.isCurrent()) {
            throw new IOException("登录状态已变更，请重新打开对话。");
        }
        return api.usingToken(token);
    }

    private void confirmStop() {
        String task = value(pending, "task_id");
        if (task.isEmpty() || mutating) return;
        new AlertDialog.Builder(this).setTitle("停止这次运行？")
                .setMessage("已经返回的回复会保留在对话中")
                .setNegativeButton("继续运行", null)
                .setPositiveButton("停止运行", (dialog, which) -> stopRun(task)).show();
    }

    private void stopRun(String task) {
        int requestScreen = screen;
        String workspace = workspaceId();
        mutating = true;
        updateComposer();
        run(() -> requireObject(api.send("POST", "/api/tasks/" + Uri.encode(task) + "/cancel",
                        new JSONObject(), "workspace_id", workspace)), response -> {
            if (screen != requestScreen) return;
            mutating = false;
            JSONObject cancelled = response.optJSONObject("cancelled_chat_message");
            if (cancelled != null && cancelled.optBoolean("restore_to_input")) {
                insertDraft(value(cancelled, "content"));
                JSONArray restoredFiles = cancelled.optJSONArray("attachments");
                if (restoredFiles != null) {
                    for (int i = 0; i < restoredFiles.length(); i++) {
                        addDraftAttachment(restoredFiles.optJSONObject(i));
                    }
                    renderDraftAttachments();
                }
            }
            updateComposer();
            refreshThread(true);
        }, failure -> onThreadMutationError(requestScreen, failure));
    }

    private void showOptions() {
        if (session == null || mutating) return;
        boolean pinned = session.optBoolean("pinned");
        boolean archived = archived();
        new AlertDialog.Builder(this).setTitle("对话设置").setItems(new String[]{
                "重命名", pinned ? "取消置顶" : "置顶", archived ? "取消归档" : "归档", "项目上下文", "刷新消息"
        }, (dialog, which) -> {
            switch (which) {
                case 0:
                    renameSession();
                    break;
                case 1:
                    updateSession("/pin", "pinned", !pinned);
                    break;
                case 2:
                    if (archived) updateSession("/archive", "archived", false);
                    else confirmArchive();
                    break;
                case 3:
                    chooseProject();
                    break;
                case 4:
                    refreshThread(true);
                    break;
            }
        }).show();
    }

    private void confirmArchive() {
        new AlertDialog.Builder(this).setTitle("归档这段对话？")
                .setMessage("对话将进入只读状态。外部频道的绑定也会解除。")
                .setNegativeButton("取消", null)
                .setPositiveButton("归档", (dialog, which) -> updateSession("/archive", "archived", true))
                .show();
    }

    private void renameSession() {
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setText(title(session));
        name.selectAll();
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("重命名对话").setView(name)
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String title = name.getText().toString().trim();
            if (title.isEmpty()) {
                name.setError("请输入对话名称");
                return;
            }
            dialog.dismiss();
            updateSession("", "title", title);
        }));
        dialog.show();
    }

    private void chooseProject() {
        int requestScreen = screen;
        String workspace = workspaceId();
        run(() -> Api.array(api.get("/api/projects", "workspace_id", workspace), "projects"), projects -> {
            if (screen != requestScreen) return;
            List<JSONObject> choices = new ArrayList<>();
            List<String> names = new ArrayList<>();
            choices.add(null);
            names.add("无项目");
            for (int i = 0; i < projects.length(); i++) {
                JSONObject project = projects.optJSONObject(i);
                if (project != null && !value(project, "id").isEmpty()) {
                    choices.add(project);
                    names.add(value(project, "name"));
                }
            }
            new AlertDialog.Builder(this).setTitle("项目上下文").setItems(names.toArray(new String[0]), (dialog, index) -> {
                JSONObject project = choices.get(index);
                updateSession("", "project_id", project == null ? JSONObject.NULL : value(project, "id"));
            }).show();
        }, failure -> {
            if (screen == requestScreen) error(failure);
        });
    }

    private void updateSession(String suffix, String name, Object value) {
        if (mutating) return;
        int requestScreen = screen;
        String path = sessionPath() + suffix;
        String workspace = workspaceId();
        mutating = true;
        updateComposer();
        run(() -> requireObject(api.send("PATCH", path, new JSONObject().put(name, value),
                        "workspace_id", workspace)), updated -> {
            if (screen == requestScreen) openThread(updated);
        }, failure -> onThreadMutationError(requestScreen, failure));
    }

    private void onThreadMutationError(int requestScreen, Throwable failure) {
        if (screen != requestScreen) return;
        mutating = false;
        updateComposer();
        error(failure);
    }

    private void downloadAttachment(JSONObject attachment) {
        downloadId = value(attachment, "id");
        String filename = value(attachment, "filename").replace('/', '_').replace('\\', '_');
        String mime = value(attachment, "content_type");
        if (!mime.matches("[A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+")) mime = "application/octet-stream";
        Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime).putExtra(Intent.EXTRA_TITLE, filename.isEmpty() ? "附件" : filename);
        try {
            startActivityForResult(create, SAVE_ATTACHMENT);
        } catch (ActivityNotFoundException failure) {
            downloadId = null;
            error(new IllegalStateException("系统文件保存器不可用"));
        }
    }

    private void chooseAttachment() {
        if (sending || uploading || archived()) return;
        uploadSession = sessionId();
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        try {
            startActivityForResult(pick, PICK_ATTACHMENT);
        } catch (ActivityNotFoundException failure) {
            uploadSession = null;
            error(new IllegalStateException("系统文件选择器不可用"));
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        Uri file = result == RESULT_OK && data != null ? data.getData() : null;
        boolean usable = file != null && "content".equals(file.getScheme());
        if (request == PICK_ATTACHMENT) {
            String target = uploadSession;
            uploadSession = null;
            if (usable && sessionId().equals(target)) uploadAttachment(file, target);
        } else if (request == SAVE_ATTACHMENT) {
            String target = downloadId;
            downloadId = null;
            if (!usable || target == null || target.isEmpty()) return;
            run(() -> {
                api.download(target, file);
                return file;
            }, ignored -> Toast.makeText(this, "附件已保存", Toast.LENGTH_SHORT).show());
        }
    }

    private void uploadAttachment(Uri file, String target) {
        int requestScreen = screen;
        uploading = true;
        updateComposer();
        ConversationDrafts store = draftStore;
        run(() -> draftApi(store).upload(file, displayName(file), "chat_session_id", target), uploaded -> {
            if (screen != requestScreen || !store.isCurrent()) return;
            uploading = false;
            if (value(uploaded, "id").isEmpty()) {
                error(new IllegalStateException("上传响应缺少附件标识"));
            } else {
                addDraftAttachment(uploaded);
                draftDirty = true;
                flushDraft();
                renderDraftAttachments();
            }
            updateComposer();
        }, failure -> {
            if (screen != requestScreen || !store.isCurrent()) return;
            uploading = false;
            updateComposer();
            error(failure);
        });
    }

    private String displayName(Uri file) {
        try (Cursor cursor = getContentResolver().query(file,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getString(0);
        }
        return "附件";
    }

    private JSONArray attachmentIds() {
        JSONArray ids = new JSONArray();
        for (int i = 0; i < draftAttachments.length(); i++) {
            String id = value(draftAttachments.optJSONObject(i), "id");
            if (!id.isEmpty()) ids.put(id);
        }
        return ids;
    }

    private void addDraftAttachment(JSONObject file) {
        String id = value(file, "id");
        if (id.isEmpty()) return;
        for (int i = 0; i < draftAttachments.length(); i++) {
            if (id.equals(value(draftAttachments.optJSONObject(i), "id"))) return;
        }
        JSONObject metadata = new JSONObject();
        try {
            metadata.put("id", id);
            metadata.put("filename", value(file, "filename"));
        } catch (org.json.JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        draftAttachments.put(metadata);
    }

    private void renderDraftAttachments() {
        attachmentList.removeAllViews();
        JSONArray files = draftAttachments;
        if (archived() || files.length() == 0) {
            attachmentsScroll.setVisibility(View.GONE);
            return;
        }
        attachmentsScroll.setVisibility(View.VISIBLE);
        for (int i = 0; i < files.length(); i++) {
            JSONObject file = files.optJSONObject(i);
            int index = i;
            String name = value(file, "filename");
            Button chip = action(attachmentList, "移除 · " + (name.isEmpty() ? "附件" : name), () -> {
                if (sending || uploading) return;
                draftAttachments.remove(index);
                draftDirty = true;
                flushDraft();
                renderDraftAttachments();
            });
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setMaxWidth(dp(220));
        }
    }

    private static boolean contains(JSONArray array, String sought) {
        for (int i = 0; i < array.length(); i++) {
            if (sought.equals(array.optString(i))) return true;
        }
        return false;
    }

    private void updateComposer() {
        String status = value(pending, "status");
        String message = "";
        if (archived()) message = "已归档，取消归档后可继续聊天";
        else if (sending) message = "正在发送…";
        else if (uploading) message = "正在上传附件…";
        else if (runUnavailable) message = "执行状态暂时无法更新";
        else if (!status.isEmpty()) message = pendingText(status);
        JSONArray queued = pending.optJSONArray("queued_tasks");
        if (!archived() && !runUnavailable && queued != null && queued.length() > 0) {
            message = join(message, "后续排队 " + queued.length() + " 条");
        }
        if (!archived() && !sending && !submissionId.isEmpty()) {
            String content = input.getText().toString();
            if (submissionFingerprint.equals(fingerprint(content.trim().isEmpty() ? "附件" : content,
                    attachmentIds()))) {
                message = join(message, "上次发送未确认，可重试");
            }
        }
        if (draftSaveFailed) message = join(message, "草稿暂未保存到此设备");
        if (threadLoaded && messagesUnavailable) message = join(message, "消息暂时无法更新");
        if (!TextUtils.equals(activityStatus.getText(), message)) activityStatus.setText(message);
        activityStatus.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        input.setVisibility(archived() ? View.GONE : View.VISIBLE);
        input.setEnabled(!sending && !mutating);
        sendButton.setVisibility(archived() ? View.GONE : View.VISIBLE);
        sendButton.setEnabled(!sending && !uploading && !mutating);
        attachButton.setVisibility(archived() ? View.GONE : View.VISIBLE);
        attachButton.setEnabled(!sending && !uploading && !mutating);
        stopButton.setVisibility(archived() || value(pending, "task_id").isEmpty() ? View.GONE : View.VISIBLE);
        stopButton.setEnabled(!mutating && !runUnavailable);
    }

    private static String pendingText(String status) {
        switch (status) {
            case "queued":
            case "pending":
            case "dispatched":
                return "等待智能体运行";
            case "waiting_local_directory":
                return "等待运行目录可用";
            case "running":
            case "claimed":
                return "智能体正在回复";
            default:
                return "运行状态 · " + status;
        }
    }

    private void insertDraft(String content) {
        if (content.isEmpty() || archived()) return;
        if (input.length() != 0) input.append("\n\n");
        input.append(content);
        input.requestFocus();
        input.setSelection(input.length());
    }

    private JSONObject restoreDraft(String id) {
        boolean hasUnsaved = draftStore.isCurrent() && unsavedDrafts.containsKey(id);
        JSONObject saved = hasUnsaved ? unsavedDrafts.get(id) : draftStore.load(DRAFT_KIND, id);
        JSONArray files = saved == null ? null : saved.optJSONArray("attachments");
        draftAttachments = files == null ? new JSONArray() : files;
        submissionFingerprint = value(saved, "submission_fingerprint");
        submissionId = value(saved, "submission_id");
        draftDirty = hasUnsaved;
        draftSaveFailed = hasUnsaved;
        return saved;
    }

    private boolean hasDraft(String id) {
        if (!draftStore.isCurrent()) return false;
        JSONObject edited = unsavedDrafts.get(id);
        return edited == null ? draftStore.has(DRAFT_KIND, id) : edited.length() > 0;
    }

    private void draftChanged() {
        if (input.length() == 0 && draftAttachments.length() == 0) clearSubmission();
        draftDirty = true;
        handler.removeCallbacks(persistDraft);
        handler.postDelayed(persistDraft, DRAFT_DELAY_MS);
    }

    private void flushDraft() {
        flushDraft(false);
    }

    private void flushDraft(boolean durable) {
        handler.removeCallbacks(persistDraft);
        if (!draftDirty || session == null || input == null || !draftStore.isCurrent()) return;
        String id = sessionId();
        String content = input.getText().toString();
        JSONObject payload = null;
        if (content.isEmpty() && draftAttachments.length() == 0) {
            clearSubmission();
        } else {
            try {
                payload = new JSONObject().put("text", content).put("attachments", draftAttachments)
                        .put("submission_fingerprint", submissionFingerprint).put("submission_id", submissionId);
            } catch (org.json.JSONException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
        boolean wasFailed = draftSaveFailed;
        draftDirty = !draftStore.save(DRAFT_KIND, id, payload, durable);
        draftSaveFailed = draftDirty;
        if (draftDirty) unsavedDrafts.put(id, payload == null ? new JSONObject() : payload);
        else unsavedDrafts.remove(id);
        if (wasFailed != draftSaveFailed) updateComposer();
    }

    private void clearSubmission() {
        submissionFingerprint = "";
        submissionId = "";
    }

    private static String fingerprint(String content, JSONArray attachmentIds) {
        try {
            byte[] bytes = (attachmentIds.toString() + "\n" + content).getBytes(StandardCharsets.UTF_8);
            return Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes), Base64.NO_WRAP);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private boolean archived() {
        return "archived".equals(value(session, "status"));
    }

    private String sessionId() {
        return value(session, "id");
    }

    private String sessionPath() {
        return SESSIONS + "/" + Uri.encode(sessionId());
    }

    private static String title(JSONObject item) {
        String title = value(item, "title");
        return title.isEmpty() ? "新对话" : title;
    }

    private static String value(JSONObject object, String key) {
        return object == null || object.isNull(key) ? "" : object.optString(key, "");
    }

    private static JSONObject requireObject(Object value) {
        if (value instanceof JSONObject) return (JSONObject) value;
        throw new IllegalStateException("响应格式无法识别");
    }

    private TextView label(LinearLayout parent, String value) {
        TextView label = label(value, 15, R.color.ink);
        label.setPadding(0, dp(3), 0, dp(4));
        parent.addView(label);
        return label;
    }

    private TextView singleLine(String text, int size, int color) {
        TextView view = label(text, size, color);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        return view;
    }

    private LinearLayout card(LinearLayout parent, boolean ownMessage) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(9), dp(12), dp(9));
        card.setBackground(shape(ownMessage ? R.color.accent_soft : R.color.surface, R.color.line, 14));
        LinearLayout.LayoutParams margin = new LinearLayout.LayoutParams(-1, -2);
        margin.bottomMargin = dp(8);
        if (ownMessage) margin.setMarginStart(dp(22));
        parent.addView(card, margin);
        return card;
    }

    private Button action(LinearLayout parent, String title, Runnable action) {
        Button button = quietButton(title, action);
        parent.addView(button, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return button;
    }

    private static String join(String first, String second) {
        if (first.isEmpty()) return second;
        return second.isEmpty() ? first : first + " · " + second;
    }

    private static final class AgentSummary {
        final String id;
        final String name;
        final String details;
        final boolean archived;
        final int order;

        AgentSummary(JSONObject agent) {
            id = value(agent, "id");
            String reportedName = value(agent, "name");
            name = reportedName.isEmpty() ? "智能体" : reportedName;
            archived = !value(agent, "archived_at").isEmpty();
            String status = value(agent, "runtime_availability");
            String availability;
            if (!agent.isNull("runtime_bound") && !agent.optBoolean("runtime_bound")) {
                availability = "未绑定运行时";
                order = 4;
            } else if ("online".equals(status)) {
                availability = "在线";
                order = 0;
            } else if ("unstable".equals(status)) {
                availability = "连接不稳定";
                order = 1;
            } else if ("offline".equals(status)) {
                availability = "离线";
                order = 3;
            } else {
                availability = "";
                order = 2;
            }
            details = join(availability, value(agent, "model"));
        }
    }

    private static final class ReadingPosition {
        final String id;
        final int offset;
        final int scrollY;

        ReadingPosition(String id, int offset, int scrollY) {
            this.id = id;
            this.offset = offset;
            this.scrollY = scrollY;
        }
    }
}
