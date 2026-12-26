package com.zen.blaster.core

import com.zen.blaster.model.Node
import com.zen.blaster.model.Subscription

/** Same retention, deduplication and latency policy for interactive and scheduled refreshes. */
internal object SubscriptionCache {
    private const val WL_GROUP = "⚪ Белый список (аварийные)"
    private fun traitKey(n: Node) = NodeConfig.traitKey(n)
    private fun dismissKey(n: Node) = "${n.sub}|${n.addr}:${n.port}"

    // ПРИМЕТА НОДЫ — по ней сводим повторы и узнаём ноду после обновления.
    //
    // Раньше приметой были только подписка, адрес с портом и имя. На одном
    // хосте провайдер держит несколько разных серверов — например Reality
    // поверх XHTTP и обычный VLESS-TLS, — и у них совпадает всё, кроме
    // протокола с транспортом. Такие ноды считались одной и той же, и при
    // сведении повторов лишние молча выбрасывались: подписка Sirius отдавала
    // 15 серверов, а в списке оставалось 8.
    //
    // Протокол и транспорт в примету входят, а вот путь, SNI и ключи — нет:
    // одну и ту же ноду разные клиенты подписки отдают то ссылкой, то JSON'ом,
    // и мелкие расхождения разбора раздвоили бы её на пустом месте.
    private fun nodeKey(n: Node): String =
        "${n.sub}|${n.type}|${n.transport}|${n.addr}:${n.port}|${n.name}"

    // Та же примета, но БЕЗ адреса: по ней узнаём ноду, которая просто
    // переехала на другой IP. Для сведения повторов такой ключ не годится
    // (у одного провайдера бывают тёзки — «🇧🇪Belgium [Hysteria2]» в списке
    // fastlanehosting встречается дважды), но чтобы отличить переезд от
    // исчезновения — ровно то, что нужно.
    // Паспорт сервера без имени и подписки — по нему сводятся зеркала.
    // ВСЕ параметры подключения: провайдеры отдают варианты одного сервера,
    // отличающиеся только режимом XHTTP, flow или отпечатком, — это разные
    // ноды, склеивать можно лишь точные копии (первая версия ключа на живых
    // подписках 31.10 склеила 22 ноды из 144 — слишком жадно).
    private fun serverKey(n: Node): String = listOf(
        n.type, n.transport, "${n.addr}:${n.port}", n.uuid, n.auth, n.password, n.method,
        n.encryption, n.sni, n.pbk, n.sid, n.spx, n.pqv, n.flow, n.path, n.host, n.serviceName, n.alpn,
        n.security, n.fp, n.obfs, n.obfsPw, n.mode, n.extra, n.fm, n.hopPorts, n.seed, n.headerType,
        n.alterId.toString(), n.insecure.toString(), n.cc
    ).joinToString("|")

    private fun movedKey(n: Node): String =
        "${n.sub}|${n.type}|${n.transport}|${n.name}"

