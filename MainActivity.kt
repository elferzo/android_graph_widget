package com.example.graphwidget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.text.format.DateFormat
import android.util.Log
import android.widget.RemoteViews
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Виджет шагов и калорий.
 *
 * В сеть не ходит и в Garmin не стучится. Источник данных — локальный файл
 * GarminStore, который наполняет PanelClient одним запросом к панели.
 * Нет значения -> Float.NaN -> на графике прочерк, линия рвётся, а не падает в ноль.
 */
class ActivityWidget : AppWidgetProvider() {

    companion object {
        const val ACTION_UPDATE = "com.example.graphwidget.ACTION_UPDATE_ACTIVITY"
        const val COLOR_CAL = "#FF6D00"
        const val COLOR_STP = "#29B6F6"

        const val STP_MAX = 30_000f
        const val CAL_MAX = 6_000f

        private const val INTERVAL_MS = 15 * 60 * 1000L
        private const val STALE_MS = 3 * 60 * 60 * 1000L

        fun updateWidgets(context: Context) {
            val awm = context.getSystemService(Context.APPWIDGET_SERVICE) as AppWidgetManager
            val ids = awm.getAppWidgetIds(ComponentName(context, ActivityWidget::class.java))
            for (id in ids) updateWidget(context, awm, id)
        }

        fun updateWidget(context: Context, awm: AppWidgetManager, widgetId: Int) {
            // 1. Сразу рисуем то, что уже лежит в файле. Сети здесь нет вообще.
            draw(context, awm, widgetId)

            // 2. Затем один запрос к панели. Не удался — на экране остаётся прежнее.
            Thread {
                val ok = try {
                    PanelClient.refreshWeek(context)
                } catch (e: Exception) {
                    Log.e("ActivityWidget", "панель: ${e.javaClass.simpleName}: ${e.message}")
                    false
                }
                if (ok) draw(context, awm, widgetId)
            }.start()
        }

        private fun draw(context: Context, awm: AppWidgetManager, widgetId: Int) {
            val stp = GarminStore.series(context, GarminStore.KEY_STEPS)
            val cal = GarminStore.series(context, GarminStore.KEY_CALORIES)
            val labels = dateLabels(context)
            val stale = !GarminStore.hasData(context) ||
                    GarminStore.isStale(context, STALE_MS)

            val rv = RemoteViews(context.packageName, R.layout.widget_activity_chart)
            rv.setImageViewBitmap(R.id.activity_chart_image,
                buildChartBitmap(cal, stp, labels, stale))
            awm.updateAppWidget(widgetId, rv)
        }

        /** Подписи оси X берутся из того же файла, что и данные, — иначе даты съезжают. */
        private fun dateLabels(context: Context): Array<String> {
            val iso = GarminStore.dates(context, 7)
            val inFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val outFmt = SimpleDateFormat("dd.MM", Locale.getDefault())
            return Array(iso.size) { i ->
                try {
                    outFmt.format(inFmt.parse(iso[i])!!)
                } catch (e: Exception) {
                    ""
                }
            }
        }

        fun updatedAgo(context: Context): String {
            val u = GarminStore.updatedAt(context)
            if (u <= 0L) return "нет данных"
            val min = (System.currentTimeMillis() / 1000L - u) / 60L
            return when {
                min < 1L -> "только что"
                min < 60L -> "${min} мин назад"
                min < 48 * 60L -> "${min / 60L} ч назад"
                else -> "${min / (24 * 60L)} дн назад"
            }
        }

        fun buildChartBitmap(
            calData: FloatArray,
            stpData: FloatArray,
            dateLabels: Array<String>,
            stale: Boolean = false
        ): Bitmap {
            val W = 800; val H = 360
            val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

            val titleH = 52f
            val padL   = 58f; val padR = 12f
            val padT   = titleH + 4f; val padB = 10f
            val plotRect = RectF(padL, padT, W - padR, H - padB)
            val cW = plotRect.width(); val cH = plotRect.height()

            val n = 7
            val dates = dateLabels
            val todayRightExtra = 0.55f
            val xRange = (n - 1).toFloat() + todayRightExtra

            // ── Две независимые оси ───────────────────────────────────────
            fun yPxStp(v: Float) = plotRect.top + cH * (1f - v / STP_MAX)
            fun yPxCal(v: Float) = plotRect.top + cH * (1f - v / CAL_MAX)
            fun xPx(i: Float)    = plotRect.left + (i / xRange) * cW

            // ── Заголовок ─────────────────────────────────────────────────
            val uPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#888899"); textSize = 23f; typeface = Typeface.MONOSPACE
            }
            val calPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor(COLOR_CAL); textSize = 23f; typeface = Typeface.MONOSPACE
            }
            val stpPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor(COLOR_STP); textSize = 23f; typeface = Typeface.MONOSPACE
            }
            val leftU = "___"; val leftUW = uPaint.measureText(leftU)
            val calWordW = calPaint.measureText("calories")
            val charW = uPaint.measureText("_")
            val rightCnt = ((W - padR - padL - leftUW - calWordW) / charW).toInt()

            canvas.drawText(leftU, padL, padT - 26f, uPaint)
            canvas.drawText("calories", padL + leftUW, padT - 26f, calPaint)
            canvas.drawText("_".repeat(rightCnt), padL + leftUW + calWordW, padT - 26f, uPaint)
            canvas.drawText("steps", padL + leftUW, padT - 4f, stpPaint)

            // ── Индикатор устаревших данных (файл не обновлялся сутки) ─────
            if (stale) {
                Paint(Paint.ANTI_ALIAS_FLAG).also {
                    it.color = Color.argb(200, 0xFF, 0xB3, 0x00)
                    canvas.drawCircle(W - padR - 8f, padT - 18f, 4.5f, it)
                }
            }

            // ── Заливка + рамка ───────────────────────────────────────────
            Paint(Paint.ANTI_ALIAS_FLAG).also {
                it.color = Color.argb(128, 0x22, 0x22, 0x2E); it.style = Paint.Style.FILL
                canvas.drawRect(plotRect, it)
            }
            Paint(Paint.ANTI_ALIAS_FLAG).also {
                it.color = Color.BLACK; it.style = Paint.Style.STROKE; it.strokeWidth = 1.2f
                canvas.drawRect(plotRect, it)
            }

            // ── Сетка ─────────────────────────────────────────────────────
            val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#55444455"); strokeWidth = 0.8f
                pathEffect = DashPathEffect(floatArrayOf(9f, 8f), 0f)
            }
            for (pct in listOf(0.2f, 0.4f, 0.6f, 0.8f)) {
                val gy = plotRect.top + cH * pct
                canvas.drawLine(plotRect.left, gy, plotRect.right, gy, gridPaint)
            }

            // ── Подписи оси Y — невидимые, только выравнивают отступ ─────
            val yLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(0, 0x77, 0x88, 0x99)
                textSize = 19f; textAlign = Paint.Align.RIGHT
            }
            for (label in listOf("0", "60%", "100%")) {
                val gy = when (label) {
                    "0"    -> yPxStp(0f)
                    "60%"  -> yPxStp(STP_MAX * 0.6f)
                    else   -> yPxStp(STP_MAX)
                }
                canvas.drawText(label, padL - 6f, gy + 7f, yLabelPaint)
            }

            // ── TODAY box ─────────────────────────────────────────────────
            val todayIdx = n - 1
            val todayXc  = xPx(todayIdx.toFloat())
            val halfL = cW / xRange * 0.46f; val halfR = cW / xRange * 0.52f
            val boxRF = RectF(todayXc - halfL, plotRect.top, todayXc + halfR, plotRect.bottom)
            for ((lw, alpha) in listOf(14f to 20, 9f to 40, 5f to 80, 2.5f to 140)) {
                Paint(Paint.ANTI_ALIAS_FLAG).also {
                    it.color = Color.argb(alpha, 0x4C, 0xAF, 0x50)
                    it.style = Paint.Style.STROKE; it.strokeWidth = lw
                    canvas.drawRoundRect(boxRF, 6f, 6f, it)
                }
            }
            Paint(Paint.ANTI_ALIAS_FLAG).also {
                it.color = Color.parseColor("#4CAF50"); it.style = Paint.Style.STROKE
                it.strokeWidth = 2f; it.pathEffect = DashPathEffect(floatArrayOf(8f, 5f), 0f)
                canvas.drawRoundRect(boxRF, 6f, 6f, it)
            }

            // ── Даты ─────────────────────────────────────────────────────
            val labelY = plotRect.bottom - 8f
            Paint(Paint.ANTI_ALIAS_FLAG).also {
                it.color = Color.parseColor("#4CAF50"); it.textSize = 19f
                it.typeface = Typeface.DEFAULT_BOLD; it.textAlign = Paint.Align.CENTER
                canvas.drawText("today", (boxRF.left + boxRF.right) / 2f, labelY, it)
            }
            val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE; textSize = 18f; textAlign = Paint.Align.CENTER
            }
            for (i in 1..5) canvas.drawText(dates[i], xPx(i.toFloat()), labelY, datePaint)

            // ── Calories линия (вспомогательная ось 0–6000) ───────────────
            val calPath = Path()
            var calPen = false
            for (i in 0 until n) {
                if (calData[i].isNaN()) { calPen = false; continue }
                val px = xPx(i.toFloat()); val py = yPxCal(calData[i])
                if (!calPen) calPath.moveTo(px, py) else calPath.lineTo(px, py)
                calPen = true
            }
            Paint(Paint.ANTI_ALIAS_FLAG).also {
                it.color = Color.parseColor(COLOR_CAL); it.strokeWidth = 2.2f
                it.style = Paint.Style.STROKE; it.alpha = 220
                canvas.drawPath(calPath, it)
            }
            val calLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor(COLOR_CAL); textSize = 17f; textAlign = Paint.Align.CENTER
            }
            for (i in 0 until n) {
                val px = xPx(i.toFloat())
                if (calData[i].isNaN()) {
                    canvas.drawText("-", px, yPxCal(0f) - 8f, calLabel)
                    continue
                }
                canvas.drawText("${calData[i].toInt()}", px, yPxCal(calData[i]) - 8f, calLabel)
            }

            // ── Steps линия (основная ось 0–30000) ────────────────────────
            val stpPath = Path()
            var stpPen = false
            for (i in 0 until n) {
                if (stpData[i].isNaN()) { stpPen = false; continue }
                val px = xPx(i.toFloat()); val py = yPxStp(stpData[i])
                if (!stpPen) stpPath.moveTo(px, py) else stpPath.lineTo(px, py)
                stpPen = true
            }
            Paint(Paint.ANTI_ALIAS_FLAG).also {
                it.color = Color.parseColor(COLOR_STP); it.strokeWidth = 1.8f
                it.style = Paint.Style.STROKE; it.alpha = 220
                canvas.drawPath(stpPath, it)
            }
            val stpLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor(COLOR_STP); textSize = 17f; textAlign = Paint.Align.CENTER
            }
            for (i in 0 until n) {
                val px = xPx(i.toFloat())
                if (stpData[i].isNaN()) {
                    canvas.drawText("-", px, yPxStp(0f) - 8f, stpLabel)
                    continue
                }
                canvas.drawText("${stpData[i].toInt()}", px, yPxStp(stpData[i]) - 8f, stpLabel)
            }

            return bmp
        }

        fun scheduleAlarm(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(
                context, 1,
                Intent(context, ActivityWidget::class.java).apply { action = ACTION_UPDATE },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                    System.currentTimeMillis() + INTERVAL_MS, pi)
            } catch (e: SecurityException) {
                am.setInexactRepeating(AlarmManager.RTC_WAKEUP,
                    System.currentTimeMillis() + INTERVAL_MS, INTERVAL_MS, pi)
            }
        }
    }

    override fun onUpdate(context: Context, awm: AppWidgetManager, ids: IntArray) {
        for (id in ids) updateWidget(context, awm, id)
        scheduleAlarm(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_UPDATE) { updateWidgets(context); scheduleAlarm(context) }
    }

    override fun onEnabled(context: Context) { scheduleAlarm(context) }

    override fun onDisabled(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(PendingIntent.getBroadcast(
            context, 1,
            Intent(context, ActivityWidget::class.java).apply { action = ACTION_UPDATE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ))
    }
}
