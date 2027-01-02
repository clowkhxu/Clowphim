package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.auth.WorkerUser
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.format.formatLocalDateTime
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioStatusModal
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.compose_settings_page_account
import nuvio.composeapp.generated.resources.auth_account_deletion_failed
import nuvio.composeapp.generated.resources.settings_account_delete_account
import nuvio.composeapp.generated.resources.settings_account_delete_account_description
import nuvio.composeapp.generated.resources.settings_account_delete_confirm_message
import nuvio.composeapp.generated.resources.settings_account_delete_confirm_title
import nuvio.composeapp.generated.resources.settings_account_email
import nuvio.composeapp.generated.resources.settings_account_expiry
import nuvio.composeapp.generated.resources.settings_account_expiry_none
import nuvio.composeapp.generated.resources.settings_account_expiry_unavailable
import nuvio.composeapp.generated.resources.settings_account_plan
import nuvio.composeapp.generated.resources.settings_account_plan_free
import nuvio.composeapp.generated.resources.settings_account_plan_vip
import nuvio.composeapp.generated.resources.settings_account_redeem_code_action
import nuvio.composeapp.generated.resources.settings_account_redeem_code_action_busy
import nuvio.composeapp.generated.resources.settings_account_redeem_code_description
import nuvio.composeapp.generated.resources.settings_account_redeem_code_failed
import nuvio.composeapp.generated.resources.settings_account_redeem_code_placeholder
import nuvio.composeapp.generated.resources.settings_account_redeem_code_success
import nuvio.composeapp.generated.resources.settings_account_redeem_code_title
import nuvio.composeapp.generated.resources.settings_account_status_refresh_failed
import nuvio.composeapp.generated.resources.settings_account_not_signed_in
import nuvio.composeapp.generated.resources.settings_account_sign_out
import nuvio.composeapp.generated.resources.settings_account_sign_out_confirm_message
import nuvio.composeapp.generated.resources.settings_account_sign_out_confirm_title
import nuvio.composeapp.generated.resources.settings_account_status
import nuvio.composeapp.generated.resources.settings_account_status_anonymous
import nuvio.composeapp.generated.resources.settings_account_status_signed_in
import org.jetbrains.compose.resources.stringResource

internal fun LazyListScope.accountSettingsContent(
    isTablet: Boolean,
) {
    item {
        AccountSettingsBody(isTablet = isTablet)
    }
}

