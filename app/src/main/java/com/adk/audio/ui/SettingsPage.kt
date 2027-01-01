package com.adk.audio.ui

import android.content.Intent
import android.media.audiofx.AudioEffect
import android.provider.Settings
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adk.audio.R
import com.adk.audio.BuildConfig
import com.adk.audio.ServiceState
import com.adk.audio.platform.MixMode
import com.adk.audio.platform.EqualizerService
import com.adk.audio.data.Language
import com.adk.audio.data.baseProfile
import com.adk.audio.data.Theme

@Composable
internal fun ConfirmOffSwitch(checked: Boolean, boot: Boolean = false, enabled: Boolean = true,
    onChange: (Boolean) -> Unit) {
    var confirmOff by remember(checked, boot, enabled) { mutableStateOf(false) }
    Toggle(str(if (boot) R.string.boot else R.string.background), checked, enabled) { on ->
        if (on) onChange(true) else confirmOff = true
    }
    if (enabled && checked && confirmOff) {
        AdkDialog(str(if (boot) R.string.boot_confirm else R.string.background_confirm), { confirmOff = false }, str(R.string.background_disable),
            accept = {
                confirmOff = false
                onChange(false)
            }) {
            Text(str(if (boot) R.string.boot_effects else R.string.background_effects))
        }
    }
}

