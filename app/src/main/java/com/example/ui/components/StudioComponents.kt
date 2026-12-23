package com.example.ui.components

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.domain.EditPlan
import com.example.domain.IssueSeverity
import com.example.domain.VerdictType
import com.example.ui.theme.VerdictAmber
import com.example.ui.theme.VerdictCrimson
import com.example.ui.theme.VerdictEmerald
import com.example.ui.theme.VerdictOrange

@Composable
fun StudioCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        content()
    }
}

@Composable
fun SectionHeader(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (trailing != null) trailing()
    }
}

@Composable
fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.onSurface,
    tag: String? = null
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = accentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (tag != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = tag,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun ScoreRing(
    score: Double,
    size: Dp = 84.dp,
    strokeWidth: Dp = 7.dp,
    minTarget: Double = 9.5
) {
    val ringColor = when {
        score >= minTarget -> VerdictEmerald
        score >= 8.5 -> VerdictAmber
        score >= 7.0 -> VerdictOrange
        else -> VerdictCrimson
    }
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = strokeWidth.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            drawArc(
                color = ringColor,
                startAngle = -90f,
                sweepAngle = (score.coerceIn(0.0, 10.0) / 10.0 * 360.0).toFloat(),
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "%.2f".format(score),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "/10",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun VerdictBadge(verdict: VerdictType) {
    val (bg, fg) = when (verdict) {
        VerdictType.READY -> VerdictEmerald.copy(alpha = 0.16f) to VerdictEmerald
        VerdictType.MINOR_EDITS -> VerdictAmber.copy(alpha = 0.16f) to VerdictAmber
        VerdictType.MAJOR_REEDIT -> VerdictOrange.copy(alpha = 0.16f) to VerdictOrange
        VerdictType.BLOCKED_CRITICAL, VerdictType.REGENERATE -> VerdictCrimson.copy(alpha = 0.16f) to VerdictCrimson
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.45f))
    ) {
        Text(
            text = verdict.label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun SeverityBadge(severity: IssueSeverity) {
    val color = when (severity) {
        IssueSeverity.CRITICAL -> VerdictCrimson
        IssueSeverity.MAJOR -> VerdictOrange
        IssueSeverity.MODERATE -> VerdictAmber
        IssueSeverity.MINOR -> MaterialTheme.colorScheme.primary
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = color.copy(alpha = 0.15f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f))
    ) {
        Text(
            text = severity.label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = color,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

@Composable
fun EmptyStatePanel(
    title: String,
    description: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    icon: ImageVector = Icons.Outlined.VideoLibrary,
    modifier: Modifier = Modifier
) {
    StudioCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = onAction,
                    modifier = Modifier.testTag("empty_state_action")
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
fun VideoPlayerBox(
    uriString: String,
    modifier: Modifier = Modifier,
    seekToMs: Long? = null,
    editPlan: EditPlan? = null
) {
    var playbackError by remember(uriString) { mutableStateOf<String?>(null) }
    var lastAppliedSeekMs by remember(uriString) { mutableStateOf<Long?>(null) }
    var isPrepared by remember(uriString) { mutableStateOf(false) }
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var previewTimeMs by remember(uriString) { mutableStateOf(0L) }

    androidx.compose.runtime.LaunchedEffect(uriString, isPrepared, editPlan?.textLayers) {
        if (!isPrepared) return@LaunchedEffect
        while (true) {
            val vv = videoViewRef
            if (vv != null) {
                previewTimeMs = runCatching { vv.currentPosition.toLong().coerceAtLeast(0L) }.getOrDefault(previewTimeMs)
            }
            kotlinx.coroutines.delay(120L)
        }
    }

    DisposableEffect(uriString) {
        onDispose {
            videoViewRef?.let { vv ->
                runCatching {
                    vv.setOnPreparedListener(null)
                    vv.setOnErrorListener(null)
                    vv.stopPlayback()
                }
            }
            videoViewRef = null
            isPrepared = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(240.dp)
            .clip(MaterialTheme.shapes.large)
            .background(Color.Black)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                VideoView(ctx).apply {
                    videoViewRef = this
                    tag = uriString
                    val controller = MediaController(ctx)
                    controller.setAnchorView(this)
                    setMediaController(controller)
                    setOnPreparedListener { mp ->
                        mp.isLooping = true
                        isPrepared = true
                        playbackError = null
                        if (seekToMs != null && seekToMs > 0L) {
                            seekTo(seekToMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                            lastAppliedSeekMs = seekToMs
                        }
                        start()
                    }
                    setOnErrorListener { _, what, extra ->
                        isPrepared = false
                        playbackError = "Preview unavailable (media error $what/$extra)."
                        true
                    }
                    runCatching { setVideoURI(Uri.parse(uriString)) }
                        .onFailure { playbackError = "Unable to open video URI for preview." }
                }
            },
            update = { vv ->
                videoViewRef = vv
                if (vv.tag != uriString) {
                    vv.tag = uriString
                    isPrepared = false
                    playbackError = null
                    lastAppliedSeekMs = null
                    runCatching { vv.setVideoURI(Uri.parse(uriString)) }
                        .onFailure { playbackError = "Unable to open video URI for preview." }
                } else if (isPrepared && seekToMs != null && seekToMs != lastAppliedSeekMs) {
                    lastAppliedSeekMs = seekToMs
                    runCatching {
                        vv.seekTo(seekToMs.coerceAtLeast(0L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                    }
                }
                if (editPlan != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    val matrixValues = com.example.media.ColorAndAudioMath.buildPreviewColorMatrix(editPlan.colorGrade)
                    val cm = ColorMatrix(matrixValues)
                    vv.foreground = null
                    runCatching {
                        val filter = ColorMatrixColorFilter(cm)
                        vv.setLayerPaint(android.graphics.Paint().apply { colorFilter = filter })
                    }
                }
            }
        )

        val err = playbackError
        if (err != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
            }
        }

        // Aspect ratio indicator badge when cropped/framed
        val aspectLabel = editPlan?.exportSettings?.aspectRatio?.label
        if (aspectLabel != null && aspectLabel != "Original") {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
                shape = RoundedCornerShape(6.dp),
                color = Color.Black.copy(alpha = 0.62f)
            ) {
                Text(
                    text = "Export $aspectLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        // Safe zone guide overlay for Instagram Reels
        if (editPlan?.showSafeZones == true) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 28.dp, bottom = 52.dp, start = 16.dp, end = 52.dp)
                    .border(1.dp, VerdictAmber.copy(alpha = 0.8f), RoundedCornerShape(6.dp))
            ) {
                Text(
                    text = "REELS SAFE ZONE",
                    style = MaterialTheme.typography.labelSmall,
                    color = VerdictAmber,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        // Live non-destructive timed multi-layer text preview (time-synced with computeTextLayerAnimation)
        val plan = editPlan
        if (plan != null && plan.textLayers.isNotEmpty()) {
            plan.textLayers.filter { it.text.isNotBlank() }.forEach { layer ->
                val anim = com.example.media.ColorAndAudioMath.computeTextLayerAnimation(layer, previewTimeMs) ?: return@forEach
                val effAlpha = anim.first.coerceIn(0f, 1f)
                if (effAlpha <= 0.01f) return@forEach
                val yAlign = when {
                    layer.posY < 0.36f -> Alignment.TopCenter
                    layer.posY > 0.64f -> Alignment.BottomCenter
                    else -> Alignment.Center
                }
                Text(
                    text = layer.text,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = if (layer.isBold) FontWeight.Bold else FontWeight.Normal
                    ),
                    color = Color(layer.colorArgb.toInt()).copy(alpha = effAlpha),
                    modifier = Modifier
                        .align(yAlign)
                        .padding(horizontal = 24.dp, vertical = 36.dp)
                        .then(
                            if (layer.backgroundEnabled) {
                                Modifier
                                    .background(Color(layer.backgroundColorArgb.toInt()).copy(alpha = effAlpha * 0.7f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            } else Modifier
                        )
                )
            }
        } else if (plan != null && plan.textOverlay.isNotBlank()) {
            val align = when (plan.textOverlayPosition) {
                "Center" -> Alignment.Center
                "Bottom-Safe" -> Alignment.BottomCenter
                else -> Alignment.TopCenter
            }
            Text(
                text = plan.textOverlay,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                modifier = Modifier
                    .align(align)
                    .padding(horizontal = 24.dp, vertical = 42.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }

        // Honest preview capability disclosure when edit plan is attached
        if (editPlan != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp),
                shape = RoundedCornerShape(6.dp),
                color = Color.Black.copy(alpha = 0.65f)
            ) {
                Text(
                    text = "Approx. preview • Cuts, speed, audio DSP & shaders apply on export",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
    }
}
