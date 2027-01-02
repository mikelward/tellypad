package tv.tellypad.core

/** A portable settings bundle stored in the cloud with whole-bundle and per-field timestamps. */
data class CloudSettings(
    val bundle: SettingsBundle,
    val updatedAtMillis: Long,
    val fieldUpdatedAt: Map<String, Long> = bundle.fieldUpdatedAt.orEmpty(),
)

/** Outcome of comparing local portable settings against a remote cloud copy. */
sealed interface SyncDecision {
    /** Local and remote already match (or neither has anything to sync yet). */
    data object NoChange : SyncDecision

    /** Remote needs the resolved state; local already has it (just record timestamps if needed). */
    data class Push(
        val bundle: SettingsBundle,
        val updatedAtMillis: Long,
        val fieldUpdatedAt: Map<String, Long> = emptyMap(),
    ) : SyncDecision

    /** Local needs the remote state; remote already has it. */
    data class Pull(
        val bundle: SettingsBundle,
        val updatedAtMillis: Long,
        val fieldUpdatedAt: Map<String, Long> = emptyMap(),
    ) : SyncDecision

    /** Both local and remote contributed winning fields: write merged state to cloud and apply locally. */
    data class Merge(
        val bundle: SettingsBundle,
        val updatedAtMillis: Long,
        val fieldUpdatedAt: Map<String, Long> = emptyMap(),
    ) : SyncDecision
}

/**
 * Pure conflict-resolution rules for syncing portable settings across TVs.
 *
 * Uses per-field last-write-wins on [fieldUpdatedAt]:
 * - Enabling sync on a second device pulls every cloud setting the second device hasn't touched,
 *   even if the second device changed a different setting before signing in.
 * - Independent edits on two devices (including different media servers under `mediaServers`)
 *   merge cleanly instead of one whole bundle overwriting the other.
 * - Conflicting `shownApps` / `hiddenApps` entries are resolved by their timestamps before
 *   normalization so a newer hide beats an older show.
 * - Each thing followed has its own timestamp, kept after it's unfollowed so that other TVs unfollow
 *   it too. Following something on one TV never drops what another follows.
 * - When neither side has a timestamp for a field, a configured value wins over an unset/default
 *   one (so pre-sync keys aren't erased); equal timestamps with differing configured values prefer
 *   the remote (cloud) value.
 * - Legacy bundles without [fieldUpdatedAt] seed timestamps only for non-default configured fields,
 *   so untouched defaults never overwrite another device's configured settings.
 */
object SettingsSync {
    private val defaultBundle = SettingsBundle(
        searchesTitles = true,
        notMyServices = emptySet(),
        serviceOrder = emptyList(),
        myChannels = emptySet(),
        myPlans = emptySet(),
        homeOrder = HomeLayout.SYNCED_SECTIONS,
        hiddenSections = emptySet(),
        appSort = AppSort.MOST_USED,
        mediaServers = emptyMap(),
        localTuners = emptyMap(),
        checksForUpdates = true,
        regionBadgeStyle = RegionBadgeStyle.ICON,
        gameTitleStyle = GameTitleStyle.AUTO,
        shownApps = emptySet(),
        hiddenApps = emptySet(),
        openingRows = false,
        showShorts = true,
        hideScrolledVideos = true,
        hideScrolledMode = HideScrolledMode.WHEN_YOU_LEAVE,
        tmdbRecommendations = false,
        follows = emptyMap(),
        favoriteChannels = emptyList(),
        profiles = emptyList(),
    )

    private const val FOLLOW_PREFIX = "follows."
    private const val PROFILE_FOLLOW_PREFIX = "profiles."
    private const val PROFILE_FOLLOW_INFIX = ".follows."

    /** How many unfollowed things to remember, the latest first, so that the synced copy doesn't grow forever. */
    const val MAX_UNFOLLOWED = 200

    private val mediaServerFieldKeys = MediaServerKind.entries.associateWith { "mediaServers.${it.name}" }
    private val localTunerFieldKeys = LocalTunerKind.entries.associateWith { "localTuners.${it.name}" }
    private val validTimestampKeys = SettingsBundle.KNOWN_SETTING_KEYS + mediaServerFieldKeys.values + localTunerFieldKeys.values

    /** Per-server timestamp key inside `fieldUpdatedAt` for [kind]. */
    fun mediaServerFieldKey(kind: MediaServerKind): String = mediaServerFieldKeys.getValue(kind)

    /** Per-tuner timestamp key inside `fieldUpdatedAt` for [kind]. */
    fun localTunerFieldKey(kind: LocalTunerKind): String = localTunerFieldKeys.getValue(kind)

    /** The timestamp key inside `fieldUpdatedAt` for the followed thing with this [SyncedFollow.key]. */
    fun followFieldKey(key: String): String = FOLLOW_PREFIX + key

    private val PROFILE_SETTING_FIELDS = setOf(
        "name",
        "colorIndex",
        "ageRange",
        "dock",
        "homeOrder",
        "hiddenSections",
        "appSort",
        "shownApps",
        "hiddenApps",
        "favoriteChannels",
        "youtubePlaylistId",
    )

    /** The timestamp key inside `fieldUpdatedAt` for household profile [profileId] membership. */
    fun profileFieldKey(profileId: String): String = "$PROFILE_FOLLOW_PREFIX$profileId"

    /** The timestamp key inside `fieldUpdatedAt` for [field] of household profile [profileId]. */
    fun profileSettingFieldKey(profileId: String, field: String): String =
        "$PROFILE_FOLLOW_PREFIX$profileId.$field"

    /** The timestamp key inside `fieldUpdatedAt` for [key] followed inside household profile [profileId]. */
    fun profileFollowFieldKey(profileId: String, key: String): String =
        "$PROFILE_FOLLOW_PREFIX$profileId$PROFILE_FOLLOW_INFIX$key"

    private fun isProfileFollowFieldKey(field: String): Boolean =
        field.startsWith(PROFILE_FOLLOW_PREFIX) && field.contains(PROFILE_FOLLOW_INFIX)

    private fun isProfileSettingFieldKey(field: String): Boolean {
        if (!field.startsWith(PROFILE_FOLLOW_PREFIX) || field.contains(PROFILE_FOLLOW_INFIX)) return false
        val rest = field.removePrefix(PROFILE_FOLLOW_PREFIX)
        val dot = rest.lastIndexOf('.')
        return dot > 0 && rest.substring(dot + 1) in PROFILE_SETTING_FIELDS
    }

    private fun isProfileFieldKey(field: String): Boolean =
        field.startsWith(PROFILE_FOLLOW_PREFIX) &&
            !field.contains(PROFILE_FOLLOW_INFIX) &&
            !isProfileSettingFieldKey(field) &&
            field.length > PROFILE_FOLLOW_PREFIX.length

