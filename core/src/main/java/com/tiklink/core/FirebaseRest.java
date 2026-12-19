package com.tiklink.core;

import android.content.Context;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/** Firebase Authentication + Realtime Database REST helper shared by both APKs. */
public final class FirebaseRest {
    private final String apiKey;
    private final String databaseUrl;
    private String idToken;
    private String refreshToken;
    private String uid;

    public FirebaseRest(Context context) throws Exception {
        Properties properties = new Properties();
        try (InputStream input = context.getAssets().open("firebase.properties")) {
            properties.load(input);
        }
        apiKey = properties.getProperty("apiKey", "").trim();
        databaseUrl = properties.getProperty("databaseUrl", "").trim().replaceAll("/+$", "");
    }

    public boolean isConfigured() {
        return !apiKey.isEmpty() && !databaseUrl.isEmpty()
                && !apiKey.startsWith("YOUR_") && !databaseUrl.contains("YOUR_PROJECT");
    }

    public void restore(String idToken, String refreshToken, String uid) {
        this.idToken = idToken;
        this.refreshToken = refreshToken;
        this.uid = uid;
    }

    public String getIdToken() { return idToken; }
    public String getRefreshToken() { return refreshToken; }
    public String getUid() { return uid; }

    public void signInWithPassword(String email, String password) throws Exception {
        JSONObject body = new JSONObject();
        body.put("email", email);
        body.put("password", password);
        body.put("returnSecureToken", true);
        acceptAuthResponse(authRequest("accounts:signInWithPassword", body));
    }

    public void signUpAnonymously() throws Exception {
        JSONObject body = new JSONObject();
        body.put("returnSecureToken", true);
        acceptAuthResponse(authRequest("accounts:signUp", body));
    }

    private JSONObject authRequest(String endpoint, JSONObject body) throws Exception {
        String endpointUrl = "https://identitytoolkit.googleapis.com/v1/" + endpoint + "?key=" + enc(apiKey);
        return new JSONObject(http("POST", endpointUrl, body.toString(), "application/json"));
    }

    private void acceptAuthResponse(JSONObject response) throws Exception {
        idToken = response.getString("idToken");
        refreshToken = response.getString("refreshToken");
        uid = response.getString("localId");
    }

    private synchronized void refreshAuth() throws Exception {
        if (refreshToken == null || refreshToken.isEmpty()) {
            throw new Exception("Sesi Firebase habis. Silakan login atau daftarkan ulang Client.");
        }
        String form = "grant_type=refresh_token&refresh_token=" + enc(refreshToken);
        String tokenUrl = "https://securetoken.googleapis.com/v1/token?key=" + enc(apiKey);
        JSONObject response = new JSONObject(http("POST", tokenUrl, form, "application/x-www-form-urlencoded"));
        idToken = response.getString("id_token");
        refreshToken = response.getString("refresh_token");
        uid = response.optString("user_id", uid);
    }

    public Object get(String path) throws Exception {
        return database("GET", path, null, true);
    }

    public Object put(String path, JSONObject body) throws Exception {
        return database("PUT", path, body, true);
    }

    /**
     * Firebase REST PATCH helper. It merges the given fields with the existing object
     * and writes the resulting object back. Keep payloads small and use only for a
     * single record whose rules allow the authenticated user to update it.
     */
    public Object patch(String path, JSONObject body) throws Exception {
        Object current = get(path);
        JSONObject merged = current instanceof JSONObject
                ? new JSONObject(current.toString()) : new JSONObject();
        java.util.Iterator<String> keys = body.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            merged.put(key, body.get(key));
        }
        return put(path, merged);
    }

    public Object post(String path, JSONObject body) throws Exception {
        return database("POST", path, body, true);
    }

    private Object database(String method, String path, JSONObject body, boolean retry) throws Exception {
        if (idToken == null || idToken.isEmpty()) throw new Exception("Belum login Firebase.");
        String cleanPath = path.replaceAll("^/+", "").replaceAll("\\.json$", "");
        String requestUrl = databaseUrl + "/" + cleanPath + ".json?auth=" + enc(idToken);
        try {
            String response = http(method, requestUrl,
                    body == null ? null : body.toString(), "application/json");
            if (response == null || response.trim().isEmpty() || "null".equals(response.trim())) return null;
            return new JSONTokener(response).nextValue();
        } catch (HttpFailure failure) {
            if (failure.code == 401 && retry) {
                refreshAuth();
                return database(method, path, body, false);
            }
            throw failure;
        }
    }

    private static String http(String method, String urlText, String body, String contentType) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(urlText).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(20000);
        connection.setRequestProperty("Accept", "application/json");
        if (body != null) {
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", contentType);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }

        int code = connection.getResponseCode();
        InputStream stream = (code >= 200 && code < 300)
                ? connection.getInputStream() : connection.getErrorStream();
        String response = "";
        if (stream != null) {
            try (InputStream input = stream; ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                byte[] data = new byte[4096];
                int count;
                while ((count = input.read(data)) != -1) buffer.write(data, 0, count);
                response = buffer.toString("UTF-8");
            }
        }
        connection.disconnect();
        if (code < 200 || code >= 300) throw new HttpFailure(code, response);
        return response;
    }

    private static String enc(String value) throws Exception {
        return URLEncoder.encode(value, "UTF-8");
    }

    public static class HttpFailure extends Exception {
        public final int code;
        public final String response;

        public HttpFailure(int code, String response) {
            super("Firebase HTTP " + code + ": " + response);
            this.code = code;
            this.response = response;
        }
    }
}
