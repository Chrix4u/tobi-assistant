package com.lightworldtech.tobiassistant.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.ui.settings.openAccessibilitySettings

/**
 * First-run onboarding (TA-001A §4): three short, spoken-friendly pages that
 * explain what Tobi does, state the offline privacy promise and introduce
 * Tobi Screen (TA-003) — which the user enables in Android's own settings and
 * can always turn off again. Skippable;
 * never blocks an existing user after upgrade (schema/settings migrations
 * run independently of this gate).
 */
@Composable
fun OnboardingScreen(app: TobiApplication, onFinished: () -> Unit) {
    var page by remember { mutableStateOf(0) }

    fun finish() {
        app.settings.update { it.copy(onboardingDone = true) }
        onFinished()
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // brand dot
            androidx.compose.foundation.layout.Box(
                Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.primary)
            ) {
                androidx.compose.foundation.layout.Box(
                    Modifier
                        .padding(16.dp)
                        .size(18.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(MaterialTheme.colorScheme.onPrimary)
                )
            }
            Spacer(Modifier.height(20.dp))

            val title = stringResource(
                when (page) {
                    1 -> R.string.onboarding_privacy_title
                    2 -> R.string.onboarding_screen_title
                    else -> R.string.onboarding_welcome_title
                }
            )
            val body = stringResource(
                when (page) {
                    1 -> R.string.onboarding_privacy_body
                    2 -> R.string.onboarding_screen_body
                    else -> R.string.onboarding_welcome_body
                }
            )
            Text(
                title,
                style = MaterialTheme.typography.headlineMedium,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { heading() }
            )
            Spacer(Modifier.height(12.dp))
            Text(
                body,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(28.dp))

            Button(
                onClick = { if (page < 2) page++ else finish() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    stringResource(if (page < 2) R.string.onboarding_next else R.string.onboarding_start),
                    style = MaterialTheme.typography.titleMedium
                )
            }
            // TA-003: optional — Tobi never enables its screen reader itself;
            // the user does it in Android's accessibility settings.
            val context = androidx.compose.ui.platform.LocalContext.current
            if (page == 2) {
                OutlinedButton(
                    onClick = { openAccessibilitySettings(context) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.onboarding_screen_action))
                }
            }
            OutlinedButton(
                onClick = { finish() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.onboarding_start))
            }
        }
    }
}
