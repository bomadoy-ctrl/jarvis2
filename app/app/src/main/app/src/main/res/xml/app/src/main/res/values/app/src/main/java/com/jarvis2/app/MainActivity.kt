package com.jarvis2.app

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.AlarmClock
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.random.Random

object Lg {
    private var done = false
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun file(c: Context) = File(c.filesDir, "log.txt")

    @Synchronized
    fun add(c: Context, s: String) {
        try {
            val f = file(c)
            if (f.exists() && f.length() > 30000) {
                f.writeText(f.readText().takeLast(10000))
            }
            f.appendText(fmt.format(Date()) + " " + s + "\n")
        } catch (e: Exception) {
        }
    }

    fun install(c: Context) {
        if (done) return
        done = true
        val app = c.applicationContext
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            add(app, "XATO: " + e.stackTraceToString().take(1500))
            old?.uncaughtException(t, e)
        }
    }
}

object Torch {
    fun set(c: Context, on: Boolean): Boolean {
        return try {
            val cm = c.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                val ch = cm.getCameraCharacteristics(it)
                ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                    ch.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }
            if (id == null) {
                Lg.add(c, "Fonar topilmadi")
                false
            } else {
                cm.setTorchMode(id, on)
                true
            }
        } catch (e: Throwable) {
            Lg.add(c, "Fonar xatosi: $e")
            false
        }
    }
}

object Translit {
    private val pairs = listOf(
        "sh" to "ш", "ch" to "ч", "yo" to "ё", "yu" to "ю",
        "ya" to "я", "kh" to "х", "zh" to "ж", "ts" to "ц"
    )
    private val single = mapOf(
        'a' to "а", 'b' to "б", 'c' to "к", 'd' to "д", 'e' to "е", 'f' to "ф",
        'g' to "г", 'h' to "х", 'i' to "и", 'j' to "дж", 'k' to "к", 'l' to "л",
        'm' to "м", 'n' to "н", 'o' to "о", 'p' to "п", 'q' to "к", 'r' to "р",
        's' to "с", 't' to "т", 'u' to "у", 'v' to "в", 'w' to "в", 'x' to "кс",
        'y' to "й", 'z' to "з"
    )

    fun toRu(src: String): String {
        val s = src.trim()
        if (s.isEmpty()) return ""
        if (s.any { it in 'а'..'я' || it in 'А'..'Я' || it == 'ё' || it == 'Ё' }) return s
        val low = s.lowercase(Locale.ROOT)
            .replace("'", "")
            .replace("ʻ", "")
            .replace("’", "")
            .replace("‘", "")
            .replace("`", "")
        val sb = StringBuilder()
        var i = 0
        while (i < low.length) {
            var done = false
            if (i + 1 < low.length) {
                val two = low.substring(i, i + 2)
                val p = pairs.firstOrNull { it.first == two }
                if (p != null) {
                    sb.append(p.second)
                    i += 2
                    done = true
                }
            }
            if (!done) {
                val ch = low[i]
                sb.append(single[ch] ?: ch.toString())
                i++
            }
        }
        return sb.toString().replaceFirstChar { it.uppercase() }
    }
}

object ContactBook {
    fun nameOf(c: Context, number: String): String? {
        try {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(number)
            )
            c.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cur ->
                if (cur.moveToFirst()) return cur.getString(0)
            }
        } catch (e: Exception) {
        }
        return null
    }

    fun find(c: Context, spoken: String): Pair<String, String>? {
        try {
            val w = spoken.lowercase(Locale.ROOT).replace('ё', 'е').trim()
                .split(" ").firstOrNull() ?: return null
            if (w.length < 2) return null
            val stem = w.take(maxOf(3, w.length - 2))
            c.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null,
                null,
                null
            )?.use { cur ->
                while (cur.moveToNext()) {
                    val name = cur.getString(0) ?: continue
                    val num = cur.getString(1) ?: continue
                    val ru = Translit.toRu(name).lowercase(Locale.ROOT).replace('ё', 'е')
                    if (ru.split(" ").any { it.startsWith(stem) }) return Pair(name, num)
                }
            }
        } catch (e: Exception) {
        }
        return null
    }
}

object Nums {
    private val m = mapOf(
        "ноль" to 0, "один" to 1, "одна" to 1, "одну" to 1, "два" to 2, "две" to 2,
        "три" to 3, "четыре" to 4, "пять" to 5, "шесть" to 6, "семь" to 7,
        "восемь" to 8, "девять" to 9, "десять" to 10, "одиннадцать" to 11,
        "двенадцать" to 12, "тринадцать" to 13, "четырнадцать" to 14,
        "пятнадцать" to 15, "шестнадцать" to 16, "семнадцать" to 17,
        "восемнадцать" to 18, "девятнадцать" to 19, "двадцать" to 20,
        "тридцать" to 30, "сорок" to 40, "пятьдесят" to 50, "шестьдесят" to 60,
        "семьдесят" to 70, "восемьдесят" to 80, "девяносто" to 90, "сто" to 100,
        "двести" to 200, "триста" to 300, "четыреста" to 400, "пятьсот" to 500,
        "шестьсот" to 600, "семьсот" to 700, "восемьсот" to 800, "девятьсот" to 900
    )

    private fun typeOf(v: Int): Int {
        return when {
            v in 10..19 -> 0
            v in 0..9 -> 1
            v in 20..90 -> 2
            else -> 3
        }
    }

    fun values(text: String): List<Int> {
        val out = ArrayList<Int>()
        var cur = -1
        var lastType = -1
        val toks = text.lowercase(Locale.ROOT).replace('ё', 'е').split(" ", ",", ".")
        for (raw in toks) {
            val t = raw.trim()
            if (t.isEmpty()) continue
            val d = t.toIntOrNull()
            val v = d ?: m[t]
            if (v == null) {
                if (cur >= 0) {
                    out.add(cur)
                    cur = -1
                    lastType = -1
                }
                continue
            }
            if (d != null) {
                if (cur >= 0) {
                    out.add(cur)
                    cur = -1
                    lastType = -1
                }
                out.add(v)
                continue
            }
            val ty = typeOf(v)
            if (cur >= 0 && lastType != 0 && ty < lastType) {
                cur += v
                lastType = ty
            } else {
                if (cur >= 0) out.add(cur)
                cur = v
                lastType = ty
            }
        }
        if (cur >= 0) out.add(cur)
        return out
    }

