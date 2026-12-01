package io.github.pandaver.ccdt;

import android.webkit.CookieManager;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.json.JSONObject;

// Signs the WebView in again with the kept credential when the service has let its login run out, as the page's own
// form does: the same request, with the same origin, so the service sees no other kind of client.
final class SignIn {
    enum Result { SIGNED_IN, ALREADY, REFUSED, FAILED }

    private final String home, origin, agent;

    SignIn(String home, String origin, String agent) {
        this.home = home;
        this.origin = origin;
        this.agent = agent;
    }

    private HttpURLConnection open(String path) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(home + path).openConnection();
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(15_000);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setRequestProperty("User-Agent", agent);
        String cookies = CookieManager.getInstance().getCookie(home);
        if (cookies != null) connection.setRequestProperty("Cookie", cookies);
        return connection;
    }

    private static String read(HttpURLConnection connection) throws Exception {
        InputStream in = connection.getResponseCode() < 400 ? connection.getInputStream() : connection.getErrorStream();
        if (in == null) return "";
        try (InputStream body = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = body.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return out.toString("UTF-8");
        }
    }

    // What the service says of this WebView's cookie: whether it is signed in, and whether a code is asked for too.
    private JSONObject state() throws Exception {
        HttpURLConnection connection = open("api/session");
        try {
            if (connection.getResponseCode() != 200) throw new Exception("no state");
            return new JSONObject(read(connection));
        } finally {
            connection.disconnect();
        }
    }

    Result run(String credential) {
        try {
            JSONObject state = state();
            if (state.optBoolean("authenticated")) return Result.ALREADY;
            // A code from an authenticator is the user's to type each time; the credential alone does not sign in.
            if (state.optBoolean("totpEnabled")) return Result.FAILED;
            HttpURLConnection connection = open("api/login");
            try {
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setRequestProperty("Origin", origin);
                byte[] body = new JSONObject().put("password", credential).toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(body);
                }
                int status = connection.getResponseCode();
                read(connection);
                if (status == 401) return Result.REFUSED;
                if (status != 200) return Result.FAILED;
                CookieManager cookies = CookieManager.getInstance();
                for (Map.Entry<String, List<String>> header : connection.getHeaderFields().entrySet())
                    if ("Set-Cookie".equalsIgnoreCase(header.getKey()))
                        for (String cookie : header.getValue()) cookies.setCookie(home, cookie);
                cookies.flush();
                // A service that is starting or failing may take the login and still not know it on the next request;
                // showing the page anew then would only find it signed out again.
                return state().optBoolean("authenticated") ? Result.SIGNED_IN : Result.FAILED;
            } finally {
                connection.disconnect();
            }
        } catch (Exception e) {
            return Result.FAILED;
        }
    }
}
