package fr.sakemaer.relais.reticulum.rns

/**
 * Single source of truth for upstream protocol versions targeted by `:reticulum-core`.
 * Authoritative upstream releases are shipped on PyPI and over `rngit`.
 */
object ReticulumSpecVersions {
    const val RNS_VERSION = "1.6.2"
    const val LXMF_VERSION = "1.3.2"
    const val LXST_VERSION = "0.6.2"
    const val SPEC_SOURCE = "PyPI / rngit"
}
