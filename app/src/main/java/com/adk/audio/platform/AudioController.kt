package com.adk.audio.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioTrack
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.adk.audio.data.EarphoneTuning
import com.adk.audio.data.Settings
import com.adk.audio.data.selectProfile
import com.adk.audio.data.Profile
import com.adk.audio.data.baseProfile
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class ManualChoice(val profile: String, val route: String)

internal data class RouteProfiles(val profiles: List<Profile>, val prefs: Settings, val manual: ManualChoice?) {
    fun select(routes: Routes) = selectProfile(profiles, prefs, routes.key,
        manual?.takeIf { it.route == routes.selectionIdentity }?.profile)

    fun effective(routes: Routes) = routes.tunedProfile(select(routes), prefs.earphones)
}

class AudioController(private val context: Context) {
    private val handler = Handler(HandlerThread("ADK control").apply { start() }.looper)
    private val routesFlow = MutableStateFlow(Routes())
    val routes = routesFlow.asStateFlow()
    private val eqFlow = MutableStateFlow(EqualizerState())
    val state = eqFlow.asStateFlow()
    private val supportFlow = MutableStateFlow<Capabilities?>(null)
    val support = supportFlow.asStateFlow()
    private val devices = AudioRoutes(context, handler, ::queuePlaybackCheck) {
        val changed = routesFlow.value.routed != it.routed || routesFlow.value.key != it.key
        routesFlow.value = it
        if (changed) {
            // Change the output correction on the control looper, even if the
            // profile ID stays the same or the activity is in the background.
            val next = effectiveProfile(it)
            if (next != profile) configureProfile(enabled, next) else cancelPreview()
            queuePlaybackCheck()
        }
        if (trial.mode.selected && !trial.valid(it.single, SystemClock.elapsedRealtime())) {
            clearMix()
            applyEffects()
        }
    }
    private val sessions = SessionBook()
    val samsungPanel = useSamsungSoundPanel(Build.MODEL)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var generation = 0L
    private var reading = false
    private var pendingCheck = false
    private var followUp = false
    private var retry = false
    private val readPlayback = Runnable {
        pendingCheck = false
        readSessions()
    }
    private fun readSessions() {
        if (active && enabled && sessions.local == null && !reading) {
            val request = generation
            reading = true
            io.launch {
                val ids = runCatching { SessionSource.read(context) }.getOrNull()
                handler.post {
                    reading = false
                    if (!active || !enabled || sessions.local != null) return@post
                    if (request != generation) {
                        queuePlaybackCheck()
                        return@post
                    }
                    // A player may already be starting when the UI returns, even if no
                    // OPEN event was received. Retry an incomplete or empty report once.
                    val available = SessionSource.available(context)
                    if (!retry && available && (ids.isNullOrEmpty() || sessions.awaiting(ids))) {
                        retry = true
                        scheduleCheck(if (followUp) 0L else 130L)
                    } else {
                        updatePlayback(if (available) ids else null)
                        if (followUp && available) scheduleCheck(0L)
                    }
                    followUp = false
                }
            }
        }
    }

    private fun updatePlayback(rows: Map<Int, Int>?) {
        val previous = sessions.targets
        val count = sessions.count
        sessions.playback(rows)
        val changed = previous != sessions.targets || count != sessions.count
        if (changed || chains.anyChannelChange()) reconcileSessions()
    }

    // A successor needs an insert immediately. Do not read all the channels
    // of a previously verified session before attempting the new one.
    private fun reconcileSessions() {
        val reuse = !previewActive && !trial.mode.selected
        reconcileEffects(true, if (reuse) EffectChanges(eq = false, room = false) else null)
    }

    // A burst of callbacks must not postpone the first snapshot indefinitely.
    private fun scheduleCheck(delay: Long) {
        if (pendingCheck) return
        pendingCheck = true
        handler.postDelayed(readPlayback, delay)
    }

    private fun queuePlaybackCheck() {
        // Start a permitted background read before probing the previous insert.
        queueSnapshot()
        queueTopologyCheck()
    }

    private fun queueSnapshot() {
        if (!active || !enabled || sessions.local != null || !SessionSource.available(context)) {
            generation++
            handler.removeCallbacks(readPlayback)
            pendingCheck = false
            followUp = false
            retry = false
            updatePlayback(null)
            return
        }
        if (reading) {
            followUp = true
            return
        }
        if (retry && pendingCheck) {
            handler.removeCallbacks(readPlayback)
            pendingCheck = false
        }
        retry = false
        // Wake up on the first callback. Coalesce bursts while a read is in flight.
        scheduleCheck(0L)
    }

