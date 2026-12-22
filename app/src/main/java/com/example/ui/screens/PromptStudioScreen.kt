package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.StudioUiState
import com.example.ui.components.SectionHeader
import com.example.ui.components.StudioCard

@Composable
fun PromptStudioScreen(
    uiState: StudioUiState,
    onGeneratePrompts: (String, String) -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var preset by remember { mutableStateOf("Google Flow") }
    var sceneBrief by remember { mutableStateOf("") }
    val bundle = uiState.activeReport?.promptBundle

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Prompt Studio",
                subtitle = "Corrective English prompts for Veo, Google Flow & video AI workflows",
                icon = Icons.Outlined.AutoAwesome
            )
        }

        // Generator Form
        item {
            StudioCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Platform Preset", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Google Flow", "Veo", "Cinema Reel").forEach { p ->
                            FilterChip(
                                selected = preset == p,
                                onClick = { preset = p },
                                label = { Text(p) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = sceneBrief,
                        onValueChange = { sceneBrief = it },
                        label = { Text("Describe scene, outfit, location & action") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("prompt_scene_input")
                    )
                    Button(
                        onClick = { onGeneratePrompts(preset, sceneBrief.ifBlank { "Natural handheld portrait reel in soft daylight preserving original identity and skin micro-texture." }) },
                        enabled = !uiState.isGeneratingPrompt,
                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("generate_prompt_btn")
                    ) {
                        if (uiState.isGeneratingPrompt) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(Modifier.width(8.dp))
                            Text("Generating...")
                        } else {
                            Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Generate Prompt Package")
                        }
                    }
                    Text(
                        "Prompts help guide consistency and physics, but cannot guarantee defect-free generation.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (uiState.promptStudioOutput.isNotBlank()) {
            item {
                PromptCopyCard("Generated Prompt Package ($preset)", uiState.promptStudioOutput) {
                    clipboard.setText(AnnotatedString(uiState.promptStudioOutput))
                }
            }
        }

        if (bundle != null) {
            item {
                SectionHeader("Report-Derived Corrective Prompts", "Generated from your active reel's detected defects")
            }
            if (bundle.masterPrompt.isNotBlank()) {
                item {
                    PromptCopyCard("Master Prompt (${bundle.platformPreset})", bundle.masterPrompt) {
                        clipboard.setText(AnnotatedString(bundle.masterPrompt))
                    }
                }
            }
            if (bundle.actionOnlyPrompt.isNotBlank()) {
                item {
                    PromptCopyCard("Action-Only Prompt", bundle.actionOnlyPrompt) {
                        clipboard.setText(AnnotatedString(bundle.actionOnlyPrompt))
                    }
                }
            }
            if (bundle.correctivePrompt.isNotBlank()) {
                item {
                    PromptCopyCard("Scene-Specific Corrective Prompt", bundle.correctivePrompt) {
                        clipboard.setText(AnnotatedString(bundle.correctivePrompt))
                    }
                }
            }
            if (bundle.jsonPrompt.isNotBlank()) {
                item {
                    PromptCopyCard("Valid JSON Prompt", bundle.jsonPrompt) {
                        clipboard.setText(AnnotatedString(bundle.jsonPrompt))
                    }
                }
            }
            if (bundle.regenerationRecommendation.isNotBlank()) {
                item {
                    StudioCard {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("REGENERATION RECOMMENDATION", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(bundle.regenerationRecommendation, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PromptCopyCard(title: String, body: String, onCopy: () -> Unit) {
    StudioCard {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
                IconButton(onClick = onCopy) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy $title")
                }
            }
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