    fun reconcile(
        local: SettingsBundle,
        localUpdatedAtMillis: Long,
        remote: CloudSettings?,
        nowMillis: Long,
        localFieldUpdatedAt: Map<String, Long> = emptyMap(),
    ): SyncDecision {
        val cleanLocal = local.normalized().copy(fieldUpdatedAt = null)
        val localStamps = effectiveTimestamps(cleanLocal, localFieldUpdatedAt, localUpdatedAtMillis)
        if (remote == null) {
            if (localUpdatedAtMillis <= 0L && localStamps.isEmpty() && !hasConfiguredValues(cleanLocal)) {
                return SyncDecision.NoChange
            }
            val stamp = if (localUpdatedAtMillis > 0L) localUpdatedAtMillis else nowMillis.coerceAtLeast(1L)
            val seededStamps = buildMap {
                putAll(localStamps)
                configuredFields(cleanLocal).forEach { field ->
                    if ((this[field] ?: 0L) <= 0L) put(field, stamp)
                }
            }
            val topStamp = maxOf(stamp, seededStamps.values.maxOrNull() ?: 0L)
            return SyncDecision.Push(cleanLocal, topStamp, seededStamps)
        }

        val cleanRemote = remote.bundle.normalized().copy(fieldUpdatedAt = null)
        val remoteStamps = effectiveTimestamps(cleanRemote, remote.fieldUpdatedAt, remote.updatedAtMillis)

        if (localUpdatedAtMillis == remote.updatedAtMillis &&
            sameContent(cleanLocal, cleanRemote) &&
            localStamps == remoteStamps
        ) {
            return SyncDecision.NoChange
        }

        val localConfigured = configuredFields(cleanLocal)
        val remoteConfigured = configuredFields(cleanRemote)
        val fallbackStamp = maxOf(nowMillis, localUpdatedAtMillis, remote.updatedAtMillis).coerceAtLeast(1L)

        val mergedStamps = LinkedHashMap<String, Long>()
        val present = LinkedHashSet<String>()

        fun <T> mergeField(
            field: String,
            localVal: T,
            remoteVal: T,
            localPresent: Boolean,
            remotePresent: Boolean,
        ): T {
            val lt = localStamps[field] ?: 0L
            val rt = remoteStamps[field] ?: 0L
            return when {
                lt > rt -> {
                    mergedStamps[field] = lt
                    if (localPresent || localVal != null) present += field
                    localVal
                }
                rt > lt -> {
                    mergedStamps[field] = rt
                    if (remotePresent || remoteVal != null) present += field
                    remoteVal
                }
                else -> {
                    if (rt == 0L && field in localConfigured && field !in remoteConfigured) {
                        // Neither side has a timestamp, and only local has a configured (pre-sync) value:
                        // keep local and stamp it so an explicit null in cloud doesn't erase pre-sync data.
                        mergedStamps[field] = fallbackStamp
                        if (localPresent || localVal != null) present += field
                        localVal
                    } else {
                        if (rt > 0L) mergedStamps[field] = rt
                        val useRemote = remotePresent || remoteVal != null || localVal == null
                        if (useRemote) {
                            if (remotePresent || remoteVal != null) present += field
                            remoteVal
                        } else {
                            present += field
                            localVal
                        }
                    }
                }
            }
        }

        // Merge mediaServers independently per MediaServerKind so editing one server never drops another.
        val mergedServers = buildMap<MediaServerKind, MediaServerConfig> {
            MediaServerKind.entries.forEach { kind ->
                val field = mediaServerFieldKey(kind)
                val localCfg = cleanLocal.mediaServers?.get(kind)
                val remoteCfg = cleanRemote.mediaServers?.get(kind)
                val lt = localStamps[field] ?: 0L
                val rt = remoteStamps[field] ?: 0L
                val chosen = when {
                    lt > rt -> {
                        mergedStamps[field] = lt
                        localCfg
                    }
                    rt > lt -> {
                        mergedStamps[field] = rt
                        remoteCfg
                    }
                    rt == 0L && localCfg != null && remoteCfg == null -> {
                        mergedStamps[field] = fallbackStamp
                        localCfg
                    }
                    else -> {
                        if (rt > 0L) {
                            mergedStamps[field] = rt
                            remoteCfg
                        } else {
                            remoteCfg ?: localCfg
                        }
                    }
                }
                if (chosen != null) put(kind, chosen)
            }
        }
        val mergedMediaServers: Map<MediaServerKind, MediaServerConfig>? = when {
            mergedServers.isNotEmpty() -> {
                present += "mediaServers"
                mergedServers
            }
            cleanRemote.mediaServers != null -> {
                present += "mediaServers"
                emptyMap()
            }
            "mediaServers" in cleanRemote.presentFields -> {
                present += "mediaServers"
                null
            }
            cleanLocal.mediaServers != null -> {
                present += "mediaServers"
                emptyMap()
            }
            else -> null
        }

        // Merge localTuners independently per LocalTunerKind so editing one tuner never drops another.
        val mergedTuners = buildMap<LocalTunerKind, LocalTunerConfig> {
            LocalTunerKind.entries.forEach { kind ->
                val field = localTunerFieldKey(kind)
                val localCfg = cleanLocal.localTuners?.get(kind)
                val remoteCfg = cleanRemote.localTuners?.get(kind)
                val lt = localStamps[field] ?: 0L
                val rt = remoteStamps[field] ?: 0L
                val chosen = when {
                    lt > rt -> {
                        mergedStamps[field] = lt
                        localCfg
                    }
                    rt > lt -> {
                        mergedStamps[field] = rt
                        remoteCfg
                    }
                    rt == 0L && localCfg != null && remoteCfg == null -> {
                        mergedStamps[field] = fallbackStamp
                        localCfg
                    }
                    else -> {
                        if (rt > 0L) {
                            mergedStamps[field] = rt
                            remoteCfg
                        } else {
                            remoteCfg ?: localCfg
                        }
                    }
                }
                if (chosen != null) put(kind, chosen)
            }
        }
        val mergedLocalTuners: Map<LocalTunerKind, LocalTunerConfig>? = when {
            mergedTuners.isNotEmpty() -> {
                present += "localTuners"
                mergedTuners
            }
            cleanRemote.localTuners != null -> {
                present += "localTuners"
                emptyMap()
            }
            "localTuners" in cleanRemote.presentFields -> {
                present += "localTuners"
                null
            }
            cleanLocal.localTuners != null -> {
                present += "localTuners"
                emptyMap()
            }
            else -> null
        }

        // Merge what's followed one by one, so following something on one TV never drops what another follows.
        val mergedFollows = LinkedHashMap<String, SyncedFollow>()
        val followFields = (localStamps.keys + remoteStamps.keys).filter { it.startsWith(FOLLOW_PREFIX) }.map { it.removePrefix(FOLLOW_PREFIX) }
        (cleanRemote.follows.orEmpty().keys + cleanLocal.follows.orEmpty().keys + followFields).forEach { key ->
            val field = followFieldKey(key)
            val localFollow = cleanLocal.follows?.get(key)
            val remoteFollow = cleanRemote.follows?.get(key)
            val lt = localStamps[field] ?: 0L
            val rt = remoteStamps[field] ?: 0L
            val chosen = when {
                lt > rt -> localFollow
                rt > 0L -> remoteFollow
                else -> remoteFollow ?: localFollow
            }
            mergedStamps[field] = maxOf(lt, rt).takeIf { it > 0L } ?: fallbackStamp
            if (chosen != null) mergedFollows[key] = chosen
        }
        mergedStamps.filterKeys { it.startsWith(FOLLOW_PREFIX) && it.removePrefix(FOLLOW_PREFIX) !in mergedFollows }
            .entries.sortedByDescending { it.value }.drop(MAX_UNFOLLOWED).map { it.key }.forEach(mergedStamps::remove)
        val hasFollows = cleanLocal.follows != null || cleanRemote.follows != null
        if (hasFollows) present += "follows"

        val mergedFavorites = if (
            (localStamps["favoriteChannels"] ?: 0L) == 0L &&
            !cleanLocal.favoriteChannels.isNullOrEmpty() &&
            !cleanRemote.favoriteChannels.orEmpty().containsAll(cleanLocal.favoriteChannels)
        ) {
            // This TV's were chosen before favorites synced, so it can't be told which are newer: keep both.
            mergedStamps["favoriteChannels"] = maxOf(fallbackStamp, (remoteStamps["favoriteChannels"] ?: 0L) + 1L)
            present += "favoriteChannels"
            (cleanRemote.favoriteChannels.orEmpty() + cleanLocal.favoriteChannels).distinct()
        } else {
            mergeField("favoriteChannels", cleanLocal.favoriteChannels, cleanRemote.favoriteChannels, "favoriteChannels" in cleanLocal.presentFields, "favoriteChannels" in cleanRemote.presentFields)
        }

        var mergedShownApps = mergeField(
            "shownApps",
            cleanLocal.shownApps,
            cleanRemote.shownApps,
            "shownApps" in cleanLocal.presentFields,
            "shownApps" in cleanRemote.presentFields,
        )
        var mergedHiddenApps = mergeField(
            "hiddenApps",
            cleanLocal.hiddenApps,
            cleanRemote.hiddenApps,
            "hiddenApps" in cleanLocal.presentFields,
            "hiddenApps" in cleanRemote.presentFields,
        )
        // Resolve overlapping shown/hidden visibility choices using their timestamps before normalized()
        // strips overlap from hiddenApps unconditionally.
        val visibilityOverlap = mergedShownApps.orEmpty() intersect mergedHiddenApps.orEmpty()
        if (visibilityOverlap.isNotEmpty()) {
            val shownTs = mergedStamps["shownApps"] ?: 0L
            val hiddenTs = mergedStamps["hiddenApps"] ?: 0L
            val hiddenFromRemote = (remoteStamps["hiddenApps"] ?: 0L) >= (localStamps["hiddenApps"] ?: 0L)
            val shownFromRemote = (remoteStamps["shownApps"] ?: 0L) >= (localStamps["shownApps"] ?: 0L)
            if (hiddenTs > shownTs || (hiddenTs == shownTs && hiddenFromRemote && !shownFromRemote)) {
                mergedShownApps = mergedShownApps?.minus(visibilityOverlap)
            } else {
                mergedHiddenApps = mergedHiddenApps?.minus(visibilityOverlap)
            }
        }

        val hasProfiles = cleanLocal.profiles != null || cleanRemote.profiles != null
        val mergedProfiles: List<SyncedProfile>? = if (!hasProfiles) {
            null
        } else {
            present += "profiles"
            val localProfilesById = cleanLocal.profiles.orEmpty().associateBy { it.id }
            val remoteProfilesById = cleanRemote.profiles.orEmpty().associateBy { it.id }
            val tombstoneProfileIds = (localStamps.keys + remoteStamps.keys)
                .filter(::isProfileFieldKey)
                .map { it.removePrefix(PROFILE_FOLLOW_PREFIX) }
            val allProfileIds = (
                cleanRemote.profiles.orEmpty().map { it.id } +
                    cleanLocal.profiles.orEmpty().map { it.id } +
                    tombstoneProfileIds
                ).distinct()
            val chosenProfiles = buildList {
                allProfileIds.forEach { pid ->
                    val field = profileFieldKey(pid)
                    val localProfile = localProfilesById[pid]
                    val remoteProfile = remoteProfilesById[pid]
                    val lt = localStamps[field] ?: 0L
                    val rt = remoteStamps[field] ?: 0L
                    val chosen = when {
                        lt > rt -> localProfile
                        rt > 0L -> remoteProfile
                        else -> remoteProfile ?: localProfile
                    }
                    mergedStamps[field] = maxOf(lt, rt).takeIf { it > 0L } ?: fallbackStamp
                    if (chosen != null) add(chosen)
                }
            }.let { kept ->
                if (kept.isNotEmpty()) {
                    kept
                } else {
                    // Concurrent deletions on two TVs can tombstone every remaining profile; pick one
                    // deterministic shared survivor so both TVs converge instead of diverging.
                    val candidates = (cleanRemote.profiles.orEmpty() + cleanLocal.profiles.orEmpty()).distinctBy { it.id }
                    val survivor = candidates.minWithOrNull(
                        compareBy<SyncedProfile>({ mergedStamps[profileFieldKey(it.id)] ?: Long.MAX_VALUE }, { it.id }),
                    )
                    if (survivor != null) {
                        val field = profileFieldKey(survivor.id)
                        mergedStamps[field] = maxOf(fallbackStamp, (mergedStamps[field] ?: 0L) + 1L)
                        listOf(survivor)
                    } else {
                        emptyList()
                    }
                }
            }
            val activeProfileIds = chosenProfiles.mapTo(HashSet()) { it.id }
            val primaryId = chosenProfiles.firstOrNull()?.id
            val localSingleUser = cleanLocal.profiles.isNullOrEmpty()
            val remoteSingleUser = cleanRemote.profiles.isNullOrEmpty()
            val mergedList = chosenProfiles.map { baseProfile ->
                val pid = baseProfile.id
                val localProfile = localProfilesById[pid]
                val remoteProfile = remoteProfilesById[pid]
                val profileStamp = mergedStamps[profileFieldKey(pid)] ?: fallbackStamp
                fun <T> mergeProfileSetting(fieldName: String, localVal: T, remoteVal: T, fallbackVal: T): T {
                    val key = profileSettingFieldKey(pid, fieldName)
                    if (localProfile != null && remoteProfile != null) {
                        val lt = localStamps[key] ?: localStamps[profileFieldKey(pid)] ?: 0L
                        val rt = remoteStamps[key] ?: remoteStamps[profileFieldKey(pid)] ?: 0L
                        return when {
                            lt > rt -> {
                                mergedStamps[key] = lt
                                localVal
                            }
                            rt > 0L -> {
                                mergedStamps[key] = rt
                                remoteVal
                            }
                            else -> {
                                mergedStamps[key] = maxOf(lt, rt).takeIf { it > 0L } ?: profileStamp
                                remoteVal
                            }
                        }
                    }
                    val existingTs = maxOf(localStamps[key] ?: 0L, remoteStamps[key] ?: 0L)
                    mergedStamps[key] = existingTs.takeIf { it > 0L } ?: profileStamp
                    return fallbackVal
                }

                val mergedName = mergeProfileSetting("name", localProfile?.name ?: baseProfile.name, remoteProfile?.name ?: baseProfile.name, baseProfile.name)
                val mergedColor = mergeProfileSetting("colorIndex", localProfile?.colorIndex ?: baseProfile.colorIndex, remoteProfile?.colorIndex ?: baseProfile.colorIndex, baseProfile.colorIndex)
                val mergedAgeRange = mergeProfileSetting("ageRange", localProfile?.ageRange ?: baseProfile.ageRange, remoteProfile?.ageRange ?: baseProfile.ageRange, baseProfile.ageRange)
                val mergedDock = mergeProfileSetting("dock", localProfile?.dock, remoteProfile?.dock, baseProfile.dock)
                val mergedHomeOrder = mergeProfileSetting("homeOrder", localProfile?.homeOrder ?: baseProfile.homeOrder, remoteProfile?.homeOrder ?: baseProfile.homeOrder, baseProfile.homeOrder)
                val mergedHiddenSections = mergeProfileSetting("hiddenSections", localProfile?.hiddenSections ?: baseProfile.hiddenSections, remoteProfile?.hiddenSections ?: baseProfile.hiddenSections, baseProfile.hiddenSections)
                val mergedAppSort = mergeProfileSetting("appSort", localProfile?.appSort ?: baseProfile.appSort, remoteProfile?.appSort ?: baseProfile.appSort, baseProfile.appSort)
                var mergedProfileShown = mergeProfileSetting("shownApps", localProfile?.shownApps ?: baseProfile.shownApps, remoteProfile?.shownApps ?: baseProfile.shownApps, baseProfile.shownApps)
                var mergedProfileHidden = mergeProfileSetting("hiddenApps", localProfile?.hiddenApps ?: baseProfile.hiddenApps, remoteProfile?.hiddenApps ?: baseProfile.hiddenApps, baseProfile.hiddenApps)
                val profileVisibilityOverlap = mergedProfileShown intersect mergedProfileHidden
                if (profileVisibilityOverlap.isNotEmpty()) {
                    val shownKey = profileSettingFieldKey(pid, "shownApps")
                    val hiddenKey = profileSettingFieldKey(pid, "hiddenApps")
                    val shownTs = mergedStamps[shownKey] ?: 0L
                    val hiddenTs = mergedStamps[hiddenKey] ?: 0L
                    val hiddenFromRemote = (remoteStamps[hiddenKey] ?: 0L) >= (localStamps[hiddenKey] ?: 0L)
                    val shownFromRemote = (remoteStamps[shownKey] ?: 0L) >= (localStamps[shownKey] ?: 0L)
                    if (hiddenTs > shownTs || (hiddenTs == shownTs && hiddenFromRemote && !shownFromRemote)) {
                        mergedProfileShown = mergedProfileShown - profileVisibilityOverlap
                    } else {
                        mergedProfileHidden = mergedProfileHidden - profileVisibilityOverlap
                    }
                }

                val prefix = "$PROFILE_FOLLOW_PREFIX$pid$PROFILE_FOLLOW_INFIX"
                val adoptLocalSingleUser = pid == primaryId && localSingleUser
                val adoptRemoteSingleUser = pid == primaryId && remoteSingleUser
                val favKey = profileSettingFieldKey(pid, "favoriteChannels")
                val localFavs = when {
                    adoptLocalSingleUser -> cleanLocal.favoriteChannels.orEmpty()
                    localProfile != null -> localProfile.favoriteChannels.ifEmpty {
                        if (pid == primaryId && cleanLocal.profiles.orEmpty().all { it.favoriteChannels.isEmpty() }) {
                            cleanLocal.favoriteChannels.orEmpty()
                        } else {
                            emptyList()
                        }
                    }
                    else -> emptyList()
                }
                val remoteFavs = when {
                    adoptRemoteSingleUser -> cleanRemote.favoriteChannels.orEmpty()
                    remoteProfile != null -> remoteProfile.favoriteChannels.ifEmpty {
                        if (pid == primaryId && cleanRemote.profiles.orEmpty().all { it.favoriteChannels.isEmpty() }) {
                            cleanRemote.favoriteChannels.orEmpty()
                        } else {
                            emptyList()
                        }
                    }
                    else -> emptyList()
                }
                val mergedProfileFavorites = if (localProfile != null || adoptLocalSingleUser) {
                    if (remoteProfile != null || adoptRemoteSingleUser) {
                        val lt = localStamps[favKey]
                            ?: if (adoptLocalSingleUser) (localStamps["favoriteChannels"] ?: 0L) else (localStamps[profileFieldKey(pid)] ?: 0L)
                        val rt = remoteStamps[favKey]
                            ?: if (adoptRemoteSingleUser) (remoteStamps["favoriteChannels"] ?: 0L) else (remoteStamps[profileFieldKey(pid)] ?: 0L)
                        when {
                            lt == 0L && localFavs.isNotEmpty() && !remoteFavs.containsAll(localFavs) -> {
                                mergedStamps[favKey] = maxOf(fallbackStamp, rt + 1L)
                                (remoteFavs + localFavs).distinct()
                            }
                            lt > rt -> {
                                mergedStamps[favKey] = lt
                                localFavs
                            }
                            rt > 0L -> {
                                mergedStamps[favKey] = rt
                                remoteFavs
                            }
                            else -> {
                                mergedStamps[favKey] = maxOf(lt, rt).takeIf { it > 0L } ?: profileStamp
                                remoteFavs.ifEmpty { localFavs }
                            }
                        }
                    } else {
                        val existingTs = maxOf(localStamps[favKey] ?: 0L, remoteStamps[favKey] ?: 0L)
                        mergedStamps[favKey] = existingTs.takeIf { it > 0L } ?: profileStamp
                        localFavs
                    }
                } else {
                    val existingTs = maxOf(localStamps[favKey] ?: 0L, remoteStamps[favKey] ?: 0L)
                    mergedStamps[favKey] = existingTs.takeIf { it > 0L } ?: profileStamp
                    remoteFavs
                }
                val ytKey = profileSettingFieldKey(pid, "youtubePlaylistId")
                val localPlaylist = when {
                    adoptLocalSingleUser -> cleanLocal.youtubePlaylistId
                    localProfile != null -> localProfile.youtubePlaylistId ?: if (
                        pid == primaryId && cleanLocal.profiles.orEmpty().all { it.youtubePlaylistId == null }
                    ) {
                        cleanLocal.youtubePlaylistId
                    } else {
                        null
                    }
                    else -> null
                }
                val remotePlaylist = when {
                    adoptRemoteSingleUser -> cleanRemote.youtubePlaylistId
                    remoteProfile != null -> remoteProfile.youtubePlaylistId ?: if (
                        pid == primaryId && cleanRemote.profiles.orEmpty().all { it.youtubePlaylistId == null }
                    ) {
                        cleanRemote.youtubePlaylistId
                    } else {
                        null
                    }
                    else -> null
                }
                val mergedProfilePlaylist = if (localProfile != null || adoptLocalSingleUser) {
                    if (remoteProfile != null || adoptRemoteSingleUser) {
                        val lt = localStamps[ytKey]
                            ?: if (adoptLocalSingleUser) (localStamps["youtubePlaylistId"] ?: 0L) else 0L
                        val rt = remoteStamps[ytKey]
                            ?: if (adoptRemoteSingleUser) (remoteStamps["youtubePlaylistId"] ?: 0L) else 0L
                        when {
                            lt > rt -> {
                                mergedStamps[ytKey] = lt
                                localPlaylist
                            }
                            rt > lt -> {
                                mergedStamps[ytKey] = rt
                                remotePlaylist
                            }
                            rt == 0L && localPlaylist != null && remotePlaylist == null -> {
                                mergedStamps[ytKey] = fallbackStamp
                                localPlaylist
                            }
                            rt == 0L && remotePlaylist != null && localPlaylist == null -> {
                                mergedStamps[ytKey] = fallbackStamp
                                remotePlaylist
                            }
                            else -> {
                                if (rt > 0L) mergedStamps[ytKey] = rt
                                remotePlaylist ?: localPlaylist
                            }
                        }
                    } else {
                        val existingTs = localStamps[ytKey]
                            ?: if (adoptLocalSingleUser) (localStamps["youtubePlaylistId"] ?: 0L) else 0L
                        if (existingTs > 0L) {
                            mergedStamps[ytKey] = existingTs
                        } else if (localPlaylist != null) {
                            mergedStamps[ytKey] = profileStamp
                        }
                        localPlaylist
                    }
                } else {
                    val existingTs = remoteStamps[ytKey]
                        ?: if (adoptRemoteSingleUser) (remoteStamps["youtubePlaylistId"] ?: 0L) else 0L
                    if (existingTs > 0L) {
                        mergedStamps[ytKey] = existingTs
                    } else if (remotePlaylist != null) {
                        mergedStamps[ytKey] = profileStamp
                    }
                    remotePlaylist
                }
                val localFollows = if (adoptLocalSingleUser) {
                    cleanLocal.follows.orEmpty()
                } else {
                    localProfile?.follows.orEmpty()
                }
                val remoteFollows = if (adoptRemoteSingleUser) {
                    cleanRemote.follows.orEmpty()
                } else {
                    remoteProfile?.follows.orEmpty()
                }
                val stampedKeys = buildSet {
                    (localStamps.keys + remoteStamps.keys)
                        .filter { it.startsWith(prefix) }
                        .mapTo(this) { it.removePrefix(prefix) }
                    if (adoptLocalSingleUser) {
                        localStamps.keys.filter { it.startsWith(FOLLOW_PREFIX) }
                            .mapTo(this) { it.removePrefix(FOLLOW_PREFIX) }
                    }
                    if (adoptRemoteSingleUser) {
                        remoteStamps.keys.filter { it.startsWith(FOLLOW_PREFIX) }
                            .mapTo(this) { it.removePrefix(FOLLOW_PREFIX) }
                    }
                }
                val mergedProfileFollows = LinkedHashMap<String, SyncedFollow>()
                (remoteFollows.keys + localFollows.keys + stampedKeys).forEach { key ->
                    val field = profileFollowFieldKey(pid, key)
                    val localFollow = localFollows[key]
                    val remoteFollow = remoteFollows[key]
                    val lt = localStamps[field]
                        ?: if (adoptLocalSingleUser) (localStamps[followFieldKey(key)] ?: 0L) else 0L
                    val rt = remoteStamps[field]
                        ?: if (adoptRemoteSingleUser) (remoteStamps[followFieldKey(key)] ?: 0L) else 0L
                    val chosen = when {
                        lt > rt -> localFollow
                        rt > 0L -> remoteFollow
                        else -> remoteFollow ?: localFollow
                    }
                    mergedStamps[field] = maxOf(lt, rt).takeIf { it > 0L } ?: fallbackStamp
                    if (chosen != null) mergedProfileFollows[key] = chosen
                }
                mergedStamps.filterKeys { it.startsWith(prefix) && it.removePrefix(prefix) !in mergedProfileFollows }
                    .entries.sortedByDescending { it.value }.drop(MAX_UNFOLLOWED).map { it.key }.forEach(mergedStamps::remove)
                baseProfile.copy(
                    name = mergedName,
                    colorIndex = mergedColor,
                    ageRange = mergedAgeRange,
                    dock = mergedDock,
                    homeOrder = mergedHomeOrder,
                    hiddenSections = mergedHiddenSections,
                    appSort = mergedAppSort,
                    shownApps = mergedProfileShown,
                    hiddenApps = mergedProfileHidden,
                    follows = mergedProfileFollows,
                    favoriteChannels = mergedProfileFavorites,
                    youtubePlaylistId = mergedProfilePlaylist,
                )
            }
            mergedStamps.filterKeys { isProfileFieldKey(it) && it.removePrefix(PROFILE_FOLLOW_PREFIX) !in activeProfileIds }
                .entries.sortedByDescending { it.value }.drop(MAX_UNFOLLOWED).map { it.key }.forEach(mergedStamps::remove)
            mergedStamps.keys.filter { key ->
                (isProfileFollowFieldKey(key) &&
                    key.removePrefix(PROFILE_FOLLOW_PREFIX).substringBefore(PROFILE_FOLLOW_INFIX) !in activeProfileIds) ||
                    (isProfileSettingFieldKey(key) &&
                        key.removePrefix(PROFILE_FOLLOW_PREFIX).substringBeforeLast('.') !in activeProfileIds)
            }.forEach(mergedStamps::remove)
            mergedList
        }

        val finalFavorites = if (!mergedProfiles.isNullOrEmpty()) {
            present += "favoriteChannels"
            val primaryFavKey = profileSettingFieldKey(mergedProfiles.first().id, "favoriteChannels")
            val primaryFavTs = mergedStamps[primaryFavKey] ?: 0L
            if (primaryFavTs > (mergedStamps["favoriteChannels"] ?: 0L)) {
                mergedStamps["favoriteChannels"] = primaryFavTs
            }
            mergedProfiles.first().favoriteChannels
        } else {
            mergedFavorites
        }

        val mergedYouTubePlaylistId = mergeField(
            "youtubePlaylistId",
            cleanLocal.youtubePlaylistId,
            cleanRemote.youtubePlaylistId,
            "youtubePlaylistId" in cleanLocal.presentFields,
            "youtubePlaylistId" in cleanRemote.presentFields,
        )
        val finalYouTubePlaylistId = if (!mergedProfiles.isNullOrEmpty()) {
            present += "youtubePlaylistId"
            val primaryYtKey = profileSettingFieldKey(mergedProfiles.first().id, "youtubePlaylistId")
            val primaryYtTs = mergedStamps[primaryYtKey] ?: 0L
            if (primaryYtTs > (mergedStamps["youtubePlaylistId"] ?: 0L)) {
                mergedStamps["youtubePlaylistId"] = primaryYtTs
            }
            mergedProfiles.first().youtubePlaylistId
        } else {
            mergedYouTubePlaylistId
        }

        val mergedHideScrolledMode = mergeField(
            "hideScrolledMode",
            cleanLocal.hideScrolledMode,
            cleanRemote.hideScrolledMode,
            "hideScrolledMode" in cleanLocal.presentFields,
            "hideScrolledMode" in cleanRemote.presentFields,
        )
        if ("hideScrolledMode" in present || mergedHideScrolledMode != null) present += "hideScrolledVideos"
        mergedStamps["hideScrolledMode"]?.let { mergedStamps["hideScrolledVideos"] = it }

        val merged = SettingsBundle(
            version = SettingsBundle.CURRENT_VERSION,
            searchesTitles = mergeField("searchesTitles", cleanLocal.searchesTitles, cleanRemote.searchesTitles, "searchesTitles" in cleanLocal.presentFields, "searchesTitles" in cleanRemote.presentFields),
            tmdbKey = mergeField("tmdbKey", cleanLocal.tmdbKey, cleanRemote.tmdbKey, "tmdbKey" in cleanLocal.presentFields, "tmdbKey" in cleanRemote.presentFields),
            omdbKey = mergeField("omdbKey", cleanLocal.omdbKey, cleanRemote.omdbKey, "omdbKey" in cleanLocal.presentFields, "omdbKey" in cleanRemote.presentFields),
            youtubeKey = mergeField("youtubeKey", cleanLocal.youtubeKey, cleanRemote.youtubeKey, "youtubeKey" in cleanLocal.presentFields, "youtubeKey" in cleanRemote.presentFields),
            streamingAvailabilityKey = mergeField("streamingAvailabilityKey", cleanLocal.streamingAvailabilityKey, cleanRemote.streamingAvailabilityKey, "streamingAvailabilityKey" in cleanLocal.presentFields, "streamingAvailabilityKey" in cleanRemote.presentFields),
            notMyServices = mergeField("notMyServices", cleanLocal.notMyServices, cleanRemote.notMyServices, "notMyServices" in cleanLocal.presentFields, "notMyServices" in cleanRemote.presentFields),
            serviceOrder = mergeField("serviceOrder", cleanLocal.serviceOrder, cleanRemote.serviceOrder, "serviceOrder" in cleanLocal.presentFields, "serviceOrder" in cleanRemote.presentFields),
            myChannels = mergeField("myChannels", cleanLocal.myChannels, cleanRemote.myChannels, "myChannels" in cleanLocal.presentFields, "myChannels" in cleanRemote.presentFields),
            myPlans = mergeField("myPlans", cleanLocal.myPlans, cleanRemote.myPlans, "myPlans" in cleanLocal.presentFields, "myPlans" in cleanRemote.presentFields),
            dock = mergeField("dock", cleanLocal.dock, cleanRemote.dock, "dock" in cleanLocal.presentFields, "dock" in cleanRemote.presentFields),
            homeOrder = mergeField("homeOrder", cleanLocal.homeOrder, cleanRemote.homeOrder, "homeOrder" in cleanLocal.presentFields, "homeOrder" in cleanRemote.presentFields),
            hiddenSections = mergeField("hiddenSections", cleanLocal.hiddenSections, cleanRemote.hiddenSections, "hiddenSections" in cleanLocal.presentFields, "hiddenSections" in cleanRemote.presentFields),
            appSort = mergeField("appSort", cleanLocal.appSort, cleanRemote.appSort, "appSort" in cleanLocal.presentFields, "appSort" in cleanRemote.presentFields),
            activeMediaServer = mergeField("activeMediaServer", cleanLocal.activeMediaServer, cleanRemote.activeMediaServer, "activeMediaServer" in cleanLocal.presentFields, "activeMediaServer" in cleanRemote.presentFields),
            mediaServers = mergedMediaServers,
            activeLocalTuner = mergeField("activeLocalTuner", cleanLocal.activeLocalTuner, cleanRemote.activeLocalTuner, "activeLocalTuner" in cleanLocal.presentFields, "activeLocalTuner" in cleanRemote.presentFields),
            localTuners = mergedLocalTuners,
            checksForUpdates = mergeField("checksForUpdates", cleanLocal.checksForUpdates, cleanRemote.checksForUpdates, "checksForUpdates" in cleanLocal.presentFields, "checksForUpdates" in cleanRemote.presentFields),
            regionBadgeStyle = mergeField("regionBadgeStyle", cleanLocal.regionBadgeStyle, cleanRemote.regionBadgeStyle, "regionBadgeStyle" in cleanLocal.presentFields, "regionBadgeStyle" in cleanRemote.presentFields),
            gameTitleStyle = mergeField("gameTitleStyle", cleanLocal.gameTitleStyle, cleanRemote.gameTitleStyle, "gameTitleStyle" in cleanLocal.presentFields, "gameTitleStyle" in cleanRemote.presentFields),
            ukListings = mergeField("ukListings", cleanLocal.ukListings, cleanRemote.ukListings, "ukListings" in cleanLocal.presentFields, "ukListings" in cleanRemote.presentFields),
            australianListings = mergeField("australianListings", cleanLocal.australianListings, cleanRemote.australianListings, "australianListings" in cleanLocal.presentFields, "australianListings" in cleanRemote.presentFields),
            moreListings = mergeField("moreListings", cleanLocal.moreListings, cleanRemote.moreListings, "moreListings" in cleanLocal.presentFields, "moreListings" in cleanRemote.presentFields),
            shownApps = mergedShownApps,
            hiddenApps = mergedHiddenApps,
            openingRows = mergeField("openingRows", cleanLocal.openingRows, cleanRemote.openingRows, "openingRows" in cleanLocal.presentFields, "openingRows" in cleanRemote.presentFields),
            showShorts = mergeField("showShorts", cleanLocal.showShorts, cleanRemote.showShorts, "showShorts" in cleanLocal.presentFields, "showShorts" in cleanRemote.presentFields),
            hideScrolledVideos = mergedHideScrolledMode?.isEnabled,
            hideScrolledMode = mergedHideScrolledMode,
            tmdbRecommendations = mergeField("tmdbRecommendations", cleanLocal.tmdbRecommendations, cleanRemote.tmdbRecommendations, "tmdbRecommendations" in cleanLocal.presentFields, "tmdbRecommendations" in cleanRemote.presentFields),
            follows = mergedFollows.takeIf { hasFollows },
            favoriteChannels = finalFavorites,
            youtubePlaylistId = finalYouTubePlaylistId,
            profiles = mergedProfiles,
            presentFields = present,
        ).normalized().copy(fieldUpdatedAt = null)

        val mergedUpdatedAt = maxOf(
            localUpdatedAtMillis.coerceAtLeast(0L),
            remote.updatedAtMillis.coerceAtLeast(0L),
            mergedStamps.values.maxOrNull() ?: 0L,
        )

        val remoteNeedsUpdate = !sameContent(cleanRemote, merged) ||
            mergedStamps.any { (field, ts) -> ts > (remoteStamps[field] ?: 0L) } ||
            mergedUpdatedAt > remote.updatedAtMillis
        val localNeedsUpdate = !sameContent(cleanLocal, merged) ||
            mergedStamps.any { (field, ts) -> ts > (localStamps[field] ?: 0L) } ||
            mergedUpdatedAt > localUpdatedAtMillis

        return when {
            remoteNeedsUpdate && localNeedsUpdate -> SyncDecision.Merge(merged, mergedUpdatedAt, mergedStamps)
            remoteNeedsUpdate -> SyncDecision.Push(merged, mergedUpdatedAt, mergedStamps)
            localNeedsUpdate -> SyncDecision.Pull(merged, mergedUpdatedAt, mergedStamps)
            else -> SyncDecision.NoChange
        }
    }

