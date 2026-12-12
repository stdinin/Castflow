package dev.podcast.nativeapp

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.chrisbanes.haze.HazeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerNotesUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun playerOpensShowAndEpisodeAndSeeksFromNotesWithoutCollapsing() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val graph = CastflowGraph.get(context)
        val show = PodcastItem("rss_parent", "podcasts", "Sample show", "Host", "", "", "", 0)
        val episode = PodcastItem("rss_track", "podcast-episodes", "Sample episode", "Host", "", "",
            "Publisher notes\n00:00 Intro\n01:20 Interview", 180_000, showId = show.id)
        var dismissed = false
        var position = -1L
        var openedShow: PodcastItem? = null
        var details = 0
        var queue = 0
        compose.setContent {
            CastflowTheme(ThemeSelection()) {
                CompositionLocalProvider(LocalGlassState provides remember { HazeState() }) {
                    FullPlayer(
                        item = episode, show = show, onShow = { openedShow = it }, overlayOpen = false,
                        playing = false, loading = false, player = null, subtitles = graph.subtitles,
                        chapterRepository = graph.chapters, playbackPreferences = graph.playbackPreferences,
                        localStore = graph.localStore, isSaved = false, isDownloaded = false,
                        expandProgress = remember { mutableFloatStateOf(1f) },
                        sourceBounds = null, sourceCoverBounds = null, onDismiss = { dismissed = true },
                        onToggle = {}, onNext = {}, onSeek = { position = it }, onSpeed = {},
                        onQueue = { queue++ }, onSave = {}, onDownload = {}, onEpisodeInfo = { details++ },
                        onSleep = {}, onExtendSleep = {}, onSleepEndOfEpisode = {}, onStatusCoverage = {}
                    )
                }
            }
        }
        compose.onNode(hasText(episode.title) and hasClickAction()).performClick()
        compose.onNodeWithText(show.title).performClick()
        compose.onNodeWithContentDescription(uiText("待播列表", context)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.player_chapters_notes)).performClick()
        compose.onNodeWithText("Publisher notes", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Interview").performClick()
        compose.onNodeWithText(show.title).assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, details)
            assertEquals(show, openedShow)
            assertEquals(1, queue)
            assertEquals(80_000L, position)
            assertFalse(dismissed)
        }
    }
}
