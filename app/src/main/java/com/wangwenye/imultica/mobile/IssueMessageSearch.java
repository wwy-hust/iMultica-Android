package com.wangwenye.imultica.mobile;

import android.app.Dialog;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class IssueMessageSearch extends Dialog {
    private static final int PAGE_SIZE = 24;

    private final BaseActivity host;
    private final EditText input;
    private final ScrollView scroll;
    private final LinearLayout rows;
    private final TextView status;
    private final Button clear;
    private final BiConsumer<String, String> selectMessage;
    private final Runnable matchQuery = this::matchQuery;
    private List<Entry> indexed;
    private List<Match> matches = new ArrayList<>();
    private boolean historyLoaded;
    private boolean historyIncomplete;
    private int sourceVersion;
    private int indexedVersion;
    private int resultLimit;
    private String resultAnchor;
    private int anchorOffset;
    private int resultOffset;
    private final Map<String, View> resultRows = new LinkedHashMap<>();
    private int renderVersion;
    private String matchedQuery = "";

    IssueMessageSearch(BaseActivity host, String query, Bundle position,
            BiConsumer<String, String> selectMessage) {
        super(host, R.style.AppTheme);
        this.host = host;
        resultLimit = position == null ? PAGE_SIZE : position.getInt("limit", PAGE_SIZE);
        if (position != null) {
            resultAnchor = position.getString("anchor");
            anchorOffset = position.getInt("offset");
            resultOffset = position.getInt("scroll");
        }
        this.selectMessage = selectMessage;
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout page = new LinearLayout(host);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(host.getColor(R.color.page_background));
        page.setFocusableInTouchMode(true);

        LinearLayout header = new LinearLayout(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(host.dp(4), host.dp(4), host.dp(16), 0);
        header.setBackgroundColor(host.getColor(R.color.surface));
        Button back = host.quietButton("‹", this::dismiss);
        back.setPadding(0, 0, 0, 0);
        back.setTextSize(30);
        back.setContentDescription("关闭搜索");
        header.addView(back, new LinearLayout.LayoutParams(host.dp(48), host.dp(48)));
        TextView title = host.label("搜索任务对话", 18, R.color.ink);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(header);

        LinearLayout searchBar = new LinearLayout(host);
        searchBar.setGravity(Gravity.CENTER_VERTICAL);
        searchBar.setPadding(host.dp(16), host.dp(4), host.dp(8), host.dp(8));
        searchBar.setBackgroundColor(host.getColor(R.color.surface));
        input = new EditText(host);
        input.setTextSize(16);
        input.setMinHeight(host.dp(48));
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setHint("搜索关键词或作者");
        input.setPadding(host.dp(10), host.dp(6), host.dp(10), host.dp(6));
        input.setBackground(host.shape(R.color.page_background, R.color.line, 12));
        input.setText(query);
        input.setSelection(input.length());
        searchBar.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        clear = host.quietButton("×", () -> {
            input.setText("");
            input.requestFocus();
            InputMethodManager ime = host.getSystemService(InputMethodManager.class);
            if (ime != null) ime.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        });
        clear.setPadding(0, 0, 0, 0);
        clear.setTextSize(21);
        clear.setContentDescription("清空搜索");
        clear.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
        searchBar.addView(clear, new LinearLayout.LayoutParams(host.dp(48), host.dp(48)));
        page.addView(searchBar);

        status = host.label("", 13, R.color.muted);
        status.setPadding(host.dp(16), host.dp(8), host.dp(16), host.dp(6));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        page.addView(status);
        scroll = new ScrollView(host);
        rows = new LinearLayout(host);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(host.dp(16), 0, host.dp(16), host.dp(8));
        scroll.addView(rows);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(page);

        input.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            input.removeCallbacks(matchQuery);
            matchQuery();
            InputMethodManager ime = host.getSystemService(InputMethodManager.class);
            if (ime != null) ime.hideSoftInputFromWindow(input.getWindowToken(), 0);
            return true;
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable value) {
                clear.setVisibility(value.length() == 0 ? View.GONE : View.VISIBLE);
                resultLimit = PAGE_SIZE;
                resultAnchor = null;
                anchorOffset = 0;
                resultOffset = 0;
                scroll.scrollTo(0, 0);
                rows.removeAllViews();
                resultRows.clear();
                renderVersion++;
                input.removeCallbacks(matchQuery);
                input.postDelayed(matchQuery, 120);
            }
        });
        if (query.isEmpty()) input.requestFocus();
        else page.requestFocus();
    }

    @Override
    public void show() {
        Window window = getWindow();
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | (input.hasFocus() ? WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                        : WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN));
        super.show();
        window.setLayout(-1, -1);
    }

    @Override
    public void dismiss() {
        input.removeCallbacks(matchQuery);
        super.dismiss();
    }

    String query() {
        return input.getText().toString();
    }

    Bundle savePosition() {
        rememberPosition();
        Bundle position = new Bundle();
        position.putInt("limit", resultLimit);
        position.putString("anchor", resultAnchor);
        position.putInt("offset", anchorOffset);
        position.putInt("scroll", resultOffset);
        return position;
    }

    void update(List<Entry> entries, boolean loaded, boolean incomplete) {
        historyLoaded = loaded;
        historyIncomplete = incomplete;
        int version = ++sourceVersion;
        if (indexed == null) matchQuery();
        int codeBackground = host.getColor(R.color.page_background);
        host.run(() -> {
            List<Entry> result = new ArrayList<>(entries.size());
            for (Entry entry : entries) {
                String plain = IssueMarkdown.render(entry.text, codeBackground).toString();
                result.add(new Entry(entry.key, entry.author, entry.when, plain));
            }
            return result;
        }, result -> {
            if (!isShowing() || version != sourceVersion) return;
            rememberPosition();
            indexed = result;
            indexedVersion = version;
            matchQuery();
        }, failure -> {
            if (!isShowing() || version != sourceVersion) return;
            status.setText("暂时无法搜索任务消息");
        });
    }

    private void matchQuery() {
        matchedQuery = query().trim();
        matches = new ArrayList<>();
        if (!matchedQuery.isEmpty() && indexed != null) {
            Pattern pattern = pattern(matchedQuery);
            for (int i = indexed.size() - 1; i >= 0; i--) {
                Entry entry = indexed.get(i);
                int offset = find(pattern, entry.text);
                int authorOffset = find(pattern, entry.author);
                if (offset >= 0 || authorOffset >= 0) matches.add(new Match(entry, offset, authorOffset));
            }
        }
        renderResults();
    }

    private void renderResults() {
        renderVersion++;
        rows.removeAllViews();
        resultRows.clear();
        if (matchedQuery.isEmpty()) {
            status.setText("在当前任务已加载的消息中查找");
            return;
        }
        if (!historyLoaded) {
            status.setText(historyIncomplete ? "暂未载入消息，返回任务页重试" : "正在载入任务消息…");
            return;
        }
        if (indexed == null) {
            status.setText("正在准备搜索…");
            return;
        }
        String feedback = matches.isEmpty() ? "未找到匹配消息" : "共 " + matches.size() + " 条匹配消息";
        status.setText(historyIncomplete ? feedback + " · 部分消息暂时无法更新" : feedback);
        int displayed = Math.min(resultLimit, matches.size());
        for (int i = 0; i < displayed; i++) addResult(matches.get(i));
        if (displayed < matches.size()) {
            Button more = host.quietButton("显示更多结果", () -> {
                rememberPosition();
                resultLimit += PAGE_SIZE;
                renderResults();
            });
            rows.addView(more, new LinearLayout.LayoutParams(-1, -2));
        }
        restorePosition();
    }

    private void rememberPosition() {
        int y = scroll.getScrollY();
        for (Map.Entry<String, View> entry : resultRows.entrySet()) {
            View row = entry.getValue();
            if (row.getHeight() == 0 || y >= row.getBottom()) continue;
            resultAnchor = entry.getKey();
            anchorOffset = y - row.getTop();
            resultOffset = y;
            return;
        }
    }

    private void restorePosition() {
        int version = renderVersion;
        ViewTreeObserver observer = scroll.getViewTreeObserver();
        observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                (observer.isAlive() ? observer : scroll.getViewTreeObserver()).removeOnPreDrawListener(this);
                if (version != renderVersion) return true;
                View anchor = resultRows.get(resultAnchor);
                scroll.scrollTo(0, anchor == null ? resultOffset : anchor.getTop() + anchorOffset);
                return true;
            }
        });
    }

    private void addResult(Match match) {
        Entry entry = match.entry;
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(host.dp(12), host.dp(8), host.dp(12), host.dp(9));
        row.setMinimumHeight(host.dp(48));
        row.setFocusable(true);
        if (Build.VERSION.SDK_INT >= 28) row.setScreenReaderFocusable(true);
        row.setBackground(host.shape(R.color.surface, R.color.line, 12));
        TypedValue ripple = new TypedValue();
        host.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        row.setForeground(host.getDrawable(ripple.resourceId));

        TextView author = host.label("", 14, R.color.ink);
        author.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        author.setText(highlight(host, entry.author, match.authorOffset, matchedQuery.length()));
        row.addView(author);
        if (!entry.when.isEmpty()) row.addView(host.label(entry.when, 12, R.color.muted));
        if (!entry.text.isEmpty()) {
            TextView text = host.label("", 14, R.color.ink);
            text.setPadding(0, host.dp(4), 0, 0);
            text.setMaxLines(3);
            text.setEllipsize(TextUtils.TruncateAt.END);
            text.setText(excerpt(entry.text, match.offset));
            row.addView(text);
        }

        String term = matchedQuery;
        row.setOnClickListener(view -> {
            if (!query().trim().equals(term)) return;
            if (indexedVersion != sourceVersion) {
                status.setText("消息正在更新，请稍候");
                return;
            }
            dismiss();
            selectMessage.accept(entry.key, term);
        });
        LinearLayout.LayoutParams margin = new LinearLayout.LayoutParams(-1, -2);
        margin.bottomMargin = host.dp(6);
        rows.addView(row, margin);
        resultRows.put(entry.key, row);
    }

    private CharSequence excerpt(String full, int match) {
        int start = Math.max(0, match - 16);
        if (start > 0 && Character.isLowSurrogate(full.charAt(start))) start--;
        int end = Math.min(full.length(), start + 100);
        if (end < full.length() && Character.isLowSurrogate(full.charAt(end))) end--;
        String prefix = start == 0 ? "" : "…";
        String excerpt = prefix + full.substring(start, end)
                .replace('\n', ' ').replace('\r', ' ').replace('\t', ' ') + (end == full.length() ? "" : "…");
        return highlight(host, excerpt, match < 0 ? -1 : match - start + prefix.length(),
                Math.min(matchedQuery.length(), end - match));
    }

    static Pattern pattern(String term) {
        return Pattern.compile(Pattern.quote(term), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    static int find(Pattern pattern, CharSequence value) {
        Matcher matcher = pattern.matcher(value);
        return matcher.find() ? matcher.start() : -1;
    }

    static CharSequence highlight(BaseActivity host, CharSequence text, int start, int length) {
        if (start < 0 || length == 0) return text;
        SpannableString result = new SpannableString(text);
        int end = start + length;
        result.setSpan(new BackgroundColorSpan(host.getColor(R.color.accent)), start, end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        result.setSpan(new ForegroundColorSpan(host.getColor(R.color.on_accent)), start, end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return result;
    }

    static final class Entry {
        final String key;
        final String author;
        final String when;
        final String text;

        Entry(String key, String author, String when, String text) {
            this.key = key;
            this.author = author;
            this.when = when;
            this.text = text;
        }
    }

    private static final class Match {
        final Entry entry;
        final int offset;
        final int authorOffset;

        Match(Entry entry, int offset, int authorOffset) {
            this.entry = entry;
            this.offset = offset;
            this.authorOffset = authorOffset;
        }
    }
}
