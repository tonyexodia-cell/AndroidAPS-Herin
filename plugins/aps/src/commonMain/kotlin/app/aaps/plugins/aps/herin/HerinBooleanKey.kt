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
    BolusBeeps("herin_bolus_beeps", true);

    override val title: TextRef
        get() = TextRef.Literal(
            when (this) {
                HypoPrevention -> "Cible temp dynamique"
                BasalDynamic   -> "Basale dynamique"
                BolusBeeps     -> "Hérin : bips du pod pendant ses bolus"
            }
        )
    override val summary: TextRef?
        get() = TextRef.Literal(
            when (this) {
                HypoPrevention -> "Remonte la cible temporaire avant l'heure où des hypos ont déjà eu lieu les jours précédents, pendant la durée choisie avec l'insuline"
                BasalDynamic   -> "Quand la flèche monte légèrement (↗), que la glycémie est au moins égale à la glycémie minimale et que la prédiction du SMB est au-dessus de la cible, le SMB travaille avec une basale multipliée par la durée de l'insuline (Humalog x3, Apidra x2...). Sinon x1. La basale du profil doit être la basale minimale nécessaire : ne la gonflez jamais pour les heures critiques, le facteur s'y ajoute"
                BolusBeeps     -> "Décoche pour des bolus Hérin silencieux. Omnipod 5 et Dash seulement (sans effet avec Eros). Seuls les bolus de Hérin sont silencieux, les autres gardent leurs bips. Ne rallume pas un bip déjà coupé dans les réglages de la pompe"
            }
        )
    override val preferenceType: PreferenceType
        get() = PreferenceType.SWITCH
}
