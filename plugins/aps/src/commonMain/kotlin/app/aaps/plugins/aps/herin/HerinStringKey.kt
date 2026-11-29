package app.aaps.plugins.aps.herin

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.BooleanPreferenceKey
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
    Ledger("herin_bolus_ledger", ""),
    HypoFrequency("herin_hypo_cycle_minutes", "10"),
    HypoMinValues("herin_hypo_min_values", "2"),
    MinBg("herin_min_bg", "120"),
    Horizon("herin_horizon_hours", "3"),
    HypoState("herin_hypo_state", "");

    override val title: TextRef
        get() = TextRef.Literal(
            when (this) {
                DMode     -> "Hérin : calcul de D"
                Frequency -> "Hérin : fréquence du calcul"
                Ledger    -> "Hérin : registre interne des bolus"
                HypoFrequency -> "Prévention des hypos : fréquence du déclenchement"
                HypoMinValues -> "Prévention des hypos : nombre minimal d'hypos"
                MinBg     -> "Hérin : glycémie minimale pour livrer"
                Horizon   -> "Hérin : heure de prévision (C)"
                HypoState -> "Hérin : état interne de la prévention des hypos"
            }
        )
    override val summary: TextRef?
        get() = when (this) {
            DMode     -> TextRef.Literal("Un seul choix possible")
            Frequency -> TextRef.Literal("Minutes entre deux calculs")
            Ledger    -> null
            HypoFrequency -> TextRef.Literal("Minutes entre deux recherches d'hypos")
            HypoMinValues -> TextRef.Literal("Valeurs sous 80 mg/dL à l'heure C pour déclencher")
            MinBg     -> TextRef.Literal("Sous cette glycémie actuelle (mg/dL), Hérin ne livre aucun bolus")
            Horizon   -> TextRef.Literal("Heures devant maintenant où Hérin regarde l'historique : pour D et pour la prévention des hypos")
            HypoState -> null
        }
    override val preferenceType: PreferenceType
        get() = if (this == Ledger || this == HypoState) PreferenceType.TEXT_FIELD else PreferenceType.LIST
    override val isPassword: Boolean = false
    override val isPin: Boolean = false

    // The record of Hérin's boluses belongs to this install and this pump: not exported.
    override val exportable: Boolean
        get() = this != Ledger && this != HypoState

    // The frequency of the hypo prevention is only shown while its switch is on.
    override val dependency: BooleanPreferenceKey?
        get() = if (this == HypoFrequency || this == HypoMinValues) HerinBooleanKey.HypoPrevention else null

    // Not named in the constructor: `entries` is already the list of this enum's values in Kotlin.
    override val entries: Map<String, TextRef>
        get() = when (this) {
            DMode     -> mapOf(
                HerinMode.ALL_DAYS.id to TextRef.Literal("Médiane sur l'ensemble des 30 derniers jours"),
                HerinMode.SAME_WEEKDAY.id to TextRef.Literal("Médiane du même jour de la semaine, sur 8 semaines")
            )

            Frequency, HypoFrequency -> HerinFrequency.OPTIONS.associate { it.toString() to TextRef.Literal("Toutes les $it minutes") }
            HypoMinValues -> HerinHypo.MIN_VALUES_OPTIONS.associate { it.toString() to TextRef.Literal(if (it == 1) "1 valeur" else "$it valeurs") }
            MinBg     -> HerinMinBg.OPTIONS.associate { it.toString() to TextRef.Literal("$it mg/dL") }
            Horizon   -> HerinHorizon.OPTIONS.associate { it.toString() to TextRef.Literal("Maintenant + $it h") }
            Ledger, HypoState -> emptyMap()
        }
}
