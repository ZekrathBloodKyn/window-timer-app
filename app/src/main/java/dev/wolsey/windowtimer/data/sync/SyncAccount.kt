package dev.wolsey.windowtimer.data.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.accountStore by preferencesDataStore("sync_account")

/** How syncing is going, for Settings. */
data class SyncStatus(
    val running: Boolean = false,
    /** When the last sync finished without trouble (ms), or 0. */
    val lastSyncAt: Long = 0L,
    /** What went wrong last time, or null. */
    val error: String? = null,
    /** The server no longer accepts the sign-in: sync is paused until you sign in again. */
    val needsSignIn: Boolean = false,
    /** Changes the server refused for good, with why, from the last sync. */
    val refused: List<String> = emptyList()
)

/**
 * The account this phone syncs with, and the servers it tries.
 *
 * The sign-in (token, account id, role) is kept in DataStore in the app's private storage,
 * encrypted with a key that never leaves the Android Keystore. It isn't backed up (see
 * res/xml/backup_rules.xml): a restored copy couldn't be decrypted, so a restored phone just
 * signs in again. Server addresses and the clock offset are plain settings.
 */
object SyncAccount {

    private const val PREFS = "sync"
    private const val KEY_ADDRESSES = "addresses"
    private const val KEY_LAST_GOOD = "last_good"
    private const val KEY_OFFSET = "clock_offset"
    private const val KEY_LAST_SYNC = "last_sync"
    private const val KEY_NEEDS_SIGN_IN = "needs_sign_in"

    private val AUTH = stringPreferencesKey("auth")
    private const val KEY_ALIAS = "sync_account"

    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    /** Reads what was saved; call once when the app starts. */
    fun load(context: Context) {
        val prefs = prefs(context)
        EditClock.offsetMs = prefs.getLong(KEY_OFFSET, 0L)
        _status.value = SyncStatus(
            lastSyncAt = prefs.getLong(KEY_LAST_SYNC, 0L),
            needsSignIn = prefs.getBoolean(KEY_NEEDS_SIGN_IN, false)
        )
    }

    /** Who is signed in, or null. Updates when that changes. */
    fun auth(context: Context): Flow<Auth?> =
        context.accountStore.data.map { p -> p[AUTH]?.let(::decrypt)?.let(Auth::fromJson) }

    /** The account signed in now, or null. */
    suspend fun currentAuth(context: Context): Auth? = auth(context).first()

    /** Keeps the account, encrypted, or forgets it when [auth] is null. */
    suspend fun saveAuth(context: Context, auth: Auth?) {
        context.accountStore.edit { p ->
            if (auth == null) p.remove(AUTH) else p[AUTH] = encrypt(auth.toJson())
        }
    }

    // ---- server addresses

    /** The addresses entered, in order. */
    fun addresses(context: Context): List<String> =
        prefs(context).getString(KEY_ADDRESSES, "").orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }

    /** Saves the server addresses, in the order they were entered. */
    fun saveAddresses(context: Context, addresses: List<String>) {
        prefs(context).edit { putString(KEY_ADDRESSES, addresses.joinToString("\n")) }
    }

    /** The addresses to try: the one that last worked first, then the rest in order. */
    fun addressesToTry(context: Context): List<String> {
        val all = addresses(context)
        val last = prefs(context).getString(KEY_LAST_GOOD, null)
        return if (last != null && last in all) listOf(last) + (all - last) else all
    }

    /** Remembers the address that just worked, so it's tried first next time. */
    fun rememberWorking(context: Context, address: String) {
        prefs(context).edit { putString(KEY_LAST_GOOD, address) }
    }

    /**
     * Why an address can't be used, or null if it's fine. Only HTTPS: the sign-in token
     * travels with every request. Debug builds ([debug]) also take http://127.0.0.1, for the
     * device tests' throwaway server; their network config allows that one address too.
     */
    fun problemWith(address: String, debug: Boolean = dev.wolsey.windowtimer.BuildConfig.DEBUG): String? {
        val a = address.trim()
        if (debug && Regex("""http://127\.0\.0\.1(:\d{1,5})?/?""").matches(a)) return null
        if (!a.startsWith("https://", ignoreCase = true)) return "Use an https:// address: $a"
        val host = a.substring(8).substringBefore('/')
        if (host.isBlank() || host.contains(' ')) return "Not a web address: $a"
        return null
    }

    // ---- status

    /**
     * Keeps the measured difference between the server's clock and this phone's, for [EditClock].
     */
    fun setClockOffset(context: Context, offsetMs: Long) {
        EditClock.offsetMs = offsetMs
        prefs(context).edit { putLong(KEY_OFFSET, offsetMs) }
    }

    /** Shows in Settings that a sync is running. */
    fun syncStarted() {
        _status.value = _status.value.copy(running = true)
    }

    /**
     * Records how a sync ended: an [error] to show, or null if it worked, and the changes the
     * server refused.
     */
    fun syncFinished(context: Context, error: String?, refused: List<String> = emptyList()) {
        val at = if (error == null) System.currentTimeMillis() else _status.value.lastSyncAt
        if (error == null) prefs(context).edit { putLong(KEY_LAST_SYNC, at) }
        _status.value = _status.value.copy(running = false, lastSyncAt = at, error = error, refused = refused)
    }

    /**
     * Stops syncing until the user signs in again ([needs] true), after the server turned the token
     * away, or clears that once they have.
     */
    fun setNeedsSignIn(context: Context, needs: Boolean) {
        prefs(context).edit { putBoolean(KEY_NEEDS_SIGN_IN, needs) }
        _status.value = _status.value.copy(needsSignIn = needs, running = false)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---- encryption

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.iv + cipher.doFinal(text.toByteArray())
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    /** Null if it can't be read, such as after a restore to another phone: sign in again. */
    private fun decrypt(text: String): String? = try {
        val sealed = Base64.decode(text, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, 12))
        String(cipher.doFinal(sealed, 12, sealed.size - 12))
    } catch (_: Exception) {
        null
    }
}
