package com.android.liteime.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore

val Context.liteImeDataStore by preferencesDataStore(
    name = "liteime_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)
