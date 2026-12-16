package com.yinyangeq.qudelixprobe;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import org.json.*;

/** Transport shared by the two account libraries. Only complete snapshots reach the caller. */
public final class AccountLibraryClient {
    public interface Store {
        String secret() throws Exception;
        String challenge() throws Exception;
        long issued();
        boolean linked();
        void create() throws Exception;
        void clear();
        void verified();
        JSONArray cachedPages();
        void storePages(JSONArray pages);
        void dropCache();
    }

    private final String site;
    private final boolean phoneEq;

    public AccountLibraryClient(String site, boolean phoneEq) {
        this.site = site;
        this.phoneEq = phoneEq;
    }

    public static final class Failure extends IOException {
        public final int status;
        Failure(int status) {
            super("Library request failed (" + status + ")");
            this.status = status;
        }
    }

    private JSONObject request(String method, String secret, String query) throws IOException, JSONException {
        URL url = new URL(site + "/api/companion/library" + query);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(12000);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Cookie", "");
            connection.setRequestProperty("Authorization", "Bearer " + secret);
            int status = connection.getResponseCode();
            if (status != 200) throw new Failure(status);
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int size; (size = input.read(buffer)) != -1;) {
                    if (output.size() + size > 8 * 1024 * 1024) throw new IOException("Library page too large");
                    output.write(buffer, 0, size);
                }
                try {
                    return new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
                } catch (JSONException invalid) {
                    if (phoneEq && "GET".equals(method)) throw new Failure(412);
                    throw invalid;
                }
            }
        } finally {
            connection.disconnect();
        }
    }

    public void disconnect(String secret) throws IOException, JSONException {
        if (!request("DELETE", secret, "").optBoolean("ok")) throw new IOException("Disconnect was not confirmed");
    }

    private static String encode(String value) throws IOException { return URLEncoder.encode(value, "UTF-8"); }

    /** Null means the server confirmed the previously downloaded snapshot. */
    public JSONArray fetch(String secret, JSONArray previous) throws IOException, JSONException {
        JSONObject head = previous == null ? null : previous.optJSONObject(0);
        String known = head != null && !head.isNull("epoch") && !head.isNull("revision")
            ? encode(head.getString("epoch") + "." + head.getLong("revision")) : null;
        String include = phoneEq ? "" : "include=phone-eq";
        String prefix = phoneEq ? "?" : "?" + include + "&";
        for (int attempt = 0; attempt < 3; attempt++) {
            JSONArray pages = new JSONArray();
            int offset = 0;
            String query = known == null ? (phoneEq ? "" : "?" + include) : prefix + "known=" + known;
            try {
                while (true) {
                    JSONObject page = request("GET", secret, query);
                    if (phoneEq && !"phone-eq".equals(page.optString("app"))) throw new Failure(412);
                    if (page.optBoolean("unchanged")) {
                        if (known == null || offset != 0) throw new IOException("Unexpected unchanged reply");
                        return null;
                    }
                    JSONArray eqs = page.getJSONArray("eqs");
                    for (int i = 0; i < eqs.length(); i++) {
                        JSONObject eq = eqs.getJSONObject(i);
                        eq.getString("id");
                        eq.getString("name");
                        if (phoneEq && !eq.isNull("text")) eq.getString("text");
                    }
                    if (!phoneEq) page.getJSONArray("measurements");
                    if (offset != 0) {
                        JSONObject first = pages.getJSONObject(0);
                        if (!first.getString("epoch").equals(page.getString("epoch"))
                                || first.getLong("revision") != page.getLong("revision")) throw new Failure(409);
                    }
                    pages.put(page);
                    if (page.isNull("next")) return pages;
                    int next = page.getInt("next");
                    if (next <= offset) throw new IOException("Invalid library cursor");
                    offset = next;
                    query = prefix + "offset=" + next + "&epoch=" + encode(page.getString("epoch"))
                        + "&revision=" + page.getLong("revision");
                }
            } catch (Failure failure) {
                if (failure.status != 409 || attempt == 2) throw failure;
            }
        }
        throw new AssertionError();
    }

    static boolean supportsHandoff(JSONArray pages) throws JSONException {
        if (pages == null) return false;
        for (int p = 0; p < pages.length(); p++) {
            JSONArray eqs = pages.getJSONObject(p).getJSONArray("eqs");
            for (int i = 0; i < eqs.length(); i++)
                if (eqs.getJSONObject(i).optJSONObject("phoneEq") == null) return false;
        }
        return true;
    }

    static void markChanges(JSONArray previous, JSONArray current) throws JSONException {
        Map<String, JSONObject> old = new HashMap<>();
        if (previous != null) {
            for (int p = 0; p < previous.length(); p++) {
                JSONArray eqs = previous.getJSONObject(p).getJSONArray("eqs");
                for (int i = 0; i < eqs.length(); i++) {
                    JSONObject eq = eqs.getJSONObject(i);
                    old.put(eq.getString("id"), eq);
                }
            }
        }
        for (int p = 0; p < current.length(); p++) {
            JSONArray eqs = current.getJSONObject(p).getJSONArray("eqs");
            for (int i = 0; i < eqs.length(); i++) {
                JSONObject eq = eqs.getJSONObject(i);
                JSONObject before = old.get(eq.getString("id"));
                if (before == null) eq.put("phoneChange", "New");
                else if (!sameEq(before, eq)) eq.put("phoneChange", "Updated");
                else eq.put("phoneChange", before.optString("phoneChange"));
            }
        }
    }

    private static boolean sameEq(JSONObject before, JSONObject after) {
        if (!before.optString("name").equals(after.optString("name"))) return false;
        JSONObject oldPhone = before.optJSONObject("phoneEq");
        JSONObject newPhone = after.optJSONObject("phoneEq");
        if (oldPhone != null && newPhone != null)
            return oldPhone.optString("text", "").equals(newPhone.optString("text", ""));
        // A pre-update 5K cache has no PhoneEQ text. Compare the original fields on upgrade.
        for (String field : new String[]{"filters", "preamp", "channelMatch"})
            if (!before.optString(field, "").equals(after.optString(field, ""))) return false;
        return true;
    }
}