@Composable
fun ColumnScope.SettingsPage(s: Screen, wide: Boolean) {
    val prefs = s.settings
    val vm = s.vm
    val service by vm.runtime.service.collectAsStateWithLifecycle()
    val support by vm.runtime.audio.support.collectAsStateWithLifecycle()
    val audio = vm.runtime.audio
    val mix by audio.mixMode.collectAsStateWithLifecycle()
    if (mix == MixMode.TESTING) {
        AdkDialog(str(R.string.mix_check), { audio.requestMix(false) }, str(R.string.mix_keep),
            accept = audio::confirmMix) { Caption(str(R.string.mix_timeout)) }
    }
    var section by rememberSaveable { mutableIntStateOf(0) }
    val updateBackdrop = LocalUpdateBackdrop.current
    DisposableEffect(section, updateBackdrop) {
        updateBackdrop(section == 2)
        onDispose { updateBackdrop(false) }
    }
    Choices(listOf(str(R.string.settings_general), str(R.string.app_info), str(R.string.updates)), section, role = Role.Tab) {
        section = it
    }
    BackHandler(section != 0) { section = 0 }
    if (section == 2) {
        AppUpdatePage()
        return
    }
    if (section == 1) {
        AppInfo(wide)
        return
    }
    TwoColumns(wide, {
        Glass {
            Toggle(str(R.string.band_title, s.graph.readback.byFrequency.size), prefs.enabled,
                large = true, onChange = s.enable)
            Toggle(str(R.string.auto_switch), prefs.automatic, onChange = vm::automatic)
            Pill(str(R.string.device_settings), Modifier.fillMaxWidth(), Glyph.DEVICES) {
                s.navigate(Page.DEVICES)
            }
        }
        Glass {
            Title(str(R.string.theme))
            Choices(listOf(str(R.string.system), str(R.string.dark), str(R.string.light)), prefs.theme.ordinal) { i ->
                vm.change { it.copy(theme = Theme.entries[i]) }
            }
            var languagesOpen by remember { mutableStateOf(false) }
            val systemLabel = str(R.string.system)
            Title(str(R.string.language)) {
                Box {
                    Pill(prefs.language.nativeLabel.ifBlank { systemLabel }, glyph = Glyph.NEXT) {
                        languagesOpen = true
                    }
                    DropdownMenu(languagesOpen, onDismissRequest = { languagesOpen = false }) {
                        Language.entries.forEach { language ->
                            DropdownMenuItem(
                                text = { Text(language.nativeLabel.ifBlank { systemLabel }) },
                                trailingIcon = { if (language == prefs.language) Mark(Glyph.CHECK) },
                                onClick = {
                                    languagesOpen = false
                                    vm.change { it.copy(language = language) }
                                }
                            )
                        }
                    }
                }
            }
        }
        Glass {
            Toggle(str(R.string.output_light), s.lights.on, onChange = s.lights.toggle)
            if (s.lights.failed) Caption(str(R.string.visual_unavailable))
        }
        Glass {
            if (audio.samsungPanel) SamsungSoundSettings(s) else {
                Toggle(str(R.string.global_eq), mix.selected,
                    enabled = prefs.enabled && (mix.selected || s.routes.single != null), onChange = audio::requestMix)
                if (mix.selected) Caption(str(R.string.mix_limits, s.eq.readback.byFrequency.size))
                if (mix == MixMode.FAILED) Caption(str(R.string.mix_reverted))
            }
            ConfirmOffSwitch(prefs.background) { on -> vm.change { it.copy(background = on) } }
            val context = LocalContext.current
            if (prefs.background && android.os.Build.VERSION.SDK_INT < 33) {
                Pill(str(R.string.eq_notifications)) {
                    runCatching {
                        EqualizerService.ensureChannel(context)
                        context.startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .putExtra(Settings.EXTRA_CHANNEL_ID, EqualizerService.CHANNEL))
                    }.onFailure { vm.runtime.errors.tryEmit(R.string.unavailable) }
                }
            }
            ConfirmOffSwitch(prefs.boot, boot = true, enabled = prefs.background) { on ->
                vm.change { it.copy(boot = on) }
            }
            PairLine(str(R.string.service), str(when (service) {
                ServiceState.STOPPED -> R.string.off
                ServiceState.RUNNING -> R.string.running
                ServiceState.STARTING -> R.string.starting
                ServiceState.BLOCKED -> R.string.blocked
            }))
            if (service == ServiceState.BLOCKED) Pill(str(R.string.retry), click = vm.runtime::startService)
        }
        QuickSettings(s)
    }, {
        Glass {
            Title(str(R.string.diagnostics), Glyph.WAVE)
            PairLine(str(R.string.eq), if (s.eq.partial) str(R.string.eq_partial) else phaseText(s.eq.phase))
            if (s.eq.sessions > 1 && s.eq.session?.id != 0) {
                PairLine(str(R.string.checked_sessions), str(R.string.session_total, s.eq.verifiedSessions, s.eq.sessions))
            }
            val readback = s.eq.readback.byFrequency
            if (readback.isNotEmpty()) {
                var expanded by remember(s.eq.session) { mutableStateOf(false) }
                TextButton(onClick = { expanded = !expanded }, shape = MaterialTheme.shapes.medium) {
                    Text(if (expanded) str(R.string.collapse_bands) else str(R.string.read_bands, readback.size))
                }
                if (expanded) readback.toSortedMap().forEach { (center, mb) ->
                    PairLine(frequency(center), str(R.string.db, mb / 100f))
                }
            }
            if (s.eq.verifiedChannels > 0) {
                PairLine(str(R.string.engine_channels),str(R.string.channel_count,s.eq.verifiedChannels))
            }
            PairLine(str(R.string.stage), stageLabel(s))
            PairLine(str(if (s.profile.customRoom) R.string.room_on else R.string.hall), if (s.eq.hallExcluded) str(R.string.effect_excluded) else hallLabel(s.eq.hall.status))
            PairLine(s.routes.label(), s.routes.single?.name ?: str(R.string.unknown))
            PairLine(str(R.string.profile), s.profile.label())
            s.eq.hall.decayMs?.let { PairLine(str(R.string.decay_label), str(R.string.decay, it/1000f)) }
            s.eq.hall.hfMb?.let { PairLine(str(R.string.reverb_hf), str(R.string.db, it / 100f)) }
            s.eq.hall.earlyMs?.let { PairLine(str(R.string.early_delay), str(R.string.delay_ms, it)) }
            if (s.eq.rounded) Caption(str(R.string.rounded))
            if (s.eq.limited) Caption(str(R.string.limited))
            s.eq.preampDb?.let { PairLine(str(R.string.preamp),str(R.string.db,it)) }
            val unknown = str(R.string.unknown)
            val session = s.eq.session
            PairLine(str(R.string.session), when {
                session == null -> unknown
                session.id == 0 -> str(R.string.output_mix)
                session.owner.isEmpty() -> str(R.string.playing_id, session.id)
                else -> str(R.string.session_value, session.owner, session.id)
            })
            PairLine(str(R.string.effects), support?.let { str(R.string.count, it.count) } ?: unknown)
            val yes = str(R.string.yes)
            val no = str(R.string.no)
            val known = s.eq.readback.byFrequency.isNotEmpty()
            PairLine(str(R.string.effect_control), if (s.eq.control) yes else if (session == null) unknown else no)
            PairLine(str(R.string.effect_enabled), if (s.eq.enabled) yes else if (known) no else unknown)
            listOf(R.string.eq to support?.eq, R.string.dynamics to support?.dynamics, R.string.bass to support?.bass)
                .forEach { (label, present) ->
                    PairLine(str(label), if (present == null) unknown else str(if (present) R.string.available else R.string.unavailable))
                }
            listOfNotNull(s.eq.error, s.eq.preampError, s.eq.spatialError).forEach {
                Text(str(R.string.error_code, it), color = MaterialTheme.colorScheme.error)
            }
            Pill(str(R.string.refresh), click = vm.runtime.audio::refresh)
        }
        Glass {
            ConfirmButton(str(R.string.settings_reset), str(R.string.reset_body), danger = true, action = vm::reset)
        }
    })
}

