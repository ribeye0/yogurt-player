package cc.onsei.yogurt

import androidx.compose.runtime.Composable

internal interface DistributionUpdates {
    fun resumePending()
    @Composable fun SettingsItem()
    @Composable fun rememberLibraryBadge(visible: Boolean, busy: Boolean): (@Composable () -> Unit)?
}
