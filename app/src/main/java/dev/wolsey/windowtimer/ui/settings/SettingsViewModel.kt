package dev.wolsey.windowtimer.ui.settings

import android.app.Application
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.wolsey.windowtimer.alerts.AlertConfig
import dev.wolsey.windowtimer.alerts.AlertSettings
import dev.wolsey.windowtimer.alerts.Alerts
import dev.wolsey.windowtimer.data.RoutingSettings
import dev.wolsey.windowtimer.data.ShopSettings
import dev.wolsey.windowtimer.data.db.Person
import dev.wolsey.windowtimer.data.db.SavedCrew
import dev.wolsey.windowtimer.data.db.WindowType
import dev.wolsey.windowtimer.data.store.PersonStore
import dev.wolsey.windowtimer.data.sync.Auth
import dev.wolsey.windowtimer.data.sync.Sync
import dev.wolsey.windowtimer.data.sync.SyncAccount
import dev.wolsey.windowtimer.data.sync.SyncStatus
import dev.wolsey.windowtimer.data.store.SavedCrewStore
import dev.wolsey.windowtimer.data.store.TypeStore
import dev.wolsey.windowtimer.timer.IntervalPlan
import dev.wolsey.windowtimer.timer.IntervalSettings
import dev.wolsey.windowtimer.ui.Editing
import dev.wolsey.windowtimer.ui.NameCheckedEditor
import dev.wolsey.windowtimer.ui.saveThenToast
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Everything the Settings screen draws, apart from the two text settings (see [SettingsViewModel]). */
data class SettingsUiState(
    val types: List<WindowType> = emptyList(),
    val people: List<Person> = emptyList(),
    val crews: List<SavedCrew> = emptyList(),
    val plan: IntervalPlan,
    val alerts: List<AlertConfig>,
    val editingType: Editing<WindowType>? = null,
    val editingPerson: Editing<Person>? = null,
    val editingCrew: Editing<SavedCrew>? = null,
    val auth: Auth? = null,
    val syncStatus: SyncStatus = SyncStatus()
) {
    val paceRules: PaceRules get() = PaceRules(auth)
    val owner: Person? get() = people.firstOrNull { it.isOwner }
}

/**
 * The Settings screen's values and what changing them does. Each change is saved as it's
 * made, as before. It belongs to the screen's visit.
 */
class SettingsViewModel(private val app: Application) : AndroidViewModel(app) {

    // The two text settings are Compose state, so their fields read what's typed straight back.
    var shopAddress: String by mutableStateOf(ShopSettings.load(app))
        private set
    var apiKey: String by mutableStateOf(RoutingSettings.apiKey(app))
        private set

    private val plan = MutableStateFlow(IntervalSettings.load(app))
    private val alerts = MutableStateFlow(AlertSettings.load(app))

    val typeEditor = NameCheckedEditor<WindowType>(viewModelScope) { TypeStore.save(app, it) }
    val personEditor = NameCheckedEditor<Person>(viewModelScope) { PersonStore.save(app, it) }
    val crewEditor = NameCheckedEditor<SavedCrew>(viewModelScope) { SavedCrewStore.save(app, it) }

