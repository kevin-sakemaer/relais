package fr.sakemaer.relais.features.location.presentation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import fr.sakemaer.relais.features.location.domain.model.ContactLocationPoint
import fr.sakemaer.relais.features.location.domain.model.ContactTelemetryReading
import fr.sakemaer.relais.shared.ui.components.SharedTelemetryEmptyView
import fr.sakemaer.relais.shared.ui.components.SharedTelemetryLoadingView
import fr.sakemaer.relais.shared.ui.components.SharedTelemetrySensorsContent

@Composable
fun ContactTelemetrySensorsContent(
    reading: ContactTelemetryReading?,
    selectedPoint: ContactLocationPoint?,
    modifier: Modifier = Modifier,
) = SharedTelemetrySensorsContent(
    reading = reading,
    selectedPoint = selectedPoint,
    modifier = modifier,
)

@Composable
fun ContactTelemetryEmptyView(
    contactName: String,
    onRequestTelemetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
) = SharedTelemetryEmptyView(
    contactName = contactName,
    onRequestTelemetry = onRequestTelemetry,
    modifier = modifier,
)

@Composable
fun ContactTelemetryLoadingView(
    modifier: Modifier = Modifier,
) = SharedTelemetryLoadingView(modifier = modifier)
