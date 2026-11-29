package com.nblaisdell.home.data.todo

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The current local date as a flow. The wall tablet never restarts, so the to-do list and plan
 * must roll over at midnight by themselves. Checking every half minute (rather than sleeping
 * until midnight) also catches the date changing while the device slept or the zone changed.
 */
@Singleton
class Today @Inject constructor(private val clock: Clock) {
    val date: Flow<LocalDate> = flow {
        while (true) {
            emit(now())
            delay(CHECK_MS)
        }
    }.distinctUntilChanged()

    fun now(): LocalDate = LocalDate.now(clock)
    fun millis(): Long = clock.millis()
    val zone: ZoneId get() = clock.zone

    private companion object {
        const val CHECK_MS = 30_000L
    }
}