    val state: StateFlow<SettingsUiState> =
        combine(
            listOf<Flow<Any?>>(
                TypeStore.types(app), PersonStore.people(app), SavedCrewStore.crews(app), plan, alerts,
                typeEditor.state, personEditor.state, crewEditor.state,
                SyncAccount.auth(app), SyncAccount.status
            )
        ) { v ->
            @Suppress("UNCHECKED_CAST")
            SettingsUiState(
                types = v[0] as List<WindowType>,
                people = v[1] as List<Person>,
                crews = v[2] as List<SavedCrew>,
                plan = v[3] as IntervalPlan,
                alerts = v[4] as List<AlertConfig>,
                editingType = v[5] as Editing<WindowType>?,
                editingPerson = v[6] as Editing<Person>?,
                editingCrew = v[7] as Editing<SavedCrew>?,
                auth = v[8] as Auth?,
                syncStatus = v[9] as SyncStatus
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            SettingsUiState(plan = plan.value, alerts = alerts.value)
        )

    /** Saves the shop's address as it's typed. */
    fun onShopAddressChange(text: String) {
        shopAddress = text.take(120)
        ShopSettings.save(app, shopAddress)
    }

    /** Saves the OpenRouteService key as it's typed. */
    fun onApiKeyChange(text: String) {
        apiKey = text.trim().take(200)
        RoutingSettings.saveApiKey(app, apiKey)
    }

    /** Saves the alert spacing. */
    fun setPlan(next: IntervalPlan) {
        plan.value = next
        IntervalSettings.save(app, next)
    }

    /** Saves one alert's sound settings. */
    fun setAlert(index: Int, config: AlertConfig) {
        alerts.update { list -> list.toMutableList().also { it[index] = config } }
        AlertSettings.save(app, index, config)
    }

    /** Every alert back to its default, with any chosen sound file removed. */
    fun resetAlerts() {
        AlertSettings.defaults.forEachIndexed { index, default ->
            AlertSettings.deleteSound(app, index)
            AlertSettings.save(app, index, default)
        }
        alerts.value = AlertSettings.defaults.toList()
    }

    /**
     * Copies a picked sound file in for alert [index]. The copy and any error toast finish
     * even if Settings closes; the alert shows the file's name if the screen's still open.
     */
    fun useSoundFile(index: Int, uri: Uri) {
        viewModelScope.launch {
            val name = app.saveThenToast(
                messageFor = { if (it == null) "Couldn't use that file (must be audio, under 10 MB)" else null },
                length = Toast.LENGTH_LONG
            ) { AlertSettings.useSoundFile(app, index, uri) }
            if (name != null) setAlert(index, alerts.value[index].copy(customName = name))
        }
    }

    /** Back to generated beeps for alert [index], removing its sound file. */
    fun useBeeps(index: Int) {
        AlertSettings.deleteSound(app, index)
        setAlert(index, alerts.value[index].copy(customName = null))
    }

    /** The alert being played by its Test button, if one is. */
    var testing: Int? by mutableStateOf(null)
        private set
    private var testJob: Job? = null

    /** Plays alert [index] as set now, or stops it if it's the one playing. */
    fun toggleTest(index: Int) {
        testJob?.cancel()
        Alerts.stop()
        if (testing == index) {
            testing = null
            return
        }
        val config = alerts.value[index]
        Alerts.play(app, index, config)
        testing = index
        testJob = viewModelScope.launch {
            // Back to "Test" once the sound has finished on its own.
            delay(Alerts.durationMs(app, index, config) + 200)
            testing = null
        }
    }

    /** Deletes a window type. Standard can't be deleted. */
    fun deleteType(type: WindowType) {
        viewModelScope.launch { TypeStore.delete(app, type) }
    }

    /** Deletes a person. The owner can't be deleted; history keeps their name. */
    fun deletePerson(person: Person) {
        viewModelScope.launch { PersonStore.delete(app, person) }
    }

    // ---- sync

    /** The sign-in form, as typed. Server addresses are saved when signing in. */
    var signInForm: SignInForm by mutableStateOf(
        SignInForm(addresses = SyncAccount.addresses(app).joinToString("\n"))
    )
        private set

    /**
     * Updates the sign-in form. When already signed in, changed addresses are saved straight away
     * if every one is usable.
     */
    fun onSignInFormChange(form: SignInForm) {
        val addressesChanged = form.addresses != signInForm.addresses
        signInForm = form
        // Signed in, an address edit applies from the next sync, if every line is usable.
        if (addressesChanged && state.value.auth != null) {
            val list = form.addresses.lines().map { it.trim().trimEnd('/') }.filter { it.isNotEmpty() }
            if (list.isNotEmpty() && list.none { SyncAccount.problemWith(it) != null }) {
                SyncAccount.saveAddresses(app, list)
            }
        }
    }

    /** Signs in with what's in the form. The password is cleared either way. */
    fun signIn() {
        val form = signInForm
        signInForm = form.copy(busy = true, error = null)
        viewModelScope.launch {
            val problem = Sync.signIn(app, form.addresses.lines(), form.email, form.password)
            // Forget the password either way; keep the email for another try.
            signInForm = signInForm.copy(busy = false, error = problem, password = "")
        }
    }

    /** Signs out. The data stays on the phone. */
    fun signOut() {
        viewModelScope.launch { Sync.signOut(app) }
    }

    /** Asks for a sync now. */
    fun syncNow() = Sync.requestNow(app)

    /** Deletes a saved crew. */
    fun deleteCrew(crew: SavedCrew) {
        viewModelScope.launch { SavedCrewStore.delete(app, crew.id) }
    }
}
