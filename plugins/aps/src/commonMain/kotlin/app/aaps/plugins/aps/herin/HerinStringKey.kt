package app.aaps.plugins.aps.herin

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.StringPreferenceKey
import app.aaps.core.keys.interfaces.StringValidator
import app.aaps.core.keys.interfaces.TextRef

/**
 * Hérin settings. [DMode]: one list with one answer, the two ways of calculating D cannot both be on.
 * [Ledger] is not a setting and is never shown: it is where Hérin
 * writes down its own boluses (see [HerinLedger]).
 */
enum class HerinStringKey(
    override val key: String,
    override val defaultValue: String
) : StringPreferenceKey {

    DMode("herin_d_mode", "all_days"),
    Ledger("herin_bolus_ledger", ""),
    HypoThreshold("herin_hypo_threshold", "80"),
    HypoMaxTarget("herin_hypo_max_target", HerinHypo.DEFAULT_MAX_TARGET.toString()),
    MinBg("herin_min_bg", "120"),
    Horizon("herin_horizon_hours", "3"),
    DLevel("herin_d_slots", HerinDLevel.DEFAULT_TEXT),
    DLevelMode("herin_d_level_mode", "manual"),
    BasalMax("herin_basal_max", HerinBasalCeiling.DEFAULT),
    MealCount("herin_meal_count", HerinMeal.DEFAULT_MEALS),
    MealDayStart("herin_meal_day_start", HerinMeal.DEFAULT_DAY_START),
    MealLog("herin_meal_log", ""),
    HypoState("herin_hypo_state", ""),
    PreBolusState("herin_pre_bolus_state", "");

    override val title: TextRef
        get() = TextRef.Literal(
            when (this) {
                DMode     -> "Hérin : calcul de D"
                Ledger    -> "Hérin : registre interne des bolus"
                HypoThreshold -> "Cible temp dynamique : seuil d'hypoglycémie"
                HypoMaxTarget -> "Cible temp dynamique : plafond de la cible"
                MinBg     -> "Hérin : glycémie minimale pour livrer"
                Horizon   -> "Quel est votre insuline (C)"
                DLevel -> "Hérin : niveau de D, plages horaires (mode manuel)"
                DLevelMode -> "Hérin : niveau de D"
                BasalMax -> "Basale dynamique : débit de basal max pendant le facteur"
                MealCount -> "Estimation insuline repas : nombre de repas par jour"
                MealDayStart -> "Estimation insuline repas : heure de début de journée"
                MealLog -> "Hérin : registre interne des repas"
                HypoState -> "Hérin : état interne de la prévention des hypos"
                PreBolusState -> "Hérin : état interne du pré-bolus"
            }
        )
    override val summary: TextRef?
        get() = when (this) {
            DMode     -> TextRef.Literal("Un seul mode, ou les deux avec la moyenne de leurs résultats")
            Ledger    -> null
            HypoThreshold -> TextRef.Literal("Une valeur passée sous ce seuil (mg/dL) compte comme une hypo")
            HypoMaxTarget -> TextRef.Literal("La cible temporaire dynamique ne dépasse jamais cette valeur (mg/dL). Elle sert aussi de plafond à la cible prévue pour C dans la basale dynamique et le niveau de D automatique. Une cible déjà plus haute dans le profil n'est jamais baissée")
            MinBg     -> TextRef.Literal("Sous cette glycémie actuelle (mg/dL), Hérin ne livre aucun bolus")
            Horizon   -> TextRef.Literal("Temps devant maintenant où Hérin regarde l'historique, choisi selon ton insuline : pour D et pour la prévention des hypos")
            DLevel -> TextRef.Literal("Hauteur de D dans l'historique, par plage horaire : 50 = médiane, 100 = valeurs les plus hautes (plus d'insuline), 0 = les plus basses. La plage est celle de l'heure C, c'est-à-dire du pic d'action de l'insuline, pas de l'injection. Format : début-fin:valeur, séparés par des virgules (heures de 0 à 24). Exemple : 0-6:25, 6-12:40, 12-14:30, 14-24:25 = 25 % de minuit à 6 h, 40 % de 6 h à 12 h, 30 % de 12 h à 14 h, 25 % de 14 h à minuit. Heure sans plage ou texte invalide : 25 %. Sans effet sur la cible temp dynamique")
            DLevelMode -> TextRef.Literal("Manuel : les plages horaires du champ ci-dessous. Automatique : calculé sur la médiane de glycémie de l'heure C (0 % à la glycémie minimale pour livrer, 50 % à 180 mg/dL). Sans assez de données, le manuel est utilisé")
            BasalMax -> TextRef.Literal("Plafond de basale (U/h) uniquement pendant que la basale dynamique est appliquée. Le reste du temps, le plafond habituel d'AAPS s'applique. Jamais plus bas que le plafond d'AAPS, et jamais plus haut que la limite de la catégorie d'âge d'AAPS (enfant 2, adolescent 5, adulte 10, adulte résistant 12, grossesse 25 U/h). Fonctionne aussi en mode simple. Désactivé : le plafond d'AAPS reste le même")
            MealCount -> TextRef.Literal("Expérimental. L'insuline des repas de la journée (dose totale moyenne moins la basale du profil) est partagée en autant de repas")
            MealDayStart -> TextRef.Literal("Expérimental. À cette heure, le compteur de repas repart à zéro et l'insuline déjà injectée est comptée depuis cette heure")
            MealLog, HypoState, PreBolusState -> null
        }
    override val preferenceType: PreferenceType
        get() = if (this == Ledger || this == HypoState || this == MealLog || this == PreBolusState || this == DLevel) PreferenceType.TEXT_FIELD else PreferenceType.LIST
    override val isPassword: Boolean = false
    override val isPin: Boolean = false

    // The record of Hérin's boluses belongs to this install and this pump: not exported.
    override val exportable: Boolean
        get() = this != Ledger && this != HypoState && this != MealLog && this != PreBolusState

    // The frequency of the hypo prevention is only shown while its switch is on.
    override val dependency: BooleanPreferenceKey?
        get() = when (this) {
            HypoThreshold, HypoMaxTarget -> HerinBooleanKey.HypoPrevention
            BasalMax      -> HerinBooleanKey.BasalDynamic
            else          -> null
        }

    override val validator: StringValidator
        get() = if (this == DLevel) StringValidator { value ->
            if (HerinDLevel.parse(value) != null) StringValidator.ValidationResult.VALID
            else StringValidator.ValidationResult.invalid("Format : 0-6:25, 6-12:40 (heures 0 à 24, valeurs 0 à 100, sans chevauchement)")
        } else StringValidator.NONE

    // Not named in the constructor: `entries` is already the list of this enum's values in Kotlin.
    override val entries: Map<String, TextRef>
        get() = when (this) {
            DMode     -> mapOf(
                HerinMode.ALL_DAYS.id to TextRef.Literal("Médiane sur l'ensemble des 30 derniers jours"),
                HerinMode.SAME_WEEKDAY.id to TextRef.Literal("Médiane du même jour de la semaine, sur 8 semaines"),
                HerinMode.BOTH.id to TextRef.Literal("Les deux : moyenne des deux médianes (30 jours et même jour, 8 semaines)")
            )

            HypoThreshold -> HerinHypo.THRESHOLD_OPTIONS.associate { it.toString() to TextRef.Literal("$it mg/dL") }
            HypoMaxTarget -> HerinHypo.MAX_TARGET_OPTIONS.associate { it.toString() to TextRef.Literal("$it mg/dL") }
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
            DLevelMode -> mapOf(
                "manual" to TextRef.Literal("Manuel : plages horaires"),
                "auto" to TextRef.Literal("Automatique : médiane de l'heure (AGP)")
            )
            BasalMax -> HerinBasalCeiling.OPTION_IDS.associateWith { id ->
                TextRef.Literal(if (id == "0") "Désactivé (plafond d'AAPS)" else "$id U/h")
            }
            MealCount -> HerinMeal.MEALS_OPTIONS.associate { it.toString() to TextRef.Literal("$it repas par jour") }
            MealDayStart -> HerinMeal.DAY_START_OPTIONS.associate { it.toString() to TextRef.Literal("$it h") }
            Ledger, HypoState, MealLog, DLevel, PreBolusState -> emptyMap()
        }
}
