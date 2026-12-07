package com.autoledger.zeroledger.di

import android.content.Context
import com.autoledger.zeroledger.data.crypto.KeyManager
import com.autoledger.zeroledger.data.db.LedgerDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    fun provideDatabase(
        @ApplicationContext context: Context,
        keyManager: KeyManager
    ): LedgerDatabase = LedgerDatabase.get(context, keyManager.getOrCreatePassphrase())
}
