# Hérin — notice complète

Version 4.0.1-beta, branche `herin-ia-separee`. « Algorithme Hérin » est un algorithme APS ajouté à AAPS 4.0.x. Testé avec Omnipod 5, et avec Dash via PHC.

---

## 0. Activer Hérin

Hérin apparaît dans le menu **APS** comme une **troisième proposition**, à côté d'OpenAPS AMA et d'OpenAPS SMB. Un seul des trois peut être actif :

| Choix | Ce qui tourne |
|---|---|
| OpenAPS AMA | AMA seul, sans Hérin |
| OpenAPS SMB | SMB seul, sans Hérin |
| **Algorithme Hérin** | SMB + Hérin |

AMA et Hérin ne peuvent jamais être actifs ensemble. Sous « Algorithme Hérin », « Ouvrir le plugin » affiche les réglages Hérin (§ 4) et, en dessous, les réglages du SMB.

---

## 1. À quoi sert Hérin

L'algorithme de base d'AAPS (openAPS SMB) n'est pas modifié. Hérin ajoute à côté **un bolus de correction** calculé à partir de l'historique de ta glycémie : « à la même heure, les jours précédents, où était ma glycémie ? ». Si cette valeur passée est au-dessus de ta cible, Hérin livre l'insuline qui manque. Hérin peut aussi **relever la cible** quand des hypos ont déjà eu lieu à cette heure-là (« cible temp dynamique »).

Hérin a **sa propre IA** (insuline active), séparée de celle de l'algorithme de base. Il ne s'empile donc pas sur sa propre insuline.

---

## 2. Le calcul de la dose

### 2.1 Les lettres

| Lettre | Signification |
|---|---|
| **C** | Maintenant + durée choisie avec « Quel est votre insuline (C) » |
| **D** | Glycémie « habituelle » à l'heure C, tirée de l'historique |
| **E** | max(0, D − cible) |
| **G** | E ÷ ISF |
| **IA-H** | IA de Hérin : ses propres bolus encore actifs |
| **H** | Bolus final livré |

### 2.2 Calcul de D

Pour chaque période passée, Hérin garde la **valeur de glycémie la plus proche de l'heure C** (même heure locale, à ± 10 min). Une période sans valeur est ignorée. D est un **centile** de ces valeurs, choisi par le réglage « niveau de D par heure » (§ 2.2 bis). À 50 % c'est la **médiane** : la valeur du milieu si leur nombre est impair, la moyenne des deux du milieu s'il est pair. À 0 % c'est la valeur la plus basse, à 100 % la plus haute, et entre les deux Hérin interpole entre les valeurs voisines.

### 2.2 bis Niveau de D par heure

Le niveau de D se règle **par plages horaires**, comme la basale du profil, dans un seul champ texte :

```
0-6:25, 6-12:40, 12-14:30, 14-24:25
```

Chaque plage s'écrit `début-fin:valeur` : heures de 0 à 24, valeur de 0 à 100 %. Cet exemple donne 25 % de minuit à 6 h, 40 % de 6 h à 12 h, 30 % de 12 h à 14 h et 25 % de 14 h à minuit.

**Important : la plage s'applique au pic d'action de l'insuline, pas à l'injection.** C'est l'heure **C** (maintenant + durée de ton insuline) qui choisit la plage, donc l'heure de la glycémie que Hérin regarde dans l'historique. Avec « 12-14 : 30 % » et une insuline à +3 h (NovoRapid, Humalog), le niveau 30 % est utilisé quand Hérin calcule entre **9 h et 11 h** : l'insuline livrée alors agit vers 12 h–14 h. Avec Apidra (+2 h), c'est entre 10 h et 12 h.

- Une heure sans plage prend **25 %**. Un champ vide, ou un texte invalide (plage illisible, valeur hors 0–100, plages qui se chevauchent), met tout à 25 %. Par défaut le champ contient `0-24:25`.
- 25 % est le premier quartile : D est plus bas que la médiane, donc Hérin est plus prudent qu'avec 50 %.
- Sans effet sur la cible temp dynamique.
- Ce réglage remplace l'ancien « niveau de D (0 à 100 %) » : l'ancienne valeur enregistrée est ignorée.

#### Mode automatique

Le réglage « **Hérin : niveau de D** » propose deux modes, un seul actif à la fois : **Manuel** (les plages ci-dessus) ou **Automatique**.

En automatique, Hérin prend, pour l'heure de C, la **médiane de toutes les valeurs de glycémie de cette heure** (la courbe médiane du graphique AGP des Statistiques). La période suit « Hérin : calcul de D » : 30 jours, même jour de la semaine sur 8 semaines, ou la moyenne des deux médianes. Le niveau est une droite entre deux bornes qui s'adaptent à ta situation :