    /** Returns the portable field keys whose normalized values differ between [before] and [after]. */
    fun changedFields(before: SettingsBundle, after: SettingsBundle): Set<String> {
        val a = before.normalized()
        val b = after.normalized()
        return buildSet {
            if (a.searchesTitles != b.searchesTitles) add("searchesTitles")
            if (a.tmdbKey != b.tmdbKey) add("tmdbKey")
            if (a.omdbKey != b.omdbKey) add("omdbKey")
            if (a.youtubeKey != b.youtubeKey) add("youtubeKey")
            if (a.streamingAvailabilityKey != b.streamingAvailabilityKey) add("streamingAvailabilityKey")
            if (a.notMyServices != b.notMyServices) add("notMyServices")
            if (a.serviceOrder != b.serviceOrder) add("serviceOrder")
            if (a.myChannels != b.myChannels) add("myChannels")
            if (a.myPlans != b.myPlans) add("myPlans")
            if (a.dock != b.dock) add("dock")
            if (a.homeOrder != b.homeOrder) add("homeOrder")
            if (a.hiddenSections != b.hiddenSections) add("hiddenSections")
            if (a.appSort != b.appSort) add("appSort")
            if (a.activeMediaServer != b.activeMediaServer) add("activeMediaServer")
            MediaServerKind.entries.forEach { kind ->
                if (a.mediaServers?.get(kind) != b.mediaServers?.get(kind)) add(mediaServerFieldKey(kind))
            }
            if (a.activeLocalTuner != b.activeLocalTuner) add("activeLocalTuner")
            LocalTunerKind.entries.forEach { kind ->
                if (a.localTuners?.get(kind) != b.localTuners?.get(kind)) add(localTunerFieldKey(kind))
            }
            if (a.checksForUpdates != b.checksForUpdates) add("checksForUpdates")
            if (a.regionBadgeStyle != b.regionBadgeStyle) add("regionBadgeStyle")
            if (a.gameTitleStyle != b.gameTitleStyle) add("gameTitleStyle")
            if (a.ukListings != b.ukListings) add("ukListings")
            if (a.australianListings != b.australianListings) add("australianListings")
            if (a.moreListings != b.moreListings) add("moreListings")
            if (a.shownApps != b.shownApps) add("shownApps")
            if (a.hiddenApps != b.hiddenApps) add("hiddenApps")
            if (a.openingRows != b.openingRows) add("openingRows")
            if (a.showShorts != b.showShorts) add("showShorts")
            if (a.hideScrolledVideos != b.hideScrolledVideos) add("hideScrolledVideos")
            if (a.hideScrolledMode != b.hideScrolledMode) add("hideScrolledMode")
            if (a.tmdbRecommendations != b.tmdbRecommendations) add("tmdbRecommendations")
            // Only following and unfollowing count. A new name or picture, looked up in the background,
            // mustn't outrank an unfollow on another TV.
            val followedBefore = a.follows.orEmpty().keys
            val followedAfter = b.follows.orEmpty().keys
            ((followedBefore - followedAfter) + (followedAfter - followedBefore)).forEach { add(followFieldKey(it)) }
            if (a.favoriteChannels.orEmpty() != b.favoriteChannels.orEmpty()) add("favoriteChannels")
            if (a.youtubePlaylistId != b.youtubePlaylistId) add("youtubePlaylistId")
            val beforeProfilesById = a.profiles.orEmpty().associateBy { it.id }
            val afterProfilesById = b.profiles.orEmpty().associateBy { it.id }
            (beforeProfilesById.keys + afterProfilesById.keys).forEach { pid ->
                val pBefore = beforeProfilesById[pid]
                val pAfter = afterProfilesById[pid]
                if (pBefore == null || pAfter == null) {
                    add(profileFieldKey(pid))
                    if (pAfter != null) {
                        PROFILE_SETTING_FIELDS.forEach { field ->
                            if (field != "youtubePlaylistId" || pAfter.youtubePlaylistId != null) {
                                add(profileSettingFieldKey(pid, field))
                            }
                        }
                    }
                } else {
                    if (pBefore.name != pAfter.name) add(profileSettingFieldKey(pid, "name"))
                    if (pBefore.colorIndex != pAfter.colorIndex) add(profileSettingFieldKey(pid, "colorIndex"))
                    if (pBefore.ageRange != pAfter.ageRange) add(profileSettingFieldKey(pid, "ageRange"))
                    if (pBefore.dock != pAfter.dock) add(profileSettingFieldKey(pid, "dock"))
                    if (pBefore.homeOrder != pAfter.homeOrder) add(profileSettingFieldKey(pid, "homeOrder"))
                    if (pBefore.hiddenSections != pAfter.hiddenSections) add(profileSettingFieldKey(pid, "hiddenSections"))
                    if (pBefore.appSort != pAfter.appSort) add(profileSettingFieldKey(pid, "appSort"))
                    if (pBefore.shownApps != pAfter.shownApps) add(profileSettingFieldKey(pid, "shownApps"))
                    if (pBefore.hiddenApps != pAfter.hiddenApps) add(profileSettingFieldKey(pid, "hiddenApps"))
                    if (pBefore.favoriteChannels != pAfter.favoriteChannels) add(profileSettingFieldKey(pid, "favoriteChannels"))
                    if (pBefore.youtubePlaylistId != pAfter.youtubePlaylistId) add(profileSettingFieldKey(pid, "youtubePlaylistId"))
                }
                val pfBefore = pBefore?.follows.orEmpty().keys
                val pfAfter = pAfter?.follows.orEmpty().keys
                ((pfBefore - pfAfter) + (pfAfter - pfBefore)).forEach { key ->
                    add(profileFollowFieldKey(pid, key))
                }
            }
        }
    }

