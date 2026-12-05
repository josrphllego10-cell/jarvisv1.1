package com.jarvis.app

import android.app.*
import android.content.*
import android.graphics.Color
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.KeyEvent
import android.widget.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private lateinit var tts: TextToSpeech
    private lateinit var log: TextView
    private lateinit var input: EditText

    private val jokes = listOf(
        "Why do programmers prefer dark mode? Because light attracts bugs, sir.",
        "I would tell you a UDP joke, sir, but you might not get it.",
        "I tried to catch some fog earlier, sir. I mist."
    )

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        tts = TextToSpeech(this, this)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#05080f"))
            setPadding(32, 64, 32, 32)
        }
        root.addView(TextView(this).apply {
            text = "J.A.R.V.I.S."; textSize = 26f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#4fc3f7"))
        })
        log = TextView(this).apply { setTextColor(Color.WHITE); textSize = 16f }
        root.addView(ScrollView(this).apply { addView(log) }, LinearLayout.LayoutParams(-1, 0, 1f))
        input = EditText(this).apply {
            hint = "Type to Jarvis..."; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
        }
        root.addView(input)
        val row = LinearLayout(this)
        row.addView(Button(this).apply {
            text = "Send"; setOnClickListener { handle(input.text.toString()); input.setText("") }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Button(this).apply {
            text = "Mic"; setOnClickListener { listen() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row)
        setContentView(root)
    }

    override fun onInit(s: Int) {
        tts.language = Locale.UK
        tts.setPitch(0.85f); tts.setSpeechRate(0.95f)
        tts.voices?.filter { it.locale == Locale.UK && !it.isNetworkConnectionRequired }
            ?.firstOrNull { it.name.contains("gbd") || it.name.contains("gbb") || it.name.contains("male") }
            ?.let { tts.voice = it }
        say("At your service, sir.")
    }

    private fun say(t: String) {
        log.append("\nJarvis: $t\n")
        tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, "j")
    }

    private fun listen() {
        try {
            startActivityForResult(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM), 7)
        } catch (e: Exception) { say("Voice input is unavailable, sir.") }
    }

    @Deprecated("simple")
    override fun onActivityResult(r: Int, c: Int, d: Intent?) {
        super.onActivityResult(r, c, d)
        d?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { handle(it) }
    }

    private fun handle(raw: String) {
        if (raw.isBlank()) return
        log.append("\nYou: $raw\n")
        val t = raw.lowercase().replace(Regex("^(hello|hey|hi)?\\s*jarvis[,.!]?\\s*"), "").trim()
        val math = Regex("(-?\\d+(?:\\.\\d+)?)\\s*(plus|minus|times|multiplied by|divided by|x|\\+|-|\\*|/)\\s*(-?\\d+(?:\\.\\d+)?)").find(t)
        when {
            t.isEmpty() || t in listOf("hello", "hi", "hey") -> say("Yes, sir?")
            t.contains("how are you") -> say("Operating at full capacity, sir.")
            t.startsWith("open ") || t.startsWith("launch ") -> openApp(
                t.substringAfter(" ").replace(Regex("^the "), "").replace(Regex(" app$"), "").trim())
            t.contains("remind") || t.contains("alarm") || t.contains("timer") -> remind(t)
            t.contains("pause") || t.contains("stop music") -> key(KeyEvent.KEYCODE_MEDIA_PAUSE, "Paused, sir.")
            t.contains("next") -> key(KeyEvent.KEYCODE_MEDIA_NEXT, "Next track, sir.")
            t.contains("previous") -> key(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Previous track, sir.")
            t.contains("play") || t.contains("music") || t.contains("resume") ->
                key(KeyEvent.KEYCODE_MEDIA_PLAY, "Playing music, sir.")
            t.contains("time") -> say("It is " + SimpleDateFormat("h:mm a", Locale.US).format(Date()) + ", sir.")
            t.contains("date") || t.contains("day is") ->
                say("Today is " + SimpleDateFormat("EEEE, MMMM d", Locale.US).format(Date()) + ", sir.")
            t.contains("battery") -> say("Battery is at " +
                (getSystemService(BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) + " percent, sir.")
            t.contains("joke") -> say(jokes.random())
            t.contains("flashlight") || t.contains("torch") -> torch(!t.contains("off"))
            math != null -> {
                val a = math.groupValues[1].toDouble(); val c = math.groupValues[3].toDouble()
                val r = when (math.groupValues[2]) {
                    "plus", "+" -> a + c
                    "minus", "-" -> a - c
                    "divided by", "/" -> if (c == 0.0) { say("I cannot divide by zero, sir."); return } else a / c
                    else -> a * c
                }
                say("That would be " + (if (r == Math.floor(r)) r.toLong().toString() else "%.2f".format(r)) + ", sir.")
            }
            else -> say("I'm afraid I don't know that, sir.")
        }
    }

    private fun openApp(name: String) {
        val pm = packageManager
        val m = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .firstOrNull { it.loadLabel(pm).toString().contains(name, true) }
        val i = m?.let { pm.getLaunchIntentForPackage(it.activityInfo.packageName) }
        if (i != null) { say("Opening $name, sir."); startActivity(i) } else say("I could not find $name, sir.")
    }

    private fun remind(t: String) {
        val inM = Regex("(?:in|for) (\\d+)\\s*(second|minute|min|hour|hr)s?").find(t)
        val atM = Regex("at (\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.)?").find(t)
        val now = System.currentTimeMillis()
        val delay: Long = when {
            inM != null -> {
                val n = inM.groupValues[1].toLong()
                n * when (inM.groupValues[2]) { "second" -> 1000L; "hour", "hr" -> 3600000L; else -> 60000L }
            }
            atM != null -> {
                var h = atM.groupValues[1].toInt(); val m = atM.groupValues[2].ifEmpty { "0" }.toInt()
                val ap = atM.groupValues[3].replace(".", "")
                if (ap == "pm" && h < 12) h += 12
                if (ap == "am" && h == 12) h = 0
                val cal = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0)
                }
                while (cal.timeInMillis <= now) cal.add(Calendar.HOUR_OF_DAY, if (ap.isEmpty() && h < 12) 12 else 24)
                cal.timeInMillis - now
            }
            else -> { say("When should I remind you, sir?"); return }
        }
        var what = t
        listOfNotNull(inM, atM).forEach { what = what.replace(it.value, "") }
        what = what.replace(Regex("remind me|set an? (alarm|timer)|please"), "")
            .replace(Regex("^\\s*(to|for|about)\\s+"), "").trim()
        if (what.isEmpty()) what = "Your alarm"
        val i = Intent(this, ReminderReceiver::class.java).putExtra("t", what)
        val pi = PendingIntent.getBroadcast(this, (now % 100000).toInt(), i,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        (getSystemService(ALARM_SERVICE) as AlarmManager)
            .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, now + delay, pi)
        say("Reminder set, sir.")
    }

    private fun key(code: Int, msg: String) {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        say(msg)
    }

    private fun torch(on: Boolean) {
        try {
            val cm = getSystemService(CAMERA_SERVICE) as CameraManager
            cm.setTorchMode(cm.cameraIdList[0], on)
            say(if (on) "Flashlight on, sir." else "Flashlight off, sir.")
        } catch (e: Exception) { say("I could not reach the flashlight, sir.") }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("r", "Reminders", NotificationManager.IMPORTANCE_HIGH))
        nm.notify(System.nanoTime().toInt(), Notification.Builder(c, "r")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Jarvis reminder").setContentText(i.getStringExtra("t"))
            .setAutoCancel(true).build())
    }
}
