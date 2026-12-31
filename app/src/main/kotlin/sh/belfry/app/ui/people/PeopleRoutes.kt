package sh.belfry.app.ui.people

import androidx.navigation.NavGraphBuilder
import sh.belfry.app.ui.nav.screen
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.nav.arg
import sh.belfry.app.ui.nav.optArg

/**
 * People: profiles, Me and settings, sessions, the members list, direct messages and e-mail.
 * The route strings live in Routes.kt.
 */
fun NavGraphBuilder.peopleRoutes() {
    screen(Routes.PROFILE, listOf(Routes.optional("group"))) { entry -> ProfileScreen(entry.arg("pubkey"), group = entry.optArg("group")) }
    screen(Routes.PROFILE_ACTIVITY) { entry -> ProfileActivityScreen(entry.arg("pubkey")) }
    screen(Routes.PROFILE_CHANNELS) { entry -> ProfileChannelsScreen(entry.arg("pubkey")) }
    screen(Routes.USER) { entry -> ProfileByNameScreen(entry.arg("username")) }
    screen(Routes.ME) { MySettingsScreen() }
    screen(Routes.EDIT_PROFILE, listOf(Routes.optional("copy"))) { entry ->
        val nav = sh.belfry.app.ui.nav.LocalNav.current
        EditProfileScreen(onClose = { nav.back() }, copy = entry.optArg("copy") != null)
    }
    screen(Routes.SESSIONS) { SessionsScreen() }
    screen(Routes.DEVICES) { DevicesScreen() }
    screen(Routes.MAIL_CLIENT) { MailClientScreen() }
    screen(Routes.AGENT_PROMPT) { entry -> AgentPromptScreen(entry.arg("pubkey")) }
    screen(Routes.NOTIFICATIONS) { NotificationsScreen() }
    screen(Routes.PRIVACY) { PrivacyScreen() }
    screen(Routes.BRANDING) { BrandingScreen() }
    screen(Routes.MEMBERS) { MembersScreen() }
    screen(Routes.REQUEST) { entry -> RequestScreen(entry.arg("key")) }
    screen(Routes.PENDING_REQUESTS) { PendingRequestsScreen() }
    screen(Routes.MESSAGES) { MessagesScreen() }
    screen(Routes.CONVERSATION) { entry -> ConversationScreen(entry.arg("conv")) }
    screen(Routes.CONVERSATION_AT) { entry -> ConversationScreen(entry.arg("conv"), at = entry.arg("rid")) }
    screen(Routes.PRIVATE_LINK) { entry -> PrivateLinkScreen(entry.arg("what"), entry.arg("id")) }
    screen(Routes.CONV_TODO) { entry -> ConvTodoScreen(entry.arg("conv"), entry.arg("id")) }
    screen(Routes.CONV_TODO_MOVE) { entry -> ConvTodoMoveScreen(entry.arg("conv"), entry.arg("id")) }
    screen(Routes.CONV_PLACE) { entry -> ConvPlaceScreen(entry.arg("conv"), entry.arg("key")) }
    screen(Routes.CONV_TODO_GIVE) { entry -> ConvTodoGiveScreen(entry.arg("conv"), entry.arg("id")) }
    screen(Routes.MESSAGE_REQUESTS) { MessageRequestsScreen() }
    screen(Routes.DM_THREAD) { entry -> DmThreadScreen(entry.arg("conv"), entry.arg("root")) }
    screen(Routes.ENCRYPTION) { entry -> EncryptionScreen(entry.arg("conv")) }
    screen(Routes.UNLOCK_STEPS) { UnlockStepsScreen() }
}
