package dev.wolsey.windowtimer.ui.settings

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.sync.Auth
import dev.wolsey.windowtimer.data.sync.SyncAccount
import dev.wolsey.windowtimer.data.sync.SyncStatus

/** What the sign-in form holds while it's being filled in. */
data class SignInForm(
    val addresses: String = "",
    val email: String = "",
    val password: String = "",
    val busy: Boolean = false,
    val error: String? = null
)

/**
 * Signing in to the team's server, and how syncing is going. The phone works the same
 * without it; signed in, it shares jobs, runs, visits, people, types and crews.
 */
@Composable
fun SyncSection(
    auth: Auth?,
    status: SyncStatus,
    owner: Person?,
    form: SignInForm,
    onFormChange: (SignInForm) -> Unit,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSyncNow: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Sync", style = MaterialTheme.typography.titleMedium)
        Text(
            "Share jobs, runs, visits, people and crews with your crew through your team's " +
                    "server. This phone keeps working without it and catches up when it can.",
            style = MaterialTheme.typography.bodySmall
        )

        val badAddress = form.addresses.lines().map { it.trim() }.filter { it.isNotEmpty() }
            .firstNotNullOfOrNull { SyncAccount.problemWith(it) }
        OutlinedTextField(
            value = form.addresses,
            onValueChange = { onFormChange(form.copy(addresses = it.take(500), error = null)) },
            label = { Text("Server addresses") },
            supportingText = {
                Text(
                    badAddress ?: "One per line, such as your Tailscale and public addresses. " +
                    "The one that last worked is tried first."
                )
            },
            isError = badAddress != null,
            minLines = 2,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth()
        )

        if (auth == null || status.needsSignIn) {
            if (auth != null) {
                Text(
                    "The server no longer accepts this phone's sign-in. Sign in again to keep syncing; " +
                            "nothing on this phone is lost.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            OutlinedTextField(
                value = form.email,
                onValueChange = { onFormChange(form.copy(email = it.take(200), error = null)) },
                label = { Text("Email") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = form.password,
                onValueChange = { onFormChange(form.copy(password = it.take(200), error = null)) },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )
            form.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            Button(
                onClick = onSignIn,
                enabled = !form.busy && badAddress == null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (form.busy) "Signing in…" else if (auth == null) "Sign in" else "Sign in again")
            }
            if (auth != null) {
                OutlinedButton(onClick = onSignOut, modifier = Modifier.fillMaxWidth()) { Text("Sign out") }
            }
            return@Column
        }

        Text(
            "Signed in as ${auth.email}" + if (auth.isAdmin) " (admin)" else "",
            style = MaterialTheme.typography.bodyLarge
        )
        Text(statusLine(status), style = MaterialTheme.typography.bodyMedium)
        status.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        if (status.refused.isNotEmpty()) {
            Text("Not saved on the server:", style = MaterialTheme.typography.bodyMedium)
            status.refused.take(5).forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
        }
        if (owner != null && owner.userId != auth.userId) {
            Text(
                if (owner.name.trim().equals("Me", ignoreCase = true)) {
                    "Your runs list you as \"Me\", which stays on this phone. Rename yourself under " +
                            "People to share it, and ask an admin to link that person to your account."
                } else {
                    "\"${owner.name}\" isn't linked to your account yet. Ask an admin to link it on the " +
                            "server; until then you can't change your own paces."
                },
                style = MaterialTheme.typography.bodySmall
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onSyncNow, enabled = !status.running, modifier = Modifier.weight(1f)) {
                Text("Sync now")
            }
            OutlinedButton(onClick = onSignOut, modifier = Modifier.weight(1f)) { Text("Sign out") }
        }
    }
}

private fun statusLine(status: SyncStatus): String = when {
    status.running -> "Syncing…"
    status.lastSyncAt == 0L -> "Not synced yet."
    else -> "Last synced " + DateUtils.getRelativeTimeSpanString(
        status.lastSyncAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
    ) + "."
}
