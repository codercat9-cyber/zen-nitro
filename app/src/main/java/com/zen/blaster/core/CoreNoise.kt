package com.zen.blaster.core

// ============================================================================
//  ШУМ ЯДЕР, КОТОРЫЙ НЕ ОШИБКА, 24.11.2026.
//
//  sing-box и Xray пишут ERROR на то, что у живого туннеля бывает сотни раз
//  в час, — и журнал горел красным, а человек видел «ошибок сыпало нормально»:
//   • «connection download/upload closed: … endpoint not connected» — приложение
//     на телефоне уже закрыло своё соединение, ядро закрывает свою сторону и
//     сообщает, что второго конца нет;
//   • «failed to handle UDP input > io: read/write on closed pipe» — Xray закрыл
//     отслужившую UDP-сессию;
//   • «use of closed network connection», «context canceled» — штатное закрытие.
//  Эти строки — серым «ядро», без счёта в «Ошибки» и без места в следе ядра
//  (CoreTrail). Настоящие беды (refused, timeout, reset к серверу) — как были,
//  и их разбирает CoreAutopsy.
// ============================================================================
object CoreNoise {
    // 26.11: + «report handshake success» (приложение ушло раньше дозвона),
    // «software caused connection abort» и «missing default interface» (пересадка сети).
    private val BENIGN = Regex("(?i)endpoint not connected|failed to handle UDP input|" +
        "use of closed network connection|context canceled|Connection closed immediately|deprecated|" +
        "report handshake success|software caused connection abort|missing default interface|" +
        // 06.12: наша же проверка SOCKS Xray (CoreAutopsy) здоровается и уходит —
        // Xray пишет это ошибкой, а разбор потом разбирал сам себя.
        "failed to read username and password for authentication > EOF")

    fun benign(s: String): Boolean = BENIGN.containsMatchIn(s)
}
