package com.railviewer.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun RailTextField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, label: (@Composable () -> Unit)? = null, placeholder: (@Composable () -> Unit)? = null,
    singleLine: Boolean = false, keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    leadingIcon: (@Composable () -> Unit)? = null, trailingIcon: (@Composable () -> Unit)? = null,
    textStyle: TextStyle = MaterialTheme.typography.bodyMedium, shape: Shape = RoundedCornerShape(2.dp),
    colors: TextFieldColors? = null, fieldName: String? = null, readOnly: Boolean = false) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (label != null) ProvideTextStyle(MaterialTheme.typography.labelSmall) { label() }
        BasicTextField(value, onValueChange, Modifier.fillMaxWidth().semantics { if (fieldName != null) contentDescription = fieldName }, enabled = enabled, readOnly = readOnly,
            singleLine = singleLine, keyboardOptions = keyboardOptions, visualTransformation = visualTransformation,
            textStyle = textStyle.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
            decorationBox = { inner ->
                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                    .padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (leadingIcon != null) Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) { leadingIcon() }
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty() && placeholder != null) CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                            ProvideTextStyle(textStyle) { placeholder() }
                        }
                        inner()
                    }
                    if (trailingIcon != null) Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { trailingIcon() }
                }
            })
    }
}

@Composable
internal fun ChoiceField(label: String, value: String, choices: Map<String, String>, enabled: Boolean = true,
    onChange: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall)
        Box {
            OutlinedButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                shape = RoundedCornerShape(2.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Text(choices[value] ?: value.ifBlank { "None" }, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text("▾")
            }
            DropdownMenu(expanded, { expanded = false }) {
                DropdownMenuItem(text = { Text("None") }, onClick = { onChange(""); expanded = false })
                choices.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { onChange(id); expanded = false }) }
            }
        }
    }
}

@Composable
internal fun EditorScreen(model: ViewerModel) {
    val form = model.editor ?: return
    Dialog(onDismissRequest = model::closeEditor, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = !form.saving, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val title = when (form.kind) { EditKind.RESULT -> "Add Result / Comment"; EditKind.CASE -> "Edit Case C${form.id}"; EditKind.RUN -> "Edit Run R${form.id}" }
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (model.state.demo) Text("Demo workspace — changes stay in this demo session", style = MaterialTheme.typography.labelSmall)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    form.fields.forEach { field ->
                        val value = form.values[field.key].orEmpty()
                        val enabled = !form.saving && !form.uncertain
                        val label = field.label + if (field.required) " *" else ""
                        when {
                            field.type == 5 -> Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(value == "true" || value == "1", { model.changeEdit(field.key, it.toString()) }, enabled = enabled)
                                Text(label, style = MaterialTheme.typography.bodyMedium)
                            }
                            field.type in listOf(6, 7, 9) && field.options.isNotEmpty() -> ChoiceField(label, value, field.options, enabled) { model.changeEdit(field.key, it) }
                            field.type == 12 && field.options.isNotEmpty() -> {
                                Text(label, style = MaterialTheme.typography.labelSmall)
                                val selected = runCatching { JSONArray(value) }.getOrDefault(JSONArray())
                                val ids = (0 until selected.length()).map { selected.get(it).toString() }.toSet()
                                field.options.forEach { (id, name) -> Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(id in ids, { checked -> model.changeEdit(field.key, JSONArray((if (checked) ids + id else ids - id).mapNotNull { it.toIntOrNull() }).toString()) }, enabled = enabled)
                                    Text(name)
                                } }
                            }
                            field.type in listOf(10, 11) -> StepEditor(label, value, form.initialValues[field.key].orEmpty(), form.kind == EditKind.RESULT, enabled, model.state.statuses.filterKeys { it !in model.state.untestedStatuses }, form.uncertain) { model.changeEdit(field.key, it) }
                            else -> RailTextField(value, { model.changeEdit(field.key, it) }, Modifier.fillMaxWidth(), !form.saving, readOnly = form.uncertain,
                                label = { Text(label) }, fieldName = field.label, singleLine = field.type !in listOf(3, 13),
                                keyboardOptions = KeyboardOptions(keyboardType = if (field.type in listOf(2, 6, 7, 9)) androidx.compose.ui.text.input.KeyboardType.Number else androidx.compose.ui.text.input.KeyboardType.Text))
                        }
                    }
                }
                form.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = model::saveEdit, enabled = !form.saving && !form.uncertain,
                        shape = RoundedCornerShape(2.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                        Text(if (form.saving) "Saving…" else if (form.kind == EditKind.RESULT) "Add result" else "Save changes")
                    }
                    OutlinedButton(onClick = model::closeEditor, enabled = !form.saving, shape = RoundedCornerShape(2.dp)) { Text(if (form.uncertain) "Close and check" else "Cancel") }
                }
            }
        }
    }
}

private fun stepTexts(steps: String): List<String> = runCatching { JSONArray(steps) }.getOrNull()?.let { array ->
    (0 until array.length()).mapNotNull(array::optJSONObject).flatMap { step -> listOf("content", "expected", "actual").map(step::text) }
}.orEmpty()

@Composable
private fun StepEditor(label: String, value: String, initial: String, results: Boolean, enabled: Boolean,
    statuses: Map<Int, String>, readOnly: Boolean, change: (String) -> Unit) {
    val steps = runCatching { JSONArray(value) }.getOrDefault(JSONArray())
    // Only HTML that came from TestRail is shown as plain text. Reformatting typed text would drop its spaces.
    val received = remember(initial) { stepTexts(initial).filter(::isHtml).toSet() }
    Text(label, style = MaterialTheme.typography.labelSmall)
    for (index in 0 until steps.length()) {
        val step = steps.optJSONObject(index) ?: continue
        Surface(border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Step ${index + 1}", style = MaterialTheme.typography.labelMedium)
                listOf("content" to "Step", "expected" to "Expected result").plus(if (results) listOf("actual" to "Actual result") else emptyList()).forEach { (key, title) ->
                    RailTextField(step.text(key).let { if (it in received) railText(it).text else it }, { new ->
                        change(JSONArray(steps.toString()).apply { getJSONObject(index).put(key, new) }.toString())
                    }, enabled = enabled || readOnly, readOnly = readOnly, label = { Text(title) }, fieldName = "$title ${index + 1}")
                }
                if (results) ChoiceField("Status", step.text("status_id"), statuses.mapKeys { it.key.toString() }, enabled) { new ->
                    change(JSONArray(steps.toString()).apply { getJSONObject(index).put("status_id", new.toIntOrNull() ?: JSONObject.NULL) }.toString())
                }
                TextButton(onClick = { change(JSONArray().apply { for (i in 0 until steps.length()) if (i != index) put(steps.get(i)) }.toString()) }, enabled = enabled) { Text("Remove step") }
            }
        }
    }
    OutlinedButton(onClick = { change(JSONArray(steps.toString()).put(JSONObject().put("content", "").put("expected", "")).toString()) }, enabled = enabled, shape = RoundedCornerShape(2.dp)) { Text("Add step") }
}

@Composable
internal fun CompactButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(2.dp), contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
    content: @Composable RowScope.() -> Unit) {
    Button(onClick, modifier.heightIn(min = 36.dp), enabled, shape = shape, contentPadding = contentPadding, content = content)
}

@Composable
internal fun CompactOutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    shape: Shape = RoundedCornerShape(2.dp), contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
    content: @Composable RowScope.() -> Unit) {
    OutlinedButton(onClick, modifier.heightIn(min = 36.dp), enabled, shape = shape,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), contentPadding = contentPadding, content = content)
}
