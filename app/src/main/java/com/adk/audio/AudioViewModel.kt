package com.adk.audio

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.adk.audio.data.*
import com.adk.audio.platform.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class AudioViewModel(application: Application) : AndroidViewModel(application) {
    val runtime = (application as AudioApp).runtime
    fun visible(on: Boolean) = runtime.foreground(on)
    fun change(block: (Settings) -> Settings) = runtime.change(block)
    fun automatic(on: Boolean) {
        val id = runtime.selected.value.id
        runtime.choose(null)
        change { it.copy(automatic = on, selectedId = id) }
    }
    fun edit(id: String = runtime.selected.value.id, block: (Profile) -> Profile) =
        runtime.write { profiles.modify(id, block) }
    fun tune(key: String, choice: EarphoneTuning?) = runtime.updateTuning(key) { choice }

    fun adjustTuning(key: String, curveId: String, frequency: Int, mb: Int) {
        runtime.updateTuning(key) { current ->
            if (current?.curveId == curveId) current.adjust(frequency, mb) else current
        }
    }

    private val editor = MutableStateFlow<EqHistory?>(null)
    internal val history = editor.asStateFlow()
    private val restoring = MutableStateFlow(false)
    internal val editingLocked = restoring.asStateFlow()

    private val frames = combine(runtime.audio.routes, runtime.selected, runtime.settings.filterNotNull(),
        runtime.profiles) { r, p, prefs, profiles ->
        // Ignore the empty startup profile and emissions still awaiting route selection.
        if (p !in profiles) return@combine null
        val output = r.earphoneKey
        EqScope(r.selectionIdentity, p.id, output) to EqFrame(p, output?.let { prefs.earphones[it] })
    }.filterNotNull().distinctUntilChanged()

    init {
        viewModelScope.launch { editor.collect { runtime.widgetEq.value = it } }
        viewModelScope.launch {
            combine(frames, restoring) { frame, busy -> frame.takeUnless { busy } }
                .filterNotNull().collect { (key, frame) ->
                    editor.update { it?.observe(key, frame) ?: EqHistory(key, frame) }
                }
        }
    }

    private fun current(key: EqScope): Boolean {
        val route = runtime.audio.routes.value
        return route.selectionIdentity == key.route && route.earphoneKey == key.output &&
            runtime.selected.value.id == key.profileId
    }

    internal fun savePreset(item: EqPreset, previous: String? = null, bind: EqScope? = null) = runtime.write {
        profiles.saveEq(item, previous)
        editor.update { doc ->
            when {
                doc == null -> null
                bind == doc.scope && current(bind) -> doc.copy(saved = item)
                previous != null && doc.saved?.name == previous -> doc.copy(saved = item)
                else -> doc
            }
        }
        runtime.errors.emit(R.string.eq_saved)
    }

    fun deletePreset(name: String) = runtime.write {
        profiles.deleteEq(name)
        editor.update { if (it?.saved?.name == name) it.copy(saved = null) else it }
    }

    internal fun step(key: EqScope, redo: Boolean) {
        val before = editor.value?.takeIf { it.scope == key } ?: return
        restore(before, before.move(redo) ?: return)
    }

    internal fun loadPreset(item: EqPreset, key: EqScope) {
        if (item.curveId != null && key.output == null) return
        val before = editor.value?.takeIf { it.scope == key } ?: return
        restore(before, EqHistory(key, before.current.load(item), item))
    }

    internal fun applyTone(levels: Levels, key: EqScope) {
        val before = editor.value?.takeIf { it.scope == key } ?: return
        restore(before, before.observe(key, before.current.copy(levels = levels, tuning = null)))
    }

    // Ignore intermediate echoes while Room and DataStore publish a cross-mode edit.
    private fun restore(before: EqHistory, after: EqHistory) {
        val key = before.scope
        if (!current(key) || restoring.value || before == after) return
        restoring.value = true
        runtime.write {
            try {
                val next = after.current
                if (before.current.copy(tuning = null) != next.copy(tuning = null))
                    profiles.modify(key.profileId) { if (current(key)) next.apply(it) else it }
                if (current(key) && key.output != null && before.current.tuning != next.tuning)
                    runtime.storeTuning(key.output) { next.tuning }
                val result = withTimeoutOrNull(2500L) {
                    frames.first { (scope, frame) -> scope != key || frame == next }
                }
                if (result == null) runtime.errors.tryEmit(R.string.save_error)
                else if (result.first == key && current(key)) editor.value = after
            } finally {
                restoring.value = false
            }
        }
    }

    fun create(name: String, from: Profile, device: Output?) {
        val p = from.copy(id = UUID.randomUUID().toString(), name = name.trim().take(48),
            deviceKey = device?.key, deviceName = device?.name.orEmpty(), deviceType = device?.type ?: 0,
            automatic = device?.key != null, favorite = false)
        runtime.write {
            profiles.add(listOf(p))
            if (device == null || device.id == runtime.audio.routes.value.single?.id) runtime.choose(p.id)
            runtime.errors.emit(R.string.profile_saved)
        }
    }
    fun bindCurrent(id: String, output: Output) = runtime.write {
        val key = output.key ?: return@write
        val route = runtime.audio.routes.value
        if (id == BASE || route.single != output || route.key != key) return@write
        profiles.modify(id) { p ->
            p.copy(deviceKey = key, deviceType = output.type, deviceName = output.name, automatic = true)
        }
        runtime.choose(null)
        runtime.errors.emit(R.string.profile_saved)
    }

    fun delete(p: Profile) {
        if (p.id == BASE) return
        runtime.write {
            profiles.delete(p.id)
            change { it.copy(selectedId = it.selectedId.takeUnless { id -> id == p.id } ?: BASE,
                defaultId = it.defaultId.takeUnless { id -> id == p.id } ?: BASE) }
        }
    }
    fun transfer(uri: Uri, export: Boolean) {
        val resolver = getApplication<Application>().contentResolver
        runtime.write {
            try {
                withContext(Dispatchers.IO) {
                    require(uri.scheme == "content")
                    if (export) {
                        val language = runtime.settings.value?.language ?: Language.SYSTEM
                        val baseName = getApplication<Application>().localized(language).getString(R.string.base)
                        val bytes = ProfileJson.encode(runtime.profiles.value, profiles.savedEq(), baseName).encodeToByteArray()
                        require(bytes.size <= ProfileJson.MAX_BYTES)
                        checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
                    } else {
                        val data = checkNotNull(resolver.openInputStream(uri)).use(ProfileJson::read)
                        profiles.restore(ProfileJson.archive(data))
                    }
                }
                runtime.errors.emit(R.string.file_ok)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { runtime.errors.emit(R.string.file_error) }
        }
    }
    fun reset() {
        editor.value = null
        runtime.choose(null)
        runtime.clearTemporaryTuning()
        runtime.write { reset() }
    }
}
