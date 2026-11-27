package app.aaps.plugins.aps.herin

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.StringPreferenceKey
import app.aaps.core.keys.interfaces.TextRef

/**
 * Hérin settings. [DMode]: one list with one answer, the two ways of calculating D cannot both be on.
 * [Frequency]: minutes between two calculations. [Ledger] is not a setting and is never shown: it is where Hérin
 * writes down its own boluses (see [HerinLedger]).
 */
enum class HerinStringKey(
    override val key: String,
    override val defaultValue: String
) : StringPreferenceKey {

    DMode("herin_d_mode", "all_days"),
    Frequency("herin_cycle_minutes", "20"),
    Ledger("herin_bolus_ledger", "");

    override val title: TextRef
        get() = TextRef.Literal(
            when (this) {
                DMode     -> "Hérin : calcul de D"
                Frequency -> "Hérin : fréquence du calcul"
                Ledger    -> "Hérin : registre interne des bolus"
            }
        )
    override val summary: TextRef?
        get() = when (this) {
            DMode     -> TextRef.Literal("Un seul choix possible")
            Frequency -> TextRef.Literal("Minutes entre deux calculs")
            Ledger    -> null
        }
    override val preferenceType: PreferenceType
        get() = if (this == Ledger) PreferenceType.TEXT_FIELD else PreferenceType.LIST
    override val isPassword: Boolean = false
    override val isPin: Boolean = false

    // The record of Hérin's boluses belongs to this install and this pump: not exported.
    override val exportable: Boolean
        get() = this != Ledger

    // Not named in the constructor: `entries` is already the list of this enum's values in Kotlin.
    override val entries: Map<String, TextRef>
        get() = when (this) {
            DMode     -> mapOf(
                HerinMode.ALL_DAYS.id to TextRef.Literal("Médiane sur l'ensemble des 30 derniers jours"),
                HerinMode.SAME_WEEKDAY.id to TextRef.Literal("Médiane du même jour de la semaine, sur 8 semaines")
            )

            Frequency -> HerinFrequency.OPTIONS.associate { it.toString() to TextRef.Literal("Toutes les $it minutes") }
            Ledger    -> emptyMap()
        }
}
