package app.waypoint.car

import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.lifecycle.lifecycleScope
import app.waypoint.graph
import app.waypoint.providers.FoundPlace
import app.waypoint.providers.PlaceKind
import app.waypoint.trip.Stop
import app.waypoint.trip.runCatchingUnlessCancelled
import app.waypoint.ui.friendlyMessage
import app.waypoint.ui.whereFound
import java.util.UUID
import kotlinx.coroutines.launch

/** Add a stop from the car: petrol, charging, coffee, toilets or parking on the way. */
@Suppress("DEPRECATION") // setTitle / setHeaderAction: kept for hosts below Car API level 7.
class CarFindScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()
        PlaceKind.entries.forEach { k ->
            list.addItem(Row.Builder().setTitle(k.label).setBrowsable(true).setOnClickListener { screenManager.push(CarFoundScreen(carContext, k)) }.build())
        }
        return ListTemplate.Builder().setTitle("Add a stop on the way").setHeaderAction(Action.BACK).setSingleList(list.build()).build()
    }
}

/** What was found; a tap makes it the next stop (after this one on a bus or train). */
@Suppress("DEPRECATION")
class CarFoundScreen(carContext: CarContext, private val kind: PlaceKind) : Screen(carContext) {
    private val graph = carContext.graph
    private var found: List<FoundPlace>? = null
    private var problem: String? = null

    init {
        lifecycleScope.launch {
            runCatchingUnlessCancelled { graph.session.findOnTheWay(kind) }
                .onSuccess { found = it }
                .onFailure { problem = it.friendlyMessage() }
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val b = ListTemplate.Builder().setTitle("${kind.label} on the way").setHeaderAction(Action.BACK)
        val places = found
        if (places == null && problem == null) return b.setLoading(true).build()
        val list = ItemList.Builder().setNoItemsMessage(problem ?: "None found nearby")
        val room = carContext.getCarService(ConstraintManager::class.java).getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        places.orEmpty().take(room).forEach { f ->
            list.addItem(
                Row.Builder().setTitle(f.place.label).addText(whereFound(f, graph.settings.current.units)).setOnClickListener { add(f) }.build(),
            )
        }
        return b.setSingleList(list.build()).build()
    }

    private fun add(f: FoundPlace) {
        val points = graph.session.state.value.insertPoints
        if (points.isEmpty()) return // the trip ended meanwhile
        graph.session.addStop(Stop(UUID.randomUUID().toString(), f.place), points.first)
        CarToast.makeText(carContext, "Adding ${f.place.label}", CarToast.LENGTH_SHORT).show()
        // Back to the map: this list, the kinds, the stop list.
        repeat(3) { if (screenManager.top !is CarNavigationScreen && screenManager.stackSize > 1) screenManager.pop() }
    }
}
