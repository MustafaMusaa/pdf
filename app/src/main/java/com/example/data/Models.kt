package com.example.data

import android.net.Uri
import java.util.UUID

enum class AppLanguage(val code: String, val isRtl: Boolean) {
    ARABIC("ar", true),
    ENGLISH("en", false);

    companion object {
        fun fromCode(code: String?): AppLanguage =
            if (code == "en") ENGLISH else ARABIC
    }
}

enum class ThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromKey(key: String?): ThemeMode = when (key) {
            "light" -> LIGHT
            "dark" -> DARK
            else -> SYSTEM
        }
    }
}

enum class PageSizeOption(val key: String) {
    A4("a4"),
    ORIGINAL("original");

    companion object {
        fun fromKey(key: String?): PageSizeOption =
            if (key == "original") ORIGINAL else A4
    }
}

enum class MarginOption(val key: String, val points: Float) {
    NONE("none", 0f),
    SMALL("small", 18f),
    NORMAL("normal", 36f);

    companion object {
        fun fromKey(key: String?): MarginOption = when (key) {
            "none" -> NONE
            "small" -> SMALL
            else -> NORMAL
        }
    }
}

enum class QualityOption(val key: String, val maxDimensionPx: Int, val jpegQuality: Int) {
    HIGH("high", 2400, 90),
    BALANCED("balanced", 1800, 78),
    COMPACT("compact", 1200, 62);

    companion object {
        fun fromKey(key: String?): QualityOption = when (key) {
            "high" -> HIGH
            "compact" -> COMPACT
            else -> BALANCED
        }
    }
}

enum class LibrarySortOrder {
    DATE_DESC,
    NAME_ASC,
    SIZE_DESC
}

data class LibraryDocument(
    val id: String,
    val fileName: String,
    val filePath: String,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val pageCount: Int
)

data class ImageDraftItem(
    val id: String = UUID.randomUUID().toString(),
    val uri: Uri,
    val rotationDegrees: Int = 0
)

data class MergeDraftItem(
    val id: String = UUID.randomUUID().toString(),
    val displayName: String,
    val tempFilePath: String,
    val pageCount: Int,
    val sizeBytes: Long
)

sealed interface PageSource {
    data class PdfPage(
        val filePath: String,
        val pageIndex: Int,
        val originalRotation: Int = 0
    ) : PageSource

    data class ImagePage(
        val imagePath: String
    ) : PageSource
}

data class EditorPageItem(
    val id: String = UUID.randomUUID().toString(),
    val source: PageSource,
    val rotationDelta: Int = 0,
    val isSelected: Boolean = false
)

data class AppPreferencesState(
    val language: AppLanguage = AppLanguage.ARABIC,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val defaultPageSize: PageSizeOption = PageSizeOption.A4,
    val defaultMargin: MarginOption = MarginOption.NORMAL,
    val defaultQuality: QualityOption = QualityOption.BALANCED
)
