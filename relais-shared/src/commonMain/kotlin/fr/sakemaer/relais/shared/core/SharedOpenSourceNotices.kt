package fr.sakemaer.relais.shared.core

enum class SharedLicenseType(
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
    MIT(
        spdxLabel = "MIT",
        noticeSummary = """
            Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:
            The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
        """.trimIndent(),
    ),
    RETICULUM_MIT(
        spdxLabel = "Reticulum License",
        noticeSummary = """
            Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files, to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, subject to the Reticulum License conditions (non-harm and non-AI/ML training dataset clauses).
        """.trimIndent(),
    ),
    CC_BY_NC_SA_4(
        spdxLabel = "CC BY-NC-SA 4.0",
        noticeSummary = """
            Relais (Copyright (c) 2026 Kevin Segaud) and its :relais-video module are licensed under Creative Commons Attribution-NonCommercial-ShareAlike 4.0 International (https://creativecommons.org/licenses/by-nc-sa/4.0/). Strictly non-commercial: sharing and adaptation are permitted with attribution under the same license for non-commercial purposes only. Excludes :relais-lxst (CC BY-NC-ND 4.0) and :reticulum-core (Reticulum License).
        """.trimIndent(),
    ),
    CC_BY_NC_ND_4(
        spdxLabel = "CC BY-NC-ND 4.0",
        noticeSummary = """
            LXST (Lightweight Extensible Signal Transport) - Copyright (c) Mark Qvist (unsigned.io).
            Licensed under Creative Commons Attribution-NonCommercial-NoDerivatives 4.0 International (https://creativecommons.org/licenses/by-nc-nd/4.0/).
            Relais isolates its strictly non-commercial Kotlin lxst.telephony interoperability code in the dedicated :relais-lxst module (excluded from CC BY-NC-SA 4.0 derivative grants). No commercial use or unauthorized third-party derivatives are permitted without explicit permission from Mark Qvist.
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

data class SharedOpenSourceLibrary(
    val name: String,
    val version: String,
    val author: String,
    val license: SharedLicenseType,
    val url: String,
    val description: String,
)

fun formatSharedAppVersionDisplay(versionName: String?): String =
    versionName?.trim()?.takeIf { it.isNotBlank() } ?: RelaisBuildVersion.VERSION_NAME

object SharedOpenSourceNotices {

    val coreLibraries: List<SharedOpenSourceLibrary> = listOf(
        SharedOpenSourceLibrary(
            name = "Reticulum Network Stack & LXMF",
            version = "RNS 1.6.2 / LXMF 1.3.2",
            author = "Mark Qvist (unsigned.io)",
            license = SharedLicenseType.RETICULUM_MIT,
            url = "https://reticulum.network",
            description = "Cryptographic mesh networking, routing, resources, stamps, and LXMF store-and-forward messaging protocols (PyPI / rngit).",
        ),
        SharedOpenSourceLibrary(
            name = "LXST (Lightweight Extensible Signal Transport)",
            version = "LXST 0.6.2",
            author = "Mark Qvist (unsigned.io)",
            license = SharedLicenseType.CC_BY_NC_ND_4,
            url = "https://github.com/markqvist/LXST",
            description = "Copyright (c) Mark Qvist. Real-time telephony and streaming protocol over Reticulum (CC BY-NC-ND 4.0, strictly non-commercial; isolated in :relais-lxst).",
        ),
        SharedOpenSourceLibrary(
            name = "Kotlin Standard Library, Coroutines & Serialization",
            version = "2.1.21 / 1.9.0",
            author = "JetBrains s.r.o.",
            license = SharedLicenseType.APACHE_2,
            url = "https://kotlinlang.org",
            description = "Kotlin runtime, structured concurrency, and serialization primitives.",
        ),
        SharedOpenSourceLibrary(
            name = "Koin",
            version = "4.1.1",
            author = "InsertKoin.io",
            license = SharedLicenseType.APACHE_2,
            url = "https://insert-koin.io",
            description = "Lightweight multiplatform Kotlin dependency injection framework.",
        ),
        SharedOpenSourceLibrary(
            name = "Concentus",
            version = "1.0.2",
            author = "Jared Dobson & Xiph.Org Foundation",
            license = SharedLicenseType.BSD_3,
            url = "https://github.com/lostromb/concentus",
            description = "Pure Java/Kotlin Opus audio codec for voice notes and LXST calls.",
        ),
        SharedOpenSourceLibrary(
            name = "ZXing Core",
            version = "3.5.3",
            author = "ZXing Authors",
            license = SharedLicenseType.APACHE_2,
            url = "https://github.com/zxing/zxing",
            description = "QR code generation and scanning for Reticulum lxma:// identity sharing.",
        ),
        SharedOpenSourceLibrary(
            name = "Apache Commons Compress",
            version = "1.21",
            author = "The Apache Software Foundation",
            license = SharedLicenseType.APACHE_2,
            url = "https://commons.apache.org/proper/commons-compress",
            description = "bzip2 and archive compression utilities for LXMF payloads.",
        ),
    )

    val androidLibraries: List<SharedOpenSourceLibrary> = coreLibraries + listOf(
        SharedOpenSourceLibrary(
            name = "AndroidX & Jetpack Compose",
            version = "BOM 2025.05.00",
            author = "Google LLC / AOSP",
            license = SharedLicenseType.APACHE_2,
            url = "https://developer.android.com/jetpack",
            description = "Declarative Material 3 UI, Activity Compose, Lifecycle, Core KTX, and WorkManager.",
        ),
        SharedOpenSourceLibrary(
            name = "AndroidX Media3 (ExoPlayer & Transformer)",
            version = "1.6.1",
            author = "Google LLC",
            license = SharedLicenseType.APACHE_2,
            url = "https://github.com/androidx/media",
            description = "Audio/video playback and media transcoding.",
        ),
        SharedOpenSourceLibrary(
            name = "MapLibre Native for Android",
            version = "11.8.0",
            author = "MapLibre Contributors",
            license = SharedLicenseType.BSD_2,
            url = "https://maplibre.org",
            description = "Interactive vector map renderer for live location and history tracks.",
        ),
        SharedOpenSourceLibrary(
            name = "OpenFreeMap & OpenStreetMap Contributors",
            version = "Map Data",
            author = "OpenFreeMap / OpenStreetMap",
            license = SharedLicenseType.ODBL,
            url = "https://openfreemap.org",
            description = "Liberty vector map tiles and open geographic map data.",
        ),
        SharedOpenSourceLibrary(
            name = "OkHttp & Okio",
            version = "4.12.0 / 3.6.0",
            author = "Square, Inc.",
            license = SharedLicenseType.APACHE_2,
            url = "https://square.github.io/okhttp",
            description = "HTTP client and buffered I/O primitives used by MapLibre.",
        ),
        SharedOpenSourceLibrary(
            name = "Gson & Guava",
            version = "2.10.1 / 33.3.1",
            author = "Google LLC",
            license = SharedLicenseType.APACHE_2,
            url = "https://github.com/google/gson",
            description = "JSON serialization and core Java utilities.",
        ),
        SharedOpenSourceLibrary(
            name = "Timber",
            version = "5.0.1",
            author = "Jake Wharton",
            license = SharedLicenseType.APACHE_2,
            url = "https://github.com/JakeWharton/timber",
            description = "Lightweight extensible logging utility.",
        ),
        SharedOpenSourceLibrary(
            name = "Stately",
            version = "2.1.0",
            author = "Touchlab",
            license = SharedLicenseType.APACHE_2,
            url = "https://github.com/touchlab/Stately",
            description = "Concurrency primitives used by Kotlin Multiplatform libraries.",
        ),
    )

    val desktopLibraries: List<SharedOpenSourceLibrary> = coreLibraries + listOf(
        SharedOpenSourceLibrary(
            name = "JetBrains Compose Multiplatform & Material 3",
            version = "1.8.2",
            author = "JetBrains s.r.o. / Google LLC",
            license = SharedLicenseType.APACHE_2,
            url = "https://www.jetbrains.com/compose-multiplatform/",
            description = "Declarative Material 3 UI shared cleanly across Android, Linux, macOS, and Windows.",
        ),
        SharedOpenSourceLibrary(
            name = "SQLite & Xerial sqlite-jdbc",
            version = "3.49.1.0",
            author = "Taro L. Saito / SQLite Authors",
            license = SharedLicenseType.APACHE_2,
            url = "https://github.com/xerial/sqlite-jdbc",
            description = "Embedded relational persistence with WAL mode on Desktop JVM.",
        ),
        SharedOpenSourceLibrary(
            name = "OpenStreetMap Contributors",
            version = "Map Tiles",
            author = "OpenStreetMap",
            license = SharedLicenseType.ODBL,
            url = "https://www.openstreetmap.org/copyright",
            description = "Raster map tiles and geographic data for contact telemetry maps.",
        ),
        SharedOpenSourceLibrary(
            name = "libvpx (WebM VP8)",
            version = "1.x",
            author = "WebM Project / Google LLC",
            license = SharedLicenseType.BSD_3,
            url = "https://www.webmproject.org/",
            description = "Royalty-free real-time VP8 video encoder and decoder linked via JNI for Desktop video calls.",
        ),
        SharedOpenSourceLibrary(
            name = "openpnp-capture-java",
            version = "0.0.28-0",
            author = "OpenPnP Contributors",
            license = SharedLicenseType.MIT,
            url = "https://github.com/openpnp/openpnp-capture-java",
            description = "Cross-platform webcam capture across Linux, macOS, and Windows.",
        ),
    )
}
