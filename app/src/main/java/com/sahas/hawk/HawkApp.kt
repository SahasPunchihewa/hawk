package com.sahas.hawk

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.video.VideoFrameDecoder
import com.sahas.hawk.data.Browser
import com.sahas.hawk.data.Downloads
import com.sahas.hawk.data.Engine
import com.sahas.hawk.data.Settings

class HawkApp : Application(), SingletonImageLoader.Factory {
    /** Lets thumbnails be cut from saved videos, for downloads that came with no picture. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context).components { add(VideoFrameDecoder.Factory()) }.build()

    override fun onCreate() {
        super.onCreate()
        Settings.init(this)
        Browser.init(this)
        Downloads.init(this)
        Engine.init(this)
    }
}
