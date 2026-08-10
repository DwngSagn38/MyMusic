package com.example.mymusic.base

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.viewbinding.ViewBinding
import com.example.mymusic.utils.Common

@Suppress("DEPRECATION")
abstract class BaseActivity<VB : ViewBinding>(val inflater: (LayoutInflater) -> VB) :
    AppCompatActivity() {

    val binding: VB by lazy { inflater(layoutInflater) }

    /** Bật immersive sticky (ẩn status/nav). Mặc định tắt cho app nhạc. */
    protected open val immersiveMode: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        Common.setLocale(this@BaseActivity, Common.getPreLanguage(this))
        super.onCreate(savedInstanceState)
        if (immersiveMode) applyImmersiveFlags()
        setContentView(binding.root)
        initView()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (immersiveMode && hasFocus) applyImmersiveFlags()
    }

    private fun applyImmersiveFlags() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
    }

    abstract fun initView()
}
