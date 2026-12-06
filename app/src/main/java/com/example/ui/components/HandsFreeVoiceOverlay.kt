package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.HandsFreePhase
import com.example.ui.HandsFreeVoiceState
import com.example.ui.theme.LoomTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun HandsFreeVoiceOverlay(
    state: HandsFreeVoiceState,
    modelName: String?,
    activeModelSupportsAudio: Boolean,
    useNativeAudioInput: Boolean,
    onToggleNativeAudioInput: () -> Unit,
    onToggleMute: () -> Unit,
    onTogglePause: () -> Unit,
    onInterruptAndListen: () -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(enabled = state.isOpen) {
        onClose()
    }

    val surfaceColor = LoomTheme.colors.surface
    val primaryColor = LoomTheme.colors.primary
    val secondaryColor = LoomTheme.colors.secondary
    val tertiaryColor = LoomTheme.colors.tertiary
    val mutedSlate = LoomTheme.colors.onSurfaceVariant

    val orbBaseColor by animateColorAsState(
        targetValue = when (state.phase) {
            HandsFreePhase.LISTENING -> primaryColor
            HandsFreePhase.THINKING -> tertiaryColor
            HandsFreePhase.SPEAKING -> secondaryColor
            HandsFreePhase.PAUSED -> mutedSlate
        },
        animationSpec = tween(durationMillis = 450),
        label = "orbBaseColor",
    )

    val smoothedRms by animateFloatAsState(
        targetValue = state.liveRms.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "smoothedRms",
    )

    val infiniteTransition = rememberInfiniteTransition(label = "voiceOrbPulse")
    val phaseAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orbRotation",
    )
    val breatheScale by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "orbBreathe",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(surfaceColor)
            .drawBehind {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            orbBaseColor.copy(alpha = 0.22f + smoothedRms * 0.14f),
                            surfaceColor.copy(alpha = 0.0f),
                        ),
                        center = Offset(size.width * 0.5f, size.height * 0.40f),
                        radius = size.minDimension * 0.78f,
                    )
                )
            }
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 560.dp)
                .align(Alignment.Center)
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            // Top bar: Model + Phase badge + Close button
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                LoomSurface(
                    shape = RoundedCornerShape(18.dp),
                    color = LoomTheme.colors.surfaceContainerHigh,
                    border = BorderStroke(1.dp, LoomTheme.colors.outlineVariant),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(orbBaseColor)
                        )
                        LoomText(
                            text = when (state.phase) {
                                HandsFreePhase.LISTENING -> "Listening"
                                HandsFreePhase.THINKING -> "Thinking"
                                HandsFreePhase.SPEAKING -> "Speaking"
                                HandsFreePhase.PAUSED -> "Paused"
                            },
                            style = LoomTheme.typography.labelLarge,
                            color = LoomTheme.colors.onSurface,
                        )
                        if (!modelName.isNullOrBlank()) {
                            LoomText(
                                text = "· $modelName",
                                style = LoomTheme.typography.labelSmall,
                                color = LoomTheme.colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 150.dp),
                            )
                        }
                    }
                }

                LoomIconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("hands_free_close_button"),
                ) {
                    LoomIcon(
                        imageVector = LoomIcons.Close,
                        contentDescription = "Exit hands-free voice mode",
                        tint = LoomTheme.colors.onSurface,
                    )
                }
            }

            if (activeModelSupportsAudio) {
                Spacer(modifier = Modifier.height(8.dp))
                LoomFilterChip(
                    selected = useNativeAudioInput,
                    onClick = onToggleNativeAudioInput,
                    leadingIcon = {
                        LoomIcon(
                            imageVector = LoomIcons.GraphicEq,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = {
                        LoomText(
                            text = if (useNativeAudioInput) "Direct Model Audio Input" else "Speech-to-Text Input",
                            style = LoomTheme.typography.labelMedium,
                        )
                    },
                    modifier = Modifier.testTag("hands_free_native_audio_chip"),
                )
            }

            Spacer(modifier = Modifier.weight(0.5f))

            // Audio-Reactive Organic Orb (Tap to interrupt / listen now)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(224.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onInterruptAndListen,
                    )
                    .testTag("hands_free_orb"),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val maxR = size.minDimension / 2f

                    val ring1Scale = breatheScale + smoothedRms * 0.22f
                    val ring2Scale = (2f - breatheScale) * 0.85f + smoothedRms * 0.14f

                    // Outer soft halo
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                orbBaseColor.copy(alpha = 0.24f + smoothedRms * 0.18f),
                                Color.Transparent,
                            ),
                            center = Offset(cx, cy),
                            radius = maxR * ring1Scale.coerceAtMost(1.0f),
                        ),
                        radius = maxR * ring1Scale.coerceAtMost(1.0f),
                        center = Offset(cx, cy),
                    )

                    // Orbiting secondary ring
                    val orbitR = maxR * 0.68f * ring2Scale.coerceIn(0.65f, 0.96f)
                    val ox = cx + cos(phaseAngle.toDouble()).toFloat() * 7.dp.toPx()
                    val oy = cy + sin(phaseAngle.toDouble()).toFloat() * 7.dp.toPx()
                    drawCircle(
                        color = orbBaseColor.copy(alpha = 0.42f),
                        radius = orbitR,
                        center = Offset(ox, oy),
                        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
                    )

                    // Core glowing orb
                    val coreR = maxR * (0.42f + smoothedRms * 0.14f) * (if (state.phase == HandsFreePhase.PAUSED) 0.88f else breatheScale)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                orbBaseColor.copy(alpha = 0.92f),
                                orbBaseColor.copy(alpha = 0.55f),
                            ),
                            center = Offset(cx - coreR * 0.18f, cy - coreR * 0.18f),
                            radius = coreR * 1.15f,
                        ),
                        radius = coreR,
                        center = Offset(cx, cy),
                    )
                }

                LoomIcon(
                    imageVector = when (state.phase) {
                        HandsFreePhase.LISTENING -> LoomIcons.Mic
                        HandsFreePhase.THINKING -> LoomIcons.Psychology
                        HandsFreePhase.SPEAKING -> LoomIcons.VolumeUp
                        HandsFreePhase.PAUSED -> LoomIcons.Pause
                    },
                    contentDescription = "Tap orb to listen immediately",
                    modifier = Modifier.size(34.dp),
                    tint = LoomTheme.colors.onPrimary,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            LoomText(
                text = state.statusHint.ifBlank {
                    when (state.phase) {
                        HandsFreePhase.LISTENING -> "Speak naturally — tap orb anytime"
                        HandsFreePhase.THINKING -> "Generating response..."
                        HandsFreePhase.SPEAKING -> "Tap orb to interrupt"
                        HandsFreePhase.PAUSED -> "Paused — tap Resume below"
                    }
                },
                style = LoomTheme.typography.labelMedium,
                color = LoomTheme.colors.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(18.dp))

            // Live Transcript Window
            LoomSurface(
                shape = RoundedCornerShape(18.dp),
                color = LoomTheme.colors.surfaceContainerLow,
                border = BorderStroke(1.dp, LoomTheme.colors.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                ) {
                    if (state.liveUserTranscript.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            LoomText(
                                text = "YOU",
                                style = LoomTheme.typography.labelSmall,
                                color = LoomTheme.colors.primary,
                            )
                            LoomText(
                                text = state.liveUserTranscript,
                                style = LoomTheme.typography.bodyMedium,
                                color = LoomTheme.colors.onSurface,
                            )
                        }
                    }
                    if (state.liveAssistantTranscript.isNotBlank()) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            LoomText(
                                text = "LOOM",
                                style = LoomTheme.typography.labelSmall,
                                color = LoomTheme.colors.secondary,
                            )
                            LoomText(
                                text = state.liveAssistantTranscript,
                                style = LoomTheme.typography.bodyMedium,
                                color = LoomTheme.colors.onSurface,
                            )
                        }
                    }
                    if (state.liveUserTranscript.isBlank() && state.liveAssistantTranscript.isBlank()) {
                        LoomText(
                            text = "Live voice transcript will appear here as you speak and Loom replies.",
                            style = LoomTheme.typography.bodySmall,
                            color = LoomTheme.colors.onSurfaceVariant,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Bottom Control Dock
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                LoomSurface(
                    onClick = onToggleMute,
                    shape = CircleShape,
                    color = if (state.isMuted) {
                        LoomTheme.colors.errorContainer
                    } else {
                        LoomTheme.colors.surfaceContainerHigh
                    },
                    modifier = Modifier
                        .size(56.dp)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("hands_free_mute_button"),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        LoomIcon(
                            imageVector = if (state.isMuted) LoomIcons.VolumeOff else LoomIcons.VolumeUp,
                            contentDescription = if (state.isMuted) "Unmute spoken replies" else "Mute spoken replies",
                            tint = if (state.isMuted) {
                                LoomTheme.colors.onErrorContainer
                            } else {
                                LoomTheme.colors.onSurface
                            },
                        )
                    }
                }

                LoomSurface(
                    onClick = onTogglePause,
                    shape = CircleShape,
                    color = LoomTheme.colors.primaryContainer,
                    modifier = Modifier
                        .size(64.dp)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("hands_free_pause_button"),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        LoomIcon(
                            imageVector = if (state.phase == HandsFreePhase.PAUSED) {
                                LoomIcons.PlayArrow
                            } else {
                                LoomIcons.Pause
                            },
                            contentDescription = if (state.phase == HandsFreePhase.PAUSED) {
                                "Resume hands-free voice mode"
                            } else {
                                "Pause hands-free voice mode"
                            },
                            modifier = Modifier.size(28.dp),
                            tint = LoomTheme.colors.onPrimaryContainer,
                        )
                    }
                }

                LoomSurface(
                    onClick = onClose,
                    shape = CircleShape,
                    color = LoomTheme.colors.errorContainer,
                    modifier = Modifier
                        .size(56.dp)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("hands_free_end_button"),
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        LoomIcon(
                            imageVector = LoomIcons.Close,
                            contentDescription = "End hands-free session",
                            tint = LoomTheme.colors.onErrorContainer,
                        )
                    }
                }
            }
        }
    }
}