    /** Returns the portable field keys in [bundle] whose values differ from Tellypad's defaults. */
    fun configuredFields(bundle: SettingsBundle): Set<String> {
        val clean = bundle.normalized()
        return buildSet {
            if (clean.searchesTitles != null && clean.searchesTitles != defaultBundle.searchesTitles) add("searchesTitles")
            if (!clean.tmdbKey.isNullOrBlank()) add("tmdbKey")
            if (!clean.omdbKey.isNullOrBlank()) add("omdbKey")
            if (!clean.youtubeKey.isNullOrBlank()) add("youtubeKey")
            if (!clean.streamingAvailabilityKey.isNullOrBlank()) add("streamingAvailabilityKey")
            if (!clean.notMyServices.isNullOrEmpty()) add("notMyServices")
            if (!clean.serviceOrder.isNullOrEmpty()) add("serviceOrder")
            if (!clean.myChannels.isNullOrEmpty()) add("myChannels")
            if (!clean.myPlans.isNullOrEmpty()) add("myPlans")
            if (clean.dock != null) add("dock")
            if (clean.homeOrder != null && clean.homeOrder != defaultBundle.homeOrder) add("homeOrder")
            if (!clean.hiddenSections.isNullOrEmpty()) add("hiddenSections")
            if (clean.appSort != null && clean.appSort != defaultBundle.appSort) add("appSort")
            if (clean.activeMediaServer != null) add("activeMediaServer")
            clean.mediaServers.orEmpty().keys.forEach { kind -> add(mediaServerFieldKey(kind)) }
            if (clean.activeLocalTuner != null) add("activeLocalTuner")
            clean.localTuners.orEmpty().keys.forEach { kind -> add(localTunerFieldKey(kind)) }
            if (clean.checksForUpdates != null && clean.checksForUpdates != defaultBundle.checksForUpdates) add("checksForUpdates")
            if (clean.regionBadgeStyle != null && clean.regionBadgeStyle != defaultBundle.regionBadgeStyle) add("regionBadgeStyle")
            if (clean.gameTitleStyle != null && clean.gameTitleStyle != defaultBundle.gameTitleStyle) add("gameTitleStyle")
            if (!clean.ukListings.isNullOrBlank()) add("ukListings")
            if (!clean.australianListings.isNullOrBlank()) add("australianListings")
            if (!clean.moreListings.isNullOrEmpty()) add("moreListings")
            if (!clean.shownApps.isNullOrEmpty()) add("shownApps")
            if (!clean.hiddenApps.isNullOrEmpty()) add("hiddenApps")
            if (clean.openingRows != null && clean.openingRows != defaultBundle.openingRows) add("openingRows")
            if (clean.showShorts != null && clean.showShorts != defaultBundle.showShorts) add("showShorts")
            if (clean.hideScrolledVideos != null && clean.hideScrolledVideos != defaultBundle.hideScrolledVideos) add("hideScrolledVideos")
            if (clean.hideScrolledMode != null && clean.hideScrolledMode != defaultBundle.hideScrolledMode) add("hideScrolledMode")
            if (clean.tmdbRecommendations != null && clean.tmdbRecommendations != defaultBundle.tmdbRecommendations) add("tmdbRecommendations")
            clean.follows.orEmpty().keys.forEach { add(followFieldKey(it)) }
            if (!clean.favoriteChannels.isNullOrEmpty()) add("favoriteChannels")
            if (!clean.youtubePlaylistId.isNullOrBlank()) add("youtubePlaylistId")
            clean.profiles.orEmpty().forEach { profile ->
                add(profileFieldKey(profile.id))
                PROFILE_SETTING_FIELDS.forEach { field ->
                    if (field != "youtubePlaylistId" || profile.youtubePlaylistId != null) {
                        add(profileSettingFieldKey(profile.id, field))
                    }
                }
                profile.follows.keys.forEach { key -> add(profileFollowFieldKey(profile.id, key)) }
            }
        }
    }

