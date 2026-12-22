package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FaceRetouchingNatural
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.data.local.ReferenceImageEntity
import com.example.domain.ReferenceCategory
import com.example.ui.components.SectionHeader
import com.example.ui.components.StudioCard
import com.example.ui.theme.VerdictEmerald
import java.io.File

@Composable
fun CharacterReferencesScreen(
    references: List<ReferenceImageEntity>,
    ruhiNoirMode: Boolean,
    onModeSwitch: (Boolean) -> Unit,
    onPickReference: (ReferenceCategory, Boolean) -> Unit,
    onDeleteReference: (ReferenceImageEntity) -> Unit
) {
    var authorizationConfirmed by remember { mutableStateOf(true) }
    val modeTag = if (ruhiNoirMode) "RUHI_NOIR" else "UNIVERSAL"
    val filteredRefs = references.filter { it.modeTag == modeTag }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Character References",
                subtitle = "Visual continuity assessment (not biometric ID verification)",
                icon = Icons.Outlined.FaceRetouchingNatural
            )
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = ruhiNoirMode,
                    onClick = { onModeSwitch(true) },
                    label = { Text("Ruhi Noir Mode") },
                    modifier = Modifier.weight(1f).testTag("ref_mode_ruhi")
                )
                FilterChip(
                    selected = !ruhiNoirMode,
                    onClick = { onModeSwitch(false) },
                    label = { Text("Universal Character") },
                    modifier = Modifier.weight(1f).testTag("ref_mode_universal")
                )
            }
        }

        item {
            StudioCard {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Checkbox(
                        checked = authorizationConfirmed,
                        onCheckedChange = { authorizationConfirmed = it }
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("I am authorized to use these reference images", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Stored privately on-device. Original face, skin tone, body proportions & outfit are never automatically altered.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        items(ReferenceCategory.entries, key = { it.name }) { category ->
            val existing = filteredRefs.firstOrNull { it.category == category.name }
            StudioCard {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        contentAlignment = Alignment.Center
                    ) {
                        if (existing != null && File(existing.localPath).exists()) {
                            AsyncImage(
                                model = File(existing.localPath),
                                contentDescription = category.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                Icons.Outlined.AddPhotoAlternate,
                                contentDescription = category.title,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = category.title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (existing != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Outlined.VerifiedUser, contentDescription = null, tint = VerdictEmerald, modifier = Modifier.size(13.dp))
                                Text("Attached • Authorized", style = MaterialTheme.typography.labelSmall, color = VerdictEmerald)
                            }
                        } else {
                            Text("Optional slot", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    if (existing != null) {
                        IconButton(onClick = { onDeleteReference(existing) }) {
                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete ${category.title}")
                        }
                    } else {
                        OutlinedButton(
                            onClick = { onPickReference(category, authorizationConfirmed) },
                            enabled = authorizationConfirmed,
                            modifier = Modifier.testTag("upload_ref_${category.name.lowercase()}")
                        ) {
                            Text("Add")
                        }
                    }
                }
            }
        }
    }
}
