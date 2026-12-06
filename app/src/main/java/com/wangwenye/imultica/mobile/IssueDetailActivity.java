package com.wangwenye.imultica.mobile;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.Layout;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.time.LocalDate;

public final class IssueDetailActivity extends BaseActivity {
    static final String INBOX_ANCHOR = "inbox_anchor";
    private static final int EDIT = 62;
    private static final int SAVE_FILE = 63;
    private static final int PICK_FILE = 64;
    private static final int CONTEXT_PAGE = 12;
    private static final int SAVED_RECEIPTS = 32;
    private String id;
    private String screen = "issue";
    private String downloadId;
    private boolean mutating;
    private String draft = "";
    private JSONObject cached;
    private final Map<String, CommentAttempt> commentAttempts = new LinkedHashMap<>();
    private final Handler contextHandler = new Handler(Looper.getMainLooper());
    private final Runnable refreshTick = this::refreshContext;
    private final Runnable saveDraftTick = this::flushLocalDraft;
    private final Map<String, String> agentNames = new HashMap<>();
    private final Map<String, JSONObject> submittedComments = new LinkedHashMap<>();
    private final Map<String, String> sentReceipts = new LinkedHashMap<>();
    private final Map<String, View> contextCards = new LinkedHashMap<>();
    private final Map<String, IssueContext.Item> replySources = new HashMap<>();
    private final Map<String, String> replyExcerpts = new HashMap<>();
    private List<IssueContext.Item> contextItems = Collections.emptyList();
    private IssueMessageSearch messageSearch;
    private boolean restoreMessageSearch;
    private String lastSearchQuery = "";
    private Bundle lastSearchPosition;
    private String messageTarget;
    private String targetTerm = "";
    private int messageNavigation;
    private int newerContextMessages = CONTEXT_PAGE / 2;
    private boolean messageJumpPending;
    private TextView searchMatchedBody;
    private int searchMatchOffset;
    private LinearLayout contextRows;
    private View latestRow;
    private View latestConversation;
    private String pendingInboxAnchor;
    private String inboxHighlight;
    private boolean inboxTargetUnavailable;
    private boolean openAtLatest = true;
    private boolean explicitLatest;
    private Viewport viewportToRestore;
    private ScrollView scheduledViewport;
    private JSONArray timelineComments;
    private JSONArray timelineRuns;
    private JSONObject execution;
    private String progressTask = "";
    private String progress = "";
    private boolean progressUnavailable;
    private int visibleMessages = CONTEXT_PAGE;
    private boolean contextBusy;
    private boolean resumed;
    private boolean commentsUnavailable;
    private boolean runsUnavailable;
    private boolean loadingAgentNames;
    private boolean namesLoaded;
    private boolean jumpOnRefresh;
    private TextView ownerLine;
    private boolean descriptionExpanded;
    private EditText composing;
    private EditText taskInput;
    private Button recipientButton;
    private Button latestButton;
    private Button sendButton;
    private LinearLayout draftQuote;
    private Button draftQuoteSource;
    private Button removeQuote;
    private View composerHost;
    private boolean compactComposer;
    private final View.OnLayoutChangeListener composerExtent = (view, left, top, right, bottom,
            oldLeft, oldTop, oldRight, oldBottom) -> updateComposerExtent(bottom - top);
    private TextView sendReceipt;
    private LinearLayout executionSummary;
    private TextView executionState;
    private TextView executionProgress;
    private Button executionDetails;
    private String displayedSteerRun = "";
    private String taskDraft = "";
    private ConversationDrafts localDrafts;
    private String storedDraft;
    private boolean localDraftDirty;
    private boolean restoringDraft;
    private boolean localDraftSaveFailed;
    private String quotedCommentId;
    private String selectedRecipient;
    private String selectedRecipientName = "";
    private String receipt = "";
    private boolean sendingTaskComment;
    private boolean choosingRecipient;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        id = getIntent().getStringExtra("issue_id");
        localDrafts = ConversationDrafts.open(this, workspaceId());
        pendingInboxAnchor = state == null ? getIntent().getStringExtra(INBOX_ANCHOR)
                : state.getString(INBOX_ANCHOR);
        if (state != null) {
            inboxHighlight = state.getString("inbox_highlight");
            inboxTargetUnavailable = state.getBoolean("inbox_target_unavailable");
            downloadId = state.getString("download_id");
            if (localDrafts.scopeToken().isEmpty() && !state.containsKey("local_draft_scope")) {
                draft = state.getString("draft", "");
                taskDraft = state.getString("task_draft", "");
                quotedCommentId = state.getString("quoted_comment_id");
                selectedRecipient = state.getString("selected_recipient");
                selectedRecipientName = state.getString("selected_recipient_name", "");
                receipt = state.getString("task_receipt", "");
                restoreCommentAttempts(state);
            }
            ArrayList<String> receiptIds = state.getStringArrayList("sent_receipt_ids");
            Bundle receiptLabels = state.getBundle("sent_receipt_labels");
            if (receiptIds != null && receiptLabels != null) {
                for (String commentId : receiptIds) {
                    String label = receiptLabels.getString(commentId);
                    if (label != null) sentReceipts.put(commentId, label);
                }
            }
            descriptionExpanded = state.getBoolean("description_expanded");
            visibleMessages = Math.max(CONTEXT_PAGE, state.getInt("visible_messages", CONTEXT_PAGE));
            openAtLatest = state.getBoolean("open_at_latest", true);
            explicitLatest = state.getBoolean("explicit_latest");
            restoreMessageSearch = state.getBoolean("message_search_open");
            lastSearchQuery = state.getString("message_search_query", "");
            lastSearchPosition = state.getBundle("message_search_position");
            messageTarget = state.getString("message_search_target");
            targetTerm = state.getString("message_search_term", "");
            newerContextMessages = state.getInt("message_search_newer", CONTEXT_PAGE / 2);
            messageJumpPending = state.getBoolean("message_search_pending");
            String anchor = state.getString("context_anchor");
            if (anchor != null) {
                viewportToRestore = new Viewport(anchor, state.getInt("context_offset"), state.getInt("context_scroll"));
            }
        }
        reloadLocalDraft();
        show();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        flushLocalDraft();
        state.putString(INBOX_ANCHOR, pendingInboxAnchor);
        state.putString("inbox_highlight", inboxHighlight);
        state.putBoolean("inbox_target_unavailable", inboxTargetUnavailable);
        state.putString("download_id", downloadId);
        if (!localDrafts.scopeToken().isEmpty()) {
            state.putString("local_draft_scope", localDrafts.scopeToken());
        } else {
            state.putString("draft", composing == null ? draft : composing.getText().toString());
            state.putString("task_draft", taskInput == null ? taskDraft : taskInput.getText().toString());
            state.putString("quoted_comment_id", quotedCommentId);
            state.putString("selected_recipient", selectedRecipient);
            state.putString("selected_recipient_name", selectedRecipientName);
            state.putString("task_receipt", sendingTaskComment ? "发送结果待确认，可重试" : receipt);
            if (!commentAttempts.isEmpty()) {
                Bundle attempts = new Bundle();
                for (Map.Entry<String, CommentAttempt> attempt : commentAttempts.entrySet()) {
                    attempts.putBundle(attempt.getKey(), attempt.getValue().save());
                }
                state.putBundle("comment_attempts", attempts);
            }
        }
        if (!sentReceipts.isEmpty()) {
            Bundle receiptLabels = new Bundle();
            for (Map.Entry<String, String> sent : sentReceipts.entrySet()) {
                receiptLabels.putString(sent.getKey(), sent.getValue());
            }
            state.putStringArrayList("sent_receipt_ids", new ArrayList<>(sentReceipts.keySet()));
            state.putBundle("sent_receipt_labels", receiptLabels);
        }
        state.putBoolean("description_expanded", descriptionExpanded);
        state.putInt("visible_messages", visibleMessages);
        state.putBoolean("open_at_latest", openAtLatest);
        state.putBoolean("explicit_latest", explicitLatest || jumpOnRefresh);
        state.putBoolean("message_search_open", restoreMessageSearch || messageSearch != null);
        state.putString("message_search_query", messageSearch == null ? lastSearchQuery : messageSearch.query());
        state.putBundle("message_search_position",
                messageSearch == null ? lastSearchPosition : messageSearch.savePosition());
        state.putString("message_search_target", messageTarget);
        state.putString("message_search_term", targetTerm);
        state.putInt("message_search_newer", newerContextMessages);
        state.putBoolean("message_search_pending", messageJumpPending);
        Viewport viewport = viewportToRestore;
        if (viewport == null && !openAtLatest && !explicitLatest && contextVisible()) viewport = captureViewport();
        if (viewport != null) {
            state.putString("context_anchor", viewport.key);
            state.putInt("context_offset", viewport.offset);
            state.putInt("context_scroll", viewport.scrollY);
        }
        super.onSaveInstanceState(state);
    }

    private void reloadLocalDraft() {
        if (localDraftDirty || mutating || !localDrafts.isCurrent()) return;
        JSONObject record = localDrafts.load("task", id);
        String serialized = record == null ? null : record.toString();
        if (Objects.equals(storedDraft, serialized)) return;
        storedDraft = serialized;
        taskDraft = record == null ? "" : record.optString("text");
        draft = record == null ? "" : record.optString("comment_text");
        quotedCommentId = record == null ? null : record.optString("quote", null);
        selectedRecipient = record == null ? null : record.optString("recipient", null);
        selectedRecipientName = record == null ? "" : record.optString("recipient_name");
        receipt = record == null ? "" : record.optString("receipt");
        commentAttempts.clear();
        JSONObject attempts = record == null ? null : record.optJSONObject("attempts");
        if (attempts != null) {
            for (Iterator<String> keys = attempts.keys(); keys.hasNext(); ) {
                String scope = keys.next();
                JSONObject attempt = attempts.optJSONObject(scope);
                if (attempt == null) continue;
                try {
                    commentAttempts.put(scope, new CommentAttempt(UUID.fromString(attempt.optString("id")),
                            attempt.optString("prefix"), attempt.optString("steer")));
                } catch (IllegalArgumentException ignored) {
                    // One unreadable request should not prevent the draft from opening.
                }
            }
        }
        if (taskInput != null) {
            restoringDraft = true;
            if (!TextUtils.equals(taskInput.getText(), taskDraft)) {
                taskInput.setText(taskDraft);
                taskInput.setSelection(taskInput.length());
            }
            restoringDraft = false;
            updateTaskComposer();
        }
    }

    private void queueLocalDraftSave() {
        if (restoringDraft || !localDrafts.isCurrent()) return;
        localDraftDirty = true;
        contextHandler.removeCallbacks(saveDraftTick);
        contextHandler.postDelayed(saveDraftTick, 350);
    }

    private void flushLocalDraft() {
        flushLocalDraft(false);
    }

    private boolean flushLocalDraft(boolean durable) {
        contextHandler.removeCallbacks(saveDraftTick);
        if (localDrafts.scopeToken().isEmpty()) return true;
        if (!localDrafts.isCurrent()) return false;
        if (!localDraftDirty) return true;
        if (taskInput != null) taskDraft = taskInput.getText().toString();
        if (composing != null) draft = composing.getText().toString();
        boolean visible = !taskDraft.trim().isEmpty() || quotedCommentId != null;
        JSONObject record = null;
        if (visible || !draft.trim().isEmpty() || !commentAttempts.isEmpty()) {
            try {
                record = new JSONObject().put("visible", visible);
                if (visible) {
                    record.put("text", taskDraft).put("quote", quotedCommentId)
                            .put("recipient", selectedRecipient).put("recipient_name", selectedRecipientName)
                            .put("receipt", sendingTaskComment ? "发送结果待确认，可重试" : receipt);
                }
                if (!draft.trim().isEmpty()) record.put("comment_text", draft);
                if (!commentAttempts.isEmpty()) {
                    JSONObject requests = new JSONObject();
                    for (Map.Entry<String, CommentAttempt> entry : commentAttempts.entrySet()) {
                        CommentAttempt attempt = entry.getValue();
                        requests.put(entry.getKey(), new JSONObject().put("id", attempt.id.toString())
                                .put("prefix", attempt.prefix).put("steer", attempt.steer));
                    }
                    record.put("attempts", requests);
                }
            } catch (JSONException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
        String serialized = record == null ? null : record.toString();
        boolean saved = (!durable && Objects.equals(storedDraft, serialized))
                || localDrafts.save("task", id, record, durable);
        if (saved) {
            storedDraft = serialized;
            localDraftDirty = false;
        }
        boolean failed = !saved;
        if (failed != localDraftSaveFailed) {
            localDraftSaveFailed = failed;
            updateTaskComposer();
        }
        return saved;
    }

    private void restoreCommentAttempts(Bundle state) {
        Bundle saved = state.getBundle("comment_attempts");
        if (saved != null) {
            for (String scope : saved.keySet()) {
                Bundle attempt = saved.getBundle(scope);
                if (attempt != null) commentAttempts.put(scope, new CommentAttempt(
                        UUID.fromString(attempt.getString("id")), attempt.getString("prefix", ""),
                        attempt.getString("steer", "")));
            }
            return;
        }
        String id = state.getString("comment_key");
        String text = state.getString("comment_text");
        String body = state.getString("comment_body");
        String agent = state.getString("comment_agent");
        if (id != null && text != null && body != null && agent != null && body.endsWith(text)) {
            String scope = commentScope(state.getString("comment_parent"), agent, text);
            commentAttempts.put(scope, new CommentAttempt(UUID.fromString(id),
                    body.substring(0, body.length() - text.length()), state.getString("comment_run", "")));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!localDrafts.scopeToken().isEmpty() && !localDrafts.isCurrent()) {
            startActivity(new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            return;
        }
        reloadLocalDraft();
        resumed = true;
        if (contextVisible()) {
            scheduleViewport();
            refreshContext();
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        contextHandler.removeCallbacks(refreshTick);
        flushLocalDraft();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        contextHandler.removeCallbacks(saveDraftTick);
        if (messageSearch != null) messageSearch.dismiss();
        super.onDestroy();
    }

    private String path() {
        return "/api/issues/" + Api.segment(id);
    }

    private void show() {
        show(false);
    }

    private void show(boolean animateReturn) {
        if (mutating) return;
        rememberViewport();
        saveTaskInput();
        screen = "issue";
        contextRows = null;
        contextCards.clear();
        contextBusy = false;
        loadingAgentNames = false;
        contextHandler.removeCallbacks(refreshTick);
        page("任务详情");
        if (id == null || id.isEmpty()) {
            text("缺少任务标识。");
            return;
        }
        if (cached == null) text("正在载入任务…");
        run(() -> Api.object(api.get(path())), item -> {
            cached = item;
            body.removeAllViews();
            render(item);
            if (animateReturn) animatePageChange();
        }, failure -> {
            body.removeAllViews();
            if (cached != null) render(cached);
            else button("重新加载任务", this::show);
            error(failure);
        });
    }

    private void render(JSONObject issue) {
        toolbarIdentity(Api.first(issue, "identifier"), Api.first(issue, "title"));
        toolbarIcon(R.drawable.ic_search, "搜索任务对话", this::showMessageSearch);
        toolbarOverflow("更多操作", this::actions);
        scroll.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE
                    || action == MotionEvent.ACTION_SCROLL) cancelPendingJump();
            return false;
        });
        android.content.res.Configuration configuration = getResources().getConfiguration();
        boolean stacked = configuration.screenWidthDp <= 360 || configuration.fontScale >= 1.3f;
        LinearLayout summary = new LinearLayout(this);
        summary.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        summary.setGravity(Gravity.CENTER_VERTICAL);
        summary.setBackground(shape(R.color.surface, R.color.line, 12));
        summary.setPadding(dp(12), dp(10), dp(12), dp(10));
        TextView state = label("任务状态 · " + IssueText.status(issue), 14, R.color.accent);
        state.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        summary.addView(state, new LinearLayout.LayoutParams(stacked ? -1 : 0, -2, stacked ? 0 : 1));
        ownerLine = label("", 13, R.color.muted);
        ownerLine.setPadding(stacked ? 0 : dp(8), stacked ? dp(4) : 0, 0, 0);
        summary.addView(ownerLine, new LinearLayout.LayoutParams(stacked ? -1 : 0, -2, stacked ? 0 : 1));
        body.addView(summary, new LinearLayout.LayoutParams(-1, -2));
        showOwner();
        showDescription(issue);
        heading("任务对话");
        contextRows = new LinearLayout(this);
        contextRows.setOrientation(LinearLayout.VERTICAL);
        body.addView(contextRows, new LinearLayout.LayoutParams(-1, -2));
        buildTaskComposer();
        renderContext();
        refreshContext();
        if (restoreMessageSearch) {
            restoreMessageSearch = false;
            showMessageSearch();
        }
    }

    private void showDescription(JSONObject issue) {
        LinearLayout summary = new LinearLayout(this);
        summary.setOrientation(LinearLayout.VERTICAL);
        summary.setPadding(dp(10), dp(4), dp(10), dp(8));
        summary.setBackground(shape(R.color.surface, R.color.line, 12));
        String description = Api.first(issue, "description");
        if (!description.isEmpty()) addMarkdown(summary, description);
        String start = Api.first(issue, "start_date");
        String due = Api.first(issue, "due_date");
        if (!start.isEmpty()) summary.addView(label("开始日期  " + start, 14, R.color.muted));
        if (!due.isEmpty()) summary.addView(label("截止日期  " + due, 14, R.color.muted));
        JSONArray labels = issue.optJSONArray("labels");
        ArrayList<String> names = new ArrayList<>();
        for (int i = 0; labels != null && i < labels.length(); i++) {
            String name = Api.first(labels.optJSONObject(i), "name");
            if (!name.isEmpty()) names.add(name);
        }
        if (!names.isEmpty()) summary.addView(label("标签  " + String.join("、", names), 14, R.color.muted));
        if (summary.getChildCount() == 0) summary.addView(label("暂无任务说明", 14, R.color.muted));
        String title = Api.first(issue, "title");
        if (!title.isEmpty()) {
            TextView fullTitle = label(title, 17, R.color.ink);
            fullTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            fullTitle.setTextIsSelectable(true);
            fullTitle.setPadding(0, dp(4), 0, dp(3));
            summary.addView(fullTitle, 0);
        }
        summary.setVisibility(descriptionExpanded ? View.VISIBLE : View.GONE);
        Button more = quietButton(descriptionExpanded ? "收起任务说明" : "任务说明", null);
        more.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        more.setSelected(descriptionExpanded);
        more.setOnClickListener(view -> {
            cancelPendingJump();
            descriptionExpanded = !descriptionExpanded;
            summary.setVisibility(descriptionExpanded ? View.VISIBLE : View.GONE);
            more.setText(descriptionExpanded ? "收起任务说明" : "任务说明");
            more.setSelected(descriptionExpanded);
        });
        body.addView(more);
        body.addView(summary, new LinearLayout.LayoutParams(-1, -2));
    }

    private void showOwner() {
        String type = Api.first(cached, "assignee_type");
        String id = Api.first(cached, "assignee_id");
        if (id.isEmpty()) ownerLine.setText("未指派负责人");
        else if ("agent".equals(type)) ownerLine.setText("智能体 · " + agentNames.getOrDefault(id, "已指派"));
        else ownerLine.setText("负责人 · " + ("squad".equals(type) ? "已指派小队" : "已指派成员"));
    }

    private void buildTaskComposer() {
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setPadding(dp(12), 0, dp(12), dp(8));
        footer.setBackgroundColor(getColor(R.color.surface));
        buildExecutionSummary(footer);

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        recipientButton = quietButton("", this::chooseRecipient);
        recipientButton.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        recipientButton.setMaxLines(2);
        recipientButton.setEllipsize(TextUtils.TruncateAt.END);
        controls.addView(recipientButton, new LinearLayout.LayoutParams(0, -2, 1));
        latestButton = quietButton("最新消息", this::jumpLatest);
        controls.addView(latestButton);
        footer.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        buildDraftQuote(footer);

        sendReceipt = label("", 13, R.color.muted);
        sendReceipt.setPadding(dp(8), 0, dp(8), dp(5));
        sendReceipt.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        footer.addView(sendReceipt, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout entry = new LinearLayout(this);
        entry.setGravity(Gravity.BOTTOM);
        taskInput = new EditText(this);
        taskInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        styleField(taskInput);
        taskInput.setMaxLines(4);
        taskInput.setText(taskDraft);
        taskInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable value) {
                updateTaskComposer();
                queueLocalDraftSave();
            }
        });
        entry.addView(taskInput, new LinearLayout.LayoutParams(0, -2, 1));
        sendButton = actionButton("发送", true, this::sendTaskComment);
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(-2, -2);
        sendParams.setMarginStart(dp(8));
        entry.addView(sendButton, sendParams);
        footer.addView(entry, new LinearLayout.LayoutParams(-1, -2));
        dock(footer);
        composerHost = findViewById(android.R.id.content);
        composerHost.addOnLayoutChangeListener(composerExtent);
        updateComposerExtent(composerHost.getHeight());
        focusPage();
        updateTaskComposer();
    }

    private void updateComposerExtent(int height) {
        if (taskInput == null || height <= 0) return;
        boolean largeText = getResources().getConfiguration().fontScale >= 1.3f;
        boolean compact = height < dp(largeText ? 460 : 330);
        if (compact == compactComposer) return;
        compactComposer = compact;
        recipientButton.setMaxLines(compact ? 1 : 2);
        taskInput.setMaxLines(compact ? 2 : 4);
        draftQuoteSource.setMaxLines(compact ? 1 : 2);
        updateDraftQuote();
        latestButton.setVisibility(compact ? View.GONE : View.VISIBLE);
        updateExecutionSummary();
    }

    private void buildDraftQuote(LinearLayout footer) {
        draftQuote = new LinearLayout(this);
        draftQuote.setGravity(Gravity.CENTER_VERTICAL);
        draftQuote.setBackground(shape(R.color.accent_soft, R.color.line, 12));
        draftQuote.setVisibility(View.GONE);
        draftQuoteSource = quoteButton("", () -> openQuoteSource(quotedCommentId));
        draftQuote.addView(draftQuoteSource, new LinearLayout.LayoutParams(0, -2, 1));
        removeQuote = quietButton("×", () -> setQuotedComment(null));
        removeQuote.setTextSize(22);
        removeQuote.setPadding(0, 0, 0, 0);
        removeQuote.setContentDescription("移除引用");
        draftQuote.addView(removeQuote, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(4);
        footer.addView(draftQuote, params);
    }

    private Button quoteButton(String text, Runnable action) {
        Button button = quietButton(text, action);
        button.setTextColor(getColor(R.color.ink));
        button.setTextSize(13);
        button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setMaxLines(2);
        button.setEllipsize(TextUtils.TruncateAt.END);
        return button;
    }

    private void setQuotedComment(String commentId) {
        if (sendingTaskComment || Objects.equals(quotedCommentId, commentId)) return;
        quotedCommentId = commentId;
        receipt = "";
        if (taskInput != null) taskInput.setError(null);
        updateTaskComposer();
        queueLocalDraftSave();
    }

    private void replyInComposer(String commentId) {
        if (mutating || taskInput == null || !replySources.containsKey(commentId)) return;
        setQuotedComment(commentId);
        if (!taskInput.hasFocus() && taskInput.requestFocus()) taskInput.setSelection(taskInput.length());
        InputMethodManager keyboard = getSystemService(InputMethodManager.class);
        if (keyboard != null) keyboard.showSoftInput(taskInput, InputMethodManager.SHOW_IMPLICIT);
    }

    private void openQuoteSource(String commentId) {
        if (replySources.containsKey(commentId)) revealContextMessage("comment/" + commentId, "");
    }

    private void updateDraftQuote() {
        draftQuote.setVisibility(quotedCommentId == null ? View.GONE : View.VISIBLE);
        if (quotedCommentId == null) return;
        boolean available = replySources.containsKey(quotedCommentId);
        String full = available ? replyPreview(quotedCommentId)
                : commentsUnavailable ? "暂时无法确认原消息"
                : timelineComments == null ? "正在载入原消息…" : "引用的消息暂不可用";
        String text = available && compactComposer ? "引用 · " + replyExcerpt(quotedCommentId) : full;
        if (!TextUtils.equals(draftQuoteSource.getText(), text)) draftQuoteSource.setText(text);
        draftQuoteSource.setContentDescription(available ? "查看引用原文，" + full : text);
        draftQuoteSource.setEnabled(available);
        removeQuote.setEnabled(!sendingTaskComment);
    }

    private void buildExecutionSummary(LinearLayout footer) {
        executionSummary = new LinearLayout(this);
        executionSummary.setGravity(Gravity.CENTER_VERTICAL);
        executionSummary.setPadding(dp(9), 0, dp(2), 0);
        executionSummary.setBackground(shape(R.color.page_background, R.color.line, 12));
        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        executionState = label("", 14, R.color.ink);
        executionState.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        executionState.setMaxLines(2);
        executionState.setEllipsize(TextUtils.TruncateAt.END);
        copy.addView(executionState);
        executionProgress = label("", 12, R.color.muted);
        executionProgress.setMaxLines(1);
        executionProgress.setEllipsize(TextUtils.TruncateAt.END);
        copy.addView(executionProgress);
        executionSummary.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        executionDetails = quietButton("执行详情", this::showCurrentExecution);
        executionSummary.addView(executionDetails);
        LinearLayout.LayoutParams margin = new LinearLayout.LayoutParams(-1, -2);
        margin.topMargin = dp(6);
        footer.addView(executionSummary, margin);
        updateExecutionSummary();
    }

    private void updateExecutionSummary() {
        if (executionSummary == null) return;
        executionSummary.setVisibility(!compactComposer && (execution != null || runsUnavailable) ? View.VISIBLE : View.GONE);
        String action = execution == null ? "重试" : "执行详情";
        if (!TextUtils.equals(executionDetails.getText(), action)) executionDetails.setText(action);
        if (execution == null) {
            executionState.setText("执行状态暂未更新");
            executionProgress.setVisibility(View.GONE);
            return;
        }
        String status = IssueContext.runState(Api.first(execution, "status"));
        String agent = executionAgent(execution);
        String state = (runsUnavailable ? "上次确认 · " : "执行 · ") + status;
        if (!agent.isEmpty()) state += " · " + agent;
        if (!TextUtils.equals(executionState.getText(), state)) executionState.setText(state);
        String latest = IssueContext.runId(execution).equals(progressTask) ? progress : "";
        if (!latest.isEmpty() && (runsUnavailable || progressUnavailable)) latest = "上次进展 · " + latest;
        if (latest.isEmpty() && progressUnavailable) latest = "进度暂未更新";
        if (latest.isEmpty()) latest = IssueText.date(IssueContext.runTime(execution));
        if (!TextUtils.equals(executionProgress.getText(), latest)) executionProgress.setText(latest);
        executionProgress.setVisibility(latest.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private String executionAgent(JSONObject run) {
        String name = IssueContext.agentName(run);
        if (!name.isEmpty()) return name;
        return agentNames.getOrDefault(Api.first(run, "agent_id"), "");
    }

    private void showCurrentExecution() {
        cancelPendingJump();
        if (execution == null) refreshContext();
        else openRun(IssueContext.runId(execution));
    }

    private void saveTaskInput() {
        flushLocalDraft();
        if (taskInput != null) taskDraft = taskInput.getText().toString();
        if (composerHost != null) composerHost.removeOnLayoutChangeListener(composerExtent);
        composerHost = null;
        compactComposer = false;
        taskInput = null;
        recipientButton = null;
        latestButton = null;
        sendButton = null;
        sendReceipt = null;
        draftQuote = null;
        draftQuoteSource = null;
        removeQuote = null;
        executionSummary = null;
        executionState = null;
        executionProgress = null;
        executionDetails = null;
        displayedSteerRun = "";
        choosingRecipient = false;
    }

    private String assignedAgent() {
        return "agent".equals(Api.first(cached, "assignee_type")) ? Api.first(cached, "assignee_id") : "";
    }

    private String recipient() {
        return selectedRecipient == null ? assignedAgent() : selectedRecipient;
    }

    private String recipientName(String agent) {
        return agentNames.getOrDefault(agent, selectedRecipientName.isEmpty() ? "当前智能体" : selectedRecipientName);
    }

    private void updateTaskComposer() {
        if (taskInput == null) return;
        String agent = recipient();
        String scope = agent.isEmpty() ? "按任务规则发表评论" : "发给 " + recipientName(agent);
        CommentAttempt retry = commentAttempts.isEmpty() ? null : commentAttempts.get(
                commentScope(quotedCommentId, agent, taskInput.getText().toString().trim()));
        displayedSteerRun = quotedCommentId == null && !agent.isEmpty()
                ? (retry != null ? retry.steer : supplementaryRunFor(agent)) : "";
        if (retry != null && !sendingTaskComment) scope += " · 重试原请求";
        else if (!displayedSteerRun.isEmpty()) scope += " · 优先追加到当前执行";
        if (!TextUtils.equals(recipientButton.getText(), scope)) {
            recipientButton.setText(scope);
            recipientButton.setContentDescription(scope + "，更改发送对象");
        }
        recipientButton.setEnabled(!sendingTaskComment && !choosingRecipient);
        updateDraftQuote();
        taskInput.setHint(agent.isEmpty() ? "输入任务评论" : "写下想让智能体继续做的事");
        taskInput.setEnabled(!sendingTaskComment);
        sendButton.setEnabled(!sendingTaskComment && !choosingRecipient
                && (quotedCommentId == null || replySources.containsKey(quotedCommentId)));
        sendButton.setText(sendingTaskComment ? "发送中…" : "发送");
        String status = receipt.isEmpty() && localDraftSaveFailed ? "草稿暂未保存到本机" : receipt;
        if (!TextUtils.equals(sendReceipt.getText(), status)) sendReceipt.setText(status);
        sendReceipt.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void chooseRecipient() {
        if (mutating || choosingRecipient) return;
        choosingRecipient = true;
        updateTaskComposer();
        run(() -> Api.array(api.get("/api/agents"), "agents"), agents -> {
            choosingRecipient = false;
            updateTaskComposer();
            ArrayList<String> ids = new ArrayList<>();
            ArrayList<String> names = new ArrayList<>();
            ids.add("");
            names.add("按任务规则发表评论");
            String assigned = assignedAgent();
            if (!assigned.isEmpty()) {
                ids.add(null);
                names.add("跟随任务指派 · " + agentNames.getOrDefault(assigned, "当前智能体"));
            }
            for (int i = 0; i < agents.length(); i++) {
                JSONObject agent = agents.optJSONObject(i);
                String agentId = Api.first(agent, "id");
                String name = Api.first(agent, "name");
                if (agent == null || agentId.isEmpty() || name.isEmpty()
                        || !agent.isNull("archived_at") || agent.optBoolean("archived")) continue;
                ids.add(agentId);
                names.add(name);
                agentNames.put(agentId, name);
            }
            showRecipientChoices(ids, names);
        }, failure -> {
            choosingRecipient = false;
            updateTaskComposer();
            error(failure);
        });
    }

    private void showRecipientChoices(List<String> ids, List<String> names) {
        new AlertDialog.Builder(this).setTitle("选择发送对象")
                .setSingleChoiceItems(names.toArray(new String[0]), ids.indexOf(selectedRecipient), (dialog, which) -> {
                    selectedRecipient = ids.get(which);
                    selectedRecipientName = selectedRecipient == null || selectedRecipient.isEmpty() ? "" : names.get(which);
                    if (taskInput != null) taskInput.setError(null);
                    updateTaskComposer();
                    queueLocalDraftSave();
                    dialog.dismiss();
                }).setNegativeButton("取消", null).show();
    }

    private String supplementaryRunFor(String agent) {
        return runsUnavailable ? "" : IssueContext.supplementRun(timelineRuns, agent);
    }

    private void actions() {
        cancelPendingJump();
        List<String> labels = new ArrayList<>(java.util.Arrays.asList("按任务规则发表评论", "刷新任务和上下文",
                "编辑标题和描述", "修改状态", "修改优先级", "指派负责人", "设置任务日期", "管理任务标签", "附件",
                "子任务和关联 PR", "执行记录"));
        List<Runnable> controls = new ArrayList<>(java.util.Arrays.asList(() -> commentDialog(null), this::show,
                () -> startActivityForResult(workspaceScreen(IssueEditorActivity.class).putExtra("issue_id", id), EDIT),
                this::statusPicker, this::priorityPicker, this::assignmentMenu, this::dateMenu,
                this::labels, this::attachments, this::relations, this::runs));
        if (compactComposer) {
            labels.add(0, "最新消息");
            controls.add(0, this::jumpLatest);
            if (execution != null || runsUnavailable) {
                labels.add(1, execution == null ? "重试运行状态" : "当前执行详情");
                controls.add(1, this::showCurrentExecution);
            }
        }
        showActionSheet("任务操作", labels.toArray(new String[0]), which -> {
            if (!mutating) controls.get(which).run();
        });
    }

    private void contextAction(LinearLayout holder, String title, String description, Runnable action) {
        Button button = quietButton(title, action);
        button.setTextColor(getColor(R.color.muted));
        button.setTextSize(13);
        button.setMinWidth(dp(48));
        button.setMinimumWidth(dp(48));
        button.setMaxLines(1);
        if (!title.equals(description)) button.setContentDescription(description);
        holder.addView(button, new LinearLayout.LayoutParams(-2, -2));
    }

    private boolean contextVisible() {
        return contextRows != null && "issue".equals(screen);
    }

    private void refreshContext() {
        if (!resumed || !contextVisible() || contextBusy) return;
        contextHandler.removeCallbacks(refreshTick);
        contextBusy = true;
        run(() -> IssueContext.fetch(api, path()), update -> {
            contextBusy = false;
            boolean changed = update.commentsUnavailable != commentsUnavailable
                    || update.runsUnavailable != runsUnavailable;
            commentsUnavailable = update.commentsUnavailable;
            runsUnavailable = update.runsUnavailable;
            if (update.comments != null) {
                changed |= different(timelineComments, update.comments);
                timelineComments = update.comments;
                for (int i = 0; i < timelineComments.length(); i++) {
                    submittedComments.remove(Api.first(timelineComments.optJSONObject(i), "id"));
                }
            }
            if (update.runs != null) {
                changed |= !IssueContext.sameCompletedReplies(timelineRuns, update.runs);
                timelineRuns = update.runs;
                execution = update.execution;
                if (!progressTask.equals(update.progressTask) || !update.progressUnavailable) {
                    progress = update.progress;
                }
                progressTask = update.progressTask;
                progressUnavailable = update.progressUnavailable;
            }
            updateExecutionSummary();
            updateTaskComposer();
            if (changed) renderContext();
            if (jumpOnRefresh && !commentsUnavailable) {
                jumpOnRefresh = false;
                jumpLatest();
            }
            scheduleViewport();
            loadAgentNames();
            if (resumed && contextVisible()) {
                contextHandler.postDelayed(refreshTick, hasActiveRun() ? 7_000 : 13_000);
            }
        });
    }

    private static boolean different(JSONArray previous, JSONArray next) {
        return previous == null || !previous.toString().equals(next.toString());
    }

    private boolean hasActiveRun() {
        for (int i = 0; timelineRuns != null && i < timelineRuns.length(); i++) {
            JSONObject run = timelineRuns.optJSONObject(i);
            if (IssueContext.canShowRun(run) && IssueContext.isActive(Api.first(run, "status"))) return true;
        }
        return false;
    }

    private void loadAgentNames() {
        if (namesLoaded || loadingAgentNames || !contextVisible()) return;
        boolean needed = execution != null || "agent".equals(Api.first(cached, "assignee_type"));
        for (IssueContext.Item item : IssueContext.combine(timelineComments, timelineRuns)) {
            if (item.run || ("agent".equals(Api.first(item.data, "actor_type"))
                    && Api.first(item.data, "actor_name").isEmpty())) {
                needed = true;
                break;
            }
        }
        if (!needed) return;
        loadingAgentNames = true;
        run(() -> Api.array(api.get("/api/agents", "include_archived", "true"), "agents"), result -> {
            loadingAgentNames = false;
            namesLoaded = true;
            for (int i = 0; i < result.length(); i++) {
                JSONObject agent = result.optJSONObject(i);
                String id = Api.first(agent, "id");
                String name = Api.first(agent, "name");
                if (!id.isEmpty() && !name.isEmpty()) agentNames.put(id, name);
            }
            if (!agentNames.isEmpty()) {
                updateExecutionSummary();
                showOwner();
                updateTaskComposer();
                renderContext();
            }
        }, failure -> {
            loadingAgentNames = false;
            namesLoaded = true;
        });
    }

    private void renderContext() {
        if (!contextVisible()) return;
        rememberViewport();
        latestRow = null;
        latestConversation = null;
        searchMatchedBody = null;
        contextCards.clear();
        contextRows.removeAllViews();
        List<IssueContext.Item> items = IssueContext.combine(visibleComments(), timelineRuns);
        contextItems = items;
        replySources.clear();
        replyExcerpts.clear();
        for (IssueContext.Item item : items) {
            String commentId = item.run ? "" : Api.first(item.data, "id");
            if (!commentId.isEmpty()) replySources.put(commentId, item);
        }
        updateTaskComposer();
        updateMessageSearch();
        resolveInboxAnchor(items);
        if (inboxTargetUnavailable) {
            contextRows.addView(label("关联消息不可用，已打开任务。", 14, R.color.muted));
        }
        if (commentsUnavailable) {
            contextRows.addView(label("评论暂时无法更新。", 14, R.color.muted));
            cardButton(contextRows, "重试评论", this::refreshContext);
        }
        if (items.isEmpty() && !commentsUnavailable) {
            String message = timelineComments == null ? "正在载入上下文…" : "还没有评论或智能体回复。";
            contextRows.addView(label(message, 14, R.color.muted));
        }
        int targetIndex = findMessageTarget(items);
        int end = targetIndex < 0 ? items.size() : Math.min(items.size(), targetIndex + 1 + newerContextMessages);
        int first = Math.max(0, end - visibleMessages);
        for (int i = end - 1; i >= 0; i--) {
            if (isConversation(items.get(i))) {
                first = Math.min(first, i);
                break;
            }
        }
        if (viewportToRestore != null && !viewportToRestore.key.isEmpty()) {
            for (int i = 0; i < first; i++) {
                if (viewportToRestore.key.equals(cardKey(items.get(i)))) {
                    first = i;
                    break;
                }
            }
        }
        if (first > 0) {
            cardButton(contextRows, "显示更早的消息（" + first + " 条）", () -> {
                cancelPendingJump();
                viewportToRestore = captureViewport();
                visibleMessages += CONTEXT_PAGE;
                renderContext();
            });
        }
        for (int i = first; i < end; i++) {
            IssueContext.Item item = items.get(i);
            latestRow = renderContextItem(item);
            String key = cardKey(item);
            if (!key.isEmpty()) contextCards.put(key, latestRow);
            if (isConversation(item)) latestConversation = latestRow;
        }
        if (end < items.size()) {
            cardButton(contextRows, "显示更新的消息（" + (items.size() - end) + " 条）", () -> {
                cancelPendingJump();
                viewportToRestore = captureViewport();
                int added = Math.min(CONTEXT_PAGE, items.size() - end);
                newerContextMessages += added;
                visibleMessages += added;
                renderContext();
            });
        }
        scheduleViewport();
    }

    private void showMessageSearch() {
        if (!contextVisible() || messageSearch != null) return;
        IssueMessageSearch search = new IssueMessageSearch(this, lastSearchQuery, lastSearchPosition,
                this::revealContextMessage);
        messageSearch = search;
        search.setOnDismissListener(dialog -> {
            lastSearchQuery = search.query();
            lastSearchPosition = search.savePosition();
            messageSearch = null;
        });
        search.show();
        updateMessageSearch();
    }

    private void updateMessageSearch() {
        if (messageSearch == null || !messageSearch.isShowing()) return;
        List<IssueMessageSearch.Entry> entries = new ArrayList<>();
        for (IssueContext.Item item : contextItems) {
            String key = cardKey(item);
            if (key.isEmpty() || !isConversation(item)) continue;
            entries.add(new IssueMessageSearch.Entry(key, messageAuthor(item), IssueText.date(item.when), item.content));
        }
        messageSearch.update(entries, timelineComments != null || timelineRuns != null,
                commentsUnavailable || runsUnavailable);
    }

    private void revealContextMessage(String key, String term) {
        cancelPendingJump();
        messageNavigation++;
        messageTarget = key;
        targetTerm = term;
        newerContextMessages = CONTEXT_PAGE / 2;
        visibleMessages = CONTEXT_PAGE;
        messageJumpPending = true;
        viewportToRestore = new Viewport(key, 0, scroll.getScrollY());
        renderContext();
    }

    private int findMessageTarget(List<IssueContext.Item> items) {
        if (messageTarget == null) return -1;
        for (int i = 0; i < items.size(); i++) {
            if (messageTarget.equals(cardKey(items.get(i)))) return i;
        }
        if (timelineComments == null || commentsUnavailable) return -1;
        if (messageTarget.startsWith("run/")) {
            java.util.regex.Pattern term = IssueMessageSearch.pattern(targetTerm);
            for (int i = 0; i < items.size(); i++) {
                IssueContext.Item item = items.get(i);
                if (item.run || !"agent".equals(Api.first(item.data, "actor_type"))
                        || !messageTarget.equals("run/" + item.taskId()) || cardKey(item).isEmpty()) continue;
                CharSequence body = IssueMarkdown.render(item.content, getColor(R.color.page_background));
                if (IssueMessageSearch.find(term, body) < 0
                        && IssueMessageSearch.find(term, messageAuthor(item)) < 0) continue;
                String replacement = cardKey(item);
                if (viewportToRestore != null && messageTarget.equals(viewportToRestore.key)) {
                    viewportToRestore = new Viewport(replacement, viewportToRestore.offset, viewportToRestore.scrollY);
                }
                messageTarget = replacement;
                return i;
            }
            if (timelineRuns == null || runsUnavailable) return -1;
        }
        if (messageJumpPending) Toast.makeText(this, "这条消息已不可用", Toast.LENGTH_SHORT).show();
        messageTarget = null;
        messageJumpPending = false;
        return -1;
    }

    private void resolveInboxAnchor(List<IssueContext.Item> items) {
        if (pendingInboxAnchor == null || timelineComments == null || commentsUnavailable) return;
        boolean runAnchor = pendingInboxAnchor.startsWith("run/");
        String fallback = null;
        String match = null;
        for (IssueContext.Item item : items) {
            String key = cardKey(item);
            if (pendingInboxAnchor.equals(key)) {
                match = key;
                break;
            }
            if (runAnchor && !item.run && !key.isEmpty()
                    && pendingInboxAnchor.equals("run/" + item.taskId())) fallback = key;
        }
        if (match == null) match = fallback;
        if (match == null && runAnchor && (timelineRuns == null || runsUnavailable)) return;
        pendingInboxAnchor = null;
        openAtLatest = false;
        explicitLatest = false;
        inboxHighlight = match;
        inboxTargetUnavailable = match == null;
        viewportToRestore = new Viewport(match == null ? "" : match, 0, 0);
    }

    private static boolean isConversation(IssueContext.Item item) {
        return item.run || !"system".equals(Api.first(item.data, "actor_type"));
    }

    private static String cardKey(IssueContext.Item item) {
        String id = item.run ? item.taskId() : Api.first(item.data, "id");
        return id.isEmpty() ? "" : (item.run ? "run/" : "comment/") + id;
    }

    private JSONArray visibleComments() {
        if (submittedComments.isEmpty()) return timelineComments;
        JSONArray visible = new JSONArray();
        java.util.HashSet<String> ids = new java.util.HashSet<>();
        for (int i = 0; timelineComments != null && i < timelineComments.length(); i++) {
            visible.put(timelineComments.opt(i));
            ids.add(Api.first(timelineComments.optJSONObject(i), "id"));
        }
        for (Map.Entry<String, JSONObject> item : submittedComments.entrySet()) {
            if (!ids.contains(item.getKey())) visible.put(item.getValue());
        }
        return visible;
    }

    private String messageAuthor(IssueContext.Item item) {
        String name = item.run ? IssueContext.agentName(item.data) : Api.first(item.data, "actor_name");
        if (!name.isEmpty()) return name;
        String actor = Api.first(item.data, "actor_type");
        if (item.run || "agent".equals(actor)) {
            String id = item.run ? Api.first(item.data, "agent_id") : Api.first(item.data, "actor_id");
            return agentNames.getOrDefault(id, "智能体");
        }
        return "system".equals(actor) ? "系统" : "成员";
    }

    private String replyPreview(String parent) {
        IssueContext.Item item = replySources.get(parent);
        return item == null ? "引用的消息暂不可用" : "引用 · " + messageAuthor(item) + " · " + replyExcerpt(parent);
    }

    private String replyExcerpt(String parent) {
        return replyExcerpts.computeIfAbsent(parent, key -> {
            String summary = IssueMarkdown.render(replySources.get(key).content, getColor(R.color.page_background)).toString()
                    .replaceAll("\\p{javaWhitespace}+", " ").trim();
            if (summary.isEmpty()) summary = "附件";
            int count = summary.codePointCount(0, summary.length());
            if (count > 90) summary = summary.substring(0, summary.offsetByCodePoints(0, 90)) + "…";
            return summary;
        });
    }

    private View renderContextItem(IssueContext.Item item) {
        JSONObject json = item.data;
        boolean agent = item.run || "agent".equals(Api.first(json, "actor_type"));
        String name = messageAuthor(item);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(4), dp(8), dp(12));
        String key = cardKey(item);
        boolean highlighted = key.equals(inboxHighlight);
        boolean located = key.equals(messageTarget);
        card.setBackground(shape(highlighted ? R.color.accent_soft : R.color.surface,
                located ? R.color.accent : R.color.line, 12));
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout attribution = new LinearLayout(this);
        attribution.setOrientation(LinearLayout.VERTICAL);
        attribution.setPadding(0, dp(5), dp(4), dp(5));
        TextView header = label(name, 15, R.color.ink);
        header.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        java.util.regex.Pattern term = located && !targetTerm.isEmpty() ? IssueMessageSearch.pattern(targetTerm) : null;
        if (term != null) {
            header.setText(IssueMessageSearch.highlight(this, name,
                    IssueMessageSearch.find(term, name), targetTerm.length()));
        }
        attribution.addView(header);
        String when = IssueText.date(item.when);
        String detail = agent ? "智能体回复" : "任务评论";
        if (highlighted) detail += " · 关联通知";
        attribution.addView(label(detail + (when.isEmpty() ? "" : "  ·  " + when), 13, R.color.muted));
        headerRow.addView(attribution, new LinearLayout.LayoutParams(0, -2, 1));
        String commentId = item.run ? "" : Api.first(json, "id");
        if (!commentId.isEmpty()) {
            if (isConversation(item)) {
                contextAction(headerRow, "回复", "引用此消息并回复", () -> replyInComposer(commentId));
            } else contextAction(headerRow, "回复", "回复", () -> commentDialog(commentId));
        }
        if (item.run) contextAction(headerRow, "记录", "查看执行记录", () -> openRun(item.taskId()));
        card.addView(headerRow, new LinearLayout.LayoutParams(-1, -2));
        String parentId = item.run ? "" : Api.first(json, "parent_id");
        if (!parentId.isEmpty()) {
            String text = replyPreview(parentId);
            if (replySources.containsKey(parentId)) {
                Button quote = quoteButton(text, () -> openQuoteSource(parentId));
                quote.setBackground(shape(R.color.accent_soft, R.color.line, 9));
                quote.setContentDescription("查看引用原文，" + text);
                card.addView(quote, new LinearLayout.LayoutParams(-1, -2));
            } else {
                card.addView(label(text, 13, R.color.muted));
            }
        }
        JSONArray attachments = json.optJSONArray("attachments");
        MessageImages.Content media = messageImages().parse(item.content, attachments);
        if (!media.text.toString().trim().isEmpty()) {
            TextView content = addRenderedMarkdown(card, media.text);
            if (term != null) {
                int offset = IssueMessageSearch.find(term, content.getText());
                if (offset >= 0) {
                    content.setText(IssueMessageSearch.highlight(this, content.getText(), offset, targetTerm.length()));
                    searchMatchedBody = content;
                    searchMatchOffset = offset;
                }
            }
        }
        messageImages().append(card, media, this::saveAttachment);
        for (int i = 0; attachments != null && i < attachments.length(); i++) {
            JSONObject attachment = attachments.optJSONObject(i);
            String id = Api.first(attachment, "id");
            String title = Api.first(attachment, "filename", "name");
            if (!id.isEmpty() && !title.isEmpty() && !media.hasPreview(attachment)) {
                cardButton(card, title, () -> saveAttachment(id, title));
            }
        }
        String sent = sentReceipts.get(commentId);
        if (sent != null) {
            TextView confirmed = label(sent, 12, R.color.muted);
            confirmed.setPadding(0, dp(3), 0, dp(2));
            card.addView(confirmed, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        contextRows.addView(card, params);
        return card;
    }

    private void cardButton(LinearLayout parent, String title, Runnable action) {
        Button view = quietButton(title, action);
        view.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        parent.addView(view, new LinearLayout.LayoutParams(-1, -2));
    }

    private TextView addMarkdown(LinearLayout parent, String raw) {
        return addRenderedMarkdown(parent, IssueMarkdown.render(raw, getColor(R.color.page_background)));
    }

    private TextView addRenderedMarkdown(LinearLayout parent, CharSequence formatted) {
        TextView content = label("", 15, R.color.ink);
        content.setPadding(0, dp(7), 0, dp(4));
        content.setText(formatted);
        content.setTextIsSelectable(true);
        parent.addView(content, new LinearLayout.LayoutParams(-1, -2));
        return content;
    }

    private void jumpLatest() {
        if (!contextVisible()) return;
        boolean restoreNewestWindow = messageTarget != null;
        messageTarget = null;
        messageJumpPending = false;
        pendingInboxAnchor = null;
        openAtLatest = false;
        explicitLatest = true;
        viewportToRestore = null;
        if (restoreNewestWindow) {
            visibleMessages = CONTEXT_PAGE;
            renderContext();
        } else scheduleViewport();
    }

    private void cancelPendingJump() {
        pendingInboxAnchor = null;
        openAtLatest = false;
        explicitLatest = false;
        jumpOnRefresh = false;
        messageJumpPending = false;
        viewportToRestore = null;
    }

    private void rememberViewport() {
        if (contextVisible() && !openAtLatest && !explicitLatest && viewportToRestore == null
                && contextRows.getHeight() > 0) viewportToRestore = captureViewport();
    }

    private Viewport captureViewport() {
        int y = scroll.getScrollY();
        for (Map.Entry<String, View> card : contextCards.entrySet()) {
            View view = card.getValue();
            int top = contextRows.getTop() + view.getTop();
            if (view.getHeight() > 0 && y < top + view.getHeight()) {
                // A negative offset preserves the header or gap above the first visible card.
                return new Viewport(card.getKey(), y - top, y);
            }
        }
        return new Viewport("", 0, y);
    }

    private void scheduleViewport() {
        if (!resumed || !contextVisible() || scheduledViewport == scroll) return;
        boolean targetReady = messageJumpPending && contextCards.containsKey(messageTarget);
        if ((!openAtLatest && !explicitLatest && viewportToRestore == null)
                || (timelineComments == null && !targetReady && (!explicitLatest || latestRow == null))) return;
        ScrollView expected = scroll;
        scheduledViewport = expected;
        ViewTreeObserver observer = expected.getViewTreeObserver();
        observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                (observer.isAlive() ? observer : expected.getViewTreeObserver()).removeOnPreDrawListener(this);
                if (scheduledViewport == expected) scheduledViewport = null;
                if (resumed && scroll == expected && contextVisible()) applyViewport();
                return true;
            }
        });
        expected.invalidate();
    }

    private void applyViewport() {
        if (openAtLatest || explicitLatest) {
            openAtLatest = false;
            explicitLatest = false;
            viewportToRestore = null;
            View recent = latestConversation == null ? latestRow : latestConversation;
            if (recent != null) {
                scroll.scrollTo(0, Math.max(0, contextRows.getTop() + recent.getTop() - dp(4)));
            }
            return;
        }
        if (viewportToRestore == null) return;
        Viewport previous = viewportToRestore;
        View card = contextCards.get(previous.key);
        if (messageJumpPending && card == null && messageTarget != null) return;
        viewportToRestore = null;
        int destination = previous.scrollY;
        if (card != null) {
            destination = contextRows.getTop() + card.getTop()
                    + Math.min(previous.offset, Math.max(0, card.getHeight() - 1));
            Layout textLayout = searchMatchedBody == null ? null : searchMatchedBody.getLayout();
            if (messageJumpPending && textLayout != null) {
                int line = textLayout.getLineForOffset(searchMatchOffset);
                destination += searchMatchedBody.getTop() + searchMatchedBody.getTotalPaddingTop()
                        + textLayout.getLineTop(Math.max(0, line - 1));
            }
        }
        messageJumpPending = false;
        if (scroll.getScrollY() != destination) scroll.scrollTo(0, destination);
    }

    private static final class Viewport {
        final String key;
        final int offset;
        final int scrollY;

        Viewport(String key, int offset, int scrollY) {
            this.key = key;
            this.offset = offset;
            this.scrollY = scrollY;
        }
    }

    private void openRun(String task) {
        Intent intent = workspaceScreen(RunActivity.class).putExtra("task_id", task)
                .putExtra("issue_id", id);
        for (int i = 0; timelineRuns != null && i < timelineRuns.length(); i++) {
            JSONObject run = timelineRuns.optJSONObject(i);
            if (task.equals(IssueContext.runId(run))) {
                intent.putExtra("run_agent_name", executionAgent(run));
                break;
            }
        }
        startActivityForResult(intent, EDIT);
    }

    private void statusPicker() {
        run(() -> Api.array(api.get("/api/issue-statuses"), "statuses"), statuses -> {
            ArrayList<String> keys = new ArrayList<>();
            ArrayList<String> names = new ArrayList<>();
            for (int i = 0; i < statuses.length(); i++) {
                JSONObject item = statuses.optJSONObject(i);
                String key = Api.first(item, "key");
                if (key.isEmpty() || !item.isNull("archived_at")) continue;
                keys.add(key);
                names.add(IssueText.statusOption(item));
            }
            new AlertDialog.Builder(this).setTitle("修改状态")
                    .setItems(names.toArray(new String[0]), (dialog, which) -> {
                        String key = keys.get(which);
                        if (key.equals(Api.first(cached, "status"))) return;
                        new AlertDialog.Builder(this).setTitle("改为" + names.get(which) + "？")
                                .setMessage("工作区规则可能在状态变更后启动智能体。")
                                .setNegativeButton("返回", null)
                                .setNeutralButton("变更但暂不启动", (view, choice) ->
                                        saveField("status", key, true))
                                .setPositiveButton("变更状态", (view, choice) ->
                                        saveField("status", key, false)).show();
                    }).show();
        });
    }

    private void priorityPicker() {
        String[] values = {"urgent", "high", "medium", "low", "none"};
        String[] labels = {"紧急", "高", "中", "低", "无"};
        new AlertDialog.Builder(this).setTitle("修改优先级")
                .setItems(labels, (dialog, which) -> update("priority", values[which])).show();
    }

    private void update(String field, String value) {
        saveField(field, value, false);
    }

    private void saveField(String field, String value, boolean suppress) {
        mutate(() -> {
            JSONObject changes = new JSONObject().put(field, value == null ? JSONObject.NULL : value);
            if (suppress) changes.put("suppress_run", true);
            return api.send("PUT", path(), changes);
        }, this::show);
    }

    private void dateMenu() {
        String[] options = {"设置开始日期", "设置截止日期", "清除开始日期", "清除截止日期"};
        new AlertDialog.Builder(this).setTitle("设置任务日期").setItems(options, (dialog, choice) -> {
            String key = choice % 2 == 0 ? "start_date" : "due_date";
            if (choice < 2) chooseDate(key);
            else update(key, null);
        }).show();
    }

    private void chooseDate(String field) {
        LocalDate date = LocalDate.now();
        String current = Api.first(cached, field);
        if (current.length() >= 10) {
            try {
                date = LocalDate.parse(current.substring(0, 10));
            } catch (java.time.DateTimeException ignored) {
                // The picker starts on today when this server uses a different date representation.
            }
        }
        DatePickerDialog dialog = new DatePickerDialog(this, (view, year, month, day) ->
                update(field, LocalDate.of(year, month + 1, day).toString()),
                date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth());
        dialog.show();
    }

    private void labels() {
        if (mutating) return;
        contextSubpage("labels", "任务标签");
        button("刷新标签", this::labels);
        run(() -> new JSONArray()
                .put(Api.array(api.get(path() + "/labels"), "labels"))
                .put(Api.array(api.get("/api/labels", "resource_type", "issue"), "labels")), result -> {
            JSONArray attached = result.optJSONArray(0);
            JSONArray catalog = result.optJSONArray(1);
            java.util.HashSet<String> selected = new java.util.HashSet<>();
            for (int index = 0; index < attached.length(); index++) {
                String label = Api.first(attached.optJSONObject(index), "id", "label_id");
                if (!label.isEmpty()) selected.add(label);
            }
            if (catalog.length() == 0) text("工作区暂无任务标签。");
            for (int index = 0; index < catalog.length(); index++) {
                JSONObject item = catalog.optJSONObject(index);
                String label = Api.first(item, "id");
                if (label.isEmpty()) continue;
                String name = Api.first(item, "name");
                boolean active = selected.contains(label);
                row(name, active ? "已添加 · 点按移除" : "点按添加", () -> {
                    Runnable change = () -> mutate(() -> active
                            ? api.send("DELETE", path() + "/labels/" + Api.segment(label), null)
                            : api.send("POST", path() + "/labels", new JSONObject().put("label_id", label)),
                            this::labels);
                    if (active) new AlertDialog.Builder(this).setTitle("移除标签 " + name + "？")
                            .setNegativeButton("返回", null).setPositiveButton("移除", (dialog, which) -> change.run()).show();
                    else change.run();
                });
            }
        });
    }

    private void assignmentMenu() {
        String[] types = {"agent", "member", "squad"};
        String[] labels = {"智能体", "成员", "小队", "取消指派"};
        new AlertDialog.Builder(this).setTitle("指派负责人")
                .setItems(labels, (dialog, which) -> {
                    if (which < types.length) pickAssignee(types[which], labels[which]);
                    else assignment(null, null, "取消指派");
                }).show();
    }

    private void pickAssignee(String type, String category) {
        String endpoint;
        switch (type) {
            case "agent": endpoint = "/api/agents"; break;
            case "squad": endpoint = "/api/squads"; break;
            default: endpoint = "/api/workspaces/" + Api.segment(workspaceId()) + "/members";
        }
        run(() -> Api.array(api.get(endpoint), "agents", "squads", "members"), rows -> {
            ArrayList<String> ids = new ArrayList<>();
            ArrayList<String> names = new ArrayList<>();
            for (int index = 0; index < rows.length(); index++) {
                JSONObject item = rows.optJSONObject(index);
                if (item == null) continue;
                String candidate = type.equals("member") ? Api.first(item, "user_id") : Api.first(item, "id");
                String label = Api.first(item, "name", "display_name", "email");
                if (candidate.isEmpty() || label.isEmpty()) continue;
                ids.add(candidate);
                names.add(label);
            }
            if (names.isEmpty()) {
                new AlertDialog.Builder(this).setMessage("没有可选的" + category + "。").setPositiveButton("确定", null).show();
                return;
            }
            new AlertDialog.Builder(this).setTitle("选择" + category).setItems(names.toArray(new String[0]),
                    (dialog, which) -> assignment(type, ids.get(which), "指派给 " + names.get(which))).show();
        });
    }

    private void assignment(String type, String assignee, String label) {
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(label + "？")
                .setNegativeButton("返回", null)
                .setPositiveButton("确认", (view, which) -> saveAssignment(type, assignee, false));
        if (type != null && !type.equals("member")) {
            dialog.setMessage("工作区规则可能在指派后立即启动执行。")
                    .setNeutralButton("指派但暂不启动", (view, which) -> saveAssignment(type, assignee, true));
        }
        dialog.show();
    }

    private void saveAssignment(String type, String assignee, boolean suppress) {
        mutate(() -> {
            JSONObject changes = new JSONObject()
                    .put("assignee_type", type == null ? JSONObject.NULL : type)
                    .put("assignee_id", assignee == null ? JSONObject.NULL : assignee);
            if (suppress) changes.put("suppress_run", true);
            return api.send("PUT", path(), changes);
        }, this::show);
    }

    private void commentDialog(String parent) {
        if (mutating) return;
        EditText edit = new EditText(this);
        composing = edit;
        edit.setHint("输入评论");
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        edit.setMinLines(4);
        edit.setMaxLines(8);
        edit.setGravity(android.view.Gravity.TOP);
        edit.setText(draft);
        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable value) { queueLocalDraftSave(); }
        });
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(8), dp(22), 0);
        panel.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        String title = parent == null ? "按任务规则发表评论" : "按任务规则回复评论";
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title)
                .setView(panel).setNegativeButton("返回", null).setPositiveButton("发送", null).create();
        dialog.setOnDismissListener(ignored -> {
            draft = edit.getText().toString();
            composing = null;
            flushLocalDraft();
        });
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String message = edit.getText().toString().trim();
            if (message.isEmpty()) {
                edit.setError("请输入评论");
                return;
            }
            if (mutating) return;
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            dialog.setCancelable(false);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
            submitComment(parent, "", "", "", message, comment -> {
                dialog.setOnDismissListener(null);
                dialog.dismiss();
                composing = null;
                draft = "";
            }, failure -> {
                dialog.setCancelable(true);
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
                error(failure);
            });
        }));
        dialog.show();
    }

    private void sendTaskComment() {
        if (mutating || taskInput == null) return;
        String parent = quotedCommentId;
        if (parent != null && !replySources.containsKey(parent)) return;
        String message = taskInput.getText().toString().trim();
        if (message.isEmpty()) {
            taskInput.setError(recipient().isEmpty() ? "请输入评论" : "请输入追问内容");
            return;
        }
        String agent = recipient();
        String steer = displayedSteerRun;
        sendingTaskComment = true;
        receipt = "";
        updateTaskComposer();
        submitComment(parent, agent, recipientName(agent), steer, message, comment -> {
            sendingTaskComment = false;
            quotedCommentId = null;
            taskDraft = "";
            taskInput.setText("");
            InputMethodManager keyboard = getSystemService(InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(taskInput.getWindowToken(), 0);
            taskInput.clearFocus();
            updateTaskComposer();
        }, failure -> {
            sendingTaskComment = false;
            int status = failure instanceof Api.HttpError ? ((Api.HttpError) failure).status : 0;
            receipt = failure instanceof LocalDraftUnavailable ? failure.getMessage()
                    : status == 429 ? "请求过多，稍后重试"
                    : status == 0 || status >= 500 || status == 408 || status == 409
                    ? "发送结果待确认，可重试" : "发送失败";
            updateTaskComposer();
            if (status != 0 && status < 500 && status != 408 && status != 409 && status != 429) error(failure);
        });
    }

    private void submitComment(String parent, String agent, String agentName, String steer, String message,
                               Consumer<JSONObject> success, Consumer<Throwable> failure) {
        String scope = commentScope(parent, agent, message);
        CommentAttempt request = commentAttempts.computeIfAbsent(scope, ignored -> {
            String cleanName = agentName.replaceAll("[\\[\\]\\r\\n]", " ").trim();
            String prefix = agent.isEmpty() ? "" : "[@" + cleanName + "](mention://agent/" + agent + ")\n\n";
            return new CommentAttempt(UUID.randomUUID(), prefix, steer);
        });
        int navigationAtSend = messageNavigation;
        mutating = true;
        queueLocalDraftSave();
        if (!flushLocalDraft(true)) {
            mutating = false;
            failure.accept(new LocalDraftUnavailable());
            return;
        }
        run(() -> {
            Api requestApi = api;
            if (!localDrafts.scopeToken().isEmpty()) {
                String token = AuthStore.load(this);
                if (token.isEmpty() || !localDrafts.isCurrent()) throw new LocalDraftUnavailable();
                requestApi = api.usingToken(token);
            }
            JSONObject data = new JSONObject().put("content", request.prefix + message).put("type", "comment");
            if (parent != null && !parent.isEmpty()) data.put("parent_id", parent);
            if (!request.steer.isEmpty()) data.put("steer_task_ids", new JSONArray().put(request.steer));
            JSONObject response = Api.object(requestApi.postWithIdempotency(path() + "/comments", data, request.id));
            if (Api.first(response, "id").isEmpty()) throw new java.io.IOException("评论发布结果待确认。");
            return response;
        }, comment -> {
            mutating = false;
            commentAttempts.remove(scope);
            String confirmation = agent.isEmpty() ? "已发送" : followUpReceipt(comment, agent);
            sentReceipts.put(Api.first(comment, "id"), confirmation);
            if (sentReceipts.size() > SAVED_RECEIPTS) {
                sentReceipts.remove(sentReceipts.keySet().iterator().next());
            }
            success.accept(comment);
            queueLocalDraftSave();
            flushLocalDraft();
            showPublishedComment(comment, messageNavigation == navigationAtSend && messageSearch == null);
            if (contextVisible()) contextRows.announceForAccessibility(confirmation);
        }, error -> {
            mutating = false;
            failure.accept(error);
            queueLocalDraftSave();
            flushLocalDraft();
        });
    }

    private static String commentScope(String parent, String agent, String message) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(message.getBytes(StandardCharsets.UTF_8));
            return (parent == null ? "" : parent) + "/" + agent + "/" + Base64.encodeToString(digest, Base64.NO_WRAP);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static final class CommentAttempt {
        final UUID id;
        final String prefix;
        final String steer;

        CommentAttempt(UUID id, String prefix, String steer) {
            this.id = id;
            this.prefix = prefix;
            this.steer = steer;
        }

        Bundle save() {
            Bundle state = new Bundle();
            state.putString("id", id.toString());
            state.putString("prefix", prefix);
            state.putString("steer", steer);
            return state;
        }
    }

    private static final class LocalDraftUnavailable extends IllegalStateException {
        LocalDraftUnavailable() {
            super("本次发送未提交，草稿仍可编辑");
        }
    }

    private void showPublishedComment(JSONObject comment, boolean jumpToPublished) {
        setResult(RESULT_OK);
        String publishedId = Api.first(comment, "id");
        jumpOnRefresh = jumpToPublished;
        if (!publishedId.isEmpty()) {
            try {
                submittedComments.put(publishedId, IssueContext.toTimelineComment(comment, "我"));
                renderContext();
                jumpOnRefresh = false;
                if (jumpToPublished) jumpLatest();
            } catch (org.json.JSONException malformedComment) {
                // The authoritative timeline will be loaded below.
            }
        }
        refreshContext();
    }

    private String followUpReceipt(JSONObject comment, String agent) {
        JSONArray outcomes = comment.optJSONArray("trigger_outcomes");
        for (int i = 0; outcomes != null && i < outcomes.length(); i++) {
            JSONObject item = outcomes.optJSONObject(i);
            if (!agent.equals(Api.first(item, "target_id"))) continue;
            switch (Api.first(item, "status")) {
                case "queued":
                    return "已发送 · 已排队";
                case "coalesced":
                case "deferred":
                    return "已发送 · 等待调度";
                case "steered":
                    return "已发送 · 已追加到当前执行";
                case "blocked":
                    return "已发送 · 执行受阻";
                default:
                    break;
            }
        }
        return "已发送 · 执行状态待确认";
    }

    private void attachments() {
        if (mutating) return;
        contextSubpage("attachments", "任务附件");
        button("刷新附件", this::attachments);
        button("选取文件上传", () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_FILE));
        run(() -> Api.array(api.get(path() + "/attachments"), "attachments"), items -> {
            if (items.length() == 0) text("暂无附件。");
            MessageImages.Content media = messageImages().parse("", items);
            messageImages().append(body, media, this::saveAttachment);
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                String attachment = Api.first(item, "id");
                String name = Api.first(item, "filename");
                if (attachment.isEmpty() || name.isEmpty() || media.hasPreview(item)) continue;
                row(name, "保存到手机", () -> saveAttachment(attachment, name));
            }
        });
    }

    private void saveAttachment(String id, String title) {
        downloadId = id;
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
                .putExtra(Intent.EXTRA_TITLE, title.replace('/', '_').replace('\\', '_')), SAVE_FILE);
    }

    private String filename(Uri file) {
        try (Cursor cursor = getContentResolver().query(file, new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && cursor.getString(0) != null) return cursor.getString(0);
        }
        return "附件";
    }

    private void relations() {
        if (mutating) return;
        contextSubpage("relations", "子任务和关联 PR");
        button("刷新", this::relations);
        run(() -> Api.array(api.get(path() + "/children"), "issues", "children"), children -> {
            heading("子任务");
            if (children.length() == 0) text("暂无子任务。");
            for (int i = 0; i < children.length(); i++) {
                JSONObject child = children.optJSONObject(i);
                String childId = Api.first(child, "id");
                if (childId.isEmpty()) continue;
                row(Api.first(child, "title"), Api.first(child, "identifier"), () ->
                        startActivity(workspaceScreen(IssueDetailActivity.class).putExtra("issue_id", childId)));
            }
        });
        run(() -> Api.array(api.get(path() + "/pull-requests"), "pull_requests"), pulls -> {
            heading("关联 PR");
            if (pulls.length() == 0) text("暂无关联 PR。");
            for (int i = 0; i < pulls.length(); i++) {
                JSONObject pull = pulls.optJSONObject(i);
                String title = Api.first(pull, "title", "url");
                if (!title.isEmpty()) row(title, Api.first(pull, "state", "status"), null);
            }
        });
    }

    private void runs() {
        if (mutating) return;
        contextSubpage("runs", "执行记录");
        button("刷新执行记录", this::runs);
        button("重新运行任务", () -> new AlertDialog.Builder(this).setTitle("重新运行任务？")
                .setMessage("当前工作区会用任务指派的智能体发起新的执行。")
                .setNegativeButton("返回", null)
                .setPositiveButton("重新运行", (dialog, which) ->
                        mutate(() -> api.send("POST", path() + "/rerun", new JSONObject()), this::runs)).show());
        run(() -> Api.array(api.get(path() + "/task-runs"), "tasks", "runs"), items -> {
            if (items.length() == 0) text("暂无执行记录。");
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (!IssueContext.canShowRun(item)) continue;
                String task = Api.first(item, "id", "task_id");
                String status = Api.first(item, "status");
                if (task.isEmpty()) continue;
                row(IssueContext.runState(status), IssueText.date(IssueContext.runTime(item)),
                        () -> openRun(task));
            }
        });
    }

    private void contextSubpage(String name, String title) {
        boolean entering = !name.equals(screen);
        rememberViewport();
        saveTaskInput();
        screen = name;
        contextRows = null;
        contextCards.clear();
        contextHandler.removeCallbacks(refreshTick);
        page(title);
        if (entering) animatePageChange();
    }

    private void mutate(java.util.concurrent.Callable<Object> task, Runnable updated) {
        if (mutating) return;
        mutating = true;
        run(task, value -> {
            mutating = false;
            setResult(RESULT_OK);
            updated.run();
        }, failure -> {
            mutating = false;
            error(failure);
        });
    }

    @Override
    public void onBackPressed() {
        if (mutating) return;
        if (!screen.equals("issue")) {
            show(true);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK) return;
        if (request == EDIT) {
            setResult(RESULT_OK);
            if (screen.equals("runs")) runs();
            else show();
        } else if (data != null && data.getData() != null) {
            Uri file = data.getData();
            if (request == PICK_FILE) {
                mutate(() -> api.upload(file, filename(file), "issue_id", id), this::attachments);
            } else if (request == SAVE_FILE && downloadId != null) {
                String attachment = downloadId;
                downloadId = null;
                run(() -> {
                    api.download(attachment, file);
                    return "附件已保存。";
                }, message -> android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show());
            }
        }
    }
}