@Composable
private fun AppInfo(wide: Boolean) {
    val link = LocalUriHandler.current
    var releaseNotes by remember { mutableStateOf(false) }
    if (releaseNotes) AdkDialog(str(R.string.release_notes) + " · " + BuildConfig.VERSION_NAME,
        { releaseNotes = false }, str(R.string.back), accept = { releaseNotes = false }, dismissLabel = null) {
        Text(str(R.string.release_notes_013))
    }
    TwoColumns(wide, {
        Glass {
            Title(str(R.string.app_version))
            PairLine(str(R.string.app_name), BuildConfig.VERSION_NAME)
            Caption(str(R.string.build_number))
            Text(BuildConfig.BUILD_NUMBER, Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelLarge,
                maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Pill(str(R.string.release_notes)) {
                releaseNotes = true
            }
        }
        Glass {
            Title(str(R.string.licenses))
            Caption(str(R.string.license_body))
            Pill(str(R.string.license_link)) {
                runCatching { link.openUri("https://www.apache.org/licenses/LICENSE-2.0") }
            }
        }
    }, {
        Glass {
            Title(str(R.string.earphone_sources))
            OpraCredit()
            Pill("CC BY-SA 4.0") { runCatching { link.openUri("https://creativecommons.org/licenses/by-sa/4.0/") } }
        }
    })
}


@Composable
private fun SamsungSoundSettings(s: Screen) {
    val context = LocalContext.current
    val panel = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    Pill(str(R.string.samsung_eq), Modifier.fillMaxWidth(), Glyph.EQ) {
        runCatching {
            panel.launch(Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
                .setPackage("com.sec.android.app.soundalive")
                .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC))
        }.recoverCatching { context.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS)) }
            .onFailure { s.vm.runtime.errors.tryEmit(R.string.unavailable) }
    }
}

@Composable
fun BackupCard(s: Screen) {
    val presets by s.vm.runtime.repository.eqPresets.collectAsStateWithLifecycle(initialValue = emptyList())
    val vm = s.vm
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) vm.transfer(it, true)
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) vm.transfer(it, false)
    }
    Glass {
        Title(str(R.string.backup))
        val canExport = s.profiles.any { it != baseProfile } || presets.isNotEmpty()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(str(R.string.export_file), Modifier.weight(1f), enabled = canExport) { exporter.launch("ADK-Audio.json") }
            Pill(str(R.string.import_file), Modifier.weight(1f)) { importer.launch(arrayOf("application/json", "text/plain")) }
        }
    }
}
