package tv.tellypad.data

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.mikelward.androidlog.safe
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import tv.tellypad.HomeModel
import tv.tellypad.core.CloudSettings
import tv.tellypad.core.SettingsBundle
import tv.tellypad.core.SettingsSync
import tv.tellypad.core.SyncDecision
import tv.tellypad.core.TellypadLog

/** The signed-in Google/Firebase account used for settings sync. */
data class SyncUser(val uid: String, val email: String?)

/** Outcome of an interactive Sign in with Google attempt. */
sealed interface SyncSignInResult {
    data object Success : SyncSignInResult
    data object Canceled : SyncSignInResult
    data object Refused : SyncSignInResult
    data object NoAccount : SyncSignInResult
    data object Unavailable : SyncSignInResult
    data object Failed : SyncSignInResult
}

/** Current cloud sync state shown in Settings. */
sealed interface SyncStatus {
    data object Idle : SyncStatus
    data object Syncing : SyncStatus
    data class Synced(val atMillis: Long) : SyncStatus
    data object Failed : SyncStatus
}

/** Contract for cloud settings sync so UI and tests can run without a live Firebase project. */
interface SettingsSyncClient {
    val available: Boolean
    val user: StateFlow<SyncUser?>
    val status: StateFlow<SyncStatus>
    suspend fun signIn(activityContext: Context): SyncSignInResult
    suspend fun signOut(context: Context)
    suspend fun syncNow(): Boolean
}

/** Atomic read/compare/write store + live change listener for a user's cloud settings document. */
interface CloudSettingsStore {
    /**
     * Atomically reads the remote document for [uid], runs [SettingsSync.reconcile] against [local],
     * writes the new document when the decision is [SyncDecision.Push] or [SyncDecision.Merge],
     * and returns the decision.
     */
    suspend fun reconcile(
        uid: String,
        local: SettingsBundle,
        localUpdatedAtMillis: Long,
        nowMillis: Long,
        localFieldUpdatedAt: Map<String, Long> = emptyMap(),
    ): SyncDecision

    /** Subscribes to remote changes for [uid] and returns a handle that removes the subscription. */
    fun observe(uid: String, onRemoteChange: () -> Unit): () -> Unit = {}
}

/** Firestore implementation storing `users/{uid}/settings/tellypad` with atomic transactions and snapshot listener. */
class FirestoreSettingsStore(
    private val firestore: () -> FirebaseFirestore = { FirebaseFirestore.getInstance() },
) : CloudSettingsStore {
    private fun docRef(uid: String) =
        firestore().collection("users").document(uid)
            .collection("settings").document("tellypad")

    override suspend fun reconcile(
        uid: String,
        local: SettingsBundle,
        localUpdatedAtMillis: Long,
        nowMillis: Long,
        localFieldUpdatedAt: Map<String, Long>,
    ): SyncDecision {
        val ref = docRef(uid)
        return firestore().runTransaction { tx ->
            val snap = tx.get(ref)
            val remote = if (snap.exists()) {
                val payload = snap.getString(FIELD_PAYLOAD)
                val updatedAt = snap.getLong(FIELD_UPDATED_AT) ?: 0L
                payload?.let(SettingsBundle::decode)?.let { bundle ->
                    CloudSettings(bundle, updatedAt, bundle.fieldUpdatedAt.orEmpty())
                }
            } else {
                null
            }
            val decision = SettingsSync.reconcile(local, localUpdatedAtMillis, remote, nowMillis, localFieldUpdatedAt)
            when (decision) {
                is SyncDecision.Push -> tx.set(
                    ref,
                    mapOf(
                        FIELD_PAYLOAD to SettingsBundle.encodeCompact(decision.bundle.copy(fieldUpdatedAt = decision.fieldUpdatedAt.ifEmpty { null })),
                        FIELD_UPDATED_AT to decision.updatedAtMillis,
                        FIELD_VERSION to SettingsBundle.CURRENT_VERSION,
                    ),
                )
                is SyncDecision.Merge -> tx.set(
                    ref,
                    mapOf(
                        FIELD_PAYLOAD to SettingsBundle.encodeCompact(decision.bundle.copy(fieldUpdatedAt = decision.fieldUpdatedAt.ifEmpty { null })),
                        FIELD_UPDATED_AT to decision.updatedAtMillis,
                        FIELD_VERSION to SettingsBundle.CURRENT_VERSION,
                    ),
                )
                SyncDecision.NoChange, is SyncDecision.Pull -> Unit
            }
            decision
        }.await()
    }

    override fun observe(uid: String, onRemoteChange: () -> Unit): () -> Unit {
        // Include metadata changes so transitioning from cache to server when connectivity returns
        // retries any settings edits whose offline transaction previously failed.
        val registration = docRef(uid).addSnapshotListener(MetadataChanges.INCLUDE) { snap, error ->
            if (error != null) {
                TellypadLog.failure(error, "sync: remote listener error")
                return@addSnapshotListener
            }
            if (snap != null && !snap.metadata.hasPendingWrites() && !snap.metadata.isFromCache) {
                onRemoteChange()
            }
        }
        return { registration.remove() }
    }

    private companion object {
        const val FIELD_PAYLOAD = "payload"
        const val FIELD_UPDATED_AT = "updatedAtMillis"
        const val FIELD_VERSION = "version"
    }
}

