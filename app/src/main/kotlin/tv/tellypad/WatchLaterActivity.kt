package tv.tellypad

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import tv.tellypad.apps.Tellyport
import tv.tellypad.core.HomeSection
import tv.tellypad.core.LaterItem
import tv.tellypad.core.PickKind
import tv.tellypad.core.TvApp
import tv.tellypad.core.UpNext
import tv.tellypad.core.UserProfile
import tv.tellypad.core.WatchLater
import tv.tellypad.data.LocalArt
import tv.tellypad.ui.LaterActions
import tv.tellypad.ui.LaterLabels
import tv.tellypad.ui.LocalAppArt
import tv.tellypad.ui.TellypadTheme
import tv.tellypad.ui.WatchLaterScreen
import tv.tellypad.ui.badgeLabel
import tv.tellypad.ui.nameLabel

/** Everything in Watch later of one kind, which its row on Home shows only the start of. */
class WatchLaterActivity : ComponentActivity(), LaterActions {
    private val app get() = application as TellypadApp

    private class Page(
        val kinds: List<Pair<PickKind?, List<LaterItem>>>,
        val apps: Map<String, TvApp>,
        val regions: Map<String, List<Tellyport.Region>>,
        val labels: LaterLabels,
        val otherProfiles: List<UserProfile>,
        val activeProfileColorSlot: Int?,
        val activeProfileLightTheme: Boolean,
        val watchedKeys: Set<String>,
    )

    private val page by lazy {
        val section = HomeSection.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_SECTION) }
        combine(app.home.home.filterNotNull(), app.home.state, app.tellyport.regions, app.tellyport.profiles) { home, saved, regions, profiles ->
            val apps = home.apps.all.associateBy { it.packageName }
            Page(
                WatchLater.byKind(home.later, home.watchingIds).filter { section == null || it.first == UpNext.kind(section) },
                apps,
                regions,
                LaterLabels(
                    apps.mapValues { it.value.label },
                    regions.mapValues { it.value.badgeLabel(saved.regionBadgeStyle) },
                    regions.mapValues { it.value.nameLabel() },
                    (profiles + regions.values.flatten()).filter { it.profileId != null }.associateBy { it.profileId },
                    saved.regionBadgeStyle,
                ),
                saved.profiles.filter { it.id != saved.activeProfile?.id },
                saved.activeProfile?.colorSlot,
                saved.activeProfile?.lightTheme == true,
                tv.tellypad.core.Watching.finishedLaterKeys(home.later, saved.finished),
            )
        }.flowOn(Dispatchers.Default)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val shown = page.collectAsStateWithLifecycle(null).value
            TellypadTheme(
                profileColorSlot = shown?.activeProfileColorSlot,
                lightTheme = shown?.activeProfileLightTheme == true,
            ) {
                CompositionLocalProvider(LocalAppArt provides app.appArt, LocalArt provides app.art) {
                    if (shown == null) return@CompositionLocalProvider
                    WatchLaterScreen(shown.kinds, this, shown.labels, shown.regions, shown.apps, shown.otherProfiles, shown.watchedKeys)
                    // With nothing left to select, there's nothing to stay for.
                    LaunchedEffect(shown.kinds.isEmpty()) { if (shown.kinds.isEmpty()) finish() }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.home.needed()
        lifecycleScope.launch { app.tellyport.prepare() }
    }

    override fun open(app: TvApp) = opening(app.label) {
        this.app.opener.openApp(app.packageName).also { if (it) this.app.home.opened(app.packageName) }
    }

    override fun openLater(item: LaterItem, profileId: String?) {
        if (item.needsSearch) {
            startActivity(SearchActivity.intent(this, byVoice = false, query = item.title))
        } else {
            opening(item.title) { app.openSaved(item, profileId) }
        }
    }

    override fun moveLaterToProfile(item: LaterItem, profile: UserProfile) {
        app.home.moveLaterToProfile(item, profile.id)
        say(getString(R.string.moved_to_profile, profile.name))
    }

    override fun removeFromWatchLater(item: LaterItem) = app.home.removeFromWatchLater(item.key)

    private fun opening(what: String, open: suspend () -> Boolean) {
        lifecycleScope.launch { if (!open()) say(getString(R.string.could_not_open, what)) }
    }

    private fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        private const val EXTRA_SECTION = "section"

        /** What's saved of the kind [section] has. */
        fun intent(context: Context, section: HomeSection): Intent =
            Intent(context, WatchLaterActivity::class.java).putExtra(EXTRA_SECTION, section.name)
    }
}
