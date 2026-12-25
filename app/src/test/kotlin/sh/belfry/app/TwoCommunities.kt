package sh.belfry.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import sh.belfry.app.ui.nav.LocalSessions
import sh.belfry.app.ui.nav.Nav
import sh.belfry.core.engine.MemoryVault
import sh.belfry.core.engine.Onboarding
import sh.belfry.core.engine.Session
import sh.belfry.core.store.MemoryStore
import java.time.ZoneOffset

/** Two accounts open at the same time: the demo ("Riverside Commons", in front) and the same demo as "Hilltop Makers" for somebody else. */
abstract class TwoCommunities : DemoShots() {
    /** Where a screen wanted to go, and as which account. */
    val went = ArrayList<Pair<String, String>>()

    inner class Watching(val account: String) : Nav {
        override fun go(route: String) { went.add(account to route) }
        override fun back() {}
        override fun openChannel(id: String, messageId: String?) { went.add(account to "<channel:$id>") }
        override fun inAccount(id: String): Nav = Watching(id)
    }

    private val otherLazy = lazy {
        runBlocking {
            val on = Onboarding(MemoryVault(), MemoryStore(), OkHttpClient(), CoroutineScope(SupervisorJob() + Dispatchers.Default), clock = { NOW }, zone = ZoneOffset.UTC)
            on.placeNames = true
            on.demo("Somebody Else").also { it.demoCommunityName(HILLTOP); it.settle() }
        }
    }
    val other: Session by otherLazy

    @org.junit.Before fun buildOther() { other }
    @org.junit.After fun stopOther() { if (otherLazy.isInitialized()) other.stop() }

    @Composable
    fun InBoth(content: @Composable () -> Unit) = CompositionLocalProvider(LocalSessions provides listOf(session, other), sh.belfry.app.ui.kit.LocalNetworkImages provides false) {
        sh.belfry.app.ui.nav.SessionScope(session, Watching(session.accountId), content)
    }

    companion object {
        const val HILLTOP = "Hilltop Makers"
        const val RIVERSIDE = "Riverside Commons"
    }
}
