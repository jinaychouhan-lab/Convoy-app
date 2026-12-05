package com.convoy.app.car

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarLocation
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Metadata
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Place
import androidx.car.app.model.PlaceListMapTemplate
import androidx.car.app.model.PlaceMarker
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.convoy.app.Audio
import com.convoy.app.ConvoyStore
import com.convoy.app.R
import org.json.JSONObject

// ---------------- helpers ----------------

internal fun CarContext.icon(res: Int, tint: CarColor? = null): CarIcon {
    val b = CarIcon.Builder(IconCompat.createWithResource(this, res))
    if (tint != null) b.setTint(tint)
    return b.build()
}

/** Friend colours mapped to Android Auto's standard marker colours. */
internal fun markerColor(hex: String): CarColor = when (hex.uppercase()) {
    "#FF5A36", "#F472B6" -> CarColor.RED
    "#FFB020" -> CarColor.YELLOW
    "#34D399" -> CarColor.GREEN
    "#A78BFA" -> CarColor.SECONDARY
    "#E5E7EB" -> CarColor.PRIMARY
    else -> CarColor.BLUE
}

internal fun CarContext.navigateTo(lat: Double, lng: Double) {
    try {
        startCarApp(Intent(CarContext.ACTION_NAVIGATE, Uri.parse("geo:$lat,$lng")))
    } catch (e: Exception) {
        CarToast.makeText(this, "No navigation app available", CarToast.LENGTH_LONG).show()
    }
}

internal fun CarContext.toast(text: String) = CarToast.makeText(this, text, CarToast.LENGTH_LONG).show()

private fun send(cmd: JSONObject): Boolean = ConvoyStore.command(cmd)

private val SIGNALS = listOf(
    Triple("stop", "Pit stop", R.drawable.ic_stop),
    Triple("fuel", "Fuel", R.drawable.ic_fuel),
    Triple("slow", "Slow down", R.drawable.ic_slow),
    Triple("wait", "Wait for us", R.drawable.ic_wait),
    Triple("sos", "SOS", R.drawable.ic_sos),
    Triple("food", "Food break", R.drawable.ic_food),
    Triple("lost", "Lost you", R.drawable.ic_lost),
    Triple("police", "Checkpost", R.drawable.ic_shield),
)

/** A screen that redraws when trip data changes (at most every 3 s) and shows convoy alerts as toasts. */
abstract class LiveScreen(ctx: CarContext) : Screen(ctx), DefaultLifecycleObserver {
    private val handler = Handler(Looper.getMainLooper())
    private var lastDraw = 0L
    private var pending = false

    private val onData: () -> Unit = {
        val now = SystemClock.elapsedRealtime()
        if (now - lastDraw >= 3000) {
            lastDraw = now; invalidate()
        } else if (!pending) {
            pending = true
            handler.postDelayed({ pending = false; lastDraw = SystemClock.elapsedRealtime(); invalidate() }, 3000 - (now - lastDraw))
        }
    }
    private val onEvent: (String) -> Unit = { text -> carContext.toast(text) }

    init { lifecycle.addObserver(this) }

    override fun onStart(owner: LifecycleOwner) {
        ConvoyStore.listen(onData)
        ConvoyStore.listenEvents(onEvent)
        invalidate()
    }

    override fun onStop(owner: LifecycleOwner) {
        ConvoyStore.unlisten(onData)
        ConvoyStore.unlistenEvents(onEvent)
        handler.removeCallbacksAndMessages(null)
        pending = false
    }

    protected fun waitingTemplate(): Template =
        MessageTemplate.Builder("Open CONVOY. on your phone and start or join a trip. This screen fills in by itself.")
            .setTitle("CONVOY.")
            .setHeaderAction(Action.APP_ICON)
            .setIcon(carContext.icon(R.drawable.ic_flag))
            .build()
}

// ---------------- home: live map + friends ----------------

class HomeScreen(ctx: CarContext) : LiveScreen(ctx) {
    override fun onGetTemplate(): Template {
        val s = ConvoyStore.snapshot
        if (!ConvoyStore.connected || s == null) return waitingTemplate()

        var limit = 6
        if (carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_2) {
            try {
                limit = carContext.getCarService(ConstraintManager::class.java)
                    .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_PLACE_LIST)
            } catch (e: Exception) { }
        }

