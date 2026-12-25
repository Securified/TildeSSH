package io.github.tildessh.ui.lock

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.tildessh.R
import io.github.tildessh.security.AppLock
import io.github.tildessh.ui.authenticate
import io.github.tildessh.ui.noBiometricReason

@Composable
fun LockScreen(appLock: AppLock) {
    val activity = LocalActivity.current as FragmentActivity
    val context = LocalContext.current
    val title = stringResource(R.string.lock_prompt_title)
    var error by remember { mutableStateOf<String?>(null) }
    var noBiometric by remember { mutableStateOf<Int?>(null) }
    val unlock = {
        error = null
        if (!appLock.turnOffIfScreenLockRemoved()) {
            noBiometric = context.noBiometricReason()
            activity.authenticate(title, onSuccess = appLock::unlock, onError = { error = it })
        }
    }
    // On resume, since the system cancels a prompt raised by an app that isn't on top yet.
    LifecycleResumeEffect(Unit) {
        unlock()
        onPauseOrDispose {}
    }
    BackHandler { activity.moveTaskToBack(true) }

    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            // Large text in landscape could push the button out of view.
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
    ) {
        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(48.dp))
        Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.headlineSmall)
        noBiometric?.let {
            Text(
                stringResource(it),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        error?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        Button(onClick = unlock) { Text(stringResource(R.string.lock_unlock)) }
    }
}
