package sh.belfry.app

import kotlinx.coroutines.runBlocking
import org.junit.Test
import sh.belfry.app.ui.info.ChannelPlaceScreen
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.app.ui.people.PersonTodosScreen
import sh.belfry.app.ui.people.ProfileScreen
import sh.belfry.core.engine.Demo

/**
 * Pictures of the one To-dos component (CH-105; by hand, `-f shots='*TodoColumnShots*'`), against the To-dos column canvas
 * todo-column/many, -phone-profile, -phone-one-person.
 */
class TodoColumnShotsTest : DemoShots() {
    private val tomas get() = Demo.tomas.pubkey

    /** One to-do in my DM with Tomás, on him: the one-person column shows it under "DM with you". */
    private fun seed() {
        runBlocking { session.addConvTodo("n:$tomas", "Bring the spare hinges", to = tomas) }
        settle()
    }

    @Test fun channel() = demoShot("todo-column-channel") { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) }

    @Test fun profile() { seed(); demoShot("todo-column-profile") { ProfileScreen(tomas) } }

    @Test fun onePerson() { seed(); demoShot("todo-column-one-person") { PersonTodosScreen(tomas) } }
}
