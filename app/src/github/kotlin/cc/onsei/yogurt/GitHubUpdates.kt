package cc.onsei.yogurt

import androidx.compose.runtime.Composable
import cc.onsei.yogurt.ui.settings.AppUpdateSetting
import cc.onsei.yogurt.update.AppUpdater

internal val distributionUpdates: DistributionUpdates? = object : DistributionUpdates {
    private val updater by lazy {
        val app = YogurtApplication.instance
        AppUpdater(app, app.preferencesRepository)
    }

    override fun resumePending() {
        // Initializing the shared updater reconciles pending APK downloads.
        updater
    }

    @Composable override fun SettingsItem() = AppUpdateSetting(updater)
}
