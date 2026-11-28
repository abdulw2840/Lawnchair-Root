package app.lawnchair.root

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.lawnchair.views.ComposeBottomSheet
import com.android.launcher3.R
import com.android.launcher3.views.ActivityContext

object RootVaultDialogs {

    fun <T> showSetPinAndHideDialog(
        context: T,
        onPinConfirmed: (String) -> Unit,
    ) where T : Context, T : ActivityContext {
        ComposeBottomSheet.show(
            context = context,
            contentPaddings = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
        ) {
            SetHiddenPinContent(
                onDismiss = { close(true) },
                onConfirm = { pin ->
                    close(true)
                    onPinConfirmed(pin)
                },
            )
        }
    }

    fun <T> showEnterPinDialog(
        context: T,
        expectedPin: String,
        onUnlocked: () -> Unit,
    ) where T : Context, T : ActivityContext {
        ComposeBottomSheet.show(
            context = context,
            contentPaddings = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
        ) {
            EnterHiddenPinContent(
                expectedPin = expectedPin,
                onDismiss = { close(true) },
                onUnlocked = {
                    close(true)
                    onUnlocked()
                },
            )
        }
    }

    @Composable
    fun SetHiddenPinContent(
        onDismiss: () -> Unit,
        onConfirm: (String) -> Unit,
    ) {
        var pin by remember { mutableStateOf("") }
        var errorRes by remember { mutableStateOf<Int?>(null) }

        val submit = {
            if (pin.length in 4..6 && pin.all { it.isDigit() }) {
                onConfirm(pin)
            } else {
                errorRes = R.string.invalid_hidden_pin
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.set_hidden_pin_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.set_hidden_pin_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = pin,
                onValueChange = { value ->
                    if (value.length <= 6 && value.all { it.isDigit() }) {
                        pin = value
                        errorRes = null
                    }
                },
                label = { Text(stringResource(R.string.set_hidden_pin_hint)) },
                isError = errorRes != null,
                supportingText = errorRes?.let { res -> { Text(stringResource(res)) } },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation('*'),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(android.R.string.cancel))
                }
                Button(
                    onClick = submit,
                    modifier = Modifier.padding(start = 8.dp),
                ) {
                    Text(stringResource(R.string.set_hidden_pin_confirm))
                }
            }
        }
    }

    @Composable
    fun EnterHiddenPinContent(
        expectedPin: String,
        onDismiss: () -> Unit,
        onUnlocked: () -> Unit,
    ) {
        var pin by remember { mutableStateOf("") }
        var errorRes by remember { mutableStateOf<Int?>(null) }

        val submit = {
            if (pin == expectedPin) {
                onUnlocked()
            } else {
                pin = ""
                errorRes = R.string.incorrect_hidden_pin
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.enter_hidden_pin_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = pin,
                onValueChange = { value ->
                    if (value.length <= 6 && value.all { it.isDigit() }) {
                        pin = value
                        errorRes = null
                    }
                },
                label = { Text(stringResource(R.string.enter_hidden_pin_hint)) },
                isError = errorRes != null,
                supportingText = errorRes?.let { res -> { Text(stringResource(res)) } },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation('*'),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.NumberPassword,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(android.R.string.cancel))
                }
                Button(
                    onClick = submit,
                    modifier = Modifier.padding(start = 8.dp),
                ) {
                    Text(stringResource(R.string.unlock_action))
                }
            }
        }
    }
}
