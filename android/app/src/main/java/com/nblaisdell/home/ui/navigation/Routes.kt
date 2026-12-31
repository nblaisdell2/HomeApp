package com.nblaisdell.home.ui.navigation

import kotlinx.serialization.Serializable

// Type-safe Navigation Compose routes. Each screen is a @Serializable object (or a class when
// it takes arguments), so navigating is `navController.navigate(ShoppingRoute)` with no strings.

@Serializable data object HomeRoute
@Serializable data object TodoRoute
@Serializable data object CalendarRoute
@Serializable data object ShoppingRoute
@Serializable data object EvercentRoute

/** Not in the nav bar: opened from the gear icon on the Home screen. */
@Serializable data object SettingsRoute

/** Not in the nav bar: opened from the Shopping screen's menu (HOME-66). */
@Serializable data object StoresRoute

/** Not in the nav bar: opened from the To-Do screen's Plan tab (HOME-78). */
@Serializable data object AvailableHoursRoute

/** Not in the nav bar: opened from the To-Do screen and from Settings (HOME-30). */
@Serializable data object AlarmsRoute

/**
 * Not in the nav bar: opened from the To-Do screen's List tab (HOME-92). [epicId] starts it on one
 * epic, for "Pick another" (HOME-93).
 */
@Serializable data class JiraPickerRoute(val epicId: String? = null)

/**
 * Not in the nav bar: how one week went (HOME-81), opened by the planning reminder and from the
 * Week tab's menu. [weekStart] is that week's Monday, as YYYY-MM-DD.
 */
@Serializable data class WeeklyReviewRoute(val weekStart: String)
