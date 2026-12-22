package sh.belfry.app.ui.people

import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.nav.arg
import sh.belfry.app.ui.nav.optArg

/**
 * People: profiles, Me and settings, sessions, the members list, direct messages and e-mail.
 * The route strings live in Routes.kt.
 */
fun NavGraphBuilder.peopleRoutes() {
    composable(Routes.PROFILE, listOf(Routes.optional("group"))) { entry -> ProfileScreen(entry.arg("pubkey"), group = entry.optArg("group")) }
    composable(Routes.PROFILE_ACTIVITY) { entry -> ProfileActivityScreen(entry.arg("pubkey")) }
    composable(Routes.PROFILE_CHANNELS) { entry -> ProfileChannelsScreen(entry.arg("pubkey")) }
    composable(Routes.USER) { entry -> ProfileByNameScreen(entry.arg("username")) }
    composable(Routes.ME) { MeScreen() }
    composable(Routes.SESSIONS) { SessionsScreen() }
    composable(Routes.DEVICES) { DevicesScreen() }
    composable(Routes.MAIL_CLIENT) { MailClientScreen() }
    composable(Routes.AGENT_PROMPT) { entry -> AgentPromptScreen(entry.arg("pubkey")) }
    composable(Routes.NOTIFICATIONS) { NotificationsScreen() }
    composable(Routes.PRIVACY) { PrivacyScreen() }
    composable(Routes.BRANDING) { BrandingScreen() }
    composable(Routes.MEMBERS) { MembersScreen() }
    composable(Routes.REQUEST) { entry -> RequestScreen(entry.arg("key")) }
    composable(Routes.PENDING_REQUESTS) { PendingRequestsScreen() }
    composable(Routes.MESSAGES) { MessagesScreen() }
    composable(Routes.CONVERSATION) { entry -> ConversationScreen(entry.arg("conv")) }
    composable(Routes.CONV_TODO) { entry -> ConvTodoScreen(entry.arg("conv"), entry.arg("id")) }
    composable(Routes.CONV_TODO_MOVE) { entry -> ConvTodoMoveScreen(entry.arg("conv"), entry.arg("id")) }
    composable(Routes.CONV_TODO_GIVE) { entry -> ConvTodoGiveScreen(entry.arg("conv"), entry.arg("id")) }
    composable(Routes.NEW_CONVERSATION) { NewConversationScreen() }
    composable(Routes.MESSAGE_REQUESTS) { MessageRequestsScreen() }
    composable(Routes.DM_THREAD) { entry -> DmThreadScreen(entry.arg("conv"), entry.arg("root")) }
    composable(Routes.ENCRYPTION) { entry -> EncryptionScreen(entry.arg("conv")) }
    composable(Routes.UNLOCK_STEPS) { UnlockStepsScreen() }
}
