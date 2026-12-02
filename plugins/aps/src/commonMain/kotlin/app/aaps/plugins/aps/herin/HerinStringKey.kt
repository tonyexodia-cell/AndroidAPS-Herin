package app.aaps.plugins.aps.herin

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.StringPreferenceKey
import app.aaps.core.keys.interfaces.StringValidator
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
    HypoMaxTarget("herin_hypo_max_target", "180"),
    HypoThreshold("herin_hypo_threshold", "80"),
    MinBg("herin_min_bg", "120"),
    Horizon("herin_horizon_hours", "3"),
    DosePercent("herin_dose_percent", "100"),
    HypoState("herin_hypo_state", "");

    override val title: TextRef
        get() = TextRef.Literal(
            when (this) {
                DMode     -> "Hérin : calcul de D"
                Frequency -> "Hérin : fréquence du calcul"
                Ledger    -> "Hérin : registre interne des bolus"
                HypoFrequency -> "Prévention des hypos : fréquence du déclenchement"
                HypoMaxTarget -> "Prévention des hypos : cible maximale"
                HypoThreshold -> "Prévention des hypos : seuil d'hypoglycémie"
                MinBg     -> "Hérin : glycémie minimale pour livrer"
                Horizon   -> "Hérin : heure de prévision (C)"
                DosePercent -> "Hérin : pourcentage de dose (0 à 300 %)"
                HypoState -> "Hérin : état interne de la prévention des hypos"
            }
        )
    override val summary: TextRef?
        get() = when (this) {
            DMode     -> TextRef.Literal("Un seul mode, ou les deux avec la moyenne de leurs résultats")
            Frequency -> TextRef.Literal("Minutes entre deux calculs")
            Ledger    -> null
            HypoFrequency -> TextRef.Literal("Minutes entre deux recherches d'hypos")
            HypoMaxTarget -> TextRef.Literal("La cible temporaire de la prévention ne dépasse jamais cette valeur (mg/dL)")
            HypoThreshold -> TextRef.Literal("Une valeur passée sous ce seuil (mg/dL) compte comme une hypo")
            MinBg     -> TextRef.Literal("Sous cette glycémie actuelle (mg/dL), Hérin ne livre aucun bolus")
            Horizon   -> TextRef.Literal("Temps devant maintenant où Hérin regarde l'historique, choisi selon ton insuline : pour D et pour la prévention des hypos")
            DosePercent -> TextRef.Literal("Part de G livrée avant la tendance et l'IA de Hérin : 100 = dose normale, 0 = Hérin ne livre rien")
            HypoState -> null
        }
    override val preferenceType: PreferenceType
        get() = if (this == Ledger || this == HypoState || this == DosePercent) PreferenceType.TEXT_FIELD else PreferenceType.LIST
    override val isPassword: Boolean = false
    override val isPin: Boolean = false

    // The record of Hérin's boluses belongs to this install and this pump: not exported.
    override val exportable: Boolean
        get() = this != Ledger && this != HypoState

    // The frequency of the hypo prevention is only shown while its switch is on.
    override val dependency: BooleanPreferenceKey?
        get() = if (this == HypoFrequency || this == HypoMaxTarget || this == HypoThreshold) HerinBooleanKey.HypoPrevention else null

    override val validator: StringValidator
        get() = if (this == DosePercent) StringValidator { value ->
            val v = value.trim().replace(',', '.').toDoubleOrNull()
            if (v != null && v.isFinite() && v in HerinDosePercent.MIN..HerinDosePercent.MAX) StringValidator.ValidationResult.VALID
            else StringValidator.ValidationResult.invalid("Entre 0 et 300")
        } else StringValidator.NONE

    // Not named in the constructor: `entries` is already the list of this enum's values in Kotlin.
    override val entries: Map<String, TextRef>
        get() = when (this) {
            DMode     -> mapOf(
                HerinMode.ALL_DAYS.id to TextRef.Literal("Médiane sur l'ensemble des 30 derniers jours"),
                HerinMode.SAME_WEEKDAY.id to TextRef.Literal("Médiane du même jour de la semaine, sur 8 semaines"),
                HerinMode.BOTH.id to TextRef.Literal("Les deux : moyenne des deux médianes (30 jours et même jour, 8 semaines)")
            )

            Frequency -> HerinFrequency.DOSE_OPTIONS.associate { it.toString() to TextRef.Literal("Toutes les $it minutes") }
            HypoFrequency -> HerinFrequency.OPTIONS.associate { it.toString() to TextRef.Literal("Toutes les $it minutes") }
            HypoMaxTarget -> HerinHypo.MAX_TARGET_OPTIONS.associate { it.toString() to TextRef.Literal("$it mg/dL") }
            HypoThreshold -> HerinHypo.THRESHOLD_OPTIONS.associate { it.toString() to TextRef.Literal("$it mg/dL") }
            MinBg     -> HerinMinBg.OPTIONS.associate { it.toString() to TextRef.Literal("$it mg/dL") }
            Horizon   -> HerinHorizon.OPTIONS.keys.associateWith {
                TextRef.Literal(
                    when (it) {
                        "2"    -> "Apidra : maintenant + 2 h"
                        "2.75" -> "Lyumjev, Fiasp : maintenant + 2 h 45"
                        "3"    -> "NovoRapid, Humalog, Aspart : maintenant + 3 h"
                        else   -> "Umuline Rapide, Actrapid : maintenant + 4 h"
                    }
                )
            }
            Ledger, HypoState, DosePercent -> emptyMap()
        }
}
