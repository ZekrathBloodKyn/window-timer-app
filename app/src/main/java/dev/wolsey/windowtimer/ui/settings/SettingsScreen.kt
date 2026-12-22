package dev.wolsey.windowtimer.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * Everything that can be set up: sync, the shop, routing, window types, people, crews and alerts.
 * Its values and what changing them does are in [SettingsViewModel]; each change is saved
 * as it's made.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit, viewModel: SettingsViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Settings", style = MaterialTheme.typography.headlineMedium)
        }

        SyncSection(
            auth = state.auth,
            status = state.syncStatus,
            owner = state.owner,
            form = viewModel.signInForm,
            onFormChange = viewModel::onSignInFormChange,
            onSignIn = viewModel::signIn,
            onSignOut = viewModel::signOut,
            onSyncNow = viewModel::syncNow
        )

        ShopAddressSection(viewModel.shopAddress, viewModel::onShopAddressChange)

        RoutingSection(viewModel.apiKey, viewModel::onApiKeyChange)

        WindowTypesSection(
            state.types, state.editingType, viewModel.typeEditor, viewModel::deleteType,
            canEditPaces = state.paceRules.canEditTypePaces
        )

        PeopleSection(
            state.people, state.types, state.editingPerson, viewModel.personEditor, viewModel::deletePerson,
            rules = state.paceRules
        )

        CrewsSection(state.people, state.crews, state.editingCrew, viewModel.crewEditor, viewModel::deleteCrew)

        IntervalsSection(state.plan, viewModel::setPlan)

        state.alerts.forEachIndexed { index, config ->
            AlertEditor(
                index = index,
                config = config,
                onChange = { updated -> viewModel.setAlert(index, updated) },
                onUseFile = { viewModel.useSoundFile(index, it) },
                onUseBeeps = { viewModel.useBeeps(index) },
                testing = viewModel.testing == index,
                onTest = { viewModel.toggleTest(index) }
            )
        }

        OutlinedButton(
            onClick = viewModel::resetAlerts,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Reset alerts to defaults")
        }
    }
}