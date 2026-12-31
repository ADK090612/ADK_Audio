package com.adk.audio.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource as str
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adk.audio.R
import com.adk.audio.data.EarphoneCatalog
import com.adk.audio.platform.DeviceRegistrations

@Composable
internal fun DeviceRegistrationPrompt(registrations: DeviceRegistrations) {
    val state by registrations.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        registrations.refreshNotifications()
    }
    LaunchedEffect(state.next) {
        if (state.next != null && Build.VERSION.SDK_INT >= 33 && !registrations.permissionAsked) {
            registrations.askedPermission()
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val key = state.next ?: return
    val output = state.connected[key] ?: return
    key(key) {
        var choosing by remember { mutableStateOf(false) }
        val name = output.name.ifBlank { output.typeName() }
        if (choosing) {
            EarphonePicker(null, name, str(R.string.profile_model_hint), true, true,
                { registrations.dismiss(key) }) { id ->
                registrations.register(key, id)
            }
        } else {
            AdkDialog(str(R.string.new_device_title), { registrations.dismiss(key) },
                str(R.string.register_device_model), accept = { choosing = true }) {
                Text(str(R.string.new_device_body, name))
            }
        }
    }
}

@Composable
internal fun registeredModelLabel(id: String): String = EarphoneCatalog.find(id)?.let {
    it.name + " · " + it.modeLabel()
} ?: id.removePrefix("custom:")
