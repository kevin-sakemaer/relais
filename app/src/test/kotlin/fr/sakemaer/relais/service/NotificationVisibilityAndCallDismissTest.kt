package fr.sakemaer.relais.service

import fr.sakemaer.relais.features.privacy.domain.policy.CallNotificationAction
import fr.sakemaer.relais.features.privacy.domain.policy.NotificationVisibilityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NotificationVisibilityAndCallDismissTest {

    private fun findRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile &&
                File(dir, "app/build.gradle.kts").isFile
            ) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Unable to locate repo root")
    }

    @Test
    fun messageAndCallNotificationsRespectForegroundAndDismissCorrectly() {
        val repoRoot = findRepoRoot()
        val mainSrc = File(repoRoot, "app/src/main/kotlin/fr/sakemaer/relais")

        val engineSrc = File(mainSrc, "service/RelaisNodeEngineCoordinator.kt").readText()
        val callCoordSrc = File(mainSrc, "features/calls/data/RelaisCallCoordinator.kt").readText()
        val presenterSrc = File(mainSrc, "service/RelaisNotificationPresenter.kt").readText()
        val appSrc = File(mainSrc, "RelaisApplication.kt").readText()

        assertTrue(
            "RelaisNodeEngineCoordinator must gate postMessageNotification with shouldShowMessageNotification(",
            engineSrc.contains("shouldShowMessageNotification("),
        )
        assertTrue(
            "RelaisCallCoordinator must gate postIncomingCallNotification with shouldShowIncomingCallNotification(",
            callCoordSrc.contains("shouldShowIncomingCallNotification("),
        )
        assertTrue(
            "RelaisCallCoordinator.answerCall must cancel call notification immediately",
            callCoordSrc.substringAfter("fun answerCall(").substringBefore("fun onAppForegroundChanged(")
                .contains("notificationPresenter.cancelCallNotification()"),
        )
        assertTrue(
            "RelaisCallCoordinator must expose onAppForegroundChanged(",
            callCoordSrc.contains("fun onAppForegroundChanged("),
        )
        assertFalse(
            "RelaisNotificationPresenter must not use un-foregrounded CallStyle.forOngoingCall",
            presenterSrc.contains("CallStyle.forOngoingCall"),
        )
        assertTrue(
            "RelaisNotificationPresenter.postOngoingCallNotification must cancel existing call notification first",
            presenterSrc.substringAfter("fun postOngoingCallNotification(").substringBefore("fun cancelCallNotification(")
                .contains("nm.cancel(NOTIF_ID_CALL)"),
        )
        assertTrue(
            "RelaisNotificationPresenter must expose cancelMessageNotification(",
            presenterSrc.contains("fun cancelMessageNotification("),
        )
        assertTrue(
            "RelaisApplication must registerActivityLifecycleCallbacks(",
            appSrc.contains("registerActivityLifecycleCallbacks("),
        )
    }

    @Test
    fun visibilityPolicyTruthTableCoversAllForegroundAndCallStates() {
        assertFalse(NotificationVisibilityPolicy.shouldShowMessageNotification(appInForeground = true))
        assertTrue(NotificationVisibilityPolicy.shouldShowMessageNotification(appInForeground = false))

        assertFalse(NotificationVisibilityPolicy.shouldShowIncomingCallNotification(appInForeground = true))
        assertTrue(NotificationVisibilityPolicy.shouldShowIncomingCallNotification(appInForeground = false))

        assertFalse(
            NotificationVisibilityPolicy.shouldShowOngoingCallNotification(
                appInForeground = true,
                callActive = true,
            ),
        )
        assertFalse(
            NotificationVisibilityPolicy.shouldShowOngoingCallNotification(
                appInForeground = false,
                callActive = false,
            ),
        )
        assertTrue(
            NotificationVisibilityPolicy.shouldShowOngoingCallNotification(
                appInForeground = false,
                callActive = true,
            ),
        )

        assertEquals(
            CallNotificationAction.CANCEL,
            NotificationVisibilityPolicy.callNotificationActionForForegroundChange(
                appInForeground = true,
                isIncomingRinging = true,
                isCallActive = false,
            ),
        )
        assertEquals(
            CallNotificationAction.CANCEL,
            NotificationVisibilityPolicy.callNotificationActionForForegroundChange(
                appInForeground = true,
                isIncomingRinging = false,
                isCallActive = true,
            ),
        )
        assertEquals(
            CallNotificationAction.SHOW_INCOMING,
            NotificationVisibilityPolicy.callNotificationActionForForegroundChange(
                appInForeground = false,
                isIncomingRinging = true,
                isCallActive = false,
            ),
        )
        assertEquals(
            CallNotificationAction.SHOW_ONGOING,
            NotificationVisibilityPolicy.callNotificationActionForForegroundChange(
                appInForeground = false,
                isIncomingRinging = false,
                isCallActive = true,
            ),
        )
        assertEquals(
            CallNotificationAction.CANCEL,
            NotificationVisibilityPolicy.callNotificationActionForForegroundChange(
                appInForeground = false,
                isIncomingRinging = false,
                isCallActive = false,
            ),
        )
    }

    @Test
    fun foregroundTrackerHandlesActivityTransitionsAndConfigChangesWithoutFalseDips() {
        val tracker = RelaisAppForegroundTracker()
        val events = mutableListOf<Boolean>()
        tracker.addListener { events.add(it) }

        assertFalse(tracker.isAppInForeground)
        assertFalse(tracker.isCallActivityInForeground)

        val mainId = 101
        val callId = 202
        val mainRotatedId = 102

        // Open main activity -> foreground (listener fires true once)
        tracker.onActivityStarted(mainId, isCallActivity = false)
        assertTrue(tracker.isAppInForeground)
        assertFalse(tracker.isCallActivityInForeground)
        assertEquals(listOf(true), events)

        // Transition Main -> Call: Call starts before Main stops; stays foreground without dip
        tracker.onActivityStarted(callId, isCallActivity = true)
        assertTrue(tracker.isAppInForeground)
        assertTrue(tracker.isCallActivityInForeground)
        tracker.onActivityStopped(mainId, isChangingConfigurations = false)
        assertTrue(tracker.isAppInForeground)
        assertTrue(tracker.isCallActivityInForeground)
        assertEquals(listOf(true), events)

        // Transition Call -> Main + config rotation on Main
        tracker.onActivityStarted(mainId, isCallActivity = false)
        tracker.onActivityStopped(callId, isChangingConfigurations = false)
        assertTrue(tracker.isAppInForeground)
        assertFalse(tracker.isCallActivityInForeground)

        tracker.onActivityStopped(mainId, isChangingConfigurations = true)
        assertTrue("Config rotation must keep foreground true", tracker.isAppInForeground)
        tracker.onActivityDestroyed(mainId, isChangingConfigurations = true)
        assertTrue(tracker.isAppInForeground)
        tracker.onActivityStarted(mainRotatedId, isCallActivity = false)
        assertEquals(listOf(true), events)

        // User presses Home -> background (listener fires false once)
        tracker.onActivityStopped(mainRotatedId, isChangingConfigurations = false)
        assertFalse(tracker.isAppInForeground)
        assertFalse(tracker.isCallActivityInForeground)
        assertEquals(listOf(true, false), events)

        // User re-opens app -> foreground (listener fires true again)
        tracker.onActivityStarted(mainRotatedId, isCallActivity = false)
        assertTrue(tracker.isAppInForeground)
        assertEquals(listOf(true, false, true), events)
    }
}
