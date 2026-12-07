package com.autoledger.zeroledger.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

data class AppSettings(
    val notificationEnabled: Boolean = true,
    val accessibilityEnabled: Boolean = false,
    val ocrEnabled: Boolean = true,
    val budgetAlertEnabled: Boolean = true,
    /** 首次启动必须显式同意隐私政策后才能使用 */
    val privacyAccepted: Boolean = false
)

@Singleton
class SettingsDataStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val store = context.settingsDataStore

    val settings: Flow<AppSettings> = store.data.map { p ->
        AppSettings(
            notificationEnabled = p[KEY_NOTIFICATION] ?: true,
            accessibilityEnabled = p[KEY_ACCESSIBILITY] ?: false,
            ocrEnabled = p[KEY_OCR] ?: true,
            budgetAlertEnabled = p[KEY_BUDGET_ALERT] ?: true,
            privacyAccepted = p[KEY_PRIVACY] ?: false
        )
    }

    suspend fun setPrivacyAccepted(value: Boolean) = store.edit { it[KEY_PRIVACY] = value }

    suspend fun setNotificationEnabled(value: Boolean) = store.edit { it[KEY_NOTIFICATION] = value }
    suspend fun setAccessibilityEnabled(value: Boolean) = store.edit { it[KEY_ACCESSIBILITY] = value }
    suspend fun setOcrEnabled(value: Boolean) = store.edit { it[KEY_OCR] = value }
    suspend fun setBudgetAlertEnabled(value: Boolean) = store.edit { it[KEY_BUDGET_ALERT] = value }

    private companion object {
        val KEY_NOTIFICATION = booleanPreferencesKey("notification_enabled")
        val KEY_ACCESSIBILITY = booleanPreferencesKey("accessibility_enabled")
        val KEY_OCR = booleanPreferencesKey("ocr_enabled")
        val KEY_BUDGET_ALERT = booleanPreferencesKey("budget_alert_enabled")
        val KEY_PRIVACY = booleanPreferencesKey("privacy_accepted")
    }
}
