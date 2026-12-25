package com.guardrail.android

import android.content.Context
import android.os.Build
import com.guardrail.core.data.AccountDeletionCleanup
import com.guardrail.core.data.AuthApi
import com.guardrail.core.data.AuthSessionManager
import com.guardrail.core.data.AuthSessionRepository
import com.guardrail.core.data.DemoGuardrailRepository
import com.guardrail.core.data.DeviceApi
import com.guardrail.core.data.DeviceIdentityManager
import com.guardrail.core.data.DeviceIdentityRepository
import com.guardrail.core.data.DeviceIdentityStore
import com.guardrail.core.data.DeviceKeyStore
import com.guardrail.core.data.GuardrailRepository
import com.guardrail.core.data.HeartbeatIdentityRecovery
import com.guardrail.core.data.HeartbeatSequenceStore
import com.guardrail.core.data.HeartbeatTiming
import com.guardrail.core.data.HttpAuthApi
import com.guardrail.core.data.HttpDeviceApi
import com.guardrail.core.data.HttpProtectionApi
import com.guardrail.core.data.PersistenceDispatcher
import com.guardrail.core.data.ProtectionApi
import com.guardrail.core.data.SessionStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideClock(): Clock = Clock.systemUTC()

    @Provides
    @Singleton
    fun provideSessionStore(
        @ApplicationContext context: Context,
    ): SessionStore = AndroidKeystoreSessionStore(context)

    @Provides
    @Singleton
    fun provideAuthApi(): AuthApi = HttpAuthApi(
        baseUrl = BuildConfig.API_BASE_URL,
        allowCleartext = BuildConfig.DEBUG && BuildConfig.API_BASE_URL.startsWith("http://"),
    )

    @Provides
    @Singleton
    fun provideAuthSessionManager(
        api: AuthApi,
        store: SessionStore,
        clock: Clock,
    ): AuthSessionManager = AuthSessionRepository(api, store, clock)

    @Provides
    @Singleton
    fun provideDeviceApi(): DeviceApi = HttpDeviceApi(
        baseUrl = BuildConfig.API_BASE_URL,
        allowCleartext = BuildConfig.DEBUG && BuildConfig.API_BASE_URL.startsWith("http://"),
    )

    @Provides
    @Singleton
    fun provideProtectionApi(): ProtectionApi = HttpProtectionApi(
        baseUrl = BuildConfig.API_BASE_URL,
        allowCleartext = BuildConfig.DEBUG && BuildConfig.API_BASE_URL.startsWith("http://"),
    )

    @Provides
    @Singleton
    fun provideHeartbeatTiming(): HeartbeatTiming = HeartbeatTiming()

    @Provides
    @Singleton
    fun provideDeviceKeyStore(): DeviceKeyStore = AndroidKeystoreDeviceKeyStore()

    @Provides
    @Singleton
    fun provideDeviceIdentityStore(
        @ApplicationContext context: Context,
    ): SharedPreferencesDeviceIdentityStore = SharedPreferencesDeviceIdentityStore(context)

    @Provides
    fun provideDeviceIdentityStoreBinding(
        store: SharedPreferencesDeviceIdentityStore,
    ): DeviceIdentityStore = store

    @Provides
    fun provideHeartbeatSequenceStore(
        store: SharedPreferencesDeviceIdentityStore,
    ): HeartbeatSequenceStore = store

    @Provides
    @Singleton
    fun provideDeviceIdentityManager(
        api: DeviceApi,
        keyStore: DeviceKeyStore,
        identityStore: DeviceIdentityStore,
        sequenceStore: HeartbeatSequenceStore,
        sessions: AuthSessionManager,
        @PersistenceDispatcher persistenceDispatcher: CoroutineDispatcher,
    ): DeviceIdentityManager = DeviceIdentityRepository(
        api = api,
        keyStore = keyStore,
        identityStore = identityStore,
        sessions = sessions,
        platform = "android",
        osVersion = Build.VERSION.RELEASE,
        appVersion = BuildConfig.VERSION_NAME,
        sequenceStore = sequenceStore,
        persistenceDispatcher = persistenceDispatcher,
    )

    @Provides
    fun provideAccountDeletionCleanup(
        manager: DeviceIdentityManager,
    ): AccountDeletionCleanup = AccountDeletionCleanup { manager.forgetLocalIdentity() }

    @Provides
    fun provideHeartbeatIdentityRecovery(
        manager: DeviceIdentityManager,
    ): HeartbeatIdentityRecovery = manager as HeartbeatIdentityRecovery

    @Provides
    fun provideAuthDispatcher(): CoroutineDispatcher = Dispatchers.Main.immediate

    @Provides
    @PersistenceDispatcher
    fun providePersistenceDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides
    @Singleton
    fun provideGuardrailRepository(repository: DemoGuardrailRepository): GuardrailRepository = repository
}