    /**
     * Returns normalized per-field timestamps for [bundle]. When [fieldUpdatedAt] is absent (legacy
     * local state or legacy Firestore doc), seeds [fallbackUpdatedAtMillis] only on configured
     * non-default fields so untouched defaults never overwrite another device's settings.
     * Expands any legacy coarse `mediaServers`, `localTuners`, or `profiles` timestamp onto the
     * configured per-entry keys.
     */
    fun effectiveTimestamps(
        bundle: SettingsBundle,
        fieldUpdatedAt: Map<String, Long>,
        fallbackUpdatedAtMillis: Long,
    ): Map<String, Long> {
        val cleanMap = buildMap {
            fieldUpdatedAt.forEach { (k, v) ->
                if ((k in validTimestampKeys || k.startsWith(FOLLOW_PREFIX) || isProfileFieldKey(k) || isProfileSettingFieldKey(k) || isProfileFollowFieldKey(k)) && v > 0L) {
                    put(k, v)
                }
            }
            val legacyMediaTs = remove("mediaServers")
            if (legacyMediaTs != null) {
                bundle.mediaServers.orEmpty().keys.forEach { kind ->
                    val key = mediaServerFieldKey(kind)
                    if ((this[key] ?: 0L) < legacyMediaTs) put(key, legacyMediaTs)
                }
            }
            val legacyHideTs = this["hideScrolledVideos"]
            if (legacyHideTs != null && (this["hideScrolledMode"] ?: 0L) < legacyHideTs) {
                put("hideScrolledMode", legacyHideTs)
            }
            val legacyTunerTs = remove("localTuners")
            if (legacyTunerTs != null) {
                bundle.localTuners.orEmpty().keys.forEach { kind ->
                    val key = localTunerFieldKey(kind)
                    if ((this[key] ?: 0L) < legacyTunerTs) put(key, legacyTunerTs)
                }
            }
            val legacyProfilesTs = remove("profiles")
            if (legacyProfilesTs != null) {
                bundle.profiles.orEmpty().forEach { profile ->
                    val pKey = profileFieldKey(profile.id)
                    if ((this[pKey] ?: 0L) < legacyProfilesTs) put(pKey, legacyProfilesTs)
                    PROFILE_SETTING_FIELDS.forEach { field ->
                        if (field == "youtubePlaylistId" && profile.youtubePlaylistId == null) return@forEach
                        val sKey = profileSettingFieldKey(profile.id, field)
                        if (sKey !in this) put(sKey, legacyProfilesTs)
                    }
                    profile.follows.keys.forEach { key ->
                        val pfKey = profileFollowFieldKey(profile.id, key)
                        if (pfKey !in this) put(pfKey, legacyProfilesTs)
                    }
                }
            }
            val topFavTs = this["favoriteChannels"]
            val topPlaylistTs = this["youtubePlaylistId"]
            bundle.profiles.orEmpty().forEachIndexed { index, profile ->
                val pTs = this[profileFieldKey(profile.id)]
                if (index == 0 && topFavTs != null) {
                    val favKey = profileSettingFieldKey(profile.id, "favoriteChannels")
                    if (favKey !in this) put(favKey, maxOf(topFavTs, pTs ?: 0L))
                }
                if (index == 0 && topPlaylistTs != null) {
                    val ytKey = profileSettingFieldKey(profile.id, "youtubePlaylistId")
                    if (ytKey !in this) put(ytKey, topPlaylistTs)
                }
                if (pTs == null) return@forEachIndexed
                PROFILE_SETTING_FIELDS.forEach { field ->
                    if (field == "youtubePlaylistId" && profile.youtubePlaylistId == null) return@forEach
                    val sKey = profileSettingFieldKey(profile.id, field)
                    if (sKey !in this) put(sKey, pTs)
                }
            }
        }
        if (cleanMap.isNotEmpty()) return cleanMap
        if (fallbackUpdatedAtMillis <= 0L) return emptyMap()
        return configuredFields(bundle).associateWith { fallbackUpdatedAtMillis }
    }

