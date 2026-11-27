package app.aaps.plugins.aps.herin

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.StringPreferenceKey
import app.aaps.core.keys.interfaces.TextRef

/**
 * Hérin settings. One list with one answer: the two ways of calculating D cannot both be on.
 */
enum class HerinStringKey(
    override val key: String,
    override val defaultValue: String
) : StringPreferenceKey {

    DMode("herin_d_mode", "all_days"),
    Frequency("herin_cycle_minutes", "20");

    override val title: TextRef = TextRef.Literal(if (key == "herin_cycle_minutes") "Hérin : fréquence du calcul" else "Hérin : calcul de D")
    override val summary: TextRef? = TextRef.Literal(if (key == "herin_cycle_minutes") "Minutes entre deux calculs" else "Un seul choix possible")
    override val preferenceType: PreferenceType = PreferenceType.LIST
    override val isPassword: Boolean = false
    override val isPin: Boolean = false

    // Not named in the constructor: `entries` is already the list of this enum's values in Kotlin.
    override val entries: Map<String, TextRef> = if (key == "herin_cycle_minutes")
        HerinFrequency.OPTIONS.associate { it.toString() to TextRef.Literal("Toutes les $it minutes") }
    else mapOf(
        HerinMode.ALL_DAYS.id to TextRef.Literal("Médiane sur l'ensemble des 30 derniers jours"),
        HerinMode.SAME_WEEKDAY.id to TextRef.Literal("Médiane du même jour de la semaine, sur 8 semaines")
    )
}
