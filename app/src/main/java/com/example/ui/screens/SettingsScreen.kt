package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.model.AppLanguage
import com.example.core.model.InferenceConfig
import com.example.ui.MyAiUiState
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    uiState: MyAiUiState,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSaveConfig: (InferenceConfig) -> Unit,
    onNotice: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = uiState.strings
    val currentConfig = uiState.inferenceConfig

    var contextOverride by remember(currentConfig.contextSizeOverride) {
        mutableIntStateOf(currentConfig.contextSizeOverride)
    }
    var temperature by remember(currentConfig.temperature) {
        mutableFloatStateOf(currentConfig.temperature)
    }
    var maxTokens by remember(currentConfig.maxTokens) {
        mutableIntStateOf(currentConfig.maxTokens)
    }
    var systemPrompt by remember(currentConfig.systemPrompt) {
        mutableStateOf(currentConfig.systemPrompt)
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 760.dp),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                text = strings.settingsTitle,
                style = MaterialTheme.typography.headlineSmall,
            )
        }

        // Language Card
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = strings.languageSetting,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilterChip(
                            selected = uiState.language == AppLanguage.ENGLISH,
                            onClick = { onSelectLanguage(AppLanguage.ENGLISH) },
                            label = { Text("English") },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("settings_lang_en"),
                        )
                        FilterChip(
                            selected = uiState.language == AppLanguage.BENGALI,
                            onClick = { onSelectLanguage(AppLanguage.BENGALI) },
                            label = { Text("বাংলা (Bengali)") },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("settings_lang_bn"),
                        )
                    }
                }
            }
        }

        // Inference Tuning Card
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = strings.contextSetting,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val options = listOf(0 to strings.autoLabel, 512 to "512", 1024 to "1024", 2048 to "2048")
                        options.forEach { (value, label) ->
                            FilterChip(
                                selected = contextOverride == value,
                                onClick = { contextOverride = value },
                                label = { Text(label) },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("ctx_chip_$value"),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "${strings.temperatureSetting}: ${String.format("%.2f", temperature)}",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Slider(
                        value = temperature,
                        onValueChange = { temperature = it },
                        valueRange = 0.1f..1.2f,
                        modifier = Modifier.testTag("temperature_slider"),
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "${strings.maxTokensSetting}: $maxTokens",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Slider(
                        value = maxTokens.toFloat(),
                        onValueChange = { maxTokens = (it / 64f).roundToInt() * 64 },
                        valueRange = 128f..1024f,
                        modifier = Modifier.testTag("max_tokens_slider"),
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = strings.systemPromptSetting,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = systemPrompt,
                        onValueChange = { systemPrompt = it },
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("system_prompt_input"),
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            onSaveConfig(
                                currentConfig.copy(
                                    contextSizeOverride = contextOverride,
                                    temperature = temperature,
                                    maxTokens = maxTokens,
                                    systemPrompt = systemPrompt.trim(),
                                )
                            )
                            onNotice("Inference tuning saved.")
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("save_tuning_button"),
                    ) {
                        Text("Apply Settings")
                    }
                }
            }
        }

        // Diagnostics Card
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = strings.diagnosticsTitle,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    val logText = if (uiState.diagnosticsLog.isEmpty()) {
                        "No runtime events yet."
                    } else {
                        uiState.diagnosticsLog.takeLast(12).joinToString("\n")
                    }
                    Text(
                        text = logText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
