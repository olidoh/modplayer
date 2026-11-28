@file:OptIn(ExperimentalMaterial3Api::class)

package de.olidoh.modplayer.ui

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import de.olidoh.modplayer.container
import kotlinx.coroutines.flow.StateFlow
import de.olidoh.modplayer.ui.screens.*

object Routes {
    const val HOME = "home"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"
    const val PLAYER = "player"
    const val RADIO_SEARCH = "radio_search"
    const val FOLDER = "folder"
    const val PLAYLIST = "playlist/{id}"
    const val TRACKS = "tracks/{kind}/{value}"

    fun playlist(id: Long) = "playlist/$id"
    fun tracks(kind: String, value: String) = "tracks/$kind/${Uri.encode(value)}"
}

private data class Tab(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

@Composable
fun ModplayerRoot(onSignIn: () -> Unit, homeRequests: StateFlow<Int>) {
    val c = LocalContext.current.container
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    val playerState by c.player.state.collectAsStateWithLifecycle()
    val homeRequest by homeRequests.collectAsStateWithLifecycle()
    LaunchedEffect(homeRequest) {
        if (homeRequest > 0) nav.navigate(Routes.HOME) {
            popUpTo(nav.graph.id) { inclusive = true }
            launchSingleTop = true
        }
    }

    val tabs = listOf(
        Tab(Routes.HOME, "Start", Icons.Filled.Home),
        Tab(Routes.LIBRARY, "Bibliothek", Icons.Filled.LibraryMusic),
        Tab(Routes.SETTINGS, "Einstellungen", Icons.Filled.Settings),
    )

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (route != Routes.PLAYER) {
                Column {
                    if (playerState.mediaId != null) {
                        MiniPlayer(playerState, onOpen = { nav.navigate(Routes.PLAYER) })
                    }
                    NavigationBar {
                        tabs.forEach { tab ->
                            NavigationBarItem(
                                selected = route == tab.route,
                                onClick = {
                                    nav.navigate(tab.route) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(tab.icon, contentDescription = null) },
                                label = { Text(tab.label) },
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = Routes.HOME, modifier = Modifier.padding(padding)) {
            composable(Routes.HOME) { HomeScreen(nav) }
            composable(Routes.LIBRARY) { LibraryScreen(nav) }
            composable(Routes.SETTINGS) { SettingsScreen(nav, onSignIn) }
            composable(Routes.PLAYER) { PlayerScreen(onClose = { nav.popBackStack() }) }
            composable(Routes.RADIO_SEARCH) { RadioSearchScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.FOLDER) { FolderPickerScreen(onDone = { nav.popBackStack() }) }
            composable(Routes.PLAYLIST, arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                PlaylistScreen(it.arguments?.getLong("id") ?: 0L, onBack = { nav.popBackStack() })
            }
            composable(Routes.TRACKS) {
                TracksScreen(
                    kind = it.arguments?.getString("kind").orEmpty(),
                    value = Uri.decode(it.arguments?.getString("value").orEmpty()),
                    onBack = { nav.popBackStack() },
                )
            }
        }
    }
}
