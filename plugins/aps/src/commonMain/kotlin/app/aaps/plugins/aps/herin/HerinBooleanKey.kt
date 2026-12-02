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
    BolusBeeps("herin_bolus_beeps", true);

    override val title: TextRef
        get() = TextRef.Literal(
            when (this) {
                HypoPrevention -> "Cible temp dynamique"
                BolusBeeps     -> "Hérin : bips du pod pendant ses bolus"
            }
        )
    override val summary: TextRef?
        get() = TextRef.Literal(
            when (this) {
                HypoPrevention -> "Remonte la cible temporaire avant l'heure où des hypos ont déjà eu lieu les jours précédents, pendant la durée choisie avec l'insuline"
                BolusBeeps     -> "Décoche pour des bolus Hérin silencieux. Omnipod 5 et Dash seulement (sans effet avec Eros). Seuls les bolus de Hérin sont silencieux, les autres gardent leurs bips. Ne rallume pas un bip déjà coupé dans les réglages de la pompe"
            }
        )
    override val preferenceType: PreferenceType
        get() = PreferenceType.SWITCH
}
