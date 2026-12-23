package com.zen.blaster

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

// Приёмник переноса из второй версии Zen (обычная ↔ стелс), см. core/Transfer.
// Открыт только приложениям с нашей подписью (разрешение уровня signature в
// манифесте) — без экрана: принял, сказал, открыл главный экран.
class TransferActivity : Activity() {
    companion object { const val RELOAD = "zen_reload" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val json = intent?.getStringExtra(com.zen.blaster.core.Transfer.EXTRA)
        if (!json.isNullOrEmpty()) {
            runCatching {
                java.io.File(getExternalFilesDir(null), "zen_transfer_backup.json").writeText(json, Charsets.UTF_8)
            }
        }
        val msg = if (json.isNullOrEmpty()) "Перенос: пустой пакет" else try {
            val (s, a) = com.zen.blaster.core.Transfer.import(this, json)
            "Перенесено: подписок $s, профилей Amnezia $a"
        } catch (t: Throwable) { "Перенос не удался: ${t.message}" }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        startActivity(Intent(this, MainActivity::class.java).putExtra(RELOAD, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }
}
