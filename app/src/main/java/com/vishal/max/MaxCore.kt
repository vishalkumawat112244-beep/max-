package com.vishal.max

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs

// ---------------------------------------------------------------
// Activity, Service aur Bubble ke beech ka shared state
// ---------------------------------------------------------------
object MaxBus {
    val listening = MutableStateFlow(false)
    val busy = MutableStateFlow(false)
    val level = MutableStateFlow(0f)
    val status = MutableStateFlow("Tap the mic to start")
}

// ---------------------------------------------------------------
// Settings (API keys, naam, memory) SharedPreferences mein
// ---------------------------------------------------------------
object MaxPrefs {
    const val USER_NAME = "user_name"
    const val GEMINI_KEY = "gemini_key"
    const val GEMINI_MODEL = "gemini_model"
    const val CARTESIA_KEY = "cartesia_key"
    const val CARTESIA_VOICE = "cartesia_voice"
    const val CARTESIA_MODEL = "cartesia_model"
    const val CARTESIA_VERSION = "cartesia_version"
    const val MEMORY = "memory"

    const val DEFAULT_GEMINI_MODEL = "gemini-3.8-flash"
    const val DEFAULT_CARTESIA_MODEL = "sonic-3"
    const val DEFAULT_CARTESIA_VERSION = "2026-03-01"

    fun get(context: Context, key: String, fallback: String): String {
        val sp = context.getSharedPreferences("max_prefs", Context.MODE_PRIVATE)
        return sp.getString(key, fallback) ?: fallback
    }

    fun put(context: Context, key: String, value: String) {
        val sp = context.getSharedPreferences("max_prefs", Context.MODE_PRIVATE)
        sp.edit().putString(key, value).apply()
    }
}

// ---------------------------------------------------------------
// Floating bubble: app se bahar aane par side mein dikhta hai
// ---------------------------------------------------------------
object MaxBubble {
    private var bubble: View? = null
    private var updater: Runnable? = null
    private val handler = Handler(Looper.getMainLooper())

    fun show(context: Context) {
        val app = context.applicationContext
        handler.post {
            if (bubble != null) return@post
            if (!Settings.canDrawOverlays(app)) return@post

            val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val size = (72 * app.resources.displayMetrics.density).toInt()

            val image = ImageView(app)
            image.setImageResource(R.drawable.max_avatar)
            image.scaleType = ImageView.ScaleType.CENTER_CROP
            val bg = GradientDrawable()
            bg.shape = GradientDrawable.OVAL
            bg.setColor(0xFF020B14.toInt())
            bg.setStroke(4, 0xFF3DA9FF.toInt())
            image.background = bg
            image.clipToOutline = true

            val type = if (Build.VERSION.SDK_INT >= 26) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_PHONE
            }
            val params = WindowManager.LayoutParams(
                size, size, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            )
            params.gravity = Gravity.TOP or Gravity.START
            params.x = 0
            params.y = 320

            image.setOnTouchListener(object : View.OnTouchListener {
                private var startX = 0
                private var startY = 0
                private var touchX = 0f
                private var touchY = 0f
                private var moved = false

                override fun onTouch(v: View, e: MotionEvent): Boolean {
                    when (e.action) {
                        MotionEvent.ACTION_DOWN -> {
                            startX = params.x
                            startY = params.y
                            touchX = e.rawX
                            touchY = e.rawY
                            moved = false
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (e.rawX - touchX).toInt()
                            val dy = (e.rawY - touchY).toInt()
                            if (abs(dx) > 10 || abs(dy) > 10) {
                                moved = true
                            }
                            params.x = startX + dx
                            params.y = startY + dy
                            wm.updateViewLayout(v, params)
                        }
                        MotionEvent.ACTION_UP -> {
                            if (!moved) {
                                val open = Intent(app, MainActivity::class.java)
                                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                app.startActivity(open)
                            }
                        }
                    }
                    return true
                }
            })

            wm.addView(image, params)
            bubble = image

            val r = object : Runnable {
                override fun run() {
                    val l = MaxBus.level.value
                    image.scaleX = 1f + l * 0.35f
                    image.scaleY = 1f + l * 0.35f
                    handler.postDelayed(this, 50)
                }
            }
            updater = r
            handler.post(r)
        }
    }

    fun hide(context: Context) {
        val app = context.applicationContext
        handler.post {
            val r = updater
            if (r != null) {
                handler.removeCallbacks(r)
            }
            updater = null
            val v = bubble
            if (v != null) {
                try {
                    val wm = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                    wm.removeView(v)
                } catch (e: Exception) {
                }
                bubble = null
            }
        }
    }
}
