package com.adk.audio.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adk.audio.R
import com.adk.audio.data.*
import com.adk.audio.platform.Output
import com.adk.audio.platform.earphoneKey
import com.adk.audio.platform.registrationDevices

@Composable
fun NameDialog(title: String, existing: String, close: () -> Unit, save: (String) -> Unit) {
    var name by remember { mutableStateOf(existing) }
    AdkDialog(title, close, str(R.string.save), valid = name.isNotBlank(),
        accept = { save(name.trim()); close() }) {
        OutlinedTextField(name, { name = it.filterNot(Char::isISOControl).take(48) },
            singleLine = true, label = { Text(str(R.string.name)) })
    }
}

@Composable
private fun DeviceRow(s: Screen, output: Output) {
    var add by remember { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    val name = output.name.ifBlank { output.typeName() }
    val evidence = if (s.routes.routed.any { it.id == output.id }) s.routes.label() else str(R.string.connected_only)
    val key = s.routes.unique(output)
    val linked = key?.let { value -> s.profiles.singleOrNull { it.deviceKey == value && it.automatic } }
    val binding = when {
        key == null -> R.string.manual_only
        key.startsWith("port:") -> R.string.bind_port
        key.startsWith("name:") -> R.string.use_name
        else -> R.string.bind
    }
    val manualOutput = output.id in s.routes.selectableOutputIds
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            Caption(listOf(output.typeName(), evidence).distinct().joinToString(" · "))
            if (linked != null) {
                Caption(str(if (s.settings.automatic) R.string.profile_auto else R.string.profile_linked,
                    linked.label()), highlight = s.settings.automatic && linked.id == s.profile.id)
            }
        }
        if (manualOutput) IconAction(Glyph.CHECK, str(R.string.output_choose), s.routes.single == output) {
            choose = true
        }
        IconAction(Glyph.PLUS, str(if (key == null) R.string.new_profile else binding)) { add = true }
    }
    if (add) NameDialog(str(if (key == null) R.string.new_profile else binding), name.take(48), { add = false }) {
        s.vm.create(it, s.profile, output.copy(key = key))
    }
    if (key == null) Text(str(R.string.manual_only), style = MaterialTheme.typography.bodySmall)
    if (choose) AdkDialog(str(R.string.output_choose), { choose = false }, str(R.string.use), accept = {
        s.vm.runtime.audio.chooseOutput(output)
        choose = false
    }) {
        Text(name)
        Caption(str(R.string.output_choose_body))
    }
}

@Composable
private fun ProfileRow(s: Screen, p: Profile) {
    val selected = p.id == s.profile.id
    val base = p.id == BASE
    val label = p.label()
    val current = s.routes.single?.takeIf { s.routes.key != null }
    var bind by remember(current) { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var dialog by remember { mutableIntStateOf(0) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).heightIn(min = 48.dp).clickable(interactionSource = null, indication = null) { s.vm.runtime.choose(p.id) },
            verticalArrangement = Arrangement.Center) {
            Text(label, style = MaterialTheme.typography.titleSmall, color =
                if (selected) MaterialTheme.colorScheme.primary else LocalContentColor.current)
            val tags = listOfNotNull(p.deviceName.ifBlank { null },
                if (selected) str(R.string.chosen) else null,
                if (s.settings.defaultId == p.id) str(R.string.default_label) else null,
                if (p.automatic) str(R.string.auto) else null).joinToString(" · ")
            if (tags.isNotBlank()) Caption(tags)
            p.earphoneId?.let { id ->
                val model = EarphoneCatalog.find(id)
                Caption(if (model != null) model.name + " · " + model.modeLabel()
                    else id.removePrefix("custom:") + " · " + str(R.string.no_measurement))
            }
        }
        IconAction(Glyph.STAR, str(if (p.favorite) R.string.remove_fav else R.string.add_fav), p.favorite) {
            s.vm.edit(p.id) { it.copy(favorite = !it.favorite) }
        }
        Box {
            IconAction(Glyph.MORE, str(R.string.more)) { more = true }
            DropdownMenu(more, { more = false }) {
                DropdownMenuItem({ Text(str(R.string.use)) }, { s.vm.runtime.choose(p.id); more = false })
                DropdownMenuItem({ Text(str(R.string.register_earphone)) }, {
                    dialog = R.string.register_earphone
                    more = false
                })
                if (p.earphoneId != null) DropdownMenuItem({ Text(str(R.string.unregister_earphone)) }, {
                    s.vm.edit(p.id) { it.copy(earphoneId = null) }
                    more = false
                })
                DropdownMenuItem({ Text(str(R.string.make_default)) }, {
                    s.vm.change { it.copy(defaultId = p.id) }; more = false
                    s.vm.runtime.errors.tryEmit(R.string.profile_default)
                })
                if (!base && current != null && current.key != p.deviceKey) {
                    DropdownMenuItem({ Text(str(R.string.bind_current)) }, {
                        bind = true
                        more = false
                    })
                }
                if (p.deviceKey != null) DropdownMenuItem({ Text(str(R.string.bind_auto)) }, {
                    s.vm.edit(p.id) { it.copy(automatic = !it.automatic) }; more = false
                }, trailingIcon = { if (p.automatic) Mark(Glyph.CHECK) })
                listOf(R.string.duplicate, R.string.rename, R.string.delete).forEach { id ->
                    if (!base || id == R.string.duplicate) DropdownMenuItem({ Text(str(id)) }, { dialog = id; more = false })
                }
            }
        }
    }
    if (bind && current != null) {
        AdkDialog(str(R.string.bind_current), { bind = false }, str(R.string.save), accept = {
            s.vm.bindCurrent(p.id, current)
            bind = false
        }) {
            Text(label + " → " + current.name.ifBlank { current.typeName() })
            Caption(str(R.string.binding_notice))
            if (!s.settings.automatic) Caption(str(R.string.auto_switch) + " · " + str(R.string.off))
        }
    }
    when (dialog) {
        R.string.register_earphone -> EarphonePicker(p.earphoneId?.let(EarphoneCatalog::find),
            p.deviceName.ifBlank { label }, str(R.string.profile_model_hint), true, true, { dialog = 0 }) { id ->
            s.vm.edit(p.id) { it.copy(earphoneId = id) }
            dialog = 0
        }
        R.string.duplicate -> NameDialog(str(dialog), label, { dialog = 0 }) { s.vm.create(it, p, null) }
        R.string.rename -> NameDialog(str(dialog), label, { dialog = 0 }) { name -> s.vm.edit(p.id) { it.copy(name = name) } }
        R.string.delete -> AdkDialog(label, { dialog = 0 }, str(R.string.delete),
            accept = { dialog = 0; s.vm.delete(p) }) { Caption(str(R.string.delete_body)) }
    }
}

