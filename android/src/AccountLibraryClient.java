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
            if (status != 200) {
                // Only the site's own JSON refusal may end a link or drop the saved copy. A proxy's error page is an outage.
                String type = connection.getContentType();
                boolean fromSite = type != null && type.startsWith("application/json");
                throw new Failure(fromSite || status != 401 && status != 403 && status != 410 ? status : 503);
            }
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
                    throw new IOException("Unreadable library reply");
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

    /** What is known about an entry after sending it. */
    public static final class Saved {
        /** The site confirmed it. */
        public final boolean stored;
        /** Nobody confirmed or refused it, so it may be stored. Only the library itself can tell. */
        public final boolean uncertain;
        /** The phone holds an older copy of the library. */
        public final boolean stale;
        public final String reason;
        private Saved(boolean stored, boolean uncertain, boolean stale, String reason) {
            this.stored = stored;
            this.uncertain = uncertain;
            this.stale = stale;
            this.reason = reason;
        }
        static Saved refused(String reason) { return new Saved(false, false, false, reason); }

        /** The call that tells library.html. */
        public String script() {
            return stored ? "saveFinished()"
                : "saveFailed(" + uncertain + "," + JSONObject.quote(reason) + "," + stale + ")";
        }
    }

    static final String UNREACHABLE = "Couldn\u2019t reach My Collection. Try again when you\u2019re online.";
    static final String REFUSED = "My Collection did not accept this. Refresh Sync and try again.";

    private HttpURLConnection open(String secret, String query) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(site + "/api/companion/library" + query).openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setConnectTimeout(12000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("Cookie", "");
        connection.setRequestProperty("Authorization", "Bearer " + secret);
        return connection;
    }

    private static String text(InputStream input, int limit) throws IOException {
        if (input == null) return "";
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int size; (size = input.read(buffer)) != -1;) {
            if (output.size() + size > limit) throw new IOException("Library reply too large");
            output.write(buffer, 0, size);
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }

    /** The site's own words for a refusal (any 4xx with JSON), or null when something else answered. */
    private static String refusal(HttpURLConnection connection, int status) {
        String type = connection.getContentType();
        if (status < 400 || status > 499 || type == null || !type.startsWith("application/json")) return null;
        try (InputStream input = connection.getErrorStream()) {
            String reason = new JSONObject(text(input, 4096)).optString("error").trim();
            return reason.isEmpty() ? REFUSED : reason;
        } catch (IOException | JSONException unreadable) {
            return null;
        }
    }

    /** Sends one entry. Until the site answers, it may or may not have been stored. */
    public Saved save(String secret, String payload) {
        HttpURLConnection connection = null;
        try {
            connection = open(secret, "");
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            try (OutputStream output = connection.getOutputStream()) {
                output.write(payload.getBytes(StandardCharsets.UTF_8));
            }
            int status = connection.getResponseCode();
            if (status == 200) {
                try (InputStream input = connection.getInputStream()) {
                    if (new JSONObject(text(input, 65536)).optBoolean("ok")) return new Saved(true, false, false, "");
                }
            } else {
                String reason = refusal(connection, status);
                if (reason != null) return new Saved(false, false, status == 409, reason);
            }
        } catch (IOException | JSONException unanswered) {
            // The library shows whether it arrived.
        } finally {
            if (connection != null) connection.disconnect();
        }
        return new Saved(false, true, false, UNREACHABLE);
    }

    /** One page of preset backups. The message of a failure is written for listeners. */
    public JSONObject history(String secret, int offset) throws IOException {
        HttpURLConnection connection = null;
        String reason = null;
        try {
            connection = open(secret, "?history=" + offset);
            int status = connection.getResponseCode();
            if (status == 200) {
                try (InputStream input = connection.getInputStream()) {
                    JSONObject page = new JSONObject(text(input, 1024 * 1024));
                    page.getJSONArray("history");
                    return page;
                }
            }
            reason = refusal(connection, status);
        } catch (IOException | JSONException unanswered) {
            // Reported below.
        } finally {
            if (connection != null) connection.disconnect();
        }
        throw new IOException(reason == null ? UNREACHABLE : reason);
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
