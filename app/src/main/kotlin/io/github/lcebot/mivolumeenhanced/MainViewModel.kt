package io.github.lcebot.mivolumeenhanced

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The screen's state, kept across rotation. */
class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)

    private val _options = MutableStateFlow(prefs.options)
    val options: StateFlow<Options> = _options.asStateFlow()

    private val _iconHidden = MutableStateFlow(prefs.launcherIconHidden)
    val iconHidden: StateFlow<Boolean> = _iconHidden.asStateFlow()

    private val _scopeAnswers = Channel<Boolean>(Channel.BUFFERED)

    /** Whether each request to enable the module for more packages was granted, as it is answered. */
    val scopeAnswers: Flow<Boolean> = _scopeAnswers.receiveAsFlow()

    val module: StateFlow<ModuleState> = combine(ScopeStatus.answers, Framework.state) { answers, framework -> ModuleState.of(answers, framework) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ModuleState.of(ScopeStatus.answers.value, Framework.state.value))

    init {
        // Each of the two knows only half of a scope's state, so news from one is a reason to ask the other.
        viewModelScope.launch { Framework.reloaded.collect { ScopeStatus.probe(getApplication<Application>()) } }
        viewModelScope.launch { ScopeStatus.started.collect { Framework.refresh() } }
    }

    fun update(options: Options) {
        _options.value = options
        prefs.save(options)
    }

    fun hideIcon(hidden: Boolean) {
        prefs.launcherIconHidden = hidden
        _iconHidden.value = prefs.launcherIconHidden
    }

    /** Asks for the module's state again, as it changes while the user is in LSPosed. */
    fun refresh() {
        ScopeStatus.probe(getApplication<Application>())
        Framework.refresh()
    }

    /** Asks LSPosed to enable the module for [packages]. */
    fun requestScope(packages: List<String>) = Framework.requestScope(packages) { added ->
        viewModelScope.launch { _scopeAnswers.send(added) }
    }
}
