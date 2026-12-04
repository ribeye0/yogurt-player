package cc.onsei.yogurt.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.repository.UserPreferencesRepository
import kotlinx.coroutines.launch
import java.text.NumberFormat

@Composable
internal fun DownloadRateSetting(preferences: UserPreferencesRepository) {
    val rate by preferences.downloadRateMiB.collectAsState(initial = 0.0)
    val number = NumberFormat.getNumberInstance().apply {
        isGroupingUsed = false
        maximumFractionDigits = 2
    }
    var editing by rememberSaveable { mutableStateOf(false) }
    var input by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val title = stringResource(R.string.download_rate)
    SaltActionSettingItem(Icons.Outlined.Speed, title,
        if (rate == 0.0) stringResource(R.string.rate_unlimited) else "${number.format(rate)} MiB/s") {
        input = number.format(rate)
        editing = true
    }
    if (editing) {
        val value = input.replace(',', '.').toDoubleOrNull()?.takeIf {
            input.matches(Regex("""[0-9]*([.,][0-9]{0,2})?""")) && it.isFinite() && (it == 0.0 || it >= 0.01)
        }
        AlertDialog(onDismissRequest = { editing = false }, title = { Text(title) }, text = {
            Column {
                Text(stringResource(R.string.download_rate_hint))
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(value = input, onValueChange = { input = it }, singleLine = true,
                    label = { Text("MiB/s") }, isError = input.isNotEmpty() && value == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
        }, confirmButton = {
            TextButton(enabled = value != null, onClick = {
                if (value != null) scope.launch {
                    preferences.setDownloadRateMiB(value)
                    editing = false
                }
            }) { Text(stringResource(android.R.string.ok)) }
        }, dismissButton = {
            TextButton(onClick = { editing = false }) { Text(stringResource(android.R.string.cancel)) }
        })
    }
}
