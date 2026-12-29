package com.railviewer.android

import org.json.JSONObject

class DemoSource : RailSource {
    private fun item(json: String) = RailItem(JSONObject(json))
    private val changedCases = mutableMapOf<Int, JSONObject>()
    private val changedRuns = mutableMapOf<Int, JSONObject>()
    private val addedResults = mutableMapOf<Int, MutableList<RailItem>>()
    private val testStatuses = mutableMapOf<Int, Int>()
    override suspend fun page(endpoint: String, collection: String, offset: Int): RailPage {
        val base = basePage(endpoint.substringBefore('&'), collection, offset)
        if (endpoint.startsWith("get_results")) return RailPage(addedResults[endpoint.substringAfterLast('/').toIntOrNull()].orEmpty().reversed() + base.items)
        return base.copy(items = base.items.map { item ->
            val changed = when {
                endpoint.startsWith("get_cases") -> changedCases[item.id]
                endpoint.startsWith("get_tests") -> changedCases[item.json.optInt("case_id")]
                endpoint.startsWith("get_runs") -> changedRuns[item.id]
                else -> null
            }
            val json = JSONObject(item.json.toString())
            changed?.keys()?.forEach { key -> if (key != "id") json.put(key, changed.get(key)) }
            if (endpoint.startsWith("get_tests")) testStatuses[item.id]?.let { json.put("status_id", it) }
            if (endpoint.startsWith("get_runs")) putCounts(json, item.id)
            if (endpoint.startsWith("get_plans")) if (item.id == 22) putCounts(json, 13) else putCounts(json, 11, 12, 13)
            RailItem(json)
        }.filter { item -> endpoint.split('&').drop(1).all { filter ->
            when (filter.substringBefore('=')) {
                "updated_after" -> item.json.optLong("updated_on") > filter.substringAfter('=').toLong()
                "created_after" -> item.json.optLong("created_on") > filter.substringAfter('=').toLong()
                else -> true
            }
        } })
    }
    /** Run totals follow the statuses of the demo tests, including results added in this session. */
    private fun putCounts(json: JSONObject, vararg runs: Int) {
        val statuses = runs.flatMap { basePage("get_tests/$it", "tests", 0).items }.map { testStatuses[it.id] ?: it.status }
        defaultStatusNames.forEach { (id, name) -> json.put("${name}_count", statuses.count { it == id }) }
    }
    private fun basePage(endpoint: String, collection: String, offset: Int): RailPage = RailPage(when {
        endpoint == "get_case_types" -> listOf(item("""{"id":1,"name":"Functionality"}"""))
        endpoint == "get_priorities" -> listOf(item("""{"id":2,"name":"2 - Medium"}"""), item("""{"id":3,"name":"3 - High"}"""))
        endpoint == "get_users" -> listOf(item("""{"id":1,"name":"Demo tester"}"""))
        endpoint == "get_case_fields" -> listOf(item("""{"id":1,"system_name":"custom_automation_status","label":"Automation status","type_id":6,"configs":[{"context":{"is_global":true},"options":{"items":"1, Automated\n2, Manual"}}]}"""))
        endpoint == "get_result_fields" -> emptyList()
        endpoint == "get_projects" -> listOf(
            item("""{"id":1,"name":"Mobile experience","announcement":"A smoother journey, on every device.","suite_mode":1}"""),
            item("""{"id":2,"name":"Commerce platform","announcement":"Confident releases for checkout and payments.","suite_mode":3}"""),
            item("""{"id":3,"name":"Public API","announcement":"Reliable connections. Better integrations.","suite_mode":1}"""))
        endpoint == "get_statuses" -> listOf(1 to "Passed", 2 to "Blocked", 3 to "Untested", 4 to "Retest", 5 to "Failed").map {
            RailItem(JSONObject().put("id", it.first).put("label", it.second))
        }
        endpoint.startsWith("get_runs") -> listOf(
            item("""{"id":11,"name":"Release 2.8 · Smoke tests","description":"The essentials, ready for release.","passed_count":2,"failed_count":1,"blocked_count":1,"untested_count":1,"retest_count":1,"is_completed":false}"""),
            item("""{"id":12,"name":"Android · Regression","description":"Core flows across Android devices.","passed_count":4,"failed_count":0,"blocked_count":0,"untested_count":1,"retest_count":1,"is_completed":false}"""),
            item("""{"id":13,"name":"Accessibility review","description":"An experience for everyone.","passed_count":6,"failed_count":0,"blocked_count":0,"untested_count":0,"retest_count":0,"is_completed":true,"completed_on":1793836800}"""))
        endpoint.startsWith("get_plans") -> listOf(
            item("""{"id":21,"name":"November release","description":"Release readiness across platforms.","passed_count":12,"failed_count":1,"blocked_count":1,"untested_count":2,"retest_count":2}"""),
            item("""{"id":22,"name":"October release","is_completed":true,"completed_on":1793836800,"passed_count":6}"""))
        endpoint.startsWith("get_suites") -> listOf(item("""{"id":31,"name":"Checkout & payments","description":"From basket to confirmation."}"""))
        endpoint.startsWith("get_sections") -> listOf(
            item("""{"id":10,"name":"Mobile app","parent_id":null,"display_order":1}"""),
            item("""{"id":20,"name":"User Profile","parent_id":10,"display_order":1}"""),
            item("""{"id":30,"name":"Checkout","parent_id":10,"display_order":2}"""),
            item("""{"id":40,"name":"Accessibility","parent_id":null,"display_order":2}"""))
        endpoint.startsWith("get_cases") || endpoint.startsWith("get_tests") -> listOf(
            "Sign in with a valid account", "Reset a forgotten password", "Keep the basket after reopening", "Complete checkout with a saved card", "Browse with a screen reader", "Show a helpful offline message"
        ).mapIndexed { index, title ->
            RailItem(JSONObject().put("id", if (collection == "tests") index + 101 + (endpoint.substringAfterLast('/').toInt() - 11) * 10 else index + 201)
                .put("case_id", index + 201).put("title", title).put("status_id", when (endpoint) { "get_tests/13" -> 1; "get_tests/12" -> listOf(1, 1, 1, 1, 3, 4)[index]; else -> listOf(1, 5, 1, 2, 3, 4)[index] })
                .put("section_id", listOf(20,20,30,30,40,40)[index]).put("display_order", index + 1)
                .put("created_by", 1).put("updated_by", 1).put("created_on", 1793836800L + index * 86400).put("updated_on", 1793836800L + index * 86400)
                .put("refs", "DEMO-${index + 1}").put("type_id", 1).put("custom_automation_status", if (index == 1) 2 else 1).put("priority_id", if (index == 1) 3 else 2).put("custom_preconds", "Use a test account on the staging environment.")
                .put("custom_steps_separated", org.json.JSONArray("""[{"content":"Open the app and navigate to the relevant screen.","expected":"The screen loads and all controls are accessible."},{"content":"Complete the flow using valid test data.","expected":"A confirmation appears and the new state is saved."}]""")))
        }
        endpoint.startsWith("get_results") -> listOf(item("""{"id":301,"status_id":1,"created_on":1793836800,"comment":"Verified on a Pixel device. The flow completed successfully.","version":"2.8.0","elapsed":"42s"}"""))
        else -> emptyList()
    })
    override suspend fun write(endpoint: String, payload: JSONObject): JSONObject {
        ApiRules.validateWriteEndpoint(endpoint)
        val id = endpoint.substringAfterLast('/').toInt()
        return when {
            endpoint.startsWith("update_case") -> JSONObject(detail("get_case/$id").toString()).apply {
                payload.keys().forEach { put(it, payload.get(it)) }; put("updated_on", System.currentTimeMillis() / 1000); changedCases[id] = this
            }
            endpoint.startsWith("update_run") -> JSONObject(detail("get_run/$id").toString()).apply {
                payload.keys().forEach { put(it, payload.get(it)) }; changedRuns[id] = this
            }
            else -> JSONObject(payload.toString()).apply {
                put("id", 1000 + addedResults.values.sumOf { it.size })
                put("created_on", System.currentTimeMillis() / 1000)
                put("test_id", id)
                // Like TestRail, a comment without a status has a null status and leaves the test as it was.
                if (has("status_id")) testStatuses[id] = optInt("status_id") else put("status_id", JSONObject.NULL)
                addedResults.getOrPut(id) { mutableListOf() }.add(RailItem(this))
            }
        }
    }
    override suspend fun detail(endpoint: String): JSONObject = when {
        endpoint.startsWith("get_run/") -> page("get_runs/1", "runs").items.first { it.id == endpoint.substringAfterLast('/').toInt() }.json
        endpoint.startsWith("get_plan") -> {
            val id = endpoint.substringAfterLast('/').toInt()
            val plan = JSONObject(page("get_plans/1", "plans").items.first { it.id == id }.json.toString())
            val runs = page("get_runs/1", "runs").items.filter { id != 22 || it.id == 13 }
            plan.put("entries", org.json.JSONArray().put(JSONObject().put("id", "mobile").put("name", "Mobile configurations")
                .put("runs", org.json.JSONArray(runs.map { it.json }))))
        }
        else -> page("get_cases/1", "cases").items.firstOrNull { it.id == endpoint.substringAfterLast('/').toIntOrNull() }?.json
            ?: page("get_cases/1", "cases").items.first().json
    }
}