@Composable
private fun CodecCard(s: Screen) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val names = str(R.string.codec_names).split(',')
    val codec = s.profile.codec
    Glass {
        Title(str(R.string.codec), Glyph.BT)
        PairLine(str(R.string.profile), s.profile.label())
        Box {
            Pill(str(R.string.codec_mode, names[codec.ordinal])) { open = true }
            DropdownMenu(open, { open = false }) {
                RenderHint.entries.forEach { entry ->
                    DropdownMenuItem({ Text(names[entry.ordinal]) }, {
                        s.vm.edit(s.profile.id) { it.copy(codec = entry) }
                        open = false
                    }, trailingIcon = { if (entry == codec) Mark(Glyph.CHECK) })
                }
            }
        }

        Pill(str(R.string.bt_settings)) {
            runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                .onFailure { s.vm.runtime.errors.tryEmit(R.string.unavailable) }
        }
    }
}

@Composable
fun DevicesPage(s: Screen, wide: Boolean) {
    val p = s.profile
    val output = s.routes.single
    val tuning = s.routes.earphoneKey?.let { s.settings.earphones[it] }
    val registrations = s.vm.runtime.registrations
    val registration by registrations.state.collectAsStateWithLifecycle()
    val deviceKey = s.routes.registrationDevices().entries.firstOrNull { it.value == output }?.key
    val deviceModel = deviceKey?.let { registration.ledger.models[it] }
    TwoColumns(wide, {
        key(p.id, s.routes.selectionIdentity) {
            Glass {
                val name = output?.name?.takeIf { it.isNotBlank() } ?: output?.typeName() ?: str(R.string.unknown)
                Title(name, Glyph.DEVICES)
                PairLine(str(R.string.profile), p.label())
                val modelId = deviceModel ?: p.earphoneId
                val registered = modelId?.let(EarphoneCatalog::find)
                val model = modelId?.let { registeredModelLabel(it) }
                var registering by remember { mutableStateOf(false) }
                if (model != null) Caption(model, highlight = true)
                Pill(str(R.string.register_earphone), Modifier.fillMaxWidth(), Glyph.PLUS) { registering = true }
                if (model != null) TextButton(shape = MaterialTheme.shapes.medium, onClick = {
                    if (deviceKey != null && deviceModel != null) registrations.unregister(deviceKey)
                    else s.vm.edit(p.id) { it.copy(earphoneId = null) }
                }) {
                    Text(str(R.string.unregister_earphone))
                }
                if (registering) EarphonePicker(registered ?: tuning?.curve, name,
                    str(R.string.profile_model_hint), true, true, { registering = false }) { id ->
                    if (deviceKey != null) registrations.register(deviceKey, id)
                    else s.vm.edit(p.id) { it.copy(earphoneId = id) }
                    registering = false
                }
                tuning?.curve?.let { active ->
                    HorizontalDivider()
                    Caption(active.name + " · " + active.modeLabel() + " · " + active.target, highlight = true)
                    var choosing by remember(tuning.curveId) { mutableStateOf(false) }
                    Pill(str(R.string.noise_mode), Modifier.fillMaxWidth()) { choosing = true }
                    if (choosing) HarmanPicker(s, tuning, { choosing = false }, { choosing = false })
                }
            }
            Glass {
                var add by remember { mutableStateOf(false) }
                Title(str(R.string.profiles), Glyph.LAYERS)
                val copyTitle = str(if (tuning == null) R.string.new_profile else R.string.save_with_model)
                Pill(copyTitle, Modifier.fillMaxWidth(), Glyph.PLUS) { add = true }
                if (add) NameDialog(copyTitle, "", { add = false }) {
                    val source = if (tuning == null) p else p.copy(earphoneId = tuning.curveId)
                    s.vm.create(it, source, null)
                }
                s.profiles.forEach { entry -> key(entry.id) { ProfileRow(s, entry) } }
            }
        }
    }, {
        Glass {
            Title(str(R.string.connected), Glyph.DEVICES)
            if (s.routes.connected.isEmpty()) Caption(str(R.string.no_route))
            if (s.routes.canSelectOutput) {
                Caption(str(R.string.output_choose_hint))
                if (s.routes.evidence == com.adk.audio.platform.Evidence.SELECTED)
                    TextButton(shape = MaterialTheme.shapes.medium, onClick = { s.vm.runtime.audio.chooseOutput(null) }) { Text(str(R.string.resume_auto)) }
            }
            s.routes.rows.forEach { device ->
                key(device.id) { DeviceRow(s, device) }
                HorizontalDivider()
            }
            Pill(str(R.string.refresh), click = s.vm.runtime.audio::refresh)
        }
        CodecCard(s)
        BackupCard(s)
    })
}
