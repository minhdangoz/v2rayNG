package com.v2ray.ang.api
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.TypeAdapter
import com.google.gson.TypeAdapterFactory
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import okhttp3.Request
import okio.Timeout
import retrofit2.Call
import retrofit2.CallAdapter
import retrofit2.Callback
import retrofit2.Response
import retrofit2.Retrofit
import java.io.IOException
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type

class ApiResultTypeAdapter<T>(private val typeOfT: Type) : TypeAdapter<ApiResult<T>>() {
    private val gson = Gson()

    override fun write(out: JsonWriter, value: ApiResult<T>?) {
        // We typically don't need to serialize ApiResult to JSON
        out.nullValue()
    }

    override fun read(input: JsonReader): ApiResult<T> {
        // Parse the JSON into a JsonElement to inspect it
        val jsonElement = JsonParser.parseReader(input)

        if (!jsonElement.isJsonObject) {
            return ApiResult.Error(-1, "Invalid response format", null)
        }

        val jsonObject = jsonElement.asJsonObject

        return try {
            // Try to deserialize as success response
            if (jsonObject.has("success") && jsonObject.get("success").asBoolean) {
                val data = gson.fromJson<T>(jsonObject, typeOfT)
                ApiResult.Success(data)
            } else {
                // Handle error response
                val errorMessage = if (jsonObject.has("error")) {
                    jsonObject.get("error").asString
                } else {
                    "Unknown error"
                }
                ApiResult.Error(-1, errorMessage, jsonObject.toString())
            }
        } catch (e: Exception) {
            ApiResult.Error(-1, e.message ?: "Parsing error", jsonObject.toString())
        }
    }
}

// Factory to create ApiResultTypeAdapter instances
class ApiResultTypeAdapterFactory : TypeAdapterFactory {
    override fun <T> create(gson: Gson, type: TypeToken<T>): TypeAdapter<T>? {
        val rawType = type.rawType

        // Check if this is an ApiResult type
        if (rawType != ApiResult::class.java) {
            return null
        }

        // Get the type parameter T from ApiResult<T>
        val resultType = (type.type as ParameterizedType).actualTypeArguments[0]

        // Create adapter with the correct type parameter
        @Suppress("UNCHECKED_CAST")
        return ApiResultTypeAdapter<Any>(resultType) as TypeAdapter<T>
    }
}

class SafeCallAdapterFactory : CallAdapter.Factory() {
    override fun get(
        returnType: Type,
        annotations: Array<Annotation>,
        retrofit: Retrofit
    ): CallAdapter<*, *>? {
        // Check if the return type is Call<ApiResult<T>>
        if (getRawType(returnType) != Call::class.java) {
            return null
        }
        val callType = getParameterUpperBound(0, returnType as ParameterizedType)
        if (getRawType(callType) != ApiResult::class.java) {
            return null
        }
        val resultType = getParameterUpperBound(0, callType as ParameterizedType)
        return SafeCallAdapter<Any>(resultType)
    }
}

class SafeCallAdapter<T>(private val responseType: Type) : CallAdapter<T, Call<ApiResult<T>>> {
    override fun responseType(): Type = responseType

    override fun adapt(call: Call<T>): Call<ApiResult<T>> {
        return SafeCall(call)
    }
}

class SafeCall<T>(private val delegate: Call<T>) : Call<ApiResult<T>> {
    override fun enqueue(callback: Callback<ApiResult<T>>) {
        delegate.enqueue(object : Callback<T> {
            override fun onResponse(call: Call<T>, response: Response<T>) {
                if (response.isSuccessful) {
                    callback.onResponse(
                        this@SafeCall,
                        Response.success(ApiResult.Success(response.body()!!, emptyMap()))
                    )
                } else {
                    callback.onResponse(
                        this@SafeCall,
                        Response.success(
                            ApiResult.Error(
                                code = response.code(),
                                message = response.message() ?: "Unknown error",
                                errorBody = response.errorBody()?.string()
                            )
                        )
                    )
                }
            }

            override fun onFailure(call: Call<T>, t: Throwable) {
                val result = when (t) {
                    is IOException -> ApiResult.NetworkError(t.message ?: "Network error")
                    else -> ApiResult.Error(-1, t.message ?: "Unknown error", null)
                }
                callback.onResponse(this@SafeCall, Response.success(result))
            }
        })
    }

    // Other required Call<> methods implementation...
    override fun clone(): Call<ApiResult<T>> = SafeCall(delegate.clone())
    override fun execute(): Response<ApiResult<T>> = throw UnsupportedOperationException()
    override fun isExecuted(): Boolean = delegate.isExecuted
    override fun cancel() = delegate.cancel()
    override fun isCanceled(): Boolean = delegate.isCanceled
    override fun request(): Request = delegate.request()
    override fun timeout(): Timeout = delegate.timeout()
}