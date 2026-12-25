package app.aaps.ui.compose.treatments

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import app.aaps.core.interfaces.iob.HerinMealAdvisor
import app.aaps.core.interfaces.iob.HerinMealEstimate
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.round

/**
 * "Estimation insuline repas" (Hérin, experimental): the button computes a dose, the field lets the person change it,
 * "Injecter" sends it as a normal bolus (the usual bolus limits of AAPS apply) noted "Repas Hérin".
 */
@Composable
fun MealEstimateDialog(
    advisor: HerinMealAdvisor,
    executor: MasterActionExecutor,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var estimate by remember { mutableStateOf<HerinMealEstimate?>(null) }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    // Carbs recorded with the meal bolus: units x grams per unit of the profile, unless the person types another value.
    var addCarbs by remember { mutableStateOf(true) }
    var carbsText by remember { mutableStateOf("") }
    var carbsEdited by remember { mutableStateOf(false) }

    fun parsed(): Double? = text.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0.0 }
    fun format(v: Double): String = (round(v * 100.0) / 100.0).toString()

    fun parsedCarbs(): Int? = carbsText.trim().toIntOrNull()?.takeIf { it > 0 }
    fun refreshCarbs(ratio: Double) {
        if (carbsEdited) return
        val u = parsed()
        carbsText = if (u != null && ratio > 0.0) round(u * ratio).toInt().toString() else ""
    }

    fun compute() {
        busy = true
        message = null
        scope.launch {
            val e = try {
                advisor.estimateMeal()
            } catch (ex: Exception) {
                HerinMealEstimate(null, "Erreur : ${ex.message}")
            }
            estimate = e
            text = e.units?.let { format(it) } ?: ""
            carbsEdited = false
            refreshCarbs(e.carbRatio)
            busy = false
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Estimation insuline repas") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Expérimental", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                Button(
                    enabled = !busy,
                    onClick = { compute() }
                ) { Text("Estimation de l'insuline repas") }

                estimate?.let { e ->
                    if (e.error != null) {
                        Text(e.error!!, color = MaterialTheme.colorScheme.error)
                    } else {
                        e.glucoseText?.let { Text("Glycémie : $it") }
                        Text(
                            "Repas n°${e.mealNumber} · part du repas ${format(e.c2)} U · insuline des repas du jour ${format(e.a2)} U\n" +
                                "${e.insulinLabel} : ${if (e.factor < 1.0) "${format(e.c2 * e.factor)} U (${if (e.factor > 0.5) "2/3" else "1/3"} de la part)" else "part entière"}\n" +
                                "Déjà injecté (hors basale) ${format(e.alreadyInjected)} U",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text("IA totale actuelle : ${format(e.iob)} U", style = MaterialTheme.typography.titleSmall)
                        Text("Dose sans retirer l'IA : ${format(e.unitsWithoutIob)} U", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(enabled = !busy, onClick = { advisor.mealRemoveLast(); compute() }) { Text("Repas précédent") }
                            TextButton(enabled = !busy, onClick = { advisor.mealRecord(); compute() }) { Text("Repas suivant") }
                        }
                        e.warnings.forEach { Text("⚠ $it", color = MaterialTheme.colorScheme.error) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(onClick = { text = format(max(0.0, (parsed() ?: 0.0) - e.step)); refreshCarbs(e.carbRatio) }) {
                                Icon(Icons.Filled.Remove, contentDescription = "Moins")
                            }
                            OutlinedTextField(
                                value = text,
                                onValueChange = { text = it; refreshCarbs(e.carbRatio) },
                                label = { Text("Dose (U)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { text = format((parsed() ?: 0.0) + e.step); refreshCarbs(e.carbRatio) }) {
                                Icon(Icons.Filled.Add, contentDescription = "Plus")
                            }
                        }
                    }
                }
                if (estimate?.error == null && estimate != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = addCarbs, onCheckedChange = { addCarbs = it })
                        Text("Ajouter les glucides", modifier = Modifier.weight(1f))
                        OutlinedTextField(
                            value = carbsText,
                            onValueChange = { carbsText = it; carbsEdited = true },
                            enabled = addCarbs,
                            label = { Text("g") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy && estimate?.error == null && estimate != null && parsed() != null,
                onClick = { confirm = true }
            ) { Text("Injecter") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Fermer") } }
    )

    if (confirm) {
        val units = parsed()
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Injecter ${units?.let { format(it) } ?: "?"} U ?") },
            text = {
                Text(
                    "Bolus repas envoyé à la pompe. Les limites de bolus d'AAPS s'appliquent." +
                        (estimate?.let { "\nIA totale actuelle : ${format(it.iob)} U." } ?: "") +
                        (if (addCarbs && parsedCarbs() != null) "\nGlucides enregistrés : ${parsedCarbs()} g." else "")
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    val u = parsed() ?: return@TextButton
                    val carbs = if (addCarbs) parsedCarbs() else null
                    busy = true
                    message = "Envoi en cours…"
                    val recorded = advisor.mealRecord()
                    scope.launch {
                        try {
                            executor.deliverInsulin(
                                insulin = u,
                                note = "Repas (Hérin)",
                                source = Sources.Treatments,
                                onError = { f ->
                                    advisor.mealForget(recorded)
                                    message = "Échec : ${f.comment}"
                                },
                                treatmentNote = advisor.mealNote,
                                onSuccess = {
                                    message = "Bolus de ${format(u)} U envoyé"
                                    // The carbs are written only once the insulin went through.
                                    if (carbs != null) scope.launch {
                                        executor.deliverCarbs(
                                            carbs = carbs,
                                            note = "Repas (Hérin)",
                                            source = Sources.Treatments,
                                            onError = { f -> message = "Bolus envoyé, mais glucides non enregistrés : ${f.comment}" }
                                        )
                                    }
                                    // The next estimate must be asked again: the dose is no longer the right one.
                                    estimate = null
                                    text = ""
                                }
                            )
                        } catch (ex: Exception) {
                            advisor.mealForget(recorded)
                            message = "Échec : ${ex.message}"
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("Injecter") }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annuler") } }
        )
    }
}
