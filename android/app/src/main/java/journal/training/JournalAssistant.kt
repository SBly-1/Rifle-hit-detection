package journal.training

import android.app.Application
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.util.Base64
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class AssistantAnswer(
    val question: AssistantQuestion, val facts: AssistantFacts, val language: String, val text: String,
)

internal data class JournalAssistantState(
    val configured: Boolean,
    val busy: Boolean = false,
    val answer: AssistantAnswer? = null,
    val error: Int? = null,
)

internal class JournalAssistantModel(application: Application) : AndroidViewModel(application) {
    private val store = GigaChatCredentialStore(application)
    private val client = GigaChatClient()
    private val mutableState = MutableStateFlow(JournalAssistantState(store.exists()))
    val state = mutableState.asStateFlow()

    fun configure(credentials: GigaChatCredentials?) = run(R.string.assistant_storage_error) {
        if (credentials == null) store.clear() else store.save(credentials)
        client.clearToken()
        JournalAssistantState(configured = credentials != null)
    }

    fun ask(question: AssistantQuestion, facts: AssistantFacts, language: String) = run(R.string.assistant_service_error) {
        val credentials = try {
            store.read()
        } catch (_: Exception) {
            return@run JournalAssistantState(store.exists(), error = R.string.assistant_storage_error)
        }
        val text = client.answer(credentials, language, question, facts.payload)
        JournalAssistantState(configured = true, answer = AssistantAnswer(question, facts, language, text))
    }

    private fun run(fallback: Int, work: () -> JournalAssistantState) {
        val current = mutableState.value
        if (current.busy) return
        mutableState.value = current.copy(busy = true, answer = null, error = null)
        viewModelScope.launch {
            mutableState.value = try {
                withContext(Dispatchers.IO) { work() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val error = if (fallback == R.string.assistant_storage_error) fallback else when (failure) {
                    is GigaChatHttpError -> when (failure.status) {
                        400, 401, 403 -> R.string.assistant_auth_error
                        429 -> R.string.assistant_limit_error
                        else -> fallback
                    }
                    is SSLException -> R.string.assistant_tls_error
                    is IOException -> R.string.assistant_network_error
                    else -> fallback
                }
                current.copy(busy = false, answer = null, error = error)
            }
        }
    }
}

@Composable
internal fun JournalAssistant(history: List<HistoryEntry>, range: ProgressRange, onOpen: (String) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(if (expanded) R.string.assistant_close else R.string.assistant_title),
                Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        }
        if (expanded) AssistantContent(history, range, onOpen)
    }
}

@Composable
private fun AssistantContent(history: List<HistoryEntry>, range: ProgressRange, onOpen: (String) -> Unit) {
    val activity = LocalActivity.current ?: return
    val owner = activity as? ViewModelStoreOwner ?: return
    val model = remember(owner) { ViewModelProvider(owner)[JournalAssistantModel::class.java] }
    val state by model.state.collectAsState()
    val language = LocalConfiguration.current.locales[0].language
    val facts = remember(history, range) { AssistantQuestion.entries.associateWith { assistantFacts(history, range, it) } }
    var editCredentials by rememberSaveable { mutableStateOf(false) }
    val answer = state.answer?.takeIf { it.language == language && it.facts == facts[it.question] }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.assistant_privacy), style = MaterialTheme.typography.bodyMedium)
        if (state.configured) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (question in AssistantQuestion.entries) {
                    val context = facts[question]
                    OutlinedButton(enabled = !state.busy && context != null,
                        onClick = { context?.let { model.ask(question, it, language) } }) {
                        Text(stringResource(question.label))
                    }
                }
            }
            if (facts.values.any { it == null }) Text(stringResource(
                if (facts[AssistantQuestion.Period] == null) R.string.assistant_empty_period else R.string.assistant_need_two),
                style = MaterialTheme.typography.bodySmall)
        }
        if (state.busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(stringResource(R.string.assistant_wait), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        }
        state.error?.let { Text(stringResource(it), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error) }
        if (answer != null) {
            Text(stringResource(answer.question.label), style = MaterialTheme.typography.titleSmall)
            Text(answer.text, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Text(stringResource(R.string.assistant_sources), style = MaterialTheme.typography.labelLarge)
            val sources = answer.facts.sourceIds
            val visibleSources = remember(sources, history) {
                val entries = history.associateBy { it.training.id }
                sources.take(5).mapNotNull { entries[it] }
            }
            visibleSources.forEach { entry ->
                val label = listOfNotNull(entry.training.title, entry.training.date, entry.training.time).joinToString(" · ")
                TextButton(onClick = { onOpen(entry.training.id) }) { Text(label) }
            }
            if (sources.size > visibleSources.size) Text(
                stringResource(R.string.assistant_source_limit, visibleSources.size, sources.size),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        TextButton(enabled = !state.busy, onClick = { editCredentials = true }) {
            Text(stringResource(if (state.configured) R.string.assistant_change_key else R.string.assistant_connect))
        }
    }
    if (editCredentials) GigaChatSetup(state.configured, onDismiss = { editCredentials = false }) {
        editCredentials = false
        model.configure(it)
    }
}

@Composable
private fun GigaChatSetup(configured: Boolean, onDismiss: () -> Unit, onSave: (GigaChatCredentials?) -> Unit) {
    var key by remember { mutableStateOf("") }
    var scope by rememberSaveable { mutableStateOf(GigaChatScope.Personal) }
    var scopesOpen by remember { mutableStateOf(false) }
    val credentials = remember(key, scope) {
        val value = key.trim().removePrefix("Basic ").trim()
        val decoded = try { Base64.getDecoder().decode(value).decodeToString() } catch (_: IllegalArgumentException) { "" }
        val separator = decoded.indexOf(':')
        if (separator > 0 && separator < decoded.lastIndex) GigaChatCredentials(value, scope) else null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.assistant_connect)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    key, { if (it.length <= 2048) key = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.assistant_key)) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    isError = key.isNotBlank() && credentials == null,
                )
                Box {
                    OutlinedButton(onClick = { scopesOpen = true }) { Text(stringResource(scope.label)) }
                    DropdownMenu(expanded = scopesOpen, onDismissRequest = { scopesOpen = false }) {
                        for (choice in GigaChatScope.entries) DropdownMenuItem(
                            text = { Text(stringResource(choice.label)) },
                            onClick = { scope = choice; scopesOpen = false },
                        )
                    }
                }
                if (configured) TextButton(onClick = { onSave(null) }) {
                    Text(stringResource(R.string.assistant_remove_key))
                }
            }
        },
        confirmButton = { Button(enabled = credentials != null, onClick = { credentials?.let(onSave) }) {
            Text(stringResource(R.string.series_save))
        } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}
