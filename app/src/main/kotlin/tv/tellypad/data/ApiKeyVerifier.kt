package tv.tellypad.data

/** Which external service an API key in Tellypad settings belongs to. */
enum class ApiKeyKind {
    TMDB,
    OMDB,
    YOUTUBE,
    STREAMING_AVAILABILITY,
}

/** Result of checking a saved API key against its service. */
enum class KeyCheckResult {
    CHECKING,
    WORKING,
    REFUSED,
    QUOTA_EXCEEDED,
    UNREACHABLE,
}
