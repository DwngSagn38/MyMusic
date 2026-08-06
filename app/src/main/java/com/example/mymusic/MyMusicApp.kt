package com.example.mymusic

import android.app.Application
import com.example.mymusic.utils.NewPipeHttpDownloader
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

class MyMusicApp : Application() {
    override fun onCreate() {
        super.onCreate()
        NewPipe.init(
            NewPipeHttpDownloader.getInstance(),
            Localization.DEFAULT,
            ContentCountry.DEFAULT
        )
    }
}
