package app.aaps.plugins.aps.herin

import app.aaps.core.keys.PreferenceType
import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.TextRef

/** The on/off switch of the dynamic temp target (hypo prevention) (see [HerinHypo]). Off by default. */
enum class HerinBooleanKey(
    override val key: String,
    override val defaultValue: Boolean
) : BooleanPreferenceKey {

    HypoPrevention("herin_hypo_prevention", false),
    BasalDynamic("herin_basal_dynamic", false),
    BolusBeeps("herin_bolus_beeps", true),
    MaxIobDynamic("herin_max_iob_dynamic", false),
    InsulinSumSafety("herin_insulin_sum_safety", false),
    PreBolus("herin_pre_bolus", false);

    override val title: TextRef
        get() = TextRef.Literal(
            when (this) {
                HypoPrevention -> "Cible temp dynamique"
                BasalDynamic   -> "Basale dynamique"
                BolusBeeps     -> "Hérin : bips du pod pendant ses bolus"
                MaxIobDynamic  -> "IA max SMB dynamique (expérimental)"
                InsulinSumSafety -> "Sécurité somme d'insuline (expérimental)"
                PreBolus       -> "Pré-bolus avant les pics (expérimental)"
            }
        )
    override val summary: TextRef?
        get() = TextRef.Literal(
            when (this) {
                HypoPrevention -> "Remonte la cible temporaire avant l'heure où des hypos ont déjà eu lieu les jours précédents, pendant la durée choisie avec l'insuline"
                BasalDynamic   -> "Quand la flèche monte (↗, ↑, ↑↑, ↑↑↑), et que la glycémie est au moins égale à la glycémie minimale, le SMB travaille avec une basale multipliée par la durée de l'insuline (Humalog x3, Apidra x2...) entre 1 h avant et 3 h après un des pics de la journée, et par les 2/3 de cette durée ailleurs (Humalog x2). Sinon x1. La basale du profil doit être la basale minimale nécessaire : ne la gonflez jamais pour les heures critiques, le facteur s'y ajoute"
                MaxIobDynamic  -> "Remplace l'IA max du SMB par : part d'un repas (estimation insuline repas) moins l'IA de Hérin prévue à l'heure C. Sans plancher : à 0, le SMB et les basales au-dessus du profil sont bloqués, la basale du profil et Hérin continuent. Sans effet en mode simple d'AAPS, où l'IA max normale s'applique. Voir la notice"
                InsulinSumSafety -> "Si la somme de l'insuline hors basale (bolus manuels, repas, SMB, Hérin) sur la période de l'âge du patient (enfant 2 h, adolescent 3 h, autres 4 h) atteint la part d'un repas complète, plus aucun SMB ni bolus Hérin jusqu'à ce que les plus anciens sortent de la période. Tout ou rien. La basale continue, et tes bolus manuels ne sont jamais bloqués. Fonctionne aussi en mode simple. Voir la notice"
                PreBolus       -> "Avant chacun des pics de la journée (voir Basale dynamique et la notice), de « pic moins la durée de ton insuline » jusqu'au pic, Hérin monte sa propre IA jusqu'au quart de la part d'un repas. La dose est réduite si la prédiction de l'insuline seule à l'heure du pic est sous la cible : ce qui manque, divisé par l'ISF. Sans prédiction récente, la dose n'est pas réduite. Glycémie minimale pour livrer et sécurité somme d'insuline obligatoires. Bolus de Hérin, donc compté dans son IA"
                BolusBeeps     -> "Décoche pour des bolus Hérin silencieux. Omnipod 5 et Dash seulement (sans effet avec Eros). Seuls les bolus de Hérin sont silencieux, les autres gardent leurs bips. Ne rallume pas un bip déjà coupé dans les réglages de la pompe"
            }
        )
    override val preferenceType: PreferenceType
        get() = PreferenceType.SWITCH
}
