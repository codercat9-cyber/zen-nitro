package com.zen.trap

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

// ============================================================================
//  Экран «Охотника»: включить/выключить, круг сейчас, как часто, последний
//  круг и лента находок. Обычные View — без Compose, чтобы APK был крохой.
// ============================================================================
class MainActivity : Activity() {

    private val bg = Color.parseColor("#0E1116")
    private val card = Color.parseColor("#181D25")
    private val fg = Color.parseColor("#E6EAF0")
    private val dim = Color.parseColor("#8A93A3")
    private val accent = Color.parseColor("#7CE0B8")

    private lateinit var status: TextView
    private lateinit var toggle: Button
    private lateinit var round: TextView
    private lateinit var feed: TextView
    private val chips = mutableListOf<Pair<Int, Button>>()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        window.statusBarColor = bg
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(20), dp(16), dp(16)) }
        root.addView(text("🎯 Zen Охотник", 22f, fg, bold = true))
        root.addView(text("Ловит почерк ТСПУ мимо туннеля: сбросы по имени, тишину, заморозку на 16 КБ, " +
            "подложенный DNS и «то да, то нет» — признак вероятностного (ИИ) решения.", 13f, dim).apply { setPadding(0, dp(4), 0, dp(12)) })

        status = text("", 14f, fg)
        root.addView(box(status))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(10), 0, 0) }
        toggle = button("") { onToggle() }
        row.addView(toggle, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(button("Круг сейчас") { start(HuntService.ACTION_NOW) }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        root.addView(row)

        val ivl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, 0) }
        ivl.addView(text("Раз в", 13f, dim).apply { setPadding(0, 0, dp(8), 0) })
        for (m in listOf(5, 15, 30, 60)) {
            val b = button("$m мин") { HuntService.prefs(this).edit().putInt("min", m).apply(); paint() }
            chips += m to b
            ivl.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(4) })
        }
        root.addView(ivl)

        root.addView(text("Последний круг", 15f, accent, bold = true).apply { setPadding(0, dp(16), 0, dp(6)) })
        round = text("", 12.5f, fg).apply { typeface = Typeface.MONOSPACE }
        root.addView(box(round))

        val fr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(16), 0, dp(6)) }
        fr.addView(text("Находки", 15f, accent, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        fr.addView(button("Поделиться") { share() })
        root.addView(fr)
        feed = text("", 12.5f, fg).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        root.addView(box(feed))

        root.addView(text("Легенда: ✅ ответил сервер · ✋ сброс · 🔇 тишина · 🧊 заморозка · 🎲 то да, то нет · " +
            "⚡ правило поменялось · ⚪ белые списки · 🪤 два ответа DNS", 11.5f, dim).apply { setPadding(0, dp(12), 0, 0) })

        setContentView(ScrollView(this).apply { setBackgroundColor(bg); addView(root) })
        HuntService.onUpdate = { runOnUiThread { paint() } }
        if (HuntService.prefs(this).getBoolean("on", false) && !HuntService.running) start(null)
    }

    override fun onResume() { super.onResume(); paint() }
    override fun onDestroy() { HuntService.onUpdate = null; super.onDestroy() }

    private fun onToggle() {
        if (HuntService.running) start(HuntService.ACTION_STOP) else start(null)
        toggle.postDelayed({ paint() }, 300)
    }

    private fun start(action: String?) {
        val i = Intent(this, HuntService::class.java).setAction(action)
        if (action == HuntService.ACTION_STOP) startService(i) else startForegroundService(i)
    }

    private fun paint() {
        val (net, vpn) = Hunt.netLine(this)
        val on = HuntService.running
        status.text = buildString {
            append(if (on) (if (HuntService.busy) "🟢 круг идёт…" else "🟢 охочусь") else "⚪ выключен")
            append("\nсеть: $net")
            append(if (vpn) "\n⚠️ я внутри VPN — обнови Zen до 3.9 или добавь меня в «мимо туннеля»" else "\nвижу сеть оператора напрямую ✓")
            if (HuntService.lastAt > 0) append("\nпоследний круг: " +
                java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.US).format(java.util.Date(HuntService.lastAt)))
        }
        toggle.text = if (on) "Остановить" else "Начать охоту"
        val m = HuntService.interval(this)
        chips.forEach { (v, b) -> b.setTextColor(if (v == m) bg else fg); (b.background as GradientDrawable).setColor(if (v == m) accent else card) }
        round.text = HuntService.lastRound.joinToString("\n").ifEmpty { lastFromJournal() }
        val ev = Hunt.events(this)
        feed.text = (if (ev.exists()) ev.readLines().takeLast(120).reversed().joinToString("\n") else "")
            .ifEmpty { "пока пусто — находки появятся здесь" }
    }

    // После перезапуска экрана — коротко из журнала.
    private fun lastFromJournal(): String {
        val f = Hunt.journal(this); if (!f.exists()) return "ещё не было"
        val o = try { org.json.JSONObject(f.readLines().last()) } catch (_: Throwable) { return "ещё не было" }
        val r = o.optJSONObject("res") ?: return "ещё не было"
        return r.keys().asSequence().joinToString("\n") { k ->
            val x = r.getJSONObject(k)
            "$k: ${x.optString("out", "")} ${x.optString("note", "")}".trim() + (if (x.optBoolean("flaky")) " 🎲" else "")
        }
    }

    private fun share() {
        val ev = Hunt.events(this).let { if (it.exists()) it.readText() else "" }
        val j = Hunt.journal(this).let { if (it.exists()) it.readLines().takeLast(48).joinToString("\n") else "" }
        val body = "Zen Охотник — находки\n\n$ev\n\n— последние круги (JSONL) —\n$j"
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, body.takeLast(90_000)), "Отправить журнал"))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun box(v: View) = LinearLayout(this).apply {
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = GradientDrawable().apply { setColor(card); cornerRadius = dp(14).toFloat() }
        addView(v)
    }

    private fun button(s: String, on: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 13f; setTextColor(fg)
        background = GradientDrawable().apply { setColor(card); cornerRadius = dp(12).toFloat() }
        setOnClickListener { on() }
    }
}