    fun calc(text: String): String? {
        val toks = ArrayList<Any>()
        var cur = -1
        var lastType = -1
        fun flush() {
            if (cur >= 0) {
                toks.add(cur)
                cur = -1
                lastType = -1
            }
        }
        val parts = text.lowercase(Locale.ROOT).replace('ё', 'е').split(" ", ",")
        for (raw in parts) {
            val t = raw.trim()
            if (t.isEmpty()) continue
            val d = t.toIntOrNull()
            val v = d ?: m[t]
            if (v != null) {
                if (d != null) {
                    flush()
                    toks.add(v)
                    continue
                }
                val ty = typeOf(v)
                if (cur >= 0 && lastType != 0 && ty < lastType) {
                    cur += v
                    lastType = ty
                } else {
                    flush()
                    cur = v
                    lastType = ty
                }
                continue
            }
            val op: Char? = when {
                t.startsWith("плюс") || t.startsWith("прибав") -> '+'
                t.startsWith("минус") || t.startsWith("вычест") -> '-'
                t.startsWith("умнож") -> '*'
                t.startsWith("раздел") || t.startsWith("подел") || t == "делить" -> '/'
                t == "на" -> {
                    val last = toks.lastOrNull()
                    if (last == '*' || last == '/') null else '*'
                }
                else -> null
            }
            if (op != null) {
                flush()
                toks.add(op)
            } else if (t != "на") {
                flush()
            }
        }
        flush()
        if (toks.size < 3) return null
        val first = toks[0]
        if (first !is Int) return null
        var current = first.toDouble()
        val terms = ArrayList<Double>()
        val pm = ArrayList<Char>()
        var i = 1
        while (i + 1 < toks.size) {
            val o = toks[i]
            val nn = toks[i + 1]
            if (o !is Char || nn !is Int) return null
            val x = nn.toDouble()
            when (o) {
                '*' -> current *= x
                '/' -> {
                    if (x == 0.0) return "На ноль делить нельзя"
                    current /= x
                }
                else -> {
                    terms.add(current)
                    pm.add(o)
                    current = x
                }
            }
            i += 2
        }
        terms.add(current)
        var res = terms[0]
        for (k in pm.indices) {
            res = if (pm[k] == '+') res + terms[k + 1] else res - terms[k + 1]
        }
        val txt = if (res == Math.floor(res) && Math.abs(res) < 1e12) {
            res.toLong().toString()
        } else {
            String.format(Locale.US, "%.2f", res)
        }
        return "Будет $txt"
    }
}

class Parsed(val kind: String, val arg: String = "", val n: Int = 0)

object Cmds {
    private val wakeWords = listOf(
        "джарви", "жарви", "джарве", "жарве", "джерви", "чарви", "дарвис"
    )
    private val torch = listOf("фонар", "фанар", "фонер", "фанер")
    private val offWords = listOf("выключ", "отключ", "погас", "потуш", "выруб", "убери")
    private val onWords = listOf("включ", "зажг", "засвет", "запал", "освети")

    private fun norm(raw: String): String = raw.lowercase(Locale.ROOT).replace('ё', 'е').trim()

    fun hasWake(raw: String): Boolean {
        val c = norm(raw).replace(" ", "")
        return wakeWords.any { c.contains(it) }
    }

    fun noWake(k: String): Boolean = k == "torch_on" || k == "torch_off"

    private fun after(t: String, key: String): String? {
        val i = t.indexOf(key)
        if (i < 0) return null
        return t.substring(i + key.length).trim()
    }

    private fun has(t: String, vararg keys: String): Boolean = keys.any { t.contains(it) }

    private fun duration(t: String): Pair<Int, String>? {
        if (t.contains("полчаса")) return Pair(1800, "")
        val toks = t.split(" ").filter { it.isNotEmpty() }
        var unitIdx = -1
        var mult = 60
        for ((i, w) in toks.withIndex()) {
            if (w.startsWith("секунд")) {
                unitIdx = i
                mult = 1
                break
            }
            if (w.startsWith("минут")) {
                unitIdx = i
                mult = 60
                break
            }
            if (w.startsWith("час")) {
                unitIdx = i
                mult = 3600
                break
            }
        }
        if (unitIdx < 0) return null
        val before = toks.subList(0, unitIdx).joinToString(" ")
        val v = Nums.values(before).lastOrNull() ?: 1
        val rest = toks.drop(unitIdx + 1).joinToString(" ")
        return Pair(v * mult, rest)
    }

    fun parse(raw: String): Parsed? {
        val t = norm(raw)
        if (t.isEmpty()) return null
        val compact = t.replace(" ", "").replace("-", "")

        if (torch.any { t.contains(it) }) {
            if (offWords.any { t.contains(it) }) return Parsed("torch_off")
            if (onWords.any { t.contains(it) }) return Parsed("torch_on")
            return null
        }
        if (has(t, "режим вождения", "я за рулем", "я еду")) return Parsed("mode_drive")
        if (has(t, "режим сна", "спокойной ночи")) return Parsed("mode_sleep")

        val note = after(t, "запомни")
        if (note != null) return Parsed("note", note)
        if (has(t, "что ты помнишь", "мои заметки", "прочитай заметки")) return Parsed("notes")
        if (has(t, "забудь все", "удали заметки", "очисти заметки")) return Parsed("clear_notes")
        if (has(t, "кто мне звонил", "кто звонил", "пропущенн")) return Parsed("missed")
        val call = after(t, "позвони")
        if (call != null) return Parsed("call", call.removePrefix("ть").trim())

        val ci = t.indexOf("коммент")
        if (ci >= 0) {
            val sp = t.indexOf(' ', ci)
            return Parsed("comment", if (sp < 0) "" else t.substring(sp + 1).trim())
        }
        val typed = after(t, "введи") ?: after(t, "напечатай")
        if (typed != null) return Parsed("type", typed)
        if (has(t, "отправь", "отправить")) return Parsed("send")
        val click = after(t, "нажми") ?: after(t, "кликни") ?: after(t, "нажать")
        if (click != null) {
            val c2 = click.removePrefix("на ").trim()
            return if (c2.isEmpty()) Parsed("tap") else Parsed("click", c2)
        }
        if (has(t, "что на экране", "прочитай экран", "что написано на экране")) return Parsed("read")
        if (has(t, "лайк", "нравится")) return Parsed("like")
        if (t.contains("подпис")) return Parsed("subscribe")
        if (has(t, "перемотай", "промотай")) {
            return Parsed(if (t.contains("назад")) "seek_back" else "seek_fwd")
        }
        val video = has(t, "видео", "ролик", "шорт")
        if (t.contains("следующ") && video) return Parsed("next_video")
        if (t.contains("предыдущ") && video) return Parsed("prev_video")
        if (t.contains("следующ") && has(t, "песн", "трек")) return Parsed("media_next")
        if (t.contains("предыдущ") && has(t, "песн", "трек")) return Parsed("media_prev")
        if (has(t, "пауза", "паузу", "продолжи", "играй", "воспроизведи", "останови музыку")) {
            return Parsed("media_play")
        }
        if (has(t, "быстрые настройки", "быстрые")) return Parsed("quick")
        if (has(t, "уведомлени", "шторк")) return Parsed("notif")
        if (has(t, "скриншот", "снимок экрана")) return Parsed("shot")
        if (has(t, "заблокируй", "блокировк")) return Parsed("lock")
        if (has(t, "недавние", "последние приложения")) return Parsed("recents")
        if (has(t, "домой", "главный экран", "на главную")) return Parsed("home")
        if (has(t, "назад", "вернись")) return Parsed("back")
        if (t.contains("вниз")) return Parsed("scroll_down")
        if (t.contains("вверх")) return Parsed("scroll_up")
        if (has(t, "влево", "налево")) return Parsed("scroll_left")
        if (has(t, "вправо", "направо")) return Parsed("scroll_right")

        if (t.contains("таймер")) {
            val d = duration(t) ?: return Parsed("timer_ask")
            return Parsed("timer", "", d.first)
        }
        if (t.contains("напомни")) {
            val d = duration(t) ?: return Parsed("timer_ask")
            return Parsed("remind", d.second, d.first)
        }
        if (t.contains("будильник")) {
            val v = Nums.values(after(t, " на ") ?: t)
            if (v.isEmpty()) return Parsed("alarm_ask")
            var hh = v[0]
            val mm = if (v.size > 1) v[1] else 0
            if ((t.contains("вечера") || t.contains("дня")) && hh in 1..11) hh += 12
            if (hh > 23 || mm > 59) return Parsed("alarm_ask")
            return Parsed("alarm", "$hh:$mm")
        }
        if (has(t, "сколько будет", "посчитай", "вычисли", "сколько получится")) {
            val r = Nums.calc(t) ?: return Parsed("calc_ask")
            return Parsed("calc", r)
        }

        if (compact.contains("галере")) return Parsed("gallery")
        if (compact.contains("камер")) return Parsed("camera")
        if (compact.contains("вайфай") || compact.contains("wifi") || compact.contains("интернет")) {
            return Parsed("wifi")
        }
        val open = after(t, "открой") ?: after(t, "запусти")
        if (open != null) return if (open.isEmpty()) null else Parsed("open", open)

        if (has(t, "брось монет", "орел или решка", "подбрось монет")) return Parsed("coin")
        if (t.contains("кубик")) return Parsed("dice")
        if (has(t, "анекдот", "шутк")) return Parsed("joke")
        if (t.contains("факт")) return Parsed("fact")
        if (has(t, "кто ты", "как тебя зовут")) return Parsed("who")
        if (t.contains("как дела")) return Parsed("how")
        if (has(t, "привет", "здравствуй")) return Parsed("hello")
        if (t.contains("спасибо")) return Parsed("thanks")
        if (t.contains("повтори")) return Parsed("repeat")
        if (has(t, "время", "времени", "который час")) return Parsed("time")
        if (has(t, "заряд", "батаре", "процент")) return Parsed("battery")
        if (has(t, "громче", "прибавь")) return Parsed("vol_up")
        if (has(t, "тише", "убавь")) return Parsed("vol_down")
        return null
    }
}

