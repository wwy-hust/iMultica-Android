package com.wangwenye.imultica.mobile;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class IssueMarkdown {
    private static final Pattern FENCE = Pattern.compile("^ {0,3}([\u0060]{3,}|~{3,})(.*)$");
    private static final Pattern HEADING = Pattern.compile("^ {0,3}(#{1,6})[ \t]+(.*)$");
    private static final Pattern HEADING_END = Pattern.compile("(?<![ \t])[ \t]++#++[ \t]*$");
    private static final Pattern BULLET = Pattern.compile("^([ \t]*)[-+*][ \t]+(\\S.*)$");
    private static final Pattern INLINE = Pattern.compile(
            "(?<![\\\\\u0060])(?<tick>\u0060++)(?<code>[^\u0060\\r\\n]++)\\k<tick>(?!\u0060)"
                    + "|(?<![\\\\*])\\*\\*(?<bold>[^*\\r\\n]++)\\*\\*(?!\\*)"
                    + "|(?<![\\\\_])__(?<under>[^_\\r\\n]++)__(?!_)"
                    + "|\\[(?<mention>[^\\[\\]\\r\\n]++)\\]\\(mention://(?:member|agent|squad|issue|all)/(?:[0-9a-fA-F-]++|all)\\)"
                    + "|(?<![!\\\\])\\[(?<label>[^\\[\\]\\r\\n]++)\\]\\((?<target>https?://[^\\s()<>]++)\\)"
                    + "|(?<url>https?://[^\\s<>\"\\[\\]()]++)");

    private IssueMarkdown() {}

    static CharSequence render(String markdown, int codeBackground) {
        if (markdown == null || markdown.isEmpty()) return "";
        SpannableStringBuilder result = new SpannableStringBuilder();
        String fence = "";
        int codeStart = -1;
        boolean needsNewline = false;
        for (String line : markdown.split("\\r\\n|\\r|\\n", -1)) {
            Matcher marker = FENCE.matcher(line);
            if (marker.matches()) {
                String run = marker.group(1);
                String info = marker.group(2);
                if (fence.isEmpty() && (run.charAt(0) == '~' || info.indexOf('\u0060') < 0)) {
                    fence = run;
                    codeStart = -1;
                    continue;
                }
                if (!fence.isEmpty() && run.charAt(0) == fence.charAt(0)
                        && run.length() >= fence.length() && info.trim().isEmpty()) {
                    if (codeStart >= 0) styleCode(result, codeStart, codeBackground);
                    fence = "";
                    codeStart = -1;
                    continue;
                }
            }
            if (needsNewline) result.append('\n');
            needsNewline = true;
            if (!fence.isEmpty()) {
                if (codeStart < 0) codeStart = result.length();
                result.append(line);
                continue;
            }
            appendLine(result, line, codeBackground);
        }
        if (codeStart >= 0) styleCode(result, codeStart, codeBackground);
        return result;
    }

    private static void appendLine(SpannableStringBuilder result, String line, int codeBackground) {
        Matcher heading = HEADING.matcher(line);
        if (heading.matches()) {
            int start = result.length();
            String text = HEADING_END.matcher(heading.group(2)).replaceFirst("");
            appendInline(result, text, codeBackground);
            apply(result, new StyleSpan(Typeface.BOLD), start);
            apply(result, new RelativeSizeSpan(1.44f - 0.06f * heading.group(1).length()), start);
            return;
        }
        Matcher bullet = BULLET.matcher(line);
        if (bullet.matches()) {
            result.append(bullet.group(1)).append("• ");
            appendInline(result, bullet.group(2), codeBackground);
            return;
        }
        appendInline(result, line, codeBackground);
    }

    private static void appendInline(SpannableStringBuilder result, String line, int codeBackground) {
        Matcher inline = INLINE.matcher(line);
        int cursor = 0;
        while (inline.find()) {
            result.append(line, cursor, inline.start());
            int start = result.length();
            String code = inline.group("code");
            String bold = inline.group("bold");
            String under = inline.group("under");
            String link = inline.group("label");
            String mention = inline.group("mention");
            if (code != null) {
                result.append(code);
                styleCode(result, start, codeBackground);
            } else if (bold != null || under != null) {
                String content = bold == null ? under : bold;
                if (Character.isWhitespace(content.charAt(0))
                        || Character.isWhitespace(content.charAt(content.length() - 1))) {
                    result.append(inline.group());
                } else {
                    result.append(content);
                    apply(result, new StyleSpan(Typeface.BOLD), start);
                }
            } else if (mention != null) {
                result.append(mention);
                apply(result, new StyleSpan(Typeface.BOLD), start);
            } else if (link != null) {
                String target = inline.group("target");
                result.append(link);
                if (!link.equals(target)) result.append(" (").append(target).append(")");
                apply(result, new UnderlineSpan(), start);
            } else {
                String url = inline.group("url");
                int end = url.length();
                while (end > 0 && ".,!:;?".indexOf(url.charAt(end - 1)) >= 0) end--;
                result.append(url, 0, end);
                apply(result, new UnderlineSpan(), start);
                result.append(url, end, url.length());
            }
            cursor = inline.end();
        }
        result.append(line, cursor, line.length());
    }

    private static void styleCode(SpannableStringBuilder result, int start, int background) {
        apply(result, new TypefaceSpan("monospace"), start);
        apply(result, new BackgroundColorSpan(background), start);
    }

    private static void apply(SpannableStringBuilder result, Object style, int start) {
        if (start < result.length()) {
            result.setSpan(style, start, result.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }
}
