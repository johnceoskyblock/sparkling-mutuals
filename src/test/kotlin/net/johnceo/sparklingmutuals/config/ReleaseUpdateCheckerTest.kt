package net.johnceo.sparklingmutuals.config

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ReleaseUpdateCheckerTest {
    private fun downloadable(version: String, preview: Boolean = version.contains("-beta."), mc: String = "26.3"): String {
        val prefix = "https://github.com/johnceoskyblock/sparkling-mutuals/releases/download/v$version/"
        val name = "sparkling-mutuals-$version-full+mc$mc.jar"
        return """{"tag_name":"v$version","prerelease":$preview,"assets":[{"name":"$name","browser_download_url":"$prefix$name"},{"name":"build-manifest.json","browser_download_url":"${prefix}build-manifest.json"}]}"""
    }

    @Test fun `normal is the default and beta opt in accepts only properly classified betas`() {
        val body = "[${downloadable("5.0.4")},${downloadable("5.0.5-beta.2")},${downloadable("5.0.5-beta.11")}," +
            "${downloadable("9.0.0", true)},${downloadable("10.0.0-beta.1", false)}]"
        assertEquals("v5.0.4", ReleaseUpdateChecker.newest(body, "26.3")?.tag)
        assertEquals("v5.0.5-beta.11", ReleaseUpdateChecker.newest(body, "26.3", UpdateChannel.BETA)?.tag)
        assertEquals(UpdateChannel.NORMAL, UpdateChannel.fromId(null))
        assertEquals(UpdateChannel.NORMAL, UpdateChannel.fromId("action"))
    }

    @Test fun `beta channel graduates to a newer normal release and retains exact artifact guards`() {
        val body = "[${downloadable("5.0.5-beta.2")},${downloadable("5.0.5")},${downloadable("8.0.0-beta.1", mc = "26.2")}]"
        assertEquals("v5.0.5", ReleaseUpdateChecker.newest(body, "26.3", UpdateChannel.BETA)?.tag)
        val wrong = downloadable("5.0.6-beta.1").replace("https://github.com/", "https://evil.example/")
        assertNull(ReleaseUpdateChecker.newest("[$wrong]", "26.3", UpdateChannel.BETA))
        assertNull(ReleaseUpdateChecker.newest("[${downloadable("5.0.6-beta.1").replace("build-manifest.json", "other.json")}]", "26.3", UpdateChannel.BETA))
    }

    @Test fun `changing channel discards old requests and immediately refreshes without auto downgrading`() {
        val tasks = mutableListOf<() -> Unit>()
        val updates = mutableListOf<String>()
        val checker = ReleaseUpdateChecker("5.0.5-beta.1", "26.3", {
            "[${downloadable("5.0.4")},${downloadable("5.0.5-beta.2")}]"
        }, { tasks.add(it) }, onUpdate = { updates.add(it.tag) })
        checker.check()
        checker.selectChannel(UpdateChannel.BETA)
        checker.check()
        tasks.removeAt(0)() // Normal response is obsolete, including its cooldown.
        assertNull(checker.state.release)
        tasks.removeAt(0)()
        assertEquals(listOf("v5.0.5-beta.2"), updates)
        checker.selectChannel(UpdateChannel.NORMAL)
        assertNull(checker.state.release)
        checker.check(); tasks.removeAt(0)()
        assertEquals("Newer than selected channel", checker.state.label)
        assertEquals(listOf("v5.0.5-beta.2"), updates)
    }

    private fun row(version: String, mc: String = "26.3", flags: String = "") =
        """{"tag_name":"v$version","name":"v$version","body":null,"assets":[{"name":"sparkling-mutuals-$version+mc$mc.jar"}]$flags}"""

    @Test fun `download links must identify the exact repository tag and Full Minecraft asset`() {
        val prefix = "https://github.com/johnceoskyblock/sparkling-mutuals/releases/download/v4.1.0/"
        val name = "sparkling-mutuals-4.1.0-full+mc26.3.jar"
        fun body(asset: String, manifest: String) = """[{"tag_name":"v4.1.0","assets":[{"name":"$name","browser_download_url":"$asset"},{"name":"build-manifest.json","browser_download_url":"$manifest"}]}]"""
        val valid = ReleaseUpdateChecker.newest(body(prefix+name.replace("+", "%2B"), prefix+"build-manifest.json"), "26.3")!!
        assertEquals(prefix+name, valid.asset.toString())
        assertNotNull(valid.manifest)
        for (url in listOf("https://example.com/$name", prefix.replace("v4.1.0", "v4.2.0")+name,
            prefix+name.replace("26.3", "26.2"), prefix+name+"?download=1")) {
            assertNull(ReleaseUpdateChecker.newest(body(url, prefix+"build-manifest.json"), "26.3")!!.asset)
        }
        assertNull(ReleaseUpdateChecker.newest(body(prefix+name, "https://example.com/build-manifest.json"), "26.3")!!.manifest)
        assertNull(ReleaseUpdateChecker.newest(body(prefix+name, prefix+"build-manifest.json").replace("-full+mc", "+mc"), "26.3"))
        assertNull(ReleaseUpdateChecker.newest("[${row("4.0.0")}]", "26.3")!!.asset)
    }

    @Test fun `update callback runs only for a newer compatible stable release`() {
        var body = "[${row("4.0.0")}]"
        val updates = mutableListOf<String>()
        val checker = ReleaseUpdateChecker("4.0.0", "26.3", { body }, { it() }, onUpdate = { updates.add(it.tag) })
        checker.check()
        body = "[${row("4.1.0")}]"
        checker.check(force = true)
        assertEquals(listOf("v4.1.0"), updates)
    }

    @Test fun `final stable release upgrades the matching installed beta while preview releases remain excluded`() {
        val body = "[${row("4.0.0")},${row("4.1.0-beta.1", flags=",\"prerelease\":true")}]"
        val checker = ReleaseUpdateChecker("4.0.0-beta.1", "26.3", { body }, { it() })
        checker.check()
        assertEquals("Update available", checker.state.label)
        assertEquals("v4.0.0", checker.state.release?.tag)
    }

    @Test fun `version precedence compares preview identifiers numerically and ignores build metadata`() {
        assertTrue(ReleaseUpdateChecker.compareVersions("4.0.0", "4.0.0-beta.1")!! > 0)
        assertTrue(ReleaseUpdateChecker.compareVersions("4.0.0-beta.1", "4.0.0")!! < 0)
        assertTrue(ReleaseUpdateChecker.compareVersions("4.0.0-beta.11", "4.0.0-beta.2")!! > 0)
        assertEquals(0, ReleaseUpdateChecker.compareVersions("4.0.0-beta.1+mc26.3", "v4.0.0-beta.1+other"))
        assertEquals(0, ReleaseUpdateChecker.compareVersions("4.0.0+mc26.3", "v4.0.0+other"))
    }

    @Test fun `new release replaces current status without reopening settings and manual check bypasses TTL`() {
        var now = 0L
        var body = "[${row("4.0.0")}]"
        val tasks = mutableListOf<() -> Unit>()
        val checker = ReleaseUpdateChecker("4.0.0", "26.3", { body }, { tasks.add(it) }, { now })
        checker.check(); checker.check(force = true)
        assertEquals(1, tasks.size)
        tasks.removeAt(0)()
        assertEquals("Up to Date", checker.state.label)
        body = "[${row("4.0.1")}]"
        now = 299_999
        checker.check(); assertTrue(tasks.isEmpty())
        now++
        checker.check(); tasks.removeAt(0)()
        assertEquals("Update available", checker.state.label)
        assertEquals("v4.0.1", checker.state.release?.tag)
        body = "[${row("4.1.0")}]"
        checker.check(force = true); tasks.removeAt(0)()
        assertEquals("v4.1.0", checker.state.release?.tag)
    }

    @Test fun `failed refresh cannot leave up to date status and retries after one minute`() {
        var now = 0L
        var fail = false
        var calls = 0
        val checker = ReleaseUpdateChecker("4.0.0", "26.3", {
            calls++; if (fail) error("HTTP failure") else "[${row("4.0.0")}]"
        }, { it() }, { now })
        checker.check(); fail = true
        checker.check(force = true)
        assertEquals("Couldn't check", checker.state.label)
        now = 59_999; checker.check(); assertEquals(2, calls)
        fail = false; now++; checker.check()
        assertEquals(3, calls); assertEquals("Up to Date", checker.state.label)
    }

    @Test fun `release selection rejects drafts previews missing targets malformed tags and sorts numerically`() {
        val body = "[${row("3.10.0")},${row("3.9.9")},${row("5.0.0",flags=",\"draft\":true")}," +
            "${row("6.0.0",flags=",\"prerelease\":true")},${row("7.0.0","26.2")},${row("invalid")}]"
        assertEquals("v3.10.0", ReleaseUpdateChecker.newest(body,"26.3")?.tag)
        assertNull(ReleaseUpdateChecker.newest("[${row("4.0.0","26.2")}]","26.3"))
        assertTrue(ReleaseUpdateChecker.compareVersions("v4.0.0","3.6.4")!! > 0)
        assertEquals(0,ReleaseUpdateChecker.compareVersions("v4.0.0","4.0.0+mc26.3"))
    }
}
