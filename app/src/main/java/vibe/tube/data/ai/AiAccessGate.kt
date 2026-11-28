package vibe.tube.data.ai

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import vibe.tube.data.settings.SettingsRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiAccessGate internal constructor(val enabled: Flow<Boolean>) {
    @Inject constructor(settings: SettingsRepository) : this(settings.settings.map { it.aiEnabled }.distinctUntilChanged())

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun <T> run(block: suspend () -> T): T = enabled.distinctUntilChanged().transformLatest { allowed ->
        if (!allowed) throw SummaryException(SummaryFailure.Disabled)
        emit(block())
    }.first()
}
