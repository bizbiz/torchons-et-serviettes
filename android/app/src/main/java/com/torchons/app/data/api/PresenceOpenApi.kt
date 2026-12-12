package com.torchons.app.data.api

import retrofit2.Response
import retrofit2.http.POST

/**
 * The app-opening presence question, kept out of [ApiService] (that file is over its size cap).
 * Built from the same Retrofit instance, so auth and base URL are shared.
 */
interface PresenceOpenApi {
    /**
     * App opening, Wi-Fi or not: asks the server to raise the « were you away? » question about
     * the recent days nobody said anything about (household freeze on). Writes no presence day.
     */
    @POST("presence/open-check")
    suspend fun openCheck(): Response<Map<String, Any>>
}
