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

    fun parsed(): Double? = text.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0.0 }
    fun format(v: Double): String = (round(v * 100.0) / 100.0).toString()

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
                                "Déjà injecté (hors basale) ${format(e.alreadyInjected)} U · IA ${format(e.iob)} U",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text("Dose sans retirer l'IA : ${format(e.unitsWithoutIob)} U", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(enabled = !busy, onClick = { advisor.mealRemoveLast(); compute() }) { Text("Repas précédent") }
                            TextButton(enabled = !busy, onClick = { advisor.mealRecord(); compute() }) { Text("Repas suivant") }
                        }
                        e.warnings.forEach { Text("⚠ $it", color = MaterialTheme.colorScheme.error) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(onClick = { text = format(max(0.0, (parsed() ?: 0.0) - e.step)) }) {
                                Icon(Icons.Filled.Remove, contentDescription = "Moins")
                            }
                            OutlinedTextField(
                                value = text,
                                onValueChange = { text = it },
                                label = { Text("Dose (U)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { text = format((parsed() ?: 0.0) + e.step) }) {
                                Icon(Icons.Filled.Add, contentDescription = "Plus")
                            }
                        }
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
            text = { Text("Bolus repas envoyé à la pompe. Les limites de bolus d'AAPS s'appliquent.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    val u = parsed() ?: return@TextButton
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
