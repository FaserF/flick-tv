package de.faserf.mediahub.auto

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator

/**
 * Android Auto `CarAppService` (`MEDIA_TEMPLATES`) exposing browse tree, queue, and lyrics shortcuts.
 */
class FaserfCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = FaserfAutoHomeScreen(carContext)
    }
}

private class FaserfAutoHomeScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()
            .addItem(Row.Builder().setTitle("For You").addText("Personalized shelves & mixes").build())
            .addItem(Row.Builder().setTitle("Liked Songs").addText("Synced FaserF favorites").build())
            .addItem(Row.Builder().setTitle("Offline Downloads").addText("Cached for zero-signal drives").build())
            .addItem(Row.Builder().setTitle("Now Playing & Queue").addText("Dual-Deck DJ transitions").build())
            .build()
        return ListTemplate.Builder()
            .setTitle("FaserF Media Hub")
            .setHeaderAction(Action.APP_ICON)
            .setSingleList(list)
            .build()
    }
}
