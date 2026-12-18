package fr.sakemaer.relais.shared.core

import java.util.Locale

data class SharedLocalizedText(
    val en: String,
    val fr: String,
) {
    fun resolve(languageTag: String? = Locale.getDefault().language): String =
        if (languageTag?.trim()?.lowercase(Locale.ROOT)?.startsWith("fr") == true) fr else en
}

enum class SharedChangelogCategory {
    CALLS,
    CONVERSATIONS,
    CONTACTS,
    NETWORK,
    SETTINGS,
    GENERAL,
}

data class SharedChangelogSection(
    val category: SharedChangelogCategory,
    val heading: SharedLocalizedText,
    val items: List<SharedLocalizedText>,
)

data class SharedChangelogEntry(
    val version: String,
    val date: String,
    val title: SharedLocalizedText,
    val items: List<SharedLocalizedText>,
    val sections: List<SharedChangelogSection> = emptyList(),
) {
    constructor(
        version: String,
        date: String,
        title: SharedLocalizedText,
        sections: List<SharedChangelogSection>,
    ) : this(
        version = version,
        date = date,
        title = title,
        items = sections.flatMap { it.items },
        sections = sections,
    )
}
