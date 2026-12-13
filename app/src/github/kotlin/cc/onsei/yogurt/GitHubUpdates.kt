package cc.onsei.yogurt

import androidx.compose.runtime.Composable
import cc.onsei.yogurt.ui.settings.AppUpdateSetting
import cc.onsei.yogurt.update.AppUpdater
import cc.onsei.yogurt.ui.library.rememberUpdateBadge

internal val distributionUpdates: DistributionUpdates? = GitHubUpdates {
    val app = YogurtApplication.instance
    AppUpdater(app, app.preferencesRepository)
}

internal class GitHubUpdates(createUpdater: () -> AppUpdater) : DistributionUpdates {
    private val updater by lazy(createUpdater)

    override fun resumePending() {
        // Initializing the shared updater reconciles pending APK downloads.
        updater
    }

    @Composable override fun rememberLibraryBadge(visible: Boolean, busy: Boolean) =
        rememberUpdateBadge(updater, visible, busy)

    @Composable override fun SettingsItem() = AppUpdateSetting(updater)
}