    /** True if [a] and [b] represent the same portable settings (ignoring transient JSON/timestamp metadata). */
    fun sameContent(a: SettingsBundle, b: SettingsBundle): Boolean = comparable(a) == comparable(b)

    private fun comparableProfiles(profiles: List<SyncedProfile>?): List<SyncedProfile> =
        profiles.orEmpty().map { profile ->
            profile.copy(
                follows = profile.follows.mapValues { (_, follow) -> follow.copy(name = "", art = null, teamName = null) },
            )
        }

    /**
     * Nothing followed is the same as a bundle from before follows synced, so there's nothing to upload.
     * Each TV looks up names and pictures for itself, so those differing isn't a change either.
     */
    private fun comparable(bundle: SettingsBundle) = bundle.copy(
        follows = bundle.follows.orEmpty().mapValues { (_, follow) -> follow.copy(name = "", art = null, teamName = null) },
        favoriteChannels = bundle.favoriteChannels.orEmpty(),
        profiles = comparableProfiles(bundle.profiles),
        presentFields = emptySet(),
        fieldUpdatedAt = null,
    )

    /** True if [bundle] carries any user-entered key, media server, custom dock, or non-default toggle. */
    fun hasConfiguredValues(bundle: SettingsBundle): Boolean =
        configuredFields(bundle).isNotEmpty()
}
