package com.jarvis.app

import android.app.*
import android.content.*
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.KeyEvent
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private lateinit var tts: TextToSpeech
    private lateinit var log: TextView
    private lateinit var input: EditText
    private lateinit var keyBox: EditText
    private val prefs by lazy { getSharedPreferences("j", MODE_PRIVATE) }
    private val history = JSONArray()

    private val sys = """You are JARVIS, Tony Stark's polite British AI butler. Address the user as "sir". Keep replies under 30 words because they are spoken aloud. Reply ONLY with JSON: {"say":"...","action":"none|open_app|remind|music","app":"app name","minutes":0,"text":"reminder text"}. Use open_app to open an app, remind with minutes from now, and music to play or resume music."""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        tts = TextToSpeech(this, this)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        val blue = Color.parseColor("#4fc3f7")
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#05080f"))
            setPadding(32, 64, 32, 32)
        }
        root.addView(TextView(this).apply {
            text = "J.A.R.V.I.S."; textSize = 26f; setTextColor(blue); gravity = Gravity.CENTER
        })
        keyBox = EditText(this).apply {
            hint = "Anthropic API key"; setText(prefs.getString("key", ""))
            setTextColor(Color.WHITE); setHintTextColor(Color.GRAY); textSize = 12f; inputType = 129
        }
        root.addView(keyBox)
        log = TextView(this).apply { setTextColor(Color.WHITE); textSize = 16f }
        root.addView(ScrollView(this).apply { addView(log) },
            LinearLayout.LayoutParams(-1, 0, 1f))
        input = EditText(this).apply {
            hint = "Type to Jarvis..."; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
        }
        root.addView(input)
        val row = LinearLayout(this)
        row.addView(Button(this).apply {
            text = "Send"; setOnClickListener { send(input.text.toString()); input.setText("") }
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
        d?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { send(it) }
    }

    private fun send(text: String) {
        if (text.isBlank()) return
        val key = keyBox.text.toString().trim()
        prefs.edit().putString("key", key).apply()
        log.append("\nYou: $text\n")
        thread {
            try {
                val j = ask(text, key)
                runOnUiThread { say(j.optString("say", "Done, sir.")); act(j) }
            } catch (e: Exception) {
                runOnUiThread { say("I could not reach my servers, sir. Please check the API key and connection.") }
            }
        }
    }

    private fun ask(text: String, key: String): JSONObject {
        history.put(JSONObject().put("role", "user").put("content", text))
        while (history.length() > 16) { history.remove(0); history.remove(0) }
        val body = JSONObject().put("model", "claude-haiku-5-5").put("max_tokens", 400)
            .put("system", sys).put("messages", history)
        val c = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("content-type", "application/json")
        c.setRequestProperty("x-api-key", key)
        c.setRequestProperty("anthropic-version", "2023-06-01")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val s = (if (c.responseCode in 200..299) c.inputStream else c.errorStream).bufferedReader().readText()
        val reply = JSONObject(s).getJSONArray("content").getJSONObject(0).getString("text")
        history.put(JSONObject().put("role", "assistant").put("content", reply))
        return JSONObject(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1))
    }

    private fun act(j: JSONObject) {
        when (j.optString("action")) {
            "open_app" -> openApp(j.optString("app"))
            "remind" -> remind(j.optInt("minutes", 1), j.optString("text"))
            "music" -> music()
        }
    }

    private fun openApp(name: String) {
        val pm = packageManager
        val m = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .firstOrNull { it.loadLabel(pm).toString().contains(name, true) }
        val i = m?.let { pm.getLaunchIntentForPackage(it.activityInfo.packageName) }
        if (i != null) startActivity(i) else say("I could not find $name, sir.")
    }

    private fun remind(min: Int, text: String) {
        val i = Intent(this, ReminderReceiver::class.java).putExtra("t", text)
        val pi = PendingIntent.getBroadcast(this, (System.currentTimeMillis() % 100000).toInt(), i,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        (getSystemService(ALARM_SERVICE) as AlarmManager).setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + min * 60000L, pi)
    }

    private fun music() {
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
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
