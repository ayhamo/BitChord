package com.music.bitchord.desktop

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.KeyedMix
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.UiState
import com.music.bitchord.ui.components.ForkScrollbarBox
import com.music.bitchord.ui.screens.MixesScreen
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Fork: the PC's "Radio" page, as BitChord Desktop Revived v1.10.1 has it (`DesktopDestination.RADIO`
 * in its `DesktopApp.kt`): the shared [MixesScreen], the phone's Radio tab, drawn as it is, over the
 * signed-in listener's "Mixed for you" feed (`YtMusicRepository.mixedForYouKeyed`, the phone's
 * `MainViewModel.loadMixes` source).
 *
 * As Revived's, the feed is keyed by who is listening ([identity]: signed-in state, account and
 * session revision), so another profile's personal mixes are never shown after an account switch;
 * a visit with the same listener keeps what was loaded. Held in this object so `DesktopApp` gains
 * one line, not the state and its effect.
 */
internal object ForkRadioFeed {
    val state = MutableStateFlow<UiState<List<KeyedMix>>>(UiState.Loading)
    val listState = LazyListState()
    private var loadedFor: String? = null
    val reloads = MutableStateFlow(0)

    suspend fun load(signedIn: Boolean, identity: String) {
        if (!signedIn) {
            loadedFor = null
            state.value = UiState.Loading
            return
        }
        val key = "$identity/${reloads.value}"
        if (loadedFor == key && state.value is UiState.Success) return
        loadedFor = key
        state.value = UiState.Loading
        YtMusicRepository.mixedForYouKeyed().fold(
            onSuccess = { state.value = UiState.Success(it) },
            onFailure = {
                loadedFor = null
                state.value = UiState.Error(it.message ?: "Couldn't load your mixes")
            },
        )
    }
}

/**
 * The page as `DesktopApp` calls it. A mix opens as the playlist it is ([onItemClick], as the
 * phone's card does); holding one opens Home's card menu for it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ForkRadioPageHost(
    signedIn: Boolean,
    identity: String,
    contentPadding: PaddingValues,
    onItemClick: (ShelfItem) -> Unit,
    onSignIn: () -> Unit,
) {
    val state by ForkRadioFeed.state.collectAsState()
    val reloads by ForkRadioFeed.reloads.collectAsState()
    LaunchedEffect(signedIn, identity, reloads) { ForkRadioFeed.load(signedIn, identity) }
    ForkCardMenuHost { cardMenu ->
        ForkScrollbarBox(ForkRadioFeed.listState, Modifier.fillMaxSize().forkScrollFade(ForkRadioFeed.listState), contentPadding) {
            MixesScreen(
                title = "Radio",
                state = state,
                signedIn = signedIn,
                listState = ForkRadioFeed.listState,
                onItemClick = onItemClick,
                onRetry = { ForkRadioFeed.reloads.value++ },
                onSignIn = onSignIn,
                refreshing = false,
                onRefresh = { ForkRadioFeed.reloads.value++ },
                pullState = rememberPullToRefreshState(),
                contentPadding = contentPadding,
                onItemLongPress = { item -> if (ForkCollectionActions.hasMenu(item)) cardMenu(item) },
            )
        }
    }
}
