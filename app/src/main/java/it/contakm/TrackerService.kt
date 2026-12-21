package it.contakm

import android.annotation.SuppressLint
import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Looper
import com.google.android.gms.location.*

/** Servizio in primo piano: registra la posizione anche con lo schermo spento. */
class TrackerService : Service() {
    private lateinit var client: FusedLocationProviderClient
    private val cb = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) {
            for (l in r.locations) Tracker.onLocation(l)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        client = LocationServices.getFusedLocationProviderClient(this)
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("rec", "Registrazione percorso", NotificationManager.IMPORTANCE_LOW)
        )
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, "rec")
            .setContentTitle("ContaKm")
            .setContentText("Registrazione del percorso in corso")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else startForeground(1, n)
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(1000L).build()
        client.requestLocationUpdates(req, cb, Looper.getMainLooper())
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        client.removeLocationUpdates(cb)
        Tracker.finish()
        super.onDestroy()
    }
}