    fun merge(nodes: List<Node>, fresh: List<Node>, srcs: List<Subscription>,
              dismissed: Set<String>, nowMs: Long = System.currentTimeMillis(),
              log: (String) -> Unit = {}): List<Node> {
        if (fresh.isEmpty()) return nodes
        val gotBySub = fresh.groupBy { it.sub }
        val rescued = mutableListOf<Node>()
        // Спасаем ГРУППУ, а не каждую ссылку.
        //
        // Аварийные ссылки все носят одно имя группы. Раньше цикл шёл по
        // источникам и на каждой ссылке добавлял ВЕСЬ прошлый список этой
        // группы заново: четыре ссылки — четыре копии. Список удваивался
        // с каждым обновлением (12 → 48 → 96), одни и те же ноды стояли
        // подряд по пять раз.
        val handled = mutableSetOf<String>()
        for (src in srcs) {
            if (!handled.add(src.name)) continue
            if ((gotBySub[src.name]?.size ?: 0) > 0) continue
            val prev = nodes.filter { it.sub == src.name }
            if (prev.isEmpty()) continue
            rescued += prev
            log("⚠️ «${src.name}» промолчала — оставляю прошлые ${prev.size}")
        }
        // Background refresh only requests subscriptions. Keep manual and whitelist rows intact.
        val managed = srcs.map { it.name }.toSet()
        rescued += nodes.filter { it.sub !in managed }
        // НОДЫ, КОТОРЫЕ ПРОПАЛИ ИЗ ПОДПИСКИ, НЕ УДАЛЯЕМ СРАЗУ.
        //
        // Провайдер убирает сервер из выдачи, когда тот лёг: авария в
        // ЦОДе, переезд, блокировка. Со стороны это выглядит так, будто
        // сервер испарился — был вчера и нет сегодня, а вернётся ли он и
        // когда, узнать неоткуда: в подписке его просто нет.
        //
        // Держим такие ноды в списке с датой пропажи. Вернёт провайдер —
        // пометка снимется сама на ближайшем обновлении. Не вернёт за
        // неделю — уберём совсем, чтобы список не превращался в архив.
        //
        // Спасённые (из молчавшей подписки) сюда НЕ попадают: там источник
        // вообще не ответил, и делать вывод о судьбе конкретной ноды
        // нельзя. Пропажа считается только по подпискам, которые ответили.
        val answered = srcs.map { it.name }.filter { (gotBySub[it]?.size ?: 0) > 0 }.toSet()
        val freshKeys = fresh.map { nodeKey(it) }.toSet()
        // Примета БЕЗ адреса. Нода, у которой сменился только IP, — это та
        // же нода, а не пропавшая плюс новая. Провайдеры с ротацией адресов
        // иначе каждый раз «теряют» половину списка: в журнале 4 сентября
        // одиннадцать нод fastlanehosting уходили в пропавшие и тут же
        // возвращались, и так по кругу весь день.
        val freshMoved = fresh.map { movedKey(it) }.toSet()
        val now = nowMs
        val GONE_TTL = 7L * 24 * 60 * 60 * 1000      // неделя
        val vanished = mutableListOf<Node>()
        // Адреса, которые ЕСТЬ в свежей выдаче. По ним узнаём ноду,
        // которую провайдер переименовал: адрес и порт те же, имя другое.
        val freshAddrs = fresh.map { "${it.sub}|${it.addr}:${it.port}" }.toSet()
        for (n in nodes) {
            if (n.sub !in answered) continue          // источник промолчал
            val key = nodeKey(n)
            if (key in freshKeys) continue            // на месте
            if (movedKey(n) in freshMoved) continue   // на месте, сменила адрес
            // ПЕРЕИМЕНОВАННАЯ — ЭТО НЕ ВТОРАЯ НОДА, А ТА ЖЕ САМАЯ.
            //
            // Провайдер переименовывает ноды когда захочет: у Сириуса
            // «ICEbreaker» разом потеряла ведущий пробел и заодно сменила
            // тип на Reality-XHTTP. Старая запись оставалась в списке
            // призраком — тот же адрес, то же имя с точностью до пробела,
            // но помеченная «нет ответа». Человек видел в списке два
            // одинаковых сервера и не понимал, который живой. Свежая
            // версия уже в списке, призрак выбрасываем.
            if ("${n.sub}|${n.addr}:${n.port}" in freshAddrs) continue
            if (n.gone && now - n.goneAt > GONE_TTL) continue   // ждали неделю, хватит
            if (!n.gone) { n.gone = true; n.goneAt = now }
            vanished += n
        }
        if (vanished.isNotEmpty()) {
            log("🕳 Не пришло в выдаче: ${vanished.size} — из списка НЕ убираю")
            vanished.take(5).forEach { log("   ${it.name} (${it.sub})") }
            log(
                "🕳 не пришли в выдаче: " + vanished.joinToString(", ") { "«${it.name}»" }.take(300))
        }
        // Вернувшиеся — снимаем пометку молча.
        fresh.forEach { it.gone = false; it.goneAt = 0L }

        // И на всякий случай убираем повторы вообще: одна и та же нода
        // может прийти из двух источников сразу.
        val beforeDedup = fresh.size + rescued.size + vanished.size
        val sameSub = (fresh + rescued + vanished).distinctBy { nodeKey(it) }
        // ЗЕРКАЛА: ОДИН СЕРВЕР ИЗ РАЗНЫХ ПОДПИСОК — ОДНА СТРОКА.
        //
        // Ключ nodeKey начинается с имени подписки, и одна и та же нода из
        // двух источников (зеркальные адреса одной панели, белый список и
        // подписка) не сводилась никогда — в списке стояли близнецы.
        // Сводим по «паспорту» сервера: тип, транспорт, адрес, порт, ключ
        // доступа, имя для TLS и путь. Разные ключи доступа к одному
        // серверу — разные ноды, их не трогаем. Оставляем живую копию,
        // а из живых — аварийную, потом подписку, потом ручную ссылку.
        // Конфиг-группа (raw) при сведении не теряется: какая бы копия ни
        // осталась, запасные серверы провайдера едут с ней.
        val rawOf = (fresh + rescued + vanished).filter { it.raw.isNotEmpty() }
            .associate { serverKey(it) to it.raw }
        val deduped = sameSub
            .sortedWith(compareBy({ it.gone },
                { when (it.sub) { WL_GROUP -> 0; "Свои ссылки" -> 2; else -> 1 } }))
            .distinctBy { serverKey(it) }
            .map { n -> if (n.raw.isEmpty()) rawOf[serverKey(n)]?.let { n.copy(raw = it) } ?: n else n }
        if (deduped.size < sameSub.size)
            log(
                "♊ один сервер в нескольких подписках: ${sameSub.size} → ${deduped.size}")
        // Убранные крестиком не возвращаем, даже если панель их отдаёт.

        val list = deduped
            .filterNot { dismissKey(it) in dismissed }
            .sortedWith(compareBy(
            { it.sub },
            { it.badge() },
            { if (it.ping in 1..899) it.ping else 100000 }
        ))
        // Сколько срезало сведение повторов. Строка нужна, чтобы такую
        // пропажу было видно сразу: подписка отдаёт 15 нод, в списке 8 —
        // и без этой цифры непонятно, потерялись они при разборе или при
        // сведении.
        if (beforeDedup > deduped.size)
            log(
                "♊ повторы сведены: $beforeDedup → ${deduped.size}")
        // Помечаем аварийные ноды: по этому флагу к ним применяется
        // отдельный, консервативный набор параметров.
        list.forEach { it.wl = it.sub == WL_GROUP }
        // Переносим уже измеренные пинги на совпадающие ноды, чтобы список
        // не «моргал» в «—» после каждого обновления.
        //
        // По адресу, а не по имени: пинг — это время до адреса, и имя тут
        // ни при чём. А имена провайдеры меняют — у переименованной ноды
        // цифра пропадала бы до следующего замера.
        //
        // Удачную свежую цифру держим и тогда, когда свежий замер дал
        // осечку: «999» или «-1» после одной осечки — это морось, а не
        // новость. Час без удачного ответа — тогда уже говорим как есть.
        val old = nodes.associateBy { traitKey(it) }
        list.forEach { n ->
            old[traitKey(n)]?.let { prev ->
                val prevFresh = prev.pingAt > 0L &&
                    nowMs - prev.pingAt <= com.zen.blaster.core.Subscriptions.PING_HOLD
                if (n.ping !in 1..899 && (prevFresh || n.ping < 0)) {
                    n.ping = prev.ping; n.pingExact = prev.pingExact; n.pingAt = prev.pingAt
                }
                // История молчания и отметка «через неё поднимался туннель»
                // живут в старом объекте: при обновлении подписки ноды
                // пересоздаются с нуля, и без переноса счётчик обнулялся бы
                // каждый раз — глухую было бы не отличить от той, что
                // промолчала впервые.
                if (n.silentTries == 0) n.silentTries = prev.silentTries
                if (n.lastOkAt == 0L) n.lastOkAt = prev.lastOkAt
            }
        }
        return list
    }
}
