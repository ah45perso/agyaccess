package com.agyaccess.app.presentation.chat.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val AVAILABLE_MODES = listOf(
    "auto" to "Auto (Exécution & Édition)",
    "accept-edits" to "Accept Edits (Revue)",
    "plan" to "Plan (Lecture seule)"
)

@Composable
fun PromptInputBar(
    draft: String,
    isRunning: Boolean,
    selectedMode: String,
    selectedModel: String?,
    defaultServerModel: String?,
    availableModels: List<String>,
    biometricSensitiveGuardEnabled: Boolean,
    onDraftChange: (String) -> Unit,
    onModeSelect: (String) -> Unit,
    onModelSelect: (String?) -> Unit,
    onSend: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    var modeMenuExpanded by remember { mutableStateOf(false) }
    var modelMenuExpanded by remember { mutableStateOf(false) }

    val modeLabel = when (selectedMode.trim().lowercase()) {
        "accept-edits" -> "Accept Edits"
        "plan" -> "Plan"
        else -> "Auto"
    }

    val modelLabel = if (selectedModel.isNullOrBlank()) {
        "Défaut (${formatShortModelName(defaultServerModel)})"
    } else {
        formatShortModelName(selectedModel)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        tonalElevation = 4.dp,
        shadowElevation = 6.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Barre d'options PC : Sélecteur de Mode + Sélecteur de Modèle + Biométrie
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box {
                    AssistChip(
                        onClick = { modeMenuExpanded = true },
                        label = {
                            Text(
                                text = modeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    )

                    DropdownMenu(
                        expanded = modeMenuExpanded,
                        onDismissRequest = { modeMenuExpanded = false }
                    ) {
                        AVAILABLE_MODES.forEach { (value, label) ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = label,
                                        fontWeight = if (value == selectedMode) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                onClick = {
                                    modeMenuExpanded = false
                                    onModeSelect(value)
                                }
                            )
                        }
                    }
                }

                Box {
                    AssistChip(
                        onClick = { modelMenuExpanded = true },
                        label = {
                            Text(
                                text = modelLabel,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    )

                    DropdownMenu(
                        expanded = modelMenuExpanded,
                        onDismissRequest = { modelMenuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Défaut serveur (${defaultServerModel ?: "Auto"})",
                                    fontWeight = if (selectedModel == null) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            onClick = {
                                modelMenuExpanded = false
                                onModelSelect(null)
                            }
                        )
                        if (availableModels.isNotEmpty()) {
                            HorizontalDivider()
                            availableModels.forEach { modelName ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = modelName,
                                            fontWeight = if (modelName == selectedModel) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    onClick = {
                                        modelMenuExpanded = false
                                        onModelSelect(modelName)
                                    }
                                )
                            }
                        }
                    }
                }

                if (biometricSensitiveGuardEnabled) {
                    Icon(
                        imageVector = Icons.Rounded.Fingerprint,
                        contentDescription = "Protection biométrique active",
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Zone de saisie UTF-8 + Bouton Envoyer / Annuler
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp, max = 148.dp),
                    placeholder = { Text("Écrire à Antigravity…") },
                    shape = RoundedCornerShape(22.dp),
                    maxLines = 5
                )

                if (isRunning) {
                    FilledIconButton(
                        onClick = onCancel,
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = "Annuler l'exécution en cours"
                        )
                    }
                } else {
                    FilledIconButton(
                        onClick = onSend,
                        enabled = draft.isNotBlank(),
                        shape = CircleShape,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Envoyer"
                        )
                    }
                }
            }
        }
    }
}