    fun resync() {
        handler.post {
            if (active) devices.transition()
            queuePlaybackCheck()
        }
    }
    private inner class Chain {
        val filter = AppEffects { uid ->
            runCatching { context.packageManager.getPackagesForUid(uid)?.toList().orEmpty() }.getOrDefault(emptyList())
        }
        var scopedStage: StereoStage? = null
        val effects = SystemEffects(::applyEffects)
        val hall = HallEffect(::applyEffects)
        var last: EqualizerState? = null
        var confirmed = false
        private var attempts = 0
        private var queued = false
        private val recover = Runnable {
            queued = false
            val failed = last
            if (active && enabled && !trial.mode.selected && failed != null && failed.needsRecovery()) {
                attempts++
                // Retry in place. An isolated post-EQ/reverb failure must not bypass healthy EQ.
                applyEffects()
            }
        }

        fun onResult(result: EqualizerState, mix: Boolean) {
            last = result
            confirmed = result.phase == EffectPhase.CONFIRMED
            if (!mix && result.needsRecovery()) {
                if (attempts < 2 && !queued) {
                    queued = true
                    val eqFailed = result.phase == EffectPhase.MISMATCH || result.phase == EffectPhase.FAILED || result.preampError != null
                    handler.postDelayed(recover, if (eqFailed) {
                        if (attempts == 0) 24L else 96L
                    } else if (attempts == 0) 420L else 1150L)
                }
            } else {
                handler.removeCallbacks(recover)
                queued = false
                if (confirmed) attempts = 0
            }
        }

        fun release() {
            handler.removeCallbacks(recover)
            hall.release()
            effects.release()
        }
    }
    private val chains = SessionEngines({ Chain() }, Chain::release)
    // Some players reuse a session between stereo and Atmos. A native layout can
    // settle after the public playback callback, so check a bounded burst only.
    // Probe the count immediately, then again while the mixer settles. A full
    // readback of the outgoing 12-channel insert can block an incoming OPEN.
    private val topologyDelays = longArrayOf(0L, 8L, 16L, 40L, 80L, 160L, 320L)
    private var topologyQueued = false
    private var topologyStep = 0
    private val topologyCheck = object : Runnable {
        override fun run() {
            if (!active || !enabled) {
                topologyQueued = false
                return
            }
            if (chains.anyChannelChange()) reconcileSessions()
            else if (topologyStep == 0) {
                // A decoder can reset gain even when its channel count stays fixed.
                chains.forEach { it.effects.protectInput() }
            } else if (topologyStep == 2) {
                var reset = false
                chains.forEach { chain ->
                    if (chain.last?.let(chain.effects::resetDetected) != false) reset = true
                }
                if (reset) applyEffects()
            } else if (topologyStep == topologyDelays.lastIndex) applyEffects()
            topologyStep++
            if (topologyStep < topologyDelays.size) handler.postDelayed(this, topologyDelays[topologyStep])
            else topologyQueued = false
        }
    }

    private fun queueTopologyCheck() {
        if (!active || !enabled) {
            handler.removeCallbacks(topologyCheck)
            topologyQueued = false
            return
        }
        if (topologyQueued) {
            // A second format change needs its own settling window. Do not postpone
            // the first check in an unprocessed burst of callbacks.
            if (topologyStep > 0) {
                topologyStep = 0
                handler.removeCallbacks(topologyCheck)
                handler.post(topologyCheck)
            }
            return
        }
        topologyQueued = true
        topologyStep = 0
        handler.post(topologyCheck)
    }

    private fun SessionEngines<Chain>.anyChannelChange(): Boolean {
        var changed = false
        forEach { chain ->
            val before = chain.last?.verifiedChannels ?: 0
            if (chain.effects.channelCountChanged(before)) changed = true
        }
        return changed
    }

    private var active = false
    private var enabled = false
    private val trial = MixTrial()
    private val mixFlow = MutableStateFlow(MixMode.OFF)
    val mixMode = mixFlow.asStateFlow()
    private val expiry = Runnable {
        if (trial.mode == MixMode.TESTING) {
            clearMix()
            applyEffects()
        }
    }

    private fun clearMix(failed: Boolean = false) {
        handler.removeCallbacks(expiry)
        trial.stop(failed)
        mixFlow.value = trial.mode
    }

    fun requestMix(on: Boolean) {
        handler.post {
            if (!on) {
                clearMix()
                applyEffects()
                return@post
            }
            if (trial.mode.selected) return@post
            val output = routesFlow.value.single
            if (samsungPanel || !active || !enabled || output == null || sessions.local != null) {
                clearMix(failed = true)
                return@post
            }
            trial.start(output, SystemClock.elapsedRealtime())
            handler.postDelayed(expiry, MixTrial.TIMEOUT_MS)
            applyEffects()
        }
    }

