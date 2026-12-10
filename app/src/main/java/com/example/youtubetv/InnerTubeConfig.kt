package com.example.youtubetv

object InnerTubeConfig {
    const val SEARCH_URL = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"
    const val PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"

    const val ANDROID_VR_CLIENT_NAME = "ANDROID_VR"
    const val ANDROID_VR_CLIENT_VERSION = "1.56.21"
    const val ANDROID_VR_USER_AGENT =
        "com.google.android.apps.youtube.vr;1.56.21 (Linux; U; Android 10; en_US; Quest) gzip"

    const val IOS_CLIENT_NAME = "IOS"
    const val IOS_CLIENT_VERSION = "19.29.1"
    const val IOS_USER_AGENT =
        "com.google.ios.youtube/19.29.1 (iPhone14,5; U; CPU iOS 17_6 like Mac OS X)"

    const val CONNECT_TIMEOUT_SECONDS = 12L
    const val READ_TIMEOUT_SECONDS = 20L
}
