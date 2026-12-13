package fr.sakemaer.relais.di

import android.app.Application
import android.content.Context
import org.junit.Test
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.dsl.module
import org.koin.test.verify.verify

class RelaisKoinGraphVerificationTest {

    @OptIn(KoinExperimentalAPI::class)
    @Test
    fun verifyRelaisKoinGraph() {
        val fullModule = module {
            includes(relaisAppModules)
        }
        fullModule.verify(
            extraTypes = listOf(
                Context::class,
                Application::class,
            ),
        )
    }
}
