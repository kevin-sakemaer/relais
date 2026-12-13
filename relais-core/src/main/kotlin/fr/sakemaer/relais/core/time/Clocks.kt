package fr.sakemaer.relais.core.time

interface MonotonicClock {
    fun elapsedRealtimeMs(): Long
}

interface WallClock {
    fun currentTimeMillis(): Long
}

class SystemWallClock : WallClock {
    override fun currentTimeMillis(): Long = System.currentTimeMillis()
}
