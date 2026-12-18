package dev.chr0nzz.traefikmanager.data.repo

import dev.chr0nzz.traefikmanager.data.api.ApiProvider
import dev.chr0nzz.traefikmanager.data.model.LogLine
import dev.chr0nzz.traefikmanager.data.model.LogParser
import dev.chr0nzz.traefikmanager.data.model.UiPrefs
import dev.chr0nzz.traefikmanager.data.model.UiPrefsRequest
import javax.inject.Inject
import javax.inject.Singleton

data class LineSteps(
    val steps: List<Int> = DEFAULT,
    val logLines: Int? = null,
    val pqLines: Int? = null,
) {
    fun logOrFirst(): Int = logLines?.takeIf { it in steps } ?: steps.first()

    fun pqOrLast(): Int = pqLines?.takeIf { it in steps } ?: steps.last()

    companion object {
        val DEFAULT = listOf(100, 200, 500, 1000)

        fun clean(steps: List<Int>): List<Int> =
            steps.takeIf { list -> list.size == DEFAULT.size && list.all { it in 1..50_000 } && list.toSet().size == list.size }
                ?.sorted() ?: DEFAULT
    }
}

data class LogsSnapshot(
    val lines: List<LogLine> = emptyList(),
    val error: String? = null,
)

@Singleton
class LogsRepository @Inject constructor(
    private val apiProvider: ApiProvider,
) {

    suspend fun lineSteps(): LineSteps {
        val response = runCatching { apiProvider.ready().api.uiPrefs() }.getOrNull() ?: return LineSteps()
        return LineSteps(
            steps = LineSteps.clean(response.logLineSteps),
            logLines = response.uiPrefs.logLines,
            pqLines = response.uiPrefs.pqLines,
        )
    }

    suspend fun saveLines(logLines: Int? = null, pqLines: Int? = null) {
        runCatching {
            apiProvider.ready().api.saveUiPrefs(UiPrefsRequest(UiPrefs(logLines = logLines, pqLines = pqLines)))
        }
    }

    suspend fun load(lines: Int): LogsSnapshot {
        val response = apiProvider.api().logs(lines)
        val raw = response.lines.orEmpty()
        return LogsSnapshot(
            lines = raw.mapIndexed { index, line -> LogLine(index, line, LogParser.parse(line)) },
            error = response.error?.takeIf { it.isNotBlank() },
        )
    }
}