object CallCmd {
    private val no = listOf(
        "не бери", "не отвечай", "не надо", "сбрось", "сбросить",
        "отклони", "отклонить", "отбой", "отмена"
    )
    private val yes = listOf(
        "возьми", "возьмите", "ответь", "ответить", "прими",
        "принять", "бери", "отвечай"
    )

    fun parse(raw: String): Boolean? {
        val t = raw.lowercase(Locale.ROOT).replace('ё', 'е')
        if (no.any { t.contains(it) }) return false
        if (yes.any { t.contains(it) }) return true
        return null
    }
}

object CallBus {
    @Volatile
    var listener: ((String?) -> Unit)? = null

    @Volatile
    var endListener: (() -> Unit)? = null

    fun ring(name: String?) {
        listener?.invoke(name)
    }

    fun end() {
        endListener?.invoke()
    }
}

object SmsBus {
    @Volatile
    var listener: ((String?, String) -> Unit)? = null
}

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        try {
            val msgs = Telephony.Sms.Intents.getMessagesFromIntent(i)
            if (msgs == null || msgs.isEmpty()) return
            val from = msgs[0].originatingAddress ?: ""
            val body = msgs.joinToString("") { it.messageBody ?: "" }
            val name = if (from.isEmpty()) null else ContactBook.nameOf(c, from)
            SmsBus.listener?.invoke(name, body)
        } catch (e: Throwable) {
            Lg.add(c, "SMS xatosi: $e")
        }
    }
}

class CallReceiver : BroadcastReceiver() {
    companion object {
        @Volatile
        var announced = false

        @Volatile
        var seq = 0
    }

    override fun onReceive(c: Context, i: Intent) {
        if (i.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = i.getStringExtra(TelephonyManager.EXTRA_STATE)
        if (state == TelephonyManager.EXTRA_STATE_RINGING) {
            val number = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            if (!number.isNullOrEmpty()) {
                if (!announced) {
                    announced = true
                    CallBus.ring(ContactBook.nameOf(c, number))
                }
            } else {
                val id = ++seq
                Handler(Looper.getMainLooper()).postDelayed({
                    if (id == seq && !announced) {
                        announced = true
                        CallBus.ring(null)
                    }
                }, 1500)
            }
        } else {
            announced = false
            seq++
            CallBus.end()
        }
    }
}

class OrbView(c: Context) : View(c) {
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val core = Paint(Paint.ANTI_ALIAS_FLAG)
    private var scale = 0.85f
    private var anim: ValueAnimator? = null

    fun start() {
        val a = ValueAnimator.ofFloat(0.8f, 1.0f)
        a.duration = 900
        a.repeatCount = ValueAnimator.INFINITE
        a.repeatMode = ValueAnimator.REVERSE
        a.addUpdateListener {
            scale = it.animatedValue as Float
            invalidate()
        }
        anim = a
        a.start()
    }

    fun stop() {
        anim?.cancel()
        anim = null
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(cx, cy) * scale
        glow.shader = RadialGradient(
            cx, cy, r,
            intArrayOf(Color.argb(170, 0, 200, 255), Color.argb(70, 0, 120, 255), Color.argb(0, 0, 80, 255)),
            floatArrayOf(0f, 0.6f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, glow)
        val rc = r * 0.55f
        core.shader = RadialGradient(
            cx, cy, rc,
            intArrayOf(Color.argb(255, 225, 250, 255), Color.argb(255, 0, 190, 255), Color.argb(220, 0, 110, 255)),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, rc, core)
    }
}

class ControlService : AccessibilityService() {
    companion object {
        @Volatile
        var instance: ControlService? = null
    }

    private val h = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        instance = this
        Lg.install(this)
        Lg.add(this, "Boshqaruv xizmati ulandi")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    fun global(a: Int): Boolean {
        return try {
            performGlobalAction(a)
        } catch (e: Throwable) {
            false
        }
    }

    private fun gesture(p: Path, dur: Long): Boolean {
        return try {
            val g = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(p, 0, dur))
                .build()
            dispatchGesture(g, null, null)
        } catch (e: Throwable) {
            Lg.add(this, "Gesture xatosi: $e")
            false
        }
    }

    fun tap(x: Float, y: Float): Boolean {
        val p = Path()
        p.moveTo(x, y)
        return gesture(p, 60)
    }

