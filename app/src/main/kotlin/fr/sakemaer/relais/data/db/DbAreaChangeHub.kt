package fr.sakemaer.relais.data.db

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Conflated, race-free change notification hub keyed by database table/area.
 * Uses [StateFlow] counters so any `notifyChanged` emitted while an initial query is
 * still executing triggers an immediate re-query instead of being dropped.
 */
internal class DbAreaChangeHub {

    private val changeSeq = AtomicLong(0L)
    private val globalVersion = MutableStateFlow(0L)
    private val areaVersions = ConcurrentHashMap<String, MutableStateFlow<Long>>()
    private val _changes = MutableStateFlow("")
    val changes: StateFlow<String> = _changes.asStateFlow()

    fun notifyChanged(area: String) {
        val seq = changeSeq.incrementAndGet()
        areaVersions.getOrPut(area) { MutableStateFlow(0L) }.value = seq
        globalVersion.value = seq
        _changes.value = "$area:$seq"
    }

    fun observeAreas(vararg areas: String): Flow<Unit> = when (areas.size) {
        0 -> globalVersion.map { }
        1 -> areaVersions.getOrPut(areas[0]) { MutableStateFlow(0L) }.map { }
        else -> combine(areas.map { areaVersions.getOrPut(it) { MutableStateFlow(0L) } }) { }
    }
}
