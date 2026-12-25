package app.aaps.core.interfaces.iob

/**
 * What the meal estimate of Hérin worked out. [units] is the proposed dose (already rounded to the pump step), or null
 * when nothing could be estimated: then [error] says why.
 *
 * @param dtq the daily dose used (50 % mean of the last 7 whole days, 50 % yesterday)
 * @param a2 the insulin for the meals of a day: [dtq] minus the basal of the profile over 24 h
 * @param c2 the share of one meal: [a2] divided by the number of meals per day
 * @param mealNumber the meal this dose is for (1 = first of the day)
 * @param alreadyInjected what was delivered since the start of the day, minus the profile basal of the hours elapsed
 * @param iob the total IOB now (boluses and basal), negative values kept
 * @param unitsWithoutIob the dose the same calculation gives without taking the IOB off (a point of comparison)
 * @param carbRatio grams of carbs per unit of insulin (the profile I:C at this moment), to record carbs with the meal bolus
 * @param factor share of the meal given at once (1, 2/3 or 1/3 by insulin); the rest stays in the shortfall
 * @param insulinLabel the insulin the factor comes from, ready to show
 * @param glucoseText the current glucose and its arrow, ready to show
 * @param warnings things to tell before injecting (low glucose, falling arrow, old value)
 * @param step the pump bolus step, for the +/- buttons
 */
data class HerinMealEstimate(
    val units: Double?,
    val error: String? = null,
    val dtq: Double = 0.0,
    val a2: Double = 0.0,
    val c2: Double = 0.0,
    val mealNumber: Int = 1,
    val alreadyInjected: Double = 0.0,
    val iob: Double = 0.0,
    val glucoseText: String? = null,
    val warnings: List<String> = emptyList(),
    val step: Double = 0.1,
    val unitsWithoutIob: Double = 0.0,
    val carbRatio: Double = 0.0,
    val factor: Double = 1.0,
    val insulinLabel: String = ""
)

/** Implemented by the Hérin plugin: the "meal insulin estimate" shown in the Treatments screen. Experimental. */
interface HerinMealAdvisor {

    /** True when the Hérin algorithm is the one selected: the feature is only offered then. */
    fun mealAdvisorAvailable(): Boolean

    /** The note stored on the meal boluses. */
    val mealNote: String

    /** Writes down a meal injection starting now (this is how the meals of the day are counted). Returns its time. */
    fun mealRecord(): Long

    /** Takes back the meal written down at [time] (the injection failed). */
    fun mealForget(time: Long)

    /** Takes back the last meal of the day (injected or skipped). False when there is none. */
    fun mealRemoveLast(): Boolean

    /** Works out the dose for the next meal with the data of this moment. */
    suspend fun estimateMeal(): HerinMealEstimate
}