    fun doubleTap(x: Float, y: Float) {
        tap(x, y)
        h.postDelayed({ tap(x, y) }, 140)
    }

    private fun wh(): Pair<Float, Float> {
        val m = resources.displayMetrics
        return Pair(m.widthPixels.toFloat(), m.heightPixels.toFloat())
    }

    fun swipe(dir: String): Boolean {
        val (w, hh) = wh()
        val p = Path()
        when (dir) {
            "up" -> {
                p.moveTo(w / 2, hh * 0.75f)
                p.lineTo(w / 2, hh * 0.25f)
            }
            "down" -> {
                p.moveTo(w / 2, hh * 0.25f)
                p.lineTo(w / 2, hh * 0.75f)
            }
            "left" -> {
                p.moveTo(w * 0.8f, hh / 2)
                p.lineTo(w * 0.2f, hh / 2)
            }
            "right" -> {
                p.moveTo(w * 0.2f, hh / 2)
                p.lineTo(w * 0.8f, hh / 2)
            }
            else -> return false
        }
        return gesture(p, 280)
    }

    fun tapCenter(): Boolean {
        val (w, hh) = wh()
        return tap(w / 2, hh / 2)
    }

    fun seek(forward: Boolean) {
        val (w, hh) = wh()
        val y = if (w > hh) hh / 2 else hh * 0.22f
        doubleTap(if (forward) w * 0.85f else w * 0.15f, y)
    }

    private fun walk(n: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int) {
        if (n == null || depth > 40 || out.size > 500) return
        out.add(n)
        for (i in 0 until n.childCount) walk(n.getChild(i), out, depth + 1)
    }

    private fun nodes(): List<AccessibilityNodeInfo> {
        val l = ArrayList<AccessibilityNodeInfo>()
        try {
            walk(rootInActiveWindow, l, 0)
        } catch (e: Throwable) {
            Lg.add(this, "Ekranni o'qish xatosi: $e")
        }
        return l
    }

    private fun label(n: AccessibilityNodeInfo): String {
        val a = n.text?.toString() ?: ""
        val b = n.contentDescription?.toString() ?: ""
        return (a + " " + b).lowercase(Locale.ROOT).replace('ё', 'е')
    }

