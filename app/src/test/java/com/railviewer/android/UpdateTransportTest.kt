package com.railviewer.android

import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.InetAddress
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** The release file is only as trustworthy as its address, hash and size, so all of them are checked over real TLS sockets. */
class UpdateTransportTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private val bytes = ByteArray(100_000) { (it % 251).toByte() }
    private val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private val address = "https://github.com/eclectique/RailViewer/releases/download/v9.1.0/Rail-Viewer-Android-v9.1.0.apk"
    private val release = AppRelease("9.1.0", address, bytes.size.toLong(), hash, "")

    @Before fun start() {
        val certificate = HeldCertificate.Builder().commonName("github.com").addSubjectAlternativeName("github.com")
            .addSubjectAlternativeName("*.githubusercontent.com").addSubjectAlternativeName("api.github.com").addSubjectAlternativeName("example.org").build()
        val trusted = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory(), false); start() }
        client = RailApi.defaultClient.newBuilder().sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager)
            .dns(object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1")) })
            .addInterceptor { chain ->
                val url = chain.request().url
                chain.proceed(chain.request().newBuilder().header("X-Host", url.host).url(url.newBuilder().port(server.port).build()).build())
                    // The answer has to look as if it came from the address that was asked for.
                    .newBuilder().request(chain.request()).build()
            }.build()
    }
    @After fun stop() = server.shutdown()

    private fun published(change: JSONObject.() -> Unit = {}, asset: JSONObject.() -> Unit = {}) = JSONObject()
        .put("tag_name", "v9.1.0").put("draft", false).put("prerelease", false).put("body", "- Faster\n\nSHA-256: `$hash`")
        .put("assets", JSONArray().put(JSONObject().put("name", "Rail-Viewer-Android-v9.1.0.apk").put("size", bytes.size)
            .put("digest", "sha256:$hash").put("browser_download_url", address).apply(asset))).apply(change).toString()
    private fun file() = MockResponse().setBody(Buffer().write(bytes))
    private fun redirect(to: String) = MockResponse().setResponseCode(302).setHeader("Location", to)
    private fun download() = folder.newFile().also { target -> runBlocking { GitHubReleases(client).download(release, target) {} } }

    @Test fun asksForTheLatestReleaseWithoutAnyAccountData() = runBlocking {
        server.enqueue(MockResponse().setBody(published()))
        assertEquals(release.copy(notes = "- Faster\n\nSHA-256: `$hash`"), GitHubReleases(client).latest())
        val request = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("/repositories/1516834294/releases/latest", request.path)
        assertEquals("api.github.com", request.getHeader("X-Host"))
        assertEquals("RailViewer/${BuildConfig.VERSION_NAME}", request.getHeader("User-Agent"))
        assertNull(request.getHeader("Authorization"))
        assertNull(request.getHeader("Cookie"))
    }
    @Test fun failedAnswersAreExplained() {
        listOf(403 to "limiting", 429 to "limiting", 404 to "No release", 500 to "HTTP 500").forEach { (code, text) ->
            server.enqueue(MockResponse().setResponseCode(code))
            val error = assertThrows(UpdateException::class.java) { runBlocking { GitHubReleases(client).latest() } }
            assertTrue(error.message, text in error.message.orEmpty())
        }
        server.enqueue(MockResponse().setBody("<html>"))
        assertThrows(UpdateException::class.java) { runBlocking { GitHubReleases(client).latest() } }
    }
    @Test fun downloadsThroughGitHubsOwnRedirect() {
        server.enqueue(redirect("https://release-assets.githubusercontent.com/file?token=1"))
        server.enqueue(file())
        assertArrayEquals(bytes, download().readBytes())
        assertEquals("github.com", server.takeRequest().getHeader("X-Host"))
        assertEquals("release-assets.githubusercontent.com", server.takeRequest().getHeader("X-Host"))
    }
    @Test fun redirectsElsewhereAreNotFollowed() {
        listOf("https://example.org/app.apk", "http://github.com/app.apk", "https://github.com:8443/app.apk").forEach { target ->
            val before = server.requestCount
            server.enqueue(redirect(target))
            assertThrows(target, UpdateException::class.java) { download() }
            assertEquals(target, before + 1, server.requestCount)
        }
    }
    @Test fun endlessRedirectsStop() {
        repeat(5) { server.enqueue(redirect(address)) }
        assertThrows(IOException::class.java) { download() }
        assertEquals(5, server.requestCount)
    }
    @Test fun changedShortenedOrLongerFilesAreRefused() {
        val changed = bytes.copyOf().also { it[500] = 99 }
        listOf(changed, bytes.copyOf(bytes.size - 1), bytes + 1).forEach { body ->
            server.enqueue(MockResponse().setBody(Buffer().write(body)))
            val error = assertThrows(UpdateException::class.java) { download() }
            assertTrue(error.message, "does not match" in error.message.orEmpty())
        }
    }

    @Test fun onlyCompleteReleasesOfThisAppAreAccepted() {
        assertNotNull(UpdateRules.parse(published()))
        val refused = mapOf(
            "draft" to published({ put("draft", true) }), "prerelease" to published({ put("prerelease", true) }),
            "tag without version" to published({ put("tag_name", "nightly") }), "file of another version" to published({ put("tag_name", "v9.2.0") }),
            "no files" to published({ put("assets", JSONArray()) }), "no hash" to published(asset = { remove("digest") }),
            "weak hash" to published(asset = { put("digest", "sha1:abc") }), "empty file" to published(asset = { put("size", 0) }),
            "huge file" to published(asset = { put("size", 60L * 1024 * 1024) }),
            "another owner" to published(asset = { put("browser_download_url", address.replace("eclectique", "someone")) }),
            "another host" to published(asset = { put("browser_download_url", address.replace("github.com", "github.com.example.org")) }),
            "not json" to "oops")
        refused.forEach { (reason, body) -> assertNull(reason, UpdateRules.parse(body)) }
    }
    @Test fun versionsCompareAsNumbers() {
        assertTrue(UpdateRules.isNewer("0.10.0", "0.9.9"))
        assertTrue(UpdateRules.isNewer("1.0.0", "0.99.99"))
        assertFalse(UpdateRules.isNewer("0.5.0", "0.5.0"))
        assertFalse(UpdateRules.isNewer("0.4.10", "0.5.0"))
    }
    @Test fun lookalikeHostsAreNotTrusted() {
        listOf("https://github.com/a", "https://objects.githubusercontent.com/a").forEach { assertTrue(it, UpdateRules.trusted(it.toHttpUrl())) }
        listOf("https://evilgithubusercontent.com/a", "https://github.com.example.org/a", "https://user@github.com/a", "http://github.com/a")
            .forEach { assertFalse(it, UpdateRules.trusted(it.toHttpUrl())) }
    }
    @Test fun savedReleaseIsCheckedAgainWhenRead() {
        assertEquals(release, AppRelease.fromJson(release.toJson()))
        assertNull(AppRelease.fromJson(release.copy(url = "https://example.org/app.apk").toJson()))
        assertNull(AppRelease.fromJson("{}"))
    }
    @Test fun notesReadAsPlainText() = assertEquals("New\n• Bold and code\n• Second",
        UpdateRules.readableNotes("## New\n\n- **Bold** and `code`\n- Second\n\nSHA-256: `$hash`"))

    @Test fun onlyANewerBuildWithTheSameKeyIsInstalled() {
        val own = PackageFacts("com.railviewer.android", 10, "0.5.0", setOf("key"))
        val good = PackageFacts("com.railviewer.android", 11, "9.1.0", setOf("key"))
        assertNull(UpdatePackage.problem(release, good, own))
        listOf("not a valid app" to null, "different app" to good.copy(name = "other"), "different key" to good.copy(signers = setOf("other")),
            "different key" to good.copy(signers = emptySet()), "announced version" to good.copy(versionCode = 10), "announced version" to good.copy(versionName = "9.0.0"))
            .forEach { (text, facts) -> assertTrue(text, text in UpdatePackage.problem(release, facts, own).orEmpty()) }
        assertTrue("different key" in UpdatePackage.problem(release, good.copy(signers = emptySet()), own.copy(signers = emptySet())).orEmpty())
    }
}
