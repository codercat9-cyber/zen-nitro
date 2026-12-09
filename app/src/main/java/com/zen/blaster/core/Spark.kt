package com.zen.blaster.core

// ============================================================================
//  libzenspark.so — наш код на SPARK (Ada с доказательством), 4.0.
//
//  Там, где у INCY Rust, у нас SPARK: для каждого обращения к буферу и каждой
//  арифметики в разборе сетевых данных gnatprove доказал, что выхода за
//  границы и переполнения нет ни при каких входных байтах. Исходники и сборка
//  — каталог spark/ в корне репозитория (tools/build.sh).
//
//  Внутри две вещи:
//   • броня процесса — SIGSYS от seccomp превращается в ошибку ENOSYS вместо
//     падения, SIGPIPE игнорируется, лимит открытых файлов поднят до предела;
//   • DPI-щит — локальный SOCKS5 с нарезкой первого пакета TLS, замена ByeDPI.
//     Сам перебирает приёмы, если сервер на приветствие промолчал или сбросил,
//     и запоминает удачный приём для адреса.
//
//  Библиотека без среды исполнения Ada: зависит только от libc, libdl и
//  liblog. Если она всё же не загрузилась (странная прошивка), всё остальное
//  работает как раньше, а щит берёт старый движок ByeDPI.
// ============================================================================
object Spark {

    private const val TAG = "ZenSpark"

    val available: Boolean = try {
        System.loadLibrary("zenspark"); true
    } catch (t: Throwable) {
        android.util.Log.e(TAG, "libzenspark не загрузилась: ${t.message}"); false
    }

    // Биты ответа armor(): что из брони встало.
    const val ARMOR_SIGSYS = 1
    const val ARMOR_SIGPIPE = 2
    const val ARMOR_FILES = 4

    @Volatile private var armorBits = -1

    @JvmStatic private external fun armor(): Int
    @JvmStatic private external fun sigsysCount(): Int
    @JvmStatic private external fun lastSyscall(): Int
    @JvmStatic private external fun fileLimit(): Int
    @JvmStatic private external fun shield(port: Int, strategy: Int): Int
    @JvmStatic private external fun version(): Int

    // Броня — один раз на процесс, как можно раньше (из ZenApp): до того, как
    // загрузится ядро sing-box или AmneziaWG и начнёт делать системные вызовы.
    @Synchronized
    fun armorOnce(): Int {
        if (armorBits >= 0) return armorBits
        armorBits = if (available) try { armor() } catch (_: Throwable) { 0 } else 0
        return armorBits
    }

    // Сколько раз seccomp запретил вызов, а мы вернули ENOSYS вместо падения.
    fun sigsys(): Int = if (available) try { sigsysCount() } catch (_: Throwable) { 0 } else 0
    fun lastBlocked(): Int = if (available) try { lastSyscall() } catch (_: Throwable) { 0 } else 0
    fun files(): Int = if (available) try { fileLimit() } catch (_: Throwable) { 0 } else 0
    fun ver(): Int = if (available) try { version() } catch (_: Throwable) { 0 } else 0

    // Щит: блокируется, пока работает. -1 — порт занять не удалось.
    fun runShield(port: Int, strategy: Int): Int = shield(port, strategy)

    // Строка для журнала подключения.
    fun armorLine(): String {
        val b = armorOnce()
        if (!available) return "🛡️ Броня SPARK недоступна (библиотека не загрузилась)"
        val parts = buildList {
            if (b and ARMOR_SIGSYS != 0) add("запреты seccomp → ENOSYS")
            if (b and ARMOR_SIGPIPE != 0) add("SIGPIPE не роняет")
            // Бит FILES — броня сама подняла лимит. На большинстве прошивок он
            // уже на пределе (32768), поднимать нечего — но показать стоит.
            files().let { if (it > 0) add("файлов до $it" + if (b and ARMOR_FILES != 0) " (поднят)" else "") }
        }
        val tail = sigsys().let { if (it > 0) " · перехвачено вызовов: $it (последний №${lastBlocked()})" else "" }
        return "🛡️ Броня SPARK: " + (if (parts.isEmpty()) "не встала" else parts.joinToString(", ")) + tail
    }
}
