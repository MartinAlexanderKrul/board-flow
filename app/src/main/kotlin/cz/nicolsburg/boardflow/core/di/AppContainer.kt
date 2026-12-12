package cz.nicolsburg.boardflow.core.di

import cz.nicolsburg.boardflow.data.BggPlayPostWorker
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import cz.nicolsburg.boardflow.data.BggRepository
import cz.nicolsburg.boardflow.data.CanonicalCollectionStore
import cz.nicolsburg.boardflow.data.GeminiRepository
import cz.nicolsburg.boardflow.data.SecurePreferences
import cz.nicolsburg.boardflow.data.chronicle.FallbackChronicleComposer
import cz.nicolsburg.boardflow.data.chronicle.GeminiChronicleLineGenerator
import cz.nicolsburg.boardflow.data.chronicle.SessionChronicleService
import cz.nicolsburg.boardflow.data.contribution.ContributionService
import cz.nicolsburg.boardflow.data.scoresheet.ScoreSheetCatalog
import cz.nicolsburg.boardflow.data.scoresheet.ScoreSheetDraftService
import cz.nicolsburg.boardflow.data.scoresheet.ScoreSheetRepository
import cz.nicolsburg.boardflow.data.setupguide.BundledSetupGuideSource
import cz.nicolsburg.boardflow.data.setupguide.GuideDraftService
import cz.nicolsburg.boardflow.data.setupguide.SetupGuideCatalogClient
import cz.nicolsburg.boardflow.data.setupguide.SetupGuideRepository

/**
 * One per process ([get]): the activity, its view models and background workers share the same
 * repositories, so a guide drafted by a worker shows up in an open screen at once.
 */
class AppContainer private constructor(context: Context) {
    private val appContext = context.applicationContext

    val securePreferences = SecurePreferences(appContext)
    val canonicalCollectionStore = CanonicalCollectionStore.getInstance(appContext)
    val bggRepository = BggRepository()
    val geminiRepo = GeminiRepository()
    val chronicleService = SessionChronicleService(
        lineGenerator = GeminiChronicleLineGenerator(),
        fallbackComposer = FallbackChronicleComposer()
    )
    /** Shares reviewed guides and score sheets as pull requests; see [ContributionService]. */
    val contributionService = ContributionService(appContext)
    val setupGuideRepository = SetupGuideRepository(
        store = canonicalCollectionStore,
        bundled = BundledSetupGuideSource(appContext),
        catalog = SetupGuideCatalogClient(),
        onReviewed = contributionService::shareSetupGuide
    )
    val guideDraftService = GuideDraftService(appContext, securePreferences, setupGuideRepository)
    val scoreSheetRepository = ScoreSheetRepository(
        store = canonicalCollectionStore,
        catalog = ScoreSheetCatalog(appContext),
        onReviewed = contributionService::shareScoreSheet
    )
    val scoreSheetDraftService = ScoreSheetDraftService(appContext, securePreferences, scoreSheetRepository)

    /** Lets [BggPlayPostWorker] post plays that were saved without reaching BGG. */
    fun scheduleUnpostedPlayPost() = BggPlayPostWorker.enqueue(appContext)

    /** Redraws the home-screen widgets from the stored plays. */
    suspend fun refreshWidgets() = cz.nicolsburg.boardflow.ui.widget.BoardFlowWidgets.refreshAll(appContext)

    companion object {
        @Volatile private var instance: AppContainer? = null

        fun get(context: Context): AppContainer =
            instance ?: synchronized(this) { instance ?: AppContainer(context.applicationContext).also { instance = it } }
    }

    fun isOnline(): Boolean {
        val connectivityManager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(connectivityManager.activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
