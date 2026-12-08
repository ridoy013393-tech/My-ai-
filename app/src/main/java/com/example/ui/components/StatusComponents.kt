package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.model.AppLanguage
import com.example.core.model.AppStrings
import com.example.core.model.DeviceMemorySnapshot
import com.example.core.model.ImportProgressState
import com.example.core.model.InferenceMode
import com.example.core.model.MemoryPressureLevel
import com.example.core.model.ModelRuntimeState
import com.example.ui.theme.StatusDangerRed
import com.example.ui.theme.StatusReadyGreen
import com.example.ui.theme.StatusWarnAmber

@Composable
fun MyAiTopBar(
    strings: AppStrings,
    language: AppLanguage,
    mode: InferenceMode,
    runtimeState: ModelRuntimeState,
    onToggleMode: (InferenceMode) -> Unit,
    onToggleLanguage: (AppLanguage) -> Unit,
    onStatusClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_launcher_ai_core_1796670614948),
                    contentDescription = stringResource(R.string.cd_app_logo),
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp)),
                    contentScale = ContentScale.Crop,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = strings.appTitle,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    RuntimeStatusPill(
                        strings = strings,
                        mode = mode,
                        runtimeState = runtimeState,
                        onClick = onStatusClick,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HybridModeToggle(
                    strings = strings,
                    selectedMode = mode,
                    onSelectMode = onToggleMode,
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("language_toggle_button")
                        .clickable {
                            val next = if (language == AppLanguage.ENGLISH) {
                                AppLanguage.BENGALI
                            } else {
                                AppLanguage.ENGLISH
                            }
                            onToggleLanguage(next)
                        },
                ) {
                    Text(
                        text = language.displayLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RuntimeStatusPill(
    strings: AppStrings,
    mode: InferenceMode,
    runtimeState: ModelRuntimeState,
    onClick: () -> Unit,
) {
    val (label, dotColor) = when {
        mode == InferenceMode.CLOUD -> strings.cloudMode to StatusWarnAmber
        runtimeState is ModelRuntimeState.Ready -> "${strings.readyStatus} • ${runtimeState.model.displayName}" to StatusReadyGreen
        runtimeState is ModelRuntimeState.Generating -> {
            if (runtimeState.tokensPerSecond > 0f) {
                "${strings.generatingStatus} (${String.format("%.1f", runtimeState.tokensPerSecond)} t/s)" to StatusReadyGreen
            } else {
                "${strings.generatingStatus}..." to StatusReadyGreen
            }
        }
        runtimeState is ModelRuntimeState.Loading -> "${strings.loadingStatus} ${runtimeState.progressPercent}%" to StatusWarnAmber
        runtimeState is ModelRuntimeState.Validating -> strings.loadingStatus to StatusWarnAmber
        runtimeState is ModelRuntimeState.Error -> strings.errorStatus to StatusDangerRed
        else -> strings.noModelLoaded to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .testTag("runtime_status_pill")
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HybridModeToggle(
    strings: AppStrings,
    selectedMode: InferenceMode,
    onSelectMode: (InferenceMode) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            ModeSegment(
                label = strings.localMode,
                icon = Icons.Default.Memory,
                selected = selectedMode == InferenceMode.LOCAL,
                testTag = "mode_local_button",
                onClick = { onSelectMode(InferenceMode.LOCAL) },
            )
            ModeSegment(
                label = strings.cloudMode,
                icon = Icons.Default.Cloud,
                selected = selectedMode == InferenceMode.CLOUD,
                testTag = "mode_cloud_button",
                onClick = { onSelectMode(InferenceMode.CLOUD) },
            )
        }
    }
}

@Composable
private fun ModeSegment(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(11.dp))
            .background(bg)
            .testTag(testTag)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 7.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = fg,
            modifier = Modifier.size(14.dp),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = fg,
        )
    }
}

@Composable
fun MemoryTelemetryStrip(
    memory: DeviceMemorySnapshot?,
    runtimeState: ModelRuntimeState,
    strings: AppStrings,
    modifier: Modifier = Modifier,
) {
    if (memory == null) return
    val healthColor = when (memory.pressureLevel) {
        MemoryPressureLevel.NORMAL -> StatusReadyGreen
        MemoryPressureLevel.MODERATE -> StatusWarnAmber
        MemoryPressureLevel.CRITICAL -> StatusDangerRed
    }
    val ctxInfo = when (runtimeState) {
        is ModelRuntimeState.Ready -> "Ctx ${runtimeState.activeContextSize} • ${runtimeState.activeTemplate}"
        is ModelRuntimeState.Generating -> {
            if (runtimeState.tokensPerSecond > 0f) {
                "${String.format("%.1f", runtimeState.tokensPerSecond)} tok/s"
            } else {
                strings.prefillingStatus
            }
        }
        else -> "Rec Ctx ${memory.recommendedContextSize}"
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(healthColor),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "${memory.availableRamMb}/${memory.totalRamMb} MB RAM",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (memory.isLowRamDevice) {
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "• ${strings.lowRamCompact}",
                    style = MaterialTheme.typography.labelSmall,
                    color = StatusWarnAmber,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Text(
            text = ctxInfo,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun RuntimeProgressAndErrorBanner(
    runtimeState: ModelRuntimeState,
    importState: ImportProgressState,
    strings: AppStrings,
    onRetrySafeMode: () -> Unit,
    onDismissImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        AnimatedVisibility(
            visible = importState !is ImportProgressState.Idle,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    when (importState) {
                        is ImportProgressState.Inspecting -> {
                            Text(
                                text = "${strings.importingHeaderCheck} (${importState.fileName})",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        is ImportProgressState.Copying -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = strings.importingCopying,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${importState.progressPercent}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { importState.progressPercent / 100f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        is ImportProgressState.Completed -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Imported ${importState.model.displayName} (${importState.model.quantization})",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = StatusReadyGreen,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = onDismissImport) {
                                    Text("OK")
                                }
                            }
                        }
                        is ImportProgressState.Failed -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = importState.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = onDismissImport) {
                                    Text("Dismiss")
                                }
                            }
                        }
                        ImportProgressState.Idle -> Unit
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = runtimeState is ModelRuntimeState.Validating ||
                runtimeState is ModelRuntimeState.Loading ||
                runtimeState is ModelRuntimeState.Error,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            when (runtimeState) {
                is ModelRuntimeState.Validating -> {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "Validating ${runtimeState.modelName}...",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                is ModelRuntimeState.Loading -> {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "${strings.loadingStatus}: ${runtimeState.modelName}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${runtimeState.progressPercent}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = runtimeState.stage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = { runtimeState.progressPercent / 100f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                is ModelRuntimeState.Error -> {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = strings.errorStatus,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = runtimeState.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (runtimeState.isOutOfMemory) {
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = onRetrySafeMode,
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.primary,
                                    ),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("retry_safe_mode_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = strings.retrySafeMode,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(strings.retrySafeMode)
                                }
                            }
                        }
                    }
                }
                else -> Unit
            }
        }
    }
}
