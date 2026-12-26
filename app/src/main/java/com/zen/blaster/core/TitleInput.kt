package com.zen.blaster.core

const val TITLE_LIMIT = 24

/** Keep a one-line heading and never split a UTF-16 surrogate pair at the limit. */
fun titleInput(text: String): String {
    val line = text.replace('\n', ' ').replace('\r', ' ')
    return if (line.codePointCount(0, line.length) <= TITLE_LIMIT) line
    else line.substring(0, line.offsetByCodePoints(0, TITLE_LIMIT))
}
