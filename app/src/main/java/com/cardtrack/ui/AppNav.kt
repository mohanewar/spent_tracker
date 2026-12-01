package com.cardtrack.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.cardtrack.CardTrackApp
import com.cardtrack.ui.cards.CardsScreen
import com.cardtrack.ui.cards.CardsViewModel
import com.cardtrack.ui.home.HomeScreen
import com.cardtrack.ui.home.HomeViewModel
import com.cardtrack.ui.inbox.InboxScreen
import com.cardtrack.ui.inbox.InboxViewModel
import com.cardtrack.ui.limits.LimitsScreen
import com.cardtrack.ui.limits.LimitsViewModel
import com.cardtrack.ui.settings.SettingsScreen
import com.cardtrack.ui.settings.SettingsViewModel
import com.cardtrack.ui.transactions.ActivityRequest
import com.cardtrack.ui.transactions.TransactionsScreen
import com.cardtrack.ui.transactions.TransactionsViewModel

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("home", "Home", Icons.Rounded.Dashboard),
    Tab("activity", "Activity", Icons.AutoMirrored.Rounded.ReceiptLong),
    Tab("cards", "Cards", Icons.Rounded.CreditCard),
    Tab("limits", "Limits", Icons.Rounded.Savings),
)

private fun NavController.openTab(route: String) = navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
fun CardTrackRoot() {
    val repo = (LocalContext.current.applicationContext as CardTrackApp).container.repository
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val route = backStack?.destination?.route
    // Filters handed from a dashboard tap to Activity.
    var activityRequest by remember { mutableStateOf<ActivityRequest?>(null) }

    // Keep data fresh without a manual pull: on opening the app, then every minute while it's open.
    val appScope = (LocalContext.current.applicationContext as CardTrackApp).container.appScope
    LifecycleResumeEffect(Unit) {
        val job = appScope.launch {
            while (isActive) {
                repo.refresh()
                delay(60_000)
            }
        }
        onPauseOrDispose { job.cancel() }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (tabs.any { it.route == route }) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    tabs.forEach { tab ->
                        NavigationBarItem(
                            selected = route == tab.route,
                            onClick = { nav.openTab(tab.route) },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(tab.label) },
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = "home", modifier = Modifier.padding(padding)) {
            composable("home") {
                HomeScreen(
                    vm = viewModel { HomeViewModel(repo) },
                    onOpenSettings = { nav.navigate("settings") },
                    onOpenInbox = { nav.navigate("inbox") },
                    onOpenActivity = { request ->
                        activityRequest = request
                        nav.openTab("activity")
                    },
                    onOpenCards = { nav.openTab("cards") },
                    onOpenLimits = { nav.openTab("limits") },
                )
            }
            composable("activity") {
                TransactionsScreen(
                    viewModel { TransactionsViewModel(repo) },
                    request = activityRequest,
                    onRequestHandled = { activityRequest = null },
                )
            }
            composable("cards") { CardsScreen(viewModel { CardsViewModel(repo) }) }
            composable("limits") {
                LimitsScreen(viewModel { LimitsViewModel(repo) }, onOpenSettings = { nav.navigate("settings") })
            }
            composable("inbox") {
                InboxScreen(viewModel { InboxViewModel(repo) }, onBack = { nav.popBackStack() })
            }
            composable("settings") {
                SettingsScreen(viewModel { SettingsViewModel(repo) }, onBack = { nav.popBackStack() })
            }
        }
    }
}
