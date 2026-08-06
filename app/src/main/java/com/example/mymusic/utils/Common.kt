package com.example.mymusic.utils

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Context.MODE_MULTI_PROCESS
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import com.example.mymusic.R
import java.util.Locale
import java.util.Random

object Common {

    var APIKey = "AIzaSyBVIG6pdBFjupTR0tcVjSfzaz2clo3-Wa8"
    var idReWard = ""
    var keySolar = ""
    var positionVideo = 0
    var isFailNativeFullScreen = false

    var isFailNativeFullScreen2 = false
    var showRate = false
    var showDialogUpdate = false

    fun ClosedRange<Int>.randomString(length: Int) =
        (1..length)
            .map { (Random().nextInt(endInclusive - start) + start) }
            .joinToString("")


    fun setCountPlay(context: Context, pos: Int) {
        val preferences = context.getSharedPreferences(context.packageName, Context.MODE_PRIVATE)
        preferences.edit().putInt("CountPlay", pos).apply()
    }

    fun getCountPlay(context: Context): Int =
        context.getSharedPreferences(context.packageName, Context.MODE_PRIVATE)
            .getInt("CountPlay", 0)

    fun getFirstOpenSwipe(mContext: Context): Boolean {
        val preferences = mContext.getSharedPreferences(mContext.packageName,
            MODE_MULTI_PROCESS
        )
        return preferences.getBoolean("KEY_OPEN_Swipe", true)
    }

    fun setFirstOpenSwipe(context: Context, open: Boolean) {
        val preferences = context.getSharedPreferences(context.packageName,
            MODE_MULTI_PROCESS
        )
        preferences.edit().putBoolean("KEY_OPEN_Swipe", open).apply()
    }

    fun setThemeSelect(context: Context, open: Int) {
        val preferences =
            context.getSharedPreferences(context.packageName, MODE_MULTI_PROCESS)
        preferences.edit().putInt("KEY_ThemeSelect", open).apply()
    }

    fun setLocale(context: Context, lang: String?) {
        val myLocale = lang?.let { Locale(it) }
        val res = context.resources
        val dm = res.displayMetrics
        val conf = res.configuration
        conf.setLocale(myLocale)
        res.updateConfiguration(conf, dm)
    }


    fun setFirstOpen(context: Context, open: Boolean, key: String) {
        val preferences =
            context.getSharedPreferences(context.packageName, MODE_MULTI_PROCESS)
        preferences.edit().putBoolean(key, open).apply()
    }

    fun getFirstOpen(mContext: Context, key: String): Boolean {
        val preferences =
            mContext.getSharedPreferences(mContext.packageName, MODE_MULTI_PROCESS)
        return preferences.getBoolean(key, false)
    }

    fun setCountShowRate(context: Context) {
        val preferences = context.getSharedPreferences(context.packageName, Context.MODE_PRIVATE)
        preferences.edit().putInt("KEY_COUNT_SHOW_RATE", getCountShowRate(context) + 1).apply()
    }

    fun getCountShowRate(context: Context): Int {
        val preferences = context.getSharedPreferences(context.packageName, Context.MODE_PRIVATE)
        return preferences.getInt("KEY_COUNT_SHOW_RATE", 0)
    }

    private const val PREF_NAME = "fake_counter"

    fun getCount(context: Context, key: String): Int {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(key, 0)
    }

    fun setCount(context: Context, key: String, value: Int) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(key, value).apply()
    }

    fun getVersionCode(context: Context): Long {
        return try {
            val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION") packageInfo.versionCode.toLong()
            }
        } catch (e: PackageManager.NameNotFoundException) {
            0
        }
    }

    fun redirectToPlayStore(context: Context) {
        val appPackageName = context.packageName
        try {
            context.startActivity(
                Intent(
                    Intent.ACTION_VIEW, "market://details?id=$appPackageName".toUri()
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        } catch (e: ActivityNotFoundException) {
            context.startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    "https://play.google.com/store/apps/details?id=$appPackageName".toUri()
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        }
    }

    fun View.gone() {
        visibility = View.GONE
    }

    fun View.visible() {
        visibility = View.VISIBLE
    }

    fun View.invisible() {
        visibility = View.INVISIBLE
    }

    fun Context.toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private var lastClickTime = 0L

    fun View.tap(delay: Long = 1000L, action: () -> Unit) {
        setOnClickListener {
            val currentTime = System.currentTimeMillis()
            if (currentTime - lastClickTime >= delay) {
                lastClickTime = currentTime
                action()
            }
        }
    }

    fun getPreLanguage(mContext: Context): String {
        val preferences = mContext.getSharedPreferences(
            mContext.packageName, MODE_MULTI_PROCESS
        )
        return preferences.getString("KEY_LANGUAGE", "en").toString()
    }

    fun setPreLanguage(context: Context, language: String?) {
        if (TextUtils.isEmpty(language)) return
        val preferences = context.getSharedPreferences(
            context.packageName, MODE_MULTI_PROCESS
        )
        preferences.edit().putString("KEY_LANGUAGE", language).apply()
    }

    fun getPreLanguageflag(mContext: Context): Int {
        val preferences = mContext.getSharedPreferences(
            mContext.packageName, MODE_MULTI_PROCESS
        )
        return preferences.getInt("KEY_FLAG", R.drawable.english)
    }

    fun setPreLanguageflag(context: Context, flag: Int) {
        val preferences = context.getSharedPreferences(
            context.packageName, MODE_MULTI_PROCESS
        )
        preferences.edit().putInt("KEY_FLAG", flag).apply()
    }


    fun setPosition(context: Context, open: Int) {
        val preferences = context.getSharedPreferences(
            context.packageName, MODE_MULTI_PROCESS
        )
        preferences.edit().putInt("KEY_POSITION", open).apply()
    }

    fun getPosition(mContext: Context): Int {
        val preferences = mContext.getSharedPreferences(
            mContext.packageName, MODE_MULTI_PROCESS
        )
        return preferences.getInt("KEY_POSITION", -1)
    }
    fun showPermissonsAlert(context: Context) {
        val builder = AlertDialog.Builder(context)
        builder.setTitle(context.getString(R.string.permission))
        builder.setMessage(context.getString(R.string.message_dialog_permission))
        builder.setPositiveButton(
            context.getString(R.string.go_to_setting), object : DialogInterface.OnClickListener {
                override fun onClick(dialogInterface: DialogInterface, i: Int) {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    val uri = Uri.fromParts("package", context.getPackageName(), null)
                    intent.setData(uri)
                    context.startActivity(intent)
                    dialogInterface.cancel()
                }
            })
        builder.show()
    }

    fun Context.showToast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}