    private fun clickNode(n: AccessibilityNodeInfo): Boolean {
        var p: AccessibilityNodeInfo? = n
        var d = 0
        while (p != null && d < 8) {
            if (p.isClickable && p.isEnabled) {
                if (p.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
            p = p.parent
            d++
        }
        val r = Rect()
        n.getBoundsInScreen(r)
        if (r.width() > 0 && r.height() > 0) {
            return tap(r.exactCenterX(), r.exactCenterY())
        }
        return false
    }

    fun clickAny(words: List<String>, exclude: List<String> = emptyList()): Boolean {
        val all = nodes()
        for (w in words) {
            for (n in all) {
                if (n.isPassword) continue
                val lab = label(n)
                if (lab.contains(w) && !exclude.any { lab.contains(it) }) {
                    if (clickNode(n)) return true
                }
            }
        }
        return false
    }

    fun typeText(s: String): Boolean {
        val root = rootInActiveWindow ?: return false
        var target: AccessibilityNodeInfo? = try {
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        } catch (e: Throwable) {
            null
        }
        if (target == null || !target.isEditable) {
            target = nodes().firstOrNull { it.isEditable && it.isVisibleToUser }
        }
        val t = target ?: return false
        if (t.isPassword) return false
        val old = if (t.isShowingHintText) "" else (t.text?.toString() ?: "")
        val txt = if (old.isEmpty()) s else "$old $s"
        val b = Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, txt)
        return t.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    fun screenText(): String {
        val sb = StringBuilder()
        for (n in nodes()) {
            if (n.isPassword) continue
            val t = n.text?.toString()
            if (!t.isNullOrBlank() && t.length < 80) {
                sb.append(t).append(". ")
                if (sb.length > 300) break
            }
        }
        return sb.toString()
    }

    fun comment(text: String): String {
        if (text.isEmpty()) return "Что написать в комментарии?"
        val field = listOf("добавьте комментарий", "добавить комментарий", "add a comment", "add comment")
        if (clickAny(field)) {
            h.postDelayed({ Lg.add(this, "Komment yozildi: " + typeText(text)) }, 1000)
            return "Пишу комментарий. Скажите: отправь"
        }
        if (clickAny(listOf("комментар", "comment"))) {
            h.postDelayed({
                clickAny(field)
                h.postDelayed({ Lg.add(this, "Komment yozildi: " + typeText(text)) }, 1000)
            }, 1200)
            return "Открываю комментарии. Скажите: отправь"
        }
        return "Не нашёл комментарии на экране"
    }
}

class ListenService : Service() {
    private var thread: Thread? = null

    @Volatile
    private var running = false
    private var wl: PowerManager.WakeLock? = null
    private var tts: TextToSpeech? = null

    @Volatile
    private var ttsReady = false

    @Volatile
    private var muteUntil = 0L

    @Volatile
    private var callUntil = 0L

    @Volatile
    private var ringPending = false

    @Volatile
    private var activeUntil = 0L

    @Volatile
    private var needReset = false

    @Volatile
    private var lastSaid = ""
    private var batReg = false
    private val main = Handler(Looper.getMainLooper())
    private var orb: OrbView? = null
    private var wm: WindowManager? = null

    private val jokes = listOf(
        "Программист пошёл в магазин. Жена говорит: купи хлеб, и если будут яйца, возьми десяток. Он вернулся с десятью хлебами. Яйца были.",
        "Телефон спрашивает у зарядки: ты меня любишь? Зарядка отвечает: ты мне нужен на сто процентов.",
        "Лучший друг батарейки это розетка, а лучший друг человека это вайфай."
    )
    private val facts = listOf(
        "Первое в мире сообщение смс было отправлено в тысяча девятьсот девяносто втором году.",
        "Название блютуз произошло от прозвища датского короля Харальда Синезубого.",
        "Молния нагревает воздух вокруг себя сильнее, чем поверхность Солнца."
    )
    private val appMap = mapOf(
        "ютуб" to "com.google.android.youtube", "ютьюб" to "com.google.android.youtube",
        "телеграм" to "org.telegram.messenger", "телега" to "org.telegram.messenger",
        "ватсап" to "com.whatsapp", "вотсап" to "com.whatsapp",
        "инстаграм" to "com.instagram.android", "хром" to "com.android.chrome",
        "карты" to "com.google.android.apps.maps", "почта" to "com.google.android.gm",
        "тикток" to "com.zhiliaoapp.musically"
    )

    private val batRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_POWER_CONNECTED -> say("Зарядка подключена")
                Intent.ACTION_POWER_DISCONNECTED -> say("Зарядка отключена")
                Intent.ACTION_BATTERY_LOW -> say("Заряд низкий, подключите зарядку")
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Lg.install(this)
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel("j2", "Jarvis 2", NotificationManager.IMPORTANCE_LOW)
            )
            val n: Notification = NotificationCompat.Builder(this, "j2")
                .setContentTitle("Джарвис слушает")
                .setContentText("Скажите: Джарвис")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(1, n)
            }
        } catch (e: Throwable) {
            Lg.add(this, "Xizmat xatosi: $e")
            stopSelf()
            return START_NOT_STICKY
        }
        initTts()
        CallBus.listener = { name -> onRing(name) }
        CallBus.endListener = {
            callUntil = 0L
            ringPending = false
            muteUntil = 0L
        }
        SmsBus.listener = { name, body -> onSms(name, body) }
        if (!batReg) {
            try {
                val f = IntentFilter()
                f.addAction(Intent.ACTION_POWER_CONNECTED)
                f.addAction(Intent.ACTION_POWER_DISCONNECTED)
                f.addAction(Intent.ACTION_BATTERY_LOW)
                ContextCompat.registerReceiver(this, batRx, f, ContextCompat.RECEIVER_NOT_EXPORTED)
                batReg = true
            } catch (e: Throwable) {
                Lg.add(this, "Zaryad kuzatuvi xatosi: $e")
            }
        }
        if (thread == null) {
            running = true
            thread = Thread { work() }
            thread?.start()
        }
        return START_STICKY
    }

    private fun name(): String {
        return getSharedPreferences("j2", MODE_PRIVATE).getString("name", "Мухаммад") ?: "Мухаммад"
    }

    private fun initTts() {
        if (tts != null) return
        tts = TextToSpeech(applicationContext) { st ->
            val t = tts
            if (st == TextToSpeech.SUCCESS && t != null) {
                val r = t.setLanguage(Locale("ru", "RU"))
                ttsReady = r >= TextToSpeech.LANG_AVAILABLE
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}

                    override fun onDone(utteranceId: String?) {
                        muteUntil = System.currentTimeMillis() + 500
                    }

                    override fun onError(utteranceId: String?) {
                        muteUntil = System.currentTimeMillis()
                    }
                })
                if (!ttsReady) Lg.add(this@ListenService, "Ruscha ovoz yo'q")
            } else {
                Lg.add(this@ListenService, "Ovoz (TTS) ishga tushmadi")
            }
        }
    }

    private fun say(s: String) {
        lastSaid = s
        if (ttsReady) {
            muteUntil = System.currentTimeMillis() + 8000
            needReset = true
            tts?.speak(s, TextToSpeech.QUEUE_FLUSH, null, "j2")
        } else {
            Lg.add(this, "(ovoz yo'q) $s")
        }
    }

    private fun addOrbNow() {
        try {
            if (orb != null) return
            if (!Settings.canDrawOverlays(this)) {
                Lg.add(this, "Shar uchun 'Поверх других окон' ruxsati kerak")
                return
            }
            val w = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val v = OrbView(this)
            val size = (resources.displayMetrics.density * 220).toInt()
            val lp = WindowManager.LayoutParams(
                size, size,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            )
            lp.gravity = Gravity.CENTER
            w.addView(v, lp)
            wm = w
            orb = v
            v.start()
        } catch (e: Throwable) {
            Lg.add(this, "Shar xatosi: $e")
        }
    }

    private fun removeOrbNow() {
        try {
            val o = orb
            if (o != null) {
                o.stop()
                wm?.removeView(o)
            }
        } catch (e: Throwable) {
        }
        orb = null
    }

    private fun showOrb() {
        main.post { addOrbNow() }
    }

    private fun hideOrb() {
        main.post { removeOrbNow() }
    }

    private fun launch(i: Intent): Boolean {
        return try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
            true
        } catch (e: Throwable) {
            Lg.add(this, "Ochilmadi: $e")
            false
        }
    }

    private fun ctl(f: (ControlService) -> String): String {
        val c = ControlService.instance
            ?: return "Включите службу управления в специальных возможностях"
        return try {
            f(c)
        } catch (e: Throwable) {
            Lg.add(this, "Boshqaruv xatosi: $e")
            "Не получилось"
        }
    }

    private fun mediaKey(code: Int) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        } catch (e: Throwable) {
            Lg.add(this, "Media tugma xatosi: $e")
        }
    }

    private fun setMusicVolume(frac: Float) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, (max * frac).toInt(), 0)
        } catch (e: Throwable) {
            Lg.add(this, "Ovoz xatosi: $e")
        }
    }

    private fun synonyms(a: String): List<String> {
        val l = ArrayList<String>()
        l.add(a)
        if (a.contains("отправ")) l.add("send")
        if (a.contains("поиск") || a.contains("найти")) l.add("search")
        if (a.contains("закры")) l.add("close")
        if (a.contains("сохран")) l.add("save")
        if (a.contains("далее") || a.contains("дальше")) l.add("next")
        if (a.contains("позвон")) l.add("call")
        if (a.contains("ответ")) l.add("reply")
        if (a.contains("назад")) l.add("back")
        if (a == "ок") l.add("ok")
        return l
    }

    private fun noteList(): ArrayList<String> {
        val s = getSharedPreferences("j2", MODE_PRIVATE).getString("notes", "[]") ?: "[]"
        val l = ArrayList<String>()
        try {
            val a = JSONArray(s)
            for (i in 0 until a.length()) l.add(a.getString(i))
        } catch (e: Throwable) {
        }
        return l
    }

    private fun saveNotes(l: List<String>) {
        getSharedPreferences("j2", MODE_PRIVATE).edit()
            .putString("notes", JSONArray(l).toString())
            .apply()
    }

    @SuppressLint("MissingPermission")
    private fun missedCalls(): String {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALL_LOG)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return "Нет разрешения на журнал звонков"
        }
        val who = ArrayList<String>()
        try {
            contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER),
                CallLog.Calls.TYPE + " = " + CallLog.Calls.MISSED_TYPE,
                null,
                CallLog.Calls.DATE + " DESC"
            )?.use { cur ->
                while (cur.moveToNext() && who.size < 3) {
                    val n = cur.getString(0)
                    if (n.isNullOrEmpty()) who.add("неизвестный номер") else who.add(Translit.toRu(n))
                }
            }
        } catch (e: Throwable) {
            Lg.add(this, "Jurnal xatosi: $e")
            return "Не получилось прочитать журнал"
        }
        if (who.isEmpty()) return "Пропущенных звонков нет"
        return "Пропущенные звонки: " + who.joinToString(", ")
    }

    private fun callContact(spoken: String): String {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return "Нет разрешения на звонки"
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return "Нет разрешения на контакты"
        }
        if (spoken.isEmpty()) return "Кому позвонить?"
        val r = ContactBook.find(this, spoken) ?: return "Не нашёл контакт"
        main.postDelayed({
            val ok = launch(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(r.second))))
            if (!ok) Lg.add(this, "Qo'ng'iroq ochilmadi")
        }, 2200)
        return "Звоню " + Translit.toRu(r.first)
    }

    private fun openApp(spoken: String): String {
        val w = spoken.lowercase(Locale.ROOT).replace('ё', 'е').trim()
            .split(" ").firstOrNull() ?: ""
        if (w.length < 2) return "Что открыть?"
        val pm = packageManager
        val pkg = appMap[w]
        if (pkg != null) {
            val i = pm.getLaunchIntentForPackage(pkg)
            if (i != null && launch(i)) return "Открываю $w"
        }
        val stem = w.take(maxOf(3, w.length - 2))
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        try {
            for (ri in pm.queryIntentActivities(launcher, 0)) {
                val label = ri.loadLabel(pm).toString()
                val low = label.lowercase(Locale.ROOT).replace('ё', 'е')
                val ru = Translit.toRu(label).lowercase(Locale.ROOT).replace('ё', 'е')
                if (low.contains(stem) || ru.contains(stem)) {
                    val i = pm.getLaunchIntentForPackage(ri.activityInfo.packageName)
                    if (i != null && launch(i)) return "Открываю $w"
                }
            }
        } catch (e: Throwable) {
            Lg.add(this, "Ilova qidirish xatosi: $e")
        }
        return "Не нашёл приложение $w"
    }

    private fun durText(s: Int): String {
        return if (s >= 3600 && s % 3600 == 0) {
            "${s / 3600} часов"
        } else if (s % 60 == 0) {
            "${s / 60} минут"
        } else {
            "$s секунд"
        }
    }

    private fun onSms(name: String?, body: String) {
        if (!getSharedPreferences("j2", MODE_PRIVATE).getBoolean("sms", true)) return
        val who = if (name == null) "неизвестного номера" else Translit.toRu(name)
        val text = Translit.toRu(body.replace("\n", " ").take(250))
        Lg.add(this, "SMS: $who")
        say("Сообщение от $who. $text")
    }

    private fun execute(p: Parsed): String {
        return when (p.kind) {
            "torch_on" ->
                if (Torch.set(this, true)) "Фонарик включён" else "Не получилось включить фонарик"
            "torch_off" ->
                if (Torch.set(this, false)) "Фонарик выключен" else "Не получилось выключить фонарик"
            "time" -> {
                val c = Calendar.getInstance()
                "Сейчас " + c.get(Calendar.HOUR_OF_DAY) + " часов " + c.get(Calendar.MINUTE) + " минут"
            }
            "battery" -> {
                val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                "Заряд $pct процентов"
            }
            "vol_up" -> {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI
                )
                "Громче"
            }
            "vol_down" -> {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI
                )
                "Тише"
            }
            "gallery" -> {
                val g1 = Intent(Intent.ACTION_MAIN)
                g1.addCategory(Intent.CATEGORY_APP_GALLERY)
                val g2 = Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
                if (launch(g1) || launch(g2)) "Открываю галерею" else "Не получилось открыть галерею"
            }
            "camera" -> {
                val c1 = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                if (launch(c1)) "Открываю камеру" else "Не получилось открыть камеру"
            }
            "wifi" -> {
                val w1 = if (Build.VERSION.SDK_INT >= 29) {
                    Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                } else {
                    Intent(Settings.ACTION_WIFI_SETTINGS)
                }
                if (launch(w1)) "Открываю вайфай" else "Не получилось открыть вайфай"
            }
            "open" -> openApp(p.arg)
            "mode_drive" -> {
                setMusicVolume(0.8f)
                getSharedPreferences("j2", MODE_PRIVATE).edit().putBoolean("sms", true).apply()
                "Режим вождения. Сообщения читаю вслух"
            }
            "mode_sleep" -> {
                Torch.set(this, false)
                setMusicVolume(0.2f)
                "Спокойной ночи, " + name()
            }
            "note" -> {
                if (p.arg.isEmpty()) {
                    "Что запомнить?"
                } else {
                    val l = noteList()
                    l.add(p.arg)
                    saveNotes(l)
                    "Запомнил"
                }
            }
            "notes" -> {
                val l = noteList()
                if (l.isEmpty()) "Заметок нет" else "Я помню: " + l.takeLast(5).joinToString(". ")
            }
            "clear_notes" -> {
                saveNotes(emptyList())
                "Заметки удалены"
            }
            "missed" -> missedCalls()
            "call" -> callContact(p.arg)
            "back" -> ctl {
                it.global(AccessibilityService.GLOBAL_ACTION_BACK)
                "Назад"
            }
            "home" -> ctl {
                it.global(AccessibilityService.GLOBAL_ACTION_HOME)
                "Домой"
            }
            "recents" -> ctl {
                it.global(AccessibilityService.GLOBAL_ACTION_RECENTS)
                "Недавние приложения"
            }
            "notif" -> ctl {
                it.global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                "Уведомления"
            }
            "quick" -> ctl {
                it.global(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
                "Быстрые настройки"
            }
            "shot" -> ctl {
                it.global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
                "Скриншот"
            }
            "lock" -> ctl {
                it.global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                "Блокирую экран"
            }
            "scroll_down" -> ctl {
                it.swipe("up")
                "Листаю вниз"
            }
            "scroll_up" -> ctl {
                it.swipe("down")
                "Листаю вверх"
            }
            "scroll_left" -> ctl {
                it.swipe("left")
                "Влево"
            }
            "scroll_right" -> ctl {
                it.swipe("right")
                "Вправо"
            }
            "next_video" -> ctl {
                it.swipe("up")
                "Следующее видео"
            }
            "prev_video" -> ctl {
                it.swipe("down")
                "Предыдущее видео"
            }
            "seek_fwd" -> ctl {
                it.seek(true)
                "Вперёд"
            }
            "seek_back" -> ctl {
                it.seek(false)
                "Назад"
            }
            "tap" -> ctl {
                it.tapCenter()
                "Нажимаю"
            }
            "click" -> ctl {
                if (it.clickAny(synonyms(p.arg))) "Нажал" else "Не нашёл кнопку " + p.arg
            }
            "read" -> ctl {
                val s = it.screenText()
                if (s.isEmpty()) "Экран пустой или защищён" else "На экране: $s"
            }
            "type" -> ctl {
                if (it.typeText(p.arg)) "Ввёл" else "Не нашёл поле ввода"
            }
            "send" -> ctl {
                val words = listOf("отправить", "send", "комментировать", "опубликовать", "post")
                if (it.clickAny(words)) "Отправил" else "Не нашёл кнопку отправки"
            }
            "like" -> ctl {
                val ex = listOf("не нравится", "dislike", "не понравилось")
                if (it.clickAny(listOf("нравится", "like", "лайк"), ex)) "Лайк" else "Не нашёл кнопку лайка"
            }
            "subscribe" -> ctl {
                if (it.clickAny(listOf("подписаться", "subscribe"))) "Подписался" else "Не нашёл кнопку подписки"
            }
            "comment" -> ctl { it.comment(p.arg) }
            "media_play" -> {
                mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                "Готово"
            }
            "media_next" -> {
                mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                "Следующий трек"
            }
            "media_prev" -> {
                mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                "Предыдущий трек"
            }
            "timer" -> {
                val secs = p.n
                main.postDelayed({ say("Таймер сработал") }, secs * 1000L)
                "Таймер на " + durText(secs)
            }
            "remind" -> {
                val secs = p.n
                val what = if (p.arg.isEmpty()) "Напоминание" else "Напоминание: " + p.arg
                main.postDelayed({ say(what) }, secs * 1000L)
                "Напомню через " + durText(secs)
            }
            "timer_ask" -> "На сколько поставить?"
            "alarm" -> {
                val hm = p.arg.split(":")
                val i = Intent(AlarmClock.ACTION_SET_ALARM)
                i.putExtra(AlarmClock.EXTRA_HOUR, hm[0].toInt())
                i.putExtra(AlarmClock.EXTRA_MINUTES, hm[1].toInt())
                i.putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                if (launch(i)) {
                    "Будильник на " + hm[0] + " часов " + hm[1] + " минут"
                } else {
                    "Не получилось поставить будильник"
                }
            }
            "alarm_ask" -> "На какое время поставить будильник?"
            "calc" -> p.arg
            "calc_ask" -> "Не понял пример"
            "coin" -> if (Random.nextBoolean()) "Орёл" else "Решка"
            "dice" -> "Выпало " + (Random.nextInt(6) + 1)
            "joke" -> jokes.random()
            "fact" -> facts.random()
            "who" -> "Я Джарвис, ваш голосовой помощник"
            "how" -> "Всё отлично, спасибо, " + name()
            "hello" -> "Здравствуйте, " + name()
            "thanks" -> "Пожалуйста"
            "repeat" -> if (lastSaid.isEmpty()) "Мне нечего повторять" else lastSaid
            else -> "Не понял команду"
        }
    }

    private fun handle(text: String) {
        val now = System.currentTimeMillis()
        val p = Cmds.parse(text)
        val wake = Cmds.hasWake(text)
        val active = now < activeUntil
        if (p != null && (active || wake || Cmds.noWake(p.kind))) {
            if (active || wake) showOrb()
            val phrase = execute(p)
            Lg.add(this, "BUYRUQ: " + p.kind)
            say(phrase)
            activeUntil = 0L
            main.postDelayed({ removeOrbNow() }, 4000)
            return
        }
        if (wake) {
            showOrb()
            activeUntil = now + 12000
            Lg.add(this, "Uyg'ondi")
            say("Слушаю, " + name())
            return
        }
        if (active) {
            say("Не понял команду")
            activeUntil = 0L
            main.postDelayed({ removeOrbNow() }, 2500)
        }
    }

    private fun onRing(name: String?) {
        val phrase = if (name == null) {
            "Звонок с неизвестного номера. Взять или сбросить?"
        } else {
            "Звонит $name. Взять или сбросить?"
        }
        Lg.add(this, "Qo'ng'iroq: " + (name ?: "noma'lum"))
        if (ttsReady) {
            muteUntil = System.currentTimeMillis() + 15000
            ringPending = true
            tts?.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "ring")
        } else {
            muteUntil = 0L
            ringPending = true
        }
    }

    @SuppressLint("MissingPermission")
    private fun answer(accept: Boolean) {
        try {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ANSWER_PHONE_CALLS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                Lg.add(this, "Qo'ng'iroq ruxsati yo'q (1-tugma)")
                return
            }
            val tm = getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            if (accept) {
                tm.acceptRingingCall()
                Lg.add(this, "BUYRUQ: qo'ng'iroq ko'tarildi")
            } else {
                if (Build.VERSION.SDK_INT >= 28) {
                    val ok = tm.endCall()
                    Lg.add(this, "BUYRUQ: qo'ng'iroq rad etildi ($ok)")
                } else {
                    Lg.add(this, "Rad etish Android 9 dan boshlab ishlaydi")
                }
            }
        } catch (e: Throwable) {
            Lg.add(this, "Qo'ng'iroq xatosi: $e")
        }
    }

    private fun makeCallRec(m: Model): Recognizer? {
        return try {
            val words = JSONArray(
                listOf(
                    "возьми", "ответь", "прими", "бери", "отвечай",
                    "не бери", "не отвечай", "сбрось", "отклони", "отбой", "[unk]"
                )
            )
            Recognizer(m, 16000f, words.toString())
        } catch (e: Throwable) {
            Lg.add(this, "Grammatika xatosi: $e")
            try {
                Recognizer(m, 16000f)
            } catch (e2: Throwable) {
                null
            }
        }
    }

    private fun loadModel(name: String): Model? {
        return try {
            val dst = File(filesDir, name)
            val ok = File(filesDir, "$name.ok")
            if (!ok.exists()) {
                Lg.add(this, "$name yoyilmoqda...")
                dst.deleteRecursively()
                copyAsset(name, dst)
                ok.writeText("1")
            }
            val m = Model(dst.absolutePath)
            Lg.add(this, "$name yuklandi")
            m
        } catch (e: Throwable) {
            Lg.add(this, "$name xatosi: $e")
            null
        }
    }

    private fun copyAsset(src: String, dst: File) {
        val list = assets.list(src)
        if (list != null && list.isNotEmpty()) {
            dst.mkdirs()
            for (n in list) copyAsset("$src/$n", File(dst, n))
        } else {
            try {
                dst.parentFile?.mkdirs()
                assets.open(src).use { i -> dst.outputStream().use { o -> i.copyTo(o) } }
            } catch (e: IOException) {
                dst.mkdirs()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun work() {
        var mic: AudioRecord? = null
        var model: Model? = null
        var mainRec: Recognizer? = null
        var callRec: Recognizer? = null
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis2:listen")
            wl?.acquire()

            val ru = loadModel("model-ru")
            if (ru == null) {
                Lg.add(this, "Ruscha model yuklanmadi")
                stopSelf()
                return
            }
            model = ru
            val mr = Recognizer(ru, 16000f)
            mainRec = mr
            val cr = makeCallRec(ru)
            callRec = cr

            val min = AudioRecord.getMinBufferSize(
                16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val rec = AudioRecord(
                MediaRecorder.AudioSource.MIC, 16000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(min * 2, 16000)
            )
            mic = rec
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                Lg.add(this, "Mikrofon ochilmadi (ruxsat bormi?)")
                stopSelf()
                return
            }
            rec.startRecording()
            Lg.add(this, "Eshityapman, Джарвис deng")

            val prefs = getSharedPreferences("j2", MODE_PRIVATE)
            val buf = ShortArray(2000)
            while (running) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) {
                    Thread.sleep(50)
                    continue
                }
                val now = System.currentTimeMillis()
                if (activeUntil != 0L && now > activeUntil) {
                    activeUntil = 0L
                    hideOrb()
                }
                if (now < muteUntil) continue
                if (needReset) {
                    needReset = false
                    mr.reset()
                    cr?.reset()
                }
                val g = prefs.getInt("gain", 4)
                if (g > 1) {
                    for (i in 0 until n) {
                        val v = buf[i] * g
                        buf[i] = v.coerceIn(-32768, 32767).toShort()
                    }
                }

                if (ringPending) {
                    ringPending = false
                    cr?.reset()
                    callUntil = now + 45000
                    Lg.add(this, "Qo'ng'iroq buyrug'ini kutyapman")
                }
                if (now < callUntil) {
                    if (cr != null) {
                        val fin = cr.acceptWaveForm(buf, n)
                        val text = try {
                            if (fin) {
                                JSONObject(cr.result).optString("text")
                            } else {
                                JSONObject(cr.partialResult).optString("partial")
                            }
                        } catch (e: Exception) {
                            ""
                        }
                        if (text.isNotEmpty()) {
                            if (fin) Lg.add(this, "[qo'ng'iroq] $text")
                            val d = CallCmd.parse(text)
                            if (d != null) {
                                callUntil = 0L
                                answer(d)
                                cr.reset()
                            }
                        }
                    }
                    continue
                }

                val fin = mr.acceptWaveForm(buf, n)
                if (!fin) continue
                val text = try {
                    JSONObject(mr.result).optString("text")
                } catch (e: Exception) {
                    ""
                }
                if (text.isEmpty()) continue
                Lg.add(this, "[ru] $text")
                handle(text)
            }
        } catch (e: Throwable) {
            Lg.add(this, "Ishlash xatosi: $e")
        } finally {
            try {
                mic?.stop()
            } catch (e: Throwable) {
            }
            mic?.release()
            try {
                mainRec?.close()
            } catch (e: Throwable) {
            }
            try {
                callRec?.close()
            } catch (e: Throwable) {
            }
            try {
                model?.close()
            } catch (e: Throwable) {
            }
            if (wl?.isHeld == true) wl?.release()
        }
    }

    override fun onDestroy() {
        running = false
        CallBus.listener = null
        CallBus.endListener = null
        SmsBus.listener = null
        if (batReg) {
            try {
                unregisterReceiver(batRx)
            } catch (e: Throwable) {
            }
            batReg = false
        }
        thread?.interrupt()
        removeOrbNow()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: Throwable) {
        }
        Lg.add(this, "Xizmat to'xtadi")
        super.onDestroy()
    }
}

