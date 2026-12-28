package com.harugon.autolyrics.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.harugon.autolyrics.R
import com.harugon.autolyrics.core.lyrics.ApiResult
import com.harugon.autolyrics.core.lyrics.LyricsStatus
import com.harugon.autolyrics.core.lyrics.ScoredCandidate
import com.harugon.autolyrics.core.model.LyricsRecord
import com.harugon.autolyrics.core.model.Track

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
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
                    Row(
                        Modifier.padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalIconButton(onBack, IconButtonDefaults.shapes()) {
                            Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back))
                        }
                        Text(stringResource(R.string.candidates_title), style = MaterialTheme.typography.headlineMediumEmphasized)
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
                        Button({ request++ }, ButtonDefaults.shapes(), enabled = title.isNotBlank() && result != null) {
                            Text(stringResource(R.string.search))
                        }
                        TextButton(onAutomatic, ButtonDefaults.shapes()) { Text(stringResource(R.string.use_automatic)) }
                    }
                }
            }
            when (val r = result) {
                null -> item {
                    Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) { LoadingIndicator(Modifier.size(64.dp)) }
                }
                is ApiResult.Success ->
                    if (r.value.isEmpty()) {
                        item { Note(stringResource(R.string.candidates_empty)) }
                    } else {
                        itemsIndexed(r.value, key = { _, it -> it.record.lrclibId }) { i, it ->
                            CandidateRow(it, i, r.value.size, current = it.record.lrclibId == currentId, onSelect)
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
private fun CandidateRow(candidate: ScoredCandidate, index: Int, count: Int, current: Boolean, onSelect: (LyricsRecord) -> Unit) {
    val record = candidate.record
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
    SegmentedListItem(
        selected = current,
        onClick = { onSelect(record) },
        shapes = ListItemDefaults.segmentedShapes(index, count),
        modifier = Modifier.padding(
            start = 16.dp, end = 16.dp,
            top = if (index == 0) 20.dp else ListItemDefaults.SegmentedGap,
            bottom = if (index == count - 1) 24.dp else 0.dp,
        ),
        enabled = record.hasSynced || record.hasPlain || record.instrumental,
        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        supportingContent = {
            Column {
                Text(listOfNotNull(record.artist, record.album?.takeIf { it.isNotBlank() }).joinToString(" / "))
                Text(details.joinToString("　"), style = MaterialTheme.typography.bodySmall)
            }
        },
    ) { Text(record.title, style = MaterialTheme.typography.titleMediumEmphasized) }
}
