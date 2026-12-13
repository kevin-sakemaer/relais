package fr.sakemaer.relais.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import fr.sakemaer.relais.features.onboarding.domain.model.RandomDisplayNameGenerator
import fr.sakemaer.relais.shared.ui.components.SharedRelaisBrandBadge
import fr.sakemaer.relais.shared.ui.components.handCursor
import fr.sakemaer.relais.shared.ui.shell.SharedLayoutPolicy
import fr.sakemaer.relais.shared.ui.theme.LocalSharedLanguageTag
import fr.sakemaer.relais.shared.ui.theme.tr

@Composable
fun SharedOnboardingPane(
    initialName: String = "",
    onContinue: (String) -> Unit,
    onImportBackup: (() -> Unit)? = null,
) {
    val isFrench = LocalSharedLanguageTag.current.trim().lowercase().startsWith("fr")
    var displayName by remember(initialName, isFrench) {
        mutableStateOf(initialName.ifBlank { RandomDisplayNameGenerator.generate(isFrench = isFrench) })
    }

    Scaffold { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            val centeredCard = SharedLayoutPolicy.useCenteredOnboardingCard(maxWidth.value.toInt())
            val formContent: @Composable () -> Unit = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(if (centeredCard) 32.dp else 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    SharedRelaisBrandBadge(size = 72.dp)
                    Text(
                        text = tr("onboarding_title"),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = tr("onboarding_subtitle"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text(tr("onboarding_name_label")) },
                        singleLine = true,
                        trailingIcon = {
                            IconButton(
                                onClick = { displayName = RandomDisplayNameGenerator.generate(isFrench = isFrench, exclude = displayName) },
                                modifier = Modifier.handCursor(),
                            ) {
                                Icon(Icons.Default.Casino, contentDescription = null)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        enabled = displayName.isNotBlank(),
                        onClick = { onContinue(displayName.trim()) },
                        modifier = Modifier.fillMaxWidth().handCursor(displayName.isNotBlank()),
                    ) {
                        Text(tr("onboarding_start_btn"))
                    }
                    if (onImportBackup != null) {
                        OutlinedButton(
                            onClick = onImportBackup,
                            modifier = Modifier.fillMaxWidth().handCursor(),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(tr("onboarding_restore_btn"))
                            }
                        }
                    }
                }
            }

            if (centeredCard) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ElevatedCard(
                        modifier = Modifier.widthIn(max = SharedLayoutPolicy.ONBOARDING_CONTENT_MAX_WIDTH_DP.dp).fillMaxWidth(),
                        shape = RoundedCornerShape(28.dp),
                        colors = CardDefaults.elevatedCardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        ),
                    ) {
                        formContent()
                    }
                }
            } else {
                formContent()
            }
        }
    }
}
