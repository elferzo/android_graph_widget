package com.example.graphwidget

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * Клиент веб-панели. Единственное место, где приложение ходит в сеть.
 *
 * Панель сама забирает данные с Garmin по cron и складывает их в SQLite,
 * поэтому телефон больше не знает про OAuth, лимиты и разбор ответов Garmin.
 *
 * Ожидаемый ответ (контракт из garmin_panel_summary.md, п. 6.3):
 * {
 *   "generated_at": "2026-11-29T08:00:00Z",
 *   "days": 7,
 *   "series": {
 *     "date":     ["2026-11-23", ...],
 *     "steps":    [13537, ...],
 *     "calories": [1868, ...],
 *     "sleep":    [null, 74, ...],
 *     "recovery": [94, 92, ...]
 *   }
 * }
 *
 * null в ответе и отсутствующий день одинаково превращаются в Float.NaN:
 * для виджета это «нет измерения», а не ноль.
 */
object PanelClient {

    const val PREFS = "panel_prefs"
    private const val KEY_URL = "panel_url"
    private const val KEY_USER = "panel_user"
    private const val KEY_PASS = "panel_pass"

    const val DEFAULT_URL = "http://178.208.86.99:8080"
    const val DEFAULT_USER = "elferzo"

    private const val TIMEOUT_MS = 8000

    /**
     * Причина последней неудачи — чтобы вызывающий код (MainActivity)
     * мог показать её пользователю, не разбирая исключение.
     * Пишется в verify() и refreshWeek(), читается из UI-потока.
     */
    @Volatile
    var lastErr: String? = null
        private set

    /** Пути на всякий случай: панель могла назвать эндпоинт иначе. */
    private val CANDIDATES = arrayOf("/api/week", "/api/week.json", "/week")

    class PanelException(message: String) : Exception(message)

    // ── Настройки ────────────────────────────────────────────────────────

    fun saveCredentials(ctx: Context, url: String, user: String, pass: String, base: String?) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_URL, base ?: DEFAULT_URL)
            .putString(KEY_USER, user.trim())
            .putString(KEY_PASS, pass)
            .apply()
    }

    fun configured(ctx: Context): Boolean {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return !p.getString(KEY_USER, null).isNullOrBlank() &&
               !p.getString(KEY_PASS, null).isNullOrBlank()
    }

    fun baseUrl(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_URL, DEFAULT_URL) ?: DEFAULT_URL

    fun userName(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_USER, "") ?: ""

    /** Проверка логина/пароля до сохранения. Печатает то, что ответила панель. */
    fun verify(url: String, user: String, pass: String): String {
        val base = normalize(url)
        lastErr = null
        var why: String? = null
        for (path in CANDIDATES) {
            try {
                val body = get(base + path, user, pass)
                lastErr = null
                return "Панель ответила, дней: ${countDays(body)}"
            } catch (e: Exception) {
                why = describe(e)
            }
        }
        lastErr = why ?: "панель недоступна"
        throw PanelException(lastErr!!)
    }

    fun normalize(url: String): String {
        var u = url.trim()
        if (u.isBlank()) return DEFAULT_URL
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://$u"
        return u.trimEnd('/')
    }

    // ── Загрузка недели ──────────────────────────────────────────────────

    /**
     * Тянет неделю с панели и пишет её в GarminStore атомарно.
     * true — кэш обновлён. false/исключение — кэш не тронут вообще.
     */
    fun refreshWeek(ctx: Context): Boolean {
        if (!configured(ctx)) return false
        val base = baseUrl(ctx)
        val user = userName(ctx)
        val pass = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PASS, "") ?: ""

        lastErr = null
        var why: String? = null
        for (path in CANDIDATES) {
            try {
                val body = get(base + path, user, pass)
                val ok = store(ctx, body)
                if (ok) {
                    lastErr = null
                    return true
                }
                why = "ответ без ряда дат"
            } catch (e: Exception) {
                why = describe(e)
            }
        }
        lastErr = why ?: "панель недоступна"
        Log.e("PanelClient", "неделя не загружена: $lastErr")
        return false
    }

    /** Разбирает ответ и сохраняет. Единственное место, где пишется кэш. */
    private fun store(ctx: Context, body: String): Boolean {
        val root = JSONObject(body)
        val series = root.optJSONObject("series") ?: root
        val dates = series.optJSONArray("date") ?: return false
        val n = dates.length()
        if (n == 0) return false

        GarminStore.saveWeek(
            ctx,
            dates = arrayOfStrings(dates),
            steps = arrayOfFloats(series.optJSONArray("steps"), n),
            calories = arrayOfFloats(series.optJSONArray("calories"), n),
            sleep = arrayOfFloats(series.optJSONArray("sleep"), n),
            recovery = arrayOfFloats(series.optJSONArray("recovery"), n)
        )
        return true
    }

    private fun arrayOfStrings(a: JSONArray): Array<String> =
        Array(a.length()) { a.optString(it, "") }

    /** null, "null", пропуск и не-число -> Float.NaN. Ноль остаётся нулём. */
    private fun arrayOfFloats(a: JSONArray?, n: Int): FloatArray {
        val out = FloatArray(n) { Float.NaN }
        if (a == null) return out
        for (i in 0 until minOf(n, a.length())) {
            if (a.isNull(i)) continue
            val v = a.optDouble(i, Double.NaN)
            if (!v.isNaN()) out[i] = v.toFloat()
        }
        return out
    }

    private fun countDays(body: String): Int = try {
        val root = JSONObject(body)
        val series = root.optJSONObject("series") ?: root
        series.optJSONArray("date")?.length() ?: 0
    } catch (e: Exception) { 0 }

    // ── HTTP ─────────────────────────────────────────────────────────────

    private fun get(url: String, user: String, pass: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            if (user.isNotBlank()) {
                val raw = "$user:$pass"
                val enc = Base64.getEncoder().encodeToString(raw.toByteArray(Charsets.UTF_8))
                setRequestProperty("Authorization", "Basic $enc")
            }
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use(BufferedReader::readText) ?: ""
            if (code !in 200..299) throw PanelException("HTTP $code ${text.take(120)}".trim())
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun describe(e: Exception): String = when (e) {
        is PanelException -> e.message ?: "ошибка панели"
        is java.net.SocketTimeoutException -> "таймаут ${TIMEOUT_MS / 1000} с"
        is java.net.UnknownHostException -> "адрес панели не найден"
        is java.net.ConnectException -> "панель не отвечает"
        else -> "${e.javaClass.simpleName}: ${e.message}"
    }
}
