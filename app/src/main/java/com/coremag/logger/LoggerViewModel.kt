package com.coremag.logger

import android.app.Application
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.coremag.logger.camera.MotionAnalyzer
import com.coremag.logger.data.SessionRepository
import com.coremag.logger.data.Settings
import com.coremag.logger.ui.Lang
import com.coremag.logger.model.*
import com.coremag.logger.sensors.MagSensorEngine
import kotlinx.coroutines.*
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.Locale
import java.util.UUID

class LoggerViewModel(app: Application) : AndroidViewModel(app) {
    val repo = SessionRepository(app)
    val settings = Settings(app)
    val billing = com.coremag.logger.billing.Billing(app)
    val engine = MagSensorEngine(app)
    val analyzer = MotionAnalyzer({ draft?.axis ?: CoreAxis.UP }, ::onSnapshot)

    var sessions by mutableStateOf<List<Session>>(emptyList()); private set
    var loaded by mutableStateOf(false); private set
    var draft by mutableStateOf<Session?>(null); private set
    var recording by mutableStateOf(false); private set
    var liveF by mutableStateOf<List<Float>>(emptyList()); private set
    var sampleCount by mutableIntStateOf(0); private set
    var snapshotCount by mutableIntStateOf(0); private set
    var elapsed by mutableDoubleStateOf(0.0); private set

    /** UI language; the first launch follows the phone (Persian phones → Persian). */
    var lang by mutableStateOf(
        Lang.of(settings.language)
            ?: if (java.util.Locale.getDefault().language == "fa") Lang.FA else Lang.EN
    ); private set

    fun chooseLanguage(l: Lang) { lang = l; settings.language = l.code }

    var standards by mutableStateOf(settings.standards); private set
    val calibration: Calibration? get() = Calibration.fit(standards)
    /** FeO calibration is a paid feature: null when the trial has ended and there is no subscription. */
    val activeCalibration: Calibration? get() = if (billing.access.value.feo) calibration else null
    /** Session as the user may see/export it: FeO is hidden unless subscribed. */
    fun visible(s: com.coremag.logger.model.Session) = if (billing.access.value.feo) s else s.copy(calibration = null)

    fun updateStandards(list: List<Standard>) { standards = list; settings.standards = list }

    private val samples = ArrayList<Sample>()
    private val snaps = Collections.synchronizedList(ArrayList<Snapshot>())
    private var job: Job? = null
    private var t0 = 0L

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            sessions = withContext(Dispatchers.IO) { repo.list() }
            loaded = true
        }
    }

    fun session(id: String) = sessions.firstOrNull { it.id == id }

    /** New log pre-filled from the previous one: same hole, continuing from its end depth. */
    fun newDraft(): Session {
        val id = UUID.randomUUID().toString().take(8)
        val last = sessions.firstOrNull()
        return last?.let {
            val len = (it.endDepth - it.startDepth).takeIf { l -> l != 0.0 } ?: 1.0
            Session(
                id = id, holeId = it.holeId, project = it.project, operator = it.operator,
                startDepth = it.endDepth, endDepth = it.endDepth + len,
                mode = it.mode, declination = it.declination, depthSource = it.depthSource,
                axis = it.axis, sampleHz = it.sampleHz, snapStep = it.snapStep
            )
        } ?: Session(id = id, holeId = "BH-01", startDepth = 0.0, endDepth = 1.0)
    }

    fun prepare(s: Session) {
        draft = s
        engine.mode = s.mode
        engine.declinationDeg = s.declination
        if (s.mode == OrientationMode.GYRO_LOCKED) engine.resetHeadingZero()
        analyzer.snapshotStep = s.snapStep
        analyzer.snapshotEveryS = if (s.depthSource == DepthSource.TIME) 2.0 else 0.0
    }

    fun startRecording() {
        val d = draft ?: return
        samples.clear(); snaps.clear()
        liveF = emptyList(); sampleCount = 0; snapshotCount = 0; elapsed = 0.0
        repo.imagesDir(d.id)
        engine.drain()
        t0 = SystemClock.elapsedRealtimeNanos()
        analyzer.begin()
        recording = true
        val period = 1000L / d.sampleHz.coerceIn(1, 50)
        job = viewModelScope.launch {
            while (isActive) {
                delay(period)
                val r = engine.drain() ?: continue
                val t = now()
                samples += Sample(
                    t, analyzer.position, r.mx, r.my, r.mz, r.x, r.y, r.z, r.f, r.h, r.inc, r.dec,
                    r.pitch, r.roll, r.azimuth, analyzer.direction, r.accuracy
                )
                sampleCount = samples.size
                elapsed = t
                liveF = (liveF + r.f).takeLast(400)
            }
        }
    }

    /** Stops, saves and returns the new session id (null if nothing was logged). */
    fun stopRecording(): String? {
        val d = draft ?: return null
        job?.cancel(); job = null
        analyzer.end()
        recording = false
        if (samples.isEmpty()) { repo.delete(d.id); return null }
        val s = d.copy(
            samples = ArrayList(samples),
            snapshots = synchronized(snaps) { ArrayList(snaps) },
            durationS = now(),
            createdAt = System.currentTimeMillis(),
            calibration = activeCalibration
        )
        sessions = listOf(s) + sessions.filter { it.id != s.id }
        draft = null
        viewModelScope.launch(Dispatchers.IO) { repo.save(s) }
        return s.id
    }

    fun discard() {
        job?.cancel(); job = null
        analyzer.end()
        recording = false
        draft?.let { repo.delete(it.id) }   // keep the draft's settings so Setup reopens filled in
    }

    fun clearDraft() { draft = null }

    fun snapshotNow() = analyzer.requestSnapshot()

    fun update(s: Session) {
        sessions = sessions.map { if (it.id == s.id) s else it }
        viewModelScope.launch(Dispatchers.IO) { repo.save(s) }
    }

    fun delete(id: String) {
        sessions = sessions.filter { it.id != id }
        viewModelScope.launch(Dispatchers.IO) { repo.delete(id) }
    }

    /** Mean total field over a short window, for reading a calibration standard. */
    suspend fun readMeanF(ms: Long = 3000): Float {
        engine.drain()
        val vals = ArrayList<Float>()
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            delay(100)
            engine.drain()?.let { vals += it.f }
        }
        return if (vals.isEmpty()) engine.reading.value.f else vals.average().toFloat()
    }

    fun imageFile(s: Session, snap: Snapshot): File = repo.image(s.id, snap.file)

    private fun now() = (SystemClock.elapsedRealtimeNanos() - t0) / 1e9

    // Called on the camera analysis thread.
    private fun onSnapshot(bmp: Bitmap, pos: Double) {
        val d = draft ?: return
        val name = String.format(Locale.US, "img_%05d.jpg", snaps.size)
        val ok = runCatching {
            FileOutputStream(File(repo.imagesDir(d.id), name)).use {
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, it)
            }
        }.isSuccess
        if (ok) {
            snaps += Snapshot(name, if (recording) now() else 0.0, pos, engine.reading.value.f, bmp.width, bmp.height)
            viewModelScope.launch { snapshotCount = snaps.size }
        }
        bmp.recycle()
    }

    override fun onCleared() {
        billing.disconnect()
        engine.stop()
        job?.cancel()
    }
}
