package app.aaps.plugins.aps.herin

import app.aaps.core.data.model.BS
import app.aaps.core.data.model.iobCalc
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TE
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.data.model.TT
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.aps.APS
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.PluginConstraints
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.HerinBolusLedger
import app.aaps.core.interfaces.iob.HerinMealAdvisor
import app.aaps.core.interfaces.iob.HerinMealEstimate
import app.aaps.core.interfaces.stats.TddCalculator
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.interfaces.utils.MidnightTime
import app.aaps.core.objects.extensions.round
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.utils.TrendCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.notifications.NotificationAction
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginBaseWithPreferences
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.NonPreferenceKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.objects.extensions.target
import app.aaps.core.ui.compose.icons.IcPluginOpenAPS
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.plugins.aps.openAPSSMB.OpenAPSSMBPlugin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs
import kotlin.math.max
import kotlinx.datetime.TimeZone
import kotlin.time.Duration.Companion.milliseconds
import dev.zacsweers.metro.IntKey as MetroIntKey

/**
 * Hérin: an extra correction dose, on top of the base APS algorithm, calculated every N minutes
 * (20 by default, set in the Hérin settings).
 *
 * It is a general plugin, so its on/off switch is the one every plugin has in the configuration menu
 * (Config Builder). It does not read or change the base algorithm, the loop's IOB limit or its SMB limits;
 * its own safety rules are in [HerinCalculator]. The safety against piling up is Hérin's own IOB (the boluses it
 * delivered, with the normal insulin curve), taken off G: H = max(0, G - IOB-H). The base algorithm does not see
 * those boluses: the IOB it reads leaves them out (see [HerinBolusLedger]). Every other insulin (manual boluses,
 * SMB, basal changes) stays in the IOB of the base algorithm and does not count for Hérin.
 *
 * Cycle: a first cycle runs as soon as the plugin starts and there is fresh data, then one every N minutes.
 * The counter lives in memory only. After a restart nothing is lost: the IOB is read again, so Hérin knows what
 * is already active. A cycle that finds no usable data (glucose missing or too old) is not used up and is
 * tried again with the next value.
 *
 * Loop mode: closed loop delivers by itself; AAPS open loop (the user validates) delivers only after the
 * user accepts the notification, within 10 minutes, and never more than the validated dose; every other mode
 * (loop disabled, LGS, suspended, disconnected) delivers nothing.
 *
 * Hypo prevention (own switch in the Hérin settings, off by default): every N minutes it looks, at the hour C
 * (now + N h, 3 by default: setting), for the hypos (under the threshold setting, 80 mg/dL by default) of the past (see [HerinHypo]) and, when it finds enough, holds a
 * temporary target for 3 hours. It never delivers insulin. A temporary target of the user has priority: Hérin
 * takes over when it ends, for the time left. Hérin recognises its own target by its start time, so it never
 * cancels one of the user's. To cancel Hérin's target, switch the prevention off: while it is on, a cancelled
 * target is put back.
 *
 * Besides what the formula decides, the delivery still needs a pump able to take a bolus: initialized, not
 * suspended, the running mode not paused, and no other bolus in the queue. When another action blocks it
 * (bolus in the queue, pump not ready), it is tried again one minute later, at most [MAX_RETRIES] more times
 * (about 3 minutes); after that it is dropped. The dose is calculated again each time (with the same rules, the
 * current IOB and glucose), so it always matches what is active at that moment.
 */