class MainActivity : AppCompatActivity() {
    private lateinit var info: TextView
    private lateinit var permText: TextView
    private lateinit var nameText: TextView
    private val h = Handler(Looper.getMainLooper())

    private val perms = arrayOf(
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.POST_NOTIFICATIONS,
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.READ_CONTACTS,
        Manifest.permission.ANSWER_PHONE_CALLS,
        Manifest.permission.CALL_PHONE,
        Manifest.permission.RECEIVE_SMS
    )

    private val tick = object : Runnable {
        override fun run() {
            showLog()
            h.postDelayed(this, 1500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Lg.install(this)
        val prefs = getSharedPreferences("j2", MODE_PRIVATE)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(48, 64, 48, 32)

        val hint = TextView(this)
        hint.text = "Скажите: Джарвис, потом команду.\nНапример: открой ютуб, следующее видео, нажми отправить, что на экране, таймер на пять минут, сколько будет двадцать пять на восемь, позвони Анвару, запомни ..."
        root.addView(hint)

        fun btn(t: String, a: () -> Unit) {
            val b = Button(this)
            b.text = t
            b.setOnClickListener { a() }
            root.addView(b)
        }

        val et = EditText(this)
        et.hint = "Ismingiz (lotin yoki kirill)"
        root.addView(et)
        nameText = TextView(this)
        root.addView(nameText)
        btn("Ismni saqlash") {
            val raw = et.text.toString()
            val ru = Translit.toRu(raw)
            prefs.edit().putString("name", if (ru.isEmpty()) "Мухаммад" else ru).apply()
            showLog()
        }

        btn("1. Ruxsat berish") {
            ActivityCompat.requestPermissions(this, perms, 1)
        }
        btn("2. Поверх других окон (shar va ilovalarni ochish uchun)") {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e: Throwable) {
                Lg.add(this, "Sozlama ochilmadi: $e")
            }
        }
        btn("3. Maxsus imkoniyatlar (telefonni boshqarish uchun)") {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (e: Throwable) {
                Lg.add(this, "Sozlama ochilmadi: $e")
            }
        }
        btn("4. Batareya sozlamasi") {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e: Throwable) {
                Lg.add(this, "Sozlama ochilmadi: $e")
            }
        }
        btn("5. Boshlash") {
            try {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    Lg.add(this, "Avval ruxsat bering (1-tugma)")
                } else {
                    ContextCompat.startForegroundService(this, Intent(this, ListenService::class.java))
                }
            } catch (e: Throwable) {
                Lg.add(this, "Boshlash xatosi: $e")
            }
        }
        btn("6. To'xtatish") {
            stopService(Intent(this, ListenService::class.java))
        }
        btn("Qo'ng'iroqni sinash") {
            CallBus.ring("Anvar")
        }