@Composable
private fun AccountSettingsBody(
    isTablet: Boolean,
) {
    val authState by AuthRepository.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var showSignOutConfirm by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var isDeletingAccount by remember { mutableStateOf(false) }
    var deleteErrorMessage by remember { mutableStateOf<String?>(null) }
    var workerUser by remember { mutableStateOf(AuthRepository.currentWorkerUser()) }
    var workerRefreshError by remember { mutableStateOf(false) }
    var redeemCode by remember { mutableStateOf("") }
    var redeemMessage by remember { mutableStateOf<String?>(null) }
    var redeemSucceeded by remember { mutableStateOf(false) }
    var isRedeeming by remember { mutableStateOf(false) }
    val deleteAccountFallbackMessage = stringResource(Res.string.auth_account_deletion_failed)
    val redeemSuccessFallbackMessage = stringResource(Res.string.settings_account_redeem_code_success)
    val redeemFailureFallbackMessage = stringResource(Res.string.settings_account_redeem_code_failed)
    val account = authState as? AuthState.Authenticated
    val canDeleteAccount = AppFeaturePolicy.accountDeletionEnabled &&
        account != null &&
        !account.isWorkerAccount

    LaunchedEffect(account?.userId, account?.isWorkerAccount) {
        workerUser = if (account?.isWorkerAccount == true) {
            AuthRepository.currentWorkerUser()
        } else {
            null
        }
        workerRefreshError = false
        if (account?.isWorkerAccount == true) {
            try {
                workerUser = AuthRepository.refreshCurrentWorkerUser()
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                workerRefreshError = true
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NuvioSurfaceCard {
            Text(
                text = stringResource(Res.string.compose_settings_page_account),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(14.dp))

            when (val state = authState) {
                is AuthState.Authenticated -> {
                    AccountInfoRow(
                        label = stringResource(Res.string.settings_account_status),
                        value = if (state.isAnonymous) {
                            stringResource(Res.string.settings_account_status_anonymous)
                        } else {
                            stringResource(Res.string.settings_account_status_signed_in)
                        },
                        valueColor = MaterialTheme.colorScheme.primary,
                    )
                    state.email?.takeUnless { state.isAnonymous }?.let { email ->
                        Spacer(modifier = Modifier.height(8.dp))
                        AccountInfoRow(
                            label = stringResource(Res.string.settings_account_email),
                            value = email,
                        )
                    }
                    if (state.isWorkerAccount) {
                        workerUser?.let { user ->
                            Spacer(modifier = Modifier.height(8.dp))
                            AccountInfoRow(
                                label = stringResource(Res.string.settings_account_plan),
                                value = stringResource(
                                    if (user.isVipAccount()) {
                                        Res.string.settings_account_plan_vip
                                    } else {
                                        Res.string.settings_account_plan_free
                                    },
                                ),
                                valueColor = if (user.isVipAccount()) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            AccountInfoRow(
                                label = stringResource(Res.string.settings_account_expiry),
                                value = user.expiryDisplayValue(),
                            )
                        }
                        if (workerRefreshError) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(Res.string.settings_account_status_refresh_failed),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
                else -> {
                    Text(
                        text = stringResource(Res.string.settings_account_not_signed_in),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (account?.isWorkerAccount == true) {
            NuvioSurfaceCard {
                Text(
                    text = stringResource(Res.string.settings_account_redeem_code_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(Res.string.settings_account_redeem_code_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                NuvioInputField(
                    value = redeemCode,
                    onValueChange = {
                        redeemCode = it
                        redeemMessage = null
                    },
                    placeholder = stringResource(Res.string.settings_account_redeem_code_placeholder),
                )
                redeemMessage?.let { message ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (redeemSucceeded) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                NuvioPrimaryButton(
                    text = stringResource(
                        if (isRedeeming) {
                            Res.string.settings_account_redeem_code_action_busy
                        } else {
                            Res.string.settings_account_redeem_code_action
                        },
                    ),
                    enabled = redeemCode.isNotBlank() && !isRedeeming,
                    onClick = {
                        if (isRedeeming || redeemCode.isBlank()) return@NuvioPrimaryButton
                        isRedeeming = true
                        redeemMessage = null
                        scope.launch {
                            try {
                                val result = AuthRepository.redeemWorkerCode(redeemCode)
                                ProfileRepository.applyRedeemedProfiles(
                                    remoteProfiles = result.profiles,
                                    userId = result.user.id.toString(),
                                )
                                workerUser = result.user
                                redeemCode = ""
                                redeemSucceeded = true
                                redeemMessage = result.message.ifBlank { redeemSuccessFallbackMessage }
                            } catch (error: kotlinx.coroutines.CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                redeemSucceeded = false
                                redeemMessage = error.message?.takeIf { it.isNotBlank() }
                                    ?: redeemFailureFallbackMessage
                            } finally {
                                isRedeeming = false
                            }
                        }
                    },
                )
            }
        }

        NuvioPrimaryButton(
            text = stringResource(Res.string.settings_account_sign_out),
            onClick = { showSignOutConfirm = true },
        )

        if (canDeleteAccount) {
            DeleteAccountCard(
                errorMessage = deleteErrorMessage,
                onDeleteClick = {
                    deleteErrorMessage = null
                    showDeleteConfirm = true
                },
            )
        }
    }

    NuvioStatusModal(
        title = stringResource(Res.string.settings_account_sign_out_confirm_title),
        message = stringResource(Res.string.settings_account_sign_out_confirm_message),
        isVisible = showSignOutConfirm,
        confirmText = stringResource(Res.string.settings_account_sign_out),
        dismissText = stringResource(Res.string.action_cancel),
        onConfirm = {
            showSignOutConfirm = false
            scope.launch { AuthRepository.signOut() }
        },
        onDismiss = { showSignOutConfirm = false },
    )

    NuvioStatusModal(
        title = stringResource(Res.string.settings_account_delete_confirm_title),
        message = stringResource(Res.string.settings_account_delete_confirm_message),
        isVisible = showDeleteConfirm,
        isBusy = isDeletingAccount,
        destructive = true,
        confirmText = stringResource(Res.string.settings_account_delete_account),
        dismissText = stringResource(Res.string.action_cancel),
        onConfirm = {
            if (isDeletingAccount) return@NuvioStatusModal
            isDeletingAccount = true
            scope.launch {
                val result = AuthRepository.deleteAccount()
                isDeletingAccount = false
                showDeleteConfirm = false
                deleteErrorMessage = if (result.isSuccess) {
                    null
                } else {
                    AuthRepository.error.value
                        ?: result.exceptionOrNull()?.message
                        ?: deleteAccountFallbackMessage
                }
            }
        },
        onDismiss = {
            if (!isDeletingAccount) {
                showDeleteConfirm = false
            }
        },
    )
}

@Composable
private fun WorkerUser.expiryDisplayValue(): String {
    if (!isVipAccount()) return stringResource(Res.string.settings_account_expiry_unavailable)
    val expiresAt = vipExpiresAt ?: return stringResource(Res.string.settings_account_expiry_none)
    if (expiresAt <= 0L) return stringResource(Res.string.settings_account_expiry_none)
    val expiresAtEpochMs = if (expiresAt < 10_000_000_000L) expiresAt * 1_000L else expiresAt
    return formatLocalDateTime(expiresAtEpochMs)
}

private fun WorkerUser.isVipAccount(): Boolean =
    isVip || plan.equals("vip", ignoreCase = true)

@Composable
private fun DeleteAccountCard(
    errorMessage: String?,
    onDeleteClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio

    NuvioSurfaceCard {
        Text(
            text = stringResource(Res.string.settings_account_delete_account),
            style = MaterialTheme.typography.titleMedium,
            color = tokens.colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(Res.string.settings_account_delete_account_description),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.textMuted,
        )
        errorMessage?.let { message ->
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.danger,
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Button(
            onClick = onDeleteClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(NuvioTokens.Space.s48 + NuvioTokens.Space.s4),
            shape = tokens.shapes.button,
            colors = ButtonDefaults.buttonColors(
                containerColor = tokens.colors.danger,
                contentColor = tokens.colors.textInverse,
            ),
        ) {
            Text(
                text = stringResource(Res.string.settings_account_delete_account),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun AccountInfoRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = valueColor,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
