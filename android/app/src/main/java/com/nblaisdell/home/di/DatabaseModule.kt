package com.nblaisdell.home.di

import android.content.Context
import androidx.room.Room
import com.nblaisdell.home.data.local.HomeDatabase
import com.nblaisdell.home.data.local.JiraChoiceDao
import com.nblaisdell.home.data.local.JiraDao
import com.nblaisdell.home.data.local.MIGRATION_1_2
import com.nblaisdell.home.data.local.MIGRATION_2_3
import com.nblaisdell.home.data.local.MIGRATION_3_4
import com.nblaisdell.home.data.local.MIGRATION_4_5
import com.nblaisdell.home.data.local.MIGRATION_5_6
import com.nblaisdell.home.data.local.MIGRATION_6_7
import com.nblaisdell.home.data.local.MIGRATION_7_8
import com.nblaisdell.home.data.local.MIGRATION_8_9
import com.nblaisdell.home.data.local.PlannedBlockDao
import com.nblaisdell.home.data.local.RoomTransactionRunner
import com.nblaisdell.home.data.local.ShoppingItemDao
import com.nblaisdell.home.data.local.StoreDao
import com.nblaisdell.home.data.local.SyncStateDao
import com.nblaisdell.home.data.local.TimeBudgetDao
import com.nblaisdell.home.data.local.EnforcementOverrideDao
import com.nblaisdell.home.data.local.EnforcementPauseDao
import com.nblaisdell.home.data.local.TodoDao
import com.nblaisdell.home.data.local.TodoOccurrenceDao
import com.nblaisdell.home.data.local.TransactionRunner
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): HomeDatabase =
        Room.databaseBuilder(context, HomeDatabase::class.java, HomeDatabase.NAME)
            .addMigrations(
                MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
                MIGRATION_8_9,
            )
            .build()

    @Provides
    fun provideSyncStateDao(db: HomeDatabase): SyncStateDao = db.syncStateDao()

    @Provides
    fun provideShoppingItemDao(db: HomeDatabase): ShoppingItemDao = db.shoppingItemDao()

    @Provides
    fun provideStoreDao(db: HomeDatabase): StoreDao = db.storeDao()

    @Provides
    fun provideTodoDao(db: HomeDatabase): TodoDao = db.todoDao()

    @Provides
    fun provideTodoOccurrenceDao(db: HomeDatabase): TodoOccurrenceDao = db.todoOccurrenceDao()

    @Provides
    fun provideTimeBudgetDao(db: HomeDatabase): TimeBudgetDao = db.timeBudgetDao()

    @Provides
    fun provideEnforcementOverrideDao(db: HomeDatabase): EnforcementOverrideDao = db.enforcementOverrideDao()

    @Provides
    fun provideEnforcementPauseDao(db: HomeDatabase): EnforcementPauseDao = db.enforcementPauseDao()

    @Provides
    fun providePlannedBlockDao(db: HomeDatabase): PlannedBlockDao = db.plannedBlockDao()

    @Provides
    fun provideJiraDao(db: HomeDatabase): JiraDao = db.jiraDao()

    @Provides
    fun provideJiraChoiceDao(db: HomeDatabase): JiraChoiceDao = db.jiraChoiceDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DatabaseBindingsModule {
    @Binds
    abstract fun bindTransactionRunner(impl: RoomTransactionRunner): TransactionRunner
}
