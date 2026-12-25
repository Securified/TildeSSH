package io.github.tildessh.ui.licenses

import android.content.pm.PackageManager
import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.tildessh.R
import io.github.tildessh.ui.CardList
import io.github.tildessh.ui.TildeCard
import io.github.tildessh.ui.TitleBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class Entry(val component: LicensedComponent, val paragraphs: List<String>)

@Composable
fun LicensesScreen(expandApp: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val appName = stringResource(R.string.app_name)
    val appLicense = LicensedComponent(
        name = appName,
        version = null,
        license = stringResource(R.string.license_gpl),
        copyrights = listOf(stringResource(R.string.app_copyright), stringResource(R.string.license_no_warranty)),
        notice = null,
        text = "",
    )
    // About 60 KB of text, so not on the main thread.
    val entries by produceState<List<Entry>?>(null, appLicense) {
        value = withContext(Dispatchers.IO) {
            val version = context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0)).versionName
            loadEntries(resources, appLicense.copy(version = version))
        }
    }
    var expanded by rememberSaveable { mutableStateOf(if (expandApp) setOf(appName) else emptySet()) }

    Scaffold(
        topBar = { TitleBar(stringResource(R.string.settings_oss_licenses), onBack) },
    ) { padding ->
        CardList(padding) {
            items(entries.orEmpty(), key = { it.component.name }) { entry ->
                val name = entry.component.name
                LicenseCard(entry, expanded = name in expanded) {
                    expanded = if (name in expanded) expanded - name else expanded + name
                }
            }
        }
    }
}

private fun loadEntries(resources: Resources, appLicense: LicensedComponent): List<Entry> {
    fun read(id: Int) = resources.openRawResource(id).bufferedReader().use { it.readText() }
    val app = appLicense.copy(text = read(R.raw.gpl_3_0))
    return (listOf(app) + parseLicenses(read(R.raw.third_party_licenses))).map { Entry(it, paragraphs(it.text)) }
}

/** Only the top part is a button, so the license text is easy to select. */
@Composable
private fun LicenseCard(entry: Entry, expanded: Boolean, onToggle: () -> Unit) {
    val component = entry.component
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    TildeCard {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .clickable(
                    onClickLabel = stringResource(if (expanded) R.string.licenses_hide_text else R.string.licenses_show_text),
                    role = Role.Button,
                    onClick = onToggle,
                )
                .padding(16.dp),
        ) {
            SelectionContainer(Modifier.weight(1f)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(component.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics { heading() })
                    component.version?.let {
                        Text(stringResource(R.string.licenses_version, it), style = MaterialTheme.typography.bodyMedium, color = secondary)
                    }
                    Text(component.license, style = MaterialTheme.typography.bodyMedium, color = secondary)
                    component.copyrights.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = secondary) }
                }
            }
            Icon(
                if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = secondary,
            )
        }
        component.notice?.let { notice ->
            // NOTICE files are laid out in boxes of = signs, so they keep their lines.
            SelectionContainer(
                Modifier
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                    .horizontalScroll(rememberScrollState()),
            ) {
                Text(notice, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, softWrap = false)
            }
        }
        if (expanded) {
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            SelectionContainer {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    entry.paragraphs.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
    }
}
