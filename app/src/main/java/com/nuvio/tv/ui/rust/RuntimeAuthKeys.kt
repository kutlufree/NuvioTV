package com.nuvio.tv.ui.rust

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.BuildConfig

object RuntimeAuthKeys {
    private const val PREFS = "runtime_auth_keys"
    @Volatile private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs == null) {
            prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }
    }

    fun supabaseUrl(): String =
        BuildConfig.SUPABASE_URL.ifBlank { prefs?.getString("supabase_url", "") ?: "" }.trim()

    fun supabaseAnonKey(): String =
        BuildConfig.SUPABASE_ANON_KEY.ifBlank { prefs?.getString("supabase_anon_key", "") ?: "" }.trim()

    fun simklClientId(): String =
        BuildConfig.SIMKL_CLIENT_ID.ifBlank { prefs?.getString("simkl_client_id", "") ?: "" }.trim()

    fun traktClientId(): String =
        BuildConfig.TRAKT_CLIENT_ID.ifBlank { prefs?.getString("trakt_client_id", "") ?: "" }.trim()

    fun traktClientSecret(): String =
        BuildConfig.TRAKT_CLIENT_SECRET.ifBlank { prefs?.getString("trakt_client_secret", "") ?: "" }.trim()

    fun saveSupabase(url: String, anonKey: String) {
        prefs?.edit()?.putString("supabase_url", url.trim())?.putString("supabase_anon_key", anonKey.trim())?.commit()
    }

    fun saveSimkl(clientId: String) {
        prefs?.edit()?.putString("simkl_client_id", clientId.trim())?.commit()
    }

    fun saveTrakt(clientId: String, clientSecret: String) {
        prefs?.edit()?.putString("trakt_client_id", clientId.trim())?.putString("trakt_client_secret", clientSecret.trim())?.commit()
    }
}
