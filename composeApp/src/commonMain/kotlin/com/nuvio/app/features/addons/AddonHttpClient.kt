package com.nuvio.app.features.addons

import com.nuvio.app.core.auth.AuthRepository

internal suspend fun fetchAddonResponseText(
    url: String,
    forceRefresh: Boolean = false,
): String {
    val headers = buildMap {
        val isSystemAddon = isSystemAddonRequestUrl(url)
        if (forceRefresh || isSystemAddon) {
            put("Cache-Control", "no-cache")
        }
        if (isSystemAddon) {
            AuthRepository.currentWorkerToken()?.let { put("X-User-Token", it) }
        }
    }
    return if (headers.isEmpty()) {
        httpGetText(url)
    } else {
        httpGetTextWithHeaders(url, headers)
    }
}
