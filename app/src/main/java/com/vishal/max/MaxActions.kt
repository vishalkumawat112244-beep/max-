package com.vishal.max

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.KeyEvent
import org.json.JSONObject

// ---------------------------------------------------------------
// Gemini jo tools bulata hai, unko yahan phone par chalaya jata hai
// ---------------------------------------------------------------
class MaxActions(private val context: Context) {

    fun execute(name: String, args: JSONObject): String {
        return try {
            when (name) {
                "open_app" -> openApp(args.optString("app_name", ""))
                "play_youtube" -> playYoutube(args.optString("query", ""))
                "send_whatsapp" -> sendWhatsapp(args.optString("contact", ""), args.optString("message", ""))
                "call_contact" -> callContact(args.optString("contact", ""))
                "answer_call" -> answerCall()
                "end_or_reject_call" -> endCall()
                "set_volume" -> setVolume(args.optInt("percent", 50))
                "set_brightness" -> setBrightness(args.optInt("percent", 50))
                "flashlight" -> flashlight(args.optBoolean("on", true))
                "read_screen" -> readScreen()
                "screen_action" -> screenAction(args.optString("action", ""), args.optString("text", ""))
                "read_notifications" -> readNotifications()
                "music_control" -> musicControl(args.optString("action", ""))
                "remember_note" -> rememberNote(args.optString("note", ""))
                else -> "Ye kaam mujhe nahi aata"
            }
        } catch (e: Exception) {
            "Kaam nahi ho paya: " + e.message
        }
    }

    // ---------- apps ----------
    private fun openApp(appName: String): String {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN)
        launcher.addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
        val q = appName.lowercase().trim()
        for (info in apps) {
            val label = info.loadLabel(pm).toString().lowercase()
            if (label.contains(q) || q.contains(label)) {
                val launch = pm.getLaunchIntentForPackage(info.activityInfo.packageName)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                    return label + " khol diya"
                }
            }
        }
        return "Ye app nahi mila"
    }

    private fun playYoutube(query: String): String {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query)))
        intent.setPackage("com.google.android.youtube")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return "YouTube par " + query + " ki search khol di"
    }

    // ---------- contacts, WhatsApp, calls ----------
    private fun findNumber(who: String): String? {
        val digits = who.filter { it.isDigit() }
        if (digits.length >= 8) {
            return digits
        }
        try {
            val cursor = context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                arrayOf("%" + who + "%"),
                null
            )
            cursor?.use {
                if (it.moveToFirst()) {
                    return it.getString(0)
                }
            }
        } catch (e: Exception) {
        }
        return null
    }

    fun nameFor(number: String): String? {
        try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            val cursor = context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )
            cursor?.use {
                if (it.moveToFirst()) {
                    return it.getString(0)
                }
            }
        } catch (e: Exception) {
        }
        return null
    }

    private fun sendWhatsapp(contact: String, message: String): String {
        val raw = findNumber(contact) ?: return "Ye contact nahi mila"
        var num = raw.filter { it.isDigit() }
        if (num.length == 10) {
            num = "91" + num
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + num + "?text=" + Uri.encode(message)))
        intent.setPackage("com.whatsapp")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)

        val service = MaxAccessibilityService.instance ?: return "Chat khul gayi, Send dabaiye"
        Thread.sleep(3000)
        val sent = service.clickText("Send") || service.clickText("भेजें")
        return if (sent) "WhatsApp message bhej diya" else "Chat khul gayi, Send dabaiye"
    }

    private fun callContact(contact: String): String {
        val raw = findNumber(contact) ?: return "Ye contact nahi mila"
        val num = raw.filter { it.isDigit() || it == '+' }
        val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(num)))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return "Call laga rahi hun"
    }

    @SuppressLint("MissingPermission")
    private fun answerCall(): String {
        if (Build.VERSION.SDK_INT < 26) {
            return "Is Android par call utha nahi sakti"
        }
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        tm.acceptRingingCall()
        return "Call utha liya"
    }

    @SuppressLint("MissingPermission")
    private fun endCall(): String {
        if (Build.VERSION.SDK_INT < 28) {
            return "Is Android par call kaat nahi sakti"
        }
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
        tm.endCall()
        return "Call kaat diya"
    }

    // ---------- phone settings ----------
    private fun setVolume(percent: Int): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val p = percent.coerceIn(0, 100)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, p * max / 100, 0)
        return "Volume " + p + " percent kar diya"
    }

    private fun setBrightness(percent: Int): String {
        if (!Settings.System.canWrite(context)) {
            openSystemScreen(context, "write")
            return "Pehle Write settings ki permission dijiye"
        }
        val p = percent.coerceIn(1, 100)
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, p * 255 / 100)
        return "Brightness " + p + " percent kar di"
    }

    private fun flashlight(on: Boolean): String {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        for (id in cm.cameraIdList) {
            val hasFlash = cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE)
            if (hasFlash == true) {
                cm.setTorchMode(id, on)
                return if (on) "Torch chalu" else "Torch band"
            }
        }
        return "Is phone mein torch nahi mili"
    }

    // ---------- screen, notifications, music ----------
    private fun readScreen(): String {
        val service = MaxAccessibilityService.instance ?: return "Accessibility service chalu nahi hai"
        return service.readScreen()
    }

    private fun screenAction(action: String, text: String): String {
        val service = MaxAccessibilityService.instance ?: return "Accessibility service chalu nahi hai"
        val ok = when (action) {
            "click" -> service.clickText(text)
            "type" -> service.typeText(text)
            "scroll_down" -> service.scroll(true)
            "scroll_up" -> service.scroll(false)
            "back" -> service.goBack()
            "home" -> service.goHome()
            else -> false
        }
        return if (ok) "Ho gaya" else "Ye nahi ho paya"
    }

    private fun readNotifications(): String {
        val listener = MaxNotificationListener.instance ?: return "Notification access chalu nahi hai"
        return listener.recent()
    }

    private fun musicControl(action: String): String {
        val code = when (action) {
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return "Music control ho gaya"
    }

    private fun rememberNote(note: String): String {
        if (note.isBlank()) {
            return "Kya yaad rakhun?"
        }
        val old = MaxPrefs.get(context, MaxPrefs.MEMORY, "")
        MaxPrefs.put(context, MaxPrefs.MEMORY, old + "\n- " + note.trim())
        return "Yaad rakh liya"
    }
}
