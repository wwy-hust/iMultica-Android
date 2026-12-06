package com.wangwenye.imultica.mobile;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public final class LoginActivity extends BaseActivity {
    private static final String LOGIN_URL = "https://multica.woa.com/login";
    private static final String LOOPBACK = "127.0.0.1";
    private static final String CALLBACK = "/callback";
    private static final String COMPLETE = "/complete";
    private static final long LOGIN_TIMEOUT_NANOS = TimeUnit.MINUTES.toNanos(5);
    private static final long LANDING_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(3);
    private static final int MAX_REQUEST_BYTES = 24 * 1024;
    private static final Pattern SESSION_TOKEN =
            Pattern.compile("[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+){2}");
    private static final Pattern PERSONAL_TOKEN = Pattern.compile("mul_[A-Za-z0-9_-]+");

    private TextView status;
    private Button cancel;
    private Button browserButton;
    private Button tokenButton;
    private EditText personalToken;
    private BrowserLogin pendingLogin;
    private boolean validating;
    private long loginGeneration;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loginGeneration = AuthStore.loginGeneration();
        page("登录 iMultica");
        text("在浏览器完成腾讯 iOA 登录和授权后，返回此应用。");
        browserButton = actionButton("使用 iOA 登录", true, this::startBrowserLogin);
        body.addView(browserButton);

        cancel = quietButton("取消 iOA 登录", () -> {
            cancelBrowserLogin();
            showStatus("已取消 iOA 登录。");
        });
        cancel.setVisibility(View.GONE);

        status = label("", 14, R.color.ink);
        status.setVisibility(View.GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(dp(12), dp(12), dp(12), dp(12));
        status.setBackground(shape(R.color.surface, R.color.line, 12));
        LinearLayout.LayoutParams statusPosition = new LinearLayout.LayoutParams(-1, -2);
        statusPosition.topMargin = dp(8);
        body.addView(status, statusPosition);
        body.addView(cancel);

        heading("个人访问令牌");
        text("在 iMultica 网页版的「设置 → API Token」创建令牌。");
        personalToken = field("个人访问令牌（mul_…）", "", false);
        personalToken.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        personalToken.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        personalToken.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        personalToken.setSaveEnabled(false);
        personalToken.setFilters(new InputFilter[] { new InputFilter.LengthFilter(512) });
        personalToken.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            loginWithPersonalToken();
            return true;
        });
        tokenButton = actionButton("使用令牌登录", false, this::loginWithPersonalToken);
        body.addView(tokenButton);
        focusPage();
    }

    @Override
    protected void onDestroy() {
        cancelBrowserLogin();
        super.onDestroy();
    }

    private void startBrowserLogin() {
        if (validating || pendingLogin != null) return;

        BrowserLogin login;
        try {
            login = new BrowserLogin();
        } catch (IOException exception) {
            showStatus("无法启动本机 iOA 登录回调，请重试或使用个人访问令牌。");
            return;
        }

        pendingLogin = login;
        cancel.setVisibility(View.VISIBLE);
        showStatus("正在等待浏览器授权…");
        Thread listener = new Thread(() -> waitForBrowser(login), "imultica-login-callback");
        listener.start();

        Uri uri = Uri.parse(LOGIN_URL).buildUpon()
                .appendQueryParameter("cli_callback", login.callbackUrl())
                .appendQueryParameter("cli_state", login.state)
                .build();
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException | SecurityException exception) {
            cancelBrowserLogin();
            showStatus("无法打开浏览器，请使用个人访问令牌登录。");
        }
    }

    private void waitForBrowser(BrowserLogin login) {
        String sessionToken = null;
        try {
            sessionToken = login.awaitToken();
        } catch (IOException ignored) {
            // A local connection can fail or be canceled without exposing callback details.
        } finally {
            login.close();
        }
        String received = sessionToken;
        runOnUiThread(() -> {
            if (pendingLogin != login || isFinishing() || isDestroyed()) return;
            pendingLogin = null;
            cancel.setVisibility(View.GONE);
            if (received == null) {
                showStatus("未收到 iOA 授权，请重试或使用个人访问令牌。");
                return;
            }
            validate(received, true);
        });
    }

    private void cancelBrowserLogin() {
        BrowserLogin login = pendingLogin;
        pendingLogin = null;
        if (login != null) login.close();
        if (cancel != null) cancel.setVisibility(View.GONE);
    }

    private void loginWithPersonalToken() {
        if (validating) return;
        String token = personalToken.getText().toString().trim();
        if (!PERSONAL_TOKEN.matcher(token).matches()) {
            showStatus("请输入以 mul_ 开头的个人访问令牌。");
            personalToken.requestFocus();
            return;
        }
        cancelBrowserLogin();
        personalToken.setText("");
        validate(token, false);
    }

    private void validate(String credential, boolean browserSession) {
        validating = true;
        showStatus("正在验证登录…");
        Api api = new Api(getApplicationContext(), "");
        run(() -> {
            String token = credential;
            if (browserSession) {
                JSONObject request = new JSONObject()
                        .put("name", "iMultica Android")
                        .put("expires_in_days", 90);
                Object response = api.usingToken(credential).send("POST", "/api/tokens", request);
                if (!(response instanceof JSONObject)) throw new IOException("Invalid response");
                token = ((JSONObject) response).optString("token");
                if (!PERSONAL_TOKEN.matcher(token).matches()) throw new IOException("Invalid response");
            }
            Object currentUser = api.usingToken(token).get("/api/me");
            Object id = currentUser instanceof JSONObject ? ((JSONObject) currentUser).opt("id") : null;
            if (!(id instanceof String) || ((String) id).trim().isEmpty()) {
                throw new IOException("Invalid account response");
            }
            return new VerifiedLogin(token, (String) id);
        }, this::finishLogin, failure -> {
            validating = false;
            showStatus(browserSession
                    ? "未能完成 iOA 登录。请检查手机的 iOA 连接后重试，或使用个人访问令牌。"
                    : "未能验证令牌。请检查手机的 iOA 连接，以及令牌是否有效。");
        });
    }

    private void finishLogin(VerifiedLogin login) {
        if (isFinishing() || isDestroyed()) return;
        try {
            if (!AuthStore.saveLogin(getApplicationContext(), login.token, login.accountId, loginGeneration)) {
                finish();
                return;
            }
        } catch (Exception failure) {
            validating = false;
            showStatus("无法安全保存登录信息，请重试。");
            return;
        }
        setResult(RESULT_OK);
        finish();
    }

    private static final class VerifiedLogin {
        final String token;
        final String accountId;

        VerifiedLogin(String token, String accountId) {
            this.token = token;
            this.accountId = accountId;
        }
    }

    private void showStatus(String message) {
        status.setText(message);
        status.setVisibility(View.VISIBLE);
        browserButton.setEnabled(!validating && pendingLogin == null);
        tokenButton.setEnabled(!validating);
        personalToken.setEnabled(!validating);
    }

    private static final class BrowserLogin implements AutoCloseable {
        private final String state;
        private final ServerSocket listener;

        BrowserLogin() throws IOException {
            byte[] nonce = new byte[24];
            new SecureRandom().nextBytes(nonce);
            state = Base64.getUrlEncoder().withoutPadding().encodeToString(nonce);
            listener = new ServerSocket(0, 4, InetAddress.getByName(LOOPBACK));
        }

        String callbackUrl() {
            return "http://" + host() + CALLBACK;
        }

        private String host() {
            return LOOPBACK + ":" + listener.getLocalPort();
        }

        String awaitToken() throws IOException {
            long deadline = System.nanoTime() + LOGIN_TIMEOUT_NANOS;
            String token = null;
            while (!listener.isClosed()) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) break;
                listener.setSoTimeout((int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(remaining)));
                try (Socket connection = listener.accept()) {
                    connection.setSoTimeout(1500);
                    try {
                        URI request = readRequest(connection.getInputStream(), host());
                        if (token != null && COMPLETE.equals(request.getRawPath()) && request.getRawQuery() == null) {
                            sendPage(connection, "200 OK", "已收到授权，请返回 iMultica。");
                            break;
                        }
                        String candidate = callbackToken(request, state);
                        if (token == null && candidate != null) {
                            token = candidate;
                            deadline = System.nanoTime() + LANDING_TIMEOUT_NANOS;
                            // Keep the credential out of the browser's final page URL.
                            sendResponse(connection, "303 See Other", "Location: " + COMPLETE + "\r\n", "");
                        } else {
                            sendPage(connection, "400 Bad Request", "授权链接无效，请从 iMultica 重试。");
                        }
                    } catch (IOException | IllegalArgumentException failure) {
                        // Malformed or dropped local requests do not consume the pending login.
                    }
                } catch (SocketTimeoutException timeout) {
                    break;
                }
            }
            return token;
        }

        @Override
        public void close() {
            try {
                listener.close();
            } catch (IOException ignored) {
                // The listener is only used for a single interactive attempt.
            }
        }
    }

    private static URI readRequest(InputStream stream, String expectedHost) throws IOException {
        InputStream input = new BufferedInputStream(stream);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        int remaining = MAX_REQUEST_BYTES;
        String start = readLine(input, remaining, deadline);
        remaining -= start.length() + 2;
        String[] parts = start.split(" ", -1);
        if (parts.length != 3 || !"GET".equals(parts[0]) || !"HTTP/1.1".equals(parts[2])) {
            throw new IOException("Invalid request line");
        }
        URI request = URI.create(parts[1]);
        if (request.isAbsolute() || request.getRawAuthority() != null || request.getRawFragment() != null
                || !(CALLBACK.equals(request.getRawPath()) || COMPLETE.equals(request.getRawPath()))) {
            throw new IOException("Invalid request target");
        }

        String host = null;
        for (int count = 0; count < 64; count++) {
            String header = readLine(input, remaining, deadline);
            remaining -= header.length() + 2;
            if (header.isEmpty()) {
                if (!expectedHost.equals(host)) throw new IOException("Invalid host");
                return request;
            }
            int separator = header.indexOf(':');
            if (separator < 1 || Character.isWhitespace(header.charAt(0))) throw new IOException("Invalid header");
            String name = header.substring(0, separator);
            String value = header.substring(separator + 1).trim();
            if (name.equalsIgnoreCase("Host")) {
                if (host != null) throw new IOException("Duplicate host");
                host = value;
            } else if (name.equalsIgnoreCase("Transfer-Encoding")
                    || (name.equalsIgnoreCase("Content-Length") && !"0".equals(value))) {
                throw new IOException("Request body is unsupported");
            }
        }
        throw new IOException("Too many headers");
    }

    private static String readLine(InputStream input, int maxBytes, long deadline) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int read = 0; read < maxBytes && System.nanoTime() < deadline; read++) {
            int next = input.read();
            if (next == '\r' && read + 1 < maxBytes && input.read() == '\n') {
                return new String(line.toByteArray(), StandardCharsets.US_ASCII);
            }
            if (next < ' ' || next > '~') throw new IOException("Invalid header byte");
            line.write(next);
        }
        throw new IOException("Request limit exceeded");
    }

    private static String callbackToken(URI request, String expectedState) throws IOException {
        if (!CALLBACK.equals(request.getRawPath()) || request.getRawQuery() == null) return null;
        String token = null;
        String state = null;
        for (String parameter : request.getRawQuery().split("&", -1)) {
            int separator = parameter.indexOf('=');
            if (separator < 1) return null;
            String key = parameter.substring(0, separator);
            String value = URLDecoder.decode(parameter.substring(separator + 1), "UTF-8");
            if ("token".equals(key) && token == null) token = value;
            else if ("state".equals(key) && state == null) state = value;
            else return null;
        }
        if (token == null || state == null || token.length() > 8192 || !SESSION_TOKEN.matcher(token).matches()) {
            return null;
        }
        return MessageDigest.isEqual(expectedState.getBytes(StandardCharsets.UTF_8),
                state.getBytes(StandardCharsets.UTF_8)) ? token : null;
    }

    private static void sendPage(Socket socket, String status, String message) throws IOException {
        sendResponse(socket, status, "", "<!doctype html><html lang=\"zh-CN\"><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>iMultica</title><p>" + message + "</p></html>");
    }

    private static void sendResponse(Socket socket, String status, String extraHeader, String page) throws IOException {
        byte[] bytes = page.getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: text/html; charset=utf-8\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Referrer-Policy: no-referrer\r\n"
                + "Content-Security-Policy: default-src 'none'\r\n"
                + "X-Content-Type-Options: nosniff\r\n"
                + "Connection: close\r\n" + extraHeader + "\r\n";
        OutputStream output = socket.getOutputStream();
        output.write(headers.getBytes(StandardCharsets.US_ASCII));
        output.write(bytes);
        output.flush();
    }
}
