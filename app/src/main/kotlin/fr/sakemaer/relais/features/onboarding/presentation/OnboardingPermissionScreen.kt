package fr.sakemaer.relais.features.onboarding.presentation

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.R
import fr.sakemaer.relais.features.onboarding.domain.model.OnboardingPermissionProgress
import fr.sakemaer.relais.features.onboarding.domain.model.OnboardingPermissionStep
import fr.sakemaer.relais.ui.navigation.RelaisAdaptiveLayoutPolicy

private data class PermissionStepUiSpec(
    @DrawableRes val illustrationRes: Int,
    @StringRes val titleRes: Int,
    @StringRes val descRes: Int,
)

private fun specFor(step: OnboardingPermissionStep): PermissionStepUiSpec = when (step) {
    OnboardingPermissionStep.NOTIFICATIONS -> PermissionStepUiSpec(
        illustrationRes = R.drawable.ic_onboarding_perm_notifications,
        titleRes = R.string.onboarding_perm_notifications_title,
        descRes = R.string.onboarding_perm_notifications_desc,
    )
    OnboardingPermissionStep.MICROPHONE -> PermissionStepUiSpec(
        illustrationRes = R.drawable.ic_onboarding_perm_microphone,
        titleRes = R.string.onboarding_perm_microphone_title,
        descRes = R.string.onboarding_perm_microphone_desc,
    )
    OnboardingPermissionStep.CAMERA -> PermissionStepUiSpec(
        illustrationRes = R.drawable.ic_onboarding_perm_camera,
        titleRes = R.string.onboarding_perm_camera_title,
        descRes = R.string.onboarding_perm_camera_desc,
    )
    OnboardingPermissionStep.BLUETOOTH -> PermissionStepUiSpec(
        illustrationRes = R.drawable.ic_onboarding_perm_bluetooth,
        titleRes = R.string.onboarding_perm_bluetooth_title,
        descRes = R.string.onboarding_perm_bluetooth_desc,
    )
    OnboardingPermissionStep.LOCATION -> PermissionStepUiSpec(
        illustrationRes = R.drawable.ic_onboarding_perm_location,
        titleRes = R.string.onboarding_perm_location_title,
        descRes = R.string.onboarding_perm_location_desc,
    )
    OnboardingPermissionStep.BACKGROUND_LOCATION -> PermissionStepUiSpec(
        illustrationRes = R.drawable.ic_onboarding_perm_background_location,
        titleRes = R.string.onboarding_perm_background_location_title,
        descRes = R.string.onboarding_perm_background_location_desc,
    )
    OnboardingPermissionStep.BATTERY_OPTIMIZATION -> PermissionStepUiSpec(
        illustrationRes = R.drawable.ic_onboarding_perm_battery,
        titleRes = R.string.onboarding_perm_battery_title,
        descRes = R.string.onboarding_perm_battery_desc,
    )
    OnboardingPermissionStep.FULL_SCREEN_CALLS -> PermissionStepUiSpec(
        illustrationRes = R.drawable.ic_onboarding_perm_fullscreen_calls,
        titleRes = R.string.onboarding_perm_fullscreen_calls_title,
        descRes = R.string.onboarding_perm_fullscreen_calls_desc,
    )
    OnboardingPermissionStep.CALL_OVERLAY -> PermissionStepUiSpec(
        illustrationRes = R.drawable.ic_onboarding_perm_call_overlay,
        titleRes = R.string.onboarding_perm_call_overlay_title,
        descRes = R.string.onboarding_perm_call_overlay_desc,
    )
}

@Composable
fun OnboardingPermissionScreen(
    progress: OnboardingPermissionProgress,
    opensSettingsHint: Boolean,
    requestInFlight: Boolean,
    onAccept: () -> Unit,
    onSkip: () -> Unit,
) {
    val ratio = (progress.currentIndex.toFloat() / progress.totalSteps.coerceAtLeast(1)).coerceIn(0f, 1f)

    val contentWizard: @Composable (Modifier, Boolean) -> Unit = { containerModifier, isCard ->
        Column(
            modifier = containerModifier,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.onboarding_perm_step_counter, progress.currentIndex, progress.totalSteps),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { ratio },
                strokeCap = StrokeCap.Round,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
            )

            AnimatedContent(
                targetState = progress.step,
                transitionSpec = {
                    (slideInHorizontally { it / 4 } + fadeIn()) togetherWith
                        (slideOutHorizontally { -it / 4 } + fadeOut())
                },
                label = "onboarding_perm_step",
                modifier = Modifier
                    .weight(1f, fill = !isCard)
                    .fillMaxWidth(),
            ) { step ->
                val spec = specFor(step)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .let { if (isCard) it else it.fillMaxSize() }
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = if (isCard) 24.dp else 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    RelaisOnboardingPermissionArtwork(
                        drawableRes = spec.illustrationRes,
                        contentDescription = stringResource(spec.titleRes),
                    )
                    Spacer(Modifier.height(24.dp))
                    Text(
                        text = stringResource(spec.titleRes),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(spec.descRes),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    if (opensSettingsHint) {
                        Spacer(Modifier.height(16.dp))
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                text = stringResource(R.string.onboarding_perm_opens_settings),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }

            Button(
                onClick = onAccept,
                enabled = !requestInFlight,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Text(stringResource(R.string.onboarding_perm_accept))
            }
            Spacer(Modifier.height(8.dp))
            TextButton(
                onClick = onSkip,
                enabled = !requestInFlight,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text(stringResource(R.string.onboarding_perm_skip))
            }
        }
    }

    Scaffold { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
            contentAlignment = Alignment.Center,
        ) {
            val useCard = RelaisAdaptiveLayoutPolicy.useCenteredOnboardingCard(maxWidth.value.toInt())
            if (useCard) {
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .padding(24.dp)
                        .widthIn(max = RelaisAdaptiveLayoutPolicy.ONBOARDING_CONTENT_MAX_WIDTH_DP.dp)
                        .heightIn(max = RelaisAdaptiveLayoutPolicy.ONBOARDING_PERMISSION_MAX_HEIGHT_DP.dp)
                        .fillMaxWidth(),
                ) {
                    contentWizard(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp, vertical = 28.dp),
                        true,
                    )
                }
            } else {
                contentWizard(
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    false,
                )
            }
        }
    }
}

@Composable
private fun RelaisOnboardingPermissionArtwork(
    @DrawableRes drawableRes: Int,
    contentDescription: String,
) {
    Box(
        modifier = Modifier.size(188.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color(0xFF1B94AB).copy(alpha = 0.14f),
                radius = size.minDimension * 0.49f,
                style = Stroke(width = 2.dp.toPx()),
            )
            drawCircle(
                color = Color(0xFF72F2EB).copy(alpha = 0.24f),
                radius = size.minDimension * 0.43f,
                style = Stroke(width = 1.6.dp.toPx()),
            )
        }
        Box(
            modifier = Modifier
                .size(144.dp)
                .clip(RoundedCornerShape(34.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_launcher_background),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(1.38f),
            )
            Image(
                painter = painterResource(drawableRes),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .scale(1.12f),
            )
        }
    }
}
