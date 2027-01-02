package tv.tellypad.core

import kotlinx.serialization.Serializable

/**
 * Per-profile Home state stored on inactive [UserProfile] entries and swapped into the top-level
 * saved state when that profile becomes active. Device-level settings (API keys, permissions,
 * Tellyport regions, Live TV sources, update checks) stay shared across profiles.
 */
@Serializable
data class ProfileData(
    val usage: Map<String, Usage> = emptyMap(),
    val dock: List<String>? = null,
    val seen: List<WatchItem> = emptyList(),
    val finished: List<WatchItem> = emptyList(),
    val hidden: Map<String, Long> = emptyMap(),
    val homeOrder: List<HomeSection> = HomeLayout.ACTIVE_SECTIONS,
    val hiddenSections: Set<HomeSection> = emptySet(),
    val appSort: AppSort = AppSort.MOST_USED,
    val followedSeries: List<FollowedSeries> = emptyList(),
    val followedYouTubeChannels: List<FollowedYouTubeChannel> = emptyList(),
    val hiddenYouTubeVideos: Set<String> = emptySet(),
    val followedSports: List<FollowedSport> = emptyList(),
    val cachedSportEvents: List<SportEvent> = emptyList(),
    val sportsCheckedAtMillis: Map<String, Long> = emptyMap(),
    val cachedTmdbRecommendations: List<RecommendedTitle> = emptyList(),
    val tmdbRecommendationsCheckedAtMillis: Long = 0L,
    val hiddenRecommendations: Set<String> = emptySet(),
    val shownApps: Set<String> = emptySet(),
    val hiddenApps: Set<String> = emptySet(),
    val watchLater: List<LaterItem> = emptyList(),
    val youtubePlaylistId: String? = null,
    val youtubePlaylistName: String? = null,
    val cachedPlaylistVideos: List<YouTubeChannelVideo> = emptyList(),
    val youtubePlaylistCheckedAtMillis: Long = 0L,
    /** On-device Google account name linked for this profile's optional daily YouTube subscription refresh (never synced or logged). */
    val youtubeAccount: String? = null,
    /** Epoch ms when [youtubeAccount]'s YouTube subscriptions were last refreshed. */
    val youtubeSubscriptionsCheckedAtMillis: Long = 0L,
    /** Favorite Live TV channels in order, by [GuideChannel.key]. */
    val favoriteChannels: List<String> = emptyList(),
    /** Custom order of non-favorite Live TV channels on this TV, by [GuideChannel.key]. */
    val channelOrder: List<String> = emptyList(),
    /** Live TV channels hidden by this profile on this TV, by [GuideChannel.key]. */
    val hiddenChannels: Set<String> = emptySet(),
) {
    /** Starting state for a newly added profile: keeps the TV's dock and layout, starts fresh on watching, what it follows, favorite channels and Watch later. */
    fun seedForNewProfile(): ProfileData = ProfileData(
        dock = dock,
        homeOrder = homeOrder,
        hiddenSections = hiddenSections,
        appSort = appSort,
        shownApps = shownApps,
        hiddenApps = hiddenApps,
    )
}

