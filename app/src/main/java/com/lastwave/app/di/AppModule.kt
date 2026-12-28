package com.lastwave.app.di

import com.lastwave.app.data.travel.InternetArchiveTravelProvider
import com.lastwave.app.data.travel.SystemTravelClock
import com.lastwave.app.data.travel.TravelClock
import com.lastwave.app.data.travel.TravelTransferProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideApplicationScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides
    @Singleton
    fun provideTravelClock(): TravelClock = SystemTravelClock

    @Provides
    @Singleton
    fun provideTravelTransferProvider(
        provider: InternetArchiveTravelProvider,
    ): TravelTransferProvider = provider
}
