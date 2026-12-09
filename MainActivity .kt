package com.example.graphwidget

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Единственный экран настройки.
 *
 * Никакого Garmin-токена здесь нет: приложение получает готовые недельные ряды
 * с панели. Достаточно адреса, логина и пароля панели.
 *
 * UI строится кодом, чтобы не зависеть от activity_main.xml и R.id.
 */
class MainActivity : Activity() {

    private lateinit var urlField: EditText
    private lateinit var userField: EditText
    private lateinit var passField: EditText
    private lateinit var status: TextView
    private lateinit var btnCheck: Button
    private lateinit var btnSave: Button

    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(18), px(18), px(18))
        }

        root.addView(TextView(this).apply {
            text = "Панель Garmin"
            textSize = 22f
            setTypeface(typeface, Typeface.BOLD)
        })

        root.addView(TextView(this).apply {
            text = "Виджет берёт недельные ряды только с панели. " +
                   "Токен и пароль Garmin больше не нужны — они остаются на сервере."
            textSize = 13f
            setPadding(0, px(6), 0, px(14))
        })

        fun label(t: String) = TextView(this).apply {
            text = t
            textSize = 14f
            setPadding(0, px(10), 0, px(2))
        }

        root.addView(label("Адрес панели"))
        urlField = EditText(this).apply {
            setSingleLine(true)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            hint = PanelClient.DEFAULT_URL
        }
        root.addView(urlField)

        root.addView(label("Логин"))
        userField = EditText(this).apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        root.addView(userField)

        root.addView(label("Пароль"))
        passField = EditText(this).apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        root.addView(passField)

        btnCheck = Button(this).apply { text = "Проверить панель" }
        root.addView(btnCheck)

        btnSave = Button(this).apply { text = "Сохранить и обновить виджеты" }
        root.addView(btnSave)

        root.addView(Button(this).apply {
            text = "Очистить локальные данные"
            setOnClickListener {
                GarminStore.clear(this@MainActivity)
                GraphWidget.updateWidgets(this@MainActivity)
                ActivityWidget.updateWidgets(this@MainActivity)
                say("Локальные данные очищены. Виджеты покажут «нет данных».")
            }
        })

        status = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setPadding(0, px(14), 0, 0)
        }
        root.addView(status)

        setContentView(ScrollView(this).apply { addView(root) })

        val saved = PanelClient.configured(this)
        urlField.setText(if (saved) PanelClient.baseUrl(this) else PanelClient.DEFAULT_URL)
        userField.setText(if (saved) PanelClient.userName(this) else PanelClient.DEFAULT_USER)
        passField.setText("")

        btnCheck.setOnClickListener { onCheck() }
        btnSave.setOnClickListener { onSave() }

        showState()
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) showState()
    }

    // ── Действия ──────────────────────────────────────────────────────────

    private fun onCheck() {
        val url = urlField.text.toString().trim()
        val user = userField.text.toString().trim()
        val pass = passField.text.toString()
        if (url.isEmpty() || user.isEmpty()) {
            say("Заполните адрес и логин")
            return
        }
        busy(true, "Проверяю панель…")
        Thread {
            try {
                val base = PanelClient.verify(url, user, pass)
                ui.post {
                    busy(false, "Панель отвечает: $base\nНажмите «Сохранить и обновить виджеты»")
                }
            } catch (e: Exception) {
                val why = PanelClient.lastErr ?: "${e.javaClass.simpleName}: ${e.message}"
                ui.post { busy(false, "Панель не ответила.\n$why") }
            }
        }.start()
    }

    private fun onSave() {
        val url = urlField.text.toString().trim()
        val user = userField.text.toString().trim()
        val pass = passField.text.toString()
        if (url.isEmpty() || user.isEmpty() || pass.isEmpty()) {
            say("Нужны адрес, логин и пароль панели")
            return
        }
        busy(true, "Сохраняю и запрашиваю неделю…")
        Thread {
            try {
                PanelClient.saveCredentials(this, url, user, pass, null)
                val ok = PanelClient.refreshWeek(this)
                ui.post {
                    if (ok) {
                        GraphWidget.updateWidgets(this)
                        ActivityWidget.updateWidgets(this)
                        busy(false, "Готово. Данные загружены, виджеты обновлены.\n\n" + stateText())
                    } else {
                        busy(false, "Настройки сохранены, но данные не получены.\n" +
                                (PanelClient.lastErr ?: "неизвестная ошибка") +
                                "\nВиджеты показывают последнее из кэша.")
                    }
                }
            } catch (e: Exception) {
                val why = PanelClient.lastErr ?: "${e.javaClass.simpleName}: ${e.message}"
                ui.post { busy(false, "Не удалось сохранить.\n$why") }
            }
        }.start()
    }

    // ── Вспомогательное ───────────────────────────────────────────────────

    private fun busy(on: Boolean, text: String) {
        btnCheck.isEnabled = !on
        btnSave.isEnabled = !on
        status.text = text
    }

    private fun say(t: String) = ui.post { status.text = t }

    private fun showState() {
        status.text = stateText()
    }

    private fun stateText(): String {
        if (!PanelClient.configured(this)) {
            return "Панель не настроена.\nВведите адрес, логин и пароль."
        }
        val sb = StringBuilder()
        sb.append("Панель: ").append(PanelClient.baseUrl(this)).append('\n')
        sb.append("Пользователь: ").append(PanelClient.userName(this)).append('\n')
        if (!GarminStore.hasData(this)) {
            sb.append("Локальных данных нет — сохраните настройки, чтобы загрузить неделю.")
            return sb.toString()
        }
        val upd = GarminStore.updatedAt(this)
        val mins = if (upd <= 0L) -1L else (System.currentTimeMillis() / 1000L - upd) / 60L
        sb.append("Обновлено: ").append(ago(mins)).append('\n')
        val dates = GarminStore.dates(this, 7)
        val filled = dates.count { it.isNotEmpty() }
        sb.append("Дней в файле: ").append(filled).append(" из 7")
        if (dates.isNotEmpty() && dates.last().isNotEmpty()) {
            sb.append('\n').append("Последний день: ").append(dates.last())
        }
        return sb.toString()
    }

    private fun ago(mins: Long): String = when {
        mins < 0L -> "нет данных"
        mins < 1L -> "только что"
        mins < 60L -> "$mins мин назад"
        mins < 48 * 60L -> "${mins / 60L} ч назад"
        else -> "${mins / (24 * 60L)} дн назад"
    }
}
