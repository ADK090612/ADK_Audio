package com.adk.audio.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource as str
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adk.audio.R
import com.adk.audio.data.*
import com.adk.audio.platform.GraphicBands
import com.adk.audio.platform.earphoneKey
import com.adk.audio.platform.gainFor

private enum class LibraryPage { CLOSED, SAVE, LIST, HARMAN, DETAILS, RENAME, UPDATE, DELETE, TARGET, COPY }

@Composable
internal fun EqLibrary(s: Screen, tuning: EarphoneTuning?) {
    val presets by s.vm.runtime.repository.eqPresets.collectAsStateWithLifecycle(initialValue = emptyList())
    val output = s.routes.earphoneKey
    // A dialog belongs to the output and profile on which it was opened.
    key(s.routes.selectionIdentity, output, s.profile.id, tuning?.curveId) {
        var page by remember { mutableStateOf(LibraryPage.CLOSED) }
        var selected by remember { mutableStateOf<EqPreset?>(null) }
        var target by remember { mutableStateOf<EarphoneCurve?>(null) }
        val close = { page = LibraryPage.CLOSED }
        val details = { page = LibraryPage.DETAILS }
        val list = { page = LibraryPage.LIST }
        val scope = EqScope(s.routes.selectionIdentity, s.profile.id, output)
        val history by s.vm.history.collectAsStateWithLifecycle()
        val busy by s.vm.editingLocked.collectAsStateWithLifecycle()
        val frame = EqFrame(s.profile, tuning)
        val editor = history?.takeIf { it.scope == scope && it.current == frame }
        val ready = editor != null && !busy
        val active = editor?.saved
        val dirty = remember(editor) { editor?.dirty == true }
        val unchanged = remember(frame, active, dirty, presets) {
            if (active != null) !dirty else presets.any { frame.capture(it.name) == it }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Pill(str(R.string.eq_mine), Modifier.weight(1f), Glyph.LAYERS, enabled = ready, click = list)
            listOf(false, true).forEach { redo ->
                val label = str(if (redo) R.string.redo else R.string.undo)
                val enabled = ready && (if (redo) editor?.future else editor?.past).orEmpty().isNotEmpty()
                IconButton(enabled = enabled, shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.semantics { contentDescription = label },
                    onClick = { s.vm.step(scope, redo) }) {
                    Mark(if (redo) Glyph.REDO else Glyph.UNDO)
                }
            }
        }
        if (active != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(active.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (dirty) Caption(str(R.string.eq_modified), highlight = true)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!unchanged) Pill(str(R.string.save), Modifier.weight(.85f), accent = dirty, enabled = ready) {
                if (active == null) page = LibraryPage.SAVE
                else s.vm.savePreset(frame.capture(active.name), active.name, scope)
            }
            Pill(str(R.string.save_as), Modifier.weight(1.15f), enabled = ready) { page = LibraryPage.SAVE }
        }
        val saved = selected
        val names = if (page == LibraryPage.CLOSED) emptyList() else remember(presets) { presets.map { it.name } }
        when (page) {
            LibraryPage.CLOSED -> Unit
            LibraryPage.HARMAN -> HarmanPicker(s, tuning, list, close)
            LibraryPage.LIST -> AdkDialog(str(R.string.eq_mine), close, str(R.string.save_as),
                accept = { page = LibraryPage.SAVE }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(str(R.string.harman_auto), Modifier.weight(1f), Glyph.EQ, accent = tuning != null) {
                        page = LibraryPage.HARMAN
                    }
                    if (tuning != null && output != null) TextButton(shape = MaterialTheme.shapes.medium, onClick = {
                        s.vm.tune(output, null)
                        close()
                    }) { Text(str(R.string.manual_gain)) }
                }
                if (tuning != null && output != null) {
                    tuning.curve?.let { curve ->
                        Caption(listOfNotNull(curve.name, curve.modeLabel(), curve.target,
                            str(R.string.adjusted).takeIf { tuning.edits.byFrequency.isNotEmpty() })
                            .joinToString(" · "), highlight = true)
                    }
                    if (tuning.edits.byFrequency.isNotEmpty()) {
                        Pill(str(R.string.restore_curve)) {
                            s.vm.tune(output, EarphoneTuning(tuning.curveId))
                            close()
                        }
                    }
                    Caption(str(R.string.tuning_only))
                }
                Title(str(R.string.eq_factory))
                ToneButtons(s) { levels ->
                    s.vm.applyTone(levels, scope)
                    close()
                }
                if (tuning != null) Caption(str(R.string.eq_load_manual))
                Title(str(R.string.eq_collection))
                if (presets.isEmpty()) Caption(str(R.string.eq_empty))
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 350.dp)) {
                    items(presets, key = { it.name }) { eq ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(interactionSource = null, indication = null) {
                            selected = eq
                            details()
                        }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(eq.name, style = MaterialTheme.typography.titleSmall)
                                Caption(eq.curve?.let { it.name + " · " + it.modeLabel() } ?: str(R.string.manual_gain))
                            }
                            Mark(Glyph.NEXT)
                        }
                        HorizontalDivider()
                    }
                }
            }
            LibraryPage.SAVE -> {
                val current = remember(s.profile, tuning) { EqPreset.capture("EQ", s.profile, tuning) }
                PresetName(str(R.string.save_as), "", names, current, false, close) { name, replace ->
                    s.vm.savePreset(current.copy(name = name), replace, scope)
                    close()
                }
            }
            LibraryPage.DETAILS -> if (saved != null) {
                val available = saved.curveId == null || output != null
                AdkDialog(saved.name, list, str(R.string.use), valid = available, accept = {
                    s.vm.loadPreset(saved, scope)
                    close()
                }) {
                    EqSummary(saved)
                    Caption(str(when {
                        !available -> R.string.earphone_missing
                        saved.curveId != null -> R.string.eq_load_auto
                        tuning != null -> R.string.eq_load_manual
                        else -> R.string.eq_load
                    }))
                    Pill(str(R.string.eq_adapt), Modifier.fillMaxWidth(), Glyph.PLUS, accent = true) {
                        page = LibraryPage.TARGET
                    }
                    Pill(str(R.string.eq_overwrite), Modifier.fillMaxWidth()) { page = LibraryPage.UPDATE }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill(str(R.string.rename), Modifier.weight(1f)) { page = LibraryPage.RENAME }
                        Pill(str(R.string.delete), Modifier.weight(1f), danger = true) { page = LibraryPage.DELETE }
                    }
                }
            }
            LibraryPage.RENAME -> if (saved != null) {
                PresetName(str(R.string.rename), saved.name, names - saved.name, saved, false, details, renaming = true) { name, _ ->
                    s.vm.savePreset(saved.copy(name = name), saved.name)
                    list()
                }
            }
            LibraryPage.UPDATE -> if (saved != null) {
                val current = remember(s.profile, tuning) { EqPreset.capture(saved.name, s.profile, tuning) }
                AdkDialog(str(R.string.eq_overwrite), details, str(R.string.save), accept = {
                    s.vm.savePreset(current, saved.name, scope)
                    close()
                }) {
                    Text(saved.name)
                    EqSummary(current)
                }
            }
            LibraryPage.DELETE -> if (saved != null) {
                AdkDialog(str(R.string.eq_delete), details, str(R.string.delete), accept = {
                    s.vm.deletePreset(saved.name)
                    list()
                }) { Text(saved.name) }
            }
            LibraryPage.TARGET -> if (saved != null) EarphonePicker(null, s.routes.single?.name.orEmpty(),
                str(if (saved.curveId == null) R.string.eq_adapt_manual else R.string.eq_adapt_tuned),
                true, false, details, copying = true) { id ->
                target = EarphoneCatalog.find(id)
                page = LibraryPage.COPY
            }
            LibraryPage.COPY -> if (saved != null) {
                val model = checkNotNull(target)
                val suffix = model.label.take(22) + " · " + model.modeLabel().take(16)
                val suggestion = EqPreset.uniqueName(saved.name.take(45 - suffix.length) + " · " + suffix, names)
                val (copy, limited) = remember(saved, model) { saved.adapt(saved.name, model) }
                PresetName(str(R.string.eq_adapt), suggestion, names, copy, limited,
                    { page = LibraryPage.TARGET }) { name, replace ->
                    s.vm.savePreset(copy.copy(name = name), replace)
                    list()
                }
            }
        }
    }
}

