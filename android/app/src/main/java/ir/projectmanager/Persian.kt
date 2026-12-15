package ir.projectmanager

import java.util.Locale

object Persian {
    private val spaces = Regex("[\\s\\p{Z}]+")

    fun normalize(input: String): String = buildString {
        for (c in input) {
            when (c) {
                'ي' -> append('ی')
                'ك' -> append('ک')
                'ة', 'ۀ' -> append('ه')
                in '۰'..'۹', in '٠'..'٩' -> append(c.digitToInt())
                '\u200c', '-', '_', '،', '؟', '؛' -> append(' ')
                'ـ', in '\u064b'..'\u065f' -> Unit
                else -> append(c)
            }
        }
    }.lowercase(Locale.ROOT).trim().replace(spaces, " ")

    fun key(input: String): String = normalize(input).replace(" ", "")

    fun looseKey(input: String): String = key(input).replace('آ', 'ا').replace('أ', 'ا').replace('إ', 'ا')
}
