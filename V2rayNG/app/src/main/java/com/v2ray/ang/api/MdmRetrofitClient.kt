package com.v2ray.ang.api

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.v2ray.ang.BuildConfig
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File
import java.util.concurrent.TimeUnit

object MdmRetrofitClient{
    const val MDM_BASE_API_URL: String = "https://mdm.thanglam.info"
    private const val BASE_URL = MDM_BASE_API_URL + "/api/v1/"
    private const val CACHE_SIZE = 10 * 1024 * 1024L // 10 MB

    private var retrofit: Retrofit? = null

    @Synchronized
    fun getRetrofitInstance(context: Context): Retrofit {
        if (retrofit == null) {
            retrofit = buildRetrofit(context)
        }
        return retrofit!!
    }

    val gson: Gson = GsonBuilder()
        .registerTypeAdapterFactory(ApiResultTypeAdapterFactory())
        .create()

    private fun buildRetrofit(context: Context): Retrofit {
        return Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(buildOkHttpClient(context))
            .addCallAdapterFactory(SafeCallAdapterFactory())
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
    }
    const val MDM_API_KEY: String = "FxdYhJB2k0HTD8r88wGLP2TztE1YSRzZzo2wwBBAc"
    private fun buildOkHttpClient(context: Context): OkHttpClient {
        val cacheDir = File(context.cacheDir, "http_cache")
        val cache = Cache(cacheDir, CACHE_SIZE)
        @SuppressLint("LogNotTimber")
        val httpLoggingInterceptor: HttpLoggingInterceptor = HttpLoggingInterceptor { message: String? ->
            Log.v(
                "OkHttp",
                "$message"
            )
        }.setLevel(if(BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BODY else HttpLoggingInterceptor.Level.BASIC)
        httpLoggingInterceptor.redactHeader("X-API-Key")

        return OkHttpClient.Builder()
            .cache(cache)
            .addInterceptor(httpLoggingInterceptor)
            .addInterceptor { chain ->
                var request = chain.request()

                // Add common headers
                request = request.newBuilder()
                    .header("Accept", "application/json")
                    .header("X-API-Key", MDM_API_KEY)
                    .build()

                chain.proceed(request)
            }
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                // Cache for a week
                response.newBuilder()
                    .header("Cache-Control", "public, max-age=60") // 1 minute fresh
                    .build()
            }
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun <T> createService(context: Context, serviceClass: Class<T>): T {
        return getRetrofitInstance(context).create(serviceClass)
    }
}