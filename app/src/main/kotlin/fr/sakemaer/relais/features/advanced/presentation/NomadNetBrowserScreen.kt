package fr.sakemaer.relais.features.advanced.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.reticulum.nomad.MicronParser
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.advanced.domain.model.AnnounceModel
import fr.sakemaer.relais.shared.ui.components.SharedActionRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NomadNetBrowserScreen(
    initialAddress: String,
    nomadState: NomadBrowserUiState,
    nomadAnnounces: List<AnnounceModel>,
    onAddressChange: (String) -> Unit,
    onLoadPage: (rawAddress: String, formValues: Map<String, String>) -> Unit,
    onBack: () -> Unit,
) {
    val formValues = remember { mutableStateMapOf<String, String>() }

    fun load(rawAddr: String, fields: List<String> = emptyList()) {
        val formMap = fields.associateWith { formValues[it].orEmpty() }
        onLoadPage(rawAddr, formMap)
    }

    LaunchedEffect(initialAddress) {
        if (initialAddress.isNotBlank()) {
            onAddressChange(initialAddress)
            load(initialAddress)
        }
    }

    val nodes = remember(nomadState.markup) {
        if (nomadState.markup.isNotEmpty()) MicronParser.parse(nomadState.markup) else emptyList()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.adv_nomadnet)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_close))
                    }
                },
            )
        },
    ) { pad ->
        Column(modifier = Modifier.fillMaxSize().padding(pad).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = nomadState.address,
                    onValueChange = onAddressChange,
                    placeholder = { Text(stringResource(R.string.adv_nomad_hint)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { load(nomadState.address) }, enabled = nomadState.address.isNotBlank()) {
                    Text(stringResource(R.string.adv_nomad_go))
                }
            }
            if (nomadState.loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            if (nomadState.isCachedView) Text(stringResource(R.string.adv_nomad_cached), style = MaterialTheme.typography.labelSmall)
            nomadState.errorMsg?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (nodes.isEmpty() && !nomadState.loading) {
                    item {
                        Text(stringResource(R.string.adv_nomad_nodes), style = MaterialTheme.typography.titleSmall)
                    }
                    items(nomadAnnounces, key = { it.destHash }) { a ->
                        SharedActionRow(
                            headlineContent = { Text(a.displayName.ifBlank { a.destHash.take(12) }) },
                            supportingContent = { Text(a.destHash) },
                            onClick = { load("${a.destHash}:/page/index.mu") },
                        )
                    }
                } else {
                    items(nodes.size) { idx ->
                        MicronNodeView(
                            node = nodes[idx],
                            formValues = formValues,
                            onNavigate = { target, fields -> load(target, fields) },
                        )
                    }
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun MicronNodeView(
    node: MicronParser.Node,
    formValues: MutableMap<String, String>,
    onNavigate: (target: String, fields: List<String>) -> Unit,
) {
    when (node) {
        is MicronParser.Node.Divider -> HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        is MicronParser.Node.Heading -> {
            val text = node.spans.joinToString("") { (it as? MicronParser.Span.Text)?.text.orEmpty() }
            Text(text, style = if (node.level <= 1) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium)
        }
        is MicronParser.Node.Paragraph -> {
            val inputs = node.spans.filterIsInstance<MicronParser.Span.InputField>()
            inputs.forEach { inp ->
                val cur = formValues.getOrPut(inp.fieldName) { inp.defaultValue }
                OutlinedTextField(
                    value = cur,
                    onValueChange = { formValues[inp.fieldName] = it },
                    label = { Text(inp.fieldName) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                )
            }
            val links = ArrayList<Pair<IntRange, MicronParser.Span.Link>>()
            val annotated = buildAnnotatedString {
                node.spans.forEach { span ->
                    when (span) {
                        is MicronParser.Span.Text -> withStyle(
                            SpanStyle(
                                fontWeight = if (span.style.bold) FontWeight.Bold else null,
                                fontStyle = if (span.style.italic) FontStyle.Italic else null,
                                textDecoration = if (span.style.underline) TextDecoration.Underline else null,
                            ),
                        ) { append(span.text) }
                        is MicronParser.Span.Link -> {
                            val start = length
                            withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline)) {
                                append(span.label.ifBlank { span.target })
                            }
                            links += (start until length) to span
                        }
                        is MicronParser.Span.InputField -> Unit
                    }
                }
            }
            if (annotated.isNotEmpty()) {
                ClickableText(
                    text = annotated,
                    style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    onClick = { offset ->
                        val hit = links.firstOrNull { offset in it.first }?.second
                        if (hit != null) onNavigate(hit.target, hit.fields)
                    },
                )
            }
        }
    }
}
