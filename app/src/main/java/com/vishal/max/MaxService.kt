package com.vishal.max

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

// ---------------------------------------------------------------
// Foreground service: mic lagatar chalta hai, bahar aane par bhi
// ---------------------------------------------------------------
class MaxService : Service() {

    @Volatile
    private var running = false
    private var worker: Thread? = null
    private var receiverRegistered = false
    private var lastRingNumber = ""

    private lateinit var actions: MaxActions
    private lateinit var brain: MaxBrain
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onCreate() {
        super.onCreate()
        actions = MaxActions(applicationContext)
        brain = MaxBrain(applicationContext, actions)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running) {
            try {
                startAsForeground()
                startListening()
                registerCallReceiver()
            } catch (e: Exception) {
                MaxBus.status.value = "Service shuru nahi hui"
                MaxBus.listening.value = false
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val builder: Notification.Builder
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Max", NotificationManager.IMPORTANCE_LOW)
            )
            builder = Notification.Builder(this, CHANNEL_ID)
        } else {
            builder = Notification.Builder(this)
        }

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, MaxService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_pause), "Band karo", stopIntent
        ).build()

        val notification = builder
            .setContentTitle("Max sun rahi hai")
            .setContentText("Kholne ke liye tap karein")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openApp)
            .addAction(stopAction)
            .build()

        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun startListening() {
        running = true
        MaxBus.listening.value = true
        MaxBus.busy.value = false
        MaxBus.status.value = "Sun rahi hun..."
        worker = Thread { listenLoop() }
        worker?.start()
    }

    // ---------------- call assistant ----------------
    private val callReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) {
                return
            }
            val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
            if (state == TelephonyManager.EXTRA_STATE_RINGING) {
                val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
                if (number != null && number != lastRingNumber) {
                    lastRingNumber = number
                    announceCall(number)
                }
            } else {
                lastRingNumber = ""
            }
        }
    }

    private fun registerCallReceiver() {
        if (receiverRegistered) {
            return
        }
        ContextCompat.registerReceiver(
            this,
            callReceiver,
            IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED
        )
        receiverRegistered = true
    }

    private fun announceCall(number: String) {
        val who = actions.nameFor(number) ?: number.toCharArray().joinToString(" ")
        MaxBus.busy.value = true
        executor.execute { brain.announce(who + " ka call aa raha hai. Uthaun?") }
    }

    // ---------------- mic loop ----------------
    private fun listenLoop() {
        val frame = SAMPLE_RATE / 50 // 20 ms ka frame = 320 samples
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufSize = maxOf(minBuf, frame * 8)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufSize
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            MaxBus.status.value = "Mic nahi khul paya"
            MaxBus.listening.value = false
            running = false
            stopSelf()
            return
        }
        recorder.startRecording()

        val buffer = ShortArray(frame)
        val preroll = ArrayDeque<ShortArray>()
        val pcm = ByteArrayOutputStream()
        var noise = 200.0
        var speaking = false
        var loudFrames = 0
        var silentFrames = 0
        var speechFrames = 0

        while (running) {
            val read = recorder.read(buffer, 0, frame)
            if (read <= 0) {
                continue
            }

            // Max bol rahi ho ya soch rahi ho to apni hi awaaz mat suno
            if (MaxBus.busy.value) {
                speaking = false
                loudFrames = 0
                silentFrames = 0
                speechFrames = 0
                preroll.clear()
                pcm.reset()
                continue
            }

            var sum = 0.0
            for (i in 0 until read) {
                val s = buffer[i].toDouble()
                sum += s * s
            }
            val rms = Math.sqrt(sum / read)
            MaxBus.level.value = (rms / 6000.0).coerceIn(0.0, 1.0).toFloat()

            val threshold = maxOf(noise * 3.0, 600.0)
            if (rms > threshold) {
                loudFrames++
                silentFrames = 0
            } else {
                silentFrames++
                loudFrames = 0
                if (!speaking) {
                    noise = noise * 0.95 + rms * 0.05
                }
            }

            if (!speaking) {
                preroll.addLast(buffer.copyOf(read))
                if (preroll.size > 12) {
                    preroll.removeFirst()
                }
            }

            if (!speaking && loudFrames >= 4) {
                speaking = true
                speechFrames = 0
                for (f in preroll) {
                    writeFrame(pcm, f, f.size)
                }
                preroll.clear()
                MaxBus.status.value = "Aap bol rahe hain..."
            } else if (speaking) {
                writeFrame(pcm, buffer, read)
                speechFrames++
                if (silentFrames >= 40 || speechFrames > 1500) { // 800 ms chup ya 30 sec
                    speaking = false
                    val data = pcm.toByteArray()
                    pcm.reset()
                    speechFrames = 0
                    silentFrames = 0
                    loudFrames = 0
                    val ms = data.size / 32 // 16000 samples * 2 bytes = 32 bytes per ms
                    if (ms >= 500) {
                        MaxBus.busy.value = true
                        MaxBus.status.value = "Soch rahi hun..."
                        executor.execute { brain.handleSpeech(data) }
                    } else {
                        MaxBus.status.value = "Sun rahi hun..."
                    }
                }
            }
        }

        recorder.stop()
        recorder.release()
    }

    private fun writeFrame(out: ByteArrayOutputStream, buf: ShortArray, count: Int) {
        for (i in 0 until count) {
            val s = buf[i].toInt()
            out.write(s and 0xFF)
            out.write((s shr 8) and 0xFF)
        }
    }

    override fun onDestroy() {
        running = false
        if (receiverRegistered) {
            try {
                unregisterReceiver(callReceiver)
            } catch (e: Exception) {
            }
            receiverRegistered = false
        }
        executor.shutdownNow()
        MaxBubble.hide(applicationContext)
        MaxBus.listening.value = false
        MaxBus.busy.value = false
        MaxBus.level.value = 0f
        MaxBus.status.value = "Tap the mic to start"
        super.onDestroy()
    }

    companion object {
        const val SAMPLE_RATE = 16000
        const val CHANNEL_ID = "max_listening"
        const val NOTIF_ID = 1001
        const val ACTION_STOP = "com.vishal.max.ACTION_STOP"
    }
}
