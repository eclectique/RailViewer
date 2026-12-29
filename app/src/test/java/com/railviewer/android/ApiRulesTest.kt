package com.railviewer.android

import org.junit.Assert.*
import org.junit.Test

class ApiRulesTest {
    @Test fun trimsOuterWhitespaceWithoutChangingCredentialContents() {
        val credentials = ApiRules.credentials("acme.testrail.com", " Person+test@example.test ", " AbC+/-_123= ")
        assertEquals("Person+test@example.test", credentials.email)
        assertEquals("AbC+/-_123=", credentials.key)
        assertEquals("Credentials(redacted)", credentials.toString())
    }
    @Test fun rejectsInvisiblePasteCharactersBeforeSending() {
        listOf("abc\u200Bdef", "abc\ndef", "abc def", "abc\uFEFFdef").forEach { key ->
            assertThrows(IllegalArgumentException::class.java) { ApiRules.credentials("acme.testrail.com", "person@example.test", key) }
        }
        assertThrows(IllegalArgumentException::class.java) { ApiRules.credentials("acme.testrail.com", "person\u200B@example.test", "key") }
    }
    @Test fun arbitraryServerMessagesNeverReachDiagnostics() {
        val error = ApiFailure.from("get_projects", 401, "application/json", """{"error":"secret-key user@example.test"}""", null)
        val report = error.safeDetails("acme.testrail.com", "0.1.1", 35)
        assertEquals("HTTP_401", error.category)
        assertFalse(report.contains("secret-key"))
        assertFalse(report.contains("user@example.test"))
    }
    @Test fun normalizesCloudAddressesAndBrowserLinks() {
        assertEquals("https://acme.testrail.com", ApiRules.normalizeSite(" acme.testrail.com "))
        assertEquals("https://acme.testrail.io", ApiRules.normalizeSite("https://ACME.testrail.io/index.php?/projects/overview/1"))
    }
    @Test fun rejectsInsecureOrMisleadingHosts() {
        listOf("http://acme.testrail.com", "https://testrail.com.attacker.test", "https://acme.testrail.com@attacker.test",
            "https://attacker@acme.testrail.com", "https://acme.testrail.com:8080", "https://testrail.com", "https://acme.testrail.com/other/path").forEach {
            assertThrows(IllegalArgumentException::class.java) { ApiRules.normalizeSite(it) }
        }
    }
    @Test fun onlyAllowsKnownReadEndpoints() {
        listOf("get_projects", "get_statuses", "get_runs/123", "get_cases/42&suite_id=7", "get_results/9", "get_users/3").forEach(ApiRules::validateEndpoint)
        listOf("add_result/1", "delete_case/1", "https://attacker.test", "get_cases/1&url=https://attacker.test", "get_case/0", "get_case/-1", "get_cases/1&suite_id=1&foo=2").forEach {
            assertThrows(IllegalArgumentException::class.java) { ApiRules.validateEndpoint(it) }
        }
    }
    @Test fun parsesLegacyArrayWithoutInventingPages() {
        val page = ApiRules.parsePage("""[{"id":1,"name":"Mobile"}]""", "projects")
        assertEquals("Mobile", page.items.single().title)
        assertNull(page.nextOffset)
    }
    @Test fun parsesPaginationWithoutFollowingServerUrls() {
        val page = ApiRules.parsePage("""{"offset":0,"projects":[{"id":1,"name":"Mobile"}],"_links":{"next":"/api/v2/get_projects&offset=250&limit=250"}}""", "projects")
        assertEquals(250, page.nextOffset)
    }
    @Test fun recognizesLastPage() {
        assertNull(ApiRules.parsePage("""{"offset":250,"projects":[],"_links":{"next":null}}""", "projects").nextOffset)
    }
    @Test fun refusesRepeatedOrMalformedPagination() {
        listOf("/api/v2/get_projects&offset=0", "/api/v2/get_projects").forEach { next ->
            assertThrows(IllegalArgumentException::class.java) {
                ApiRules.parsePage("""{"offset":0,"projects":[],"_links":{"next":"$next"}}""", "projects")
            }
        }
    }
    @Test fun rejectsWrongResponseShape() {
        assertThrows(Exception::class.java) { ApiRules.parsePage("<html>Sign in</html>", "projects") }
        assertThrows(Exception::class.java) { ApiRules.parsePage("""{"error":"API disabled"}""", "projects") }
    }
    @Test fun showsUsefulSafeErrors() {
        assertTrue(ApiRules.errorMessage(401, null).contains("API key"))
        assertTrue(ApiRules.errorMessage(403, null).contains("permissions"))
        assertTrue(ApiRules.errorMessage(429, "120").contains("120 seconds"))
        assertTrue(ApiRules.errorMessage(429, "unexpected").contains("60 seconds"))
        assertTrue(ApiRules.errorMessage(302, null).contains("redirected"))
    }
}
