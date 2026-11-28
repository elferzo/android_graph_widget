package com.example.graphwidget

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Локальный кэш недели — единственный источник данных для виджетов.
 *
 * Виджет никогда не обращается к сети: он читает filesDir/garmin_week.json,
 * который обновляет PanelClient после успешного ответа панели.
 *
 * Формат файла:
 * {
 *   "updated_at": 1795671082,
 *   "order": ["2026-11-23", ..., "2026-11-29"],          // последний — сегодня
 *   "days": { "2026-11-26": {"steps": 4320, "calories": 1354,
 *                            "sleep": 74, "recovery": 77} }
 * }
 *
 * Правила:
 *  - «нет данных» — это отсутствие ключа, а не ноль; наружу отдаётся Float.NaN;
 *  - неудачная синхронизация кэш не трогает вообще;
 *  - замена недели атомарна (tmp + rename) — виджет не увидит полузаписанный файл.
 */
object GarminStore {

    const val FILE = "garmin_week.json"

    const val KEY_STEPS = "steps"
    const val KEY_CALORIES = "calories"
    const val KEY_SLEEP = "sleep"
    const val KEY_RECOVERY = "recovery"

    private const val F_UPDATED = "updated_at"
    private const val F_ORDER = "order"
    private const val F_DAYS = "days"

    private val lock = Any()

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)

    private fun readLocked(ctx: Context): JSONObject {
        val f = file(ctx)
        if (!f.exists()) return JSONObject()
        return try {
            JSONObject(f.readText())
        } catch (e: Exception) {
            Log.e("GarminStore", "чтение: ${e.javaClass.simpleName}: ${e.message}")
            JSONObject()
        }
    }

    fun read(ctx: Context): JSONObject = synchronized(lock) { readLocked(ctx) }

    private fun writeLocked(ctx: Context, root: JSONObject) {
        val f = file(ctx)
        val tmp = File(ctx.filesDir, "$FILE.tmp")
        try {
            tmp.writeText(root.toString())
            if (f.exists()) f.delete()
            if (!tmp.renameTo(f)) {
                f.writeText(root.toString())
                tmp.delete()
            }
        } catch (e: Exception) {
            Log.e("GarminStore", "запись: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** Атомарно заменяет всю неделю. Значения NaN не пишутся — это «нет данных». */
    fun saveWeek(
        ctx: Context,
        dates: Array<String>,
        steps: FloatArray,
        calories: FloatArray,
        sleep: FloatArray,
        recovery: FloatArray
    ) {
        synchronized(lock) {
            val order = JSONArray()
            val days = JSONObject()
            for (i in dates.indices) {
                val d = dates[i]
                if (d.isBlank()) continue
                order.put(d)
                val day = JSONObject()
                put(day, KEY_STEPS, steps, i)
                put(day, KEY_CALORIES, calories, i)
                put(day, KEY_SLEEP, sleep, i)
                put(day, KEY_RECOVERY, recovery, i)
                if (day.length() > 0) days.put(d, day)
            }
            val root = JSONObject()
            root.put(F_UPDATED, System.currentTimeMillis() / 1000)
            root.put(F_ORDER, order)
            root.put(F_DAYS, days)
            writeLocked(ctx, root)
        }
    }

    private fun put(day: JSONObject, key: String, arr: FloatArray, i: Int) {
        if (i < 0 || i >= arr.size) return
        val v = arr[i]
        if (v.isNaN()) return
        day.put(key, v.toDouble())
    }

    /** Даты недели, [n-1] — сегодня. Если панель ещё не ответила — считаем от текущей даты. */
    fun dates(ctx: Context, n: Int = 7): Array<String> {
        val order = read(ctx).optJSONArray(F_ORDER)
        if (order != null && order.length() >= n) {
            return Array(n) { order.optString(order.length() - n + it, "") }
        }
        return lastDays(n)
    }

    /** Ряд за n дней, [n-1] — сегодня. Нет значения -> Float.NaN (на графике прочерк). */
    fun series(ctx: Context, key: String, n: Int = 7): FloatArray {
        val out = FloatArray(n) { Float.NaN }
        val days = read(ctx).optJSONObject(F_DAYS) ?: return out
        val ds = dates(ctx, n)
        for (i in ds.indices) {
            val d = days.optJSONObject(ds[i]) ?: continue
            val v = d.optDouble(key, Double.NaN)
            if (!v.isNaN()) out[i] = v.toFloat()
        }
        return out
    }

    /** Есть ли за этот день именно это измерение (ноль — это тоже измерение). */
    fun has(ctx: Context, date: String, key: String): Boolean {
        val d = read(ctx).optJSONObject(F_DAYS)?.optJSONObject(date) ?: return false
        return !d.optDouble(key, Double.NaN).isNaN()
    }

    /** Секунды последней успешной синхронизации. 0 — кэша нет. */
    fun updatedAt(ctx: Context): Long = read(ctx).optLong(F_UPDATED, 0L)

    fun hasData(ctx: Context): Boolean = updatedAt(ctx) > 0L

    /** Данные старше ttlMs — виджет их подпишет как устаревшие, но не обнулит. */
    fun isStale(ctx: Context, ttlMs: Long): Boolean {
        val u = updatedAt(ctx)
        if (u <= 0L) return true
        return System.currentTimeMillis() - u * 1000L > ttlMs
    }

    fun clear(ctx: Context) {
        synchronized(lock) { file(ctx).delete() }
    }

    /** Последние n дат в формате yyyy-MM-dd, [n-1] — сегодня. */
    fun lastDays(n: Int): Array<String> {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val cal = Calendar.getInstance()
        val out = Array(n) { "" }
        for (i in n - 1 downTo 0) {
            out[i] = fmt.format(cal.time)
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        return out
    }
}
