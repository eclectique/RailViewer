package com.railviewer.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun IdBadge(value: String) {
    Surface(color = Color(0xFF6D2885), contentColor = Color.White, shape = RoundedCornerShape(12.dp)) {
        Text(value, Modifier.padding(horizontal = 7.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun CaseMetadata(state: ViewerState, detail: JSONObject) {
    val catalog = state.catalog
    val fields = catalog.caseFields(state.route.project)
    val fieldsByKey = fields.associateBy { it.key }
    val excluded = setOf("custom_preconds", "custom_steps", "custom_expected", "custom_steps_separated")
    val entries = mutableListOf(
        "Type" to (catalog.types[detail.optInt("type_id")] ?: detail.text("type_id").ifBlank { "None" }),
        "Priority" to (catalog.priorities[detail.optInt("priority_id")] ?: detail.text("priority_id").ifBlank { "None" }),
        "References" to detail.text("refs").ifBlank { "None" })
    if (detail.has("estimate")) entries += "Estimate" to detail.text("estimate").ifBlank { "None" }
    detail.keys().asSequence().filter { it.startsWith("custom_") && it !in excluded && !detail.isNull(it) }
        .sortedBy { fieldsByKey[it]?.order ?: Int.MAX_VALUE }.forEach { key ->
            val field = fieldsByKey[key]
            if (field?.type !in listOf(3, 10, 11, 13, 15)) {
                val label = field?.label ?: key.removePrefix("custom_").removePrefix("case_").replace('_', ' ').replaceFirstChar { it.uppercase() }
                entries += label to (field?.display(detail.opt(key)) ?: detail.opt(key)?.toString().orEmpty())
            }
        }
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), shape = RoundedCornerShape(2.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(8.dp)) {
            val columns = if (maxWidth >= 600.dp) 4 else 2
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                entries.chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { (label, value) -> Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            RichText(value, style = MaterialTheme.typography.bodySmall)
                        } }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                detail.optJSONArray("labels")?.takeIf { it.length() > 0 }?.let { labels ->
                    Text("Labels", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in 0 until labels.length()) {
                            val label = labels.optJSONObject(i)?.text("title") ?: labels.optString(i)
                            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(2.dp)) {
                                Text(label, Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}
