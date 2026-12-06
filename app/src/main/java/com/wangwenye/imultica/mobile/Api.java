package com.wangwenye.imultica.mobile;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

final class Api {
    static final String ORIGIN = "https://api.multica.woa.com";
    private static final int MAX_JSON_BYTES = 24 * 1024 * 1024;
    private static final int MAX_IMAGE_BYTES = 16 * 1024 * 1024;
    private final Context context;
    private final String workspace;
    private final String tokenOverride;

    Api(Context context, String workspace) {
        this(context, workspace, null);
    }

    private Api(Context context, String workspace, String tokenOverride) {
        this.context = context.getApplicationContext();
        this.workspace = workspace;
        this.tokenOverride = tokenOverride;
    }

    Api usingToken(String token) {
        return new Api(context, workspace, token);
    }

    Object get(String path, String... pairs) throws Exception {
        return send("GET", path, null, pairs);
    }

    Object send(String method, String path, JSONObject body, String... pairs) throws Exception {
        return request(method, path, body, null, pairs);
    }

    Object postWithIdempotency(String path, JSONObject body, UUID key) throws Exception {
        return request("POST", path, body, key.toString());
    }

    private Object request(String method, String path, JSONObject body, String idempotency, String... pairs)
            throws Exception {
        HttpURLConnection connection = open(method, path, pairs);
        try {
            if (idempotency != null) connection.setRequestProperty("Idempotency-Key", idempotency);
            if (body != null) {
                writeBody(connection, "application/json; charset=utf-8",
                        body.toString().getBytes(StandardCharsets.UTF_8));
            }
            return jsonResponse(connection);
        } finally {
            connection.disconnect();
        }
    }

    JSONObject upload(Uri file, String filename, String formField, String fieldValue) throws Exception {
        String boundary = "imultica-" + UUID.randomUUID();
        HttpURLConnection connection = open("POST", "/api/upload-file");
        connection.setReadTimeout(60_000);
        connection.setDoOutput(true);
        connection.setChunkedStreamingMode(16_384);
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        try (InputStream input = context.getContentResolver().openInputStream(file)) {
            if (input == null) throw new IOException("无法读取所选文件。");
            try (OutputStream output = connection.getOutputStream()) {
                String name = URLEncoder.encode(filename, "UTF-8").replace("+", "%20");
                if (formField != null && fieldValue != null) {
                    if (!formField.matches("[a-z_]+") || !fieldValue.matches("[a-zA-Z0-9-]+")) {
                        throw new IllegalArgumentException("无效的附件关联标识");
                    }
                    utf8(output, "--" + boundary + "\r\nContent-Disposition: form-data; name=\""
                            + formField + "\"\r\n\r\n" + fieldValue + "\r\n");
                }
                utf8(output, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; "
                        + "filename=\"attachment\"; filename*=UTF-8''" + name
                        + "\r\nContent-Type: application/octet-stream\r\n\r\n");
                copy(input, output);
                utf8(output, "\r\n--" + boundary + "--\r\n");
            }
            JSONObject result = object(jsonResponse(connection));
            if (first(result, "id").isEmpty()) throw new IOException("内网未返回附件标识。");
            return result;
        } finally {
            connection.disconnect();
        }
    }

    void download(String attachmentId, Uri destination) throws Exception {
        HttpURLConnection connection = attachmentResponse(attachmentId, 60_000);
        try (InputStream input = connection.getInputStream();
             OutputStream output = context.getContentResolver().openOutputStream(destination, "wt")) {
            if (output == null) throw new IOException("无法写入所选的位置。");
            copy(input, output);
        } finally {
            connection.disconnect();
        }
    }

    Bitmap attachmentImage(String attachmentId, int maxEdgePx, boolean thumbnail) throws Exception {
        if (thumbnail) {
            try {
                String path = "/api/attachments/" + segment(attachmentId) + "/thumbnail";
                HttpURLConnection connection = open("GET", path);
                connection.setReadTimeout(12_000);
                return decodeAttachmentImage(readImageBytes(connection, MAX_IMAGE_BYTES), maxEdgePx);
            } catch (IOException unavailableThumbnail) {
                // Older records and unsupported thumbnails can still use the original.
            }
        }
        byte[] bytes = attachmentImageBytes(attachmentId, MAX_IMAGE_BYTES);
        return decodeAttachmentImage(bytes, maxEdgePx);
    }

