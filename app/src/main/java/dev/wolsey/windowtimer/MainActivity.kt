package dev.wolsey.windowtimer

import dev.wolsey.windowtimer.data.sync.Sync
import dev.wolsey.windowtimer.data.db.AppDatabase
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.wolsey.windowtimer.data.LegacyImport
import dev.wolsey.windowtimer.data.store.PersonStore
import dev.wolsey.windowtimer.data.store.TypeStore
import dev.wolsey.windowtimer.ui.history.HistoryScreen
import dev.wolsey.windowtimer.ui.jobs.JobsScreen
import dev.wolsey.windowtimer.ui.route.RouteScreen
import dev.wolsey.windowtimer.ui.settings.SettingsScreen
import dev.wolsey.windowtimer.ui.timer.TimerScreen
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/**
 * The app's one activity. On creation it runs any pending database upgrade, imports data from the
 * first versions once, makes sure the Standard window type and the owner exist, and shows the
 * screens.
 */
class MainActivity : ComponentActivity() {
    /** Each time the app comes to the front, sync if signed in. */
    override fun onStart() {
        super.onStart()
        Sync.onAppOpen(applicationContext, lifecycleScope)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Before anything reads settings that hold record ids (the last crew, a run in
        // progress), which an upgrade may rewrite. Only waits when there's an upgrade to run.
        AppDatabase.upgradeBeforeReadingSettings(applicationContext)
        lifecycleScope.launch {
            LegacyImport.runIfNeeded(applicationContext)
            TypeStore.ensureStandard(applicationContext)
            PersonStore.ensureOwner(applicationContext)
        }
        setContent {
            val dark = isSystemInDarkTheme()
            val colors = when {
                Build.VERSION.SDK_INT >= 31 ->
                    if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = colors) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AppNavHost()
                }
            }
        }
    }
}

/** The app's screens. Each one's own state, ViewModels included, lasts while it's on the back stack. */
private sealed interface Destination {
    @Serializable data object Timer : Destination
    @Serializable data object Settings : Destination
    @Serializable data object History : Destination
    @Serializable data object Route : Destination
    @Serializable data object Jobs : Destination
}

/**
 * Moves between the screens. The Timer is always at the bottom of the back stack, so what's
 * entered on it stays while another screen is open; the others start fresh on each visit.
 */
@Composable
private fun AppNavHost() {
    val nav = rememberNavController()
    // Double taps can't stack a screen twice, and Back from a screen never pops the Timer.
    val open: (Destination) -> Unit = { nav.navigate(it) { launchSingleTop = true } }
    val back: () -> Unit = { nav.popBackStack(Destination.Timer, inclusive = false) }

    NavHost(navController = nav, startDestination = Destination.Timer) {
        composable<Destination.Timer> {
            TimerScreen(
                onOpenSettings = { open(Destination.Settings) },
                onOpenHistory = { open(Destination.History) },
                onOpenRoute = { open(Destination.Route) },
                onOpenJobs = { open(Destination.Jobs) }
            )
        }
        composable<Destination.Settings> { SettingsScreen(onBack = back) }
        composable<Destination.History> { HistoryScreen(onBack = back) }
        composable<Destination.Route> { RouteScreen(onBack = back) }
        composable<Destination.Jobs> { JobsScreen(onBack = back) }
    }
}
