package com.autoledger.zeroledger.di

import com.autoledger.zeroledger.premium.BillingGateway
import com.autoledger.zeroledger.premium.PlayBillingGateway
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class BillingModule {
    @Binds
    @Singleton
    abstract fun bindBillingGateway(impl: PlayBillingGateway): BillingGateway
}
