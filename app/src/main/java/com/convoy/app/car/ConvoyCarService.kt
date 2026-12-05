package com.convoy.app.car

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import com.convoy.app.Audio

/** Android Auto entry point. */
class ConvoyCarService : CarAppService() {
    // Allows any Android Auto host, which sideloaded builds need.
    // Before a Play Store release, switch to an allow-list of known hosts.
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = ConvoySession()
}

class ConvoySession : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        Audio.init(carContext)
        return HomeScreen(carContext)
    }
}