/** One household profile on this TV. */
@Serializable
data class UserProfile(
    val id: String,
    val name: String,
    val colorIndex: Int = 0,
    val ageRange: ProfileAgeRange = ProfileAgeRange.ALL,
    val data: ProfileData = ProfileData(),
) {
    /** Single-character label shown in the circular avatar badge. */
    val initial: String
        get() {
            val trimmed = name.trim()
            val first = trimmed.firstOrNull { it.isLetterOrDigit() } ?: trimmed.firstOrNull() ?: return "?"
            return first.uppercaseChar().toString()
        }

    /** Normalized palette index in `0 until Profiles.COLOR_COUNT`. */
    val colorSlot: Int
        get() = ((colorIndex % Profiles.COLOR_COUNT) + Profiles.COLOR_COUNT) % Profiles.COLOR_COUNT

    /** Portable snapshot of this profile for cloud sync and QR/file transfer (excludes device-local playback/usage/caches). */
    fun toSyncedProfile(liveData: ProfileData = data): SyncedProfile = SyncedProfile(
        id = id,
        name = Profiles.sanitizeName(name).ifEmpty { Profiles.DEFAULT_NAME },
        colorIndex = colorSlot,
        ageRange = ageRange,
        dock = liveData.dock,
        homeOrder = HomeLayout(liveData.homeOrder).synced().order,
        hiddenSections = HomeLayout(hidden = liveData.hiddenSections).synced().hidden,
        appSort = liveData.appSort,
        shownApps = liveData.shownApps - liveData.hiddenApps,
        hiddenApps = (liveData.hiddenApps - liveData.shownApps) - Home.LIVE_TV,
        follows = Follows(liveData.followedSeries, liveData.followedYouTubeChannels, liveData.followedSports).toSynced(),
        favoriteChannels = liveData.favoriteChannels.filter { it.isNotBlank() }.distinct(),
        youtubePlaylistId = liveData.youtubePlaylistId?.trim()?.takeIf(YouTubePlaylists::isValidPlaylistId),
    )
}

/** Portable snapshot of one household profile carried inside [SettingsBundle.profiles]. */
@Serializable
data class SyncedProfile(
    val id: String,
    val name: String,
    val colorIndex: Int = 0,
    val ageRange: ProfileAgeRange = ProfileAgeRange.ALL,
    val dock: List<String>? = null,
    val homeOrder: List<HomeSection> = HomeLayout.SYNCED_SECTIONS,
    val hiddenSections: Set<HomeSection> = emptySet(),
    val appSort: AppSort = AppSort.MOST_USED,
    val shownApps: Set<String> = emptySet(),
    val hiddenApps: Set<String> = emptySet(),
    val follows: Map<String, SyncedFollow> = emptyMap(),
    val favoriteChannels: List<String> = emptyList(),
    val youtubePlaylistId: String? = null,
) {
    fun normalized(): SyncedProfile {
        val cleanName = Profiles.sanitizeName(name).ifEmpty { Profiles.DEFAULT_NAME }
        val slot = ((colorIndex % Profiles.COLOR_COUNT) + Profiles.COLOR_COUNT) % Profiles.COLOR_COUNT
        val cleanHiddenApps = hiddenApps - Home.LIVE_TV
        val cleanShownApps = shownApps - cleanHiddenApps
        val layout = HomeLayout(homeOrder, hiddenSections).synced()
        return copy(
            id = id.trim(),
            name = cleanName,
            colorIndex = slot,
            dock = dock?.distinct(),
            homeOrder = layout.order,
            hiddenSections = layout.hidden,
            shownApps = cleanShownApps,
            hiddenApps = cleanHiddenApps,
            follows = follows.filter { (key, follow) -> key.isNotBlank() && follow.key == key },
            favoriteChannels = favoriteChannels.filter { it.isNotBlank() }.distinct(),
            youtubePlaylistId = youtubePlaylistId?.trim()?.takeIf(YouTubePlaylists::isValidPlaylistId),
        )
    }

    /** Merges this portable profile onto [existing], preserving device-local playback, usage, and caches. */
    fun toUserProfile(existing: UserProfile? = null): UserProfile {
        val clean = normalized()
        val base = existing?.data ?: ProfileData()
        val existingFollows = Follows(base.followedSeries, base.followedYouTubeChannels, base.followedSports)
        val mergedFollows = existingFollows.matching(clean.follows)
        val activeLeagues = mergedFollows.sports.mapTo(HashSet()) { it.leagueId }
        val nextLayout = HomeLayout(base.homeOrder, base.hiddenSections).withSynced(clean.homeOrder, clean.hiddenSections)
        val keepPlaylistCache = clean.youtubePlaylistId != null && clean.youtubePlaylistId == base.youtubePlaylistId
        return UserProfile(
            id = clean.id,
            name = clean.name,
            colorIndex = clean.colorIndex,
            ageRange = clean.ageRange,
            data = base.copy(
                dock = clean.dock,
                homeOrder = nextLayout.order,
                hiddenSections = nextLayout.hidden,
                appSort = clean.appSort,
                shownApps = clean.shownApps,
                hiddenApps = clean.hiddenApps,
                followedSeries = mergedFollows.series,
                followedYouTubeChannels = mergedFollows.youTubeChannels,
                followedSports = mergedFollows.sports,
                cachedSportEvents = base.cachedSportEvents.filter { it.leagueId in activeLeagues },
                sportsCheckedAtMillis = base.sportsCheckedAtMillis.filterKeys { it in activeLeagues },
                youtubePlaylistId = clean.youtubePlaylistId,
                youtubePlaylistName = if (keepPlaylistCache) base.youtubePlaylistName else null,
                cachedPlaylistVideos = if (keepPlaylistCache) base.cachedPlaylistVideos else emptyList(),
                youtubePlaylistCheckedAtMillis = if (keepPlaylistCache) base.youtubePlaylistCheckedAtMillis else 0L,
                favoriteChannels = clean.favoriteChannels,
            ),
        )
    }
}

