package vibe.tube.feature.account

import androidx.compose.material3.toShape
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material3.ListItemDefaults
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import vibe.tube.R
import vibe.tube.account.AccountSession
import vibe.tube.account.AuthState
import vibe.tube.ui.VIcon
import vibe.tube.ui.components.Avatar
import vibe.tube.ui.components.Banner
import vibe.tube.ui.components.VIconImage
import vibe.tube.ui.theme.Sizing
import vibe.tube.ui.theme.Spacing

private sealed interface Confirm {
    data class Logout(val id: String) : Confirm
    data object LogoutAll : Confirm
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountScreen(
    onLogin: () -> Unit,
    onSettings: () -> Unit,
    contentPadding: PaddingValues,
    viewModel: AccountViewModel = hiltViewModel(),
) {
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val auth by viewModel.authState.collectAsStateWithLifecycle()
    val context by viewModel.activeId.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    val active = context?.let { sessions[it.accountId] }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
        topBar = {
            MediumFlexibleTopAppBar(
                title = { Text(stringResource(R.string.nav_account)) },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { inner ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = inner.calculateTopPadding() + Spacing.sm,
                bottom = contentPadding.calculateBottomPadding() + Spacing.lg,
                start = Spacing.gutter,
                end = Spacing.gutter,
            ),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            item {
                val saved: @Composable () -> Unit = {
                    SavedAccounts(
                        sessions = sessions.values.toList(),
                        activeId = context?.accountId,
                        onSwitch = viewModel::switchAccount,
                        onSignOut = { confirm = Confirm.Logout(it) },
                        onAdd = onLogin,
                    )
                }
                if (active == null) GuestCard(onLogin, saved.takeIf { sessions.isNotEmpty() })
                else ActiveCard(active, auth, onLogin, saved)
            }
            if (active != null && active.identities.size > 1) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(stringResource(R.string.account_channels), style = MaterialTheme.typography.titleMediumEmphasized)
                        Text(
                            stringResource(R.string.account_channels_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                        active.identities.forEachIndexed { index, identity ->
                            val isSelected = active.activeIdentityKey == identity.key
                            SegmentedListItem(
                                selected = isSelected,
                                onClick = { viewModel.switchIdentity(identity.key) },
                                shapes = vibe.tube.ui.components.vibeSegmentedShapes(index = index, count = active.identities.size),
                                colors = vibe.tube.ui.components.vibeSegmentedColors(),
                                leadingContent = { Avatar(identity.avatarUrl, Sizing.avatarMedium) },
                                supportingContent = identity.handle?.let { handle -> { Text(handle) } },
                                trailingContent = { RadioButton(selected = isSelected, onClick = null) },
                            ) {
                                Text(identity.name, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }
            if (active != null) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        OutlinedButton(shapes = ButtonDefaults.shapes(), onClick = { confirm = Confirm.Logout(active.id) }, modifier = Modifier.fillMaxWidth()) {
                            VIconImage(VIcon.Logout, null)
                            Text(stringResource(R.string.action_sign_out), Modifier.padding(start = Spacing.sm))
                        }
                        if (sessions.size > 1) {
                            TextButton(shapes = ButtonDefaults.shapes(), onClick = { confirm = Confirm.LogoutAll }, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.account_sign_out_all))
                            }
                        }
                    }
                }
            }
            item {
                SegmentedListItem(
                    onClick = onSettings,
                    shapes = vibe.tube.ui.components.vibeSegmentedShapes(index = 0, count = 1),
                    colors = vibe.tube.ui.components.vibeSegmentedColors(),
                    leadingContent = {
                        androidx.compose.foundation.layout.Box(
                            Modifier
                                .size(40.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            VIconImage(VIcon.Settings, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    },
                    trailingContent = { VIconImage(VIcon.ArrowForward, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                ) {
                    Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleMediumEmphasized)
                }
            }
        }
    }

    confirm?.let { c ->
        val (title, body, action) = when (c) {
            is Confirm.Logout -> Triple(R.string.dialog_sign_out_title, R.string.dialog_sign_out_body, { viewModel.logout(c.id) })
            Confirm.LogoutAll -> Triple(R.string.dialog_sign_out_all_title, R.string.dialog_sign_out_all_body, { viewModel.logoutAll() })
        }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(title)) },
            text = { Text(stringResource(body)) },
            confirmButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { confirm = null; action() }) { Text(stringResource(R.string.action_confirm)) } },
            dismissButton = { TextButton(shapes = ButtonDefaults.shapes(), onClick = { confirm = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun GuestCard(onLogin: () -> Unit, saved: (@Composable () -> Unit)?) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(stringResource(R.string.account_guest_title), style = MaterialTheme.typography.headlineSmallEmphasized)
            Text(stringResource(R.string.account_guest_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val ctaHeight = ButtonDefaults.MediumContainerHeight
            Button(
                onClick = onLogin,
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.xs).heightIn(ctaHeight),
                shapes = ButtonDefaults.shapesFor(ctaHeight),
                contentPadding = ButtonDefaults.contentPaddingFor(ctaHeight),
            ) {
                Text(stringResource(R.string.action_sign_in), style = ButtonDefaults.textStyleFor(ctaHeight))
            }
            saved?.let {
                HorizontalDivider()
                it()
            }
        }
    }
}

@Composable
private fun ActiveCard(account: AccountSession, auth: AuthState, onLogin: () -> Unit, saved: @Composable () -> Unit) {
    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.lg)) {
                Avatar(account.activeIdentity?.avatarUrl ?: account.avatarUrl, Sizing.avatarHero / 1.5f, shape = androidx.compose.material3.MaterialShapes.Cookie12Sided.toShape())
                Column(Modifier.weight(1f)) {
                    Text(account.activeIdentity?.name ?: account.name, style = MaterialTheme.typography.headlineSmallEmphasized)
                    (account.activeIdentity?.handle ?: account.handle)?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            val (label, icon) = when (auth) {
                is AuthState.Verified -> R.string.account_status_verified to VIcon.VerifiedFilled
                is AuthState.Verifying -> R.string.account_status_verifying to VIcon.Cached
                is AuthState.Expired -> R.string.account_status_expired to VIcon.Lock
                is AuthState.Unverified -> R.string.account_status_unverified to VIcon.CloudOff
                AuthState.Guest -> R.string.account_status_guest to VIcon.Person
            }
            val statusBg = if (auth is AuthState.Expired) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
            val statusFg = if (auth is AuthState.Expired) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
            Surface(shape = CircleShape, color = statusBg, contentColor = statusFg) {
                Row(
                    Modifier.padding(horizontal = Spacing.md, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    VIconImage(icon, null, Modifier.size(16.dp), tint = statusFg)
                    Text(stringResource(label), style = MaterialTheme.typography.labelMediumEmphasized)
                }
            }
            if (auth is AuthState.Expired) {
                Banner(
                    stringResource(R.string.feed_session_expired_body),
                    VIcon.Lock,
                    actionLabel = stringResource(R.string.action_sign_in_again),
                    onAction = onLogin,
                    container = MaterialTheme.colorScheme.errorContainer,
                    content = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            HorizontalDivider()
            saved()
        }
    }
}

@Composable
private fun SavedAccounts(
    sessions: List<AccountSession>,
    activeId: String?,
    onSwitch: (String) -> Unit,
    onSignOut: (String) -> Unit,
    onAdd: () -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "chevron")
    Column(Modifier.animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(vertical = Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.account_saved_accounts), style = MaterialTheme.typography.titleMediumEmphasized)
                Text(
                    pluralStringResource(R.plurals.account_count, sessions.size, sessions.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            VIconImage(VIcon.ExpandMore, null, Modifier.graphicsLayer { rotationZ = rotation })
        }
        if (expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                sessions.forEachIndexed { index, account ->
                    val isActive = account.id == activeId
                    SegmentedListItem(
                        onClick = { if (!isActive) onSwitch(account.id) },
                        shapes = vibe.tube.ui.components.vibeSegmentedShapes(index = index, count = sessions.size),
                        colors = vibe.tube.ui.components.vibeSegmentedColors(),
                        leadingContent = { Avatar(account.avatarUrl, Sizing.avatarLarge, shape = androidx.compose.material3.MaterialShapes.Cookie12Sided.toShape()) },
                        supportingContent = { Text(account.handle ?: stringResource(R.string.account_no_handle)) },
                        trailingContent = {
                            if (isActive) {
                                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                                    Text(
                                        stringResource(R.string.account_active),
                                        style = MaterialTheme.typography.labelSmallEmphasized,
                                        modifier = Modifier.padding(horizontal = Spacing.sm, vertical = 4.dp),
                                    )
                                }
                            } else {
                                TextButton(shapes = ButtonDefaults.shapes(), onClick = { onSignOut(account.id) }) { Text(stringResource(R.string.action_sign_out)) }
                            }
                        },
                    ) {
                        Text(account.name, style = if (isActive) MaterialTheme.typography.titleSmallEmphasized else MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            FilledTonalButton(shapes = ButtonDefaults.shapes(), onClick = onAdd, modifier = Modifier.padding(top = Spacing.sm)) {
                VIconImage(VIcon.PersonAdd, null)
                Spacer(Modifier.size(Spacing.sm))
                Text(stringResource(R.string.account_add))
            }
        }
    }
}
