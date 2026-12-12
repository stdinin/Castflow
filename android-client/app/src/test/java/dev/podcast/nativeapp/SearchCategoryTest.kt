package dev.podcast.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchCategoryTest {
    @Test
    fun showSearchRequestsOnlyShowResources() {
        assertEquals(
            "/v1/catalog/cn/search?term=history&types=podcasts&limit=20",
            searchPath("history", "cn", "节目")
        )
    }

    @Test
    fun episodeSearchRequestsOnlyEpisodeResourcesAndEncodesTheTerm() {
        assertEquals(
            "/v1/catalog/us/search?term=two+words&types=podcast-episodes&limit=20",
            searchPath("two words", "us", "单集")
        )
    }

    @Test
    fun currentSubtitleLineFollowsPlaybackPosition() {
        val cues = listOf(
            SubtitleCue(0, 1_000, "a"),
            SubtitleCue(1_000, 2_000, "b"),
            SubtitleCue(2_000, 3_000, "c")
        )
        assertEquals(-1, currentCueIndex(emptyList(), 0))
        assertEquals(-1, currentCueIndex(cues, -1))
        assertEquals(0, currentCueIndex(cues, 999))
        assertEquals(1, currentCueIndex(cues, 1_000))
        assertEquals(-1, currentCueIndex(cues, 9_000))
    }

    @Test
    fun typingSearchInputWaitsForExplicitSubmission() {
        val initial = CastflowUiState(tab = "搜索")
        val typing = searchInputChanged(initial, "abc")
        assertEquals("abc", typing.query)
        assertEquals("", typing.submittedQuery)

        val submitted = searchSubmitted(typing, "abc")
        assertEquals("abc", submitted.query)
        assertEquals("abc", submitted.submittedQuery)
    }

    @Test
    fun editingASubmittedSearchKeepsTheOldResultsUntilSubmissionOrClearing() {
        val submitted = CastflowUiState(
            tab = "搜索",
            query = "abc",
            submittedQuery = "abc",
            rows = listOf(
                PodcastItem(
                    id = "1",
                    type = "podcasts",
                    title = "Old result",
                    author = "",
                    artwork = "",
                    audio = "",
                    description = "",
                    duration = 0
                )
            )
        )
        val editing = searchInputChanged(submitted, "abcd")
        assertEquals("abcd", editing.query)
        assertEquals("abc", editing.submittedQuery)
        assertEquals(submitted.rows, editing.rows)

        val cleared = searchInputChanged(editing, "")
        assertEquals("", cleared.submittedQuery)
        assertEquals(emptyList<PodcastItem>(), cleared.rows)
    }

    @Test
    fun searchPageKeysTrackCategoryOnlyForActiveSearchRoot() {
        val showsRoot = pageRootKey("zh", "搜索", "概览", null, null, "节目", "abc")
        val episodesRoot = pageRootKey("zh", "搜索", "概览", null, null, "单集", "abc")
        val detailRoot = pageRootKey("zh", "搜索", "概览", "123", null, "单集", "abc")
        val landingRoot = pageRootKey("zh", "搜索", "概览", null, null, "单集", "")

        assertEquals("zh/搜索/概览/null/null/节目", showsRoot)
        assertEquals("zh/搜索/概览/null/null/单集", episodesRoot)
        assertEquals("zh/搜索/概览/123/null", detailRoot)
        assertEquals("zh/搜索/概览/null/null", landingRoot)
        val search = CastflowUiState(tab = "搜索", query = "typing", submittedQuery = "abc")
        assertEquals("zh/搜索/概览/null/null/节目/abc", pageKey(showsRoot, search))
        assertEquals("zh/主页/概览/null/null/", pageKey("zh/主页/概览/null/null", search.copy(tab = "主页")))
    }
}
