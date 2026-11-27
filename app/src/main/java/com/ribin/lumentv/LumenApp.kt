package com.ribin.lumentv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory

/**
 * Application: gives Coil the app's shared OkHttp client, so poster loads share the
 * connection pool and go through the same cleartext guard (S4) as the API calls.
 */
class LumenApp : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { Http.client }
        .build()
}
