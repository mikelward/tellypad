package tv.tellypad.core

/** A portable settings bundle stored in the cloud with its last-modified timestamp. */
data class CloudSettings(
    val bundle: SettingsBundle,
    val updatedAtMillis: Long,
)

/** Outcome of comparing local portable settings against a remote cloud copy. */
sealed interface SyncDecision {
    /** Local and remote already match (or neither has anything to sync yet). */
    data object NoChange : SyncDecision

    /** Local is newer (or remote doesn't exist yet): upload [bundle] with [updatedAtMillis]. */
    data class Push(val bundle: SettingsBundle, val updatedAtMillis: Long) : SyncDecision

    /** Remote is newer: apply [bundle] locally and record [updatedAtMillis]. */
    data class Pull(val bundle: SettingsBundle, val updatedAtMillis: Long) : SyncDecision
}

/**
 * Pure conflict-resolution rules for syncing portable settings across TVs.
 *
 * Uses last-write-wins on [updatedAtMillis], skipping redundant writes when normalized bundles
 * already match, and never pushing an untouched default state over an absent remote document.
 */
object SettingsSync {
    fun reconcile(
        local: SettingsBundle,
        localUpdatedAtMillis: Long,
        remote: CloudSettings?,
        nowMillis: Long,
    ): SyncDecision {
        val cleanLocal = local.normalized()
        if (remote == null) {
            if (localUpdatedAtMillis <= 0L && !hasConfiguredValues(cleanLocal)) {
                return SyncDecision.NoChange
            }
            val stamp = if (localUpdatedAtMillis > 0L) localUpdatedAtMillis else nowMillis.coerceAtLeast(1L)
            return SyncDecision.Push(cleanLocal, stamp)
        }
        val cleanRemote = remote.bundle.normalized()
        if (localUpdatedAtMillis == remote.updatedAtMillis && sameContent(cleanLocal, cleanRemote)) {
            return SyncDecision.NoChange
        }
        return when {
            remote.updatedAtMillis > localUpdatedAtMillis -> SyncDecision.Pull(cleanRemote, remote.updatedAtMillis)
            localUpdatedAtMillis > remote.updatedAtMillis -> SyncDecision.Push(cleanLocal, localUpdatedAtMillis)
            // Equal timestamps with differing content: prefer remote so a newly signed-in TV adopts cloud state.
            else -> SyncDecision.Pull(cleanRemote, remote.updatedAtMillis)
        }
    }

    /** True if [a] and [b] represent the same portable settings (ignoring transient JSON key metadata). */
    fun sameContent(a: SettingsBundle, b: SettingsBundle): Boolean =
        a.copy(presentFields = emptySet()) == b.copy(presentFields = emptySet())

    /** True if [bundle] carries any user-entered key, media server, custom dock, or non-default toggle. */
    fun hasConfiguredValues(bundle: SettingsBundle): Boolean =
        !bundle.tmdbKey.isNullOrBlank() ||
            !bundle.omdbKey.isNullOrBlank() ||
            !bundle.youtubeKey.isNullOrBlank() ||
            !bundle.ukListings.isNullOrBlank() ||
            !bundle.notMyServices.isNullOrEmpty() ||
            !bundle.myChannels.isNullOrEmpty() ||
            !bundle.myPlans.isNullOrEmpty() ||
            bundle.dock != null ||
            bundle.activeMediaServer != null ||
            !bundle.mediaServers.isNullOrEmpty() ||
            bundle.searchesTitles == false ||
            bundle.checksForUpdates == false ||
            (bundle.hiddenSections != null && bundle.hiddenSections.isNotEmpty()) ||
            (bundle.homeOrder != null && bundle.homeOrder != HomeSection.entries) ||
            (bundle.appSort != null && bundle.appSort != AppSort.MOST_USED)
}