/**
 * Optional Firebase Auth (Sign in with Google via Credential Manager) + Firestore settings sync.
 *
 * When `app/google-services.json` was absent at build time, [available] is false and every method
 * is a safe no-op so CI, fresh clones, and local-only builds work without a Firebase project.
 */
class FirebaseSettingsSync(
    private val context: Context,
    private val home: HomeModel,
    private val scope: CoroutineScope,
    private val store: CloudSettingsStore = FirestoreSettingsStore(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    private val firebaseAvailable: () -> Boolean = { FirebaseApp.getApps(context).isNotEmpty() },
    private val webClientId: () -> String? = { defaultWebClientId(context) },
    private val auth: () -> FirebaseAuth = { FirebaseAuth.getInstance() },
    private val credentialManager: (Context) -> CredentialManager = { CredentialManager.create(it) },
) : SettingsSyncClient {
    override val available: Boolean
        get() = !webClientId().isNullOrBlank() && firebaseAvailable()

    private val _user = MutableStateFlow<SyncUser?>(null)
    override val user: StateFlow<SyncUser?> = _user.asStateFlow()

    private val _status = MutableStateFlow<SyncStatus>(SyncStatus.Idle)
    override val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val syncLock = Mutex()
    private val observerLock = Any()
    private val authGeneration = AtomicLong(0L)
    private var observedUid: String? = null
    private var stopObserving: (() -> Unit)? = null

    /** Starts listening to auth state, remote Firestore updates, and local portable-setting changes. */
    fun start() {
        val hasFirebase = firebaseAvailable()
        val hasWebClientId = !webClientId().isNullOrBlank()
        if (!hasFirebase || !hasWebClientId) {
            TellypadLog.event("sync: dormant (firebase=%s, webClientId=%s)", safe(hasFirebase), safe(hasWebClientId))
            return
        }
        try {
            auth().addAuthStateListener { firebaseAuth ->
                val current = firebaseAuth.currentUser?.let { SyncUser(it.uid, it.email) }
                onAuthUserChanged(current)
            }
            // Push automatically whenever a portable setting changes locally while signed in.
            scope.launch(io) {
                home.state
                    .map { it.settingsUpdatedAtMillis }
                    .distinctUntilChanged()
                    .drop(1)
                    .collect {
                        if (_user.value != null) syncNow()
                    }
            }
        } catch (e: Exception) {
            TellypadLog.failure(e, "sync: couldn't start Firebase listener")
        }
    }

    internal fun onAuthUserChanged(current: SyncUser?) {
        val changed: Boolean
        synchronized(observerLock) {
            changed = current?.uid != observedUid
            if (changed) {
                authGeneration.incrementAndGet()
                stopObserving?.invoke()
                stopObserving = null
                observedUid = current?.uid
                _user.value = current
                if (current != null) {
                    val uid = current.uid
                    stopObserving = store.observe(uid) {
                        if (_user.value?.uid == uid) {
                            scope.launch(io) { syncNow() }
                        }
                    }
                } else {
                    _status.value = SyncStatus.Idle
                }
            } else if (current != _user.value) {
                _user.value = current
            }
        }
        if (changed && current != null) {
            scope.launch(io) { syncNow() }
        }
    }

    private fun currentAuthSession(): Pair<String, Long>? = synchronized(observerLock) {
        val uid = _user.value?.uid ?: return null
        uid to authGeneration.get()
    }

    private fun updateStatusIfCurrent(expectedGeneration: Long, newStatus: SyncStatus): Boolean =
        synchronized(observerLock) {
            if (authGeneration.get() != expectedGeneration) return false
            _status.value = newStatus
            true
        }

    override suspend fun signIn(activityContext: Context): SyncSignInResult {
        val clientId = webClientId()
        if (!available || clientId.isNullOrBlank()) return SyncSignInResult.Unavailable
        return try {
            val googleOption = GetSignInWithGoogleOption.Builder(clientId).build()
            val request = GetCredentialRequest.Builder().addCredentialOption(googleOption).build()
            val response = credentialManager(activityContext).getCredential(activityContext, request)
            val custom = response.credential as? CustomCredential
                ?: return SyncSignInResult.Failed
            if (custom.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                return SyncSignInResult.Failed
            }
            val idToken = GoogleIdTokenCredential.createFrom(custom.data).idToken
            val firebaseCredential = GoogleAuthProvider.getCredential(idToken, null)
            auth().signInWithCredential(firebaseCredential).await()
            TellypadLog.event("sync: signed in")
            syncNow()
            SyncSignInResult.Success
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            val message = e.message.orEmpty()
            if (message.contains("status code", ignoreCase = true) || message.contains("developer", ignoreCase = true)) {
                TellypadLog.failure(e, "sync: sign-in refused by Play services")
                SyncSignInResult.Refused
            } else {
                SyncSignInResult.Canceled
            }
        } catch (e: NoCredentialException) {
            TellypadLog.failure(e, "sync: no Google account on device")
            SyncSignInResult.NoAccount
        } catch (e: GetCredentialException) {
            TellypadLog.failure(e, "sync: credential manager sign-in failed")
            SyncSignInResult.Failed
        } catch (e: Exception) {
            TellypadLog.failure(e, "sync: Firebase sign-in failed")
            SyncSignInResult.Failed
        }
    }

    override suspend fun signOut(context: Context) {
        if (!available) return
        try {
            auth().signOut()
            try {
                credentialManager(context).clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                TellypadLog.failure(e, "sync: clearing credential state failed")
            }
            onAuthUserChanged(null)
            TellypadLog.event("sync: signed out")
        } catch (e: Exception) {
            TellypadLog.failure(e, "sync: sign-out failed")
        }
    }

    override suspend fun syncNow(): Boolean {
        val (uid, generation) = currentAuthSession() ?: return false
        return syncLock.withLock {
            syncForUid(uid, generation)
        }
    }

    internal suspend fun syncForUid(
        uid: String,
        expectedGeneration: Long = authGeneration.get(),
    ): Boolean = withContext(io) {
        if (!updateStatusIfCurrent(expectedGeneration, SyncStatus.Syncing)) return@withContext false
        try {
            // Retry once if a concurrent local edit raced with a cloud pull so the newer local edit wins.
            repeat(2) {
                if (authGeneration.get() != expectedGeneration) return@withContext false
                val localState = home.state.first()
                val localStamp = localState.settingsUpdatedAtMillis
                val localProfileId = localState.activeProfileId
                val localFieldStamps = localState.settingsFieldUpdatedAt
                val nowMillis = now()
                val decision = store.reconcile(
                    uid,
                    localState.toSettingsBundle(),
                    localStamp,
                    nowMillis,
                    localFieldStamps,
                )
                if (authGeneration.get() != expectedGeneration) return@withContext false
                when (decision) {
                    SyncDecision.NoChange -> {
                        return@withContext updateStatusIfCurrent(expectedGeneration, SyncStatus.Synced(nowMillis))
                    }
                    is SyncDecision.Push -> {
                        if (localStamp != decision.updatedAtMillis || localFieldStamps != decision.fieldUpdatedAt) {
                            home.markSettingsUpdatedAt(
                                decision.updatedAtMillis,
                                expectedUpdatedAtMillis = localStamp,
                                fieldUpdatedAt = decision.fieldUpdatedAt,
                            )
                        }
                        if (!updateStatusIfCurrent(expectedGeneration, SyncStatus.Synced(nowMillis))) {
                            return@withContext false
                        }
                        TellypadLog.event("sync: uploaded settings")
                        return@withContext true
                    }
                    is SyncDecision.Pull, is SyncDecision.Merge -> {
                        val bundle = if (decision is SyncDecision.Pull) decision.bundle else (decision as SyncDecision.Merge).bundle
                        val updatedAt = if (decision is SyncDecision.Pull) decision.updatedAtMillis else (decision as SyncDecision.Merge).updatedAtMillis
                        val fieldStamps = if (decision is SyncDecision.Pull) decision.fieldUpdatedAt else (decision as SyncDecision.Merge).fieldUpdatedAt
                        val event = if (decision is SyncDecision.Pull) "sync: downloaded settings" else "sync: merged settings"
                        when (
                            home.applyPulledSettings(
                                bundle,
                                updatedAt,
                                expectedUpdatedAtMillis = localStamp,
                                remoteFieldUpdatedAt = fieldStamps,
                                expectedActiveProfileId = localProfileId,
                                checkActiveProfile = true,
                            )
                        ) {
                            HomeModel.PullApplyResult.APPLIED -> {
                                if (!updateStatusIfCurrent(expectedGeneration, SyncStatus.Synced(nowMillis))) {
                                    return@withContext false
                                }
                                TellypadLog.event(event)
                                return@withContext true
                            }
                            HomeModel.PullApplyResult.STALE -> {
                                TellypadLog.event("sync: local settings changed during pull, reconciling again")
                            }
                            HomeModel.PullApplyResult.FAILED -> {
                                updateStatusIfCurrent(expectedGeneration, SyncStatus.Failed)
                                return@withContext false
                            }
                        }
                    }
                }
            }
            updateStatusIfCurrent(expectedGeneration, SyncStatus.Failed)
            false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TellypadLog.failure(e, "sync: sync failed")
            updateStatusIfCurrent(expectedGeneration, SyncStatus.Failed)
            false
        }
    }

    companion object {
        internal fun defaultWebClientId(context: Context): String? {
            val id = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
            if (id == 0) return null
            return context.getString(id).trim().ifEmpty { null }
        }
    }
}
