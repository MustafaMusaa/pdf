package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.pdfStudioDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "pdf_studio_preferences"
)

class AppPreferencesRepository(private val context: Context) {

    private object Keys {
        val LANGUAGE = stringPreferencesKey("language")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DEFAULT_PAGE_SIZE = stringPreferencesKey("default_page_size")
        val DEFAULT_MARGIN = stringPreferencesKey("default_margin")
        val DEFAULT_QUALITY = stringPreferencesKey("default_quality")
    }

    val preferencesFlow: Flow<AppPreferencesState> = context.pdfStudioDataStore.data.map { prefs ->
        AppPreferencesState(
            language = AppLanguage.fromCode(prefs[Keys.LANGUAGE]),
            themeMode = ThemeMode.fromKey(prefs[Keys.THEME_MODE]),
            defaultPageSize = PageSizeOption.fromKey(prefs[Keys.DEFAULT_PAGE_SIZE]),
            defaultMargin = MarginOption.fromKey(prefs[Keys.DEFAULT_MARGIN]),
            defaultQuality = QualityOption.fromKey(prefs[Keys.DEFAULT_QUALITY])
        )
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.pdfStudioDataStore.edit { it[Keys.LANGUAGE] = language.code }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.pdfStudioDataStore.edit { it[Keys.THEME_MODE] = mode.key }
    }

    suspend fun setDefaultPageSize(option: PageSizeOption) {
        context.pdfStudioDataStore.edit { it[Keys.DEFAULT_PAGE_SIZE] = option.key }
    }

    suspend fun setDefaultMargin(option: MarginOption) {
        context.pdfStudioDataStore.edit { it[Keys.DEFAULT_MARGIN] = option.key }
    }

    suspend fun setDefaultQuality(option: QualityOption) {
        context.pdfStudioDataStore.edit { it[Keys.DEFAULT_QUALITY] = option.key }
    }
}
