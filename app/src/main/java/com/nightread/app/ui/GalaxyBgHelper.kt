package com.nightread.app.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.Log
import android.view.View
import android.widget.ImageView
import androidx.core.content.ContextCompat
import com.nightread.app.R
import com.nightread.app.data.FileStorageHelper
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

object GalaxyBgHelper {

    private const val TAG = "GalaxyBgHelper"
    const val DARK_BG_COLOR = "#000000"
    const val LIGHT_BG_COLOR = "#F4F1EA"

    private data class CachedBgKey(
        val path: String,
        val lastModified: Long,
        val length: Long,
        val isNightMode: Boolean,
        val widthPx: Int,
        val heightPx: Int
    )

    @Volatile
    private var cachedBg: Pair<CachedBgKey, Bitmap>? = null

    private val bgExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "GalaxyBgDecoder").apply { isDaemon = true }
    }

    fun applyBackground(rootView: View) {
        val ivBg = rootView.findViewById<ImageView>(R.id.ivCustomLibraryBg)
        if (ivBg != null) {
            applyBackground(rootView.context, ivBg)
        }
    }

    fun applyBackground(context: Context, imageView: ImageView) {
        val nightModeFlags = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val isNightMode = nightModeFlags == Configuration.UI_MODE_NIGHT_YES ||
            com.nightread.app.data.ThemeHelper.shouldBeNightMode(context)

        val parentView = imageView.parent as? android.view.ViewGroup
        val liquidWaveView = parentView?.findViewById<LiquidWaveBackgroundView>(R.id.liquidWaveBg)
        val starryView = parentView?.findViewById<View>(R.id.starryOverlay)
        val sunbeamView = parentView?.findViewById<View>(R.id.sunbeamOverlay)

        (starryView as? StarryNightView)?.transparentBackground = true
        (sunbeamView as? SunbeamParticlesView)?.transparentBackground = true

        val bgFile = FileStorageHelper.getUserBackgroundFile(context, isNightMode)

        // 1. Пользовательское фото из галереи (если выбрано вручную)
        if (bgFile.exists() && bgFile.length() > 0) {
            val dm = context.resources.displayMetrics
            val key = CachedBgKey(
                path = bgFile.absolutePath,
                lastModified = bgFile.lastModified(),
                length = bgFile.length(),
                isNightMode = isNightMode,
                widthPx = dm.widthPixels,
                heightPx = dm.heightPixels
            )
            imageView.setTag(R.id.ivCustomLibraryBg, key)

            val hit = cachedBg
            if (hit != null && hit.first == key && !hit.second.isRecycled) {
                applyCustomBitmap(imageView, liquidWaveView, starryView, sunbeamView, hit.second, isNightMode)
                return
            }

            val ivRef = WeakReference(imageView)
            val liquidRef = WeakReference(liquidWaveView)
            val starryRef = WeakReference(starryView)
            val sunbeamRef = WeakReference(sunbeamView)
            val appCtx = context.applicationContext ?: context

            bgExecutor.execute {
                val decoded = decodeBackgroundBitmap(bgFile, key.widthPx, key.heightPx)
                if (decoded != null) {
                    cachedBg = key to decoded
                }
                val iv = ivRef.get() ?: return@execute
                iv.post {
                    val targetIv = ivRef.get() ?: return@post
                    if (targetIv.getTag(R.id.ivCustomLibraryBg) != key) return@post
                    if (decoded != null && !decoded.isRecycled) {
                        applyCustomBitmap(
                            targetIv,
                            liquidRef.get(),
                            starryRef.get(),
                            sunbeamRef.get(),
                            decoded,
                            isNightMode
                        )
                    } else {
                        applyFallbackTheme(
                            appCtx,
                            targetIv,
                            liquidRef.get(),
                            starryRef.get(),
                            sunbeamRef.get(),
                            isNightMode
                        )
                    }
                }
            }
            return
        }

        imageView.setTag(R.id.ivCustomLibraryBg, null)
        applyFallbackTheme(context, imageView, liquidWaveView, starryView, sunbeamView, isNightMode)
    }

    private fun decodeBackgroundBitmap(bgFile: File, widthPx: Int, heightPx: Int): Bitmap? {
        return try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(bgFile.absolutePath, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) return null
            var inSampleSize = 1
            while (options.outHeight / inSampleSize >= heightPx &&
                options.outWidth / inSampleSize >= widthPx
            ) {
                inSampleSize *= 2
            }
            options.inJustDecodeBounds = false
            options.inSampleSize = inSampleSize
            options.inPreferredConfig = Bitmap.Config.RGB_565
            BitmapFactory.decodeFile(bgFile.absolutePath, options)
        } catch (e: Throwable) {
            Log.e(TAG, "Error decoding custom background file", e)
            null
        }
    }

    private fun applyCustomBitmap(
        imageView: ImageView,
        liquidWaveView: LiquidWaveBackgroundView?,
        starryView: View?,
        sunbeamView: View?,
        bitmap: Bitmap,
        isNightMode: Boolean
    ) {
        liquidWaveView?.visibility = View.GONE
        imageView.visibility = View.VISIBLE
        imageView.setImageBitmap(bitmap)
        imageView.scaleType = ImageView.ScaleType.CENTER_CROP
        imageView.setBackgroundColor(Color.TRANSPARENT)
        starryView?.visibility = if (isNightMode) View.VISIBLE else View.GONE
        sunbeamView?.visibility = if (isNightMode) View.GONE else View.VISIBLE
    }

    private fun applyFallbackTheme(
        context: Context,
        imageView: ImageView,
        liquidWaveView: LiquidWaveBackgroundView?,
        starryView: View?,
        sunbeamView: View?,
        isNightMode: Boolean
    ) {
        // 2. Специальная тема «Дали» (если выбрана в светлом режиме)
        val appTheme = com.nightread.app.data.SettingsManager.getTheme(context)
        if (!isNightMode && appTheme == "dali") {
            liquidWaveView?.visibility = View.GONE
            imageView.visibility = View.VISIBLE
            val daliDrawable = ContextCompat.getDrawable(context, R.drawable.bg_dali_desert)
            if (daliDrawable != null) {
                imageView.setImageDrawable(daliDrawable)
                imageView.scaleType = ImageView.ScaleType.CENTER_CROP
            } else {
                imageView.setBackgroundColor(Color.parseColor("#F4E8D1"))
            }
            sunbeamView?.visibility = View.VISIBLE
            starryView?.visibility = View.GONE
            return
        }

        // 3. Основной живой переливающийся AGSL-фон (по умолчанию на всех экранах)
        imageView.setImageDrawable(null)
        imageView.visibility = View.GONE
        starryView?.visibility = View.GONE
        sunbeamView?.visibility = View.GONE

        liquidWaveView?.isLightTheme = !isNightMode
        liquidWaveView?.visibility = View.VISIBLE
    }
}