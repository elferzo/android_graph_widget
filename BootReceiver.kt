package com.example.graphwidget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * После перезагрузки телефона и после обновления APK будит оба виджета.
 *
 * Работает через обычный broadcast ACTION_APPWIDGET_UPDATE, поэтому не зависит
 * от сигнатур updateWidget/scheduleAlarm внутри провайдеров: системный
 * onUpdate() сам нарисует данные из файла и запустит один запрос к панели.
 *
 * В AndroidManifest.xml нужен приёмник и разрешение:
 *
 *     <uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
 *
 *     <receiver android:name=".BootReceiver" android:exported="true">
 *         <intent-filter>
 *             <action android:name="android.intent.action.BOOT_COMPLETED" />
 *             <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
 *             <action android:name="android.intent.action.QUICKBOOT_POWERON" />
 *         </intent-filter>
 *     </receiver>
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "android.intent.action.HTC_QUICKBOOT_POWERON" -> wakeWidgets(context)
            else -> return
        }
    }

    private fun wakeWidgets(context: Context) {
        val awm = AppWidgetManager.getInstance(context)
        var woke = 0

        for (cls in listOf(GraphWidget::class.java, ActivityWidget::class.java)) {
            try {
                val ids = awm.getAppWidgetIds(ComponentName(context, cls))
                if (ids.isEmpty()) continue

                val update = Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE).apply {
                    setClass(context, cls)
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                }
                context.sendBroadcast(update)
                woke += ids.size
            } catch (e: Exception) {
                Log.e(TAG, "${cls.simpleName}: ${e.javaClass.simpleName}: ${e.message}")
            }
        }

        Log.i(TAG, "разбужено виджетов: $woke")
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
