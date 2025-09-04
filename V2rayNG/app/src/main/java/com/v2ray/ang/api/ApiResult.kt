package com.v2ray.ang.api

import android.util.Log
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

// Define a sealed class for handling API responses
sealed class ApiResult<out T> {
    data class Success<T>(val data: T, val headers: Map<String, String> = emptyMap()) : ApiResult<T>()
    data class Error(val code: Int, val message: String, val errorBody: String?) : ApiResult<Nothing>()
    data class NetworkError(val message: String) : ApiResult<Nothing>()
}