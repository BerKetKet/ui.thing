package rx.beta.blocker.koofr

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import rx.beta.blocker.sync.SyncException
import rx.beta.blocker.sync.SyncProvider

data class KoofrFile(val name: String, val type: String, val hash: String?)
data class KoofrFileList(val files: List<KoofrFile>)

data class KoofrNewFolder(val name: String)

private interface KoofrApi {
    @POST("api/v2/mounts/{mount}/files/folder")
    suspend fun newFolder(@Path("mount") mount: String, @Query("path") parent: String, @Body folder: KoofrNewFolder): ResponseBody

    @Multipart
    @POST("content/api/v2/mounts/{mount}/files/put?info=true&autorename=false&overwrite=false")
    suspend fun create(
        @Path("mount") mount: String,
        @Query("path") folder: String,
        @Query("filename") filename: String,
        @Part file: MultipartBody.Part
    ): KoofrFile

    @GET("api/v2/mounts/{mount}/files/list")
    suspend fun list(@Path("mount") mount: String, @Query("path") path: String): KoofrFileList

    @GET("content/api/v2/mounts/{mount}/files/get")
    suspend fun download(@Path("mount") mount: String, @Query("path") path: String): ResponseBody

    @Multipart
    @POST("content/api/v2/mounts/{mount}/files/put?info=true&autorename=false&overwrite=false")
    suspend fun upload(
        @Path("mount") mount: String,
        @Query("path") folder: String,
        @Query("filename") filename: String,
        @Query("overwriteIfHash") expectedHash: String,
        @Part file: MultipartBody.Part
    ): KoofrFile
}

/**
 * The Koofr side of the sync, implementing [SyncProvider] against the Koofr REST API.
 *
 * Ported with the fork's HTTP behavior kept identical: Basic auth with [KoofrAccount.EMAIL] and the
 * stored app password, base `https://app.koofr.net/`; `remoteVersion` null on 404; `upload` uses
 * `overwriteIfHash` so a changed remote file gives 409; `create` never overwrites (400 over an
 * existing file maps to [SyncException.AlreadyExists]) and ensures the folder first; the file hash
 * Koofr reports is MD5. Nothing here logs, and every [SyncException] subtype carries fixed text: no
 * URL, body or other network text can reach an exception. Unlike the fork, a transport failure
 * (no network, unreachable server) becomes [SyncException.Offline] instead of a raw IOException,
 * because the [SyncProvider] contract allows only [SyncException] subtypes to escape.
 */
class KoofrRestProvider(
    appPassword: String,
    private val mountId: String
) : SyncProvider {

    private val api: KoofrApi = Retrofit.Builder()
        .baseUrl("https://app.koofr.net/")
        .client(OkHttpClient.Builder().addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("Authorization", Credentials.basic(KoofrAccount.EMAIL, appPassword))
                    .build()
            )
        }.build())
        .addConverterFactory(GsonConverterFactory.create())
        .build()
        .create(KoofrApi::class.java)

    private fun folderOf(path: String) = path.substringBeforeLast('/').ifEmpty { "/" }
    private fun nameOf(path: String) = path.substringAfterLast('/')

    /** null means the file is definitely not there. Other failures throw. */
    override suspend fun remoteVersion(path: String): String? = try {
        request { api.list(mountId, folderOf(path)).files.firstOrNull { it.name == nameOf(path) }?.hash }
    } catch (e: HttpException) {
        if (e.code() == 404) null else throw e
    } catch (e: java.io.IOException) {
        throw SyncException.Offline()
    }

    private suspend fun ensureFolder(folder: String) {
        if (folder == "/") return
        try {
            request { api.list(mountId, folder) }
        } catch (e: HttpException) {
            if (e.code() != 404) throw e
            request { api.newFolder(mountId, folderOf(folder), KoofrNewFolder(nameOf(folder))).close() }
        }
    }

    override suspend fun create(path: String, bytes: ByteArray): String {
        ensureFolder(folderOf(path))
        val body = bytes.toRequestBody("application/octet-stream".toMediaType())
        val part = MultipartBody.Part.createFormData("file", nameOf(path), body)
        return try {
            // info=true promises the MD5; if Koofr still sent no hash the upload's result is
            // unknown, so Offline (retry later, re-reading the true remote state) is the safe call.
            request { api.create(mountId, folderOf(path), nameOf(path), part).hash ?: throw SyncException.Offline() }
        } catch (e: HttpException) {
            if (e.code() == 400 && remoteVersion(path) != null) throw SyncException.AlreadyExists()
            throw e
        }
    }

    override suspend fun download(path: String): ByteArray = request {
        api.download(mountId, path).use { it.bytes() }
    }

    override suspend fun upload(path: String, bytes: ByteArray, expectedVersion: String): String = request {
        val body = bytes.toRequestBody("application/octet-stream".toMediaType())
        val part = MultipartBody.Part.createFormData("file", nameOf(path), body)
        api.upload(mountId, folderOf(path), nameOf(path), expectedVersion, part).hash
            ?: throw SyncException.Offline()
    }

    private suspend fun <T> request(block: suspend () -> T): T = try {
        block()
    } catch (e: HttpException) {
        throw when (e.code()) {
            401 -> SyncException.Unauthorized()
            409 -> SyncException.Conflict()
            429 -> SyncException.RateLimited()
            else -> e
        }
    } catch (e: java.io.IOException) {
        throw SyncException.Offline()
    }
}