@Composable
private fun EqSummary(eq: EqPreset) {
    eq.curve?.let { Caption(it.name + " · " + it.modeLabel() + " · " + it.target, highlight = true) }
    val gain = if (eq.autoGain) baseProfile.copy(autoGain = true).gainFor(eq.levels) else eq.preampDb
    PairLine(str(R.string.preamp), str(R.string.db, gain) + if (eq.autoGain) " · " + str(R.string.auto) else "")
    MiniCurve(-15f, 15f) { GraphicBands.centers.map(eq.levels.byFrequency::getValue) }
}

@Composable
private fun PresetName(title: String, initial: String, names: List<String>, eq: EqPreset, limited: Boolean,
    dismiss: () -> Unit, renaming: Boolean = false, save: (String, String?) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    var resolving by remember { mutableStateOf(false) }
    val name = value.trim()
    val existing = names.firstOrNull { it.equals(name, ignoreCase = true) }
    val full = names.size >= MAX_PROFILES
    // Keep the existing spelling and primary key. The DAO also verifies that
    // the destination still exists before updating it in a transaction.
    if (resolving && existing != null && !renaming) {
        val copyName = EqPreset.uniqueName(name, names)
        val edit = { resolving = false }
        AdkDialog(str(R.string.eq_duplicate), edit, str(R.string.eq_replace),
            accept = { save(existing, existing) }, dismissLabel = str(R.string.eq_edit_name)) {
            Text(str(R.string.eq_replace_target, existing))
            EqSummary(eq)
            if (!full) {
                Pill(str(R.string.eq_save_numbered, copyName), Modifier.fillMaxWidth(), Glyph.PLUS,
                    accent = true) { save(copyName, null) }
            } else Caption(str(R.string.eq_full))
        }
        return
    }
    val blocked = if (existing != null) renaming else full
    AdkDialog(title, dismiss, str(R.string.save), valid = name.isNotEmpty() && !blocked,
        accept = { if (existing == null) save(name, null) else resolving = true }) {
        OutlinedTextField(value, { value = it.filterNot(Char::isISOControl).take(48) },
            Modifier.fillMaxWidth(), singleLine = true, isError = blocked,
            label = { Text(str(R.string.eq_name)) })
        if (existing != null) Caption(str(R.string.eq_duplicate))
        else if (full) Caption(str(R.string.eq_full))
        EqSummary(eq)
        if (limited) Caption(str(R.string.eq_clipped))
    }
}