@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@MetroIntKey(250)
@SingleIn(AppScope::class)
@Inject
class HerinPlugin(
    aapsLogger: AAPSLogger,
    override val rh: TextResolver,
    notificationManager: NotificationManager,
    preferences: Preferences,
    private val persistenceLayer: PersistenceLayer,
    private val profileFunction: ProfileFunction,
    private val activePlugin: ActivePlugin,
    private val commandQueue: CommandQueue,
    private val loop: Loop,
    private val uel: UserEntryLogger,
    private val dateUtil: DateUtil,
    private val rxBus: RxBus,
    private val iobCobCalculator: IobCobCalculator,
    private val trendCalculator: TrendCalculator,
    private val tddCalculator: TddCalculator,
    config: Config,
    private val smb: OpenAPSSMBPlugin
) : HerinBolusLedger, HerinMealAdvisor, APS by smb, PluginConstraints by smb, PluginBaseWithPreferences(
    pluginDescription = PluginDescription()
        .mainType(PluginType.APS)
        .composeContent { plugin ->
            app.aaps.plugins.aps.compose.OpenAPSComposeContent(
                apsPlugin = plugin as APS,
                rxBus = rxBus,
                rh = rh,
                dateUtil = dateUtil
            )
        }
        .icon(IcPluginOpenAPS)
        .pluginName(TextRef.Literal("Algorithme Hérin"))
        .preferencesVisibleInSimpleMode(false)
        .showInList { config.APS || config.AAPSCLIENT }
        .description(TextRef.Literal("Algorithme openAPS SMB, avec en plus la correction Hérin (bolus calculé sur l'historique)")),
    ownPreferences = buildList<NonPreferenceKey> {
        addAll(HerinStringKey.entries)
        addAll(HerinBooleanKey.entries)
    },
    aapsLogger = aapsLogger,
    rh = rh,
    preferences = preferences,
    notificationManager = notificationManager
) {

    init {
        // The SMB engine runs the calculation for us: it must know it is allowed to when this plugin is the active one.
        smb.delegateOwner = this
        smb.basalFactorProvider = { basalFactor() }
        smb.basalCeilingProvider = { HerinBasalCeiling.value(preferences.get(HerinStringKey.BasalMax)) }
        smb.maxIobProvider = { dynamicMaxIob() }
        smb.smbBlockProvider = { insulinSumBlocked() }
    }

    /** The factor of the dynamic basal for this run of the SMB (1.0 when it does not apply). */
    private val basalLimiter = HerinBasalLimiter()

    private suspend fun basalFactor(): Double {
        if (!isEnabled() || !preferences.get(HerinBooleanKey.BasalDynamic)) return 1.0
        val last = persistenceLayer.getLastGlucoseValue() ?: return 1.0
        // The arrow AAPS shows and uses, calculated from the recent glucose values: the arrow stored with the value comes from
        // the glucose source and some sources (xDrip Web Follow) always send "flat". The stored arrow is only the fallback.
        val computed = trendCalculator.getTrendArrow(iobCobCalculator.ads)
        val arrow = computed ?: last.trendArrow
        val now = dateUtil.now()
        val kRaw = HerinBasalBoost.factor(
            now = now,
            glucoseTime = last.timestamp,
            glucoseMgdl = last.value,
            trend = arrow,
            minBgMgdl = HerinMinBg.mgdl(preferences.get(HerinStringKey.MinBg)),
            horizonMinutes = HerinHorizon.minutes(preferences.get(HerinStringKey.Horizon))
        )
        // Last condition, checked only when the others hold: now must be within one hour of one of the x highest peaks of the usual day
        // (x = meals per day). Without peaks (not enough history) there is no factor. The budget is not used when this condition fails.
        var k = kRaw
        var peakText = ""
        if (kRaw > 1.0) {
            val startHour = HerinMeal.dayStartHour(preferences.get(HerinStringKey.MealDayStart))
            val peaks = dayPeakSlots(now)
            peakText = " pics=" + peaks.joinToString(",") { HerinPeaks.label(it, startHour) }
            if (!HerinPeaks.isNearPeak(now, peaks, startHour, TimeZone.currentSystemDefault())) k = 1.0
        }
        val allowed = basalLimiter.allow(now, k > 1.0, k)
        aapsLogger.debug(LTag.APS, "Herin basale dynamique x$kRaw autorisé=$allowed (flèche=$arrow source=${if (computed != null) "AAPS" else "capteur"} glycémie=${last.value}$peakText)")
        return if (allowed) k else 1.0
    }

    // Both the plugin base and the delegated APS interface have it: the plugin base answers (is Hérin selected?).
    override fun isEnabled(): Boolean = super<PluginBaseWithPreferences>.isEnabled()

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "herin_settings",
        title = TextRef.Literal("Algorithme Hérin"),
        items = listOf(
            HerinStringKey.DMode, HerinStringKey.MinBg, HerinStringKey.Horizon, HerinStringKey.DLevelMode, HerinStringKey.DLevel,
            HerinBooleanKey.BasalDynamic, HerinStringKey.BasalMax, HerinBooleanKey.HypoPrevention, HerinStringKey.HypoThreshold, HerinStringKey.HypoMaxTarget, HerinBooleanKey.BolusBeeps,
            HerinStringKey.MealCount, HerinStringKey.MealDayStart, HerinBooleanKey.MaxIobDynamic, HerinBooleanKey.InsulinSumSafety, HerinBooleanKey.PreBolus,
            smb.getPreferenceScreenContent()
        ),
        icon = pluginDescription.icon
    )

    private var cycleJob: Job? = null
    private var bgJob: Job? = null

    // The timer loop and the new-glucose trigger both call tick(); one at a time, or a cycle could run twice.
    private val tickMutex = Mutex()

    /** Epoch ms of the last cycle that used up its turn. 0 = none yet: the next tick runs a cycle. Memory only. */
    @kotlin.concurrent.Volatile
    internal var cycleStart: Long = 0L

    @kotlin.concurrent.Volatile
    var lastReason: String = ""
        private set

    /** Epoch ms of the last hypo search. 0 = none yet: the next tick searches. Memory only. */
    @kotlin.concurrent.Volatile
    private var hypoLast: Long = 0L

    /** A delivery is waiting for a free pump. The dose is calculated again at each try. */
    private var pending = false
    private var pendingCap = Double.MAX_VALUE
    private var retriesDone = 0
    private var proposalTime = 0L
    private var nextRetryAt = 0L

    override suspend fun onStart() {
        super.onStart()
        cycleStart = 0L
        hypoLast = 0L
        clearPending()
        cycleJob?.cancel()
        // Doze can hold back the timer below. A new glucose value wakes the app anyway, so it also checks the
        // clock: the cycle then runs with fresh data instead of being late with stale data.
        bgJob?.cancel()
        bgJob = persistenceLayer.observeChanges(GV::class)
            .onEach {
                try {
                    tick()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    aapsLogger.error(LTag.APS, "Herin tick on new glucose failed", e)
                }
            }
            .launchIn(pluginScope)
        cycleJob = pluginScope.launch {
            while (isActive) {
                delay(TICK_MS)
                try {
                    tick()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    aapsLogger.error(LTag.APS, "Herin tick failed", e)
                }
            }
        }
    }

    override suspend fun onStop() {
        cycleJob?.cancel()
        cycleJob = null
        bgJob?.cancel()
        bgJob = null
        super.onStop()
    }

    internal suspend fun tick() = tickMutex.withLock {
        // The hypo prevention is independent of the dose: a failure in one must not stop the other.
        hypoTick()
        tickLocked()
    }

    // ---- Hypo prevention: a temporary target held for 3 hours before an hour where hypos already happened ----

    private suspend fun hypoTick() {
        try {
            hypoTickLocked()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            aapsLogger.error(LTag.APS, "Herin hypo prevention failed", e)
        }
    }

    private fun saveWindow(window: HerinHypoWindow?) = preferences.put(HerinStringKey.HypoState, HerinHypo.format(window))

    private suspend fun hypoTickLocked() {
        val now = dateUtil.now()
        var window = HerinHypo.parse(preferences.get(HerinStringKey.HypoState))
        if (!preferences.get(HerinBooleanKey.HypoPrevention)) {
            // Switched off: Hérin takes back its own target, never one of the user's.
            if (window != null) {
                val active = persistenceLayer.getTemporaryTargetActiveAt(now)
                if (active != null && active.timestamp == window.ownTimestamp)
                    persistenceLayer.cancelCurrentTemporaryTargetIfAny(now, Action.CANCEL_TT, Sources.Loop, "Hérin : prévention des hypos désactivée", listOf())
                saveWindow(null)
            }
            hypoLast = 0L
            return
        }
        val interval = HerinFrequency.HYPO_CYCLE_MS
        if (hypoLast == 0L || now < hypoLast || now - hypoLast >= interval) {
            val profile = profileFunction.getProfile()
            // No profile yet (start of the app): the search is not used up, it comes again at the next tick.
            if (profile != null) {
                hypoLast = now
                window = searchHypos(now, profile.getTargetMgdl(), window, interval)
            }
        }
        maintainHypoTarget(now, window)
    }

    /** Looks for the hypos at C and returns the window to hold: the running one, a new one, or the same as before. */
    private suspend fun searchHypos(now: Long, profileTarget: Double, window: HerinHypoWindow?, interval: Long): HerinHypoWindow? {
        val mode = HerinMode.fromId(preferences.get(HerinStringKey.DMode))
        val history = persistenceLayer
            .getBgReadingsDataFromTimeToTime(now - T.days(HerinCalculator.historyDays(mode)).msecs(), now, true)
            .map { HerinGlucose(it.timestamp, it.value) }
        val maxTarget = HerinHypo.maxTarget(preferences.get(HerinStringKey.HypoMaxTarget))
        val threshold = HerinHypo.threshold(preferences.get(HerinStringKey.HypoThreshold))
        val horizon = HerinHorizon.minutes(preferences.get(HerinStringKey.Horizon))
        val found = HerinHypo.compute(now, history, profileTarget, mode, maxTarget, horizonMinutes = horizon, thresholdMgdl = threshold)
        if (found == null) {
            aapsLogger.debug(LTag.APS, "Hérin prévention hypos : aucune hypo à l'heure C, rien à faire")
            return window
        }
        val running = window != null && window.end - now > 2 * interval
        // The same target is already held for long enough: nothing to replace.
        if (window != null && running && abs(window.x - found.x) < HerinHypo.SAME_TARGET_TOLERANCE) return window
        val fresh = HerinHypoWindow(end = now + T.mins(horizon.toLong()).msecs(), x = found.x, ownTimestamp = if (running) (window?.ownTimestamp ?: 0L) else 0L)
        saveWindow(fresh)
        aapsLogger.debug(
            LTag.APS,
            "Hérin prévention hypos : ${found.count} hypos, Z=${found.z} Y=${found.y} X=${found.x} cible temporaire de ${horizon} min (mode ${mode.id})"
        )
        return fresh
    }

    /** Makes the temporary target match the window. A target of the user always has priority. */
    private suspend fun maintainHypoTarget(now: Long, window: HerinHypoWindow?) {
        if (window == null) return
        if (window.end - now < HerinHypo.MIN_TARGET_MS) {
            saveWindow(null)
            return
        }
        val active = persistenceLayer.getTemporaryTargetActiveAt(now)
        val own = active != null && active.timestamp == window.ownTimestamp
        // The user's target (or any other) runs: Hérin takes over when it ends, from this same check.
        if (active != null && !own) return
        if (own && active != null && abs(active.lowTarget - window.x) < 0.5 && active.timestamp + active.duration >= window.end - HerinHypo.MIN_TARGET_MS) return
        val duration = window.end - now
        val tt = TT(timestamp = now, reason = TT.Reason.CUSTOM, highTarget = window.x, lowTarget = window.x, duration = duration)
        persistenceLayer.insertAndCancelCurrentTemporaryTarget(
            temporaryTarget = tt,
            action = Action.TT,
            source = Sources.Loop,
            note = "Hérin : prévention des hypos",
            listValues = listOf(
                ValueWithUnit.TETTReason(TT.Reason.CUSTOM),
                ValueWithUnit.Mgdl(window.x),
                ValueWithUnit.Minute(duration.milliseconds.inWholeMinutes.toInt())
            )
        )
        saveWindow(window.copy(ownTimestamp = now))
        aapsLogger.debug(LTag.APS, "Hérin prévention hypos : cible temporaire ${window.x} mg/dL pour ${duration.milliseconds.inWholeMinutes} min")
    }

    /**
     * The target for the automatic level of D: the one in force at C (now + the duration of the insulin).
     * A temporary target that is still running at C gives its target. Otherwise, with the dynamic temp target on, the target
     * that Hérin would hold for C (profile target + Y, see [HerinHypo]); otherwise the profile target.
     */
    private suspend fun targetAtC(now: Long, profileTarget: Double, history: List<HerinGlucose>, mode: HerinMode, horizonMin: Int): Double {
        val c = now + T.mins(horizonMin.toLong()).msecs()
        persistenceLayer.getTemporaryTargetActiveAt(c)?.let { return it.target() }
        return dynamicTargetAtC(now, history, mode, horizonMin, profileTarget)?.let { maxOf(it, profileTarget) } ?: profileTarget
    }

    /** The target the dynamic temp target (hypo prevention) would hold for C, or null when that module is off or finds nothing. */
    private suspend fun dynamicTargetAtC(now: Long, history: List<HerinGlucose>, mode: HerinMode, horizonMin: Int, profileTarget: Double): Double? {
        if (!preferences.get(HerinBooleanKey.HypoPrevention)) return null
        return HerinHypo.compute(
            now, history, profileTarget, mode, HerinHypo.maxTarget(preferences.get(HerinStringKey.HypoMaxTarget)),
            horizonMinutes = horizonMin, thresholdMgdl = HerinHypo.threshold(preferences.get(HerinStringKey.HypoThreshold))
        )?.x
    }

    private suspend fun tickLocked() {
        val now = dateUtil.now()
        // The clock went back: restart the count instead of waiting for it to catch up.
        if (now < cycleStart) {
            cycleStart = now
            clearPending()
            return
        }
        // Safety: the insulin outside the basal of the period has reached one meal: no Hérin dose, even a waiting one.
        if (insulinSumBlocked()) {
            clearPending()
            dismissPreAlert()
            skip("Sécurité somme d'insuline : la part d'un repas est atteinte sur la période, aucune dose Hérin")
            return
        }
        // A delivery is waiting for a free pump: retry it when its minute is up. The cycle count is not touched.
        if (pending) {
            if (now >= nextRetryAt) retryPending(now)
            return
        }
        if (cycleStart != 0L && now - cycleStart < HerinFrequency.DOSE_CYCLE_MS) return
        // The turn is used up only when the cycle could really be evaluated (fresh data there).
        val plan = plan(now)
        if (plan.usedUp) cycleStart = now
        val units = plan.units
        if (units <= 0.0) return
        when (val runningMode = loop.runningMode()) {
            // Closed loop: delivered automatically.
            RM.Mode.CLOSED_LOOP -> startDelivery(units, plan.glucose, Double.MAX_VALUE, now)
            // AAPS "open loop" = the user validates each dose: delivered only after the user accepts.
            RM.Mode.OPEN_LOOP   -> propose(units, now)
            // Loop disabled, closed loop LGS (only reduces insulin), suspended, disconnected...: nothing.
            else                -> skip("Mode ${runningMode.name} : Hérin ne délivre qu'en boucle fermée, ou après validation en boucle ouverte AAPS")
        }
    }

    private class Plan(val units: Double, val glucose: Double, val usedUp: Boolean)

    /**
     * Hérin's own IOB: only the boluses it delivered, each with the insulin curve and duration of its profile,
     * exactly as AAPS calculates the IOB of a bolus. Manual boluses, SMB and basal are not in it.
     */
    private suspend fun herinIob(now: Long, diaHours: Double): Double {
        val boluses = persistenceLayer.getBolusesFromTime(now - (diaHours * 3_600_000.0).toLong(), true)
        return herinRegularBoluses(boluses).sumOf { it.iobCalc(now).iobContrib }
    }

    override suspend fun herinIob(): Double = herinIob(dateUtil.now(), 12.0)

    /** [HerinBolusLedger]: used by the IOB calculator for the base algorithm, and by [herinIob]. */
    override fun herinBoluses(boluses: List<BS>): List<BS> {
        val entries = HerinLedger.parse(preferences.get(HerinStringKey.Ledger))
        if (entries.isEmpty()) return emptyList()
        val candidates = boluses
            .filter { it.isValid && it.type == BS.Type.SMB }
            .map { HerinCandidate(it.id, it.timestamp, it.amount) }
        val ids = HerinLedger.matchIds(entries, candidates)
        return boluses.filter { it.id in ids }
    }

    /** The boluses of Hérin without its pre-boluses: what counts in the IA-H. The pre-boluses stay hidden from the base algorithm. */
    private fun herinRegularBoluses(boluses: List<BS>): List<BS> {
        val entries = HerinLedger.parse(preferences.get(HerinStringKey.Ledger))
        if (entries.isEmpty()) return emptyList()
        val candidates = boluses
            .filter { it.isValid && it.type == BS.Type.SMB }
            .map { HerinCandidate(it.id, it.timestamp, it.amount) }
        val matched = HerinLedger.matchEntries(entries, candidates)
        return boluses.filter { matched[it.id]?.pre == false }
    }

    private fun recordDelivery(time: Long, units: Double, pre: Boolean = false) {
        val entries = HerinLedger.prune(HerinLedger.parse(preferences.get(HerinStringKey.Ledger)), time) + HerinEntry(time, units, pre)
        preferences.put(HerinStringKey.Ledger, HerinLedger.format(entries))
    }

    private fun forgetDelivery(time: Long, units: Double) {
        val entries = HerinLedger.parse(preferences.get(HerinStringKey.Ledger)).filterNot { it.time == time && it.units == units }
        preferences.put(HerinStringKey.Ledger, HerinLedger.format(entries))
    }

    /**
     * The level of D (percentile) for the delivery at C: manual slots, or automatic (with the manual level as the fallback).
     * Manual slots are always read: they are the level of the manual mode and the fallback of the automatic one.
     */
    private suspend fun dLevelAt(now: Long, profile: Profile, history: List<HerinGlucose>, mode: HerinMode, horizonMin: Int): Double {
        val manualLevel = HerinDLevel.levelAt(preferences.get(HerinStringKey.DLevel), now, horizonMin)
        return if (preferences.get(HerinStringKey.DLevelMode) == "auto")
            run {
                val levelTarget = targetAtC(now, profile.getTargetMgdl(), history, mode, horizonMin)
                val isf = profile.getIsfMgdl("Herin")
                HerinDLevel.autoLevel(now, history, mode, horizonMinutes = horizonMin, targetMgdl = levelTarget, isfMgdl = isf)
                    .also {
                        aapsLogger.debug(
                            LTag.APS,
                            "Herin niveau D auto=${it ?: "pas assez de données, manuel"} manuel=$manualLevel cible à C=$levelTarget ISF=$isf (0 % à $levelTarget, 50 % à ${levelTarget + HerinDLevel.AUTO_ISF_FACTOR * isf})"
                        )
                    } ?: manualLevel
            }
        else manualLevel
    }

    @kotlin.concurrent.Volatile
    private var peaksCache: Pair<String, List<Int>>? = null

    /**
     * The slots (15 minutes from the day start hour) of the x highest peaks of the usual day, x = meals per day. The day runs from the
     * day start hour to the next one. Same history and mode as D. Calculated once a day (again when a setting changes).
     */
    private suspend fun dayPeakSlots(now: Long): List<Int> {
        val startHour = HerinMeal.dayStartHour(preferences.get(HerinStringKey.MealDayStart))
        val count = HerinMeal.meals(preferences.get(HerinStringKey.MealCount))
        val mode = HerinMode.fromId(preferences.get(HerinStringKey.DMode))
        val todayStart = mealDayStart(now)
        val key = "$todayStart/$startHour/$count/${mode.id}"
        peaksCache?.let { if (it.first == key) return it.second }
        val history = persistenceLayer
            .getBgReadingsDataFromTimeToTime(todayStart - T.days(HerinCalculator.historyDays(mode)).msecs(), todayStart, true)
            .map { HerinGlucose(it.timestamp, it.value) }
        val peaks = HerinPeaks.dayPeaks(history, todayStart, startHour, mode, count, TimeZone.currentSystemDefault())
        if (peaks.isNotEmpty()) peaksCache = key to peaks
        return peaks
    }

    /**
     * The whole calculation, with the data of this moment: glucose, trend, history, target, ISF and IOB.
     * [Plan.units] is already rounded down to the pump step; 0.0 means nothing to deliver now.
     */
    private suspend fun plan(now: Long): Plan {
        preSlot = null
        val last = persistenceLayer.getLastGlucoseValue()
        val profile = profileFunction.getProfile()
        if (last == null || profile == null) {
            skip("Glycémie ou profil absent")
            return Plan(0.0, 0.0, usedUp = false)
        }
        val mode = HerinMode.fromId(preferences.get(HerinStringKey.DMode))
        val history = persistenceLayer
            .getBgReadingsDataFromTimeToTime(now - T.days(HerinCalculator.historyDays(mode)).msecs(), now, true)
            .map { HerinGlucose(it.timestamp, it.value) }
        val tempTarget = persistenceLayer.getTemporaryTargetActiveAt(now)
        val target = tempTarget?.target() ?: profile.getTargetMgdl()

        val horizonMin = HerinHorizon.minutes(preferences.get(HerinStringKey.Horizon))
        val dLevel = dLevelAt(now, profile, history, mode, horizonMin)

        // Pre-bolus before a peak of the day (experimental): an alert for the user, never delivered by itself.
        preBolusAlert(now, profile, last, history, mode, horizonMin)

        val result = HerinCalculator.compute(
            now = now,
            glucose = HerinGlucose(last.timestamp, last.value),
            trend = last.trendArrow,
            history = history,
            targetMgdl = target,
            isfMgdl = profile.getIsfMgdl("Herin"),
            iobUnits = herinIob(now, profile.iCfg.dia),
            mode = mode,
            minBgMgdl = HerinMinBg.mgdl(preferences.get(HerinStringKey.MinBg)),
            horizonMinutes = HerinHorizon.minutes(preferences.get(HerinStringKey.Horizon)),
            dLevel = dLevel
        )
        val used = !result.dataIssue
        if (!result.deliver) {
            skip(result.reason)
            return Plan(0.0, last.value, used)
        }
        val pump = activePlugin.activePump
        val units = HerinCalculator.roundNearest(result.units, pump.bolusStepSize(result.units))
        if (units <= 0.0) {
            skip("H inférieur au pas de la pompe (${result.reason})")
            return Plan(0.0, last.value, used)
        }
        if (pump.isSuspended()) {
            skip("Pompe suspendue")
            return Plan(0.0, last.value, used)
        }
        lastReason = "[${mode.id}] ${result.reason}"
        return Plan(units, last.value, used)
    }

    // ---- Pre-bolus before the peaks of the day (experimental) ----

    /** The peak a pre-bolus plan was made for, with its budget; read by [deliver] to mark the bolus as a pre-bolus and note what was sent. Set only while the user's "Injecter" is handled. */
    private class PreSlot(val peak: Long, val budget: Double)

    private var preSlot: PreSlot? = null

    /** The curve of the insulin alone (IOB) of the last run of the SMB, if it is recent: (time, mg/dL). Empty without. */
    private fun iobPrediction(now: Long): List<Pair<Long, Double>> {
        val result = smb.lastAPSResult ?: return emptyList()
        if (now - result.date > HerinPreBolus.PREDICTION_FRESH_MS) return emptyList()
        return result.predictionsAsGv.filter { it.sourceSensor == app.aaps.core.data.model.SourceSensor.IOB_PREDICTION }.map { it.timestamp to it.value }
    }

    /** A pre-bolus that is due now: the peak it is for, the dose (rounded to the pump step), its budget and the glucose. */
    private class PreCalc(val peak: Long, val units: Double, val budget: Double, val glucose: Double)

    /**
     * The pre-bolus that is due now, or null when none is (switch off, now outside every window, glucose too old or too low,
     * no recent prediction, nothing left to give).
     * Due: now inside the window of a peak (peak time minus the duration of the insulin, to the peak), glucose fresh and
     * at least the minimum to deliver, a recent prediction, and a dose above the pump step.
     */
    private suspend fun preBolusCalc(
        now: Long,
        profile: Profile,
        last: GV,
        history: List<HerinGlucose>,
        mode: HerinMode,
        horizonMin: Int
    ): PreCalc? {
        if (!preferences.get(HerinBooleanKey.PreBolus)) return null
        val todayStart = mealDayStart(now)
        val nextStart = mealDayStart(todayStart + T.hours(26L).msecs())
        val peaks = dayPeakSlots(now)
        val peakT = HerinPreBolus.activePeak(now, HerinPreBolus.peakTimes(todayStart, nextStart, peaks), T.mins(horizonMin.toLong()).msecs()) ?: return null
        if (now - last.timestamp >= HerinCalculator.FRESH_MS || last.value < HerinMinBg.mgdl(preferences.get(HerinStringKey.MinBg))) {
            skip("Pré-bolus : glycémie trop basse ou trop ancienne, attente jusqu'au pic")
            return null
        }
        val share = mealShareCached(now, profile) ?: return null
        val remainingMin = ((peakT - now) / 60_000L).toInt().coerceAtLeast(0)
        val target = targetAtC(now, profile.getTargetMgdl(), history, mode, remainingMin)
        val prediction = HerinPreBolus.predictionAt(iobPrediction(now), peakT)
        val state = HerinPreBolus.parse(preferences.get(HerinStringKey.PreBolusState))?.takeIf { it.peak == peakT }
        val calc = HerinPreBolus.dose(share, state, prediction, target, profile.getIsfMgdl("Herin"))
        val pump = activePlugin.activePump
        val units = HerinCalculator.roundNearest(calc.dose, pump.bolusStepSize(calc.dose))
        aapsLogger.debug(LTag.APS, "Herin ${calc.reason} (pic dans $remainingMin min, cible=$target, prédiction=$prediction)")
        if (units <= 0.0) return null
        lastReason = "[pré-bolus] ${calc.reason}"
        return PreCalc(peakT, units, calc.budget, last.value)
    }

    /** Memory only: no pre-bolus alert before this time (the user chose "ask again in 20 minutes"). */
    @kotlin.concurrent.Volatile
    private var preSnoozeUntil = 0L
    @kotlin.concurrent.Volatile
    private var preAlertShown = false

    private fun dismissPreAlert() {
        if (!preAlertShown) return
        preAlertShown = false
        notificationManager.dismiss(NotificationId.HERIN_PREBOLUS)
    }

    /**
     * The pre-bolus is never delivered by itself: when one is due, an alert shows the dose with two buttons, "Injecter" and
     * "Redemander dans 20 minutes". One alert at a time, renewed at each cycle (new dose, new text). The regular Hérin dose goes on.
     */
    private suspend fun preBolusAlert(now: Long, profile: Profile, last: GV, history: List<HerinGlucose>, mode: HerinMode, horizonMin: Int) {
        val calc = preBolusCalc(now, profile, last, history, mode, horizonMin)
        if (calc == null) {
            dismissPreAlert()
            return
        }
        val runningMode = loop.runningMode()
        if (!allowsDelivery(runningMode)) {
            dismissPreAlert()
            skip("Pré-bolus : mode ${runningMode.name}, pas de délivrance")
            return
        }
        if (activePlugin.activePump.isSuspended()) {
            dismissPreAlert()
            skip("Pré-bolus : pompe suspendue")
            return
        }
        if (!HerinPreBolus.alertAllowed(now, preSnoozeUntil)) return
        val peak = calc.peak
        val units = calc.units
        val minutesLeft = ((peak - now) / 60_000L).toInt()
        notificationManager.post(
            id = NotificationId.HERIN_PREBOLUS,
            text = "Pré-bolus Hérin avant le pic (dans $minutesLeft min) : $units U. Injecter (la dose est recalculée à l'injection, jamais plus que $units U) " +
                "ou redemander dans ${HerinPreBolus.SNOOZE_MIN} minutes.",
            validMinutes = minutesLeft.coerceIn(1, HerinPreBolus.ALERT_VALID_MIN),
            actions = listOf(
                NotificationAction(TextRef.Literal("Injecter")) { onPreAccepted(peak, units) },
                NotificationAction(TextRef.Literal("Redemander dans ${HerinPreBolus.SNOOZE_MIN} min")) { onPreSnooze() }
            )
        )
        preAlertShown = true
        skip("Pré-bolus : $units U proposées, en attente de ta décision")
    }

    private fun onPreSnooze() {
        preSnoozeUntil = HerinPreBolus.snoozeUntil(dateUtil.now())
        dismissPreAlert()
        skip("Pré-bolus reporté de ${HerinPreBolus.SNOOZE_MIN} minutes")
    }

    /** "Injecter": the dose is calculated again with the data of now and never goes above the one shown. */
    private fun onPreAccepted(peak: Long, shown: Double) {
        pluginScope.launch {
            tickMutex.withLock {
                val now = dateUtil.now()
                dismissPreAlert()
                val last = persistenceLayer.getLastGlucoseValue()
                val profile = profileFunction.getProfile()
                when {
                    last == null || profile == null               -> skip("Pré-bolus : glycémie ou profil absent")
                    insulinSumBlocked()                           -> skip("Pré-bolus : sécurité somme d'insuline, aucune dose")
                    !allowsDelivery(loop.runningMode())           -> skip("Pré-bolus : mode changé, pas de délivrance")
                    activePlugin.activePump.isSuspended()         -> skip("Pré-bolus : pompe suspendue")
                    else                                          -> {
                        val mode = HerinMode.fromId(preferences.get(HerinStringKey.DMode))
                        val history = persistenceLayer
                            .getBgReadingsDataFromTimeToTime(now - T.days(HerinCalculator.historyDays(mode)).msecs(), now, true)
                            .map { HerinGlucose(it.timestamp, it.value) }
                        val horizonMin = HerinHorizon.minutes(preferences.get(HerinStringKey.Horizon))
                        val calc = preBolusCalc(now, profile, last, history, mode, horizonMin)
                        if (calc == null || calc.peak != peak) skip("Pré-bolus : plus rien à donner après recalcul")
                        else {
                            preSlot = PreSlot(calc.peak, calc.budget)
                            try {
                                // A busy pump: the alert comes back at the next cycle.
                                if (deliver(minOf(calc.units, shown), calc.glucose) == Outcome.BLOCKED) {
                                    preSnoozeUntil = 0L
                                    skip("Pré-bolus : pompe occupée, l'alerte reviendra")
                                }
                            } finally {
                                preSlot = null
                            }
                        }
                    }
                }
            }
        }
    }

    private fun allowsDelivery(mode: RM.Mode) = mode == RM.Mode.CLOSED_LOOP || mode == RM.Mode.OPEN_LOOP

    /**
     * Delivers [units]. [cap] is the dose the user validated in open loop (a later try never gives more);
     * Double.MAX_VALUE in closed loop. A busy pump keeps the delivery waiting; the dose is then calculated
     * again at each try.
     */
    private suspend fun startDelivery(units: Double, glucose: Double, cap: Double, now: Long) {
        if (deliver(units, glucose) == Outcome.BLOCKED) {
            pending = true
            pendingCap = cap
            retriesDone = 0
            nextRetryAt = now + RETRY_DELAY_MS
            skip("Pompe occupée : nouvel essai dans 1 minute (dose recalculée à ce moment)")
        } else clearPending()
    }

    /** Open loop: ask the user. The proposal is valid [PROPOSAL_VALID_MIN] minutes; the dose is calculated again when accepted. */
    private fun propose(units: Double, now: Long) {
        proposalTime = now
        val proposal = now
        notificationManager.post(
            id = NotificationId.HERIN_CONFIRM,
            text = "Hérin propose $units U. Valider pour délivrer (la dose est recalculée à la validation, jamais plus que $units U).",
            validMinutes = PROPOSAL_VALID_MIN,
            actions = listOf(NotificationAction(TextRef.Literal("Valider")) { onAccepted(proposal, units) })
        )
        skip("Boucle ouverte : $units U proposées, en attente de validation")
    }

    private fun onAccepted(proposal: Long, units: Double) {
        pluginScope.launch {
            tickMutex.withLock {
                val now = dateUtil.now()
                when {
                    proposal != proposalTime                      -> skip("Proposition remplacée ou déjà traitée")
                    now - proposal > PROPOSAL_VALID_MIN * 60_000L -> skip("Proposition expirée (plus de $PROPOSAL_VALID_MIN min)")
                    !allowsDelivery(loop.runningMode())           -> skip("Mode changé : pas de délivrance")
                    activePlugin.activePump.isSuspended()         -> skip("Pompe suspendue")
                    else                                          -> {
                        proposalTime = 0L
                        notificationManager.dismiss(NotificationId.HERIN_CONFIRM)
                        // Calculated again with the data of now; never more than the validated dose.
                        val plan = plan(now)
                        val given = minOf(plan.units, units)
                        if (given <= 0.0) skip("Après validation : plus rien à délivrer après recalcul")
                        else startDelivery(given, plan.glucose, units, now)
                    }
                }
            }
        }
    }

    private suspend fun retryPending(now: Long) {
        retriesDone++
        val pump = activePlugin.activePump
        if (!allowsDelivery(loop.runningMode()) || pump.isSuspended()) {
            skip("Essai $retriesDone : pompe suspendue ou mode sans délivrance, abandon")
            clearPending()
            return
        }
        // Calculated again with the data of now, never above what was validated.
        val plan = plan(now)
        val units = minOf(plan.units, pendingCap)
        if (units <= 0.0) {
            skip("Essai $retriesDone : plus rien à délivrer après recalcul")
            clearPending()
            return
        }
        if (deliver(units, plan.glucose) != Outcome.BLOCKED) {
            clearPending()
            return
        }
        if (retriesDone >= MAX_RETRIES) {
            skip("Abandon après $MAX_RETRIES nouveaux essais : $units U non délivrées")
            clearPending()
        } else {
            nextRetryAt = now + RETRY_DELAY_MS
            skip("Essai $retriesDone/$MAX_RETRIES : pompe toujours occupée, nouvel essai dans 1 minute")
        }
    }

    private enum class Outcome { DONE, BLOCKED }

    /** BLOCKED only when the dose was certainly not sent because of another action (busy or not ready). */
    private suspend fun deliver(units: Double, glucose: Double): Outcome {
        val pump = activePlugin.activePump
        if (!pump.isInitialized() || commandQueue.bolusInQueue()) return Outcome.BLOCKED
        val info = DetailedBolusInfo().apply {
            insulin = units
            // Sent as an SMB: no "bolus will be injected" window and no marker on the glucose graph; it stays in the history.
            bolusType = BS.Type.SMB
            eventType = TE.Type.CORRECTION_BOLUS
            // The queue refuses an SMB when a newer bolus than the one this field names exists.
            lastKnownBolusTime = persistenceLayer.getNewestBolus()?.timestamp ?: 0L
            // The SMB command drops a request older than one minute at execution time, and one with no time at all.
            deliverAtTheLatest = dateUtil.now()
            notes = "Hérin"
            mgdlGlucose = glucose
            silent = !preferences.get(HerinBooleanKey.BolusBeeps)
        }
        uel.log(action = Action.BOLUS, source = Sources.Loop, note = "Hérin", value = ValueWithUnit.Insulin(units))
        // Written down BEFORE sending: the pump driver stores the bolus while it is still being delivered.
        val sentAt = dateUtil.now()
        recordDelivery(sentAt, units, pre = preSlot != null)
        val enact = commandQueue.bolus(info)
        if (!enact.success && !enact.enacted) forgetDelivery(sentAt, units)
        if (enact.success || enact.enacted) preSlot?.let { slot ->
            val old = HerinPreBolus.parse(preferences.get(HerinStringKey.PreBolusState))?.takeIf { it.peak == slot.peak }
            preferences.put(HerinStringKey.PreBolusState, HerinPreBolus.format(HerinPreBolus.State(slot.peak, old?.budget ?: slot.budget, (old?.sent ?: 0.0) + units)))
        }
        lastReason = "Hérin ${units}U success=${enact.success} enacted=${enact.enacted} ($lastReason)"
        aapsLogger.debug(LTag.APS, lastReason)
        // Refused by the queue before anything was sent (a bolus or SMB got in first): same as busy.
        return if (!enact.success && !enact.enacted) Outcome.BLOCKED else Outcome.DONE
    }

    private fun clearPending() {
        pending = false
        pendingCap = Double.MAX_VALUE
        proposalTime = 0L
        retriesDone = 0
        nextRetryAt = 0L
    }

    private fun skip(reason: String) {
        val text = "Hérin : aucune délivrance - $reason"
        if (text == lastReason) return // a cycle waiting for data comes back every few seconds: log it once
        lastReason = text
        aapsLogger.debug(LTag.APS, lastReason)
    }


    // ---- Dynamic IOB max of the SMB (experimental) ----

    private val maxIobMutex = Mutex()

    @kotlin.concurrent.Volatile
    private var maxIobCache: Pair<Long, Double?>? = null

    /**
     * IOB max for the SMB: the share of one meal minus Hérin's own IOB forecast at C (see [HerinIobForecast]).
     * Null when the setting is off, Hérin is not selected, or the data is missing (the normal IOB max then applies).
     * Kept for a few minutes: the SMB asks for it several times per run and the forecast reads 30 days of glucose.
     */
    private suspend fun dynamicMaxIob(): Double? {
        if (!isEnabled() || !preferences.get(HerinBooleanKey.MaxIobDynamic)) return null
        val now = dateUtil.now()
        maxIobCache?.let { if (now - it.first in 0 until MAX_IOB_CACHE_MS) return it.second }
        return maxIobMutex.withLock {
            maxIobCache?.let { if (now - it.first in 0 until MAX_IOB_CACHE_MS) return@withLock it.second }
            val value = try {
                computeDynamicMaxIob(now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.error(LTag.APS, "Herin IA max dynamique failed", e)
                null
            }
            maxIobCache = now to value
            value
        }
    }

    private suspend fun computeDynamicMaxIob(now: Long): Double? {
        val profile = profileFunction.getProfile() ?: return null
        val last = persistenceLayer.getLastGlucoseValue() ?: return null
        val share = mealShare(profile) ?: return null
        val mode = HerinMode.fromId(preferences.get(HerinStringKey.DMode))
        val horizonMin = HerinHorizon.minutes(preferences.get(HerinStringKey.Horizon))
        val history = persistenceLayer
            .getBgReadingsDataFromTimeToTime(now - T.days(HerinCalculator.historyDays(mode)).msecs(), now, true)
            .map { HerinGlucose(it.timestamp, it.value) }
        val level = dLevelAt(now, profile, history, mode, horizonMin)
        val target = persistenceLayer.getTemporaryTargetActiveAt(now)?.target() ?: profile.getTargetMgdl()
        val isf = profile.getIsfMgdl("Herin")
        val minBg = HerinMinBg.mgdl(preferences.get(HerinStringKey.MinBg))
        val step = activePlugin.activePump.bolusStepSize(1.0)
        // Hérin's boluses already delivered, with the insulin curve of their profile; a simulated dose uses the one of now.
        val existing = herinRegularBoluses(persistenceLayer.getBolusesFromTime(now - (profile.iCfg.dia * 3_600_000.0).toLong(), true))
        val unit = BS(timestamp = now, amount = 1.0, type = BS.Type.SMB, iCfg = profile.iCfg)
        val iobAtC = HerinIobForecast.iobAtC(
            now = now,
            horizonMinutes = horizonMin,
            existingIob = { t -> existing.sumOf { it.iobCalc(t).iobContrib } },
            doseFraction = { age -> unit.iobCalc(now + age).iobContrib },
            dAt = { t -> HerinCalculator.computeD(t, history, mode, horizonMinutes = horizonMin, level = level) },
            // The glucose Hérin will see later is not known: the usual one at that time (median of the past days) stands in for it.
            glucoseAt = { t -> if (t <= now) last.value else HerinCalculator.computeD(t, history, mode, horizonMinutes = 0, level = HerinDLevel.DEFAULT) },
            targetMgdl = target,
            isfMgdl = isf,
            minBgMgdl = minBg,
            step = step
        )
        val factor = HerinMeal.factor(horizonMin)
        val value = HerinIobForecast.maxIob(share * factor, iobAtC)
        aapsLogger.debug(LTag.APS, "Herin IA max dynamique: part du repas=$share x facteur insuline=$factor IA-H prévue à C=$iobAtC -> $value (la limite dure d'AAPS est appliquée ensuite, pas de plancher)")
        return value
    }

    @kotlin.concurrent.Volatile
    private var sumCache: Pair<Long, Boolean>? = null
    @kotlin.concurrent.Volatile
    private var shareCache: Pair<Long, Double?>? = null

    /**
     * Safety "sum of insulin" (off by default): true when the boluses (manual, meal, SMB, Hérin; not the basal) of the
     * period of the patient age add up to the full share of one meal. Then neither the SMB nor Hérin may give insulin.
     */
    private suspend fun insulinSumBlocked(): Boolean {
        if (!isEnabled() || !preferences.get(HerinBooleanKey.InsulinSumSafety)) return false
        val now = dateUtil.now()
        sumCache?.let { if (now - it.first in 0 until SUM_CACHE_MS) return it.second }
        val blocked = try {
            val share = profileFunction.getProfile()?.let { mealShareCached(now, it) }
            val hours = smb.patientWindowHours()
            val boluses = persistenceLayer.getBolusesFromTime(now - hours * 3_600_000L, true)
                .filter { it.isValid && it.type != BS.Type.PRIMING }
                .map { it.timestamp to it.amount }
            val total = HerinInsulinSum.total(boluses, now, hours)
            val result = HerinInsulinSum.blocked(total, share)
            aapsLogger.debug(LTag.APS, "Herin somme d'insuline: $total U sur $hours h, part d'un repas=$share -> ${if (result) "bloqué" else "libre"}")
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            aapsLogger.error(LTag.APS, "Herin somme d'insuline: erreur, sécurité ignorée", e)
            false
        }
        sumCache = now to blocked
        return blocked
    }

    /** The share of one meal, kept 10 minutes (the calculation reads 7 days of totals). */
    private suspend fun mealShareCached(now: Long, profile: Profile): Double? {
        shareCache?.takeIf { now - it.first in 0 until SHARE_CACHE_MS }?.let { return it.second }
        return mealShare(profile).also { shareCache = now to it }
    }

    /** The share of one meal (C2): (daily dose used - profile basal over 24 h) / meals per day. Null without any whole day of data. */
    private suspend fun mealShare(profile: Profile): Double? {
        val days = tddCalculator.calculate(7, true)
        val totals = buildList {
            if (days != null) for (i in 0 until days.size()) {
                val t = days.valueAt(i)
                add(if (t.totalAmount > 0.0) t.totalAmount else t.basalAmount + t.bolusAmount)
            }
        }
        val dtq = HerinMeal.dtq(totals) ?: return null
        return HerinMeal.a2(dtq, profile.baseBasalSum()) / HerinMeal.meals(preferences.get(HerinStringKey.MealCount))
    }

    // ---- Meal insulin estimate (experimental) ----

    override fun mealAdvisorAvailable(): Boolean = isEnabled()

    override val mealNote: String = HerinMeal.NOTE

    // The meals are counted from our own record: the note of a bolus is not kept by every pump driver.
    private fun mealLog(): List<Long> = preferences.get(HerinStringKey.MealLog).split(',').mapNotNull { it.trim().toLongOrNull() }

    private fun saveMealLog(times: List<Long>) = preferences.put(HerinStringKey.MealLog, times.joinToString(","))

    override fun mealRecord(): Long {
        val now = dateUtil.now()
        saveMealLog(mealLog().filter { it > now - T.days(3).msecs() } + now)
        return now
    }

    override fun mealForget(time: Long) = saveMealLog(mealLog().filterNot { it == time })

    /** Start of the meal day: the chosen hour, the last one that is not in the future. */
    private fun mealDayStart(now: Long): Long {
        val tz = SystemTimeZone.current()
        val startHour = HerinMeal.dayStartHour(preferences.get(HerinStringKey.MealDayStart))
        val midnight = MidnightTime.before(now, tz)
        var dayStart = midnight + T.hours(startHour.toLong()).msecs()
        if (dayStart > now) dayStart = MidnightTime.before(midnight - 1, tz) + T.hours(startHour.toLong()).msecs()
        return dayStart
    }

    override fun mealRemoveLast(): Boolean {
        val log = mealLog()
        val last = log.filter { it >= mealDayStart(dateUtil.now()) }.maxOrNull() ?: return false
        saveMealLog(log.filterNot { it == last })
        return true
    }

    override suspend fun estimateMeal(): HerinMealEstimate {
        val profile = profileFunction.getProfile() ?: return HerinMealEstimate(null, "Profil absent")
        val now = dateUtil.now()
        val tz = SystemTimeZone.current()
        // Whole days before today, oldest first (the sparse array is sorted by day).
        val days = tddCalculator.calculate(7, true)
        val totals = buildList {
            if (days != null) for (i in 0 until days.size()) {
                val t = days.valueAt(i)
                add(if (t.totalAmount > 0.0) t.totalAmount else t.basalAmount + t.bolusAmount)
            }
        }
        val dtq = HerinMeal.dtq(totals) ?: return HerinMealEstimate(null, "Pas assez d'historique : aucun jour complet de dose totale")
        val a2 = HerinMeal.a2(dtq, profile.baseBasalSum())
        val meals = HerinMeal.meals(preferences.get(HerinStringKey.MealCount))
        val c2 = a2 / meals

        // The day of the meals starts at the chosen hour (the last one that is not in the future).
        val dayStart = mealDayStart(now)

        val delivered = tddCalculator.calculateInterval(dayStart, now, true)?.let {
            if (it.totalAmount > 0.0) it.totalAmount else it.basalAmount + it.bolusAmount
        } ?: 0.0
        val basalElapsed = HerinMeal.basalBetween(dayStart, now) { t -> profileFunction.getProfile(t)?.getBasal(t) ?: profile.getBasal(t) }
        val iob = iobCobCalculator.calculateIobFromBolus().round().iob + iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended().round().basaliob
        val done = mealLog().count { it in dayStart..now }
        val meal = done + 1
        val pump = activePlugin.activePump
        val step = pump.bolusStepSize(max(c2, 1.0))
        val horizonMinutes = HerinHorizon.minutes(preferences.get(HerinStringKey.Horizon))
        val factor = HerinMeal.factor(horizonMinutes)
        val units = HerinMeal.dose(a2, meals, meal, delivered, basalElapsed, iob, step, factor)
        val unitsWithoutIob = HerinMeal.dose(a2, meals, meal, delivered, basalElapsed, 0.0, step, factor)
        aapsLogger.debug(LTag.APS, "Herin repas: DTQ=$dtq A2=$a2 C2=$c2 repas=$meal injecté=$delivered basale écoulée=$basalElapsed D=${delivered - basalElapsed} IA=$iob dose=$units")

        val last = persistenceLayer.getLastGlucoseValue()
        val arrow = trendCalculator.getTrendArrow(iobCobCalculator.ads) ?: last?.trendArrow
        val warnings = buildList {
            if (last == null) add("Aucune glycémie")
            else {
                if (now - last.timestamp > T.mins(10).msecs()) add("Glycémie ancienne (plus de 10 min)")
                if (last.value < HerinMinBg.mgdl(preferences.get(HerinStringKey.MinBg))) add("Glycémie sous le minimum pour livrer (${last.value.toInt()} mg/dL)")
            }
            if (arrow == TrendArrow.FORTY_FIVE_DOWN || arrow == TrendArrow.SINGLE_DOWN || arrow == TrendArrow.DOUBLE_DOWN || arrow == TrendArrow.TRIPLE_DOWN)
                add("La glycémie baisse (${arrow.symbol})")
        }
        val glucoseText = last?.let { "${it.value.toInt()} mg/dL ${arrow?.symbol ?: ""}".trim() }
        return HerinMealEstimate(units, null, dtq, a2, c2, meal, delivered - basalElapsed, iob, glucoseText, warnings, step, unitsWithoutIob, profile.getIc(now), factor, HerinMeal.insulinLabel(horizonMinutes))
    }

    private companion object {

        const val TICK_MS = 15_000L

        /** The dynamic IOB max is kept this long: the SMB asks for it several times per run. */
        private const val MAX_IOB_CACHE_MS = 4 * 60_000L
        private const val SUM_CACHE_MS = 60_000L
        private const val SHARE_CACHE_MS = 10 * 60_000L
        const val RETRY_DELAY_MS = 60_000L
        const val MAX_RETRIES = 3
        const val PROPOSAL_VALID_MIN = 10
    }
}
