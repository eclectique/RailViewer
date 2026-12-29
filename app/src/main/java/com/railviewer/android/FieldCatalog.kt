package com.railviewer.android

import org.json.JSONArray
import org.json.JSONObject

data class FieldDefinition(val key: String, val label: String, val type: Int,
    val options: Map<String, String> = emptyMap(), val required: Boolean = false, val order: Int = 0) {
    fun display(value: Any?): String {
        if (value == null || value == JSONObject.NULL) return "None"
        if (value is JSONArray) return (0 until value.length()).joinToString(", ") { display(value.get(it)) }.ifBlank { "None" }
        if (type == 5) return if (value == true || value.toString() == "1") "Yes" else "No"
        return options[value.toString()] ?: value.toString().ifBlank { "None" }
    }
    companion object {
        fun parse(json: JSONObject, project: Int): FieldDefinition? {
            if (json.has("is_active") && !json.optBoolean("is_active", true)) return null
            val configs = when (val raw = json.opt("configs")) {
                is JSONArray -> raw
                is String -> runCatching { JSONArray(raw) }.getOrNull()
                else -> null
            }
            val candidates = configs?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i) } }.orEmpty()
            val selected = candidates.firstOrNull { config ->
                val ids = config.optJSONObject("context")?.opt("project_ids")
                when (ids) {
                    is JSONArray -> (0 until ids.length()).any { ids.optInt(it) == project }
                    is String -> ids.split(',').any { it.trim().toIntOrNull() == project }
                    else -> false
                }
            } ?: candidates.firstOrNull { it.optJSONObject("context")?.optBoolean("is_global") == true }
            if (candidates.isNotEmpty() && selected == null) return null
            val options = selected?.optJSONObject("options")
            val values = options?.text("items").orEmpty().lines().mapNotNull { line ->
                val split = line.indexOf(',')
                if (split < 0) null else line.substring(0, split).trim() to line.substring(split + 1).trim()
            }.toMap()
            val key = json.text("system_name").ifBlank { "custom_${json.text("name")}" }
            return FieldDefinition(key, json.text("label").ifBlank { key }, json.optInt("type_id"), values,
                options?.optBoolean("is_required") == true, json.optInt("display_order"))
        }
    }
}

data class FieldCatalog(val types: Map<Int, String> = emptyMap(), val priorities: Map<Int, String> = emptyMap(),
    val users: Map<Int, String> = emptyMap(), val cases: List<JSONObject> = emptyList(), val results: List<JSONObject> = emptyList()) {
    fun caseFields(project: Int) = definitions(cases, project)
    fun resultFields(project: Int) = definitions(results, project)
    /** User fields (type 7) carry no options of their own; their values are workspace user IDs. */
    private fun definitions(fields: List<JSONObject>, project: Int) = fields.mapNotNull { FieldDefinition.parse(it, project) }
        .map { if (it.type == 7 && it.options.isEmpty()) it.copy(options = users.mapKeys { user -> user.key.toString() }) else it }
        .sortedBy { it.order }
}

enum class EditKind { RESULT, CASE, RUN }
data class EditForm(val kind: EditKind, val id: Int, val original: JSONObject,
    val fields: List<FieldDefinition>, val values: Map<String, String>, val saving: Boolean = false,
    val error: String? = null, val uncertain: Boolean = false, val initialValues: Map<String, String> = values)

internal fun editPayload(form: EditForm): JSONObject {
    val payload = JSONObject()
    for (field in form.fields) {
        val raw = form.values[field.key].orEmpty()
        val old = form.initialValues[field.key].orEmpty()
        if (form.kind != EditKind.RESULT && raw == old) continue
        if (field.required && field.type != 5) require(raw.isNotBlank()) { "${field.label} is required." }
        if (form.kind == EditKind.RESULT && raw.isBlank()) continue
        val value: Any = when (field.type) {
            2, 6, 7, 9 -> if (raw.isBlank()) JSONObject.NULL else raw.toIntOrNull() ?: error("${field.label} must be a number.")
            5 -> raw == "true" || raw == "1"
            10, 11, 12 -> if (raw.isBlank()) JSONArray() else runCatching { JSONArray(raw) }.getOrElse { error("Check the values for ${field.label}.") }
            else -> raw
        }
        payload.put(field.key, value)
    }
    if (form.kind == EditKind.RESULT) require(payload.has("status_id") || payload.text("comment").isNotBlank()) { "Select a status or enter a comment." }
    require(payload.length() > 0) { "No changes to save." }
    return payload
}
