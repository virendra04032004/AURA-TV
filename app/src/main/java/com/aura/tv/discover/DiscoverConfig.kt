package com.aura.tv.discover

import com.aura.tv.BuildConfig

object DiscoverConfig {
    val API_BASE_URL = BuildConfig.AURA_API_BASE_URL
    val API_ACCESS_TOKEN = BuildConfig.AURA_ACCESS_TOKEN
    const val CONNECT_TIMEOUT_MS = 10_000
    const val READ_TIMEOUT_MS = 15_000
}
