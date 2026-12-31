package com.adk.audio

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.core.content.ContextCompat
import com.adk.audio.data.*
import com.adk.audio.platform.AudioController
import com.adk.audio.platform.ManualChoice
import com.adk.audio.platform.RouteProfiles
import com.adk.audio.platform.earphoneKey
import com.adk.audio.platform.EqualizerService
import java.util.Locale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

fun Configuration.preferredLocale(language: Language): Locale =
    language.resolve(List(locales.size()) { locales[it] })

fun Context.localized(language: Language): Context = localized(resources.configuration.preferredLocale(language))

fun Context.localized(locale: Locale): Context = createConfigurationContext(
    Configuration(resources.configuration).apply { setLocale(locale) }
)

enum class ServiceState { STOPPED, STARTING, RUNNING, BLOCKED }

class AudioApp : Application() {
    private val appRuntime = lazy { AudioRuntime(this) }
    val runtime by appRuntime

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (appRuntime.isInitialized()) runtime.systemLanguages.value = newConfig.locales.toLanguageTags()
    }
}

// An Activity and the foreground service share exactly one set of AudioEffect handles.
class AudioRuntime(private val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val repository = AudioRepository(app)
    val systemLanguages = MutableStateFlow(app.resources.configuration.locales.toLanguageTags())
    val audio = AudioController(app)
    val errors = MutableSharedFlow<Int>(extraBufferCapacity = 8)
    val service = MutableStateFlow(ServiceState.STOPPED)
    private val visible = MutableStateFlow(false)
    private val manual = MutableStateFlow<ManualChoice?>(null)
    private val storageFailed = MutableStateFlow(false)
    val failed = storageFailed.asStateFlow()
    private val temporary = MutableStateFlow<Pair<String, EarphoneTuning>?>(null)
    val settings = combine(repository.settings, temporary) { saved, once ->
        if (once == null) saved else saved.copy(earphones = saved.earphones + once)
    }.catch { storageFailed.value = true; emit(Settings()) }
        .stateIn(scope, SharingStarted.Eagerly, null)
    val profiles = repository.all.catch { storageFailed.value = true; emit(listOf(baseProfile)) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())
    private val choices = combine(settings.filterNotNull(), profiles.filter { it.isNotEmpty() }, manual) {
        prefs, list, override -> RouteProfiles(list, prefs, override)
    }.stateIn(scope, SharingStarted.Eagerly, null)
    val selected = combine(choices.filterNotNull(), audio.routes) { inputs, routes ->
        inputs.select(routes)
    }.stateIn(scope, SharingStarted.Eagerly, baseProfile)
    internal val registrations = com.adk.audio.platform.DeviceRegistrations(app)
    internal val updates = com.adk.audio.platform.AppUpdates(app, scope)
    internal val widgetPresets = repository.eqPresets.stateIn(scope, SharingStarted.Eagerly, emptyList())
    internal val widgetEq = MutableStateFlow<EqHistory?>(null)
    internal val widgetVisuals = com.adk.audio.platform.WidgetVisuals(app, this)

    init {
        scope.launch {
            widgetEq.drop(1).collect {
                settings.value?.let { prefs -> com.adk.audio.platform.AudioWidget.refresh(app, prefs, selected.value) }
            }
        }
        scope.launch {
            combine(audio.routes, profiles.filter { it.isNotEmpty() }, settings.filterNotNull()) { routes, profiles, prefs ->
                Triple(routes, profiles, prefs.language)
            }.distinctUntilChanged().collect { (routes, profiles, language) ->
                registrations.language = language
                registrations.observe(routes, profiles)
            }
        }
        scope.launch {
            combine(settings.filterNotNull(), selected, systemLanguages, audio.routes, widgetPresets) { s, p, locales, routes, presets ->
                listOf(s, p, locales, routes, presets)
            }.distinctUntilChanged().collect {
                val prefs = settings.value ?: return@collect
                runCatching { com.adk.audio.platform.AudioWidget.refresh(app, prefs, selected.value) }
            }
        }
        scope.launch {
            audio.routes.map { it.earphoneKey }.distinctUntilChanged().collect { key ->
                temporary.update { it?.takeIf { entry -> entry.first == key } }
            }
        }
        scope.launch {
            audio.routes.map { it.selectionIdentity }.distinctUntilChanged()
                .drop(1).collect { route -> manual.update { it?.takeIf { choice -> choice.route == route } } }
        }
        scope.launch {
            combine(settings.filterNotNull(), visible, service) { s, screen, state ->
                Triple(s.keepRunning, screen, state)
            }.distinctUntilChanged().collect { (keep, screen, state) ->
                if (keep && screen && state == ServiceState.STOPPED) startService()
                if (!keep && (state == ServiceState.RUNNING || state == ServiceState.STARTING)) {
                    app.stopService(Intent(app, EqualizerService::class.java))
                    service.value = ServiceState.STOPPED
                }
                if (!keep && state == ServiceState.BLOCKED) service.value = ServiceState.STOPPED
                val watching = screen || (keep && state == ServiceState.RUNNING)
                if (!watching) clearTemporaryTuning()
                audio.monitor(watching)
            }
        }
        scope.launch {
            combine(choices.filterNotNull(), failed) { inputs, error ->
                (inputs.prefs.enabled && !error) to inputs
            }.distinctUntilChanged().collect { (on, inputs) -> audio.configure(on, inputs) }
        }
    }

    fun foreground(value: Boolean) {
        visible.value = value
        if (value) {
            widgetVisuals.syncWidgets()
            registrations.refreshNotifications()
            audio.monitor(true)
            audio.resync()
        } else audio.cancelPendingMix()
    }
    fun startService() {
        if (service.value == ServiceState.RUNNING || service.value == ServiceState.STARTING) return
        service.value = ServiceState.STARTING
        try {
            ContextCompat.startForegroundService(app, Intent(app, EqualizerService::class.java))
        } catch (_: RuntimeException) {
            service.value = ServiceState.BLOCKED
        }
    }
    fun write(block: suspend AudioRepository.() -> Unit) {
        scope.launch {
            try { repository.block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { errors.emit(R.string.save_error) }
        }
    }
    fun updateTuning(key: String, update: (EarphoneTuning?) -> EarphoneTuning?) =
        write { storeTuning(key, update) }

    internal suspend fun storeTuning(key: String, update: (EarphoneTuning?) -> EarphoneTuning?) {
        if (audio.routes.value.earphoneKey != key) return
        if (key.startsWith("temp:")) {
            temporary.value = update(temporary.value?.takeIf { it.first == key }?.second)?.let { key to it }
        } else repository.change { saved ->
            if (audio.routes.value.earphoneKey != key) return@change saved
            val next = update(saved.earphones[key])
            saved.copy(earphones = if (next == null) saved.earphones - key else saved.earphones + (key to next))
        }
    }
    fun clearTemporaryTuning() { temporary.value = null }

    fun choose(id: String?) {
        manual.value = id?.let { ManualChoice(it, audio.routes.value.selectionIdentity) }
        if (id != null) write { change { it.copy(selectedId = id) } }
    }
    fun change(block: (Settings) -> Settings) = write { change(block) }
}
