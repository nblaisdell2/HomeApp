package com.nblaisdell.home.ui.navigation

import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.filterNotNull
import androidx.compose.ui.Modifier
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.nblaisdell.home.ui.screens.alarms.AlarmsScreen
import com.nblaisdell.home.ui.screens.calendar.CalendarScreen
import com.nblaisdell.home.ui.screens.home.HomeScreen
import com.nblaisdell.home.ui.screens.hours.AvailableHoursScreen
import com.nblaisdell.home.ui.screens.jira.JiraPickerScreen
import com.nblaisdell.home.ui.screens.placeholder.PlaceholderScreen
import com.nblaisdell.home.ui.screens.settings.SettingsScreen
import com.nblaisdell.home.ui.screens.shopping.ShoppingScreen
import com.nblaisdell.home.ui.screens.stores.StoresScreen
import com.nblaisdell.home.ui.screens.review.WeeklyReviewScreen
import com.nblaisdell.home.ui.screens.todo.TodoScreen

/**
 * App shell. NavigationSuiteScaffold picks the navigation UI from the window size:
 * a bottom navigation bar on the phone (compact width) and a navigation rail on the tablet.
 */
@Composable
fun HomeNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController(),
    appLinks: AppLinks? = null,
) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    // A notification asked for a place in the To-Do screen; the screen itself picks the tab.
    if (appLinks != null) {
        LaunchedEffect(appLinks) {
            appLinks.navigation.filterNotNull().collect { link ->
                navController.navigateToTopLevel(TopLevelDestination.Todo)
                // Switching to the tab restores its stack, which may have a screen (Available
                // hours, Alarms, a review) on top of To-Do; close those so the link's place shows.
                navController.popBackStack<TodoRoute>(inclusive = false)
                // The planning reminder opens last week's review first (HOME-81); Back returns to To-Do.
                if (link is AppLink.Review) navController.navigate(WeeklyReviewRoute(link.weekToPlan.minusWeeks(1).toString()))
                appLinks.navigation.value = null
            }
        }
    }

    NavigationSuiteScaffold(
        modifier = modifier,
        navigationSuiteItems = {
            TopLevelDestination.entries.forEach { destination ->
                val selected = currentDestination?.hierarchy?.any {
                    it.hasRoute(destination.route::class)
                } == true
                item(
                    selected = selected,
                    onClick = { navController.navigateToTopLevel(destination) },
                    icon = {
                        Icon(
                            if (selected) destination.selectedIcon else destination.unselectedIcon,
                            contentDescription = null,
                        )
                    },
                    label = { Text(destination.label) },
                )
            }
        },
    ) {
        NavHost(navController = navController, startDestination = HomeRoute) {
            composable<HomeRoute> {
                HomeScreen(
                    onOpenDestination = navController::navigateToTopLevel,
                    onOpenSettings = { navController.navigate(SettingsRoute) },
                )
            }
            composable<TodoRoute> {
                TodoScreen(
                    onOpenHours = { navController.navigate(AvailableHoursRoute) },
                    onOpenAlarms = { navController.navigate(AlarmsRoute) },
                    onAddFromJira = { epicId -> navController.navigate(JiraPickerRoute(epicId)) },
                    onOpenReview = { monday -> navController.navigate(WeeklyReviewRoute(monday.toString())) },
                )
            }
            composable<WeeklyReviewRoute> {
                WeeklyReviewScreen(
                    onBack = { navController.popBackStack() },
                    // Plan the next week: back to the To-Do screen's Week tab, on that week.
                    onPlanWeek = { monday ->
                        if (appLinks != null) {
                            appLinks.open(AppLink.Week(monday))
                        } else {
                            navController.popBackStack()
                        }
                    },
                )
            }
            composable<JiraPickerRoute> { JiraPickerScreen(onBack = { navController.popBackStack() }) }
            composable<AlarmsRoute> { AlarmsScreen(onBack = { navController.popBackStack() }) }
            composable<AvailableHoursRoute> { AvailableHoursScreen(onBack = { navController.popBackStack() }) }
            composable<CalendarRoute> { CalendarScreen() }
            composable<ShoppingRoute> { ShoppingScreen(onOpenStores = { navController.navigate(StoresRoute) }) }
            composable<StoresRoute> { StoresScreen(onBack = { navController.popBackStack() }) }
            composable<EvercentRoute> {
                PlaceholderScreen(TopLevelDestination.Evercent, "Upcoming automation run and key budget categories.")
            }
            composable<SettingsRoute> {
                SettingsScreen(
                    onBack = { navController.popBackStack() },
                    onOpenAlarms = { navController.navigate(AlarmsRoute) },
                )
            }
        }
    }
}

/**
 * Switches tabs the standard way: keep one copy of each top-level screen, remember each
 * tab's state when leaving it, and pressing Back from any tab returns to Home.
 */
fun NavHostController.navigateToTopLevel(destination: TopLevelDestination) {
    navigate(destination.route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
