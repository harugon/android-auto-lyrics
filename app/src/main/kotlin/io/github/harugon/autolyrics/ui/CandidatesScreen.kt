package io.github.harugon.autolyrics.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.harugon.autolyrics.R
import io.github.harugon.autolyrics.core.lyrics.ApiResult
import io.github.harugon.autolyrics.core.lyrics.LyricsStatus
import io.github.harugon.autolyrics.core.lyrics.ScoredCandidate
import io.github.harugon.autolyrics.core.model.LyricsRecord
import io.github.harugon.autolyrics.core.model.Track
import java.util.Locale

@Composable
fun CandidatesScreen(
    track: Track,
    status: LyricsStatus,
    search: suspend (title: String, artist: String?) -> ApiResult<List<ScoredCandidate>>,
    onSelect: (LyricsRecord) -> Unit,
    onAutomatic: () -> Unit,
    onBack: () -> Unit,
) {
    var title by rememberSaveable(track.key) { mutableStateOf(track.title) }
    var artist by rememberSaveable(track.key) { mutableStateOf(track.artist.orEmpty()) }
    var request by remember(track.key) { mutableIntStateOf(0) }
    var result by remember(track.key) { mutableStateOf<ApiResult<List<ScoredCandidate>>?>(null) }
    LaunchedEffect(track.key, request) {
        result = null
        result = search(title, artist)
    }
    val currentId = when (status) {
        is LyricsStatus.Synced -> status.record.lrclibId
        is LyricsStatus.PlainOnly -> status.record.lrclibId
        is LyricsStatus.Instrumental -> status.record.lrclibId
        else -> null
    }

    Surface {
        LazyColumn(Modifier.safeDrawingPadding().imePadding().fillMaxWidth()) {
            item {
                Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.candidates_title),
                            style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onBack) { Text(stringResource(R.string.back)) }
                    }
                    OutlinedTextField(
                        title, { title = it }, Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.search_title)) }, singleLine = true,
                    )
                    OutlinedTextField(
                        artist, { artist = it }, Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.search_artist)) }, singleLine = true,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ request++ }, enabled = title.isNotBlank() && result != null) {
                            Text(stringResource(R.string.search))
                        }
                        TextButton(onAutomatic) { Text(stringResource(R.string.use_automatic)) }
                    }
                }
            }
            when (val r = result) {
                null -> item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(24.dp)) }
                is ApiResult.Success ->
                    if (r.value.isEmpty()) {
                        item { Note(stringResource(R.string.candidates_empty)) }
                    } else {
                        items(r.value, key = { it.record.lrclibId }) {
                            CandidateRow(it, current = it.record.lrclibId == currentId, onSelect)
                        }
                    }
                else -> item { Note(stringResource(R.string.candidates_failed)) }
            }
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge)

@Composable
private fun CandidateRow(candidate: ScoredCandidate, current: Boolean, onSelect: (LyricsRecord) -> Unit) {
    val record = candidate.record
    val selectable = record.hasSynced || record.hasPlain || record.instrumental
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = selectable, role = Role.Button) { onSelect(record) }
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            record.title,
            style = MaterialTheme.typography.titleMedium,
            color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        Text(
            listOfNotNull(record.artist, record.album?.takeIf { it.isNotBlank() }).joinToString(" / "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val type = stringResource(
            when {
                record.hasSynced -> R.string.type_synced
                record.hasPlain -> R.string.type_plain
                record.instrumental -> R.string.type_instrumental
                else -> R.string.type_empty
            },
        )
        val details = listOfNotNull(
            type,
            record.durationMs?.let(::formatDuration),
            stringResource(R.string.score, candidate.score),
            if (candidate.versionConflict) stringResource(R.string.version_conflict) else null,
        )
        Text(details.joinToString("　"), style = MaterialTheme.typography.bodySmall)
    }
    HorizontalDivider(Modifier.padding(horizontal = 24.dp))
}

private fun formatDuration(ms: Long): String =
    String.format(Locale.ROOT, "%d:%02d", ms / 60_000, ms / 1000 % 60)