    private Bitmap decodeAttachmentImage(byte[] bytes, int maxEdgePx) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (options.outWidth < 1 || options.outHeight < 1) throw new IOException("此图片格式暂不可预览。");
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        int longestSide = Math.max(options.outWidth, options.outHeight);
        int edgeLimit = Math.max(1, maxEdgePx);
        while ((longestSide + (long) options.inSampleSize - 1) / options.inSampleSize > edgeLimit) {
            options.inSampleSize *= 2;
        }
        Bitmap image = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (image == null) throw new IOException("无法读取图片。");
        return image;
    }

    private byte[] attachmentImageBytes(String attachmentId, int maxBytes) throws Exception {
        return readImageBytes(attachmentResponse(attachmentId, 20_000), maxBytes);
    }

    private byte[] readImageBytes(HttpURLConnection connection, int maxBytes) throws IOException {
        try {
            long length = connection.getContentLengthLong();
            if (length > maxBytes) throw new IOException("图片过大，请保存原图后查看。");
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream(
                         length > 0 ? (int) length : 16_384)) {
                byte[] buffer = new byte[16_384];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (count > maxBytes - output.size()) throw new IOException("图片过大，请保存原图后查看。");
                    output.write(buffer, 0, count);
                }
                return output.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }

    private HttpURLConnection attachmentResponse(String attachmentId, int readTimeout) throws Exception {
        if (attachmentId.isEmpty()) throw new IllegalArgumentException("缺少附件标识");
        HttpURLConnection connection = open("GET", "/api/attachments/" + segment(attachmentId) + "/download");
        try {
            for (int redirects = 0; redirects <= 4; redirects++) {
                connection.setReadTimeout(readTimeout);
                connection.setRequestProperty("Accept", "*/*");
                int status = connection.getResponseCode();
                if (status >= 200 && status < 300) return connection;
                if (status != 301 && status != 302 && status != 303 && status != 307 && status != 308) {
                    throw responseError(connection, status);
                }
                String location = connection.getHeaderField("Location");
                if (location == null) break;
                URL target = new URL(connection.getURL(), location);
                if (!"https".equals(target.getProtocol()) || target.getUserInfo() != null) {
                    throw new IOException("服务返回了无效的附件下载地址。");
                }
                connection.disconnect();
                // Redirects carry a server-issued download URL. Never forward the account token.
                connection = (HttpURLConnection) target.openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setUseCaches(false);
                connection.setConnectTimeout(12_000);
            }
            throw new IOException("附件下载地址已失效，请重试。");
        } catch (Exception failure) {
            connection.disconnect();
            throw failure;
        }
    }

    private static void utf8(OutputStream output, String value) throws IOException {
        output.write(value.getBytes(StandardCharsets.UTF_8));
    }

    private static void copy(InputStream input, OutputStream output) throws IOException {
        byte[] buffer = new byte[16_384];
        int count;
        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
    }

    private HttpURLConnection open(String method, String path, String... pairs) throws Exception {
        if (!path.startsWith("/api/") || path.contains("#") || pairs.length % 2 != 0) {
            throw new IllegalArgumentException("无效的 API 路径");
        }
        Uri.Builder uri = Uri.parse(ORIGIN + path).buildUpon();
        for (int i = 0; i < pairs.length; i += 2) {
            if (pairs[i + 1] != null) uri.appendQueryParameter(pairs[i], pairs[i + 1]);
        }
        HttpURLConnection connection = (HttpURLConnection) new URL(uri.toString()).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(12_000);
        connection.setReadTimeout(25_000);
        connection.setRequestMethod(method);
        connection.setRequestProperty("Accept", "application/json");
        String token = tokenOverride == null ? AuthStore.load(context) : tokenOverride;
        if (!token.isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + token);
        if (workspace != null && !workspace.isEmpty()) {
            connection.setRequestProperty("X-Workspace-ID", workspace);
        }
        return connection;
    }

    private static void writeBody(HttpURLConnection connection, String type, byte[] bytes) throws IOException {
        connection.setRequestProperty("Content-Type", type);
        connection.setDoOutput(true);
        connection.setFixedLengthStreamingMode(bytes.length);
        try (OutputStream output = connection.getOutputStream()) {
            output.write(bytes);
        }
    }

    private static Object jsonResponse(HttpURLConnection connection) throws Exception {
        int status = connection.getResponseCode();
        if (status < 200 || status >= 300) throw responseError(connection, status);
        String response = readString(connection.getInputStream(), MAX_JSON_BYTES);
        if (response.trim().isEmpty()) return JSONObject.NULL;
        return new JSONTokener(response).nextValue();
    }

    private static HttpError responseError(HttpURLConnection connection, int status) {
        String detail = "";
        try {
            String response = readString(connection.getErrorStream(), 16 * 1024);
            String type = connection.getContentType();
            if (type != null && type.contains("json")) {
                JSONObject obj = new JSONObject(response);
                detail = first(obj, "message", "error");
            }
        } catch (Exception ignored) {
            // Keep the status when the service has no usable JSON error body.
        }
        return new HttpError(status, detail);
    }

    private static String readString(InputStream stream, int maxBytes) throws IOException {
        if (stream == null) return "";
        try (InputStream input = stream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8_192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (output.size() + count > maxBytes) throw new IOException("返回内容过大");
                output.write(buffer, 0, count);
            }
            return output.toString("UTF-8");
        }
    }

    static JSONObject object(Object value) {
        return value instanceof JSONObject ? (JSONObject) value : new JSONObject();
    }

    static JSONArray array(Object value, String... possibleKeys) {
        if (value instanceof JSONArray) return (JSONArray) value;
        if (value instanceof JSONObject) {
            for (String key : possibleKeys) {
                JSONArray result = ((JSONObject) value).optJSONArray(key);
                if (result != null) return result;
            }
        }
        return new JSONArray();
    }

    static String first(JSONObject value, String... keys) {
        if (value == null) return "";
        for (String key : keys) {
            if (!value.isNull(key)) {
                String string = value.optString(key);
                if (!string.isEmpty()) return string;
            }
        }
        return "";
    }

    static String segment(String value) {
        return Uri.encode(value);
    }

    static final class HttpError extends IOException {
        final int status;

        HttpError(int status, String detail) {
            super(description(status, detail));
            this.status = status;
        }

        private static String description(int status, String detail) {
            if (status == 401) return "登录凭据无效或已过期，请重新登录。";
            if (status == 403) return "你的账号或令牌没有这项操作权限。";
            if (status == 404) return "该内容已不存在，或当前内网服务未提供这个接口。";
            if (status == 429) return "请求过多，请稍后重试。";
            if (status >= 500) return "iMultica 暂时无法处理请求（" + status + "）。";
            if (status >= 300 && status < 400) return "内网返回了登录或接入跳转，请确认手机内网权限。";
            String safe = detail.trim().replaceAll("[\\p{Cntrl}&&[^\\n]]", "");
            return safe.isEmpty() ? "请求失败（" + status + "）。" : safe.substring(0, Math.min(safe.length(), 260));
        }
    }
}
