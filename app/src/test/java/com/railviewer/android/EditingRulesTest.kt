package com.railviewer.android

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EditingRulesTest {
    @Test fun onlyAllowsExplicitWriteRoutes() {
        listOf("add_result/1", "update_case/42", "update_run/8").forEach(ApiRules::validateWriteEndpoint)
        listOf("delete_case/1", "close_run/1", "add_result/0", "update_run/1&foo=2", "get_projects", "https://example.test").forEach {
            assertThrows(IllegalArgumentException::class.java) { ApiRules.validateWriteEndpoint(it) }
        }
    }
    @Test fun resolvesProjectSpecificLabelsAndMultiselects() {
        val json = JSONObject("""{"system_name":"custom_case_auto","label":"Automation","type_id":12,"configs":[{"context":{"is_global":true},"options":{"items":"1, Global"}},{"context":{"project_ids":[7]},"options":{"items":"1, Automated\n2, Manual","is_required":true}}]}""")
        val field = requireNotNull(FieldDefinition.parse(json, 7))
        assertEquals("Automated, Manual", field.display(org.json.JSONArray("[1,2]")))
        assertTrue(field.required)
        assertEquals("Global", FieldDefinition.parse(json, 8)!!.display(1))
    }
    @Test fun skipsUnchangedFieldsSoHtmlAndOtherValuesArePreserved() {
        val original = JSONObject().put("title", "Old title").put("custom_steps", "<p><b>Original</b></p>")
        val fields = listOf(FieldDefinition("title", "Title", 1, required = true), FieldDefinition("custom_steps", "Steps", 3))
        val initial = mapOf("title" to "Old title", "custom_steps" to "Original")
        val form = EditForm(EditKind.CASE, 1, original, fields, initial + ("title" to "New title"), initialValues = initial)
        val payload = editPayload(form)
        assertEquals(1, payload.length())
        assertEquals("New title", payload.getString("title"))
        assertFalse(payload.has("custom_steps"))
    }
    @Test fun commentOnlyResultDoesNotInventAStatus() {
        val form = EditForm(EditKind.RESULT, 1, JSONObject(), listOf(FieldDefinition("status_id", "Status", 6), FieldDefinition("comment", "Comment", 3)), mapOf("status_id" to "", "comment" to "Investigation note"))
        val payload = editPayload(form)
        assertEquals("Investigation note", payload.getString("comment"))
        assertFalse(payload.has("status_id"))
    }
    @Test fun userFieldsShowNamesInsteadOfIds() {
        val field = JSONObject("""{"system_name":"custom_owner","label":"Owner","type_id":7,"configs":[{"context":{"is_global":true},"options":{}}]}""")
        val catalog = FieldCatalog(users = mapOf(7 to "Project tester"), cases = listOf(field))
        assertEquals("Project tester", catalog.caseFields(1).single().display(7))
    }
    @Test fun uncheckedRequiredCheckboxDoesNotBlockSaving() {
        val fields = listOf(FieldDefinition("comment", "Comment", 3), FieldDefinition("custom_flag", "Flag", 5, required = true))
        assertFalse(editPayload(EditForm(EditKind.RESULT, 1, JSONObject(), fields, mapOf("comment" to "Note"))).has("custom_flag"))
    }
    @Test fun validatesRequiredFieldsAndSerializesTypedChoices() {
        val fields = listOf(FieldDefinition("title", "Title", 1, required = true), FieldDefinition("priority_id", "Priority", 6))
        val initial = mapOf("title" to "Previous", "priority_id" to "2")
        assertThrows(IllegalArgumentException::class.java) { editPayload(EditForm(EditKind.CASE, 1, JSONObject(), fields, initial + ("title" to ""), initialValues = initial)) }
        val payload = editPayload(EditForm(EditKind.CASE, 1, JSONObject(), fields, initial + ("priority_id" to "3"), initialValues = initial))
        assertEquals(3, payload.getInt("priority_id"))
    }
}
