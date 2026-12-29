package app.calendarweather.android

import app.calendarweather.core.HttpClient
import app.calendarweather.core.HttpResponse
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

val okHttp: OkHttpClient by lazy {
    OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build()
}

class OkHttpAdapter : HttpClient {
    override fun get(url: String, headers: Map<String, String>): HttpResponse {
        val b = Request.Builder().url(url)
        headers.forEach { (k, v) -> b.header(k, v) }
        okHttp.newCall(b.build()).execute().use { return HttpResponse(it.code, it.body.string()) }
    }
}
