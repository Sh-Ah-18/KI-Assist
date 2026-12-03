package de.jarvis.offline.speech

/** Keep formatting in the chat and pass prose only to the voice engine. */
internal fun spokenText(markdown: String): String = markdown
    .replace(Regex("(?ms)^ {0,3}(`{3,}|~{3,})[^\\n]*\\n.*?(^ {0,3}\\1[ \\t]*$|\\z)"), "")
    .replace(Regex("!?(\\[([^]\\n]*)]\\([^\\n)]*\\))"), "$2")
    .replace(Regex("https?://\\S+"), "")
    .replace(Regex("(?m)^\\s*(?:[-*_]\\s*){3,}$"), "")
    .replace(Regex("(?m)^ {0,3}(?:#{1,6}[ \\t]+|>+[ \\t]*|[-+*][ \\t]+)"), "")
    .replace(Regex("[`*_~#]+"), "")
    .replace(Regex("[ \\t]+[-–—][ \\t]+"), ", ")
    .lineSequence()
    .map(String::trim)
    .filter(String::isNotEmpty)
    .joinToString("\n") { if (it.last() in ".!?:;,") it else "$it." }
