package com.railviewer.android

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** Device-local view preferences. Scope keys contain only the existing account hash and IDs. */
internal class CaseBrowseStore(private val preferences: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("case_browser_preferences", Context.MODE_PRIVATE))

    fun read(account: String, project: Int, suite: Int): CaseBrowseOptions = runCatching {
        preferences.getString(scope(account, project, suite), null)?.let(::decodeCaseBrowseOptions) ?: CaseBrowseOptions()
    }.getOrDefault(CaseBrowseOptions())

    fun write(account: String, project: Int, suite: Int, options: CaseBrowseOptions) {
        // apply updates memory immediately and queues the disk write; Android drains these writes on stop.
        preferences.edit().putString(scope(account, project, suite), encodeCaseBrowseOptions(options)).apply()
    }

    private fun scope(account: String, project: Int, suite: Int): String {
        require(account == "demo" || account.matches(Regex("[0-9a-f]{64}")))
        require(project >= 0 && suite >= 0)
        return "v1.$account.$project.$suite"
    }
}

internal fun encodeCaseBrowseOptions(options: CaseBrowseOptions): String = JSONObject().apply {
    put("version", 1)
    put("query", options.query)
    put("folder", options.folder ?: JSONObject.NULL)
    put("includeChildren", options.includeChildren)
    put("choices", JSONObject().apply { options.choices.forEach { (field, values) -> put(field, JSONArray(values.toList())) } })
    put("references", options.references)
    put("createdFrom", options.createdFrom)
    put("createdTo", options.createdTo)
    put("updatedFrom", options.updatedFrom)
    put("updatedTo", options.updatedTo)
    put("sort", options.sort)
    put("descending", options.descending)
    put("collapsedFolders", JSONArray(options.collapsedFolders.toList()))
    put("collapsedGroups", JSONArray(options.collapsedGroups.toList()))
    put("showFolders", options.showFolders)
}.toString()

/** Reject malformed fields before they can reach date parsing or filtering in Compose. */
internal fun decodeCaseBrowseOptions(encoded: String): CaseBrowseOptions = runCatching {
    val json = JSONObject(encoded)
    require(json.getInt("version") == 1)
    fun string(name: String, default: String = ""): String = if (!json.has(name)) default else json.get(name).let {
        require(it is String); it
    }
    fun boolean(name: String, default: Boolean): Boolean = if (!json.has(name)) default else json.get(name).let {
        require(it is Boolean); it
    }
    fun ids(name: String, allowZero: Boolean = false): Set<Int> {
        if (!json.has(name)) return emptySet()
        val values = json.getJSONArray(name)
        return (0 until values.length()).map { index ->
            val id = values.get(index)
            require(id is Int && id >= if (allowZero) 0 else 1)
            id
        }.toSet()
    }
    val folder = if (!json.has("folder") || json.isNull("folder")) null else json.get("folder").let {
        require(it is Int && it > 0); it
    }
    val choices = mutableMapOf<String, Set<String>>()
    if (json.has("choices")) {
        val fields = json.getJSONObject("choices")
        fields.keys().forEach { field ->
            val values = fields.getJSONArray(field)
            choices[field] = (0 until values.length()).map { index ->
                values.get(index).let { require(it is String); it }
            }.toSet()
        }
    }
    CaseBrowseOptions(
        query = string("query"), folder = folder, includeChildren = boolean("includeChildren", true),
        choices = choices, references = string("references"),
        createdFrom = string("createdFrom"), createdTo = string("createdTo"),
        updatedFrom = string("updatedFrom"), updatedTo = string("updatedTo"),
        sort = string("sort", "section"), descending = boolean("descending", false),
        collapsedFolders = ids("collapsedFolders"), collapsedGroups = ids("collapsedGroups", allowZero = true),
        showFolders = boolean("showFolders", true)
    ).also { require(dateRangeError(it) == null) }
}.getOrDefault(CaseBrowseOptions())
