package com.railviewer.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Private, encrypted, non-backed-up data. A corrupt cache is disposable, never a sync checkpoint. */
internal class DeviceCache(context: Context, private val suppliedKey: (() -> SecretKey)? = null) {
    private val directory = File(context.noBackupFilesDir, "case-cache-v1")
    private val closed = mutableSetOf<String>()
    fun open(account: String) = synchronized(closed) { closed.remove(account); Unit }
    /** Deletes an account's data for good: a write that is still running must not bring it back. */
    fun close(account: String) = synchronized(closed) { closed.add(account); clear(account) }
    private fun key(): SecretKey {
        suppliedKey?.let { return it() }
        val alias = "railviewer.cache.v1"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private fun file(account: String, scope: String): AtomicFile {
        require(account.matches(Regex("[a-f0-9]{64}")) && scope.matches(Regex("[a-z0-9-]+")))
        return AtomicFile(File(directory, "$account-$scope.enc"))
    }
    fun read(account: String, scope: String): JSONObject? = runCatching {
        val target = file(account, scope)
        if (!target.baseFile.exists()) return null
        val bytes = target.readFully()
        require(bytes.size > 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            updateAAD("$account/$scope".toByteArray())
        }
        JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
    }.getOrNull()
    fun write(account: String, scope: String, value: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key()); updateAAD("$account/$scope".toByteArray())
        }
        val encrypted = cipher.doFinal(value.toString().toByteArray(Charsets.UTF_8))
        val target = file(account, scope)
        synchronized(closed) {
            if (account in closed) return
            directory.mkdirs()
            val stream = target.startWrite()
            try { stream.write(cipher.iv); stream.write(encrypted); target.finishWrite(stream) }
            catch (e: Exception) { target.failWrite(stream); throw e }
        }
    }
    fun clear(account: String) {
        require(account.matches(Regex("[a-f0-9]{64}")))
        directory.listFiles()?.filter { it.name.startsWith("$account-") }?.forEach { it.delete() }
    }
}

internal data class CaseSnapshot(val items: List<RailItem>, val sections: List<CaseSection>, val updated: Long, val created: Long) {
    fun json() = JSONObject().put("items", JSONArray(items.map { it.json }))
        .put("sections", JSONArray(sections.map { JSONObject().put("id", it.id).put("name", it.name).put("parent_id", it.parent).put("display_order", it.order) }))
        .put("updated", updated).put("created", created)
    companion object {
        fun from(json: JSONObject) = CaseSnapshot(json.getJSONArray("items").items(), json.getJSONArray("sections").items().map(CaseSection::from), json.getLong("updated"), json.getLong("created"))
    }
}

/** Watermarks come from server records, not the phone clock. Overlap covers equal-second edits. */
internal suspend fun syncCases(api: RailSource, project: Int, suite: Int, previous: CaseSnapshot?,
    onPage: (List<RailItem>, Int?) -> Unit = { _, _ -> }): CaseSnapshot {
    val endpoint = "get_cases/$project" + if (suite > 0) "&suite_id=$suite" else ""
    val changes = mutableListOf<RailItem>()
    if (previous == null) {
        allPages(api, endpoint, "cases") { page -> changes += page.items; onPage(changes.distinctBy { it.id }, page.nextOffset) }
    } else {
        // Two requests implement OR: updated existing cases plus newly created cases.
        allPages(api, "$endpoint&updated_after=${(previous.updated - 2).coerceAtLeast(0)}", "cases") { changes += it.items }
        allPages(api, "$endpoint&created_after=${(previous.created - 2).coerceAtLeast(0)}", "cases") { changes += it.items }
    }
    val merged = linkedMapOf<Int, RailItem>()
    previous?.items?.forEach { merged[it.id] = it }
    changes.sortedBy { it.json.optLong("updated_on") }.forEach { item ->
        if (item.json.optInt("is_deleted") == 1 || item.json.optBoolean("is_deleted")) merged.remove(item.id) else merged[item.id] = item
    }
    return CaseSnapshot(merged.values.toList(), previous?.sections.orEmpty(),
        maxOf(previous?.updated ?: 0, changes.maxOfOrNull { it.json.optLong("updated_on", it.json.optLong("created_on")) } ?: 0),
        maxOf(previous?.created ?: 0, changes.maxOfOrNull { it.json.optLong("created_on") } ?: 0))
}

/** Without a server revision, only immutable closed runs can safely reuse their test snapshot. */
internal fun sameRunRevision(old: JSONObject, fresh: JSONObject): Boolean {
    val closed = old.optBoolean("is_completed") && fresh.optBoolean("is_completed")
    val revision = old.optLong("updated_on") > 0 && old.optLong("updated_on") == fresh.optLong("updated_on")
    if (!closed && !revision) return false
    val keys = (old.keys().asSequence().toSet() + fresh.keys().asSequence().toSet()).filter { it.endsWith("_count") || it in setOf("is_completed", "include_all", "suite_id", "updated_on") }
    return keys.all { old.opt(it)?.toString() == fresh.opt(it)?.toString() }
}
