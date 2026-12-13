package fr.sakemaer.relais.reticulum.core.data

import android.os.SystemClock
import fr.sakemaer.relais.core.time.MonotonicClock

class AndroidMonotonicClock : MonotonicClock {
    override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()
}