    fun confirmMix() {
        handler.post {
            if (trial.mode != MixMode.TESTING) return@post
            handler.removeCallbacks(expiry)
            trial.accept(routesFlow.value.single, SystemClock.elapsedRealtime())
            applyEffects()
        }
    }

    fun cancelPendingMix() {
        handler.post {
            if (trial.mode == MixMode.TESTING) {
                clearMix()
                applyEffects()
            }
        }
    }

    private var routeProfiles: RouteProfiles? = null
    private var manualProfile = baseProfile
    private var tunings: Map<String, EarphoneTuning> = emptyMap()
    private fun effectiveProfile(route: Routes) =
        routeProfiles?.effective(route) ?: route.tunedProfile(manualProfile, tunings)

    private var profile = baseProfile
    private var stage: StereoStage? = null
    private var previewActive = false
    private val restorePreview = Runnable { cancelPreview() }

    private fun cancelPreview() {
        if (!previewActive) return
        handler.removeCallbacks(restorePreview)
        previewActive = false
        if (active && enabled) applyEffects()
    }

    fun previewBand(profileId: String, session: Session, route: String, frequency: Int, mb: Int) {
        handler.post {
            if (!active || !enabled || profile.id != profileId || session.id <= 0 ||
                routesFlow.value.selectionIdentity != route || state.value.session != session || state.value.phase != EffectPhase.CONFIRMED) return@post
            val changed = runCatching {
                var applied = false
                chains.forEach { chain ->
                    if (chain.confirmed && chain.effects.preview(profile, frequency, mb)) applied = true
                }
                applied
            }
            if (changed.isFailure) applyEffects()
            else if (changed.getOrDefault(false)) {
                // An interrupted gesture or a rejected database write must not leave a temporary gain behind.
                handler.removeCallbacks(restorePreview)
                previewActive = true
                handler.postDelayed(restorePreview, 1500L)
            }
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!active) return
            val opened = when (intent.action) {
                AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> true
                AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> false
                else -> return
            }
            val owner = runCatching { intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) }.getOrNull() ?: return
            val id = runCatching { intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1) }.getOrDefault(-1)
            if (id <= 0 || owner == context.packageName) return
            if (Build.VERSION.SDK_INT >= 34 && sentFromPackage?.let { it != owner && it != "android" } == true) return
            sessions.receive(id, owner, opened)
            if (reading) generation++ // a snapshot started before OPEN/CLOSE cannot overrule it
            queuePlaybackCheck()
            reconcileSessions()
            devices.refresh()
        }
    }

    private fun applyEffects(write: Boolean = true) = reconcileEffects(write, null)

    private fun reconcileEffects(write: Boolean, changes: EffectChanges?) {
        if (!active) return
        if (trial.mode.selected && (!enabled || sessions.local != null ||
            !trial.valid(routesFlow.value.single, SystemClock.elapsedRealtime()))) clearMix()
        val mix = trial.mode.selected
        val targets = when {
            !enabled -> emptyList()
            mix -> listOf(Session.OutputMix)
            else -> sessions.targets
        }
        val results = chains.reconcile(targets) { index, chain ->
            val target = targets[index]
            val scoped = chain.filter.filter(profile, target, routeProfiles?.prefs)
            val spatialExcluded = profile.spatial && !scoped.spatial
            val hallExcluded = profile.hallEnabled && !scoped.hallEnabled
            val next = when {
                !scoped.spatial -> null
                !hallExcluded -> stage
                else -> StereoStage.from(scoped)
            }
            if (next != chain.scopedStage) chain.scopedStage = next
            val scopedStage = chain.scopedStage
            val last = chain.last?.takeIf { changes != null && !mix && it.session == target }
            val reuseEq = last != null && changes?.eq == false &&
                last.phase == EffectPhase.CONFIRMED && last.preampError == null && last.spatialError == null &&
                !chain.effects.channelCountChanged(last.verifiedChannels)
            val eq = if (reuseEq) checkNotNull(last) else
                chain.effects.reconcile(true, sessions, support.value, scoped, write, mix, target, scopedStage)
            val room = if (last != null && changes?.room == false && last.spatialVerified == eq.spatialVerified &&
                (last.hall.status == HallStatus.CONFIRMED || last.hall.status == HallStatus.OFF)) last.hall
            else chain.hall.reconcile(!mix, target, support.value, scoped, write, scopedStage?.takeIf { eq.spatialVerified })
            eq.copy(hall = room, sessions = sessions.count,
                spatialExcluded = spatialExcluded, hallExcluded = hallExcluded).also { chain.onResult(it, mix) }
        }
        val primary = results.firstOrNull() ?: EqualizerState(
            phase = if (enabled) EffectPhase.WAITING else EffectPhase.OFF,
            sessions = sessions.count,
            hall = HallState(if (enabled && profile.hallEnabled && profile.wet > 0)
                HallStatus.WAITING else HallStatus.OFF)
        )
        if (mix && primary.phase != EffectPhase.CONFIRMED) {
            chains.clear()
            clearMix(failed = true)
            applyEffects()
            return
        }
        eqFlow.value = primary.copy(
            ambiguous = enabled && !mix && sessions.ambiguous,
            verifiedSessions = results.count { it.phase == EffectPhase.CONFIRMED },
            partial = results.drop(1).any {
                it.phase != EffectPhase.CONFIRMED || it.preampError != null ||
                    (!it.spatialExcluded && !primary.spatialExcluded && it.spatialVerified != primary.spatialVerified) ||
                    (!it.hallExcluded && !primary.hallExcluded && it.hall.status != primary.hall.status)
            }
        )
        mixFlow.value = trial.mode
    }

    fun monitor(wanted: Boolean) {
        handler.post {
            if (wanted == active) return@post
            active = wanted
            if (wanted) {
                supportFlow.value = queryCapabilities()
                val filter = IntentFilter().apply {
                    addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
                    addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
                }
                ContextCompat.registerReceiver(context, receiver, filter, null, handler, ContextCompat.RECEIVER_EXPORTED)
                devices.start()
                queuePlaybackCheck()
                applyEffects()
            } else {
                runCatching { context.unregisterReceiver(receiver) }
                clearMix()
                generation++
                pendingCheck = false
                followUp = false
                handler.removeCallbacks(readPlayback)
                handler.removeCallbacks(topologyCheck)
                topologyQueued = false
                handler.removeCallbacks(restorePreview)
                previewActive = false
                sessions.clear()
                chains.clear()
                devices.stop()
                eqFlow.value = EqualizerState()
            }
        }
    }

    // A topology change can arrive before the main thread processes the new route.
    // Resolve both the profile and its device correction on the audio looper together.
    internal fun configure(on: Boolean, choices: RouteProfiles) {
        handler.post {
            val before = routeProfiles?.prefs
            val changed = before?.hallApps != choices.prefs.hallApps || before?.spatialApps != choices.prefs.spatialApps
            routeProfiles = choices
            configureProfile(on, choices.effective(routesFlow.value), changed)
        }
    }

    fun configure(on: Boolean, selection: Profile, curves: Map<String, EarphoneTuning> = emptyMap()) {
        handler.post {
            val scoped = routeProfiles?.prefs?.let { it.hallApps != null || it.spatialApps != null } == true
            routeProfiles = null
            manualProfile = selection
            tunings = curves
            configureProfile(on, effectiveProfile(routesFlow.value), scoped)
        }
    }

    private fun configureProfile(on: Boolean, selection: Profile, force: Boolean = false) {
        if (!force && enabled == on && profile == selection) return
        val powerChanged = enabled != on
        enabled = on
        if (powerChanged) queuePlaybackCheck()
        val nextStage = StereoStage.from(selection)
        val changes = if (!force && on && !powerChanged && !previewActive && !trial.mode.selected &&
            profile.id == selection.id) EffectChanges.between(profile, selection, stage, nextStage) else null
        handler.removeCallbacks(restorePreview)
        previewActive = false
        profile = selection
        if (stage != nextStage) stage = nextStage
        if (changes == null || changes.eq || changes.room) reconcileEffects(true, changes)
    }

    fun panel(id: Int, owner: String) {
        handler.post {
            if (active && id > 0) {
                sessions.receive(id, owner, true)
                if (reading) generation++
                queuePlaybackCheck()
                reconcileSessions()
            }
        }
    }

    fun player(track: AudioTrack?) {
        handler.post {
            if (!active) return@post
            val id = runCatching { track?.audioSessionId }.getOrNull()
            sessions.local = id?.takeIf { it > 0 }?.let { Session(it, context.packageName, true) }
            devices.watch(track)
            queuePlaybackCheck()
            applyEffects()
        }
    }

    fun refresh() {
        handler.post {
            if (active) {
                devices.transition()
                supportFlow.value = queryCapabilities()
                queuePlaybackCheck()
                applyEffects()
            }
        }
    }

    fun chooseOutput(output: Output?) {
        handler.post { if (active) devices.choose(output) }
    }
}
