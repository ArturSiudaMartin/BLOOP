package dev.whoop4.bloop.cloud

import android.app.Activity
import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.GoogleAuthProvider
import dev.whoop4.bloop.app.BloopApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** A message meant for the user. */
class AccountError(message: String) : Exception(message)

/** The optional BLOOP account: email or Google login (Firebase Authentication) and when to run [CloudSync]. */
class Account(private val app: BloopApplication) {
    data class State(
        /** Null = logged out. */
        val email: String? = null,
        /** Email accounts store nothing until the address is confirmed. */
        val verified: Boolean = false,
        /** This phone's history belongs to another account: ask before adding it to this one. */
        val needsConsent: Boolean = false,
        val syncing: Boolean = false, val lastSyncAt: Long = 0, val error: String? = null,
        /** Goes up whenever the account changed the profile, so open forms reload. */
        val profileVersion: Int = 0,
    )

    /** False in a build without a Firebase project (google-services.json): the Account card is then hidden. */
    val available: Boolean = FirebaseApp.getApps(app).isNotEmpty()
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val cloudState = CloudState(app)
    private val sync by lazy {
        CloudSync(app.db, app.settings, cloudState, FirestoreStore(), { block -> app.analytics.exclusive(block) }, app.log::i)
    }
    private val webClientId: String? = app.resources.getIdentifier("default_web_client_id", "string", app.packageName)
        .takeIf { it != 0 }?.let { app.getString(it) }
    val googleAvailable: Boolean get() = webClientId != null

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var pending: Job? = null

    fun start() {
        app.analytics.restoredDataSeconds = { cloudState.restored(it.toString()) }
        if (!available) return
        refresh()
        syncSoon(START_DELAY_MS)
    }

    private fun refresh() {
        val u = auth.currentUser
        _state.update {
            it.copy(email = u?.let { x -> x.email ?: "Logged in" }, verified = u?.isEmailVerified == true, lastSyncAt = cloudState.lastSyncAt,
                needsConsent = u != null && cloudState.owner != null && cloudState.owner != u.uid, error = if (u == null) null else it.error)
        }
    }

    // ---------------------------------------------------------------- login

    suspend fun logIn(email: String, password: String) = friendly { auth.signInWithEmailAndPassword(email.trim(), password).await(); loggedIn() }

    suspend fun register(email: String, password: String) = friendly {
        auth.createUserWithEmailAndPassword(email.trim(), password).await()
        refresh()
        auth.currentUser?.sendEmailVerification()?.await()
    }

    suspend fun sendVerification() = friendly { auth.currentUser?.sendEmailVerification()?.await() }
    suspend fun resetPassword(email: String) = friendly { auth.sendPasswordResetEmail(email.trim()).await() }

    /** After the user opened the link in the email. */
    suspend fun checkVerified() = friendly {
        auth.currentUser?.reload()?.await()
        refresh()
        if (auth.currentUser?.isEmailVerified != true) throw AccountError("Not confirmed yet. Open the link in the email first.")
        loggedIn()
    }

    suspend fun logInWithGoogle(activity: Activity) = friendly {
        val id = webClientId ?: throw AccountError("Google login isn't set up in this version.")
        val request = GetCredentialRequest.Builder().addCredentialOption(GetSignInWithGoogleOption.Builder(id).build()).build()
        val c = CredentialManager.create(activity).getCredential(activity, request).credential
        if (c !is CustomCredential || c.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) throw AccountError("Google didn't return a login.")
        auth.signInWithCredential(GoogleAuthProvider.getCredential(GoogleIdTokenCredential.createFrom(c.data).idToken, null)).await()
        loggedIn()
    }

    private suspend fun loggedIn() {
        val u = auth.currentUser ?: return
        if (u.isEmailVerified) u.getIdToken(true).await()   // the server checks "email confirmed" in this token
        if (cloudState.owner == null && u.isEmailVerified) cloudState.reset(u.uid)
        refresh()
        syncSoon(0)
    }

    /** The user agreed to add this phone's history to the account now logged in. */
    fun combine() {
        cloudState.reset(auth.currentUser?.uid ?: return)
        refresh(); syncSoon(0)
    }

    /** History stays on the phone and in the account. */
    suspend fun logOut() {
        pending?.cancel()
        auth.signOut()
        refresh()
        runCatching { CredentialManager.create(app).clearCredentialState(ClearCredentialStateRequest()) }
    }

    /** Deletes the login and everything stored with it. What is on this phone stays. */
    suspend fun delete() = friendly {
        val u = auth.currentUser ?: return@friendly
        val loginAt = u.metadata?.lastSignInTimestamp ?: 0
        // Firebase only deletes shortly after a login; check first, so the data isn't deleted while the login stays.
        if (System.currentTimeMillis() - loginAt > RECENT_LOGIN_MS) throw AccountError("To protect your account, log out, log in again, then delete it within a few minutes.")
        pending?.cancel()
        if (u.isEmailVerified) sync.deleteAccount(u.uid) { u.delete().await() } else u.delete().await()
        auth.signOut()
        refresh()
    }

    // ---------------------------------------------------------------- sync

    /** Syncs after [delayMs]; calls in quick succession become one. */
    @Synchronized fun syncSoon(delayMs: Long = CHANGE_DELAY_MS) {
        if (!available || auth.currentUser == null) return
        pending?.cancel()
        pending = app.scope.launch {
            delay(delayMs)
            app.scope.launch { syncNow() }   // a run in progress is never cancelled by the next request
        }
    }

    suspend fun syncNow() {
        val u = auth.currentUser ?: return
        if (!u.isEmailVerified || _state.value.needsConsent) return
        if (cloudState.owner == null) cloudState.reset(u.uid)
        _state.update { it.copy(syncing = true, error = null) }
        try {
            val r = sync.sync(u.uid)
            r.band?.let { (address, name) -> app.chooseBand(address, name) }
            if (r.profileChanged) { _state.update { it.copy(profileVersion = it.profileVersion + 1) }; app.recomputeAll() }
            else r.recomputeFrom?.let { app.recomputeFrom(it) }
        } catch (e: Exception) {
            if (e is CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
            app.log.w("account sync failed: ${e.javaClass.simpleName}: ${e.message}")
            _state.update { it.copy(error = "Couldn't sync. BLOOP tries again after the next change.") }
        } finally {
            _state.update { it.copy(syncing = false, lastSyncAt = cloudState.lastSyncAt) }
        }
    }

    /** Null on success or when the user backed out, else a message to show. */
    private suspend fun friendly(block: suspend () -> Unit): String? = try { block(); null } catch (e: Exception) {
        if (e is CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
        app.log.w("account: ${e.javaClass.simpleName}: ${e.message}")
        when (e) {
            is AccountError -> e.message
            is GetCredentialCancellationException -> null
            is NoCredentialException -> "No Google account was found on this phone."
            is FirebaseAuthWeakPasswordException -> "Choose a longer password (at least 6 characters)."
            is FirebaseAuthUserCollisionException -> "An account with this email already exists. Log in instead."
            is FirebaseAuthInvalidUserException, is FirebaseAuthInvalidCredentialsException -> "That email or password isn't right."
            is FirebaseNetworkException, is kotlinx.coroutines.TimeoutCancellationException -> "No connection. Check your internet and try again."
            is FirebaseTooManyRequestsException -> "Too many attempts. Wait a few minutes and try again."
            else -> "That didn't work. Try again."
        }
    }

    private companion object {
        const val START_DELAY_MS = 20_000L
        const val CHANGE_DELAY_MS = 5_000L
        const val RECENT_LOGIN_MS = 4 * 60_000L
    }
}