        val list = ItemList.Builder()
        var count = 0
        val dest = s.optJSONObject("dest")
        if (dest != null && dest.has("lat")) {
            val lat = dest.optDouble("lat"); val lng = dest.optDouble("lng")
            val marker = PlaceMarker.Builder().setIcon(carContext.icon(R.drawable.ic_flag), PlaceMarker.TYPE_ICON).build()
            list.addItem(
                Row.Builder()
                    .setTitle("To ${dest.optString("name", "destination")}")
                    .addText(dest.optString("info").ifBlank { "Tap to navigate" })
                    .setMetadata(Metadata.Builder().setPlace(Place.Builder(CarLocation.create(lat, lng)).setMarker(marker).build()).build())
                    .setOnClickListener { carContext.navigateTo(lat, lng) }
                    .build()
            )
            count++
        }
        for (p in ConvoyStore.people()) {
            if (count >= limit) break
            if (!p.has("lat") || p.isNull("lat")) continue
            val id = p.optString("id")
            val lat = p.optDouble("lat"); val lng = p.optDouble("lng")
            val marker = PlaceMarker.Builder()
                .setLabel(p.optString("ini", "?").take(3))
                .setColor(markerColor(p.optString("color")))
                .build()
            list.addItem(
                Row.Builder()
                    .setTitle("${p.optString("name")}  ·  ${p.optString("dist")}")
                    .addText(p.optString("info"))
                    .setMetadata(Metadata.Builder().setPlace(Place.Builder(CarLocation.create(lat, lng)).setMarker(marker).build()).build())
                    .setOnClickListener { screenManager.push(FriendScreen(carContext, id)) }
                    .build()
            )
            count++
        }
        if (count == 0) list.setNoItemsMessage("Waiting for friends · code ${s.optString("code")}")

        val talk = Action.Builder()
            .setTitle("Talk")
            .setIcon(carContext.icon(R.drawable.ic_mic))
            .setOnClickListener { screenManager.push(TalkScreen(carContext)) }
            .build()
        val signal = Action.Builder()
            .setTitle("Signal")
            .setIcon(carContext.icon(R.drawable.ic_bell))
            .setOnClickListener { screenManager.push(SignalScreen(carContext)) }
            .build()

        val locOk = carContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return PlaceListMapTemplate.Builder()
            .setTitle("${s.optString("title", "CONVOY.")} · ${s.optString("code")}")
            .setHeaderAction(Action.APP_ICON)
            .setItemList(list.build())
            .setActionStrip(ActionStrip.Builder().addAction(talk).addAction(signal).build())
            .setCurrentLocationEnabled(locOk)
            .build()
    }
}

// ---------------- one friend ----------------

class FriendScreen(ctx: CarContext, private val id: String) : LiveScreen(ctx) {
    override fun onGetTemplate(): Template {
        if (!ConvoyStore.connected) return waitingTemplate()
        val p = ConvoyStore.person(id)
            ?: return MessageTemplate.Builder("This friend has left the trip.")
                .setTitle("Not found").setHeaderAction(Action.BACK).build()

        val pane = Pane.Builder()
            .addRow(Row.Builder().setTitle(p.optString("dist")).addText("From you · ${p.optString("info")}").build())
            .addRow(Row.Builder().setTitle(p.optString("spd", "—")).addText("Speed").build())
            .addRow(Row.Builder().setTitle(p.optString("toDest", "—")).addText("To destination").build())
            .addRow(Row.Builder().setTitle(p.optString("bat", "—")).addText("Phone battery").build())

        if (p.has("lat") && !p.isNull("lat")) {
            val lat = p.optDouble("lat"); val lng = p.optDouble("lng")
            pane.addAction(
                Action.Builder().setTitle("Navigate").setIcon(carContext.icon(R.drawable.ic_nav))
                    .setBackgroundColor(CarColor.BLUE)
                    .setOnClickListener { carContext.navigateTo(lat, lng) }.build()
            )
        }
        pane.addAction(
            Action.Builder().setTitle("Ping").setIcon(carContext.icon(R.drawable.ic_bell))
                .setOnClickListener {
                    if (send(JSONObject().put("t", "ping").put("to", id))) carContext.toast("Pinged ${p.optString("name")}")
                    screenManager.pop()
                }.build()
        )
        val subtitle = listOf(p.optString("role"), p.optString("vehicle")).filter { it.isNotBlank() }.joinToString(" · ")
        return PaneTemplate.Builder(pane.build())
            .setTitle(if (subtitle.isBlank()) p.optString("name") else "${p.optString("name")} · $subtitle")
            .setHeaderAction(Action.BACK)
            .build()
    }
}

