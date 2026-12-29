package com.railviewer.android

import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/** Real TLS sockets: inspect the request received by the server, not a mock connection object. */
class RailTransportTest {
    private lateinit var server: MockWebServer
    private lateinit var trusted: HandshakeCertificates
    private val credentials = Credentials("example.testrail.com", "tést+mobile@example.test", "fixture-key-ONLY")

    @Before fun start() {
        val certificate = HeldCertificate.Builder().commonName("example.testrail.com")
            .addSubjectAlternativeName("example.testrail.com").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        trusted = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false); start() }
    }
    @After fun stop() { server.shutdown() }
    private fun client(trustFixture: Boolean = true): OkHttpClient {
        val builder = RailApi.defaultClient.newBuilder().callTimeout(5, TimeUnit.SECONDS)
            .dns(object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1")) })
            // Test-only routing preserves the hostname and TLS hostname verification.
            .addInterceptor { chain -> chain.proceed(chain.request().newBuilder()
                .url(chain.request().url.newBuilder().port(server.port).build()).build()) }
        if (trustFixture) builder.sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager)
        return builder.build()
    }
    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code)
        .setHeader("Content-Type", "application/json").setBody(body)

    @Test fun sendsExactAuthenticationOnTheFirstBodylessHttpsGet() = runBlocking {
        server.enqueue(json("""[{"id":1,"name":"Mobile"}]"""))
        val page = RailApi(credentials, client()).page("get_projects", "projects")
        assertEquals("Mobile", page.items.single().title)
        val received = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("GET", received.method)
        assertEquals("/index.php?/api/v2/get_projects&limit=250&offset=0", received.path)
        assertEquals(0L, received.bodySize)
        val expected = "Basic " + Base64.getEncoder().encodeToString("tést+mobile@example.test:fixture-key-ONLY".toByteArray(Charsets.UTF_8))
        assertEquals(listOf(expected), received.headers.values("Authorization"))
        assertEquals("application/json", received.getHeader("Content-Type"))
        assertEquals("application/json", received.getHeader("Accept"))
        assertEquals("RailViewer/${BuildConfig.VERSION_NAME}", received.getHeader("User-Agent"))
        assertNull(received.getHeader("Cookie"))
        assertEquals(1, server.requestCount)
    }
    @Test fun projectsAndStatusesBothAuthenticate() = runBlocking {
        server.enqueue(json("""{"offset":0,"projects":[{"id":1,"name":"Mobile"}],"_links":{"next":null}}"""))
        server.enqueue(json("""[{"id":1,"label":"Passed"}]"""))
        val api = RailApi(credentials, client())
        api.page("get_projects", "projects")
        assertEquals("Passed", api.page("get_statuses", "statuses").items.single().json.text("label"))
        val first = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        val second = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals(first.getHeader("Authorization"), second.getHeader("Authorization"))
        assertEquals("/index.php?/api/v2/get_statuses&limit=250&offset=0", second.path)
    }
    @Test fun authenticationRejectionDoesNotRetryAndProducesRedactedDetails() {
        server.enqueue(json("""{"error":"Authentication failed: invalid or missing user/password or session cookie."}""", 401)
            .setHeader("WWW-Authenticate", "Basic realm=TestRail"))
        val error = assertThrows(RailApiException::class.java) { runBlocking { RailApi(credentials, client()).page("get_projects", "projects") } }
        assertEquals("API_AUTH_REJECTED", error.category)
        assertEquals(1, server.requestCount)
        val details = error.safeDetails(credentials.site, "0.1.1", 35)
        assertTrue(details.contains("HTTP: 401"))
        assertTrue(details.contains("Endpoint: get_projects"))
        assertFalse(details.contains(credentials.email))
        assertFalse(details.contains(credentials.key))
        assertFalse(details.contains("session cookie"))
    }
    @Test fun refusesRedirectWithoutSendingAnotherRequest() {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://other.example.test/private"))
        val error = assertThrows(RailApiException::class.java) { runBlocking { RailApi(credentials, client()).page("get_projects", "projects") } }
        assertEquals(302, error.status)
        assertEquals(1, server.requestCount)
        assertFalse(error.safeDetails(credentials.site, "0.1.1", 35).contains("other.example"))
    }
    @Test fun retainsCertificateValidation() {
        server.enqueue(json("[]"))
        assertThrows(SSLException::class.java) { runBlocking { RailApi(credentials, client(false)).page("get_projects", "projects") } }
        assertEquals(0, server.requestCount)
    }
    @Test fun htmlAuthenticationResponseIsIdentifiedWithoutDisclosure() {
        server.enqueue(MockResponse().setResponseCode(401).setHeader("Content-Type", "text/html").setBody("<html>PRIVATE SERVER DATA</html>"))
        val error = assertThrows(RailApiException::class.java) { runBlocking { RailApi(credentials, client()).page("get_projects", "projects") } }
        assertEquals("NON_API_AUTH_RESPONSE", error.category)
        assertFalse(error.message.orEmpty().contains("PRIVATE"))
        assertFalse(error.safeDetails(credentials.site, "0.1.1", 35).contains("PRIVATE"))
    }
    @Test fun rateLimitIsReportedWithoutRetry() {
        server.enqueue(json("""{"error":"busy"}""", 429).setHeader("Retry-After", "120"))
        val error = assertThrows(RailApiException::class.java) { runBlocking { RailApi(credentials, client()).page("get_projects", "projects") } }
        assertTrue(error.message.orEmpty().contains("120 seconds"))
        assertEquals(1, server.requestCount)
    }
    @Test fun sendsOneAuthenticatedJsonPostWithoutPagination() = runBlocking {
        server.enqueue(json("""{"id":701,"status_id":5}"""))
        val response = RailApi(credentials, client()).write("add_result/101", org.json.JSONObject().put("status_id", 5).put("comment", "Fixture comment"))
        assertEquals(701, response.getInt("id"))
        val received = requireNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        assertEquals("POST", received.method)
        assertEquals("/index.php?/api/v2/add_result/101", received.path)
        assertNotNull(received.getHeader("Authorization"))
        val payload = org.json.JSONObject(received.body.readUtf8())
        assertEquals(5, payload.getInt("status_id"))
        assertEquals("Fixture comment", payload.getString("comment"))
        assertEquals(1, server.requestCount)
    }
    @Test fun writeRejectionDoesNotRetryOrLeakServerData() {
        server.enqueue(json("""{"error":"PRIVATE FIELD DATA"}""", 403))
        val error = assertThrows(RailApiException::class.java) { runBlocking {
            RailApi(credentials, client()).write("update_case/201", org.json.JSONObject().put("title", "Updated"))
        } }
        assertEquals(403, error.status)
        assertFalse(error.message.orEmpty().contains("PRIVATE"))
        assertEquals(1, server.requestCount)
    }
    @Test fun ambiguousWriteDisconnectIsNeverAutomaticallyReplayed() {
        server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST))
        assertThrows(java.io.IOException::class.java) { runBlocking {
            RailApi(credentials, client()).write("add_result/101", org.json.JSONObject().put("comment", "Fixture only"))
        } }
        assertEquals(1, server.requestCount)
    }
    @Test fun rejectsHtmlSuccessPage() {
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html").setBody("<html>Sign in</html>"))
        assertThrows(IllegalArgumentException::class.java) { runBlocking { RailApi(credentials, client()).page("get_projects", "projects") } }
    }
}
