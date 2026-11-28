package com.example.graphwidget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.util.Log
import android.widget.RemoteViews
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Виджет recovery / sleep.
 *
 * В сеть не ходит и в Garmin не стучится. Источник данных — локальный файл
 * GarminStore, который наполняет PanelClient одним запросом к панели.
 * Нет значения -> Float.NaN -> на графике прочерк, линия рвётся, а не падает в ноль.
 */
class GraphWidget : AppWidgetProvider() {

    companion object {
        const val ACTION_UPDATE = "com.example.graphwidget.ACTION_UPDATE_GRAPH"
        const val COLOR_REC = "#FFB300"
        const val COLOR_SLP = "#29B6F6"

        private const val INTERVAL_MS = 60 * 60 * 1000L
        private const val STALE_MS = 6 * 60 * 60 * 1000L

        fun updateWidgets(context: Context) {
            val awm = context.getSystemService(Context.APPWIDGET_SERVICE) as AppWidgetManager
            val ids = awm.getAppWidgetIds(ComponentName(context, GraphWidget::class.java))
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
                    Log.e("GraphWidget", "панель: ${e.javaClass.simpleName}: ${e.message}")
                    false
                }
                if (ok) draw(context, awm, widgetId)
            }.start()
        }

        /**
         * Идентификатор ImageView ищем по имени: если в layout он называется иначе,
         * виджет всё равно отрисуется, и сборка не зависит от R.id.
         */
        private fun imageId(context: Context): Int {
            for (name in listOf("chart_image", "calorie_chart_image", "graph_image", "imageView")) {
                val id = context.resources.getIdentifier(name, "id", context.packageName)
                if (id != 0) return id
            }
            Log.e("GraphWidget", "в layout не найден ImageView для графика")
            return 0
        }

        private fun draw(context: Context, awm: AppWidgetManager, widgetId: Int) {
            val rec = GarminStore.series(context, GarminStore.KEY_RECOVERY)
            val slp = GarminStore.series(context, GarminStore.KEY_SLEEP)
            val stale = !GarminStore.hasData(context) || GarminStore.isStale(context, STALE_MS)

            val rv = RemoteViews(context.packageName, R.layout.widget_calorie_chart)
            val id = imageId(context)
            if (id != 0) {
                rv.setImageViewBitmap(id, buildChartBitmap(rec, slp, dateLabels(context), stale))
            }
            awm.updateAppWidget(widgetId, rv)
        }

        /** Подписи оси X берутся из того же файла, что и данные, — иначе даты съезжают. */
        private fun dateLabels(context: Context): Array<String> {
            val iso = GarminStore.dates(context, 7)
            val inFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val outFmt = SimpleDateFormat("dd.MM", Locale.getDefault())
            return Array(7) { i ->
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
            recData: FloatArray,
            slpData: FloatArray,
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

            // ── Ось 0–100 для обоих рядов ────────────────────────────────
            fun yPx(v: Float) = plotRect.top + cH * (1f - v / 100f)
            fun xPx(i: Float) = plotRect.left + (i / xRange) * cW

            // ── Заголовок ─────────────────────────────────────────────────
            val uPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#888899"); textSize = 23f; typeface = Typeface.MONOSPACE
            }
            val recPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor(COLOR_REC); textSize = 23f; typeface = Typeface.MONOSPACE
            }
            val slpPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor(COLOR_SLP); textSize = 23f; typeface = Typeface.MONOSPACE
            }
            val leftU = "___"; val leftUW = uPaint.measureText(leftU)
            val recWordW = recPaint.measureText("recovery")
            val charW = uPaint.measureText("_")
            val rightCnt = ((W - padR - padL - leftUW - recWordW) / charW).toInt()

            canvas.drawText(leftU, padL, padT - 26f, uPaint)
            canvas.drawText("recovery", padL + leftUW, padT - 26f, recPaint)
            canvas.drawText("_".repeat(rightCnt), padL + leftUW + recWordW, padT - 26f, uPaint)
            canvas.drawText("sleep", padL + leftUW, padT - 4f, slpPaint)

            // ── Индикатор устаревших данных ───────────────────────────────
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

            // ── Подписи оси Y ─────────────────────────────────────────────
            val yLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#99AABB"); textSize = 17f; textAlign = Paint.Align.RIGHT
            }
            canvas.drawText("100%", padL - 6f, yPx(100f) + 7f, yLabelPaint)
            canvas.drawText("60%", padL - 6f, yPx(60f) + 7f, yLabelPaint)
            canvas.drawText("0%", padL - 6f, yPx(0f) + 7f, yLabelPaint)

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

            // ── Recovery линия ────────────────────────────────────────────
            val recPath = Path()
            var recPen = false
            for (i in 0 until n) {
                if (recData[i].isNaN()) { recPen = false; continue }
                val px = xPx(i.toFloat()); val py = yPx(recData[i])
                if (!recPen) recPath.moveTo(px, py) else recPath.lineTo(px, py)
                recPen = true
            }
            Paint(Paint.ANTI_ALIAS_FLAG).also {
                it.color = Color.parseColor(COLOR_REC); it.strokeWidth = 2.2f
                it.style = Paint.Style.STROKE; it.alpha = 220
                canvas.drawPath(recPath, it)
            }
            val recLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor(COLOR_REC); textSize = 17f; textAlign = Paint.Align.CENTER
            }
            for (i in 0 until n) {
                val px = xPx(i.toFloat())
                if (recData[i].isNaN()) {
                    canvas.drawText("-", px, yPx(50f) + 31f, recLabel)
                    continue
                }
                canvas.drawText("${recData[i].toInt()}", px, yPx(recData[i]) + 24f, recLabel)
            }

            // ── Sleep линия ───────────────────────────────────────────────
            val slpPath = Path()
            var slpPen = false
            for (i in 0 until n) {
                if (slpData[i].isNaN()) { slpPen = false; continue }
                val px = xPx(i.toFloat()); val py = yPx(slpData[i])
                if (!slpPen) slpPath.moveTo(px, py) else slpPath.lineTo(px, py)
                slpPen = true
            }
            Paint(Paint.ANTI_ALIAS_FLAG).also {
                it.color = Color.parseColor(COLOR_SLP); it.strokeWidth = 1.8f
                it.style = Paint.Style.STROKE; it.alpha = 220
                canvas.drawPath(slpPath, it)
            }
            val slpLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor(COLOR_SLP); textSize = 17f; textAlign = Paint.Align.CENTER
            }
            for (i in 0 until n) {
                val px = xPx(i.toFloat())
                if (slpData[i].isNaN()) {
                    canvas.drawText("-", px, yPx(50f) - 8f, slpLabel)
                    continue
                }
                canvas.drawText("${slpData[i].toInt()}", px, yPx(slpData[i]) - 8f, slpLabel)
            }

            return bmp
        }

        fun scheduleAlarm(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(
                context, 0,
                Intent(context, GraphWidget::class.java).apply { action = ACTION_UPDATE },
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
            context, 0,
            Intent(context, GraphWidget::class.java).apply { action = ACTION_UPDATE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ))
    }
}
