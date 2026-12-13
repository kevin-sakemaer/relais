package fr.sakemaer.relais.ui.navigation

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thread-safe ref-counted selection holder for Activity-scoped ViewModels shared across
 * overlapping Compose exit transitions and predictive-back underlay previews.
 */
internal class RefCountedSelection<T : Any> {

    private val lock = Any()
    private var activeHolders = 0
    private val _current = MutableStateFlow<T?>(null)

    val current: StateFlow<T?> = _current.asStateFlow()

    val holderCount: Int
        get() = synchronized(lock) { activeHolders }

    fun acquire(value: T) {
        synchronized(lock) {
            activeHolders += 1
            if (_current.value != value) {
                _current.value = value
            }
        }
    }

    fun release() {
        synchronized(lock) {
            if (activeHolders > 0) {
                activeHolders -= 1
            }
            if (activeHolders == 0) {
                _current.value = null
            }
        }
    }
}
