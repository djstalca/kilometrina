package si.lukabencina.kilometrina.location

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import si.lukabencina.kilometrina.data.GpsQuality
import android.os.IBinder
import android.os.Build
import android.os.SystemClock
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import si.lukabencina.kilometrina.KilometrinaApplication
import si.lukabencina.kilometrina.MainActivity
import si.lukabencina.kilometrina.R
import si.lukabencina.kilometrina.quick.KilometrinaWidgetProvider
import java.util.Locale

class LocationTrackingService : Service() {
    private sealed interface TrackingEvent {
        data class LocationFix(val location: Location) : TrackingEvent
        data object Stop : TrackingEvent
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val repository by lazy { (application as KilometrinaApplication).tripRepository }
    private val events = Channel<TrackingEvent>(capacity = Channel.UNLIMITED)

    private var activeTripId: Long? = null
    private var lastLocation: Location? = null
    private var distanceMeters: Double = 0.0
    @Volatile private var waitingForGps = false
    private var platformGps: LocationManager? = null
    private var startJob: Job? = null
    private var consumerJob: Job? = null
    private var healthJob: Job? = null
    @Volatile private var stopping = false

    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            events.trySend(TrackingEvent.LocationFix(location))
        }
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) {
            TrackingDiagnostics.locationAvailabilityChanged(false)
            updateNotification()
        }
        @Deprecated("Unused by Android 10 and newer")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.locations.forEach { location ->
                events.trySend(TrackingEvent.LocationFix(location))
            }
        }

        override fun onLocationAvailability(availability: LocationAvailability) {
            TrackingDiagnostics.locationAvailabilityChanged(availability.isLocationAvailable)
            updateNotification()
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        TrackingDiagnostics.trackingStarted()
        createNotificationChannel()
        consumerJob = scope.launch {
            for (event in events) {
                when (event) {
                    is TrackingEvent.LocationFix -> processLocation(event.location)
                    TrackingEvent.Stop -> {
                        finishTracking()
                        break
                    }
                }
            }
        }
        healthJob = scope.launch {
            while (true) {
                delay(5_000L)
                if (activeTripId != null && !stopping) updateNotification()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopTrackingAndFinish()
            else -> startOrResumeTracking()
        }
        return START_STICKY
    }

    private fun startOrResumeTracking() {
        if (startJob?.isActive == true || activeTripId != null || stopping) return
        startJob = scope.launch {
            val trip = repository.getActiveTrip() ?: run {
                stopSelf()
                return@launch
            }
            activeTripId = trip.id
            waitingForGps = trip.gpsQuality == GpsQuality.WAITING
            if (trip.gpsQuality == GpsQuality.RESOLVING) {
                scope.launch { repository.resolveDepartureLabel(trip.id, trip.startLat, trip.startLon) }
            }
            distanceMeters = trip.distanceMeters

            ServiceCompat.startForeground(
                this@LocationTrackingService,
                NOTIFICATION_ID,
                buildNotification(),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
            requestLocationUpdates()
            KilometrinaWidgetProvider.requestUpdate(this@LocationTrackingService)
        }
    }

    private fun requestLocationUpdates() {
        val fineGranted = ActivityCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (!fineGranted) {
            stopTrackingAndFinish()
            return
        }

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5_000L)
            .setMinUpdateIntervalMillis(3_000L)
            .setMaxUpdateAgeMillis(0L)
            .setMinUpdateDistanceMeters(if (waitingForGps) 0f else 3f)
            .build()
        try {
            fused.requestLocationUpdates(request, locationCallback, mainLooper)
                .addOnFailureListener { requestPlatformGps() }
        } catch (_: SecurityException) {
            stopTrackingAndFinish()
        }
    }

    // Devices without working Play services can still receive satellite fixes.
    private fun requestPlatformGps() {
        if (stopping || activeTripId == null || platformGps != null) return
        val gps = getSystemService(LocationManager::class.java)
        if (gps == null || ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            stopTrackingAndFinish()
            return
        }
        try {
            gps.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3_000L, 0f, gpsListener, mainLooper)
            platformGps = gps
        } catch (_: IllegalArgumentException) {
            TrackingDiagnostics.locationAvailabilityChanged(false)
            updateNotification()
        } catch (_: SecurityException) {
            stopTrackingAndFinish()
        }
    }

    private fun removeUpdates() {
        platformGps?.removeUpdates(gpsListener)
        platformGps = null
        fused.removeLocationUpdates(locationCallback)
    }

    private suspend fun processLocation(location: Location) {
        val tripId = activeTripId ?: return
        val fixElapsedMs = if (location.elapsedRealtimeNanos > 0L) {
            location.elapsedRealtimeNanos / 1_000_000L
        } else {
            SystemClock.elapsedRealtime()
        }
        val fixAgeSeconds = ((SystemClock.elapsedRealtime() - fixElapsedMs).coerceAtLeast(0L)) / 1000.0
        val result = repository.appendLocation(tripId, location)
        if (result.firstFix) {
            waitingForGps = false
            if (result.resolveDeparture) scope.launch {
                repository.resolveDepartureLabel(tripId, location.latitude, location.longitude)
            }
        }
        if (!waitingForGps && location.hasAccuracy()) TrackingDiagnostics.locationFix(fixElapsedMs, location.accuracy)
        if (location.hasAccuracy() && TrackingMath.canUseEndpoint(result.evaluation, fixAgeSeconds, location.accuracy)) {
            lastLocation = location
        }
        result.evaluation?.let { evaluation ->
            if (evaluation.accepted) {
                TrackingDiagnostics.acceptedSegment()
            } else {
                TrackingDiagnostics.rejectedSegment(
                    requireNotNull(evaluation.rejectionReason),
                )
            }
        }
        if (result.addedMeters > 0.0) distanceMeters += result.addedMeters
        updateNotification()
    }

    private fun stopTrackingAndFinish() {
        if (stopping) return
        stopping = true
        startJob?.cancel()
        removeUpdates()
        events.trySend(TrackingEvent.Stop)
    }

    private suspend fun finishTracking() {
        repository.finishTrip(lastLocation)
        activeTripId = null
        isRunning = false
        KilometrinaWidgetProvider.requestUpdate(this@LocationTrackingService)
        TrackingDiagnostics.trackingStopped()
        ServiceCompat.stopForeground(this@LocationTrackingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Sledenje vožnji",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Prikazuje aktivno beleženje kilometrine"
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_location)
        .setContentTitle(if (waitingForGps) "Čakam na signal GPS" else "Kilometrina se beleži")
        .setContentText(notificationText())
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                10,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .addAction(
            0,
            "Končaj",
            PendingIntent.getService(
                this,
                11,
                Intent(this, LocationTrackingService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .build()

    private fun updateNotification() {
        if (stopping || activeTripId == null) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun notificationText(): String {
        if (waitingForGps) return "Vožnja je začeta. Razdaljo merim od prve zanesljive lokacije."
        val km = distanceMeters / 1000.0
        val diagnostics = TrackingDiagnostics.state.value
        val ageSeconds = diagnostics.lastFixElapsedRealtimeMs?.let {
            ((SystemClock.elapsedRealtime() - it).coerceAtLeast(0L)) / 1000.0
        }
        val quality = GpsSignalEvaluator.quality(
            isTracking = diagnostics.isTracking,
            locationAvailable = diagnostics.locationAvailable,
            lastFixAgeSeconds = ageSeconds,
            accuracyMeters = diagnostics.lastAccuracyMeters,
        )
        val gpsText = when (quality) {
            GpsSignalQuality.Good -> "GPS ±${diagnostics.lastAccuracyMeters?.toInt() ?: 0} m"
            GpsSignalQuality.Fair -> "GPS srednji"
            GpsSignalQuality.Poor -> "GPS šibek"
            GpsSignalQuality.Lost -> "GPS izgubljen"
            GpsSignalQuality.Unavailable -> "lokacija ni na voljo"
            GpsSignalQuality.Waiting -> "čakam GPS"
        }
        return String.format(Locale.getDefault(), "%.1f km • %s", km, gpsText)
    }

    override fun onDestroy() {
        isRunning = false
        TrackingDiagnostics.trackingStopped()
        stopping = true
        removeUpdates()
        events.close()
        healthJob?.cancel()
        consumerJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "si.lukabencina.kilometrina.action.START"
        const val ACTION_STOP = "si.lukabencina.kilometrina.action.STOP"
        private const val CHANNEL_ID = "trip_tracking"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: android.content.Context) {
            val intent = Intent(context, LocationTrackingService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: android.content.Context) {
            val intent = Intent(context, LocationTrackingService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
