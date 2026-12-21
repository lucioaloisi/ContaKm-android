package it.contakm

import android.location.Location
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

/** Stato condiviso tra il servizio che registra e la schermata. */
object Tracker {
    @Volatile var running = false
    private var startMs = 0L
    private var endMs = 0L
    private var dist = 0.0
    private var speed = 0.0
    private var bear = -1.0
    private var lat = 0.0
    private var lon = 0.0
    private var hasPos = false
    private var lastMove = 0L
    private var lastT = 0L
    private val pts = ArrayList<DoubleArray>()
    private val splits = ArrayList<Int>()
    // filtro di Kalman semplificato
    private var kLat = 0.0
    private var kLon = 0.0
    private var kVar = -1.0
    private var kT = 0L

    @Synchronized fun begin() {
        pts.clear(); splits.clear()
        dist = 0.0; speed = 0.0; bear = -1.0; hasPos = false
        kVar = -1.0; lastT = 0; lastMove = 0
        startMs = System.currentTimeMillis(); endMs = 0
        running = true
    }

    @Synchronized fun finish() {
        if (running) { running = false; endMs = System.currentTimeMillis() }
    }

    private fun elapsed(): Int =
        (((if (running) System.currentTimeMillis() else endMs) - startMs) / 1000).toInt()

    @Synchronized fun onLocation(l: Location) {
        if (!running) return
        if (l.accuracy > 20f) return                       // scarta i punti troppo imprecisi
        val acc = max(l.accuracy.toDouble(), 3.0)
        if (kVar < 0) {
            kLat = l.latitude; kLon = l.longitude; kVar = acc * acc; kT = l.time
        } else {
            val dt = (l.time - kT) / 1000.0
            if (dt > 0) { kVar += dt * 9.0; kT = l.time }
            val k = kVar / (kVar + acc * acc)              // peso del nuovo punto
            kLat += k * (l.latitude - kLat)
            kLon += k * (l.longitude - kLon)
            kVar *= (1 - k)
        }
        lat = kLat; lon = kLon; hasPos = true
        val p = doubleArrayOf(kLat, kLon)
        if (pts.isEmpty()) { pts.add(p); lastT = l.time; return }
        val prev = pts[pts.size - 1]
        val d = meters(prev, p)
        if (d < max(2.5, 0.35 * acc)) return               // fermo o tremolio
        val dt = (l.time - lastT) / 1000.0
        if (dt > 0 && d / dt > 80) return                  // salto impossibile
        dist += d
        pts.add(p)
        val inst = if (dt > 0) d / dt else 0.0
        speed = if (speed <= 0.0) inst else 0.7 * speed + 0.3 * inst
        bear = if (l.hasBearing() && l.speed > 1f) l.bearing.toDouble() else bearing(prev, p)
        lastMove = System.currentTimeMillis()
        lastT = l.time
        while (dist >= (splits.size + 1) * 1000.0) splits.add(elapsed())
    }

    @Synchronized fun stateJson(): String {
        val moving = running && System.currentTimeMillis() - lastMove < 5000
        return JSONObject()
            .put("running", running).put("dist", dist).put("secs", elapsed())
            .put("speed", if (moving) speed else 0.0)
            .put("bearing", if (moving) bear else -1.0)
            .put("hasPos", hasPos).put("lat", lat).put("lon", lon)
            .put("n", pts.size).put("start", startMs)
            .put("splits", JSONArray(splits)).toString()
    }

    @Synchronized fun pointsJson(from: Int): String {
        val a = JSONArray()
        for (i in from until pts.size) a.put(JSONArray().put(pts[i][0]).put(pts[i][1]))
        return a.toString()
    }

    private fun meters(a: DoubleArray, b: DoubleArray): Double {
        val r = PI / 180
        val h = sin((b[0] - a[0]) * r / 2).pow(2) +
            cos(a[0] * r) * cos(b[0] * r) * sin((b[1] - a[1]) * r / 2).pow(2)
        return 12742000 * asin(sqrt(h))
    }

    private fun bearing(a: DoubleArray, b: DoubleArray): Double {
        val r = PI / 180
        val y = sin((b[1] - a[1]) * r) * cos(b[0] * r)
        val x = cos(a[0] * r) * sin(b[0] * r) - sin(a[0] * r) * cos(b[0] * r) * cos((b[1] - a[1]) * r)
        return (atan2(y, x) / r + 360) % 360
    }
}
