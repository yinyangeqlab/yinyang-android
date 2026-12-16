package com.superglobalpeq.app

import com.superglobalpeq.app.dsp.StereoPeqProcessor
import com.superglobalpeq.app.model.ActiveDspConfig
import com.superglobalpeq.app.model.PeqBand
import com.yinyangeq.qudelixprobe.AccountLibraryClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.Executor

class AccountEqsTest {
    private val site = "http://127.0.0.1:${Integer.getInteger("accountFixturePort", 8795)}"
    private val cases get() = JSONObject(
        javaClass.getResourceAsStream("/eq-cases.json")!!.bufferedReader().use { it.readText() }
    ).getJSONArray("cases")

    @Test fun parsesSharedServerTextWithExactChannelsAndGains() {
        val originalLocale = Locale.getDefault()
        Locale.setDefault(Locale.FRANCE)
        try {
            val input = cases
            assertEquals(7, input.length())
            for (i in 0 until input.length()) {
                val item = input.getJSONObject(i)
                val reply = item.getJSONObject("reply")
                val text = reply.getString("text")
                val name = reply.getString("name")
                val parsed = PresetInput.parse(text, name)
                assertTrue(parsed.warnings.isEmpty())
                assertEquals(name, parsed.preset.name)
                assertEquals(reply.optBoolean("channelMatch"), parsed.preset.leftBands.isNotEmpty())
                val fields = item.getJSONObject("saved").getJSONArray("filters")
                assertEquals(fields.length(), parsed.preset.commonBands.size)
                for (band in parsed.preset.commonBands.indices) {
                    val row = fields.getJSONObject(band)
                    val actual = parsed.preset.commonBands[band]
                    assertEquals(row.getString("type"), actual.type.name)
                    assertEquals(row.getDouble("hz"), actual.frequencyHz, 0.0)
                    assertEquals(row.getDouble("gain"), actual.gainDb, 0.0)
                    assertEquals(row.getDouble("q"), actual.q, 0.0)
                }
                val preset = parsed.preset
                verifySection(text, "L R", preset.commonPreampDb, preset.commonBands)
                verifySection(text, "L", preset.leftPreampDb, preset.leftBands)
                verifySection(text, "R", preset.rightPreampDb, preset.rightBands)
            }
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    private fun verifySection(text: String, channel: String, preamp: Double, bands: List<PeqBand>) {
        val lines = text.lineSequence().dropWhile { it != "Channel: $channel" }
            .drop(1).takeWhile { it.isNotBlank() && !it.startsWith("Channel:") }.toList()
        assertEquals(lines.firstOrNull()?.removePrefix("Preamp: ")?.removeSuffix(" dB")?.toDouble() ?: 0.0,
            preamp, 0.0)
        assertEquals(lines.drop(1).size, bands.size)
        for ((line, band) in lines.drop(1).zip(bands)) {
            val parts = line.split(" ")
            assertTrue(band.enabled)
            assertEquals(parts[3], band.type.name)
            assertEquals(parts[5].toDouble(), band.frequencyHz, 0.0)
            assertEquals(parts[8].toDouble(), band.gainDb, 0.0)
            assertEquals(parts[11].toDouble(), band.q, 0.0)
        }
    }

    @Test fun cancellingPendingCodeClearsTheGrantAndCreatesAFreshChallenge() {
        val store = MemoryGrant()
        val account = controller(store)
        account.startLink()
        val oldChallenge = account.approval!!.challenge
        account.cancelRequest()
        assertEquals(AccountEqs.State.CANCELLED, account.state)
        assertNull(account.approval)
        assertNull(store.secret())
        account.startLink()
        assertNotEquals(oldChallenge, account.approval!!.challenge)
    }

    @Test fun expiredRequestClearsWithoutNetwork() {
        val store = MemoryGrant()
        var now = System.currentTimeMillis()
        val account = controller(store, now = { now })
        account.startLink()
        assertEquals(AccountEqs.State.WAITING, account.state)
        now = store.issued() + 600_001
        account.check()
        assertEquals(AccountEqs.State.EXPIRED, account.state)
        assertEquals(0L, store.issued())
        assertNull(account.approval)
    }

    @Test fun phoneAccountLifecycleAgainstWebsiteFixture() {
        assumeTrue(java.lang.Boolean.getBoolean("accountFixture"))
        fixture("/fixture/reset")
        fixture("/fixture/sync?on=1")
        val store = MemoryGrant()
        val account = controller(store)
        val local = PresetInput.parse("Preamp: -6 dB", "Saved phone preset").preset
        val engine = StereoPeqProcessor().apply { updateConfig(ActiveDspConfig(preset = local)) }
        val originalOutput = render(engine)
        account.startLink()
        val approval = account.approval!!
        assertTrue(approval.code.matches(Regex("[A-F0-9]{4} [A-F0-9]{4}")))
        assertTrue(approval.url.endsWith("&app=phone-eq"))
        account.check(force = true)
        assertEquals(AccountEqs.State.WAITING, account.state)
        fixture("/fixture/cancel?challenge=${approval.challenge}")
        account.check(force = true)
        assertEquals(AccountEqs.State.CANCELLED, account.state)

        account.startLink()
        val linkedApproval = account.approval!!
        assertNotEquals(approval.challenge, linkedApproval.challenge)
        fixture("/fixture/approve?challenge=${linkedApproval.challenge}&name=PhoneEQ")
        account.check()
        assertEquals(AccountEqs.State.LINKED, account.state)
        val complete = store.cachedPages()!!
        assertTrue(complete.length() > 1)
        val expected = cases
        assertEquals(expected.length(), account.entries.size)
        assertArrayEquals(originalOutput, render(engine))
        for (i in 0 until expected.length()) {
            val row = expected.getJSONObject(i).getJSONObject("reply")
            val entry = account.entries[i]
            assertEquals(row.getString("id"), entry.id)
            assertEquals(row.getString("name"), entry.name)
            assertEquals(row.getString("text"), entry.text)
            assertEquals(row.optBoolean("matchOmitted"), entry.matchOmitted)
        }

        account.check(force = true)
        assertSame(complete, store.cachedPages())
        fixture("/fixture/vote")
        account.check()
        assertSame(complete, store.cachedPages())
        account.check(force = true)
        assertNotSame(complete, store.cachedPages())
        fixture("/fixture/remove")
        fixture("/fixture/add")
        account.check(force = true)
        assertTrue(account.entries.none { it.id == "case-1" })
        assertTrue(account.entries.any { it.id.startsWith("added-") })

        val offline = controller(store, endpoint = "http://127.0.0.1:1")
        offline.check()
        assertEquals(AccountEqs.State.OFFLINE, offline.state)
        assertEquals(account.entries, offline.entries)

        fixture("/fixture/sync?on=0")
        try {
            account.check(force = true)
            assertEquals(AccountEqs.State.PAUSED, account.state)
            assertTrue(account.entries.isEmpty())
            assertNull(store.cachedPages())
        } finally {
            fixture("/fixture/sync?on=1")
        }
        account.check(force = true)
        assertEquals(AccountEqs.State.LINKED, account.state)
        assertTrue(account.entries.isNotEmpty())

        val grant = fixture("/api/companion/grants").getJSONArray("linked").let { grants ->
            (0 until grants.length()).map(grants::getJSONObject).single { it.optString("name") == "PhoneEQ" && it.optBoolean("active") }
        }
        fixture("/fixture/disconnect?id=${grant.getString("id")}")
        account.check(force = true)
        assertEquals(AccountEqs.State.PAUSED, account.state)
        assertTrue(account.entries.isEmpty())
        account.disconnect()
        assertEquals(AccountEqs.State.UNLINKED, account.state)
        assertNull(store.secret())
        assertArrayEquals(originalOutput, render(engine))
        fixture("/fixture/reset")
    }

    @Test fun refusesAndDeletesA5kScopeGrantedToPhoneEq() {
        assumeTrue(java.lang.Boolean.getBoolean("accountFixture"))
        val store = MemoryGrant()
        val account = controller(store)
        account.startLink()
        val challenge = account.approval!!.challenge
        fixture("/fixture/approve?challenge=$challenge&access=edit-library-ranks-v2")
        val synthetic = store.secret()!!
        account.check(force = true)
        assertEquals(AccountEqs.State.WRONG_APP, account.state)
        assertTrue(account.entries.isEmpty())
        assertNull(store.secret())
        val denied = assertThrows(AccountLibraryClient.Failure::class.java) {
            AccountLibraryClient(site, false).fetch(synthetic, null)
        }
        assertEquals(403, denied.status)
    }

    private fun render(engine: StereoPeqProcessor): ShortArray {
        repeat(20) {
            val samples = ShortArray(960) { 8000 }
            engine.processInterleavedPcm16(samples, samples.size)
        }
        return ShortArray(960) { 8000 }.also { engine.processInterleavedPcm16(it, it.size) }
    }

    private fun controller(store: MemoryGrant, endpoint: String = site, now: () -> Long = System::currentTimeMillis): AccountEqs {
        val immediate = Executor(Runnable::run)
        return AccountEqs(store, AccountLibraryClient(endpoint, true), immediate, immediate, now, { 0L })
    }

    private fun fixture(path: String) = JSONObject(URL(site + path).openStream().bufferedReader().use { it.readText() })

    private class MemoryGrant : AccountLibraryClient.Store {
        private var secret: String? = null
        private var issued = 0L
        private var linked = false
        private var pages: JSONArray? = null
        override fun secret() = secret
        override fun challenge() = MessageDigest.getInstance("SHA-256").digest(secret!!.toByteArray(Charsets.US_ASCII)).toHex()
        override fun issued() = issued
        override fun linked() = linked
        override fun create() {
            secret = ByteArray(32).also(SecureRandom()::nextBytes).toHex()
            issued = System.currentTimeMillis()
        }
        override fun clear() { secret = null; issued = 0; linked = false; pages = null }
        override fun verified() { linked = true }
        override fun cachedPages() = pages
        override fun storePages(pages: JSONArray) { this.pages = pages }
        override fun dropCache() { pages = null }
        private fun ByteArray.toHex() = joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }
    }
}
