package fr.louissaglio.kimi.android.e2e

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import fr.louissaglio.kimi.android.navigation.SESSIONS_LINK
import fr.louissaglio.kimi.android.navigation.SESSION_LINK_BASE

/**
 * The app under test, moved with its own links (`kimi-code://…`) rather than by
 * tapping through screens a scenario is not about. The process stays warm for the
 * whole run; the test runner (AndroidJUnitRunner) finishes the activity after each
 * scenario, so each one starts from a fresh activity on the session list.
 */
object App {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    /** The resumed activity, once one is. */
    val activity: Activity
        get() {
            var found: Activity? = null
            val deadline = System.currentTimeMillis() + 10_000
            while (found == null && System.currentTimeMillis() < deadline) {
                instrumentation.runOnMainSync {
                    found = ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(Stage.RESUMED).firstOrNull()
                }
                if (found == null) Thread.sleep(50)
            }
            return checkNotNull(found) { "no resumed activity" }
        }

    fun openSessionList() = open(SESSIONS_LINK)

    /** Leaves the app for the device's home screen, as the Home button does, and
     * returns once the app's activity is stopped. */
    fun goHome() {
        instrumentation.targetContext.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        val deadline = System.currentTimeMillis() + 10_000
        while (true) {
            var stopped = false
            instrumentation.runOnMainSync {
                stopped = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.STOPPED).isNotEmpty()
            }
            if (stopped) return
            check(System.currentTimeMillis() < deadline) { "the app never went to the background" }
            Thread.sleep(50)
        }
    }

    /** Brings the app back from the launcher, as its icon does. */
    fun bringBack() {
        val context = instrumentation.targetContext
        val launch = checkNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        instrumentation.waitForIdleSync()
        activity
    }

    fun openSession(id: String) = open("$SESSION_LINK_BASE/${Uri.encode(id)}")

    private fun open(link: String) {
        val context = instrumentation.targetContext
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(link))
                .setPackage(context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        instrumentation.waitForIdleSync()
        activity // a running app gets the link in onNewIntent; a cold one is resumed by now
        instrumentation.waitForIdleSync()
    }
}
