package com.nblaisdell.home.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock

@Module
@InstallIn(SingletonComponent::class)
object TimeModule {
    /** The device's clock in its current zone. Dates on to-dos are local calendar days. */
    @Provides
    fun provideClock(): Clock = Clock.systemDefaultZone()
}