        val smsBtn = Button(this)
        fun smsLabel(): String {
            return "SMS o'qish: " + if (prefs.getBoolean("sms", true)) "yoqilgan" else "o'chirilgan"
        }
        smsBtn.text = smsLabel()
        smsBtn.setOnClickListener {
            prefs.edit().putBoolean("sms", !prefs.getBoolean("sms", true)).apply()
            smsBtn.text = smsLabel()
        }
        root.addView(smsBtn)

        permText = TextView(this)
        root.addView(permText)

        val gainText = TextView(this)
        val start = prefs.getInt("gain", 4)
        gainText.text = "Mikrofon kuchaytirish: x$start"
        root.addView(gainText)
        val sb = SeekBar(this)
        sb.max = 9
        sb.progress = start - 1
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                prefs.edit().putInt("gain", p + 1).apply()
                gainText.text = "Mikrofon kuchaytirish: x" + (p + 1)
            }

            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        root.addView(sb)

        btn("Logni tozalash") {
            Lg.file(this).delete()
            showLog()
        }
        info = TextView(this)
        root.addView(info)
        val sv = ScrollView(this)
        sv.addView(root)
        setContentView(sv)
    }

    override fun onResume() {
        super.onResume()
        h.post(tick)
    }

    override fun onPause() {
        h.removeCallbacks(tick)
        super.onPause()
    }

    private fun showLog() {
        val ok = perms.count {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        val ov = if (Settings.canDrawOverlays(this)) "ha" else "yo'q"
        val ctl = if (ControlService.instance != null) "ulangan" else "yo'q"
        permText.text = "Ruxsatlar: $ok / ${perms.size}. Shar ruxsati: $ov. Boshqaruv xizmati: $ctl"
        val nm = getSharedPreferences("j2", MODE_PRIVATE).getString("name", "Мухаммад")
        nameText.text = "Hozirgi ism: $nm"
        val f = Lg.file(this)
        info.text = if (f.exists()) f.readText().takeLast(2500) else "Log bo'sh"
    }
}
