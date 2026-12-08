package rx.beta.blocker.koofr

import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Header

data class KoofrMount(val id: String, val isPrimary: Boolean)
data class KoofrMountList(val mounts: List<KoofrMount>)

private interface KoofrMountApi {
    @GET("api/v2/mounts")
    suspend fun mounts(@Header("Authorization") auth: String): KoofrMountList
}

/**
 * Result of a login attempt. A sealed result instead of throwing [rx.beta.blocker.sync.SyncException]
 * subtypes because login is not a [rx.beta.blocker.sync.SyncProvider] call: the caller is a UI panel,
 * not the sync loop, and a success/failure value it can `when` over is simpler than catching exception
 * types it cannot otherwise distinguish. The outcomes map to the same conditions: 401 is a wrong app
 * password, 429 is the failed-login penalty box, anything else that cannot reach or use the server is
 * offline. [mountId] is the primary mount, ready for [KoofrCredentialStore.save].
 */
sealed interface KoofrLoginResult {
    data class Success(val mountId: String) : KoofrLoginResult
    data object Unauthorized : KoofrLoginResult
    data object RateLimited : KoofrLoginResult
    data object Offline : KoofrLoginResult
}

/**
 * Checks the app password against Koofr and returns the primary mount id.
 *
 * The email is the hardcoded [KoofrAccount.EMAIL] (D13): the caller supplies only the app password.
 * Ported from the fork's `koofrLogin(email, appPassword)`; HTTP behavior kept identical: Basic auth
 * against `api/v2/mounts`, the primary mount wins, 401 means bad login, 429 means the penalty
 * timeout. No error path can leak network text: every failure is a fixed-text outcome.
 */
suspend fun koofrLogin(appPassword: String): KoofrLoginResult {
    val api = Retrofit.Builder()
        .baseUrl("https://app.koofr.net/")
        .addConverterFactory(GsonConverterFactory.create())
        .build()
        .create(KoofrMountApi::class.java)
    return try {
        val auth = okhttp3.Credentials.basic(KoofrAccount.EMAIL, appPassword)
        val mount = api.mounts(auth).mounts.first { it.isPrimary }
        KoofrLoginResult.Success(mount.id)
    } catch (e: HttpException) {
        when (e.code()) {
            401 -> KoofrLoginResult.Unauthorized
            429 -> KoofrLoginResult.RateLimited
            else -> KoofrLoginResult.Offline
        }
    } catch (e: java.io.IOException) {
        KoofrLoginResult.Offline
    } catch (e: NoSuchElementException) {
        // No primary mount in the response: an unusable server state gets the same fixed-text
        // outcome instead of crashing the login panel with a raw exception.
        KoofrLoginResult.Offline
    }
}
