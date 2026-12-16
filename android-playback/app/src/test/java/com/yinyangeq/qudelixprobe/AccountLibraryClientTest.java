package com.yinyangeq.qudelixprobe;

import org.json.*;
import org.junit.Test;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

public final class AccountLibraryClientTest {
    private static final String FIXTURE = "http://127.0.0.1:" + Integer.getInteger("accountFixturePort", 8795);

    @Test public void existing5kLinksAndSavedEqHandoffUseWebsiteFixture() throws Exception {
        assumeTrue(Boolean.getBoolean("accountFixture"));
        fixture("/fixture/reset");
        for (String access : new String[]{"legacy", "edit-library-v1", "edit-library-ranks-v2"}) {
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            String secret = hex(bytes);
            String challenge = hex(MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.US_ASCII)));
            fixture("/fixture/approve?challenge=" + challenge + "&access=" + access);
            AccountLibraryClient client = new AccountLibraryClient(FIXTURE, false);
            try {
                JSONArray pages = client.fetch(secret, null);
                assertTrue(pages.length() > 1);
                AccountLibraryClient.markChanges(null, pages);
                JSONArray cases;
                try (InputStream input = getClass().getResourceAsStream("/eq-cases.json")) {
                    assertNotNull(input);
                    cases = new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8)).getJSONArray("cases");
                }
                int index = 0;
                for (int page = 0; page < pages.length(); page++) {
                    JSONArray eqs = pages.getJSONObject(page).getJSONArray("eqs");
                    for (int i = 0; i < eqs.length(); i++) {
                        JSONObject eq = eqs.getJSONObject(i);
                        JSONObject expected = cases.getJSONObject(index++).getJSONObject("reply");
                        assertEquals(expected.getString("id"), eq.getString("id"));
                        assertEquals(expected.getString("text"), eq.getJSONObject("phoneEq").getString("text"));
                        assertEquals("New", eq.getString("phoneChange"));
                    }
                }
                assertEquals(cases.length(), index);
                assertNull(client.fetch(secret, pages));
                fixture("/fixture/vote");
                JSONArray afterVote = client.fetch(secret, pages);
                clearMarks(pages);
                AccountLibraryClient.markChanges(pages, afterVote);
                assertEquals("", first(afterVote).getString("phoneChange"));
                fixture("/fixture/rename");
                JSONArray renamed = client.fetch(secret, afterVote);
                AccountLibraryClient.markChanges(afterVote, renamed);
                assertEquals("Updated", first(renamed).getString("phoneChange"));
                fixture("/fixture/add");
                JSONArray added = client.fetch(secret, renamed);
                AccountLibraryClient.markChanges(renamed, added);
                JSONObject tail = added.getJSONObject(added.length() - 1).getJSONArray("eqs").getJSONObject(1);
                assertEquals("New", tail.getString("phoneChange"));
                fixture("/fixture/reset");
            } finally {
                client.disconnect(secret);
            }
        }
    }

    @Test public void refetches5kSnapshotsThatLackHandoffText() throws JSONException {
        JSONArray legacy = new JSONArray("[{\"eqs\":[{\"id\":\"old\",\"name\":\"Old EQ\"}]}]");
        assertFalse(AccountLibraryClient.supportsHandoff(legacy));
        // The server explicitly returned an unavailable EQ, so a refetch cannot make it usable.
        first(legacy).put("phoneEq", new JSONObject().put("text", JSONObject.NULL));
        assertTrue(AccountLibraryClient.supportsHandoff(legacy));
    }

    @Test public void retriesPagingAndNeverFollowsRedirects() throws Exception {
        assumeTrue(Boolean.getBoolean("accountFixture"));
        AtomicInteger starts = new AtomicInteger();
        AtomicInteger redirects = new AtomicInteger();
        try (ServerSocket server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))) {
            Thread responder = new Thread(() -> {
                while (!server.isClosed()) {
                    try (Socket socket = server.accept()) {
                        socket.setSoTimeout(2000);
                        BufferedReader input = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                            StandardCharsets.US_ASCII));
                        String path = input.readLine().split(" ")[1];
                        for (String line; (line = input.readLine()) != null && !line.isEmpty();) { /* Headers */ }
                        String body = "{}";
                        String status;
                        String headers = "";
                        if (path.equals("/api/companion/library")) {
                            starts.incrementAndGet();
                            status = "200 OK";
                            body = "{\"app\":\"phone-eq\",\"eqs\":[],\"epoch\":\"with & spaces\",\"revision\":1,\"next\":2}";
                        } else if (path.endsWith("offset=2&epoch=with+%26+spaces&revision=1")) {
                            status = "409 Conflict";
                        } else if (path.equals("/redirected")) {
                            redirects.incrementAndGet();
                            status = "200 OK";
                        } else {
                            status = "302 Found";
                            headers = "Location: /redirected\r\n";
                        }
                        String reply = "HTTP/1.1 " + status + "\r\n" + headers + "Connection: close\r\n"
                            + "Content-Length: " + body.length() + "\r\n\r\n" + body;
                        socket.getOutputStream().write(reply.getBytes(StandardCharsets.US_ASCII));
                    } catch (IOException closed) {
                        if (!server.isClosed()) throw new UncheckedIOException(closed);
                    }
                }
            });
            responder.setDaemon(true);
            responder.start();
            String endpoint = "http://127.0.0.1:" + server.getLocalPort();
            AccountLibraryClient phone = new AccountLibraryClient(endpoint, true);
            assertEquals(409, assertThrows(AccountLibraryClient.Failure.class,
                () -> phone.fetch("synthetic-test-value", null)).status);
            assertEquals(3, starts.get());
            AccountLibraryClient companion = new AccountLibraryClient(endpoint, false);
            assertEquals(302, assertThrows(AccountLibraryClient.Failure.class,
                () -> companion.fetch("synthetic-test-value", null)).status);
            assertEquals(0, redirects.get());
        }
    }

    private static JSONObject first(JSONArray pages) throws JSONException {
        return pages.getJSONObject(0).getJSONArray("eqs").getJSONObject(0);
    }

    private static void clearMarks(JSONArray pages) throws JSONException {
        for (int p = 0; p < pages.length(); p++) {
            JSONArray eqs = pages.getJSONObject(p).getJSONArray("eqs");
            for (int i = 0; i < eqs.length(); i++) eqs.getJSONObject(i).remove("phoneChange");
        }
    }

    private static void fixture(String path) throws IOException {
        try (InputStream input = new URL(FIXTURE + path).openStream()) { input.readAllBytes(); }
    }

    private static String hex(byte[] bytes) {
        StringBuilder output = new StringBuilder();
        for (byte value : bytes) output.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff));
        return output.toString();
    }
}
