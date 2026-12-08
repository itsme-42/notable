package com.ethran.notable.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.ethran.notable.R
import com.ethran.notable.recognition.RecognitionEngine
import com.ethran.notable.recognition.RecognitionLanguage
import com.ethran.notable.recognition.RecognitionSettings
import com.ethran.notable.recognition.RecognitionSettingsStore
import com.ethran.notable.recognition.RedrawMode
import com.ethran.notable.recognition.RedrawModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class HandwritingSettingsViewModel @Inject constructor(
    private val store: RecognitionSettingsStore,
) : ViewModel() {
    private val _settings = MutableStateFlow<RecognitionSettings?>(null)
    val settings: StateFlow<RecognitionSettings?> = _settings.asStateFlow()

    init {
        viewModelScope.launch { _settings.value = store.get() }
    }

    fun update(transform: (RecognitionSettings) -> RecognitionSettings) {
        viewModelScope.launch {
            store.update(transform)
            _settings.value = store.get()
        }
    }
}

/** Settings → General: the Handwriting section, with its own view model. */
@Composable
fun HandwritingSettingsSection(viewModel: HandwritingSettingsViewModel = hiltViewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    settings?.let { HandwritingSettings(it, viewModel::update) }
}

@Composable
fun HandwritingSettings(
    settings: RecognitionSettings,
    onChange: ((RecognitionSettings) -> RecognitionSettings) -> Unit,
) {
    Column {
        Text(
            stringResource(R.string.handwriting_settings_title),
            style = MaterialTheme.typography.h6,
            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp, start = 4.dp),
        )
        SelectorRow(
            label = stringResource(R.string.handwriting_language),
            options = listOf(
                RecognitionLanguage.AUTO to stringResource(R.string.handwriting_language_auto),
                RecognitionLanguage.HEBREW to "עברית",
                RecognitionLanguage.ENGLISH to "English",
            ),
            value = settings.language,
            onValueChange = { lang -> onChange { it.copy(language = lang) } },
        )
        SelectorRow(
            label = stringResource(R.string.handwriting_default_engine),
            options = listOf(
                RecognitionEngine.MLKIT to stringResource(R.string.mirror_engine_device),
                RecognitionEngine.NANOCLAW to "NanoClaw",
            ),
            value = settings.defaultEngine,
            onValueChange = { engine -> onChange { it.copy(defaultEngine = engine) } },
        )

        // Address and token are typed, then saved together with one button.
        var url by remember { mutableStateOf(settings.nanoClawUrl) }
        var token by remember { mutableStateOf(settings.nanoClawToken) }
        LaunchedEffect(settings.nanoClawUrl, settings.nanoClawToken) {
            url = settings.nanoClawUrl
            token = settings.nanoClawToken
        }
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            label = { Text(stringResource(R.string.handwriting_nanoclaw_url)) },
            placeholder = { Text("https://marvin-main.<tailnet>.ts.net") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        )
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text(stringResource(R.string.handwriting_nanoclaw_token)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.handwriting_nanoclaw_hint),
                style = MaterialTheme.typography.caption,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            OutlinedButton(
                enabled = url != settings.nanoClawUrl || token != settings.nanoClawToken,
                onClick = { onChange { it.copy(nanoClawUrl = url.trim(), nanoClawToken = token.trim()) } },
            ) { Text(stringResource(R.string.handwriting_save)) }
        }
        SettingsDivider()

        // Sketch redraw uses the same NanoClaw address and token.
        Text(
            stringResource(R.string.redraw_settings_title),
            style = MaterialTheme.typography.h6,
            modifier = Modifier.padding(top = 16.dp, bottom = 4.dp, start = 4.dp),
        )
        SelectorRow(
            label = stringResource(R.string.redraw_settings_mode),
            options = listOf(
                RedrawMode.AUTO to stringResource(R.string.redraw_mode_auto),
                RedrawMode.ASK to stringResource(R.string.redraw_mode_ask),
            ),
            value = settings.redrawMode,
            onValueChange = { mode -> onChange { it.copy(redrawMode = mode) } },
        )
        SelectorRow(
            label = stringResource(R.string.redraw_settings_model),
            options = RedrawModel.entries.map { it to it.label },
            value = settings.redrawModel,
            onValueChange = { model -> onChange { it.copy(redrawModel = model) } },
        )
        SettingsDivider()
    }
}
