package fr.sakemaer.relais.features.settings.domain.model

enum class LicenseType(
    val spdxLabel: String,
    val noticeSummary: String,
) {
    APACHE_2(
        spdxLabel = "Apache-2.0",
        noticeSummary = """
            Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with the License.
            You may obtain a copy of the License at: http://www.apache.org/licenses/LICENSE-2.0
            Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
        """.trimIndent(),
    ),
    BSD_2(
        spdxLabel = "BSD-2-Clause",
        noticeSummary = """
            Redistribution and use in source and binary forms, with or without modification, are permitted provided that the following conditions are met:
            1. Redistributions of source code must retain the above copyright notice, this list of conditions and the following disclaimer.
            2. Redistributions in binary form must reproduce the above copyright notice, this list of conditions and the following disclaimer in the documentation and/or other materials provided with the distribution.
        """.trimIndent(),
    ),
    BSD_3(
        spdxLabel = "BSD-3-Clause",
        noticeSummary = """
            Redistribution and use in source and binary forms, with or without modification, are permitted provided that the following conditions are met:
            1. Redistributions of source code must retain the above copyright notice, this list of conditions and the following disclaimer.
            2. Redistributions in binary form must reproduce the above copyright notice, this list of conditions and the following disclaimer in the documentation and/or other materials provided with the distribution.
            3. Neither the name of the copyright holder nor the names of its contributors may be used to endorse or promote products derived from this software without specific prior written permission.
        """.trimIndent(),
    ),
    RETICULUM_MIT(
        spdxLabel = "Reticulum License (MIT)",
        noticeSummary = """
            Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files, to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, subject to the Reticulum / MIT License conditions.
        """.trimIndent(),
    ),
    ODBL(
        spdxLabel = "ODbL-1.0",
        noticeSummary = """
            Map data © OpenStreetMap contributors, available under the Open Database License (ODbL): https://www.openstreetmap.org/copyright.
            Vector tile schema and hosting © OpenFreeMap: https://openfreemap.org.
        """.trimIndent(),
    ),
}

data class OpenSourceLibrary(
    val name: String,
    val version: String,
    val author: String,
    val license: LicenseType,
    val url: String,
    val description: String,
)

fun formatAppVersionDisplay(versionName: String?): String =
    versionName?.trim()?.takeIf { it.isNotBlank() } ?: "0.3.1"

object OpenSourceNotices {
    val libraries: List<OpenSourceLibrary> = listOf(
        OpenSourceLibrary(
            name = "Reticulum Network Stack, LXMF & LXST",
            version = "Protocol",
            author = "Mark Qvist (unsigned.io)",
            license = LicenseType.RETICULUM_MIT,
            url = "https://reticulum.network",
            description = "Cryptographic mesh networking, LXMF messaging, and LXST real-time voice transport.",
        ),
        OpenSourceLibrary(
            name = "Kotlin Standard Library, Coroutines & Serialization",
            version = "2.1.21 / 1.9.0",
            author = "JetBrains s.r.o.",
            license = LicenseType.APACHE_2,
            url = "https://kotlinlang.org",
            description = "Kotlin runtime, structured concurrency, and serialization primitives.",
        ),
        OpenSourceLibrary(
            name = "AndroidX & Jetpack Compose",
            version = "BOM 2025.05.00",
            author = "Google LLC / AOSP",
            license = LicenseType.APACHE_2,
            url = "https://developer.android.com/jetpack",
            description = "Declarative Material 3 UI, Activity Compose, Lifecycle, Core KTX, and WorkManager.",
        ),
        OpenSourceLibrary(
            name = "AndroidX Media3 (ExoPlayer & Transformer)",
            version = "1.6.1",
            author = "Google LLC",
            license = LicenseType.APACHE_2,
            url = "https://github.com/androidx/media",
            description = "Audio/video playback and media transcoding.",
        ),
        OpenSourceLibrary(
            name = "Koin",
            version = "4.1.1",
            author = "InsertKoin.io",
            license = LicenseType.APACHE_2,
            url = "https://insert-koin.io",
            description = "Lightweight Kotlin dependency injection framework.",
        ),
        OpenSourceLibrary(
            name = "MapLibre Native for Android",
            version = "11.8.0",
            author = "MapLibre Contributors",
            license = LicenseType.BSD_2,
            url = "https://maplibre.org",
            description = "Interactive vector map renderer for live location and history tracks.",
        ),
        OpenSourceLibrary(
            name = "OpenFreeMap & OpenStreetMap Contributors",
            version = "Map Data",
            author = "OpenFreeMap / OpenStreetMap",
            license = LicenseType.ODBL,
            url = "https://openfreemap.org",
            description = "Liberty vector map tiles and open geographic map data.",
        ),
        OpenSourceLibrary(
            name = "Concentus",
            version = "1.0.2",
            author = "Jared Dobson & Xiph.Org Foundation",
            license = LicenseType.BSD_3,
            url = "https://github.com/lostromb/concentus",
            description = "Pure Java/Kotlin Opus audio codec for voice notes and calls.",
        ),
        OpenSourceLibrary(
            name = "ZXing Core",
            version = "3.5.3",
            author = "ZXing Authors",
            license = LicenseType.APACHE_2,
            url = "https://github.com/zxing/zxing",
            description = "QR code generation and scanning.",
        ),
        OpenSourceLibrary(
            name = "Apache Commons Compress",
            version = "1.21",
            author = "The Apache Software Foundation",
            license = LicenseType.APACHE_2,
            url = "https://commons.apache.org/proper/commons-compress",
            description = "bzip2 and archive compression utilities for LXMF payloads.",
        ),
        OpenSourceLibrary(
            name = "OkHttp & Okio",
            version = "4.12.0 / 3.6.0",
            author = "Square, Inc.",
            license = LicenseType.APACHE_2,
            url = "https://square.github.io/okhttp",
            description = "HTTP client and buffered I/O primitives used by MapLibre.",
        ),
        OpenSourceLibrary(
            name = "Gson & Guava",
            version = "2.10.1 / 33.3.1",
            author = "Google LLC",
            license = LicenseType.APACHE_2,
            url = "https://github.com/google/gson",
            description = "JSON serialization and core Java utilities.",
        ),
        OpenSourceLibrary(
            name = "Timber",
            version = "5.0.1",
            author = "Jake Wharton",
            license = LicenseType.APACHE_2,
            url = "https://github.com/JakeWharton/timber",
            description = "Lightweight extensible logging utility.",
        ),
        OpenSourceLibrary(
            name = "Stately",
            version = "2.1.0",
            author = "Touchlab",
            license = LicenseType.APACHE_2,
            url = "https://github.com/touchlab/Stately",
            description = "Concurrency primitives used by Kotlin Multiplatform libraries.",
        ),
    )
}
