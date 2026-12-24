package app.waypoint

import app.waypoint.ui.SettingsPageScreen
import app.waypoint.ui.SettingsPage
import app.waypoint.ui.PickTarget
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import app.waypoint.ui.ResumeTripDialog
import app.waypoint.session.hasPreciseLocation
import android.Manifest
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.waypoint.session.hasLocationPermission
import app.waypoint.ui.BuilderViewModel
import app.waypoint.ui.NavigationScreen
import app.waypoint.ui.PlanState
import app.waypoint.ui.SavedScreen
import app.waypoint.ui.SearchScreen
import app.waypoint.ui.SettingsScreen
import app.waypoint.ui.TimelineList
import app.waypoint.ui.TimelineScreen
import app.waypoint.ui.TripBuilderScreen
import app.waypoint.ui.WaypointTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val graph = graph
        // A trip already running (app reopened from the notification): go straight to navigation.
        val startDestination = if (graph.session.state.value.active) "navigate" else "builder"
        setContent {
            // Appearance (Settings): light or dark, the colour palette, route colour, day map.
            val look by graph.settings.settings.collectAsState()
            // Settings: the screen stays on whenever Waypoint is open (navigation keeps it on anyway).
            androidx.compose.runtime.LaunchedEffect(look.keepScreenOn) {
                if (look.keepScreenOn) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            val systemDark = isSystemInDarkTheme()
            val dark = when (look.themeMode) {
                app.waypoint.data.ThemeMode.SYSTEM -> systemDark
                app.waypoint.data.ThemeMode.LIGHT -> false
                app.waypoint.data.ThemeMode.DARK -> true
            }
            WaypointTheme(dark = dark, settings = look) {
                val nav = rememberNavController()
                val vm: BuilderViewModel = viewModel()
                val session = graph.session

                // Ask once for location so "Current location" works when planning.
                val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.refreshLocation() }
                LaunchedEffect(Unit) {
                    if (!hasLocationPermission()) {
                        askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    }
                }

                // Start needs location (and, on Android 13+, notifications for the trip card).
                val startPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
                    val plan = (vm.plan.value as? PlanState.Ready)?.plan
                    if (hasPreciseLocation() && plan != null) {
                        session.start(plan)
                        nav.navigate("navigate") { launchSingleTop = true }
                    } else if (result.isNotEmpty()) {
                        // "Approximate" can be a kilometre out: turn-by-turn would be nonsense.
                        val text = if (hasLocationPermission()) "Navigation needs your precise location: allow it in Waypoint's permissions" else "Navigation needs location access"
                        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
                    }
                }
                fun toBuilder() {
                    if (!nav.popBackStack("builder", inclusive = false)) nav.navigate("builder") { popUpTo(0) }
                }
                fun startTrip() {
                    val perms = buildList {
                        // Asked together: Android 12 ignores a request for precise location alone.
                        add(Manifest.permission.ACCESS_FINE_LOCATION)
                        add(Manifest.permission.ACCESS_COARSE_LOCATION)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    startPermissions.launch(perms.toTypedArray())
                }

                // A trip started elsewhere (the car screen) shows here too.
                LaunchedEffect(Unit) {
                    session.state.map { it.active }.distinctUntilChanged().collect { active ->
                        if (active && nav.currentDestination?.route !in setOf("navigate", "live-timeline")) nav.navigate("navigate") { launchSingleTop = true }
                    }
                }

                val adding by vm.adding.collectAsState()
                LaunchedEffect(Unit) {
                    session.state.collect { s -> if (s.active) s.plan?.let { vm.followRunning(it.trip) } else vm.doneAdding() }
                }

                // A trip was under way when Android closed the app: carry on, or not.
                val unfinished by session.resumable.collectAsState()
                unfinished?.let { saved ->
                    ResumeTripDialog(
                        saved,
                        onResume = {
                            if (hasPreciseLocation()) {
                                session.resume()
                                nav.navigate("navigate") { launchSingleTop = true }
                            } else {
                                askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                            }
                        },
                        onEnd = session::dismissResumable,
                    )
                }

                Surface(Modifier.fillMaxSize()) {
                    NavHost(nav, startDestination = startDestination) {
                        composable("builder") {
                            TripBuilderScreen(
                                vm = vm,
                                dark = dark,
                                onSearch = { target -> vm.pickTarget = target; nav.navigate("search") },
                                onTimeline = { nav.navigate("timeline") },
                                onStart = ::startTrip,
                                onSaved = { nav.navigate("saved") },
                                onSettings = { nav.navigate("settings") },
                            )
                        }
                        composable("search") { SearchScreen(vm) { nav.popBackStack() } }
                        composable("timeline") { TimelineScreen(vm) { nav.popBackStack() } }
                        composable("saved") { SavedScreen(vm) { nav.popBackStack() } }
                        composable("settings") { SettingsScreen(onOpen = { page -> nav.navigate("settings/${page.name}") }) { nav.popBackStack() } }
                        composable("settings/{page}") { entry ->
                            val page = SettingsPage.entries.firstOrNull { it.name == entry.arguments?.getString("page") } ?: SettingsPage.ABOUT
                            SettingsPageScreen(page, onLicences = { nav.navigate("licences") }) { nav.popBackStack() }
                        }
                        composable("licences") { app.waypoint.ui.LicencesScreen { nav.popBackStack() } }
                        composable("navigate") {
                            NavigationScreen(
                                session = session,
                                music = graph.music,
                                dark = dark,
                                onTimeline = { nav.navigate("live-timeline") },
                                onExit = ::toBuilder,
                                // Arrived: back to the empty map, not to the route just driven.
                                onFinished = { vm.finished(); toBuilder() },
                                onAddStop = { vm.pickTarget = PickTarget.DuringTrip; nav.navigate("search") },
                                adding = adding,
                                onAdded = vm::doneAdding,
                            )
                        }
                        composable("live-timeline") {
                            val s by session.state.collectAsState()
                            Scaffold(
                                topBar = {
                                    TopAppBar(
                                        title = { Text("Trip timeline") },
                                        navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                                    )
                                },
                            ) { pad -> s.plan?.let { TimelineList(it, Modifier.padding(pad)) } }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        graph.music.refreshAccess()
    }
}
