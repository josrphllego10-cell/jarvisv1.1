package com.jarvis.app

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.KeyEvent
import android.widget.*
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

fun voiceSetup(tts: TextToSpeech) {
    tts.language = Locale.UK
    tts.setPitch(0.85f); tts.setSpeechRate(0.95f)
    tts.voices?.filter { it.locale == Locale.UK && !it.isNetworkConnectionRequired }
        ?.firstOrNull { it.name.contains("gbd") || it.name.contains("gbb") || it.name.contains("male") }
        ?.let { tts.voice = it }
}

class Brain(private val c: Context, private val say: (String) -> Unit) {
    private val jokes = listOf(
        "Why do programmers prefer dark mode? Because light attracts bugs, sir.",
        "I would tell you a UDP joke, sir, but you might not get it.",
        "I tried to catch some fog earlier, sir. I mist."
    )

    fun handle(raw: String) {
        if (raw.isBlank()) return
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
                (c.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) + " percent, sir.")
            t.contains("joke") -> say(jokes.random())
            t.contains("flashlight") || t.contains("torch") -> torch(!t.contains("off"))
            math != null -> {
                val a = math.groupValues[1].toDouble(); val d = math.groupValues[3].toDouble()
                val r = when (math.groupValues[2]) {
                    "plus", "+" -> a + d
                    "minus", "-" -> a - d
                    "divided by", "/" -> if (d == 0.0) { say("I cannot divide by zero, sir."); return } else a / d
                    else -> a * d
                }
                say("That would be " + (if (r == Math.floor(r)) r.toLong().toString() else "%.2f".format(r)) + ", sir.")
            }
            else -> say("I'm afraid I don't know that, sir.")
        }
    }

    private fun openApp(name: String) {
        val pm = c.packageManager
        val m = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .firstOrNull { it.loadLabel(pm).toString().contains(name, true) }
        val i = m?.let { pm.getLaunchIntentForPackage(it.activityInfo.packageName) }
        if (i != null) {
            say("Opening $name, sir.")
            try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) {}
        } else say("I could not find $name, sir.")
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
        val i = Intent(c, ReminderReceiver::class.java).putExtra("t", what)
        val pi = PendingIntent.getBroadcast(c, (now % 100000).toInt(), i,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
            .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, now + delay, pi)
        say("Reminder set, sir.")
    }

    private fun key(code: Int, msg: String) {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        say(msg)
    }

    private fun torch(on: Boolean) {
        try {
            val cm = c.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            cm.setTorchMode(cm.cameraIdList[0], on)
            say(if (on) "Flashlight on, sir." else "Flashlight off, sir.")
        } catch (e: Exception) { say("I could not reach the flashlight, sir.") }
    }
}

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private lateinit var tts: TextToSpeech
    private lateinit var log: TextView
    private lateinit var input: EditText
    private lateinit var wakeBtn: Button
    private lateinit var brain: Brain
    private val prefs by lazy { getSharedPreferences("j", MODE_PRIVATE) }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        tts = TextToSpeech(this, this)
        brain = Brain(this) { say(it) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#05080f"))
            setPadding(32, 64, 32, 32)
        }
        root.addView(TextView(this).apply {
            text = "J.A.R.V.I.S."; textSize = 26f; gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#4fc3f7"))
        })
        wakeBtn = Button(this).apply {
            text = if (prefs.getBoolean("wake", false)) "Wake word: ON" else "Wake word: OFF"
            setOnClickListener { toggleWake() }
        }
        root.addView(wakeBtn)
        log = TextView(this).apply { setTextColor(Color.WHITE); textSize = 16f }
        root.addView(ScrollView(this).apply { addView(log) }, LinearLayout.LayoutParams(-1, 0, 1f))
        input = EditText(this).apply {
            hint = "Type to Jarvis..."; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
        }
        root.addView(input)
        val row = LinearLayout(this)
        row.addView(Button(this).apply {
            text = "Send"; setOnClickListener { run(input.text.toString()); input.setText("") }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Button(this).apply {
            text = "Mic"; setOnClickListener { listen() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(row)
        setContentView(root)
    }

    override fun onInit(s: Int) {
        voiceSetup(tts)
        say("At your service, sir.")
    }

    private fun say(t: String) {
        log.append("\nJarvis: $t\n")
        tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, "j")
    }

    private fun run(t: String) {
        if (t.isBlank()) return
        log.append("\nYou: $t\n")
        brain.handle(t)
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
        d?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { run(it) }
    }

    private fun toggleWake() {
        if (prefs.getBoolean("wake", false)) {
            stopService(Intent(this, WakeService::class.java))
            prefs.edit().putBoolean("wake", false).apply()
            wakeBtn.text = "Wake word: OFF"
            say("Wake word disabled, sir.")
        } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            val p = mutableListOf(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) p.add("android.permission.POST_NOTIFICATIONS")
            requestPermissions(p.toTypedArray(), 2)
        } else startWake()
    }

    override fun onRequestPermissionsResult(r: Int, p: Array<out String>, g: IntArray) {
        super.onRequestPermissionsResult(r, p, g)
        if (r == 2 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startWake()
        else if (r == 2) say("I need microphone permission to hear you, sir.")
    }

    private fun startWake() {
        startForegroundService(Intent(this, WakeService::class.java))
        prefs.edit().putBoolean("wake", true).apply()
        wakeBtn.text = "Wake word: ON"
        say("Listening for Hello Jarvis, sir.")
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow 'Display over other apps' so Jarvis can open apps", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
    }
}

class WakeService : Service(), RecognitionListener {
    private var sr: SpeechRecognizer? = null
    private lateinit var tts: TextToSpeech
    private lateinit var brain: Brain
    private val h = Handler(Looper.getMainLooper())
    private var awaiting = false
    private var spoke = false

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("w", "Jarvis listening", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "w").setContentTitle("Jarvis is listening")
            .setContentText("Say \"Hello Jarvis\"").setSmallIcon(android.R.drawable.ic_btn_speak_now).build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(1, n)
        tts = TextToSpeech(this) { voiceSetup(tts) }
        brain = Brain(this) { t -> spoke = true; tts.speak(t, TextToSpeech.QUEUE_FLUSH, null, "w") }
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        h.post { begin() }
        return START_STICKY
    }

    private fun begin() {
        sr?.destroy()
        sr = SpeechRecognizer.createSpeechRecognizer(this).apply { setRecognitionListener(this@WakeService) }
        sr?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName))
    }

    private fun again(ms: Long) {
        h.removeCallbacksAndMessages(null)
        h.postDelayed({ begin() }, if (spoke) 1800 else ms)
        spoke = false
    }

    override fun onResults(b: Bundle?) {
        val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.lowercase() ?: ""
        if (awaiting) {
            awaiting = false
            if (t.isNotBlank()) brain.handle(t)
        } else {
            val m = Regex("jarvis|travis").find(t)
            if (m != null) {
                val cmd = t.substring(m.range.last + 1).trim()
                if (cmd.isBlank()) { awaiting = true; spoke = true; tts.speak("Yes, sir?", TextToSpeech.QUEUE_FLUSH, null, "w") }
                else brain.handle(cmd)
            }
        }
        again(300)
    }

    override fun onError(e: Int) { awaiting = awaiting && e == SpeechRecognizer.ERROR_NO_MATCH; again(if (e == 6 || e == 7) 300 else 1500) }
    override fun onReadyForSpeech(p: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(v: Float) {}
    override fun onBufferReceived(b: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onPartialResults(b: Bundle?) {}
    override fun onEvent(t: Int, b: Bundle?) {}
    override fun onBind(i: Intent?): IBinder? = null

    override fun onDestroy() {
        h.removeCallbacksAndMessages(null)
        sr?.destroy(); tts.shutdown()
        super.onDestroy()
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