/** Pure profile management rules: adding, switching, renaming, recoloring, deleting, and moving items. */
object Profiles {
    const val DEFAULT_ID = "default"
    const val DEFAULT_NAME = "Default"
    const val COLOR_COUNT = 8
    const val MAX_NAME_LENGTH = 24

    data class AddResult(
        val profiles: List<UserProfile>,
        val activeProfileId: String,
        val added: UserProfile,
    )

    data class SwitchResult(
        val profiles: List<UserProfile>,
        val activeProfileId: String,
        val nextData: ProfileData,
    )

    data class DeleteResult(
        val profiles: List<UserProfile>,
        val activeProfileId: String,
        val nextData: ProfileData,
    )

    data class MoveWatchItemResult(
        val profiles: List<UserProfile>,
        val activeProfileId: String,
        val nextCurrentData: ProfileData,
    )

    /** Collapses internal whitespace, trims ends, and caps at [MAX_NAME_LENGTH]. */
    fun sanitizeName(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ").take(MAX_NAME_LENGTH).trim()

    /** Picks the first palette slot not yet used by [existing], falling back to round-robin. */
    fun nextColorIndex(existing: List<UserProfile>): Int {
        val used = existing.mapTo(HashSet()) { it.colorSlot }
        return (0 until COLOR_COUNT).firstOrNull { it !in used } ?: (existing.size % COLOR_COUNT)
    }

    /** Generates a globally unique, non-reused profile ID not present in [existing]. */
    fun nextId(
        existing: List<UserProfile>,
        generate: () -> String = { "profile-${java.util.UUID.randomUUID()}" },
    ): String {
        val used = existing.mapTo(HashSet()) { it.id }
        while (true) {
            val candidate = generate().trim()
            if (candidate.isNotEmpty() && candidate !in used) return candidate
        }
    }

    /** Returns the active profile, falling back to the first profile if [activeId] is missing. */
    fun active(profiles: List<UserProfile>, activeId: String?): UserProfile? {
        if (profiles.isEmpty()) return null
        return profiles.firstOrNull { it.id == activeId } ?: profiles.first()
    }

    /** All profiles other than the active one, in display order. */
    fun others(profiles: List<UserProfile>, activeId: String?): List<UserProfile> {
        val current = active(profiles, activeId) ?: return emptyList()
        return profiles.filter { it.id != current.id }
    }

    /** Dwell duration before an Alt+Tab-style profile cycle commits the switch. */
    const val CYCLE_DWELL_MILLIS = 450L

    /** The next profile after [activeId], wrapping around, or null when fewer than two profiles exist. */
    fun nextProfile(profiles: List<UserProfile>, activeId: String?): UserProfile? {
        if (profiles.size < 2) return null
        val current = active(profiles, activeId)
        val index = profiles.indexOfFirst { it.id == current?.id }
        return profiles[if (index < 0) 0 else (index + 1) % profiles.size]
    }

    /**
     * Steps an Alt+Tab-style profile cycle forward from [pendingId] (or [activeId] on the first
     * press), wrapping around, or returns null when fewer than two profiles exist.
     */
    fun stepCycle(profiles: List<UserProfile>, activeId: String?, pendingId: String?): UserProfile? {
        if (profiles.size < 2) return null
        return nextProfile(profiles, pendingId ?: activeId)
    }

    /**
     * Adds a new profile named [rawName]. If no profiles exist yet, wraps the TV's existing state
     * into a default profile first so nothing is lost. Returns null if [rawName] is blank.
     */
    fun add(
        profiles: List<UserProfile>,
        activeId: String?,
        currentData: ProfileData,
        rawName: String,
        colorIndex: Int? = null,
        defaultName: String = DEFAULT_NAME,
        generateId: () -> String = { "profile-${java.util.UUID.randomUUID()}" },
    ): AddResult? {
        val name = sanitizeName(rawName)
        if (name.isEmpty()) return null
        val base = if (profiles.isEmpty()) {
            listOf(UserProfile(id = DEFAULT_ID, name = defaultName, colorIndex = 0, data = currentData))
        } else {
            val current = active(profiles, activeId)
            profiles.map { if (it.id == current?.id) it.copy(data = currentData) else it }
        }
        val nextActiveId = active(base, activeId)?.id ?: base.first().id
        val slot = ((colorIndex ?: nextColorIndex(base)) % COLOR_COUNT + COLOR_COUNT) % COLOR_COUNT
        val added = UserProfile(
            id = nextId(base, generateId),
            name = name,
            colorIndex = slot,
            data = currentData.seedForNewProfile(),
        )
        return AddResult(
            profiles = base + added,
            activeProfileId = nextActiveId,
            added = added,
        )
    }

    /**
     * Switches from the current profile to [targetId], stashing [currentData] into the outgoing
     * profile and returning [targetId]'s saved [ProfileData]. Returns null if [targetId] is not
     * found or is already active.
     */
    fun switchTo(
        profiles: List<UserProfile>,
        activeId: String?,
        currentData: ProfileData,
        targetId: String,
    ): SwitchResult? {
        val current = active(profiles, activeId) ?: return null
        if (current.id == targetId) return null
        val target = profiles.firstOrNull { it.id == targetId } ?: return null
        val updated = profiles.map { profile ->
            if (profile.id == current.id) profile.copy(data = currentData) else profile
        }
        return SwitchResult(
            profiles = updated,
            activeProfileId = target.id,
            nextData = target.data,
        )
    }

    /** Renames [profileId] to [rawName]. Returns [profiles] unchanged if blank or not found. */
    fun rename(profiles: List<UserProfile>, profileId: String, rawName: String): List<UserProfile> {
        val name = sanitizeName(rawName)
        if (name.isEmpty()) return profiles
        return profiles.map { if (it.id == profileId) it.copy(name = name) else it }
    }

    /** Updates [profileId]'s avatar palette slot. */
    fun setColor(profiles: List<UserProfile>, profileId: String, colorIndex: Int): List<UserProfile> {
        val slot = ((colorIndex % COLOR_COUNT) + COLOR_COUNT) % COLOR_COUNT
        return profiles.map { if (it.id == profileId) it.copy(colorIndex = slot) else it }
    }

    /** Updates [profileId]'s age range and clears its cached TMDB recommendations when changed. */
    fun setAgeRange(profiles: List<UserProfile>, profileId: String, ageRange: ProfileAgeRange): List<UserProfile> =
        profiles.map { profile ->
            if (profile.id != profileId || profile.ageRange == ageRange) {
                profile
            } else {
                profile.copy(
                    ageRange = ageRange,
                    data = profile.data.copy(
                        cachedTmdbRecommendations = emptyList(),
                        tmdbRecommendationsCheckedAtMillis = 0L,
                    ),
                )
            }
        }

    /**
     * Deletes [targetId] when at least one other profile remains. If [targetId] is currently
     * active, switches to the first remaining profile and loads its [ProfileData].
     */
    fun delete(
        profiles: List<UserProfile>,
        activeId: String?,
        currentData: ProfileData,
        targetId: String,
    ): DeleteResult? {
        if (profiles.size <= 1) return null
        if (profiles.none { it.id == targetId }) return null
        val current = active(profiles, activeId) ?: return null
        val remaining = profiles.filter { it.id != targetId }
        return if (current.id == targetId) {
            val next = remaining.first()
            DeleteResult(
                profiles = remaining,
                activeProfileId = next.id,
                nextData = next.data,
            )
        } else {
            val updated = remaining.map { if (it.id == current.id) it.copy(data = currentData) else it }
            DeleteResult(
                profiles = updated,
                activeProfileId = current.id,
                nextData = currentData,
            )
        }
    }

    /**
     * Moves a Continue watching [item] from the active profile to [targetId].
     * Removes it from the active profile's [ProfileData.seen] and hides its key there (so shared
     * TV-wide Watch Next items also disappear for the current profile), while recording it in
     * [targetId]'s [ProfileData.seen] and unhiding it there. [shared] is what apps tell the TV, which can
     * hold a copy of it under another name.
     */
    fun moveWatchItem(
        profiles: List<UserProfile>,
        activeId: String?,
        currentData: ProfileData,
        item: WatchItem,
        targetId: String,
        hiddenAt: Long = item.at,
        shared: List<WatchItem> = emptyList(),
    ): MoveWatchItemResult? {
        val current = active(profiles, activeId) ?: return null
        if (current.id == targetId) return null
        if (profiles.none { it.id == targetId }) return null
        val hideKeys = Watching.hideKeys(item, shared + currentData.seen)
        val nextCurrentData = currentData.copy(
            seen = currentData.seen.filterNot { it.key == item.key },
            hidden = currentData.hidden + hideKeys.associateWith { maxOf(item.at, hiddenAt) },
        )
        val updated = profiles.map { profile ->
            when (profile.id) {
                current.id -> profile.copy(data = nextCurrentData)
                targetId -> {
                    val existing = profile.data.seen.find { it.key == item.key }
                    val merged = item.copy(
                        art = item.art ?: existing?.art,
                        link = item.link ?: existing?.link,
                        channel = item.channel ?: existing?.channel,
                    )
                    val nextSeen = (listOf(merged) + profile.data.seen.filterNot { it.key == item.key })
                        .sortedByDescending { it.at }
                        .take(Watching.MAX_ITEMS)
                    profile.copy(
                        data = profile.data.copy(
                            seen = nextSeen,
                            hidden = profile.data.hidden - hideKeys - Watching.hideKeys(item, profile.data.seen),
                        ),
                    )
                }
                else -> profile
            }
        }
        return MoveWatchItemResult(
            profiles = updated,
            activeProfileId = current.id,
            nextCurrentData = nextCurrentData,
        )
    }

    /**
     * Moves a Watch later [item] from the active profile to [targetId].
     * Removes it from the active profile's [ProfileData.watchLater] (and hides any underlying
     * Continue watching key there so it doesn't reappear), while saving it to [targetId]'s
     * [ProfileData.watchLater].
     */
    fun moveLaterItem(
        profiles: List<UserProfile>,
        activeId: String?,
        currentData: ProfileData,
        item: LaterItem,
        targetId: String,
        nowMillis: Long,
        shared: List<WatchItem> = emptyList(),
    ): MoveWatchItemResult? {
        val current = active(profiles, activeId) ?: return null
        if (current.id == targetId) return null
        if (profiles.none { it.id == targetId }) return null
        val underlying = item.watching
        val sourceSeen = underlying?.takeUnless { it.isWatchlist }?.let { u -> currentData.seen.find { it.key == u.key } ?: u }
        val hidePlaylistVideo = (item.youTubeId ?: underlying?.let(YouTubeVideos::idOf))?.takeIf { ytId ->
            currentData.cachedPlaylistVideos.any { it.id == ytId }
        }
        val hideKeys = underlying?.let { Watching.hideKeys(it, shared + currentData.seen) }.orEmpty()
        val nextCurrentData = currentData.copy(
            watchLater = WatchLater.remove(currentData.watchLater, item.key),
            seen = if (underlying != null) currentData.seen.filterNot { it.key == underlying.key } else currentData.seen,
            hidden = if (underlying != null) {
                currentData.hidden + hideKeys.associateWith { maxOf(underlying.at, nowMillis) }
            } else {
                currentData.hidden
            },
            hiddenYouTubeVideos = if (hidePlaylistVideo != null) {
                YouTubeChannels.rememberHiddenVideos(currentData.hiddenYouTubeVideos, listOf(hidePlaylistVideo))
            } else {
                currentData.hiddenYouTubeVideos
            },
        )
        val updated = profiles.map { profile ->
            when (profile.id) {
                current.id -> profile.copy(data = nextCurrentData)
                targetId -> {
                    val mergedSeen = if (sourceSeen != null) {
                        val existing = profile.data.seen.find { it.key == sourceSeen.key }
                        if (existing != null && existing.at > sourceSeen.at) {
                            existing.copy(
                                art = existing.art ?: sourceSeen.art,
                                link = existing.link ?: sourceSeen.link,
                                channel = existing.channel ?: sourceSeen.channel,
                            )
                        } else {
                            sourceSeen.copy(
                                art = sourceSeen.art ?: existing?.art,
                                link = sourceSeen.link ?: existing?.link,
                                channel = sourceSeen.channel ?: existing?.channel,
                            )
                        }
                    } else {
                        null
                    }
                    val nextSeen = if (mergedSeen != null) {
                        (listOf(mergedSeen) + profile.data.seen.filterNot { it.key == mergedSeen.key })
                            .sortedByDescending { it.at }
                            .take(Watching.MAX_ITEMS)
                    } else {
                        profile.data.seen
                    }
                    val savedAt = maxOf(nowMillis, mergedSeen?.at ?: 0L)
                    profile.copy(
                        data = profile.data.copy(
                            watchLater = WatchLater.save(profile.data.watchLater, item, savedAt),
                            seen = nextSeen,
                            hidden = profile.data.hidden - hideKeys - underlying?.let { Watching.hideKeys(it, profile.data.seen) }.orEmpty(),
                        ),
                    )
                }
                else -> profile
            }
        }
        return MoveWatchItemResult(
            profiles = updated,
            activeProfileId = current.id,
            nextCurrentData = nextCurrentData,
        )
    }

    /** Moves a followed TV [series] from the active profile to [targetId]. */
    fun moveFollowedSeries(
        profiles: List<UserProfile>,
        activeId: String?,
        currentData: ProfileData,
        series: FollowedSeries,
        targetId: String,
    ): MoveWatchItemResult? {
        val current = active(profiles, activeId) ?: return null
        if (current.id == targetId || profiles.none { it.id == targetId }) return null
        val nextCurrentData = currentData.copy(
            followedSeries = Following.unfollow(currentData.followedSeries, series.tmdbId),
        )
        val updated = profiles.map { profile ->
            when (profile.id) {
                current.id -> profile.copy(data = nextCurrentData)
                targetId -> profile.copy(
                    data = profile.data.copy(
                        followedSeries = if (Following.isFollowed(profile.data.followedSeries, series.tmdbId)) {
                            profile.data.followedSeries
                        } else {
                            profile.data.followedSeries + series
                        },
                    ),
                )
                else -> profile
            }
        }
        return MoveWatchItemResult(
            profiles = updated,
            activeProfileId = current.id,
            nextCurrentData = nextCurrentData,
        )
    }

    /** Moves a followed YouTube [channel] from the active profile to [targetId]. */
    fun moveFollowedYouTubeChannel(
        profiles: List<UserProfile>,
        activeId: String?,
        currentData: ProfileData,
        channel: FollowedYouTubeChannel,
        targetId: String,
    ): MoveWatchItemResult? {
        val current = active(profiles, activeId) ?: return null
        if (current.id == targetId || profiles.none { it.id == targetId }) return null
        val nextCurrentData = currentData.copy(
            followedYouTubeChannels = YouTubeChannels.unfollow(currentData.followedYouTubeChannels, channel.channelId),
        )
        val updated = profiles.map { profile ->
            when (profile.id) {
                current.id -> profile.copy(data = nextCurrentData)
                targetId -> profile.copy(
                    data = profile.data.copy(
                        followedYouTubeChannels = YouTubeChannels.follow(profile.data.followedYouTubeChannels, channel),
                    ),
                )
                else -> profile
            }
        }
        return MoveWatchItemResult(
            profiles = updated,
            activeProfileId = current.id,
            nextCurrentData = nextCurrentData,
        )
    }

    /** Hides [item] from the active profile's recommendations and saves it to [targetId]'s Watch later. */
    fun moveRecommendation(
        profiles: List<UserProfile>,
        activeId: String?,
        currentData: ProfileData,
        item: RecommendedTitle,
        targetId: String,
        nowMillis: Long,
    ): MoveWatchItemResult? {
        val current = active(profiles, activeId) ?: return null
        if (current.id == targetId || profiles.none { it.id == targetId }) return null
        val hideKeys = Recommendations.hideKeys(item)
        val nextCurrentData = currentData.copy(
            hiddenRecommendations = currentData.hiddenRecommendations + hideKeys,
        )
        val laterItem = WatchLater.from(item)
        val updated = profiles.map { profile ->
            when (profile.id) {
                current.id -> profile.copy(data = nextCurrentData)
                targetId -> profile.copy(
                    data = profile.data.copy(
                        watchLater = WatchLater.save(profile.data.watchLater, laterItem, nowMillis),
                        hiddenRecommendations = profile.data.hiddenRecommendations - hideKeys,
                    ),
                )
                else -> profile
            }
        }
        return MoveWatchItemResult(
            profiles = updated,
            activeProfileId = current.id,
            nextCurrentData = nextCurrentData,
        )
    }

    /** Moves a followed [sport] from the active profile to [targetId], carrying cached league events. */
    fun moveFollowedSport(
        profiles: List<UserProfile>,
        activeId: String?,
        currentData: ProfileData,
        sport: FollowedSport,
        targetId: String,
    ): MoveWatchItemResult? {
        val current = active(profiles, activeId) ?: return null
        if (current.id == targetId || profiles.none { it.id == targetId }) return null
        val nextCurrentData = currentData.copy(
            followedSports = Sports.unfollow(currentData.followedSports, sport.key),
        )
        val leagueEvents = currentData.cachedSportEvents.filter { it.leagueId == sport.leagueId }
        val sourceCheckedAt = currentData.sportsCheckedAtMillis[sport.leagueId]
        val updated = profiles.map { profile ->
            when (profile.id) {
                current.id -> profile.copy(data = nextCurrentData)
                targetId -> {
                    val targetCheckedAt = profile.data.sportsCheckedAtMillis[sport.leagueId] ?: 0L
                    val shouldCopyEvents = leagueEvents.isNotEmpty() &&
                        (profile.data.cachedSportEvents.none { it.leagueId == sport.leagueId } || (sourceCheckedAt ?: 0L) > targetCheckedAt)
                    val nextEvents = if (shouldCopyEvents) {
                        profile.data.cachedSportEvents.filterNot { it.leagueId == sport.leagueId } + leagueEvents
                    } else {
                        profile.data.cachedSportEvents
                    }
                    val nextCheckedAt = if (shouldCopyEvents && sourceCheckedAt != null) {
                        profile.data.sportsCheckedAtMillis + (sport.leagueId to sourceCheckedAt)
                    } else {
                        profile.data.sportsCheckedAtMillis
                    }
                    profile.copy(
                        data = profile.data.copy(
                            followedSports = if (Sports.isFollowed(profile.data.followedSports, sport.key)) {
                                profile.data.followedSports
                            } else {
                                profile.data.followedSports + sport
                            },
                            cachedSportEvents = nextEvents,
                            sportsCheckedAtMillis = nextCheckedAt,
                        ),
                    )
                }
                else -> profile
            }
        }
        return MoveWatchItemResult(
            profiles = updated,
            activeProfileId = current.id,
            nextCurrentData = nextCurrentData,
        )
    }
}
