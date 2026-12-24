package com.leopilot.app.ui

/** Tema do app: claro, escuro ou automático (escuro das 18h às 6h). */
enum class ThemeMode(val label: String) {
    AUTO("Automático"), DARK("Escuro"), LIGHT("Claro");

    fun isDark(hour: Int) = when (this) { DARK -> true; LIGHT -> false; AUTO -> hour >= 18 || hour < 6 }
    fun next() = entries[(ordinal + 1) % entries.size]
    companion object { fun of(name: String?) = entries.firstOrNull { it.name == name } ?: AUTO }
}
