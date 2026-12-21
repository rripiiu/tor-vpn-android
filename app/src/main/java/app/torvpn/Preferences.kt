package app.torvpn

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore

val Context.vpnPrefs by preferencesDataStore("vpn")
val selectedKey = stringSetPreferencesKey("selected_apps")
val retryKey = booleanPreferencesKey("retry")
