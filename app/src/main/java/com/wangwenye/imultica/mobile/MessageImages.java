package com.wangwenye.imultica.mobile;

import android.graphics.Bitmap;
import android.util.LruCache;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class MessageImages {
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");
    private static final Pattern ATTACHMENT_PATH = Pattern.compile(
            "/api/attachments/([A-Za-z0-9_-]{1,128})/(?:download|thumbnail|original)/?");
    private static final Pattern UPLOAD_PATH = Pattern.compile(
            "/uploads/workspaces/[A-Za-z0-9_-]+/([A-Za-z0-9_-]{1,128})(?:\\.[A-Za-z0-9]+)?");
    private static final Pattern IMAGE_NAME = Pattern.compile(
            ".+\\.(?:png|jpe?g|webp|gif|bmp|heic|heif|avif|ico|svg)$", Pattern.CASE_INSENSITIVE);
    private static final String API_HOST = URI.create(Api.ORIGIN).getHost();
    private static final ExecutorService IMAGE_READS = Executors.newFixedThreadPool(2);

    private final BaseActivity activity;
    private final Api api;
    private final Map<String, List<PreviewRequest>> inflight = new LinkedHashMap<>();
    private final LruCache<String, Bitmap> thumbnails = new LruCache<String, Bitmap>(6 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap image) {
            return image.getAllocationByteCount();
        }
    };

    MessageImages(BaseActivity activity, Api api) {
        this.activity = activity;
        this.api = api;
    }

    Content parse(String markdown, JSONArray attachments) {
        Map<String, Picture> pictures = new LinkedHashMap<>();
        CharSequence text = IssueMarkdown.render(markdown, activity.getColor(R.color.page_background),
                (label, source, fileCard) -> {
                    String referenced = managedId(source);
                    JSONObject attachment = matchingAttachment(attachments, referenced, source);
                    String id = attachment == null ? referenced : attachmentId(attachment);
                    if (id.isEmpty() || (fileCard && !isImage(attachment) && !isImageName(label))) return false;
                    pictures.putIfAbsent(id, new Picture(id, label.trim(), attachment));
                    return true;
                });
        if (!pictures.isEmpty()) text = trimBlankLines(text);
        for (int i = 0; attachments != null && i < attachments.length(); i++) {
            JSONObject attachment = attachments.optJSONObject(i);
            String id = attachmentId(attachment);
            if (id.isEmpty() || !isImage(attachment)) continue;
            pictures.putIfAbsent(id, new Picture(id, "", attachment));
        }
        return new Content(text, pictures);
    }

    private static CharSequence trimBlankLines(CharSequence text) {
        int start = 0;
        int end = text.length();
        for (int i = 0; i < end && Character.isWhitespace(text.charAt(i)); i++) {
            if (text.charAt(i) == '\n') start = i + 1;
        }
        for (int i = end - 1; i >= start && Character.isWhitespace(text.charAt(i)); i--) {
            if (text.charAt(i) == '\n') end = i;
        }
        return text.subSequence(start, end);
    }

    void append(LinearLayout parent, Content content, BiConsumer<String, String> save) {
        for (Picture picture : content.pictures.values()) {
            MessageImageView.add(activity, parent, picture.name,
                    (size, inline, loaded, unavailable) ->
                            load(picture.id, size, inline && picture.hasThumbnail, loaded, unavailable),
                    () -> save.accept(picture.id, picture.filename));
        }
    }

    private void load(String id, int size, boolean thumbnail, Consumer<Bitmap> loaded, Runnable unavailable) {
        String scope = AuthStore.captureDraftScope(activity);
        if (scope == null) {
            unavailable.run();
            return;
        }
        String key = scope + '\n' + id + '\n' + size + '\n' + thumbnail;
        Bitmap cached = thumbnails.get(key);
        if (cached != null) {
            loaded.accept(cached);
            return;
        }
        List<PreviewRequest> waiting = inflight.get(key);
        PreviewRequest request = new PreviewRequest(loaded, unavailable);
        if (waiting != null) {
            waiting.add(request);
            return;
        }
        List<PreviewRequest> requests = new ArrayList<>();
        requests.add(request);
        inflight.put(key, requests);
        IMAGE_READS.execute(() -> {
            Bitmap image = null;
            try {
                if (AuthStore.isDraftScopeCurrent(activity, scope)) image = api.attachmentImage(id, size, thumbnail);
            } catch (Exception unavailableImage) {
                // The original can still be saved through the attachment action.
            }
            Bitmap result = image;
            activity.runOnUiThread(() -> {
                inflight.remove(key);
                if (activity.isFinishing() || activity.isDestroyed()
                        || !AuthStore.isDraftScopeCurrent(activity, scope)) return;
                if (result != null) thumbnails.put(key, result);
                for (PreviewRequest pending : requests) {
                    if (result == null) pending.unavailable.run();
                    else pending.loaded.accept(result);
                }
            });
        });
    }

    private static JSONObject matchingAttachment(JSONArray attachments, String id, String source) {
        for (int i = 0; attachments != null && i < attachments.length(); i++) {
            JSONObject attachment = attachments.optJSONObject(i);
            String attachmentId = attachmentId(attachment);
            if (attachmentId.isEmpty()) continue;
            if (!id.isEmpty()) {
                if (attachmentId.equals(id)) return attachment;
                continue;
            }
            if (matchesUrl(source, Api.first(attachment, "markdown_url"))
                    || matchesUrl(source, Api.first(attachment, "download_url"))
                    || matchesUrl(source, Api.first(attachment, "url"))
                    || matchesUrl(source, Api.first(attachment, "thumbnail_url"))) return attachment;
        }
        return null;
    }

    private static boolean matchesUrl(String source, String alias) {
        if (alias.isEmpty()) return false;
        if (source.equals(alias)) return true;
        int query = alias.indexOf('?');
        int sourceQuery = source.indexOf('?');
        if (sourceQuery < 0 && query < 0) return false;
        String base = query < 0 ? alias : alias.substring(0, query);
        String relative = sourceQuery < 0 ? source : source.substring(0, sourceQuery);
        return !base.isEmpty() && base.equals(relative);
    }

    private static String attachmentId(JSONObject attachment) {
        String id = Api.first(attachment, "id");
        return ID.matcher(id).matches() ? id : "";
    }

    private static String managedId(String source) {
        URI uri;
        try {
            uri = URI.create(source);
        } catch (IllegalArgumentException malformed) {
            return "";
        }
        String path = uri.getRawPath();
        if (path == null || uri.getRawUserInfo() != null || uri.getPort() != -1) return "";
        if ("mc".equalsIgnoreCase(uri.getScheme()) && "file".equalsIgnoreCase(uri.getHost())) {
            String id = path.startsWith("/") ? path.substring(1) : "";
            return ID.matcher(id).matches() ? id : "";
        }
        if (uri.isAbsolute()) {
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme())
                    || !(API_HOST.equalsIgnoreCase(host) || "multica.woa.com".equalsIgnoreCase(host))) return "";
        } else if (uri.getRawAuthority() != null) return "";
        Matcher attachment = ATTACHMENT_PATH.matcher(path);
        if (attachment.matches()) return attachment.group(1);
        Matcher upload = UPLOAD_PATH.matcher(path);
        return upload.matches() ? upload.group(1) : "";
    }

    private static boolean isImage(JSONObject file) {
        String type = Api.first(file, "content_type", "mime_type", "mimeType").toLowerCase(Locale.ROOT);
        if (type.startsWith("image/")) return true;
        return (type.isEmpty() || type.startsWith("application/octet-stream"))
                && isImageName(Api.first(file, "filename", "name"));
    }

    private static boolean isImageName(String name) {
        return IMAGE_NAME.matcher(name).matches();
    }

    static final class Content {
        final CharSequence text;
        private final Map<String, Picture> pictures;

        Content(CharSequence text, Map<String, Picture> pictures) {
            this.text = text;
            this.pictures = pictures;
        }

        boolean hasPreview(JSONObject file) {
            return pictures.containsKey(attachmentId(file));
        }
    }

    private static final class Picture {
        final String id;
        final String name;
        final String filename;
        final boolean hasThumbnail;

        Picture(String id, String label, JSONObject attachment) {
            this.id = id;
            String storedFilename = Api.first(attachment, "filename", "name");
            name = label.isEmpty() ? (storedFilename.isEmpty() ? "图片" : storedFilename) : label;
            filename = storedFilename.isEmpty() ? name : storedFilename;
            hasThumbnail = !Api.first(attachment, "thumbnail_url").isEmpty();
        }
    }

    private static final class PreviewRequest {
        final Consumer<Bitmap> loaded;
        final Runnable unavailable;

        PreviewRequest(Consumer<Bitmap> loaded, Runnable unavailable) {
            this.loaded = loaded;
            this.unavailable = unavailable;
        }
    }
}
