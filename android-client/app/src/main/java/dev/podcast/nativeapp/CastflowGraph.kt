package dev.podcast.nativeapp

import android.content.Context
import android.webkit.CookieManager

class CastflowGraph private constructor(context: Context) {
    init {
        MoonshineRecognitionRuntime.configure()
    }

    private val appContext = context.applicationContext
    val pageCache = PageDiskCache(appContext)
    val downloads = Downloads(appContext)
    val progress = ProgressStore(appContext)
    val libraryPreferences = LibraryPreferences(appContext)
    val playbackPreferences = PlaybackPreferences(appContext)
    val localStore = LocalPodcastStore(appContext)
    val chapters = ChapterRepository(localStore)
    val api = Api(::mediaUserToken)
    internal val rssSource = RssSubscriptionSource(api)
    val subtitles = SubtitleManager(appContext, api)

    internal fun mediaUserToken(): String? =
        CookieManager.getInstance().getCookie("https://podcasts.apple.com")
            ?.split(';')
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("media-user-token=") }
            ?.substringAfter('=')

    fun clearAccountState() {
        api.clearPublicCache()
        PageMemory.clear()
    }

    companion object {
        @Volatile private var instance: CastflowGraph? = null

        fun get(context: Context): CastflowGraph =
            instance ?: synchronized(this) {
                instance ?: CastflowGraph(context).also { instance = it }
            }
    }
}
