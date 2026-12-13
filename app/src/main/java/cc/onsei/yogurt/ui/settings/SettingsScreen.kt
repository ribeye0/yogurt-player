package cc.onsei.yogurt.ui.settings

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.outlined.Download
import cc.onsei.yogurt.ui.downloads.ModelDownloadsScreen
import android.app.LocaleConfig
import android.app.LocaleManager
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.compose.material.icons.outlined.Language
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.ColorLens
import androidx.compose.material.icons.outlined.FastRewind
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.HeadsetOff
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.data.repository.DEFAULT_SHORT_AUDIO_SECONDS
import cc.onsei.yogurt.data.repository.MiniPlayerAction
import cc.onsei.yogurt.YogurtApplication
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.Subtitles
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.repository.SeekIntervals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings screen inspired by Salt Player (椒鹽音樂) customization architecture,
 * tailored specifically for doujin voice drama, ASMR, and situation audio management.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(directories: DirectorySettingsModel) {
    val preferencesRepo = YogurtApplication.instance.preferencesRepository
    val pages = listOf(R.string.settings_appearance, R.string.work_directories, R.string.audio_playback,
        R.string.sleep_timer, R.string.downloads_network, R.string.settings_about)
    val pager = rememberPagerState { pages.size }
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var showEqualizer by rememberSaveable { mutableStateOf(false) }
    if (showEqualizer) cc.onsei.yogurt.ui.player.EqualizerSheet { showEqualizer = false }
    var showModels by rememberSaveable { mutableStateOf(false) }
    if (showModels) {
        ModelDownloadsScreen(onBack = { showModels = false })
        return
    }

    // --- Preferences Flows ---
    val themeMode by preferencesRepo.themeMode.collectAsState(initial = "system")
    val isDynamicColor by preferencesRepo.isDynamicColor.collectAsState(initial = true)
    val isAmbientGlow by preferencesRepo.isAmbientGlow.collectAsState(initial = true)
    val isKeepScreenOn by preferencesRepo.isKeepScreenOn.collectAsState(initial = false)
    val isHapticFeedback by preferencesRepo.isHapticFeedback.collectAsState(initial = true)

    val tagRows by preferencesRepo.cardTagRows.collectAsState(initial = 4)
    val subtitleShortcut by preferencesRepo.subtitleNotificationShortcut.collectAsState(initial = true)
    val changeShortcut: (Boolean) -> Unit = { enabled ->
        scope.launch { preferencesRepo.setSubtitleNotificationShortcut(enabled) }
    }
    val isPrivacyMode by preferencesRepo.isPrivacyMode.collectAsState(initial = false)
    val miniAction by preferencesRepo.miniPlayerAction.collectAsState(initial = MiniPlayerAction.NEXT)
    val intervals by preferencesRepo.seekIntervals.collectAsState(initial = SeekIntervals())
    val isPauseOnUnplug by preferencesRepo.isPauseOnUnplug.collectAsState(initial = true)
    val isRememberProgress by preferencesRepo.isRememberProgress.collectAsState(initial = true)
    val isAudioFade by preferencesRepo.isAudioFade.collectAsState(initial = true)

    val defaultSleepMinutes by preferencesRepo.defaultSleepMinutes.collectAsState(initial = 30)
    val isStopAfterTrack by preferencesRepo.isStopAfterTrack.collectAsState(initial = false)

    val filterShortAudioSeconds by preferencesRepo.filterShortAudioSeconds.collectAsState(initial = DEFAULT_SHORT_AUDIO_SECONDS)
    val isWifiOnlyDownload by preferencesRepo.isWifiOnlyDownload.collectAsState(initial = false)

    // --- Selection Bottom Sheet States ---
    var showThemeDialog by remember { mutableStateOf(false) }
    var showMiniActionDialog by rememberSaveable { mutableStateOf(false) }
    var seekDialogTitle by rememberSaveable { mutableStateOf<Int?>(null) }
    var showTagRows by rememberSaveable { mutableStateOf(false) }
    var showSleepTimerDialog by remember { mutableStateOf(false) }
    var showFilterAudioDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.nav_settings),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                )
            )
        },
    ) { innerPadding ->
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
            ScrollableTabRow(selectedTabIndex = pager.currentPage, edgePadding = 8.dp) {
                pages.forEachIndexed { index, label ->
                    Tab(selected = pager.currentPage == index, onClick = { scope.launch { pager.animateScrollToPage(index) } },
                        text = { Text(stringResource(label), maxLines = 1) })
                }
            }
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), key = { pages[it] }) { page ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
                    when (pages[page]) {
                        R.string.settings_appearance -> SaltSettingsGroup {
                            if (Build.VERSION.SDK_INT >= 33) {
                                AppLanguageSetting()
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                            }
                            val themeLabel = when (themeMode) {
                                "dark" -> stringResource(R.string.theme_dark)
                                "light" -> stringResource(R.string.theme_light)
                                else -> stringResource(R.string.system_default)
                            }
                            SaltSelectSettingItem(
                                icon = Icons.Outlined.Palette,
                                title = stringResource(R.string.theme_color),
                                subtitle = stringResource(R.string.theme_hint),
                                valueText = themeLabel,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showThemeDialog = true
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                            SaltSwitchSettingItem(
                                icon = Icons.Outlined.ColorLens,
                                title = stringResource(R.string.dynamic_color),
                                subtitle = stringResource(R.string.dynamic_color_hint),
                                checked = isDynamicColor,
                                onCheckedChange = { checked ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch { preferencesRepo.setDynamicColor(checked) }
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                            SaltSelectSettingItem(Icons.Outlined.Label, stringResource(R.string.card_tag_rows),
                                stringResource(R.string.card_tag_rows_hint), tagRowLabel(tagRows)) { showTagRows = true }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                            SaltSwitchSettingItem(
                                icon = Icons.Outlined.BlurOn,
                                title = stringResource(R.string.player_glow),
                                subtitle = stringResource(R.string.player_glow_hint),
                                checked = isAmbientGlow,
                                onCheckedChange = { checked ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch { preferencesRepo.setAmbientGlow(checked) }
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                            SaltSwitchSettingItem(
                                icon = Icons.Outlined.WbSunny,
                                title = stringResource(R.string.keep_screen_on),
                                subtitle = stringResource(R.string.keep_screen_hint),
                                checked = isKeepScreenOn,
                                onCheckedChange = { checked ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch { preferencesRepo.setKeepScreenOn(checked) }
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                            SaltSwitchSettingItem(
                                icon = Icons.Outlined.Vibration,
                                title = stringResource(R.string.haptics),
                                subtitle = stringResource(R.string.haptics_hint),
                                checked = isHapticFeedback,
                                onCheckedChange = { checked ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch { preferencesRepo.setHapticFeedback(checked) }
                                }
                            )
                        }

                        R.string.audio_playback -> SaltSettingsGroup {
                            SaltActionSettingItem(Icons.Outlined.GraphicEq, stringResource(R.string.equalizer),
                                stringResource(R.string.eq_scope), onClick = { showEqualizer = true })
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                            SaltSwitchSettingItem(Icons.Outlined.Subtitles, stringResource(R.string.subtitle_notification_shortcut),
                                stringResource(R.string.subtitle_notification_hint), subtitleShortcut, changeShortcut)
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                            SaltSwitchSettingItem(
                                icon = Icons.Outlined.Security,
                                title = stringResource(R.string.settings_privacy_mode),
                                subtitle = stringResource(R.string.settings_privacy_mode_desc),
                                checked = isPrivacyMode,
                                onCheckedChange = { checked ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch { preferencesRepo.setPrivacyMode(checked) }
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                            for ((title, seconds) in listOf(R.string.rewind_interval to intervals.back,
                                R.string.forward_interval to intervals.forward)) {
                                val icon = if (title == R.string.rewind_interval) Icons.Outlined.FastRewind else Icons.Outlined.FastForward
                                SaltSelectSettingItem(icon, stringResource(title), valueText = stringResource(R.string.time_seconds, seconds)) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    seekDialogTitle = title
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                            }

                            SaltSelectSettingItem(
                                icon = Icons.Outlined.SkipNext,
                                title = stringResource(R.string.mini_player_action),
                                subtitle = stringResource(R.string.mini_player_action_hint),
                                valueText = miniAction.label(intervals),
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showMiniActionDialog = true
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                            SaltSwitchSettingItem(
                                icon = Icons.Outlined.HeadsetOff,
                                title = stringResource(R.string.pause_disconnect),
                                subtitle = stringResource(R.string.pause_disconnect_hint),
                                checked = isPauseOnUnplug,
                                onCheckedChange = { checked ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch { preferencesRepo.setPauseOnUnplug(checked) }
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                            SaltSwitchSettingItem(
                                icon = Icons.Outlined.History,
                                title = stringResource(R.string.remember_position),
                                subtitle = stringResource(R.string.remember_position_hint),
                                checked = isRememberProgress,
                                onCheckedChange = { checked ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch { preferencesRepo.setRememberProgress(checked) }
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                            SaltSwitchSettingItem(
                                icon = Icons.Outlined.GraphicEq,
                                title = stringResource(R.string.audio_fade),
                                subtitle = stringResource(R.string.audio_fade_hint),
                                checked = isAudioFade,
                                onCheckedChange = { checked ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch { preferencesRepo.setAudioFade(checked) }
                                }
                            )
                        }

                        R.string.sleep_timer -> SaltSettingsGroup {
                            SaltSelectSettingItem(
                                icon = Icons.Outlined.Bedtime,
                                title = stringResource(R.string.timer_duration),
                                subtitle = stringResource(R.string.timer_duration_hint),
                                valueText = stringResource(R.string.time_minutes, defaultSleepMinutes),
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showSleepTimerDialog = true
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))

                            SaltSwitchSettingItem(
                                icon = Icons.Outlined.SkipNext,
                                title = stringResource(R.string.timer_wait_track),
                                subtitle = stringResource(R.string.timer_wait_hint),
                                checked = isStopAfterTrack,
                                onCheckedChange = { checked ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch { preferencesRepo.setStopAfterTrack(checked) }
                                }
                            )
                        }

                        R.string.work_directories -> {
                            SaltSettingsGroup { WorkDirectorySettings(directories) }
                            SaltSettingsGroup { FavoriteBackupSettings() }
                            SaltSettingsGroup {
                                val filterLabel = if (filterShortAudioSeconds <= 0) stringResource(R.string.filter_off) else stringResource(R.string.time_seconds, filterShortAudioSeconds)
                                SaltSelectSettingItem(
                                    icon = Icons.Outlined.FilterList,
                                    title = stringResource(R.string.filter_short),
                                    subtitle = stringResource(R.string.filter_short_hint),
                                    valueText = filterLabel,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        showFilterAudioDialog = true
                                    }
                                )
                                DirectoryDivider()

                                SaltActionSettingItem(
                                    icon = Icons.Outlined.CleaningServices,
                                    title = stringResource(R.string.clear_cache),
                                    subtitle = stringResource(R.string.clear_cache_hint),
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        scope.launch(Dispatchers.IO) {
                                            val cleared = runCatching { clearMediaCaches(context); true }
                                                .getOrDefault(false)
                                            withContext(Dispatchers.Main) {
                                                Toast.makeText(context, if (cleared) R.string.cache_cleared else R.string.cache_clear_failed, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                )
                            }
                        }

                        R.string.downloads_network -> SaltSettingsGroup {
                            SaltActionSettingItem(Icons.Outlined.Download, stringResource(R.string.model_downloads),
                                stringResource(R.string.model_downloads_hint), onClick = { showModels = true })
                            DirectoryDivider()
                            BackgroundCheckSetting()
                            DirectoryDivider()
                            DownloadFolderSetting()
                            DirectoryDivider()
                            DownloadRateSetting(preferencesRepo)
                            DirectoryDivider()
                            SaltSwitchSettingItem(
                                icon = Icons.Outlined.Wifi,
                                title = stringResource(R.string.settings_wifi_only),
                                subtitle = stringResource(R.string.settings_wifi_only_desc),
                                checked = isWifiOnlyDownload,
                                onCheckedChange = { checked ->
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    scope.launch { preferencesRepo.setWifiOnlyDownload(checked) }
                                }
                            )
                        }

                        R.string.settings_about -> SaltSettingsGroup {
                            SaltActionSettingItem(
                                icon = Icons.Outlined.Info,
                                title = stringResource(R.string.about_player),
                                subtitle = "v${cc.onsei.yogurt.BuildConfig.VERSION_NAME} · " + stringResource(R.string.app_tagline),
                                onClick = {
                                    Toast.makeText(context, R.string.app_tagline, Toast.LENGTH_SHORT).show()
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                            val uriHandler = LocalUriHandler.current
                            SaltActionSettingItem(
                                icon = Icons.Outlined.Security,
                                title = stringResource(R.string.privacy_policy),
                                subtitle = stringResource(R.string.privacy_policy_summary),
                                onClick = {
                                    try {
                                        uriHandler.openUri("https://ribeye0.github.io/yogurt-player/privacy.html")
                                    } catch (_: IllegalArgumentException) {
                                        Toast.makeText(context, R.string.privacy_policy_open_failed, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            )
                            cc.onsei.yogurt.distributionUpdates?.let { updates ->
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                                updates.SettingsItem()
                            }
                        }
                    }
                }
            }
        }
    }

    // ==========================================
    // SaltUI Selection Bottom Sheets
    // ==========================================

    // 1. Theme Dialog
    if (showThemeDialog) {
        SaltSelectionBottomSheet(
            title = stringResource(R.string.theme_color),
            options = listOf(
                "system" to stringResource(R.string.system_default),
                "dark" to stringResource(R.string.theme_dark),
                "light" to stringResource(R.string.theme_light),
            ),
            selectedKey = themeMode,
            onSelect = { selected ->
                scope.launch { preferencesRepo.setThemeMode(selected) }
                showThemeDialog = false
            },
            onDismiss = { showThemeDialog = false }
        )
    }

    if (showMiniActionDialog) {
        SaltSelectionBottomSheet(
            title = stringResource(R.string.mini_player_action),
            options = MiniPlayerAction.entries.map { it to it.label(intervals) },
            selectedKey = miniAction,
            onSelect = { action ->
                scope.launch { preferencesRepo.setMiniPlayerAction(action) }
                showMiniActionDialog = false
            },
            onDismiss = { showMiniActionDialog = false },
        )
    }

    // 2. Seek Step Dialog
    if (showTagRows) {
        SaltSelectionBottomSheet(stringResource(R.string.card_tag_rows),
            listOf(0, 1, 2, 3, 4, Int.MAX_VALUE).map { it to tagRowLabel(it) }, tagRows,
            { rows -> scope.launch { preferencesRepo.setCardTagRows(rows) }; showTagRows = false },
            { showTagRows = false })
    }
    seekDialogTitle?.let { title ->
        val rewind = title == R.string.rewind_interval
        SaltSelectionBottomSheet(
            title = stringResource(title),
            options = listOf(
                5 to stringResource(R.string.time_seconds, 5),
                10 to stringResource(R.string.recommended_value, stringResource(R.string.time_seconds, 10)),
                15 to stringResource(R.string.time_seconds, 15),
                30 to stringResource(R.string.time_seconds, 30),
                60 to stringResource(R.string.time_seconds, 60),
            ),
            selectedKey = if (rewind) intervals.back else intervals.forward,
            onSelect = { selected ->
                scope.launch {
                    if (rewind) preferencesRepo.setSeekIntervals(back = selected)
                    else preferencesRepo.setSeekIntervals(forward = selected)
                }
                seekDialogTitle = null
            },
            onDismiss = { seekDialogTitle = null }
        )
    }

    // 3. Sleep Timer Dialog
    if (showSleepTimerDialog) {
        SaltSelectionBottomSheet(
            title = stringResource(R.string.timer_duration),
            options = listOf(
                15 to stringResource(R.string.time_minutes, 15),
                30 to stringResource(R.string.recommended_value, stringResource(R.string.time_minutes, 30)),
                45 to stringResource(R.string.time_minutes, 45),
                60 to stringResource(R.string.time_minutes, 60),
                90 to stringResource(R.string.time_minutes, 90),
            ),
            selectedKey = defaultSleepMinutes,
            onSelect = { selected ->
                scope.launch { preferencesRepo.setDefaultSleepMinutes(selected) }
                showSleepTimerDialog = false
            },
            onDismiss = { showSleepTimerDialog = false }
        )
    }

    // 4. Filter Short Audio Dialog
    if (showFilterAudioDialog) {
        SaltSelectionBottomSheet(
            title = stringResource(R.string.filter_threshold),
            options = listOf(
                0 to stringResource(R.string.filter_show_all),
                DEFAULT_SHORT_AUDIO_SECONDS to stringResource(R.string.recommended_value, stringResource(R.string.shorter_than, DEFAULT_SHORT_AUDIO_SECONDS)),
                10 to stringResource(R.string.shorter_than, 10),
                30 to stringResource(R.string.shorter_than, 30),
                60 to stringResource(R.string.shorter_than, 60),
            ),
            selectedKey = filterShortAudioSeconds,
            onSelect = { selected ->
                scope.launch { preferencesRepo.setFilterShortAudioSeconds(selected) }
                showFilterAudioDialog = false
            },
            onDismiss = { showFilterAudioDialog = false }
        )
    }
}

// ==========================================
// SaltUI Styled Components
// ==========================================

@RequiresApi(33)
@Composable
private fun AppLanguageSetting() {
    val context = LocalContext.current
    val manager = context.getSystemService(LocaleManager::class.java)
    val supported = remember(context) {
        val locales = LocaleConfig(context).supportedLocales ?: LocaleList.getEmptyLocaleList()
        (0 until locales.size()).map { locales[it] }
            .sortedWith(compareBy({ it.language }, { it.language == "zh" && it.country == "CN" }))
    }
    val systemDefault = stringResource(R.string.system_default)
    val options = listOf("" to systemDefault) + supported.map { locale ->
        val tag = locale.toLanguageTag()
        val name = when (tag) {
            "zh-TW" -> stringResource(R.string.language_traditional_chinese)
            "zh-CN" -> stringResource(R.string.language_simplified_chinese)
            else -> locale.getDisplayName(locale)
        }
        tag to name
    }
    val current = manager.applicationLocales[0]
    val selected = current?.let { requested ->
        supported.firstOrNull { it == requested }
            ?: supported.firstOrNull { LocaleList.matchesLanguageAndScript(it, requested) }
    }
    val selectedTag = selected?.toLanguageTag().orEmpty()
    var choosing by remember { mutableStateOf(false) }
    val title = stringResource(R.string.app_language)
    SaltSelectSettingItem(
        icon = Icons.Outlined.Language,
        title = title,
        subtitle = stringResource(R.string.language_hint),
        valueText = options.first { it.first == selectedTag }.second,
        onClick = { choosing = true },
    )
    if (choosing) {
        SaltSelectionBottomSheet(
            title = title,
            options = options,
            selectedKey = selectedTag,
            onSelect = { tag ->
                choosing = false
                manager.applicationLocales = LocaleList.forLanguageTags(tag)
            },
            onDismiss = { choosing = false },
        )
    }
}

@Composable
private fun SaltSettingsGroup(
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
internal fun SaltSwitchSettingItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SaltIconBadge(icon = icon)
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun SaltSelectSettingItem(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    valueText: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SaltIconBadge(icon = icon)
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
internal fun SaltActionSettingItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SaltIconBadge(icon = icon)
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (enabled) Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowForwardIos,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
        )
    }
}

@Composable
private fun SaltIconBadge(icon: ImageVector) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .background(
                MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun tagRowLabel(rows: Int) = when (rows) {
    0 -> stringResource(R.string.tags_hidden)
    Int.MAX_VALUE -> stringResource(R.string.tags_unlimited)
    else -> pluralStringResource(R.plurals.tag_row_count, rows, rows)
}

@Composable
private fun MiniPlayerAction.label(intervals: SeekIntervals): String = when (this) {
    MiniPlayerAction.REWIND -> stringResource(R.string.player_back_seconds, intervals.back)
    MiniPlayerAction.FAST_FORWARD -> stringResource(R.string.player_forward_seconds, intervals.forward)
    MiniPlayerAction.PREVIOUS -> stringResource(R.string.player_previous)
    MiniPlayerAction.NEXT -> stringResource(R.string.player_next)
    MiniPlayerAction.HIDDEN -> stringResource(R.string.mini_player_hide_button)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> SaltSelectionBottomSheet(
    title: String,
    options: List<Pair<T, String>>,
    selectedKey: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .navigationBarsPadding()
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(16.dp))

            options.forEach { (key, label) ->
                val isSelected = key == selectedKey
                Surface(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelect(key)
                    },
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