- à la **cible** ou moins : **0 %** ;
- à **cible + 3 × ISF** ou plus : **50 %** (plafond de l'automatique) ;
- entre les deux, il monte en ligne droite : `niveau = 50 × (médiane − cible) ÷ (3 × ISF)`.

Exemple : cible 100, ISF 40 → 0 % à 100 mg/dL, 50 % à 100 + 3 × 40 = 220 mg/dL ; médiane 160 → 25 %.

**Quelle cible ?** Celle en vigueur à l'heure C : une cible temporaire encore active à C donne sa valeur ; sinon, avec la « cible temp dynamique » activée, la cible que Hérin prévoit pour C (cible du profil + Y) ; sinon la cible du profil. **Quel ISF ?** Celui qu'utilise Hérin pour la dose : ISF dynamique si activé dans AAPS, sinon ISF du profil.

Comme pour le mode manuel, **c'est l'heure de C (le pic d'action de l'insuline) qui est utilisée, pas celle de l'injection**.

- 0 % ne coupe pas Hérin : D prend la valeur la plus basse de l'historique. La glycémie actuelle sous la glycémie minimale reste la protection qui coupe la livraison (elle ne sert plus de borne au niveau).
- Si l'heure de C a des valeurs sur **moins de 3 jours (ou 3 semaines)**, ou si l'ISF n'est pas utilisable, le niveau automatique n'est pas calculé : le niveau du **mode manuel** est utilisé. Le champ des plages reste donc toujours utile.
- Les seuils rouge, vert et rose du graphique ne sont pas utilisés.

Trois modes, au choix dans « Hérin : calcul de D » :

| Mode | Périodes | Minimum de valeurs |
|---|---|---|
| Tous les jours | les 30 derniers jours | 1 |
| Même jour de la semaine | le même jour sur les 8 dernières semaines | 3 |
| Les deux | D = moyenne des deux médianes | chaque mode apart |

En mode « Les deux », un mode qui n'a pas assez de valeurs est laissé de côté. Si les deux sont vides, D = 0 et rien n'est livré.

### 2.3 Formule

```
E = max(0, D − cible)                 (cible = cible temporaire si elle est active, sinon cible du profil)
G = E ÷ ISF
H = max(0, G − IA-H)
H est ensuite arrondi au pas de la pompe
```

- **ISF** : Hérin lit l'ISF par la fonction d'AAPS `getIsfMgdl`. Si le SI dynamique est activé dans l'algorithme, c'est l'ISF dynamique du moment. Sinon, c'est l'ISF du profil. Aucun réglage Hérin n'est nécessaire.
- **Tendance** : aucun coefficient. Seules deux ou trois flèches vers le bas donnent H = 0. Une tendance absente (NONE) ne livre rien.
- **Arrondi** : au pas le plus proche de la pompe (0,04 → 0,05 ; 0,02 → 0).
- **Pas de limite de bolus ajoutée.** Hérin ignore le maximum d'IA et le maximum de SMB de l'algorithme de base. Ses seules protections sont celles de la section 2.4.

### 2.4 Protections

Dans chacun de ces cas, Hérin ne livre rien :

1. Glycémie ou tendance absente, ou âgée de **10 minutes ou plus**. Le cycle n'est alors pas consommé : Hérin réessaie au tour suivant.
2. Glycémie actuelle **inférieure à la glycémie minimale** du réglage (défaut 120).
3. ISF invalide.
4. Deux ou trois flèches vers le bas.
5. IA-H supérieure ou égale à G : l'insuline de Hérin couvre déjà le besoin.
6. D = 0 (historique insuffisant).

### 2.5 Cycle et livraison

- Un calcul toutes les **9 minutes**, fixe, sans réglage.
- **Boucle fermée** : le bolus est livré automatiquement.
- **Boucle ouverte** : une notification « Valider » apparaît, valable 10 minutes.
- Autres modes (boucle suspendue, par exemple) : Hérin ne fait rien.
- **Pompe occupée** : nouvel essai toutes les minutes, 3 fois au maximum. La dose est recalculée à chaque essai.
- Les bolus de Hérin sont notés dans un **registre interne** de Hérin. Ce registre sert à calculer IA-H et à exclure ces bolus de l'IA de l'algorithme de base.
- Chaque calcul est écrit dans le **journal**. Exemple : `D= E= ISF= dose=…% G= IA-H= coef= H= tendance=`.

---

## 3. La cible temp dynamique (prévention des hypos)

Module séparé, **désactivé par défaut**, avec son propre interrupteur.

### 3.1 Principe

Toutes les **6 minutes** (fixe), Hérin regarde l'heure C = maintenant + durée choisie avec « Quel est votre insuline (C) ». Il y cherche dans l'historique les **hypos** : les valeurs passées sous le seuil. Si des hypos ont déjà eu lieu à cette heure-là, il relève la cible temporaire pour que l'insuline ne soit pas trop poussée avant cette heure.

### 3.2 Calcul

- Pour chaque période (jour sur 30 jours, ou semaine sur 8), on prend la valeur la plus proche de C. Si elle est **inférieure au seuil**, c'est une hypo.
- Chaque hypo a un **poids selon son ancienneté** :
  - 30 jours : hier = 30/30, avant-hier = 29/30, … il y a 30 jours = 1/30.
  - 8 semaines : la semaine dernière = 8/8, … il y a 8 semaines = 1/8.
- **Y = somme de poids × (seuil − valeur de l'hypo).** Les hypos récentes ou profondes comptent plus, et elles s'additionnent.
- **X = min(plafond, cible du profil + Y).** Le plafond est un réglage (160 mg/dL par défaut).
- Si X est inférieur ou égal à la cible du profil, Hérin ne fait rien. Il ne baisse jamais une cible.
- En mode « Les deux », Y est la moyenne des Y des modes qui ont trouvé des hypos.

### 3.3 La cible temporaire

- Elle est posée à la valeur X, pour **la même durée que la période choisie avec « Quel est votre insuline (C) »**.
- Raison « Personnalisée » (couleur neutre), note « Hérin : prévention des hypos ».
- **Priorité à toi** : une cible manuelle ou d'une autre origine garde la priorité. Hérin reprend la main à sa fin, pour le temps restant.
- Hérin reconnaît sa propre cible grâce à un horodatage mémorisé.
- Plafond réglable : **110 à 160 mg/dL, 160 par défaut**. Une valeur très proche de la cible déjà en cours ne la remplace pas.

---

## 3 bis. La basale dynamique

Module séparé, **désactivé par défaut**, avec son propre interrupteur « **Basale dynamique** ». Il donne plus d'amplitude au SMB quand la glycémie monte, aux heures où elle monte d'habitude (les pics de la journée).

### Principe

Le SMB travaille à partir d'une **basale de référence** : celle du profil. Quand les conditions ci-dessous sont réunies, Hérin lui donne cette basale **multipliée** par un facteur. Le SMB calcule alors avec cette basale plus grande : ses boluses SMB peuvent être plus grands, et, quand il juge que tout est dans la cible, il pose une basale temporaire égale à cette basale multipliée. **Ce n'est pas seulement un plafond plus haut : de l'insuline est réellement livrée en plus.**

### Le facteur

Le facteur est la **durée de l'insuline choisie avec « Quel est votre insuline (C) »**, en heures :

| Insuline | Facteur |
|---|---|
| Apidra | ×2 |
| Lyumjev, Fiasp | ×2,75 |
| NovoRapid, Humalog, Aspart | ×3 |
| Umuline Rapide, Actrapid | ×4 |

### Conditions (toutes à la fois, sinon ×1)

Les conditions 1, 2 et 4 sont obligatoires. La condition 3 (l'heure) ne décide pas de ×1 ou non, elle choisit **le facteur plein ou le facteur réduit**.

1. La flèche de tendance est **une flèche qui monte : ↗, ↑, ↑↑ ou ↑↑↑**, et la glycémie a **moins de 10 minutes**. La flèche est celle **calculée et affichée par AAPS** (à partir de la pente des dernières glycémies), pas celle envoyée par le capteur ou l'application source : certaines sources, comme xDrip en « Web Follow », envoient toujours « à plat ». La flèche du capteur ne sert que si AAPS ne peut pas en calculer une. La flèche à plat et les flèches descendantes donnent ×1. Une montée très rapide ne dispense pas de la condition 3 : hors de la fenêtre autour des pics, le facteur reste à ×1.
2. La glycémie actuelle est **au moins égale à la glycémie minimale pour livrer**.
3. **Où est l'heure actuelle** : **entre 1 h avant et 3 h après un des x pics** de la journée habituelle, le **facteur plein** s'applique (durée de l'insuline). **Partout ailleurs**, le **facteur réduit** s'applique : **2/3 de la durée de l'insuline** (Humalog ×2, Lyumjev/Fiasp ×1,83, Apidra ×1,33, Actrapid ×2,67, jamais moins de ×1). Les x pics sont ceux de la journée habituelle, x étant le nombre de repas par jour du réglage « Repas par jour ». Comment les pics sont trouvés :
   - **La journée** va de l'heure de début de journée (réglage de l'estimation repas) jusqu'au début de la journée suivante, par tranches de 15 minutes.
   - **Pour chaque tranche**, Hérin prend la **médiane** de la glycémie sur les jours passés, avec les mêmes jours que pour D : les 30 derniers jours, le même jour de la semaine sur 8 semaines, ou les deux (moyenne des deux), selon le réglage « calcul de D ». Il faut au moins 3 valeurs dans la tranche.
   - **Lissage** : chaque point de la courbe est remplacé par la moyenne sur 1 h autour de lui (le point et 2 points de chaque côté), pour qu'un petit saut isolé ne soit pas pris pour un pic.
   - **Les x pics** : les x sommets les plus hauts de la courbe lissée, **séparés d'au moins 2 h 30** (deux pics plus proches ne sont pas comptés deux fois). S'il y a moins de x sommets, les tranches les plus hautes les complètent, même si elles sont à peine au-dessus du reste.
   - **Le calcul est fait une fois par jour** (et refait si un réglage change). Les heures des pics sont écrites dans les logs (« pics=… »).
   - **Sans assez d'historique** pour trouver les pics, il n'y a pas de fenêtre : seul le facteur réduit s'applique, jamais le facteur plein. La condition ne regarde plus D ni la cible.
   - Le journal indique « hors pic : 2/3 » quand le facteur réduit s'applique.
4. L'**IA totale ne dépasse pas l'IA max** (celle d'AAPS ou l'IA max dynamique), et la **sécurité somme d'insuline n'est pas atteinte**. Sinon le facteur n'est pas appliqué (×1) et le budget de l'heure n'est pas entamé. Sans cela, quand l'IA dépasse l'IA max, l'algorithme pose « la basale courante » en temp : ce serait la basale multipliée.

La prédiction du SMB n'est **pas** utilisée : le but est de lui donner de l'amplitude pour corriger **avant** que l'hyperglycémie soit prévue, pas après.

Dès qu'une condition n'est plus vraie, le facteur redevient ×1 au calcul suivant (toutes les 5 minutes).

### Les sécurités en un coup d'œil

Le facteur de la basale dynamique (plein ou réduit) n'est appliqué (×1 sinon) que si **toutes** ces conditions sont vraies, et **le budget de l'heure n'est entamé que quand le facteur s'applique réellement** :

- une flèche qui monte (↗, ↑, ↑↑, ↑↑↑), et une glycémie de moins de 10 minutes, au moins égale à la glycémie minimale pour livrer ;
- l'heure actuelle ne décide que **du facteur** : plein entre 1 h avant et 3 h après un des x pics de la journée habituelle, réduit (2/3) partout ailleurs ;
- l'**IA totale ne dépasse pas l'IA max**. C'est l'**IA max SMB dynamique** si son interrupteur est activé et que le mode simple d'AAPS est **désactivé**, sinon l'IA max normale d'AAPS ;
- la **sécurité somme d'insuline** n'est pas atteinte (période de 2, 3 ou 4 h selon l'âge du patient). Elle ne joue que si son interrupteur est activé ;
- le **budget de l'heure** n'est pas épuisé (voir plus bas) ;
- le débit maximum d'AAPS et les multiplicateurs de basale d'AAPS s'appliquent toujours.

### Sécurité de durée

Un **budget sur les 60 dernières minutes** : le facteur ne peut s'appliquer que pendant **1/facteur du temps**, c'est-à-dire 1 divisé par la durée de l'insuline en heures, **quelle que soit la façon dont la flèche oscille**.

| Insuline | Durée | Part du temps | Budget par heure |
|---|---|---|---|
| Apidra | 2 h | 1/2 | 30 min |
| Lyumjev, Fiasp | 2,75 h | 1/2,75 | 20 min (4 calculs) |
| NovoRapid, Humalog, Aspart | 3 h | 1/3 | 20 min |
| Umuline Rapide, Actrapid | 4 h | 1/4 | 15 min |

- Chaque calcul du SMB (toutes les 5 minutes) qui reçoit le facteur consomme 5 minutes du budget.
- **Le budget est le même pour le facteur plein et le facteur réduit** et vient toujours du facteur plein : un mélange de ×3 (dans la fenêtre) et de ×2 (hors fenêtre) ne dépasse jamais 20 minutes par heure avec Humalog.
- Quand le budget de l'heure est épuisé, le facteur est refusé (×1) jusqu'à ce que des minutes sortent de la fenêtre.
- Avec Humalog : 20 minutes d'affilée au maximum, puis le facteur ne revient pas avant que la première minute utilisée ait plus d'une heure. Une flèche qui oscille ne permet pas de dépasser les 20 minutes par heure.
- Le compteur est gardé en mémoire : il repart à zéro si AAPS redémarre.

### Le plafond de basale pendant le facteur

Réglage : **« Basale dynamique : débit de basal max pendant le facteur »** (visible seulement quand la basale dynamique est activée). Choix : Désactivé, 6 à 16 U/h de 1 en 1, puis 18, 20 ou 25 U/h. (Les anciennes valeurs de 3 à 5 U/h ont été retirées : elles ne dépassaient pas le plafond d'AAPS et revenaient à désactiver le réglage. Si tu en avais une, le réglage est maintenant sur Désactivé.)

**Limite de la catégorie d'âge d'AAPS.** Le plafond réel ne dépasse jamais la limite dure d'AAPS pour ta catégorie (réglage « Âge du patient ») : **enfant 2, adolescent 5, adulte 10, adulte résistant 12, grossesse 25 U/h**. Un réglage de 16 U/h pour un adulte donne donc 10 U/h. Le journal le dit : « plafond de basale … ramené à … (limite de la catégorie d'âge d'AAPS) ». Ne change pas ta catégorie d'âge pour monter ce plafond : elle change aussi d'autres limites de sécurité.

- **Désactivé** (par défaut) : rien ne change. Le plafond est celui d'AAPS.
- Avec une valeur : **pendant que le facteur est appliqué**, le plafond de basale du SMB devient cette valeur, si elle est plus haute que celui d'AAPS. Il ne baisse jamais le plafond d'AAPS. Dès que le facteur s'arrête, le plafond d'AAPS revient au calcul suivant (5 minutes).
- Ce réglage est celui de Hérin : il fonctionne **en mode simple comme hors mode simple**. En mode simple, AAPS calcule lui-même son « Débit de basal max » (3 × la basale maximale du profil) et ne le laisse pas modifier : sans ce réglage, le facteur n'aurait presque aucun effet si le SMB demande plus que ce plafond.
- Les multiplicateurs de basale d'AAPS (basale courante, basale quotidienne) et la limite dure d'AAPS continuent de s'appliquer, avec la basale multipliée.
- Le plafond haut n'est actif que dans le budget de l'heure (Humalog : 20 minutes par heure au maximum).

### Les plafonds suivent

Les plafonds de basale du SMB (multiplicateur de la basale courante, multiplicateur de la basale maximale journalière, basale maximale relevée à la basale maximale du jour) sont calculés avec la basale multipliée, comme si tu avais augmenté la basale du profil à la main. Restent inchangés : le **maximum d'IA** d'AAPS, la **limite dure de basale** d'AAPS et les protections du SMB (pas de SMB si sa prédiction est sous la cible, temp à 0 si une glycémie basse est prévue, etc.). Pendant le facteur, le frein du SMB quand sa prédiction passe sous la cible est affaibli : il retire une quantité d'insuline fixe à une basale plus grande.

### Important : la basale du profil

**La basale du profil doit être la basale minimale nécessaire.** Ne la gonfle jamais pour couvrir des heures critiques : le facteur s'ajoute à ce que tu as réglé, et une basale déjà augmentée serait comptée deux fois.

Quand le facteur s'applique, la raison du calcul du SMB (écran OpenAPS) commence par « [Hérin : basale x3] ». Une ligne de debug est aussi écrite dans les logs.

### Limites

- Hérin continue d'ajouter son propre bolus de correction, et l'algorithme ne voit pas l'insuline de Hérin : pendant une montée, l'effet cumulé des deux peut être important.

---

## 3 ter. Estimation de l'insuline repas (expérimental)

Une aide pour estimer l'insuline d'un repas. **Expérimentale** : elle ne remplace pas ton jugement ni le calculateur de bolus. Visible seulement quand l'algorithme Hérin est sélectionné.

### Où
Menu **Traitements** de l'écran principal (le bouton en bas à gauche) : la ligne **« Estimation insuline repas »**, avec une icône de couvert. Elle n'apparaît que si Hérin est l'algorithme actif. Elle ouvre une petite fenêtre :
1. **« Estimation de l'insuline repas »** calcule la dose et la met dans un champ.
2. Le champ est modifiable (boutons − et +, ou en tapant).
3. La case **« Ajouter les glucides »** est cochée par défaut : après un bolus réussi, les glucides sont enregistrés dans AAPS à l'heure de l'injection, = dose × ton rapport G/I du profil (champ en grammes modifiable). Ils comptent dans les COB et sont donc vus par l'algorithme. Décoche la case si l'insuline n'est pas pour un repas (la limite de glucides d'AAPS s'applique).
4. **« Injecter »** (avec confirmation) envoie un bolus normal, noté « Repas Hérin ». Les limites de bolus d'AAPS s'appliquent. Après l'envoi, il faut refaire une estimation pour injecter à nouveau.
Deux boutons changent le numéro du repas sans injecter : **« Repas suivant »** (par exemple si le bolus a été fait avec le calculateur de glucides) et **« Repas précédent »** (retire le dernier repas du jour, par erreur ou si tout n'a pas été injecté d'un coup). L'estimation se recalcule après chaque clic. Une ligne « Dose sans retirer l'IA » donne, pour comparaison, la dose du même calcul sans soustraire l'IA ; le champ de dose, lui, garde le calcul complet.
La fenêtre affiche aussi, bien visible, l'**IA totale actuelle** (rappelée dans la confirmation avant l'injection), pour garder un œil sur ce qui est déjà actif. La fenêtre affiche la glycémie et sa flèche, et prévient si la glycémie est sous le minimum pour livrer, ancienne, ou en baisse.

### Le calcul
- **DTQ** = 50 % de la moyenne des 7 derniers jours complets (0 h à 24 h) + 50 % de la veille (jour complet). S'il y a moins de 7 jours, ceux qui existent sont moyennés. Un jour dont la dose est inférieure à la moitié de la plus grande dose de la semaine est considéré incomplet et ignoré (moyenne et « veille »). Sans aucune donnée : pas d'estimation.
- **A2** = DTQ − la somme de la basale du profil sur 24 h (jamais négatif). C'est l'insuline des repas d'une journée.
- **C2** = A2 / nombre de repas par jour (réglage).
- **D (déjà injecté)** = tout ce qui a été délivré depuis le début de journée (bolus, SMB, Hérin, et basale réellement délivrée, temp basales comprises) − la basale du profil des heures **écoulées** (ex. 8 h × 0,70 = 5,6 U à 14 h). Peut être négatif.
- **IA** = insuline active totale (bolus + basale). Une IA négative n'est pas coupée : elle augmente la dose, et l'excès est retiré la fois suivante par D.
- **n** = numéro du repas = 1 + le nombre d'injections faites avec ce bouton depuis le début de journée (Hérin les note dans son propre registre).
- **Type d'insuline** (la durée choisie dans les réglages de Hérin) : Umuline / Actrapid, **3/4 de la part** (part moins 1/4) ; NovoRapid / Humalog / Aspart / Lyumjev / Fiasp, **2/4 de la part** (part moins 2/4) ; Apidra, **1/4 de la part** (part moins 3/4). Le quart manquant est donné d'avance par le **pré-bolus avant les pics** (§ 3 sexies), qui compte dans D. Ce qui n'a pas pu être injecté (sécurités, glycémie trop basse, pré-bolus éteint) reste dans le reliquat et s'ajoute au repas suivant.
- **Dose** = reliquat + part × coefficient − IA, soit min( min((n − 1) × C2 + coefficient × C2 ; A2) − D − IA ; 1,5 × C2 ; A2 − D ), jamais négative, arrondie au pas de la pompe. Le plafond 1,5 × C2 reste celui de la part entière. Le reliquat est ce qui manque des repas précédents ((n − 1) × C2 − D) ; D compte tout ce qui a été injecté, SMB et Hérin compris.

Exemple avec Humalog : C2 = 9 U, repas 1 sans IA : 6 U ; repas 2, si rien n'a été injecté de plus : 3 U de reliquat + 6 U = 9 U. Exemple avec Actrapid : A2 = 18 U, 3 repas, C2 = 6 U. Repas 1 avec IA = 1 → 5 U. Repas 2 : 12 − (déjà injecté) − IA. Quand A2 est épuisé : 0. Un 4e clic avec 3 repas donne le reste de A2, ou 0.

### Début de journée
À l'heure choisie (6 h par défaut) le compteur de repas repart à 1 et « déjà injecté » est compté depuis cette heure. La règle 0 h à 24 h ne sert que pour le DTQ.

### Réglages (écran des réglages de Hérin)
| Réglage | Type | Défaut | Rôle |
|---|---|---|---|
| **Estimation insuline repas : nombre de repas par jour** | Liste 2 à 6 | 3 | Partage A2 en C2 |
| **Estimation insuline repas : heure de début de journée** | Liste 0 h à 12 h | 6 h | Remise à zéro du compteur de repas |
| **IA max SMB dynamique (expérimental)** | Interrupteur | Désactivé | Remplace l'IA max du SMB par (part d'un repas × facteur de l'insuline) − IA-H prévue à C (sans plancher). Sans effet en mode simple. Voir le § 3 quater. |
| **Sécurité somme d'insuline (expérimental)** | Interrupteur | Désactivé | Si l'insuline hors basale de la période (2, 3 ou 4 h selon l'âge du patient) atteint la part d'un repas complète : plus de SMB ni de bolus Hérin. Voir le § 3 quinquies. |
| **Pré-bolus avant les pics (expérimental)** | Interrupteur | Désactivé | Avant chaque pic de la journée, Hérin donne C2 ÷ 4 − IA-H, réduit par la prédiction totale (insuline seule moins l'insuline de Hérin à agir). Rien sans prédiction. Voir le § 3 sexies. |

## 3 quater. IA max SMB dynamique (expérimental)

Un réglage Hérin, **« IA max SMB dynamique »**, désactivé par défaut. Activé, il **remplace** l'« IA max » du SMB par une valeur qui suit ce que Hérin a déjà donné et va donner. Il ne s'ajoute pas à l'IA max normale : un seul plafond joue.

### Le calcul
**Plafond = part d'un repas × facteur de l'insuline − IA-H prévue à l'heure C**, jamais négatif, et toujours dans la limite dure d'AAPS. Il n'y a **pas de plancher**.

Le facteur suit l'insuline choisie dans le réglage « Horizon », comme l'estimation repas : **Umuline / Actrapid : 3/4** (part moins 1/4) ; **NovoRapid, Humalog, Aspart, Lyumjev, Fiasp : 2/4** (part moins 2/4) ; **Apidra : 1/4** (part moins 3/4). Le reste du repas se donne plus tard avec l'estimation repas.
- **Part d'un repas** : la même valeur que « part du repas » dans l'estimation de l'insuline repas (voir § 3 ter). Elle ne change pas dans la journée (seulement à minuit, quand le DTQ se recalcule, ou si le profil ou le nombre de repas change).
- **IA-H prévue à C** : ce qu'il restera à l'heure C de l'insuline de Hérin (IA-H actuelle, avec sa décroissance) **plus** ce que Hérin livrera encore d'ici C. Hérin ne dépend pas de la glycémie du moment mais de l'historique (D), donc on peut le rejouer cycle après cycle : à chaque cycle, il livre si la glycémie habituelle de ce moment (médiane des jours passés) est au moins égale à la glycémie minimale pour livrer, et ne livre pas sinon, avec la même formule (H = G − IA-H). Chaque dose simulée décroît ensuite comme une vraie. La glycémie future réelle n'est pas connue : c'est une prévision.
- **Pas de plancher** : l'IA de basale d'AAPS est nette (seule la différence avec la basale du profil compte), donc ta basale programmée n'ajoute rien. Quand le plafond est à 0, la basale du profil continue et **Hérin livre normalement** (il ne lit pas ce plafond) ; seuls le SMB et les basales au-dessus du profil (dont la basale dynamique) sont bloqués tant que l'IA est au-dessus du plafond.
- **Ce n'est pas une limite d'IA totale** : les bolus manuels, ceux de l'estimation repas et ceux de Hérin ne sont pas bloqués par ce plafond.
- Les autres réglages du SMB (multiplicateur, basale max…) continuent de s'appliquer et modèrent le SMB à l'intérieur du plafond.
- Sans donnée (pas de jour complet, pas de glycémie, pas de profil) : l'IA max normale s'applique.
- Le calcul est gardé 4 minutes. Le journal contient une ligne « Herin IA max dynamique: part du repas=… IA-H prévue à C=… ».

### Mode simple : la fonction n'agit pas
En **mode simple d'AAPS**, c'est l'IA max normale (calculée par AAPS) qui s'applique et l'IA max dynamique n'est pas utilisée. Pour l'utiliser, il faut **sortir du mode simple** : Réglages (menu, roue dentée) → Général / Préférences → désactiver **« Mode simple »** (selon la version, l'option est dans les préférences générales d'AAPS). Une fois le mode simple coupé, active **« IA max SMB dynamique »** dans les réglages de Hérin. Hors mode simple, le plafond de l'IA max de la fiche SMB est ignoré tant que le réglage dynamique est actif, et reprend dès que tu le désactives.

## 3 quinquies. Sécurité somme d'insuline (expérimental)

Un réglage Hérin, **« Sécurité somme d'insuline »**, désactivé par défaut. Il limite la quantité d'insuline **hors basale** donnée sur une période.

- **Période** : celle du réglage AAPS **Sécurité → Âge du patient** : enfant 2 h, adolescent 3 h, adulte, adulte résistant à l'insuline et femme enceinte 4 h.
- **Ce qui compte** : tous les boluses de la période : manuels, repas (estimation repas comprise), SMB et Hérin. La basale du profil et les temp basales ne comptent pas. Les bolus étendus ne sont pas comptés. Les amorçages de la pompe non plus.
- **Plafond** : la part d'un repas **complète** (C2), quelle que soit l'insuline. Il n'y a pas de retrait de 1/4, 2/4 ou 3/4 ici : ce retrait ne sert qu'à la dose de l'estimation repas, qui laisse ainsi de la marge au SMB et à Hérin avec un analogue.
- **Tout ou rien** : quand la somme atteint C2, **aucun SMB et aucun bolus Hérin** n'est donné. Sous C2, ils passent normalement et aucune dose n'est raccourcie, donc la dernière peut dépasser un peu C2. La basale continue, mais **sans le facteur de la basale dynamique** (×1). Dès que les plus anciens boluses sortent de la période, la somme redescend et tout redémarre.
- **Tes bolus manuels ne sont jamais bloqués.** Si la somme ne suffit pas, c'est à toi d'envoyer un bolus : la machine ne le décide pas seule.
- Fonctionne **aussi en mode simple**, car il ne touche pas à l'IA max d'AAPS. Il s'ajoute à l'IA max SMB dynamique : le plus strict gagne.
- Si la part d'un repas ne peut pas être calculée (pas assez d'historique), la sécurité ne bloque rien.

## 3 sexies. Pré-bolus avant les pics (expérimental)

Un réglage Hérin, **« Pré-bolus avant les pics »**, désactivé par défaut. Il donne un bolus **avant** chaque pic habituel de la journée, pour que l'insuline agisse au moment où la glycémie monte d'habitude.

- **Les pics** sont ceux de la basale dynamique (§ 3 bis) : les x sommets de la journée habituelle, x étant le nombre de repas par jour.
- **La fenêtre** de chaque pic va de **« heure du pic moins X » jusqu'à l'heure du pic**, X étant la durée de l'insuline choisie avec « Quel est votre insuline (C) » (3 h pour Humalog). La journée est comptée comme un cercle : un pic à 7 h avec X = 3 h ouvre sa fenêtre à 4 h du matin.
- **La dose visée** : Hérin monte **sa propre IA (IA-H)** jusqu'au **quart de la part d'un repas** (C2 ÷ 4), soit C2 ÷ 4 − IA-H, arrondie au pas de la pompe. Si l'IA-H est déjà à C2 ÷ 4 ou plus, rien n'est donné. Ce budget est mesuré au premier envoi pour ce pic et ne change plus.
- **La prédiction totale** : Hérin part de la **prédiction de l'insuline seule (IOB)** du SMB, si elle a moins de 10 minutes. Le SMB ne voit pas les bolus de Hérin : Hérin retranche donc l'effet de **sa propre insuline encore à agir** (ISF × (IA-H maintenant − IA-H à l'heure considérée), pré-bolus compris). On obtient une courbe qui englobe l'IA totale, et on lit sa valeur à l'heure du pic. Le graphique n'est pas modifié : la courbe se voit dans le journal (« prédiction SMB » et « prédiction totale »).
  - Prédiction totale à la cible ou au-dessus : la dose est entière.
  - Prédiction totale sous la cible : la dose est réduite de **ce qui manque, divisé par l'ISF** : (cible − prédiction) ÷ ISF.
  - La cible est celle **qui sera en action à l'heure du pic** (cible temporaire déjà posée à ce moment-là, ou cible dynamique de Hérin, ou cible du profil).
  - **Sans prédiction récente, aucune dose n'est envoyée.** Hérin réessaie à chaque cycle. Sans prédiction avant l'heure du pic, l'action est abandonnée pour ce pic.
- **Ce qui manque est envoyé plus tard** : à chaque cycle de 9 minutes dans la fenêtre, Hérin recalcule. La dose est la plus petite de **(budget − déjà envoyé)** et de **(budget − manque de la prédiction totale)**. La prédiction totale contient déjà ce qui a été envoyé : on ne le retranche donc pas deux fois, et le total d'un pic ne dépasse jamais son budget. Au total, l'IA-H est comptée deux fois (dans le budget et dans la prédiction totale) : c'est volontairement prudent, à ajuster si besoin.
- **Glycémie** : au moins égale à la glycémie minimale pour livrer, et de moins de 10 minutes. Sinon Hérin attend et réessaie à chaque cycle. À l'heure du pic, la fenêtre se ferme et l'action est abandonnée.
- **Sécurités** : la **sécurité somme d'insuline** s'applique (si la somme atteint la part d'un repas, rien n'est donné). Les autres règles de livraison de Hérin (mode boucle fermée ou validation en boucle ouverte, pompe prête et non suspendue) restent les mêmes. L'IA max SMB n'agit pas sur Hérin.
- **Comptabilité** : c'est un bolus de Hérin, enregistré dans son registre : il compte dans l'IA-H, et réduit donc la dose normale de Hérin qui suit. Il reste caché de l'IA que lit le SMB, et compte dans l'IA totale, la sécurité somme et D (estimation repas).
- **Au tour du pré-bolus**, la dose normale de Hérin n'est pas calculée : le pré-bolus prend le cycle.
- **Sans repas**, la dose de pré-bolus (environ un quart de repas) n'est pas compensée par des glucides : surveille ta glycémie, et utilise la cible temporaire ou arrête le réglage si besoin.

## 4. Les réglages, un par un

### Réglages de Hérin

| Réglage | Valeurs | Défaut | Ce que ça modifie précisément |
|---|---|---|---|
| **Hérin : calcul de D** | Tous les jours (30 j) / Même jour (8 sem.) / Les deux | Tous les jours | Les périodes qui donnent D, donc E, G et H. Il modifie aussi les hypos de la cible temp dynamique. |
| **Hérin : glycémie minimale pour livrer** | 80 à 160, par 10 | 120 | Sous cette glycémie actuelle, H = 0. N'agit que sur la livraison. |
| **Quel est votre insuline (C)** | Apidra : +2 h ; Lyumjev, Fiasp : +2 h 45 ; NovoRapid, Humalog, Aspart : +3 h ; Umuline Rapide, Actrapid : +4 h | +3 h | L'heure C où Hérin regarde l'historique : pour D **et** pour la recherche d'hypos. Elle donne aussi la durée de la cible temp dynamique. |
| **Hérin : niveau de D** | Manuel / Automatique | Manuel | Un seul mode actif. Automatique : médiane de l'heure de C, 0 % à la cible et 50 % à cible + 3 × ISF (§ 2.2 bis). Sans assez de données : le manuel est utilisé. |
| **Hérin : niveau de D, plages horaires (mode manuel)** | Champ texte de plages `début-fin:valeur` | `0-24:25` | Hauteur de D dans l'historique, par plage horaire de C (pic d'action, pas injection) : 50 = médiane, 100 = valeurs les plus hautes (plus d'insuline), 0 = les plus basses. Heure sans plage ou texte invalide : 25. Voir § 2.2 bis. D ne peut jamais dépasser la glycémie la plus haute observée. Sans effet sur la cible temp dynamique. 0 ne coupe pas Hérin. |
| **Basale dynamique** | Interrupteur | Désactivé | Voir le § 3 bis. Le SMB travaille avec une basale multipliée par la durée de l'insuline quand la flèche monte (↗, ↑, ↑↑, ↑↑↑), et, selon l'heure, le facteur plein (entre 1 h avant et 3 h après un des pics de la journée) ou les 2/3 du facteur (ailleurs), et que la glycémie est au moins égale à la glycémie minimale. Limité à 1/durée de l'insuline du temps sur 60 minutes (Humalog : 20 min par heure). La basale du profil doit être la basale minimale nécessaire. |
| **Basale dynamique : débit de basal max pendant le facteur** | Liste | Désactivé | Plafond de basale (6 à 25 U/h, borné par la limite de ta catégorie d'âge d'AAPS) uniquement pendant que le facteur de la basale dynamique est appliqué. Sans effet si plus bas que le plafond d'AAPS. Voir le § 3 bis. |
| **Estimation insuline repas : nombre de repas par jour** | Liste | 3 | Voir le § 3 ter (expérimental). |
| **Estimation insuline repas : heure de début de journée** | Liste | 6 h | Voir le § 3 ter (expérimental). |
| **Cible temp dynamique** | Interrupteur | Désactivé | Active ou coupe tout le module du § 3. |
| **Cible temp dynamique : seuil d'hypoglycémie** | 80, 85, 90, 95, 100 | 80 | Sous cette valeur, une glycémie passée compte comme une hypo. Un seuil plus haut donne un Y plus grand. Visible seulement si l'interrupteur est actif. |
| **Cible temp dynamique : plafond de la cible** | 110 à 160, par 10 | 160 | La cible temporaire dynamique ne dépasse jamais cette valeur. Elle plafonne aussi la cible prévue pour C utilisée par la basale dynamique et le niveau de D automatique. Une cible de profil plus haute n'est jamais baissée. Visible seulement si l'interrupteur est actif. |
| **Hérin : bips du pod pendant ses bolus** | Interrupteur | Activé | Décoché : bolus silencieux. Omnipod 5 et Dash seulement. Sans effet avec Eros. Seuls les bolus de Hérin sont silencieux. Ne rallume pas un bip déjà coupé dans les réglages de la pompe. |

### Valeurs fixes (plus de réglage)

| Valeur | Fixé à |
|---|---|
| Cycle de dose | 9 minutes |
| Recherche des hypos | 6 minutes |
| Plafond de la cible temp dynamique | 160 mg/dL par défaut (réglable) |
| Tolérance de fraîcheur des données | 10 minutes |
| Fenêtre autour de C | ± 10 minutes |

Les réglages supprimés (fréquence du calcul, fréquence du déclenchement, cible maximale) n'ont plus aucun effet. Leurs anciennes valeurs enregistrées sont ignorées.

---

## 5. Hérin et le reste d'AAPS

- **IA séparée.** Les bolus de Hérin sont exclus de l'IA que voit l'algorithme de base. L'**écran, les graphiques et le calculateur de bolus** utilisent l'**IA totale** (Hérin compris).
- **Fenêtre de l'IA** (clic sur la pastille IA), quand Hérin est actif :
  - IA openAPS SMB (= total − Hérin)
  - IA Hérin
  - IA bolus
  - IA basale
  - IA total
  La pastille garde la valeur totale. C'est de l'affichage seulement.
- **Calculateur de bolus.** Il utilise l'IA totale. Pour l'ISF, si le SI dynamique est actif, il prend la **moyenne des ISF dynamiques des 24 dernières heures**. Le ratio glucides vient du profil.
- **SI dynamique.** Hérin utilise l'ISF dynamique du moment. Le calculateur de bolus utilise la moyenne sur 24 h : les deux valeurs diffèrent.
- **TDD.** Le TDD de l'ISF dynamique est calculé à partir des bolus enregistrés, donc les bolus de Hérin y comptent.
- **Pic de l'insuline.** Dans cette version, la limite du pic d'activité de l'insuline passe de 120 à **240 minutes**. Le calcul de l'IA borne le pic à moins de la moitié du DIA : avec un DIA de 6 h, un pic de 3 h est ramené à 179 min.

---

## 6. Limites connues

1. L'algorithme de base **ne voit pas** l'insuline de Hérin : une double correction est possible.
2. Si tu annules à la main la cible temporaire de Hérin alors que la prévention est active, elle est recréée.
3. Les bips silencieux n'ont aucun effet avec une pompe Eros.
4. Un bolus de Hérin non retrouvé ou partiel reste visible pour l'algorithme de base.
5. Hérin ne tient pas compte des glucides, de l'activité ou des autres facteurs : il se base sur l'historique.
6. Cette version est une **bêta** : les derniers lots n'ont pas tous été compilés et testés ensemble. Elle n'est pas un dispositif médical : surveille toujours ton traitement.

---

## 7. Pour les développeurs : contrôles après une mise à jour

```
./gradlew.bat :plugins:aps:jvmTest --tests "*Herin*"
./gradlew.bat :implementation:testAndroidHostTest --tests "*BolusWizardTest*"
```

Puis un build `fullRelease`, un commit et un push :

```
git push herin herin-ia-separee
```
