package com.nblaisdell.home.ui.navigation

import android.content.Context
import android.content.Intent
import com.nblaisdell.home.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** A place in the app a notification can open (HOME-36, HOME-80, HOME-81). */
sealed interface AppLink {
    /** The To-Do list, where an occurrence is checked off. */
    data object TodoList : AppLink

    /** The Week tab, on the week containing [date]. */
    data class Week(val date: LocalDate) : AppLink

    /** The review of the week before [weekToPlan], leading into planning it. */
    data class Review(val weekToPlan: LocalDate) : AppLink
}

/**
 * Hands a link from an intent to the screens. Two separate requests, each consumed by whoever
 * acts on it: the nav host goes to the right screen, and the To-Do screen picks its tab and week
 * (it may not exist yet when the link arrives).
 */
@Singleton
class AppLinks @Inject constructor() {
    val navigation = MutableStateFlow<AppLink?>(null)
    val todo = MutableStateFlow<AppLink?>(null)

    fun open(link: AppLink) {
        if (link !is AppLink.Review) todo.value = link
        navigation.value = link
    }

    companion object {
        private const val EXTRA_LINK = "link"
        private const val EXTRA_DATE = "linkDate"

        /** An intent that opens [link] in the app (reusing the running activity). */
        fun intent(context: Context, link: AppLink): Intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .apply {
                    when (link) {
                        AppLink.TodoList -> putExtra(EXTRA_LINK, "todo")
                        is AppLink.Week -> putExtra(EXTRA_LINK, "week").putExtra(EXTRA_DATE, link.date.toString())
                        is AppLink.Review -> putExtra(EXTRA_LINK, "review").putExtra(EXTRA_DATE, link.weekToPlan.toString())
                    }
                }

        /** The link in [intent], removing it so it isn't handled twice. */
        fun take(intent: Intent?): AppLink? {
            val kind = intent?.getStringExtra(EXTRA_LINK) ?: return null
            val date = intent.getStringExtra(EXTRA_DATE)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            intent.removeExtra(EXTRA_LINK)
            intent.removeExtra(EXTRA_DATE)
            return when (kind) {
                "todo" -> AppLink.TodoList
                "week" -> date?.let(AppLink::Week)
                "review" -> date?.let(AppLink::Review)
                else -> null
            }
        }
    }
}
