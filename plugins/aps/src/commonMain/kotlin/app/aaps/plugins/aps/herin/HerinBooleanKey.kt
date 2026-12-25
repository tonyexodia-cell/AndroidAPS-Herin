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
    InsulinSumSafety("herin_insulin_sum_safety", false);

    override val title: TextRef
        get() = TextRef.Literal(
            when (this) {
                HypoPrevention -> "Cible temp dynamique"
                BasalDynamic   -> "Basale dynamique"
                BolusBeeps     -> "Hérin : bips du pod pendant ses bolus"
                MaxIobDynamic  -> "IA max SMB dynamique (expérimental)"
                InsulinSumSafety -> "Sécurité somme d'insuline (expérimental)"
            }
        )
    override val summary: TextRef?
        get() = TextRef.Literal(
            when (this) {
                HypoPrevention -> "Remonte la cible temporaire avant l'heure où des hypos ont déjà eu lieu les jours précédents, pendant la durée choisie avec l'insuline"
                BasalDynamic   -> "Quand la flèche monte légèrement (↗), que la glycémie est au moins égale à la glycémie minimale et que la prédiction du SMB est au-dessus de la cible, le SMB travaille avec une basale multipliée par la durée de l'insuline (Humalog x3, Apidra x2...). Sinon x1. La basale du profil doit être la basale minimale nécessaire : ne la gonflez jamais pour les heures critiques, le facteur s'y ajoute"
                MaxIobDynamic  -> "Remplace l'IA max du SMB par : part d'un repas (estimation insuline repas) moins l'IA de Hérin prévue à l'heure C. Sans plancher : à 0, le SMB et les basales au-dessus du profil sont bloqués, la basale du profil et Hérin continuent. Sans effet en mode simple d'AAPS, où l'IA max normale s'applique. Voir la notice"
                InsulinSumSafety -> "Si la somme de l'insuline hors basale (bolus manuels, repas, SMB, Hérin) sur la période de l'âge du patient (enfant 4 h, adolescent 5 h, autres 6 h) atteint la part d'un repas complète, plus aucun SMB ni bolus Hérin jusqu'à ce que les plus anciens sortent de la période. Tout ou rien. La basale continue, et tes bolus manuels ne sont jamais bloqués. Fonctionne aussi en mode simple. Voir la notice"
                BolusBeeps     -> "Décoche pour des bolus Hérin silencieux. Omnipod 5 et Dash seulement (sans effet avec Eros). Seuls les bolus de Hérin sont silencieux, les autres gardent leurs bips. Ne rallume pas un bip déjà coupé dans les réglages de la pompe"
            }
        )
    override val preferenceType: PreferenceType
        get() = PreferenceType.SWITCH
}
