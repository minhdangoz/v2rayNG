package com.v2ray.ang.api

import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.HeaderMap
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query

interface MdmApiService {

    data class AppInfo(
        val packageName: String,
        val label: String
    )

    data class PerAppProxyResponse(
        val enabled: Boolean,
        val data: List<AppInfo>
    )

    // **Per-App Proxy list**
    @GET("proxy/applist")
    suspend fun getPerAppProxyList(): ApiResult<PerAppProxyResponse>

}