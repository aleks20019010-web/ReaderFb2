package com.nightread.app.ui

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.test.core.app.ApplicationProvider
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement
import org.robolectric.Shadows

/**
 * Ensures [ComponentActivity] is registered in Robolectric's ShadowPackageManager
 * when running Compose UI tests on variants without `ui-test-manifest` (e.g. `testReleaseUnitTest`).
 */
internal class EnsureComponentActivityRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement {
        return object : Statement() {
            override fun evaluate() {
                val context = ApplicationProvider.getApplicationContext<Context>()
                val componentName = ComponentName(context, ComponentActivity::class.java)
                val activityInfo = Shadows.shadowOf(context.packageManager)
                    .addActivityIfNotPresent(componentName)
                activityInfo.exported = true
                if (activityInfo.theme == 0) {
                    activityInfo.theme = android.R.style.Theme_Material_Light_NoActionBar
                }
                base.evaluate()
            }
        }
    }
}