// ---------------- quick signals ----------------

class SignalScreen(ctx: CarContext) : LiveScreen(ctx) {
    override fun onGetTemplate(): Template {
        if (!ConvoyStore.connected) return waitingTemplate()
        var limit = 6
        if (carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_2) {
            try {
                limit = carContext.getCarService(ConstraintManager::class.java)
                    .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_GRID)
            } catch (e: Exception) { }
        }
        val list = ItemList.Builder()
        for ((key, title, res) in SIGNALS.take(limit)) {
            val tint = if (key == "sos") CarColor.RED else null
            list.addItem(
                GridItem.Builder()
                    .setTitle(title)
                    .setImage(carContext.icon(res, tint), GridItem.IMAGE_TYPE_ICON)
                    .setOnClickListener {
                        if (key == "sos") {
                            screenManager.push(SosScreen(carContext))
                        } else {
                            if (send(JSONObject().put("t", "signal").put("key", key))) carContext.toast("Sent: $title")
                            screenManager.pop()
                        }
                    }
                    .build()
            )
        }
        return GridTemplate.Builder()
            .setTitle("Tell the convoy")
            .setHeaderAction(Action.BACK)
            .setSingleList(list.build())
            .build()
    }
}

class SosScreen(ctx: CarContext) : Screen(ctx) {
    override fun onGetTemplate(): Template =
        MessageTemplate.Builder("Send an SOS alarm with your live location to everyone in the convoy?")
            .setTitle("SOS")
            .setHeaderAction(Action.BACK)
            .setIcon(carContext.icon(R.drawable.ic_sos, CarColor.RED))
            .addAction(
                Action.Builder().setTitle("Send SOS").setBackgroundColor(CarColor.RED)
                    .setOnClickListener {
                        if (send(JSONObject().put("t", "sos"))) carContext.toast("SOS sent to everyone")
                        screenManager.popToRoot()
                    }.build()
            )
            .addAction(Action.Builder().setTitle("Cancel").setOnClickListener { screenManager.pop() }.build())
            .build()
}

// ---------------- walkie-talkie ----------------

class TalkScreen(ctx: CarContext) : Screen(ctx), DefaultLifecycleObserver {
    private val handler = Handler(Looper.getMainLooper())
    private var started = false
    private var done = false

    init { lifecycle.addObserver(this) }

    override fun onCreate(owner: LifecycleOwner) {
        started = ConvoyStore.connected && Audio.startRecording()
        if (started) handler.postDelayed({ finish(true) }, 20_000) // walkie clips max 20 s
        invalidate()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        handler.removeCallbacksAndMessages(null)
        if (!done && Audio.recording) Audio.stopRecording(send = false)
    }

    private fun finish(sendIt: Boolean) {
        if (done) return
        done = true
        handler.removeCallbacksAndMessages(null)
        val sent = Audio.stopRecording(send = sendIt)
        if (sendIt) carContext.toast(if (sent) "Sent to convoy" else "Too short, not sent")
        screenManager.pop()
    }

    override fun onGetTemplate(): Template {
        if (!started) {
            val msg = if (!ConvoyStore.connected) "Open CONVOY. on your phone and join a trip first."
            else "Microphone permission is off. Allow it in the phone app, then try again."
            return MessageTemplate.Builder(msg).setTitle("Can't talk yet").setHeaderAction(Action.BACK).build()
        }
        return MessageTemplate.Builder("Recording. Speak now, then tap Send. Sends by itself after 20 seconds.")
            .setTitle("Talking to convoy")
            .setHeaderAction(Action.BACK)
            .setIcon(carContext.icon(R.drawable.ic_mic, CarColor.RED))
            .addAction(
                Action.Builder().setTitle("Send").setIcon(carContext.icon(R.drawable.ic_send))
                    .setBackgroundColor(CarColor.GREEN)
                    .setOnClickListener { finish(true) }.build()
            )
            .addAction(Action.Builder().setTitle("Cancel").setOnClickListener { finish(false) }.build())
            .build()
    }
}
