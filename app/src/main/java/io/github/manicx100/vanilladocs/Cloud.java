package io.github.manicx100.vanilladocs;

import android.content.*;
import android.net.Uri;
import android.security.keystore.*;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

class Cloud {
    static final String CALLBACK = "io.github.manicx100.vanilladocs:/oauth2redirect";
    private static final String DOCS = "https://docs.googleapis.com/v1/documents";
    private static final String DRIVE = "https://www.googleapis.com/drive/v3/files";
    private static final String KEY = "vanilla-docs";
    private final SharedPreferences prefs;
    private volatile String access;
    private long expires;
    private volatile SecretKey cachedKey;

    Cloud(Context context) {
        prefs = context.getSharedPreferences("account", Context.MODE_PRIVATE);
    }

    private static String encode(byte[] data) {
        return Base64.encodeToString(data, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
    }

    private static String random() {
        byte[] data = new byte[32];
        new SecureRandom().nextBytes(data);
        return encode(data);
    }

    private SecretKey key() throws Exception {
        if (cachedKey != null) return cachedKey;
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY)) return cachedKey = (SecretKey)ks.getKey(KEY, null);
        KeyGenerator gen = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return cachedKey = gen.generateKey();
    }

    private String seal(String name, String data) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        cipher.updateAAD(name.getBytes(UTF_8));
        return encode(cipher.getIV()) + "." + encode(cipher.doFinal(data.getBytes(UTF_8)));
    }

    void store(String name, String data) throws Exception {
        if (!prefs.edit().putString(name, seal(name,data)).commit()) throw new IOException("Could not save to device.");
    }

    String read(String name) throws Exception {
        String value = prefs.getString(name, null);
        if (value == null) return "";
        String[] parts = value.split("\\.");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(parts[0], Base64.URL_SAFE)));
        cipher.updateAAD(name.getBytes(UTF_8));
        return new String(cipher.doFinal(Base64.decode(parts[1], Base64.URL_SAFE)), UTF_8);
    }

    void clearShare() { prefs.edit().remove("share").apply(); }
    boolean pending() { return prefs.contains("share"); }
    boolean connected() { return prefs.contains("refresh"); }
    String configuration() { return prefs.getString("config", ""); }

    JSONArray recent() {
        try {
            String json = read("recent");
            if (!json.isEmpty()) return new JSONArray(json);
        } catch (Exception ignored) { /* A damaged cache must not block Drive. */ }
        return new JSONArray();
    }

    // Called on the serial worker. Only publish if the same account is still active.
    void remember(JSONArray files, String session) {
        try {
            String value = seal("recent",files.toString());
            synchronized (prefs) {
                if (session.equals(session())) prefs.edit().putString("recent",value).apply();
            }
        } catch (Exception ignored) { /* The server remains authoritative. */ }
    }

    String session() { return prefs.getString("session",""); }

    void disconnect() {
        synchronized (prefs) {
            access = null;
            prefs.edit().remove("refresh").remove("state").remove("verifier").remove("share")
                .remove("recent").putString("session",random()).apply();
        }
    }

    private String relay() { return configuration().startsWith("https://") ? configuration() : ""; }

    Uri login(String config) throws Exception {
        String client = config;
        if (config.startsWith("https://")) {
            if (!config.matches("https://[a-zA-Z0-9.-]+")) throw new IOException("Use the HTTPS origin of your own sign-in server.");
            client = http(config+"/client", "GET", null, null).getString("client_id");
        }
        if (!client.matches("[a-zA-Z0-9-]+\\.apps\\.googleusercontent\\.com"))
            throw new IOException("Enter an OAuth client ID ending in .apps.googleusercontent.com.");
        String state = random(), verifier = random();
        String redirect = client.equals(config) ? CALLBACK : config + "/callback";
        prefs.edit().putString("config", config).putString("client", client).putString("redirect", redirect)
            .putString("state", state).putString("verifier", verifier).putLong("started", System.currentTimeMillis()).apply();
        return Uri.parse("https://accounts.google.com/o/oauth2/v2/auth").buildUpon()
            .appendQueryParameter("response_type","code").appendQueryParameter("client_id",client)
            .appendQueryParameter("redirect_uri",redirect).appendQueryParameter("state",state)
            .appendQueryParameter("access_type","offline").appendQueryParameter("prompt","consent")
            .appendQueryParameter("scope","https://www.googleapis.com/auth/drive")
            .appendQueryParameter("code_challenge_method","S256")
            .appendQueryParameter("code_challenge",encode(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(UTF_8))))
            .build();
    }

    void authorize(Uri result) throws Exception {
        String state = prefs.getString("state",null);
        if (state == null || !CALLBACK.equals(result.buildUpon().clearQuery().fragment(null).build().toString())
            || !state.equals(result.getQueryParameter("state")) || System.currentTimeMillis()-prefs.getLong("started",0)>600000)
            throw new IOException("Sign-in expired. Please try again.");
        String code = result.getQueryParameter("code"), verifier = prefs.getString("verifier","");
        prefs.edit().remove("state").remove("verifier").apply();
        if (code == null) throw new IOException("Sign-in cancelled.");
        token("grant_type=authorization_code&code="+Uri.encode(code)+"&code_verifier="+verifier+
            "&redirect_uri="+Uri.encode(prefs.getString("redirect","")), true, session());
    }

    private void token(String body, boolean first, String session) throws Exception {
        String origin = relay(), client = prefs.getString("client","");
        if (!session.equals(session())) throw new IOException("Account disconnected.");
        String url = origin.isEmpty() ? "https://oauth2.googleapis.com/token" : origin+"/token";
        JSONObject result = http(url, "POST", body+"&client_id="+client, null);
        String refresh = first || result.has("refresh_token") ? seal("refresh",result.getString("refresh_token")) : null;
        synchronized (prefs) {
            if (!session.equals(session())) throw new IOException("Account disconnected.");
            if (first) prefs.edit().remove("recent").putString("session",random()).putString("refresh",refresh).apply();
            else if (refresh != null) prefs.edit().putString("refresh",refresh).apply();
            access = result.getString("access_token");
            expires = System.currentTimeMillis()+1000L*(result.optInt("expires_in",3600)-60);
        }
    }

    private synchronized String accessToken() throws Exception {
        if (access == null || expires <= System.currentTimeMillis()) {
            String session = session(), refresh = read("refresh");
            if (refresh.isEmpty()) throw new IOException("Account disconnected.");
            token("grant_type=refresh_token&refresh_token="+Uri.encode(refresh), false, session);
        }
        return access;
    }

    void export(String id, OutputStream out) throws Exception {
        http(DRIVE+"/"+Uri.encode(id)+"/export?mimeType=application%2Fpdf","GET",null,accessToken(),out);
    }

    private JSONObject api(String url, String method, JSONObject data) throws Exception {
        String bearer = accessToken();
        try {
            return http(url,method,data == null ? null : data.toString(),bearer);
        } catch (IOException e) {
            if (bearer != null && bearer.equals(access) && !Thread.currentThread().isInterrupted()) access = null;
            throw e;
        }
    }

    private static JSONObject http(String url, String method, String data, String bearer) throws Exception {
        return http(url,method,data,bearer,null);
    }

    private static JSONObject http(String url, String method, String data, String bearer, OutputStream pdf) throws Exception {
        HttpURLConnection conn = (HttpURLConnection)new URL(url).openConnection();
        try {
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(25000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod(method);
            if (bearer != null) conn.setRequestProperty("Authorization","Bearer "+bearer);
            if (data != null) {
                conn.setDoOutput(true);
                byte[] bytes = data.getBytes(UTF_8);
                conn.setFixedLengthStreamingMode(bytes.length);
                conn.setRequestProperty("Content-Type",bearer == null ? "application/x-www-form-urlencoded" : "application/json; charset=utf-8");
                try (OutputStream out = conn.getOutputStream()) { out.write(bytes); }
            }
            int status = conn.getResponseCode();
            boolean ok = status / 100 == 2;
            StringBuilder buffer = new StringBuilder();
            try (InputStream in = ok ? conn.getInputStream() : conn.getErrorStream()) {
                if (ok && pdf != null) {
                    byte[] bytes = new byte[16384];
                    int count;
                    while ((count = in.read(bytes)) != -1) pdf.write(bytes,0,count);
                    return null;
                }
                if (in != null) {
                    Reader reader = new InputStreamReader(in, UTF_8);
                    char[] chunk = new char[8192];
                    int count;
                    while ((count = reader.read(chunk)) != -1) buffer.append(chunk,0,count);
                }
            }
            if (ok) return new JSONObject(buffer.toString());
            String message = "Request failed (" + status + ").";
            try {
                JSONObject response = new JSONObject(buffer.toString()), error = response.optJSONObject("error");
                message = error == null ? response.optString("error_description",message) : error.optString("message",message);
            } catch (JSONException ignored) { }
            if (status == 401 || message.contains("revoked")) message = "Please disconnect and sign in again.";
            throw new IOException(message);
        } finally { conn.disconnect(); }
    }

    JSONObject list(String query, String page) throws Exception {
        String q = "trashed=false and mimeType='application/vnd.google-apps.document'";
        if (!query.isEmpty()) q += " and name contains '" + query.replace("\\","\\\\").replace("'","\\'") + "'";
        return api(DRIVE+"?fields=nextPageToken,files(id,name,modifiedTime,capabilities(canTrash))&orderBy=modifiedTime%20desc&pageSize=50"+
            "&supportsAllDrives=true&includeItemsFromAllDrives=true&q="+Uri.encode(q)+
            (page.isEmpty() ? "" : "&pageToken="+Uri.encode(page)), "GET", null);
    }

    Document open(String id, String name, boolean images) throws Exception {
        return Document.parse(api(DOCS+"/"+Uri.encode(id)+"?includeTabsContent=true","GET",null),name,images);
    }

    android.graphics.Bitmap image(File cache, String uri) throws IOException {
        return Pictures.read(cache,uri);
    }

    void trash(String id) throws Exception {
        trash(Uri.encode(id),this::api);
    }

    static void trash(String id, Request api) throws Exception {
        JSONObject result = api.send(DRIVE+"/"+id+"?supportsAllDrives=true&fields=trashed",
            "PATCH",new JSONObject().put("trashed",true));
        if (!result.optBoolean("trashed")) throw new IOException("Drive didn’t confirm the move to trash. Refresh to check.");
    }

    void save(Document d, String name) throws Exception {
        save(d,name,this::api);
    }

    interface Request {
        JSONObject send(String url, String method, JSONObject data) throws Exception;
    }

    static void save(Document d, String name, Request api) throws Exception {
        if (d.id == null) {
            JSONObject created = api.send(DOCS,"POST",new JSONObject().put("title",name));
            d.id = created.getString("documentId");
            d.title = name;
            d.revision = created.optString("revisionId", "");
        }
        if (d.revision.isEmpty()) throw new IOException("No revision available. Reopen this document to check edit access.");
        JSONObject batch = d.batch();
        if (batch.getJSONArray("requests").length() > 0) {
            JSONObject result = api.send(DOCS+"/"+d.id+":batchUpdate","POST",batch);
            d.revision = result.getJSONObject("writeControl").getString("requiredRevisionId");
            d.committed();
        }
        if (!name.equals(d.title)) {
            api.send(DRIVE+"/"+d.id+"?supportsAllDrives=true", "PATCH", new JSONObject().put("name",name));
            d.title = name;
        }
    }
}
